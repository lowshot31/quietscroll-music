"""Inspect the installed video UI on a disposable, muted Android QA device."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--adb", required=True)
parser.add_argument("--device", default="emulator-5554")
parser.add_argument("--output", type=Path, default=Path("build/video-design-qa"))
args = parser.parse_args()
args.output.mkdir(parents=True, exist_ok=True)


def adb(*values):
    return subprocess.check_output([args.adb, "-s", args.device, *values], timeout=45)


def snapshot(name):
    # A failed idle wait must never silently reuse a previous hierarchy.
    adb("shell", "rm", "-f", "/sdcard/quietscroll-ui.xml")
    result = adb("shell", "uiautomator", "dump", "/sdcard/quietscroll-ui.xml")
    assert b"dumped to:" in result, result
    target = args.output / (name + ".xml")
    adb("pull", "/sdcard/quietscroll-ui.xml", str(target))
    return list(ET.parse(target).iter("node"))


def find(nodes, field, value, prefix=False):
    matches = [n for n in nodes if (n.get(field, "").startswith(value) if prefix else n.get(field) == value)]
    assert len(matches) == 1, (field, value, len(matches))
    return matches[0]


def bounds(node):
    return list(map(int, re.findall(r"\d+", node.get("bounds"))))


def tap(node):
    x1, y1, x2, y2 = bounds(node)
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def capture(name):
    adb("shell", "screencap", "-p", "/sdcard/quietscroll-ui.png")
    adb("pull", "/sdcard/quietscroll-ui.png", str(args.output / (name + ".png")))


adb("shell", "cmd", "media_session", "volume", "--stream", "3", "--set", "0")
nodes = snapshot("android-before")
auto = find(nodes, "content-desc", "자동 스크롤,", prefix=True)
x1, _, x2, _ = bounds(nodes[0])
left, _, right, _ = bounds(auto)
assert abs((left + right) / 2 - (x1 + x2) / 2) <= 1, "Auto-scroll must be centred"
assert all(find(nodes, "text", service) is not None for service in ["YouTube", "Shorts", "Reels"])
turning_on = not any(word in auto.get("content-desc", "") for word in ["작동 중", "켜짐"])
if turning_on:
    tap(auto)
    time.sleep(1)
# Pause the video before asking UIAutomator to wait for an idle hierarchy.
# Auto-scroll stays enabled and reports its waiting state, without a moving seek bar.
if turning_on or any(n.get("content-desc") == "일시정지" for n in nodes):
    play = next(n for n in nodes if n.get("content-desc") in ["재생", "일시정지"])
    tap(play)
    time.sleep(1)
nodes = snapshot("android-auto")
auto = find(nodes, "content-desc", "자동 스크롤,", prefix=True)
assert "작동 중" in auto.get("content-desc") or "켜짐" in auto.get("content-desc"), auto.attrib
capture("android-auto")
tap(find(nodes, "content-desc", "재생 설정"))
nodes = snapshot("android-settings")
assert any("재생 설정" == n.get("text") for n in nodes), "Playback sheet must open"
capture("android-settings")
adb("shell", "input", "keyevent", "4")
nodes = snapshot("android-restored")
assert find(nodes, "content-desc", "자동 스크롤,", prefix=True).get("enabled") == "true"
capture("android-restored")
tap(find(nodes, "content-desc", "음악으로 돌아가기"))
report = {"passed": True, "silent": True, "autoScrollCentred": True,
          "autoScrollEnabled": True, "playbackSheetOpenedAndClosed": True}
(args.output / "android-result.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
print(json.dumps(report))
