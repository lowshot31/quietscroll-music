import Combine
import UIKit
import UIKit.UIGestureRecognizerSubclass
import WebKit

@MainActor
private final class WeakMessageHandler: NSObject, WKScriptMessageHandler {
    weak var owner: PlayerSession?
    init(owner: PlayerSession) { self.owner = owner }
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        owner?.receive(message)
    }
}

@MainActor
final class PlayerSession: NSObject, ObservableObject, WKNavigationDelegate, WKUIDelegate {
    let site: VideoSite
    let webView: WKWebView
    @Published var status = PlaybackStatus()
    @Published var loading = false
    @Published var errorText: String?
    @Published var blockerText = "광고 차단 준비 중"
    @Published var adBlock: Bool
    @Published var speed: Double
    @Published var delayMs: Int
    @Published var clipLimit: Int
    @Published private(set) var savedPosition: ResumePoint?
    @Published var history: [URL] = []
    @Published var authenticationPopup: WKWebView?
    @Published var externalURL: URL?
    @Published private(set) var pageURL: URL?
    private let world = PlayerScripts.world
    private var urlObservation: NSKeyValueObservation?
    private var ready = false
    private var started = false
    private var active = false
    private var deadline: Double?
    private var restoreTarget: URL?
    private var blockerGeneration = 0
    private var navigationGeneration = 0
    private var panelOpen = false
    private var initialURL: URL?
    private var initialLoading = false
    private var seekTarget: (generation: Int, clip: URL?)?
    private var completedClips = 0
    private var pendingResume: ResumePoint?
    private var pendingResumeToken: String?
    private var lastBookmarkWrite = Date.distantPast
    private(set) var musicState: [String: Any] = [:]

    var destination: PlayerDestination {
        site == .instagram ? .reels : (pageURL?.path.hasPrefix("/shorts") != false ? .shorts : .youtube)
    }
    var isAuthenticationPage: Bool {
        guard let url = pageURL else { return false }
        return site.permitsNavigation(url) && !site.owns(url)
    }
    func cancelAuthentication() {
        webView.endEditing(true)
        if webView.canGoBack { webView.goBack() } else { activate(url: site.home) }
    }
    var isPlaybackPage: Bool {
        guard let url = pageURL else { return true }
        guard site.owns(url) else { return false }
        return site == .youtube ? (url.path.hasPrefix("/shorts") || url.path == "/watch") : url.path.hasPrefix("/reel")
    }

    init(site: VideoSite) {
        self.site = site
        let defaults = UserDefaults.standard
        self.adBlock = defaults.object(forKey: "block-\(site.rawValue)") as? Bool ?? true
        self.speed = defaults.object(forKey: "speed-\(site.rawValue)") as? Double ?? 1
        let delay = defaults.integer(forKey: "delay-\(site.rawValue)")
        self.delayMs = [0, 500, 1000, 2000].contains(delay) ? delay : 0
        let limit = defaults.integer(forKey: "limit-\(site.rawValue)")
        self.clipLimit = [0, 10, 20, 30, 50].contains(limit) ? limit : 0
        if let data = defaults.data(forKey: "bookmark-\(site.rawValue)"), let value = try? JSONDecoder().decode(ResumePoint.self, from: data) { self.savedPosition = value.validated(for: site) }
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .default()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        configuration.allowsPictureInPictureMediaPlayback = false
        configuration.preferences.isElementFullscreenEnabled = true
        self.webView = WKWebView(frame: .zero, configuration: configuration)
        super.init()
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsBackForwardNavigationGestures = true
        webView.isOpaque = false
        webView.backgroundColor = .black
        webView.scrollView.backgroundColor = .black
        #if DEBUG
        if #available(iOS 16.4, *) { webView.isInspectable = true }
        #endif
        urlObservation = webView.observe(\.url, options: [.initial, .new]) { [weak self] view, _ in
            DispatchQueue.main.async { self?.pageURL = view.url }
        }
        let userContent = webView.configuration.userContentController
        userContent.add(WeakMessageHandler(owner: self), contentWorld: world, name: "quietScroll")
        do {
            try PlayerScripts.install(on: userContent, adBlock: adBlock)
        } catch { errorText = "재생 제어 파일을 불러오지 못했습니다. 앱을 다시 빌드해 주세요" }
    }

    func activate(url: URL? = nil) {
        guard url == nil || site.owns(url!) else { return }
        UserDefaults.standard.set(site.rawValue, forKey: "last-site")
        active = true
        if !started {
            started = true
            initialLoading = true
            if url == nil { pendingResume = savedPosition; pendingResumeToken = savedPosition == nil ? nil : UUID().uuidString }
            initialURL = url ?? pendingResume?.url
            applyBlocker(reload: false) { [weak self] in
                guard let self else { return }
                self.initialLoading = false
                self.webView.load(URLRequest(url: self.initialURL ?? self.site.home))
                self.initialURL = nil
            }
        } else if let url {
            pendingResume = nil; pendingResumeToken = nil
            if initialLoading { initialURL = url }
            else { restoreTarget = nil; webView.load(URLRequest(url: url)) }
        } else { command(["type": "suspend", "value": false]) }
    }
    func applyMusicLayout() {
        webView.evaluateJavaScript("""
        (() => {
            if (document.getElementById('quietscroll-music-layout')) return;
            const style=document.createElement('style');style.id='quietscroll-music-layout';
            style.textContent='ytm-mobile-topbar-renderer,ytm-pivot-bar-renderer,.mobile-topbar-header{display:none!important}#movie_player{position:fixed!important;inset:0!important;width:100%!important;height:100%!important;z-index:2147483646!important;background:#000!important}#movie_player .html5-video-container{position:absolute!important;inset:0!important;width:100%!important;height:100%!important}#movie_player video{position:absolute!important;inset:0!important;width:100%!important;height:100%!important;object-fit:contain!important}';
            document.documentElement.append(style);
        })()
        """, completionHandler: nil)
    }

    func deactivate() {
        saveBookmark(force: true)
        active = false
        cancelSeek()
        command(["type": "suspend", "value": true])
        webView.pauseAllMediaPlayback(completionHandler: nil)
    }
    func receive(_ message: WKScriptMessage) {
        guard message.webView === webView, message.frameInfo.isMainFrame,
              let url = message.frameInfo.request.url, site.owns(url),
              let data = message.body as? [String: Any], data["site"] as? String == site.rawValue else { return }
        if data["type"] as? String == "ready" {
            ready = true
            command(["type": "configure", "auto": status.auto, "speed": speed, "adBlock": adBlock,
                     "suspended": !active, "deadline": deadline.map { $0 as Any } ?? NSNull(),
                     "delayMs": delayMs, "clipLimit": clipLimit, "completedClips": completedClips,
                     "resumePosition": pendingResume.map { $0.payload.merging(["token": pendingResumeToken ?? ""]) { _, new in new } as Any } ?? NSNull(),
                     "panel": panelOpen, "restore": restoreTarget != nil])
            return
        }
        guard data["type"] as? String == "state" else { return }
        musicState = data
        var next = PlaybackStatus()
        next.text = String((data["status"] as? String ?? "상태 확인 중").prefix(160))
        next.auto = data["auto"] as? Bool ?? false
        next.repeating = data["repeat"] as? Bool ?? false
        next.active = data["active"] as? Bool ?? false
        next.paused = data["paused"] as? Bool ?? true
        next.blocked = data["blocked"] as? Bool ?? false
        next.timerFinished = data["timerFinished"] as? Bool ?? false
        let progress = data["progress"] as? Double ?? 0
        next.progress = progress.isFinite ? min(1, max(0, progress)) : 0
        let duration = data["duration"] as? Double ?? 0
        next.duration = duration.isFinite ? max(0, duration) : 0
        let time = data["currentTime"] as? Double ?? 0
        next.currentTime = time.isFinite ? max(0, time) : 0
        next.canSeek = data["canSeek"] as? Bool ?? false
        next.canAuto = data["canAuto"] as? Bool ?? false
        next.feed = data["feed"] as? Bool ?? false
        next.autoState = data["autoState"] as? String ?? "off"
        next.reason = data["reason"] as? String
        next.completedClips = data["completedClips"] as? Int ?? 0
        next.clipLimit = data["clipLimit"] as? Int ?? 0
        next.stopReason = data["stopReason"] as? String
        next.interactionSerial = data["interactionSerial"] as? Int ?? 0
        next.resuming = data["resuming"] as? Bool ?? false
        completedClips = next.completedClips
        if data["resumeApplied"] as? Bool == true || data["resumeCancelled"] as? Bool == true,
           let token = pendingResumeToken, data["resumeToken"] as? String == token { pendingResume = nil; pendingResumeToken = nil }
        if let value = data["clipURL"] as? String { next.clipURL = site.clipURL(value) }
        next.remaining = data["remaining"] as? Int
        deadline = data["deadline"] as? Double
        if status != next { status = next }
        if let value = data["clipURL"] as? String, let clip = site.clipURL(value) {
            if let restoreTarget {
                if clip == restoreTarget {
                    self.restoreTarget = nil
                    command(["type": "repeat", "value": true])
                }
            } else if history.last != clip {
                history.append(clip)
                if history.count > 30 { history.removeFirst() }
            }
        }
        if !active { webView.pauseAllMediaPlayback(completionHandler: nil) }
        saveBookmark()
    }
    private func saveBookmark(force: Bool = false) {
        guard status.canSeek, !status.resuming, pendingResume == nil,
              let url = status.clipURL, status.currentTime < status.duration - 0.5,
              let point = ResumePoint(url: url, seconds: status.currentTime).validated(for: site),
              force || Date().timeIntervalSince(lastBookmarkWrite) >= 3 else { return }
        guard let data = try? JSONEncoder().encode(point) else { return }
        lastBookmarkWrite = Date(); savedPosition = point
        UserDefaults.standard.set(data, forKey: "bookmark-\(site.rawValue)")
    }
    func resumeSavedPosition() {
        guard let point = savedPosition else { return }
        command(["type": "auto", "value": false]); status.auto = false; restoreTarget = nil
        if !started { activate(); return }
        pendingResume = point
        pendingResumeToken = UUID().uuidString
        webView.load(URLRequest(url: point.url))
    }
    func command(_ payload: [String: Any]) {
        if let type = payload["type"] as? String, ["auto", "playPause", "next", "previous", "seekBegin"].contains(type) { pendingResume = nil; pendingResumeToken = nil }
        guard ready, let url = webView.url, site.owns(url) else { return }
        let generation = navigationGeneration
        webView.callAsyncJavaScript("globalThis.QuietScrollPlayer?.command(command)", arguments: ["command": payload], in: nil, in: world) { [weak self] result in
            if case .failure = result {
                DispatchQueue.main.async {
                    guard let self, self.active, self.navigationGeneration == generation else { return }
                    self.status.auto = false
                    self.errorText = "재생 제어 연결이 끊겼습니다. 페이지를 새로고침해 주세요"
                }
            }
        }
    }
    func toggleAuto() {
        guard status.canAuto || status.auto else { return }
        status.auto.toggle()
        command(["type": "auto", "value": status.auto])
    }
    func toggleRepeat() { command(["type": "repeat", "value": !status.repeating]) }
    func setPanelOpen(_ open: Bool) {
        panelOpen = open
        command(["type": "panel", "value": open])
    }
    func beginSeek() {
        guard status.canSeek else { return }
        seekTarget = (navigationGeneration, status.clipURL)
        command(["type": "seekBegin"])
    }
    func seek(to fraction: Double) {
        defer { seekTarget = nil }
        guard fraction.isFinite, let target = seekTarget,
              target.generation == navigationGeneration, target.clip == status.clipURL else {
            command(["type": "seekCancel"]); return
        }
        command(["type": "seek", "fraction": min(1, max(0, fraction))])
    }
    func cancelSeek() {
        guard seekTarget != nil else { return }
        seekTarget = nil
        command(["type": "seekCancel"])
    }
    func next() { command(["type": "next"]) }
    func previous() {
        pendingResume = nil; pendingResumeToken = nil
        guard !status.blocked else { errorText = "댓글·설명을 닫고 다시 눌러 주세요"; return }
        if history.count >= 2 {
            history.removeLast()
            guard let target = history.last else { return }
            restoreTarget = target
            status.auto = false
            command(["type": "restorePending"])
            webView.load(URLRequest(url: target))
        } else { command(["type": "previous"]) }
    }
    func setSpeed(_ value: Double) {
        guard [0.75, 1, 1.25, 1.5, 2].contains(value) else { return }
        speed = value
        UserDefaults.standard.set(value, forKey: "speed-\(site.rawValue)")
        command(["type": "speed", "value": value])
    }
    func setTimer(_ minutes: Int) {
        guard [0, 10, 20, 30, 60].contains(minutes) else { return }
        command(["type": "timer", "minutes": minutes])
    }
    func setDelay(_ value: Int) {
        guard [0, 500, 1000, 2000].contains(value) else { return }
        delayMs = value; UserDefaults.standard.set(value, forKey: "delay-\(site.rawValue)")
        command(["type": "delay", "value": value])
    }
    func setClipLimit(_ value: Int) {
        guard [0, 10, 20, 30, 50].contains(value) else { return }
        clipLimit = value; completedClips = 0
        UserDefaults.standard.set(value, forKey: "limit-\(site.rawValue)")
        command(["type": "clipLimit", "value": value])
    }
    func setAdBlock(_ enabled: Bool) {
        adBlock = enabled
        UserDefaults.standard.set(enabled, forKey: "block-\(site.rawValue)")
        command(["type": "adBlock", "value": enabled])
        do { try PlayerScripts.install(on: webView.configuration.userContentController, adBlock: enabled) }
        catch { errorText = "광고 필터 파일을 불러오지 못했습니다"; return }
        if site == .youtube {
            webView.callAsyncJavaScript("globalThis.QuietScrollAdBlock?.configure(enabled)",
                                       arguments: ["enabled": enabled], in: nil, in: .page, completionHandler: nil)
        }
        applyBlocker(reload: true, completion: {})
    }
    private func applyBlocker(reload: Bool, completion: @escaping () -> Void) {
        blockerGeneration += 1
        let generation = blockerGeneration
        webView.configuration.userContentController.removeAllContentRuleLists()
        if !adBlock {
            blockerText = "광고 차단 꺼짐"
            if reload { webView.reload() }
            completion()
            return
        }
        blockerText = "광고 차단 준비 중"
        ContentBlocker.shared.prepare { [weak self] result in
            guard let self else { return }
            guard generation == self.blockerGeneration else { completion(); return }
            switch result {
            case .success(let rules):
                self.webView.configuration.userContentController.add(rules)
                self.blockerText = self.site == .youtube ? "광고 응답 필터 · 광고 서버 차단 켜짐" : "광고 서버 차단 켜짐"
            case .failure:
                self.blockerText = "광고 서버 차단 규칙 오류"
                self.errorText = "광고 서버 규칙을 적용하지 못했습니다. 메뉴에서 다시 켜 주세요"
            }
            if reload { self.webView.reload() }
            completion()
        }
    }
    func reload() { errorText = nil; restoreTarget = nil; webView.reload() }
    func goHome() { restoreTarget = nil; status.auto = false; activate(url: site.home) }
    func openClip(_ text: String) -> Bool {
        guard let url = site.clipURL(text.trimmingCharacters(in: .whitespacesAndNewlines)) else { return false }
        restoreTarget = nil
        activate(url: url)
        return true
    }
    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        webView.endEditing(true)
        guard webView === self.webView else { return }
        ready = false
        navigationGeneration += 1
        seekTarget = nil
        loading = true
        errorText = nil
        let auto = status.auto
        status = PlaybackStatus()
        status.auto = auto
        pageURL = webView.url
    }
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard webView === self.webView else { return }
        loading = false
        if !ready { status.text = "사이트에서 로그인하거나 쇼츠·릴스를 열어 주세요" }
    }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { if webView === self.webView { failed(error) } }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) { if webView === self.webView { failed(error) } }
    private func failed(_ error: Error) {
        guard (error as NSError).code != NSURLErrorCancelled else { return }
        loading = false
        status.auto = false
        restoreTarget = nil
        errorText = "페이지를 열지 못했습니다. 연결을 확인하고 새로고침해 주세요"
    }
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        guard webView === self.webView else { closeAuthentication(); return }
        ready = false
        seekTarget = nil
        status.auto = false
        status.active = false
        errorText = "웹 재생이 종료됐습니다. 새로고침하면 다시 열 수 있어요"
    }
    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = navigationAction.request.url else { decisionHandler(.cancel); return }
        if navigationAction.targetFrame?.isMainFrame == false { decisionHandler(.allow); return }
        if site.permitsNavigation(url) { decisionHandler(.allow); return }
        if navigationAction.navigationType == .linkActivated, ["https", "http"].contains(url.scheme ?? "") { externalURL = url }
        decisionHandler(.cancel)
    }
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        guard let url = navigationAction.request.url, site.permitsNavigation(url) else { return nil }
        if !site.owns(url) || !site.owns(webView.url ?? site.home) {
            closeAuthentication()
            let popup = WKWebView(frame: .zero, configuration: configuration)
            popup.navigationDelegate = self; popup.uiDelegate = self
            popup.allowsBackForwardNavigationGestures = true
            authenticationPopup = popup
            return popup // WebKit retains the original opener, method, and authentication context.
        }
        webView.load(navigationAction.request)
        return nil
    }
    func webViewDidClose(_ webView: WKWebView) {
        if webView === authenticationPopup { closeAuthentication() }
    }
    func closeAuthentication() {
        authenticationPopup?.endEditing(true)
        authenticationPopup?.stopLoading()
        authenticationPopup?.navigationDelegate = nil; authenticationPopup?.uiDelegate = nil
        authenticationPopup = nil
    }
}


/// Observes touch-down, then fails immediately so the page keeps every gesture.
@MainActor
private final class PageActivityObserver: UIGestureRecognizer {
    var observed: (() -> Void)?
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        state = .failed
        observed?()
    }
    override func canPrevent(_ preventedGestureRecognizer: UIGestureRecognizer) -> Bool { false }
    override func canBePrevented(by preventingGestureRecognizer: UIGestureRecognizer) -> Bool { false }
}

/// Public UIKit APIs only. No WKContentView swizzling or keyboard/private selectors.
@MainActor
final class WebSurface: UIView {
    let webView: WKWebView
    var keyboardChanged: ((Bool) -> Void)?
    var interacted: (() -> Void)? {
        didSet {
            let enabled = interacted != nil
            if activity.isEnabled != enabled { activity.isEnabled = enabled }
            #if DEBUG
            updateActivityDiagnostic()
            #endif
        }
    }
    private let activity = PageActivityObserver(target: nil, action: nil)
    #if DEBUG
    private var activityDiagnostic: UILabel?
    private var activityCount = 0
    private var lastActivity: TimeInterval = 0
    #endif
    private var webBottom: NSLayoutConstraint?
    var bottomExtension: CGFloat = 0 {
        didSet {
            if bottomExtension != oldValue {
                webBottom?.constant = -max(0, bottomExtension)
                setNeedsLayout()
            }
        }
    }
    private let dismissButton = UIButton(type: .system)
    private var keyboardObservers: [NSObjectProtocol] = []

    init(webView: WKWebView) {
        self.webView = webView
        super.init(frame: .zero)
        webView.removeFromSuperview()
        webView.translatesAutoresizingMaskIntoConstraints = false
        webView.scrollView.keyboardDismissMode = .interactive
        activity.cancelsTouchesInView = false
        activity.delaysTouchesBegan = false
        activity.delaysTouchesEnded = false
        activity.isEnabled = false
        activity.observed = { [weak self] in self?.pageTouched() }
        addGestureRecognizer(activity)
        // Extend the actual page behind the glass while keeping the WebView's
        // readable viewport above the controls. No snapshot or second WebView.
        let webContainer: UIView
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            let extensionView = UIBackgroundExtensionView()
            extensionView.automaticallyPlacesContentView = false
            extensionView.contentView = webView
            extensionView.translatesAutoresizingMaskIntoConstraints = false
            addSubview(extensionView)
            NSLayoutConstraint.activate([
                extensionView.leadingAnchor.constraint(equalTo: leadingAnchor),
                extensionView.trailingAnchor.constraint(equalTo: trailingAnchor),
                extensionView.topAnchor.constraint(equalTo: topAnchor),
                extensionView.bottomAnchor.constraint(equalTo: bottomAnchor)
            ])
            webContainer = extensionView
        } else {
            addSubview(webView); webContainer = self
        }
        #else
        addSubview(webView); webContainer = self
        #endif
        let bottom = webView.bottomAnchor.constraint(equalTo: webContainer.bottomAnchor)
        webBottom = bottom
        NSLayoutConstraint.activate([
            webView.leadingAnchor.constraint(equalTo: webContainer.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: webContainer.trailingAnchor),
            webView.topAnchor.constraint(equalTo: webContainer.topAnchor), bottom
        ])
        var configuration = UIButton.Configuration.filled()
        configuration.title = "키보드 닫기"
        configuration.image = UIImage(systemName: "keyboard.chevron.compact.down")
        configuration.imagePadding = 6
        configuration.baseBackgroundColor = .secondarySystemBackground
        configuration.baseForegroundColor = .label
        configuration.cornerStyle = .capsule
        dismissButton.configuration = configuration
        dismissButton.accessibilityIdentifier = "keyboard.dismiss"
        dismissButton.addTarget(self, action: #selector(dismissKeyboard), for: .touchUpInside)
        dismissButton.translatesAutoresizingMaskIntoConstraints = false
        dismissButton.isHidden = true
        addSubview(dismissButton)
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--qa-native-activity-only") {
            // This test queries native chrome only. Keep the live page and real touches,
            // but omit its remote accessibility subtree, whose snapshots can take >60s.
            // Other UI tests and all Release builds retain the page's accessibility.
            webView.accessibilityElementsHidden = true
            let label = UILabel(frame: CGRect(x: 4, y: 4, width: 1, height: 1))
            label.isAccessibilityElement = true
            label.accessibilityIdentifier = "web-native-activity"
            label.accessibilityLabel = "네이티브 터치 검사"
            label.alpha = 0.02
            activityDiagnostic = label
            addSubview(label)
            updateActivityDiagnostic()
        }
        #endif
        NSLayoutConstraint.activate([
            dismissButton.trailingAnchor.constraint(equalTo: safeAreaLayoutGuide.trailingAnchor, constant: -12),
            dismissButton.bottomAnchor.constraint(equalTo: keyboardLayoutGuide.topAnchor, constant: -8),
            dismissButton.heightAnchor.constraint(greaterThanOrEqualToConstant: 44)
        ])
        for name in [UIResponder.keyboardWillChangeFrameNotification, UIResponder.keyboardDidHideNotification] {
            keyboardObservers.append(NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] note in
                Task { @MainActor in self?.keyboardFrameChanged(note) }
            })
        }
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }
    private func keyboardFrameChanged(_ note: Notification) {
        guard let window else { return }
        let frame = (note.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? NSValue)?.cgRectValue ?? .zero
        let shown = note.name != UIResponder.keyboardDidHideNotification &&
            window.bounds.intersection(window.convert(frame, from: nil)).height > 80
        dismissButton.isHidden = !shown
        keyboardChanged?(shown)
        setNeedsLayout()
    }
    private func pageTouched() {
        #if DEBUG
        activityCount += 1
        lastActivity = Date().timeIntervalSince1970
        updateActivityDiagnostic()
        #endif
        interacted?()
    }
    #if DEBUG
    private func updateActivityDiagnostic() {
        activityDiagnostic?.accessibilityValue = "touches:\(activityCount);last:\(lastActivity);enabled:\(activity.isEnabled);callback:\(interacted != nil)"
    }
    #endif
    @objc func dismissKeyboard() {
        endEditing(true)
        webView.evaluateJavaScript("document.activeElement?.blur()", completionHandler: nil)
    }
    deinit { keyboardObservers.forEach(NotificationCenter.default.removeObserver) }
}
