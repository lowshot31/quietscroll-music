"""Reapply the small, reviewable product patch after updating the Laya base."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]


def patch(name, before, after):
    path = ROOT / name
    text = path.read_text(encoding="utf-8")
    if before == after:
        return
    if before not in text:
        if after in text:
            return
        raise RuntimeError(f"Upstream changed: {name}: {before[:70]}")
    path.write_text(text.replace(before, after), encoding="utf-8")


def configure():
    patch("build.gradle.kts", 'extra["layaVersionName"] = "1.9.7"', 'extra["layaVersionName"] = "1.0.0"')
    patch("build.gradle.kts", 'extra["layaVersionCode"] = 49', 'extra["layaVersionCode"] = 21')
    patch("build.gradle.kts", 'extra["layaBetaSuffix"] = ""', 'extra["layaBetaSuffix"] = "rc.1"')
    patch("app/build.gradle.kts", 'applicationId = "com.music.laya"', 'applicationId = "com.personal.quietscroll"')
    patch("app/build.gradle.kts", 'applicationId = "com.dev.laya"', 'applicationId = "com.personal.quietscroll.dev"')
    # Namespace and class names retain their upstream identity; application IDs do not.
    for path in (ROOT / "app/src/main/res").glob("values*/strings.xml"):
        text = path.read_text(encoding="utf-8")
        text = re.sub(r'(<string name="app_name">).*?(</string>)', r'\1QuietScroll\2', text)
        path.write_text(text, encoding="utf-8")
    patch("iosApp/project.yml", 'MARKETING_VERSION: "1.9.7"', 'MARKETING_VERSION: "1.0.0"')
    patch("iosApp/project.yml", 'CURRENT_PROJECT_VERSION: "76"', 'CURRENT_PROJECT_VERSION: "21"')
    patch("iosApp/project.yml", 'PRODUCT_NAME: Laya\n', 'PRODUCT_NAME: QuietScroll\n')
    patch("iosApp/project.yml", 'PRODUCT_BUNDLE_IDENTIFIER: com.music.laya\n', 'PRODUCT_BUNDLE_IDENTIFIER: com.personal.quietscroll\n')
    patch("iosApp/project.yml", 'PRODUCT_BUNDLE_IDENTIFIER: com.music.laya.widgets', 'PRODUCT_BUNDLE_IDENTIFIER: com.personal.quietscroll.widgets')
    patch("iosApp/iosApp/Info.plist", '<string>Laya</string>', '<string>QuietScroll</string>')
    for name in ["iosApp/iosApp/iosApp.entitlements", "iosApp/LayaWidgets/LayaWidgets.entitlements"]:
        patch(name, "group.com.music.laya", "group.com.personal.quietscroll")
    patch("iosApp/Shared/LayaAppIdentity.swift", '?? "group.com.music.laya"', '?? "group.com.personal.quietscroll"')
    patch("desktopApp/build.gradle.kts", 'packageName = "Laya"', 'packageName = "QuietScroll"')
    patch("desktopApp/build.gradle.kts", 'menuGroup = "Laya"', 'menuGroup = "QuietScroll"')
    patch("desktopApp/build.gradle.kts", 'dockName = "Laya"', 'dockName = "QuietScroll"')
    patch("desktopApp/src/main/kotlin/com/music/laya/desktop/Main.kt", 'title = "Laya",', 'title = "QuietScroll",')
    patch("desktopApp/src/main/kotlin/com/music/laya/desktop/Main.kt", 'DesktopWindowsFrame.install("Laya")', 'DesktopWindowsFrame.install("QuietScroll")')
    patch("desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopPersistence.kt", 'node("com.music.laya.desktop")', 'node("com.personal.quietscroll.desktop")')
    patch("desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopMediaCache.kt", 'Path.of(state, "laya", "media")', 'Path.of(state, "quietscroll", "media")')
    patch("desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopDownloadManager.kt", '"Music", "Laya"', '"Music", "QuietScroll"')
    for name in ["app/src/main/java/com/music/laya/data/AppUpdateChecker.kt", "desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopUpdateChecker.kt"]:
        patch(name, "api.github.com/repos/impin2rex/Laya/releases/latest", "api.github.com/repos/lowshot31/quietscroll-music/releases/latest")
    # No anonymous per-install presence pings in this fork.
    patch("desktopApp/src/main/kotlin/com/music/laya/desktop/Main.kt", "    DesktopPresence.install()", "    // QuietScroll does not send installation-presence pings.")
    patch("app/src/main/java/com/music/laya/LayaApplication.kt", "        com.music.laya.data.presence.AndroidPresence.install(this)", "        // QuietScroll does not send installation-presence pings.")
    # An expired stored login becomes signed-out. Browser credential reads require an explicit UI action.
    accounts_path = ROOT / "desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopAccounts.kt"
    accounts = accounts_path.read_text(encoding="utf-8")
    start = accounts.index('        DesktopTrackLog.log("the stored session has expired;')
    end = accounts.index("\n    }", start)
    accounts = accounts[:start] + '        DesktopTrackLog.log("the stored session has expired; sign in again from Accounts")\n        DesktopYouTubeAuth.adopt(null)\n        return null' + accounts[end:]
    if "    /** Reads the source browser's cookies again" in accounts:
        start = accounts.index("    /** Reads the source browser's cookies again")
        end = accounts.index("    /** Puts the chosen account and channel", start)
        accounts = accounts[:start] + accounts[end:]
    accounts_path.write_text(accounts, encoding="utf-8")
    # Wi-Fi can prefer lossless; mobile-data playback does not silently download large FLAC files.
    patch("shared/src/commonMain/kotlin/com/music/laya/data/settings/AppSettings.kt", 'val audioQualityCellular = MutableStateFlow(AudioQuality.LOSSLESS)', 'val audioQualityCellular = MutableStateFlow(AudioQuality.HIGH)')
    patch("shared/src/commonMain/kotlin/com/music/laya/data/settings/AppSettings.kt", 'val stored = prefs.getString(key, null) ?: return AudioQuality.LOSSLESS', 'val stored = prefs.getString(key, null) ?: return if (key == KEY_QUALITY_CELLULAR) AudioQuality.HIGH else AudioQuality.LOSSLESS')
    patch('shared/src/commonMain/kotlin/com/music/laya/data/settings/AppSettings.kt', 'val animatedCanvas = MutableStateFlow(true)', 'val animatedCanvas = MutableStateFlow(false)')
    patch('shared/src/commonMain/kotlin/com/music/laya/data/settings/AppSettings.kt', 'prefs.getBoolean(KEY_ANIMATED_CANVAS, true)', 'prefs.getBoolean(KEY_ANIMATED_CANVAS, false)')
    patch('desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopApp.kt', 'persistence.boolean("animated_canvas", true)', 'persistence.boolean("animated_canvas", false)')
    patch('desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopPlayerHost.kt', 'override val animatedCanvas = MutableStateFlow(true)', 'override val animatedCanvas = MutableStateFlow(false)')
    patch("shared/src/commonMain/kotlin/com/music/laya/data/settings/AppSettings.kt", "val onboardingComplete = MutableStateFlow(false)", "val onboardingComplete = MutableStateFlow(true)")
    patch("shared/src/commonMain/kotlin/com/music/laya/data/settings/AppSettings.kt", "prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)", "prefs.getBoolean(KEY_ONBOARDING_COMPLETE, true)")
    # The smoke harness controls this process-local flag, never the user's system volume.
    patch("desktopApp/src/main/kotlin/com/music/laya/desktop/DesktopAudioEngine.kt", 'sink.gain = volume', 'sink.gain = if (System.getenv("QUIETSCROLL_QA_MUTE") == "1") 0f else volume')
    # Only our manual workflow is active. Preserve upstream workflows as reference text.
    references = ROOT / "docs/upstream-workflows"
    references.mkdir(parents=True, exist_ok=True)
    for path in (ROOT / ".github/workflows").glob("*.yml"):
        if path.name == "quietscroll-build.yml":
            continue
        target = references / (path.name + ".txt")
        assert path.resolve().is_relative_to(ROOT) and target.resolve().is_relative_to(ROOT)
        if not target.exists():
            path.rename(target)


if __name__ == "__main__":
    if (ROOT / "assets/brand/brand.json").exists():
        raise SystemExit("Upstream bootstrap is already applied. Use tools/apply_brand.py for the current product.")
    configure()
    print("QuietScroll product patch applied")
