import SwiftUI

/// The video browser exists only while its mode is presented.
@MainActor
final class QuietScrollVideoMode: ObservableObject {
    static let shared = QuietScrollVideoMode()
    @Published var visible = false
    private(set) var sessions: QuietScrollVideoSessions?

    func open() {
        iOSApp.audioEngine.pause()
        if sessions == nil { sessions = QuietScrollVideoSessions() }
        visible = true
    }

    func closeForMusic() {
        guard visible else { return }
        sessions?.pauseAll()
        visible = false
    }

    func shutdown() {
        sessions?.shutdown()
        sessions = nil
    }
}
