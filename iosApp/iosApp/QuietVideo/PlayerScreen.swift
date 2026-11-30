import SwiftUI
import WebKit

private struct Palette {
    let light: Bool
    let hex: String

    static var previousAccent: String {
        let prefs = UserDefaults.standard
        let key = prefs.string(forKey: "theme") == "poster" ? "accent-poster" : "accent-feed"
        return prefs.string(forKey: key) ?? ""
    }

    static func rgb(_ value: Int) -> Color {
        Color(red: Double((value >> 16) & 255) / 255,
              green: Double((value >> 8) & 255) / 255,
              blue: Double(value & 255) / 255)
    }
    static func normalized(_ input: String) -> String? {
        var digits = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if digits.hasPrefix("#") { digits.removeFirst() }
        guard digits.range(of: "^[0-9a-fA-F]{6}$", options: .regularExpression) != nil else { return nil }
        return "#" + digits.uppercased()
    }
    private var custom: Int? { Self.normalized(hex).flatMap { Int($0.dropFirst(), radix: 16) } }
    private var accentValue: Int { custom ?? (light ? 0x303136 : 0xEEEFF1) }
    var canvas: Color { Self.rgb(light ? 0xFAFAFB : 0x0F0F10) }
    var panel: Color { Self.rgb(light ? 0xFFFFFF : 0x18181A) }
    var raised: Color { Self.rgb(light ? 0xEEEFF1 : 0x232326) }
    var ink: Color { Self.rgb(light ? 0x202126 : 0xF5F6F8) }
    var muted: Color { Self.rgb(light ? 0x5D606A : 0xA8ADB8) }
    var separator: Color { (light ? Color.black : Color.white).opacity(0.10) }
    var accent: Color { Self.rgb(accentValue) }
    var header: Color { custom == nil ? canvas : accent }
    var headerInk: Color { custom == nil ? ink : onAccent }
    var headerSecondary: Color { custom == nil ? muted : onAccent }
    var onAccent: Color {
        func linear(_ shift: Int) -> Double {
            let c = Double((accentValue >> shift) & 255) / 255
            return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0) > 0.179 ? .black : .white
    }
}

private struct BrowserView: UIViewRepresentable {
    let webView: WKWebView
    var keyboardChanged: ((Bool) -> Void)? = nil
    var interacted: (() -> Void)? = nil
    func makeUIView(context: Context) -> WebSurface {
        let view = WebSurface(webView: webView)
        view.keyboardChanged = keyboardChanged
        view.interacted = interacted
        return view
    }
    func updateUIView(_ view: WebSurface, context: Context) {
        view.keyboardChanged = keyboardChanged
        view.interacted = interacted
    }
}

/// Limit live blur to the header and transport. Video content keeps its own UI.
private struct VideoGlass: ViewModifier {
    let tint: Color
    var radius: CGFloat = 26
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.colorScheme) private var scheme
    @ViewBuilder func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        if reduceTransparency || contrast == .increased {
            content.background(scheme == .dark ? Color(white: 0.10) : .white, in: shape)
                .overlay(shape.strokeBorder(tint.opacity(0.25)))
        } else {
            #if compiler(>=6.2)
            if #available(iOS 26.0, *) {
                content.glassEffect(.regular.tint(tint.opacity(0.10)), in: shape)
            } else {
                material(content, shape: shape)
            }
            #else
            material(content, shape: shape)
            #endif
        }
    }
    private func material(_ content: Content, shape: RoundedRectangle) -> some View {
        content.background(.ultraThinMaterial, in: shape)
            .background(tint.opacity(0.08), in: shape)
            .overlay(shape.strokeBorder(
                LinearGradient(colors: [.white.opacity(0.55), .white.opacity(0.06), .white.opacity(0.20)],
                               startPoint: .topLeading, endPoint: .bottomTrailing), lineWidth: 0.75))
            .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
    }
}

@MainActor
final class QuietScrollVideoSessions: ObservableObject {
    private var cached: [VideoSite: PlayerSession] = [:]
    func session(_ site: VideoSite) -> PlayerSession {
        if let session = cached[site] { return session }
        let session = PlayerSession(site: site)
        cached[site] = session
        return session
    }
    func pauseAll() {
        for session in cached.values {
            session.deactivate()
            session.webView.pauseAllMediaPlayback(completionHandler: nil)
        }
    }
    func shutdown() {
        pauseAll()
        for session in cached.values {
            session.closeAuthentication()
            session.webView.stopLoading()
            session.webView.loadHTMLString("", baseURL: nil)
            session.webView.configuration.userContentController.removeAllUserScripts()
        }
        cached.removeAll()
    }
}

@MainActor
struct QuietScrollVideoScreen: View {
    @ObservedObject var store: QuietScrollVideoSessions
    let onClose: () -> Void
    @State private var selected = VideoSite(rawValue: UserDefaults.standard.string(forKey: "last-site") ?? "youtube") ?? .youtube
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage("appearance-light") private var light = false
    @AppStorage("appearance-accent") private var accentHex = Palette.previousAccent
    private var current: PlayerSession { store.session(selected) }
    var body: some View {
        PlayerPane(session: current, light: $light, accentHex: $accentHex,
            openMusic: { BrowserLogin.shared.cancel(); store.pauseAll(); onClose() },
            choose: { open(site: $0.site, url: $0.url) },
            openLink: { value in
                guard let target = VideoSite.resolveClip(value) else { return false }
                open(site: target.site, url: target.url)
                return true
            })
            .preferredColorScheme(light ? .light : .dark)
            .tint(Palette(light: light, hex: accentHex).ink)
            .onAppear { current.activate() }
            .onReceive(BrowserLogin.shared.$revision.dropFirst()) { _ in
                if BrowserLogin.shared.importedService?.rawValue == selected.rawValue { current.reload() }
            }
            .onChange(of: scenePhase) { phase in
                if phase == .active { current.activate() } else { store.pauseAll() }
            }
    }
    private func open(site: VideoSite, url: URL) {
        if selected != site { current.deactivate(); current.webView.pauseAllMediaPlayback(completionHandler: nil); selected = site }
        current.activate(url: url)
    }
}

private enum PlayerPanel: String, Identifiable {
    case menu, playback, speed, timer, link, about, delay, count, appearance
    var id: String { rawValue }
    var title: String {
        switch self {
        case .appearance: return "화면 설정"
        case .menu: return "Voryve"
        case .playback: return "재생 설정"
        case .speed: return "재생 속도"
        case .timer: return "언제 멈출까요?"
        case .link: return "링크로 바로 보기"
        case .about: return "Voryve"
        case .delay: return "넘김 여유"
        case .count: return "영상 개수로 종료"
        }
    }
    var height: CGFloat { self == .link ? 340 : self == .about ? 430 : self == .playback ? 610 : 550 }
}

@MainActor
private struct PlayerPane: View {
    @ObservedObject var session: PlayerSession
    @Binding var light: Bool
    @Binding var accentHex: String
    @State private var draftHex = ""
    @State private var invalidHex = false
    private var palette: Palette { Palette(light: light, hex: accentHex) }
    let openMusic: () -> Void
    let choose: (PlayerDestination) -> Void
    let openLink: (String) -> Bool
    @State private var keyboardVisible = false
    @State private var focused = false
    @State private var panel: PlayerPanel?
    @State private var seekValue = 0.0
    @State private var editingSeek = false
    @State private var link = ""
    @State private var invalidLink = false
    @State private var miniVisible = false
    @State private var focusEpoch = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        GeometryReader { geometry in
            let wide = geometry.size.width > geometry.size.height
            ZStack(alignment: .topTrailing) {
                VStack(spacing: 0) {
                    if !focused { header(wide: wide) }
                    if session.isAuthenticationPage {
                        HStack(alignment: .top, spacing: 12) {
                            Text("패스키가 안 되면 Google 화면의 ‘다른 방법’으로 로그인하세요.")
                                .font(.system(size: 12)).fixedSize(horizontal: false, vertical: true)
                            Button("취소") { session.cancelAuthentication() }.font(.system(size: 13, weight: .semibold))
                        }.padding(.horizontal, 20).padding(.vertical, 8)
                    }
                    BrowserView(webView: session.webView, keyboardChanged: { keyboardVisible = $0 }, interacted: { revealMini() }).id(session.site)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .overlay(alignment: .top) {
                            if session.loading { ProgressView().progressViewStyle(.linear).tint(palette.accent).frame(height: 2).accessibilityLabel("페이지 불러오는 중") }
                        }
                    if !focused && !keyboardVisible { dock(wide: wide) }
                }
                if focused {
                    icon("arrow.down.right.and.arrow.up.left", "몰입 모드 끝내기", id: "focus.restore") { setFocus(false) }
                        .accessibilityValue(focusQAStatus)
                        .modifier(VideoGlass(tint: palette.accent, radius: 24)).padding(.top, 8).padding(.trailing, 12)
                }
            }.overlay(alignment: .bottom) {
                if focused && miniVisible && !keyboardVisible {
                    transport(compact: true).padding(8).frame(maxWidth: 360)
                        .modifier(VideoGlass(tint: palette.accent, radius: 24)).padding(12)
                }
            }
        }
        .background(palette.canvas.ignoresSafeArea()).foregroundStyle(palette.ink)
        .onAppear { seekValue = session.status.progress }
        .onChange(of: session.status.progress) { value in if !editingSeek { seekValue = value } }
        .onChange(of: session.status.interactionSerial) { _ in
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("--qa-native-activity-only") { return }
            #endif
            revealMini()
        }
        .task(id: focusEpoch) {
            guard focused, miniVisible, !UIAccessibility.isVoiceOverRunning else { return }
            try? await Task.sleep(nanoseconds: 5_000_000_000)
            if !Task.isCancelled { miniVisible = false }
        }
        .onChange(of: session.site) { _ in panel = nil; editingSeek = false; seekValue = session.status.progress }
        .onChange(of: panel) { value in
            if value != nil { session.webView.endEditing(true) }
            session.setPanelOpen(value != nil)
        }
        .onDisappear { session.cancelSeek(); session.setPanelOpen(false) }
        .sheet(isPresented: Binding(get: { panel != nil || session.authenticationPopup != nil }, set: {
            if !$0 { panel = nil; session.closeAuthentication() }
        }), onDismiss: { session.setPanelOpen(false); session.closeAuthentication() }) {
            if let popup = session.authenticationPopup {
                VStack(spacing: 0) {
                    HStack {
                        Text(session.site == .youtube ? "Google 로그인" : "Instagram 로그인").font(.headline)
                        Spacer()
                        Button("닫기") { session.closeAuthentication() }
                    }.padding()
                    Text(session.site == .youtube ? "패스키가 지원되지 않으면 Google 화면의 ‘다른 방법’을 선택하세요. Safari 로그인은 앱에 자동으로 옮겨지지 않습니다." : "서비스의 로그인 화면에서 인증해 주세요. 이 창을 닫아 취소할 수 있습니다.")
                        .font(.footnote).foregroundStyle(.secondary).padding(.horizontal).padding(.bottom, 8)
                    BrowserView(webView: popup)
                }.presentationDetents([.large]).presentationDragIndicator(.visible)
            } else {
                let selected = panel ?? .menu
                sheet(selected)
                    .presentationDetents(typeSize.isAccessibilitySize ? [.large] : [.height(selected.height), .large])
                    .presentationDragIndicator(.visible).preferredColorScheme(light ? .light : .dark).tint(palette.ink)
            }
        }
        .confirmationDialog("외부 브라우저에서 열까요?", isPresented: Binding(get: { session.externalURL != nil }, set: { if !$0 { session.externalURL = nil } })) {
            Button("Safari에서 열기") { if let url = session.externalURL { UIApplication.shared.open(url) }; session.externalURL = nil }
            Button("취소", role: .cancel) { session.externalURL = nil }
        } message: { Text(session.externalURL?.host ?? "") }
    }

    private var focusQAStatus: String {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--qa-native-activity-only") {
            return "focused:\(focused);mini:\(miniVisible);epoch:\(focusEpoch)"
        }
        #endif
        return ""
    }

    private func header(wide: Bool) -> some View {
        HStack(spacing: 4) {
            icon("music.note", "음악으로 돌아가기", id: "tab.music") { openMusic() }
            HStack(spacing: 0) {
                ForEach(PlayerDestination.allCases) { destination in
                    let selected = session.destination == destination
                    Button { session.cancelSeek(); editingSeek = false; choose(destination) } label: {
                        Text(destination.title).font(.system(size: 12, weight: selected ? .semibold : .medium))
                            .lineLimit(1).minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .foregroundStyle(selected ? palette.onAccent : palette.muted)
                            .background {
                                if selected { Capsule().fill(palette.accent) }
                            }
                    }.buttonStyle(.plain).accessibilityIdentifier("tab.\(destination.rawValue)")
                        .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }.padding(4).modifier(VideoGlass(tint: palette.accent, radius: 28))
            icon("ellipsis", "앱 메뉴", id: "app.menu") { panel = .menu }
        }.padding(.horizontal, 8).frame(height: 72).frame(maxWidth: wide ? 600 : .infinity)
            .frame(maxWidth: .infinity).foregroundStyle(palette.ink)
    }

    private func dock(wide: Bool) -> some View {
        VStack(spacing: 0) {
            if !wide {
                Text(statusLine).font(.system(size: 12)).foregroundStyle(palette.muted).lineLimit(1)
                    .frame(maxWidth: .infinity, minHeight: 20, alignment: .leading).accessibilityIdentifier("player.status")
            }
            if session.isPlaybackPage {
                if !wide { timeline }
                transport(wide: wide)
            }
        }.padding(.horizontal, 16).padding(.top, 10).padding(.bottom, 12)
            .frame(maxWidth: wide ? 760 : .infinity).frame(maxWidth: .infinity)
            .modifier(VideoGlass(tint: palette.accent, radius: 30)).padding(.horizontal, 10).padding(.top, 8).padding(.bottom, 10)
    }

    private var timeline: some View {
        HStack(spacing: 6) {
            Text(clock(editingSeek ? seekValue * session.status.duration : session.status.currentTime)).frame(width: 38, alignment: .leading)
            Slider(value: Binding(get: { editingSeek ? seekValue : session.status.progress }, set: { value in
                seekValue = value
                // VoiceOver adjusts the value without a touch-editing lifecycle.
                if !editingSeek { session.beginSeek(); session.seek(to: value) }
            }), in: 0...1) { editing in
                editingSeek = editing
                if editing { session.beginSeek() } else { session.seek(to: seekValue) }
            }.tint(palette.accent).disabled(!session.status.canSeek)
                .accessibilityLabel("영상 재생 위치").accessibilityIdentifier("player.seek")
                .accessibilityValue("\(clock(session.status.currentTime)), 전체 \(clock(session.status.duration))")
            Text(session.status.duration > 0 ? clock(session.status.duration) : "--:--").frame(width: 38, alignment: .trailing)
        }.font(.system(size: 11)).monospacedDigit().foregroundStyle(palette.muted).frame(height: 48)
    }

    private func transport(compact: Bool = false, wide: Bool = false) -> some View {
        let showNext = session.destination != .youtube
        let sideWidth: CGFloat? = wide ? nil : (showNext && !compact ? 96 : 48)
        return HStack(spacing: 4) {
            HStack(spacing: 0) {
                if wide { timeline }
                icon(session.status.paused ? "play.fill" : "pause.fill", session.status.paused ? "재생" : "일시정지", id: "player.play") {
                    revealMini(); session.command(["type": "playPause"])
                }.foregroundStyle(palette.ink).background(palette.raised, in: Circle()).disabled(!session.status.active).opacity(session.status.active ? 1 : 0.35)
            }.frame(width: sideWidth, alignment: .leading).frame(maxWidth: wide ? .infinity : nil, alignment: .leading)

            Button { revealMini(); session.toggleAuto() } label: {
                ViewThatFits(in: .horizontal) {
                    ZStack {
                        primaryWords.fixedSize(horizontal: true, vertical: false).padding(.horizontal, 22)
                        HStack {
                            Image(systemName: "arrow.down.to.line").font(.system(size: 15, weight: .medium))
                            Spacer(minLength: 0)
                            if session.status.auto { Circle().fill(palette.onAccent).frame(width: 5, height: 5) }
                        }.accessibilityHidden(true)
                    }
                    primaryWords
                }.padding(.horizontal, 6).frame(maxWidth: .infinity, minHeight: 48)
                    .foregroundStyle(session.status.auto ? palette.onAccent : palette.ink)
                    .background(session.status.auto ? palette.accent : palette.raised, in: RoundedRectangle(cornerRadius: 24))
            }.buttonStyle(.plain).disabled(!session.status.canAuto && !session.status.auto)
                .opacity(session.status.canAuto || session.status.auto ? 1 : 0.4).accessibilityIdentifier("player.primary")
                .accessibilityLabel("자동 스크롤").accessibilityValue(primarySubtitle)
                .frame(width: wide ? 148 : nil)

            HStack(spacing: 0) {
                if showNext { icon("forward.end", "다음 영상", id: "player.next") { revealMini(); session.next() }.disabled(!session.status.canAuto || session.status.blocked) }
                if !compact { icon("slider.horizontal.3", "재생 설정", id: "player.settings") { panel = .playback } }
            }.frame(width: sideWidth, alignment: .trailing).frame(maxWidth: wide ? .infinity : nil, alignment: .trailing)
        }.frame(height: 48)
    }

    private var primaryWords: some View {
        VStack(spacing: 2) {
            Text("자동 스크롤").font(.system(size: 13, weight: .semibold))
            Text(primarySubtitle).font(.system(size: 11)).foregroundStyle(session.status.auto ? palette.onAccent : palette.muted)
        }.lineLimit(1).minimumScaleFactor(0.8)
    }

    private var primarySubtitle: String {
        if session.destination == .youtube { return "쇼츠·릴스 전용" }
        if !session.status.auto { return session.status.canAuto ? "시작" : "영상 준비 중" }
        return session.status.autoState == "running" ? "작동 중" : "켜짐 · 대기"
    }
    private var statusLine: String {
        if let error = session.errorText { return error }
        if !session.status.active { return session.loading ? "영상을 불러오는 중" : session.status.text }
        if session.status.reason != nil || !session.status.canSeek || session.status.blocked { return session.status.text }
        var parts = [String]()
        if session.speed != 1 { parts.append("\(session.speed.formatted())×") }
        if session.status.repeating { parts.append("반복 중") }
        if session.clipLimit > 0 { parts.append("\(session.status.completedClips)/\(session.clipLimit)개 시청") }
        if session.status.timerFinished { parts.append("시청 종료") }
        else if let remaining = session.status.remaining { parts.append(remaining == 0 ? "이번 영상 끝에 종료" : "\(clock(Double(remaining))) 후 종료") }
        return ([session.status.text] + parts).joined(separator: "  ·  ")
    }

    private func sheet(_ selected: PlayerPanel) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(selected.title).font(.system(size: 21, weight: .semibold)).tracking(-0.5).accessibilityAddTraits(.isHeader)
                Spacer()
                icon("xmark", "닫기", id: "sheet.close") { panel = nil }
            }.padding(.leading, 24).padding(.trailing, 12).padding(.top, 16).padding(.bottom, 8)
            ScrollView { VStack(alignment: .leading, spacing: 0) { sheetRows(selected) }.padding(.horizontal, 16).padding(.bottom, 24) }.scrollDismissesKeyboard(.interactively)
        }.frame(maxWidth: .infinity, maxHeight: .infinity).background(palette.panel.ignoresSafeArea()).foregroundStyle(palette.ink)
    }

    @ViewBuilder private func sheetRows(_ selected: PlayerPanel) -> some View {
        switch selected {
        case .menu:
            note("영상에 집중하는 시간")
            if let saved = session.savedPosition {
                row("play.fill", "이어서 보기", "\(session.site.title) · \(clock(saved.seconds))부터", id: "menu.resume") { panel = nil; session.resumeSavedPosition() }
            }
            row("slider.horizontal.3", "자동 스크롤·재생 설정", "자동 스크롤 · 넘김 여유 · 시청 종료", id: "menu.playback") { panel = .playback }
            row("paintpalette", "화면 설정", light ? "라이트 · 강조색" : "다크 · 강조색", id: "menu.appearance") {
                draftHex = accentHex; invalidHex = false; panel = .appearance
            }
            row("link", "링크로 바로 보기", "유튜브 · 쇼츠 · 릴스", id: "menu.link") { invalidLink = false; panel = .link }
            row("viewfinder", "몰입 모드", "조작창을 숨기고 더 크게 보기", id: "menu.focus") { panel = nil; setFocus(true) }
            row("checkmark.shield", session.site == .youtube ? "유튜브 광고 차단" : "광고 서버 차단", session.adBlock ? "켜짐 · 이 사이트에 적용" : "꺼짐", selected: session.adBlock, id: "menu.adblock") { session.setAdBlock(!session.adBlock); panel = nil }
            row("person.crop.circle", "브라우저에서 계정 연결", "Safari의 Voryve 연결 확장이 필요해요.", id: "menu.browser-login") {
                panel = nil
                BrowserLogin.shared.begin(service: session.site.rawValue, destination: "video")
            }
            row("arrow.clockwise", "새로고침", "페이지를 다시 불러오기", id: "menu.reload") { panel = nil; session.reload() }
            row("info.circle", "앱 정보", "Voryve · 앱 자체 광고 없음", id: "menu.about") { panel = .about }
        case .appearance:
            appearanceSettings
        case .playback:
            settingGroup("재생") {
                setting("자동 스크롤", session.destination == .youtube ? "쇼츠·릴스 전용" : session.status.auto ? "켜짐" : "꺼짐", selected: session.status.auto, enabled: session.status.canAuto || session.status.auto, id: "settings.auto") { session.toggleAuto(); panel = nil }
                setting("넘김 여유", session.delayMs == 0 ? "없음" : "\(Double(session.delayMs) / 1000)초", id: "settings.delay") { panel = .delay }
                setting("재생 속도", "\(session.speed.formatted())×", id: "settings.speed") { panel = .speed }
                setting("이번 영상 반복", session.status.repeating ? "켜짐" : "꺼짐", selected: session.status.repeating, enabled: session.status.active, last: true, id: "settings.repeat") { session.toggleRepeat(); panel = nil }
            }
            settingGroup("시청 종료") {
                setting("종료 예약", timerText, id: "settings.timer") { panel = .timer }
                setting("영상 개수로 종료", session.clipLimit == 0 ? "설정 안 함" : "\(session.status.completedClips)/\(session.clipLimit)개", last: true, id: "settings.count") { panel = .count }
            }
            settingGroup("보기") {
                setting("이전 영상", "반복 재생", enabled: session.status.canAuto, id: "settings.previous") { session.previous(); panel = nil }
                setting("몰입 모드", "전체 화면", last: true, id: "settings.focus") { panel = nil; setFocus(true) }
            }
        case .speed:
            note("지금 보고 있는 사이트에 적용됩니다.")
            ForEach([0.75, 1, 1.25, 1.5, 2], id: \.self) { value in
                row("speedometer", "\(value.formatted())×", value == 1 ? "기본 속도" : nil, selected: session.speed == value, id: "speed.\(value)") { session.setSpeed(value); panel = nil }
            }
        case .timer:
            note("예약 시간이 지나도 보고 있는 영상은 끝까지 재생해요.")
            ForEach([0, 10, 20, 30, 60], id: \.self) { minutes in
                row("clock", minutes == 0 ? "예약 끄기" : "\(minutes)분 후", selected: minutes == 0 && session.status.remaining == nil, id: "timer.\(minutes)") { session.setTimer(minutes); panel = nil }
            }
        case .delay:
            note("영상이 끝난 뒤 마지막 장면을 잠깐 유지해요.")
            ForEach([0, 500, 1000, 2000], id: \.self) { value in
                row("forward.end", delayText(value), selected: session.delayMs == value, id: "delay.\(value)") { session.setDelay(value); panel = nil }
            }
        case .count:
            note("끝까지 본 쇼츠·릴스만 셉니다. 같은 영상의 반복은 한 개로 계산해요.")
            ForEach([0, 10, 20, 30, 50], id: \.self) { value in
                row("number.circle", value == 0 ? "개수 제한 끄기" : "\(value)개 보고 종료", value == session.clipLimit && value > 0 ? "\(session.status.completedClips)개 시청 · 다시 선택하면 초기화" : nil, selected: session.clipLimit == value, id: "count.\(value)") { session.setClipLimit(value); panel = nil }
            }
        case .link:
            note("유튜브 영상·쇼츠 또는 인스타 릴스 링크를 붙여넣으세요.")
            TextField("https://…", text: $link).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL).submitLabel(.go).onSubmit(submitLink)
                .padding(16).background(palette.raised, in: RoundedRectangle(cornerRadius: 16)).padding(.horizontal, 12).padding(.top, 12)
                .accessibilityLabel("영상 링크").accessibilityIdentifier("link.input")
            if invalidLink { note("유튜브 또는 인스타 릴스 링크를 확인해 주세요.") }
            Button(action: submitLink) { Label("영상 열기", systemImage: "play.fill").font(.headline).frame(maxWidth: .infinity, minHeight: 50) }
                .buttonStyle(.plain).foregroundStyle(palette.onAccent).background(palette.accent, in: Capsule()).padding(12).accessibilityIdentifier("link.open")
        case .about:
            note("앱 자체 광고·결제·분석 서버가 없습니다.")
            note("댓글·설명·입력창이나 재생 설정이 열려 있으면 자동 넘김을 기다립니다. 이전 영상으로 돌아가면 자동 넘김을 끄고 그 영상을 반복합니다.")
            note("종료 예약은 설정 시간이 지난 뒤 영상 끝에서 멈춥니다. 앱을 닫아 둔 시간도 포함됩니다.")
            note(session.blockerText)
            note("유튜브 광고 응답과 알려진 광고 서버를 차단합니다. 모든 광고나 영상에 포함된 협찬·상품 태그를 제거하지는 않습니다.")
            note("로그인은 각 사이트 화면에서 진행합니다. 사이트가 내장 브라우저 로그인을 거절할 수 있습니다.")
        }
    }

    private var appearanceSettings: some View {
        VStack(alignment: .leading, spacing: 16) {
            Picker("밝기", selection: $light) {
                Text("다크").tag(false)
                Text("라이트").tag(true)
            }.pickerStyle(.segmented).accessibilityIdentifier("appearance.mode")
            Text("강조색").font(.subheadline.weight(.medium))
            HStack(spacing: 4) {
                ForEach(["#FF8274", "#B1F5CB", "#8EBBFF", "#BB9EFB", "#FFD079"], id: \.self) { hex in
                    let sample = Palette(light: light, hex: hex)
                    Button { selectAccent(hex) } label: {
                        Circle().fill(sample.accent).frame(width: 32, height: 32)
                            .overlay(Circle().strokeBorder(palette.separator))
                            .overlay { if accentHex == hex { Image(systemName: "checkmark").foregroundStyle(sample.onAccent) } }
                            .frame(maxWidth: .infinity, minHeight: 48).contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityLabel(hex).accessibilityIdentifier("accent.\(hex)")
                        .accessibilityAddTraits(accentHex == hex ? .isSelected : [])
                }
            }
            HStack {
                TextField("#RRGGBB", text: $draftHex).font(.body.monospaced()).textInputAutocapitalization(.characters)
                    .autocorrectionDisabled().submitLabel(.done).onSubmit(applyHex)
                    .accessibilityLabel("강조색 HEX").accessibilityIdentifier("appearance.hex")
                Button("적용", action: applyHex).buttonStyle(.plain).frame(minHeight: 44).accessibilityIdentifier("appearance.apply")
            }.padding(.horizontal, 16).background(palette.raised, in: RoundedRectangle(cornerRadius: 12))
            if invalidHex { Text("여섯 자리 HEX 색상을 입력하세요.").font(.footnote).foregroundStyle(palette.muted) }
            Button("기본색 복원") { selectAccent("") }.frame(minHeight: 44).accessibilityIdentifier("appearance.reset")
        }.padding(.horizontal, 8).padding(.vertical, 12)
    }
    private func selectAccent(_ hex: String) { accentHex = hex; draftHex = hex; invalidHex = false }
    private func applyHex() {
        guard let hex = Palette.normalized(draftHex) else { invalidHex = true; return }
        selectAccent(hex)
    }
    private var timerText: String {
        guard let remaining = session.status.remaining else { return "설정 안 함" }
        return remaining == 0 ? "이번 영상 끝에 종료" : "\(clock(Double(remaining))) 후 종료"
    }
    private func submitLink() {
        if openLink(link) { panel = nil; link = ""; invalidLink = false } else { invalidLink = true }
    }
    private func setFocus(_ value: Bool) {
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) { focused = value }
        if value { revealMini() } else { focusEpoch += 1; miniVisible = false }
    }
    private func revealMini() { if focused { miniVisible = true; focusEpoch += 1 } }
    private func delayText(_ value: Int) -> String { value == 0 ? "즉시 넘김" : "\(Double(value) / 1000)초 · 마지막 장면 유지" }
    private func note(_ text: String) -> some View {
        Text(text).font(.subheadline).foregroundStyle(palette.muted).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 12).padding(.vertical, 8)
    }
    private func settingGroup<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.system(size: 12, weight: .medium)).foregroundStyle(palette.muted).padding(.leading, 14).accessibilityAddTraits(.isHeader)
            VStack(spacing: 0, content: content).background(palette.raised, in: RoundedRectangle(cornerRadius: 12))
        }.padding(.top, 12).padding(.bottom, 8)
    }
    private func setting(_ title: String, _ value: String, selected: Bool = false, enabled: Bool = true, last: Bool = false, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Text(title).font(.system(size: 15)).foregroundStyle(palette.ink).layoutPriority(1)
                Spacer(minLength: 4)
                if selected { Circle().fill(palette.ink).frame(width: 5, height: 5).accessibilityHidden(true) }
                Text(value).font(.system(size: 13)).foregroundStyle(selected ? palette.ink : palette.muted).multilineTextAlignment(.trailing)
                Image(systemName: "chevron.right").font(.system(size: 11, weight: .semibold)).foregroundStyle(palette.muted.opacity(0.6))
            }.padding(.horizontal, 16).frame(minHeight: 52).padding(.vertical, 2).contentShape(Rectangle())
                .overlay(alignment: .bottom) { if !last { Rectangle().fill(palette.separator).frame(height: 0.5).padding(.leading, 16) } }
        }.buttonStyle(.plain).disabled(!enabled).opacity(enabled ? 1 : 0.4).accessibilityIdentifier(id).accessibilityElement(children: .combine)
    }
    private func row(_ symbol: String, _ title: String, _ detail: String? = nil, selected: Bool = false, enabled: Bool = true, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 16) {
                Image(systemName: symbol).font(.system(size: 18)).frame(width: 24).foregroundStyle(palette.muted)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).font(.system(size: 15, weight: .medium))
                    if let detail { Text(detail).font(.system(size: 12)).foregroundStyle(palette.muted) }
                }.frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: selected ? "checkmark" : "chevron.right").font(.system(size: 16)).foregroundStyle(selected ? palette.ink : palette.muted)
            }.padding(.horizontal, 12).padding(.vertical, 12).frame(minHeight: 60)
                .background(selected ? palette.raised : .clear, in: RoundedRectangle(cornerRadius: 10)).contentShape(Rectangle())
        }.buttonStyle(.plain).disabled(!enabled).opacity(enabled ? 1 : 0.4).accessibilityIdentifier(id).accessibilityElement(children: .combine)
    }
    private func icon(_ symbol: String, _ label: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: symbol).font(.system(size: 19, weight: .medium)).frame(width: 48, height: 48).contentShape(Rectangle()) }
            .buttonStyle(.plain).accessibilityLabel(label).accessibilityIdentifier(id)
    }
    private func clock(_ seconds: Double) -> String {
        let total = seconds.isFinite ? Int(max(0, min(seconds, 359999))) : 0
        return total >= 3600 ? String(format: "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60) : String(format: "%d:%02d", total / 60, total % 60)
    }
}
