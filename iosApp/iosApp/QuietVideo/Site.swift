import Foundation

enum VideoSite: String, CaseIterable, Identifiable {
    case youtube, instagram
    var id: String { rawValue }
    var title: String { self == .youtube ? "쇼츠" : "릴스" }
    var symbol: String { self == .youtube ? "play.rectangle.fill" : "camera.fill" }
    var home: URL {
        URL(string: self == .youtube ? "https://m.youtube.com/shorts/" : "https://www.instagram.com/reels/")!
    }
    func owns(_ url: URL) -> Bool {
        guard url.scheme == "https", let host = url.host?.lowercased() else { return false }
        return self == .youtube ? ["youtube.com", "www.youtube.com", "m.youtube.com"].contains(host) :
            ["instagram.com", "www.instagram.com"].contains(host)
    }
    func permitsNavigation(_ url: URL) -> Bool {
        if owns(url) { return true }
        guard url.scheme == "https", let host = url.host?.lowercased() else { return false }
        // Authentication is allowed, but receives no playback commands or bridge data.
        return self == .youtube ? ["accounts.google.com", "consent.youtube.com", "consent.google.com"].contains(host) :
            ["www.facebook.com", "m.facebook.com", "accountscenter.instagram.com"].contains(host)
    }
    func clipURL(_ value: String) -> URL? {
        guard let url = URL(string: value), url.scheme == "https" else { return nil }
        if self == .youtube && url.host?.lowercased() == "youtu.be" {
            let identifier = url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            guard identifier.range(of: "^[A-Za-z0-9_-]+$", options: .regularExpression) != nil else { return nil }
            return URL(string: "https://m.youtube.com/watch?v=\(identifier)")
        }
        guard owns(url) else { return nil }
        if self == .youtube && url.path == "/watch" {
            guard let identifier = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "v" })?.value,
                  identifier.range(of: "^[A-Za-z0-9_-]+$", options: .regularExpression) != nil else { return nil }
            return URL(string: "https://m.youtube.com/watch?v=\(identifier)")
        }
        let pattern = self == .youtube ? "^/shorts/[A-Za-z0-9_-]+/?$" : "^/reels?/[A-Za-z0-9_-]+/?$"
        guard url.path.range(of: pattern, options: .regularExpression) != nil else { return nil }
        var parts = URLComponents(url: url, resolvingAgainstBaseURL: false)
        parts?.query = nil
        parts?.fragment = nil
        return parts?.url
    }

    static func resolveClip(_ value: String) -> (site: VideoSite, url: URL)? {
        let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
        for site in allCases { if let url = site.clipURL(text) { return (site, url) } }
        return nil
    }
}

enum PlayerDestination: String, CaseIterable, Identifiable {
    case youtube, shorts, reels
    var id: String { rawValue }
    var title: String { self == .youtube ? "YouTube" : self == .shorts ? "Shorts" : "Reels" }
    var site: VideoSite { self == .reels ? .instagram : .youtube }
    var url: URL { self == .youtube ? URL(string: "https://m.youtube.com/")! : site.home }
}

struct PlaybackStatus: Equatable {
    var text = "영상을 불러오는 중"
    var auto = false
    var repeating = false
    var active = false
    var paused = true
    var blocked = false
    var progress = 0.0
    var currentTime = 0.0
    var duration = 0.0
    var canSeek = false
    var canAuto = false
    var clipURL: URL?
    var remaining: Int?
    var timerFinished = false
    var feed = false
    var autoState = "off"
    var reason: String?
    var completedClips = 0
    var clipLimit = 0
    var stopReason: String?
    var interactionSerial = 0
    var resuming = false
}

struct ResumePoint: Codable, Equatable {
    let url: URL
    let seconds: Double
    func validated(for site: VideoSite) -> ResumePoint? {
        guard let normalized = site.clipURL(url.absoluteString), seconds.isFinite, seconds >= 0, seconds < 360000 else { return nil }
        return ResumePoint(url: normalized, seconds: seconds)
    }
    var payload: [String: Any] { ["url": url.absoluteString, "seconds": seconds] }
}
