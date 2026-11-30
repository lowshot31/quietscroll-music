"""Check the built distribution, including the video surface, before publication."""
import argparse
import hashlib
import json
from pathlib import Path
import plistlib
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def verify(path, platform):
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        required = []
        if platform == "android":
            required = ["AndroidManifest.xml", "classes.dex"]
            manifest = json.loads((ROOT / "video/source-manifest.json").read_text())
            for name, digest in manifest["resources"].items():
                member = "assets/" + name
                assert hashlib.sha256(archive.read(member)).hexdigest() == digest, member
                required.append(member)
            dex = [n for n in names if n.startswith("classes") and n.endswith(".dex")]
            assert any(b"QuietScrollVideoActivity" in archive.read(n) for n in dex), "Missing native video activity"
        elif platform == "ios":
            info = next(n for n in names if n.startswith("Payload/") and n.count("/") == 2 and n.endswith("/Info.plist"))
            prefix = info.removesuffix("Info.plist")
            metadata = plistlib.loads(archive.read(info))
            assert metadata["CFBundleIdentifier"] == "com.personal.quietscroll"
            assert "audio" in metadata.get("UIBackgroundModes", [])
            assert metadata["CFBundleShortVersionString"] == "1.0.0"
            assert not any(n.endswith("embedded.mobileprovision") for n in names), "Unexpected account provisioning profile"
            required = [prefix + metadata["CFBundleExecutable"]]
            manifest = json.loads((ROOT / "video/source-manifest.json").read_text())
            for name, digest in manifest["resources"].items():
                member = prefix + name
                assert hashlib.sha256(archive.read(member)).hexdigest() == digest, member
                required.append(member)
        else:
            original_names = dict(zip([n.replace("\\", "/") for n in names], names))
            manifest = json.loads((ROOT / "video/source-manifest.json").read_text())
            for name, digest in manifest["resources"].items():
                member = next(n for n in original_names if n.endswith("/video-helper/resources/video/" + name))
                assert hashlib.sha256(archive.read(original_names[member])).hexdigest() == digest, member
            names = [n.replace("\\", "/") for n in names]
            assert any(n.endswith("/QuietScroll.exe") for n in names), "Missing native music launcher"
            assert any(n.endswith("/video-helper/QuietScrollVideo.exe") for n in names), "Missing on-demand video runtime"
            assert any("/runtime/" in n and n.endswith("/java.dll") for n in names), "Missing bundled Java runtime"
            assert any(n.endswith("LICENSE") or n.endswith("LICENSE.txt") for n in names), "Missing license"
        for member in required:
            assert member in names, member
    return {"file": path.name, "platform": platform, "bytes": path.stat().st_size,
            "sha256": hashlib.sha256(path.read_bytes()).hexdigest(), "packageVerified": True,
            "liveLosslessProvider": "requires-user-verification", "physicalDeviceVerified": False}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("platform", choices=["android", "ios", "windows"])
    parser.add_argument("file", type=Path)
    args = parser.parse_args()
    report = verify(args.file, args.platform)
    args.file.with_suffix(args.file.suffix + ".verification.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report))
