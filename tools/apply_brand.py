"""Export the selected generated artwork and apply the product's display identity.

Requires Pillow. Package identifiers, data folders, URL handlers and upstream
attributions retain their existing identities so installed data stays accessible.
"""
import json
from pathlib import Path
import re
import shutil
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
BRAND = json.loads((ROOT / "assets/brand/brand.json").read_text(encoding="utf-8"))
NAME = BRAND["displayName"]
V_PATH = "M12,30 C28,25 42,27 49,42 L68,80 C71,86 77,86 80,79 L104,30 C91,26 82,28 76,40 L65,62 L51,35 C44,23 26,24 12,30 Z"


def write(name, text):
    path = ROOT / name
    path.parent.mkdir(parents=True, exist_ok=True)
    if not path.exists() or path.read_text(encoding="utf-8") != text:
        path.write_text(text, encoding="utf-8", newline="\n")


def replace(name, pairs):
    path = ROOT / name
    text = path.read_text(encoding="utf-8")
    for before, after in pairs:
        text = text.replace(before, after)
    write(name, text)


def png(image, name, size):
    path = ROOT / name
    path.parent.mkdir(parents=True, exist_ok=True)
    image.resize((size, size), Image.Resampling.LANCZOS).save(path)


def apply():
    tile = Image.open(ROOT / BRAND["icon"]).convert("RGB")
    mark = Image.open(ROOT / BRAND["foreground"]).convert("RGBA")
    png(tile, "iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon.png", 1024)
    png(tile, "desktopApp/packaging/icons/AppIcon.png", 1024)
    tile.save(ROOT / "desktopApp/packaging/icons/AppIcon.ico", sizes=[(16,16),(24,24),(32,32),(48,48),(64,64),(128,128),(256,256)])
    tile.save(ROOT / "desktopApp/packaging/icons/AppIcon.icns")
    # Keep the Compose resource identifier while replacing the old vector artwork.
    old = ROOT / "desktopApp/src/main/composeResources/drawable/logo.svg"
    if old.exists():
        old.unlink()
    png(tile, "desktopApp/src/main/composeResources/drawable/logo.png", 512)
    png(mark, "video/desktop/voryve-mark.png", 128)
    png(tile, "video/desktop/voryve-icon.png", 256)
    for size in [48,128]:
        png(tile, f"assets/brand/extension-icon-{size}.png", size)
    for style in ["default", "liquid_glass", "liquid_glass_dark"]:
        png(tile, f"sharedUi/src/commonMain/composeResources/drawable/ios_icon_{style}.png", 256)
    for folder in ["AppIcon-LiquidGlass.icon", "AppIcon-LiquidGlassDark.icon"]:
        base = ROOT / "iosApp/iosApp" / folder
        png(mark, str((base / "Assets/voryve-mark.png").relative_to(ROOT)), 1024)
        config = json.loads((base / "icon.json").read_text())
        layer = config["groups"][0]["layers"][0]
        layer["image-name"] = "voryve-mark.png"
        layer["position"]["scale"] = 0.9
        write(str((base / "icon.json").relative_to(ROOT)), json.dumps(config, indent=2) + "\n")
    for density, size in {"mdpi":48,"hdpi":72,"xhdpi":96,"xxhdpi":144,"xxxhdpi":192}.items():
        for name in ["ic_launcher", "ic_launcher_round"]:
            target = ROOT / f"app/src/main/res/mipmap-{density}/{name}.webp"
            tile.resize((size,size),Image.Resampling.LANCZOS).save(target, lossless=True)
        for target in (ROOT / f"app/src/main/res/mipmap-{density}").glob("*_foreground.png"):
            existing_size = Image.open(target).size[0]
            canvas = Image.new("RGBA", (existing_size, existing_size))
            inset_mark = mark.resize((int(existing_size*.70),)*2,Image.Resampling.LANCZOS)
            canvas.alpha_composite(inset_mark, ((existing_size-inset_mark.width)//2,)*2)
            canvas.save(target)
    canvas = Image.new("RGBA", (432,432))
    inset_mark = mark.resize((302,302),Image.Resampling.LANCZOS)
    canvas.alpha_composite(inset_mark,(65,65))
    target = ROOT / "app/src/main/res/drawable-nodpi/voryve_adaptive_foreground.png"
    target.parent.mkdir(exist_ok=True)
    canvas.save(target)
    write("app/src/main/res/drawable/ic_launcher_foreground.xml", '''<bitmap xmlns:android="http://schemas.android.com/apk/res/android" android:src="@drawable/voryve_adaptive_foreground" android:gravity="fill" android:filter="true" />
''')
    write("app/src/main/res/drawable/ic_launcher_background.xml", '''<shape xmlns:android="http://schemas.android.com/apk/res/android"><solid android:color="#191212" /></shape>
''')
    vector = f'''<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="128" android:viewportHeight="128"><path android:fillColor="#FFFFFFFF" android:pathData="{V_PATH}" /></vector>\n'''
    for name in ["voryve_monochrome", "ic_notification_logo", "ic_logo"]:
        write(f"app/src/main/res/drawable/{name}.xml", vector)
    for module in ["sharedUi", "desktopUi"]:
        write(f"{module}/src/commonMain/composeResources/drawable/ic_logo.xml", vector)
    for icon in (ROOT / "app/src/main/res/mipmap-anydpi").glob("*.xml"):
        text = icon.read_text(encoding="utf-8")
        text = re.sub(r'(<monochrome android:drawable=")[^"]+', r'\1@drawable/voryve_monochrome', text)
        write(str(icon.relative_to(ROOT)), text)
    # Product strings, not upstream server/provider names or persistent file paths.
    for base in ["app/src/main/res", "sharedUi/src/commonMain/composeResources", "desktopUi/src/commonMain/composeResources"]:
        for path in (ROOT / base).glob("values*/strings.xml"):
            text = path.read_text(encoding="utf-8")
            def product(match):
                if any(key in match[1] for key in ["official_server", "copyright", "license", "upstream", "contributor"]) or "Music/Laya" in match[2]:
                    return match[0]
                return match[0].replace(match[2],match[2].replace("QuietScroll",NAME).replace("Laya",NAME))
            text = re.sub(r'<string\b[^>]*name="([^"]+)"[^>]*>(.*?)</string>', product, text, flags=re.S)
            write(str(path.relative_to(ROOT)),text)
    replace("app/src/main/AndroidManifest.xml",[("@drawable/quietscroll_launcher","@mipmap/ic_launcher"),('android:label="Laya ',f'android:label="{NAME} ')])
    replace("iosApp/LayaWidgets/ColorWidgets.swift", [(': "Laya"\n', f': "{NAME}"\n')])
    replace("iosApp/LayaWidgets/LayaWidgets.swift", [('around you with Laya.', f'around you with {NAME}.')])
    replace("app/build.gradle.kts",[('"Laya Dev"',f'"{NAME} Dev"')])
    for name in ["iosApp/iosApp/Info.plist","iosApp/LayaWidgets/Info.plist"]:
        replace(name,[("<string>QuietScroll</string>",f"<string>{NAME}</string>"),("<string>Laya</string>",f"<string>{NAME}</string>"),("<string>Laya ",f"<string>{NAME} ")])
    desktop = "desktopApp/src/main/kotlin/com/music/laya/desktop/"
    replace(desktop+"Main.kt", [('title = "QuietScroll",',f'title = "{NAME}",'),('DesktopWindowsFrame.install("QuietScroll")',f'DesktopWindowsFrame.install("{NAME}")')])
    for file in ["DesktopMiniPlayerWindow.kt","DesktopPictureInPicture.kt","DesktopAwtTray.kt","DesktopStatusNotifier.kt","DesktopMpris.kt","DesktopApp.kt"]:
        replace(desktop+file,[('"Laya"',f'"{NAME}"'), ('"Laya $',f'"{NAME} $')])
    replace("desktopApp/build.gradle.kts",[(f'{key} = "QuietScroll"',f'{key} = "{NAME}"') for key in ["packageName","dockName","menuGroup"]]+[('description = if (targetOs == "windows") "Laya" else "Aesthetic YouTube Music client"',f'description = "{NAME} music and video player"')])
    replace("video/desktop/index.html",[("QuietScroll",NAME),("img-src 'none'","img-src 'self'"),('<span data-icon="mark"></span>', '<img class="brand-image" src="voryve-mark.png" alt="">')])
    replace("video/desktop/main.cjs",[("app.setName('QuietScroll')",f"app.setName('{NAME}')"),("title:'QuietScroll · 동영상'",f"title:'{NAME} · 동영상'")])
    replace("iosApp/iosApp/QuietVideo/PlayerScreen.swift",[( 'return "QuietScroll"',f'return "{NAME}"'),('"QuietScroll ·',f'"{NAME} ·')])
    replace(".github/workflows/quietscroll-build.yml",[("main/app/QuietScroll","main/app/"+NAME)])
    print(f"Applied {NAME} display identity and platform icons; application IDs and stored data keys retained")


if __name__ == "__main__":
    apply()
