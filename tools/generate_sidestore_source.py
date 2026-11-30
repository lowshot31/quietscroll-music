"""Generate the public SideStore source only from an actual verified IPA."""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import plistlib
import zipfile
from verify_distribution import verify

ROOT = Path(__file__).resolve().parents[1]
REPO = "lowshot31/quietscroll-music"


def generate(ipa: Path, tag: str):
    report = verify(ipa, "ios")
    with zipfile.ZipFile(ipa) as package:
        member = next(n for n in package.namelist() if n.startswith("Payload/") and n.count("/") == 2 and n.endswith("/Info.plist"))
        info = plistlib.loads(package.read(member))
    icon = f"https://raw.githubusercontent.com/{REPO}/main/assets/quietscroll-icon.png"
    privacy = {k: v for k, v in info.items() if k.startswith("NS") and k.endswith("UsageDescription")}
    entitlements = set()
    for path in ["iosApp/iosApp/iosApp.entitlements", "iosApp/LayaWidgets/LayaWidgets.entitlements"]:
        entitlements.update(plistlib.loads((ROOT / path).read_bytes()))
    return {
        "name": "QuietScroll",
        "identifier": "io.github.lowshot31.quietscroll.unified.source",
        "subtitle": "네이티브 음악 · YouTube · Shorts · Reels",
        "description": "Laya 기반 무손실·오프라인 음악과 QuietScroll 동영상 모드를 한 앱에 통합한 공개 GPLv3 프로젝트입니다.",
        "iconURL": icon,
        "website": f"https://github.com/{REPO}",
        "sourceURL": f"https://raw.githubusercontent.com/{REPO}/main/sidestore/source.json",
        "tintColor": "#b6c7ff",
        "apps": [{
            "name": "QuietScroll",
            "bundleIdentifier": info["CFBundleIdentifier"],
            "developerName": "lowshot31 · Laya/BitChord contributors",
            "subtitle": "음악과 쇼츠를 한 앱에서",
            "localizedDescription": "음악은 네이티브 재생으로, 동영상은 필요할 때만 실행합니다. 무손실 공급원은 실제 지원되는 곡과 사용자 브라우저 인증에 의존합니다.",
            "iconURL": icon,
            "category": "entertainment",
            "versions": [{
                "version": info["CFBundleShortVersionString"],
                "buildVersion": info["CFBundleVersion"],
                "date": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                "localizedDescription": "1.0.0 RC: 무손실·오프라인 음악과 YouTube·Shorts·Reels를 통합했습니다. 기본 배경은 정지 이미지이며 영상 모드를 닫으면 정리합니다. 개인 서명용 테스트 배포입니다. 실기기 및 공급원 인증 이후 검사가 필요한 항목은 저장소 검증 기록을 확인하세요.",
                "downloadURL": f"https://github.com/{REPO}/releases/download/{tag}/{ipa.name}",
                "size": report["bytes"],
                "sha256": report["sha256"],
                "minOSVersion": info.get("MinimumOSVersion", "17.0"),
            }],
            "appPermissions": {"entitlements": sorted(entitlements), "privacy": privacy},
        }],
        "news": [],
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ipa", type=Path)
    parser.add_argument("--tag", default="v1.0.0-rc.1")
    args = parser.parse_args()
    source = ROOT / "sidestore/source.json"
    source.parent.mkdir(parents=True, exist_ok=True)
    source.write_text(json.dumps(generate(args.ipa, args.tag), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(source)
