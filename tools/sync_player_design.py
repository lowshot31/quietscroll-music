"""Export the music player's visual contract for native music/video and desktop video."""
from pathlib import Path
import json
import sys
ROOT = Path(__file__).resolve().parents[1]
D = json.loads((ROOT / "assets/design/player-ui.json").read_text(encoding="utf-8"))
def snake(name):
    return "".join("_" + c if c.isupper() else c for c in name).upper()
def outputs():
    kotlin = ["package com.music.laya.design", "", "// Generated from assets/design/player-ui.json. Music is the reference.", "object PlayerDesign {"]
    swift = ["import CoreGraphics", "", "// Generated from the music player's visual contract.", "enum VideoDesign {"]
    css = []
    for mode in ["dark", "light"]:
        variables = []
        for key, color in D[mode].items():
            kotlin.append(f"    const val {mode.upper()}_{key.upper()}: Long = 0xFF{color}L")
            swift.append(f"    static let {mode}{key.title()}: Int = 0x{color}")
            variables.append(f"--{key}:#{D.get('desktopDark', D[mode])[key] if mode == 'dark' else color}")
        variables += ["--accent:var(--ink)", "--on-accent:var(--canvas)", "--edge:rgb(128 128 128 / .18)", "--shine:rgb(255 255 255 / .3)"]
        selector = ":root" if mode == "dark" else ":root[data-theme=light]"
        css.append(selector + "{" + ";".join(variables) + "}")
    for group in ["glass", "metrics"]:
        for key, value in D[group].items():
            kind = "Float" if group == "glass" else "Int"
            kotlin.append(f"    const val {snake(key)}: {kind} = {value}" + ("f" if group == "glass" else ""))
            swift.append(f"    static let {key}: " + ("Double" if group == "glass" else "CGFloat") + f" = {value}")
    css.append(":root{" + ";".join("--" + "".join("-" + c.lower() if c.isupper() else c for c in key) + ":" + str(value) + "px" for key, value in D["metrics"].items()) + "}")
    kotlin += ["}", ""]
    swift += ["}", ""]
    return {
        "shared/src/commonMain/kotlin/com/music/laya/design/PlayerDesign.kt":"\n".join(kotlin),
        "iosApp/iosApp/QuietVideo/VideoDesign.swift":"\n".join(swift),
        "video/desktop/player-design.css":"\n".join(css)+"\n",
    }
for name, value in outputs().items():
    path = ROOT / name
    if "--check" in sys.argv:
        assert path.exists() and path.read_text(encoding="utf-8") == value, name
    else:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(value, encoding="utf-8")
print("Music/video visual contract verified" if "--check" in sys.argv else "Music/video visual contract exported")
