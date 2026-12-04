"""Package the same connection code for Safari and Firefox without remote scripts."""
from pathlib import Path
import copy
import json
import shutil
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SHARED = ROOT / "browser-extension/shared"


def build():
    common = {
        "manifest_version": 3, "name": "Voryve 연결", "version": "1.0.0",
        "description": "사용자가 확인한 YouTube·Instagram 계정을 현재 기기의 Voryve 앱에 연결합니다.",
        "permissions": ["cookies", "storage", "activeTab"],
        "host_permissions": ["https://lowshot31.github.io/quietscroll-music/connect/*"],
        "optional_host_permissions": ["https://*.youtube.com/*", "https://*.instagram.com/*"],
        "action": {"default_popup": "popup.html", "default_icon": "extension-icon-48.png"},
        "icons": {"48": "extension-icon-48.png", "128": "extension-icon-128.png"},
        "content_scripts": [{"matches": ["https://lowshot31.github.io/quietscroll-music/connect/*"],
            "run_at": "document_start", "js": ["protocol.js", "connect-content.js"]}],
        "content_security_policy": {"extension_pages": "script-src 'self'; object-src 'none'; connect-src 'none'"},
    }
    for platform, target in [
        ("safari", ROOT / "iosApp/VoryveBrowserExtension/Resources"),
        ("firefox", ROOT / "browser-extension/firefox"),
    ]:
        target.mkdir(parents=True, exist_ok=True)
        for source in SHARED.iterdir():
            if source.is_file():
                shutil.copyfile(source, target / source.name)
        manifest = copy.deepcopy(common)
        (target / "platform.js").write_text("const VORYVE_PLATFORM=" + json.dumps("safari" if platform == "safari" else "firefox-android") + ";\n", encoding="utf-8")
        if platform == "safari":
            manifest["permissions"].append("nativeMessaging")
        manifest["background"] = {"scripts": ["protocol.js", "background.js"], "persistent": False}
        if platform == "firefox":
            manifest["browser_specific_settings"] = {"gecko": {
                "id": "voryve-connection@lowshot31.github.io", "strict_min_version": "128.0",
                "data_collection_permissions": {"required": ["authenticationInfo"]},
            }}
        (target / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        for size in [48, 128]:
            # Already exported by apply_brand.py; packaging does not require Pillow in CI.
            shutil.copyfile(ROOT / f"assets/brand/extension-icon-{size}.png", target / f"extension-icon-{size}.png")
    out = ROOT / "build/browser-extension"
    out.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out / "Voryve-connection-Firefox-unsigned.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        for source in sorted((ROOT / "browser-extension/firefox").iterdir()):
            archive.write(source, source.name)
    print("Safari bundle resources and unsigned Firefox developer package built. Firefox release installation requires Mozilla signing.")


if __name__ == "__main__":
    build()
