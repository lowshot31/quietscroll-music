"""Repeatable source contract check for the unified QuietScroll distribution."""
from pathlib import Path
import hashlib
import json
import plistlib

ROOT = Path(__file__).resolve().parents[1]


def check():
    def text(path):
        return (ROOT / path).read_text(encoding="utf-8")

    import subprocess
    import sys
    subprocess.run([sys.executable, str(ROOT / "tools/sync_player_design.py"), "--check"], check=True)
    manifest = json.loads(text("video/source-manifest.json"))
    for name, digest in manifest["resources"].items():
        for base in ["video/resources", "app/src/main/assets", "iosApp/QuietVideoResources"]:
            assert hashlib.sha256((ROOT / base / name).read_bytes()).hexdigest() == digest, (base, name)
    android = text("app/src/main/java/com/personal/quietscroll/QuietScrollVideoActivity.kt")
    assert (ROOT / "app/src/main/res/values/quietscroll_video.xml").exists()
    assert "pauseNativeMusic()" in android and "web.destroy()" in android
    assert "MusicPane" not in android and "MusicPlaybackService" not in android
    ios = text("iosApp/iosApp/QuietVideo/PlayerScreen.swift")
    assert "cached.removeAll()" in ios and 'loadHTMLString("", baseURL: nil)' in ios
    assert "MusicPlaybackSession()" not in ios and "MusicPanel(" not in ios
    assert "WebView" not in text("app/src/main/java/com/personal/quietscroll/QuietScrollVideoMode.kt").split("object QuietScrollVideoMode")[1]
    for path in ["app/src/main/java/com/music/laya/download/Downloader.kt", "sharedUi/src/iosMain/kotlin/com/music/laya/ios/IosDownloads.kt", "desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopDownloadManager.kt"]:
        assert "AudioFileValidation.requireComplete" in text(path), path
    for path in ["app/src/main/java/com/music/laya/data/AppUpdateChecker.kt", "desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopUpdateChecker.kt"]:
        assert "api.github.com/repos/lowshot31/quietscroll-music/releases/latest" in text(path), path
    assert "    DesktopPresence.install()" not in text("desktopApp/src/main/kotlin/com/music/laya/desktop/Main.kt")
    assert "AndroidPresence.install(this)" not in text("app/src/main/java/com/music/laya/LayaApplication.kt")
    assert "renewFromBrowser(" not in text("desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopAccounts.kt")
    info = plistlib.loads((ROOT / "iosApp/iosApp/Info.plist").read_bytes())
    brand = json.loads(text("assets/brand/brand.json"))
    assert info["CFBundleDisplayName"] == brand["displayName"] and "audio" in info["UIBackgroundModes"]
    assert 'applicationId = "com.personal.quietscroll"' in text("app/build.gradle.kts")
    assert "GNU GENERAL PUBLIC LICENSE" in text("LICENSE")
    assert (ROOT / "UPSTREAM.md").exists()
    print("QuietScroll source contracts passed: video-only surfaces, resource parity, download validation, IDs, privacy and license")


if __name__ == "__main__":
    check()
