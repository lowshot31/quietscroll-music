"""Port the existing QuietScroll video engine without its legacy music player."""
from pathlib import Path
import argparse
import hashlib
import json
import re
import shutil

ROOT = Path(__file__).resolve().parents[1]


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def sync(source):
    source = source.resolve()
    resources = ["player-core.js", "site-adapters.js", "player-bridge.js", "youtube-adblock.js", "content-blockers.json"]
    for name in resources:
        original = source / "ios/QuietScroll/Resources" / name
        for directory in ["video/resources", "app/src/main/assets", "iosApp/QuietVideoResources"]:
            target = ROOT / directory / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(original.read_bytes().replace(b"\r\n", b"\n"))

    android = source / "android/app/src/main/java/com/personal/quietscroll"
    target = ROOT / "app/src/main/java/com/personal/quietscroll"
    target.mkdir(parents=True, exist_ok=True)
    write(target / "PlayerChrome.kt", (android / "PlayerChrome.kt").read_text(encoding="utf-8").replace("package com.personal.quietscroll", "package com.personal.quietscroll\n\nimport com.music.laya.R", 1))
    for name in ["sheet_enter.xml", "sheet_exit.xml"]:
        destination = ROOT / "app/src/main/res/anim" / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source / "android/app/src/main/res/anim" / name, destination)
    write(ROOT / "app/src/main/res/values/quietscroll_video.xml", '''<resources>
    <style name="QuietSheetAnimation">
        <item name="android:windowEnterAnimation">@anim/sheet_enter</item>
        <item name="android:windowExitAnimation">@anim/sheet_exit</item>
    </style>
</resources>
''')
    text = (android / "MainActivity.kt").read_text(encoding="utf-8")
    text = text.replace("class MainActivity : Activity()", "class QuietScrollVideoActivity : Activity()")
    text = text.replace("this@MainActivity", "this@QuietScrollVideoActivity")
    start = text.index("    private var music: MusicPane?")
    end = text.index("    private val adBlockScript", start)
    text = text[:start] + text[end:]
    text = re.sub(r'^.*musicBound = bindService.*\n', '', text, flags=re.M)
    start = text.index("    private fun openMusic()")
    end = text.index("    private fun previous()", start)
    text = text[:start] + "    private fun openMusic() { finish() }\n" + text[end:]
    text = re.sub(r'^.*(?:music\?\.|musicService\?|musicService = null|if \(musicBound\)|closeMusic\(false\)|music != null ->).*\n', '', text, flags=re.M)
    text = text.replace(" || music != null", "").replace("(music != null)", "false")
    text = text.replace("        super.onCreate(savedInstanceState)\n", "        super.onCreate(savedInstanceState)\n        pauseNativeMusic()\n", 1)
    # A short-lived controller pauses the existing foreground service; it never creates another audio engine.
    position = text.index("    private val adBlockScript")
    controller = '''    private var pauseController: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null
    private fun pauseNativeMusic() {
        val token = androidx.media3.session.SessionToken(this,
            ComponentName(this, com.music.laya.playback.PlaybackService::class.java))
        val future = androidx.media3.session.MediaController.Builder(this, token).buildAsync()
        pauseController = future
        future.addListener({
            runCatching { if (!isFinishing && !isDestroyed) future.get().pause() }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
    }

'''
    text = text[:position] + controller + text[position:]
    text = text.replace("    override fun onDestroy() {", "    override fun onDestroy() {\n        pauseController?.let { androidx.media3.session.MediaController.releaseFuture(it) }; pauseController = null")
    assert "MusicPane" not in text and "MusicPlaybackService" not in text and "music?." not in text
    write(target / "QuietScrollVideoActivity.kt", text)

    ios = source / "ios/QuietScroll"
    target = ROOT / "iosApp/iosApp/QuietVideo"
    target.mkdir(parents=True, exist_ok=True)
    for name in ["Site.swift", "ContentBlocker.swift", "PlayerScripts.swift", "PlayerSession.swift"]:
        shutil.copyfile(ios / name, target / name)
    text = (ios / "PlayerScreen.swift").read_text(encoding="utf-8")
    start = text.index("@MainActor\nstruct PlayerScreen: View {")
    end = text.index("private enum PlayerPanel", start)
    root = '''@MainActor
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
    @Environment(\\.scenePhase) private var scenePhase
    @AppStorage("appearance-light") private var light = false
    @AppStorage("appearance-accent") private var accentHex = Palette.previousAccent
    private var current: PlayerSession { store.session(selected) }
    var body: some View {
        PlayerPane(session: current, light: $light, accentHex: $accentHex,
            openMusic: { store.pauseAll(); onClose() },
            choose: { open(site: $0.site, url: $0.url) },
            openLink: { value in
                guard let target = VideoSite.resolveClip(value) else { return false }
                open(site: target.site, url: target.url)
                return true
            })
            .preferredColorScheme(light ? .light : .dark)
            .tint(Palette(light: light, hex: accentHex).ink)
            .onAppear { current.activate() }
            .onChange(of: scenePhase) { phase in
                if phase == .active { current.activate() } else { store.pauseAll() }
            }
    }
    private func open(site: VideoSite, url: URL) {
        if selected != site { current.deactivate(); current.webView.pauseAllMediaPlayback(completionHandler: nil); selected = site }
        current.activate(url: url)
    }
}

'''
    text = text[:start] + root + text[end:]
    text = text.replace('icon("music.note", "Music", id: "tab.music")', 'icon("music.note", "음악으로", id: "tab.music")')
    assert "MusicPanel(" not in text and "MusicPlaybackSession(" not in text
    write(target / "PlayerScreen.swift", text)
    manifest = {name: hashlib.sha256((ROOT / "video/resources" / name).read_bytes()).hexdigest() for name in resources}
    write(ROOT / "video/source-manifest.json", json.dumps({"origin": "QuietScroll video engine", "resources": manifest}, indent=2) + "\n")


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--source", required=True, type=Path)
    sync(args.parse_args().source)
    print("Video-only Android/iOS sources and playback resources synchronized")
