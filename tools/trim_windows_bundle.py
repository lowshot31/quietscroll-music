"""Remove native binaries for other operating systems from a Windows x64 app image."""
from pathlib import Path
import argparse, copy, hashlib, json, os, zipfile

def keep_native(name):
    if name.startswith("ai/onnxruntime/native/"):
        return name.startswith("ai/onnxruntime/native/win-x64/")
    if name.startswith("org/sqlite/native/"):
        return name.startswith("org/sqlite/native/Windows/x86_64/")
    return True

def trim(app):
    app = app.resolve()
    assert app.is_dir() and (app / "Voryve.exe").is_file(), "Expected the complete Voryve app image"
    before = sum(p.stat().st_size for p in app.rglob("*") if p.is_file())
    removed = []
    for pattern in ["onnxruntime-*.jar", "sqlite-jdbc-*.jar"]:
        for jar in list((app/"app").glob(pattern)):
            if jar.name.endswith(".trimmed.jar"): continue
            temporary = jar.with_suffix(".trimmed.jar")
            with zipfile.ZipFile(jar) as original:
                victims = [n for n in original.namelist() if not keep_native(n)]
                if not victims: continue
                with zipfile.ZipFile(temporary, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as output:
                    for item in original.infolist():
                        if item.filename in victims: continue
                        # This repackaged artifact is verified by our distribution hash.
                        if item.filename.startswith("META-INF/") and item.filename.endswith((".SF", ".RSA", ".DSA", ".EC")): continue
                        data = original.read(item.filename)
                        output.writestr(copy.copy(item), data)
                with zipfile.ZipFile(temporary) as result:
                    assert result.testzip() is None
                    for item in original.infolist():
                        if item.filename.endswith(".class"):
                            assert original.read(item.filename) == result.read(item.filename)
                    assert any(n.endswith("LICENSE") or "LICENSE" in n.upper() or "NOTICE" in n.upper() for n in result.namelist())
                    required = "ai/onnxruntime/native/win-x64/onnxruntime.dll" if pattern.startswith("onnx") else "org/sqlite/native/Windows/x86_64/sqlitejdbc.dll"
                    assert required in result.namelist(), required
            os.replace(temporary, jar)
            removed.append({"jar":jar.name,"removedEntries":len(victims)})
    after = sum(p.stat().st_size for p in app.rglob("*") if p.is_file())
    return {"beforeBytes":before,"afterBytes":after,"savedBytes":before-after,"modified":removed}

if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("app", type=Path)
    parser.add_argument("--report",type=Path)
    args=parser.parse_args()
    report=trim(args.app)
    if args.report:
        args.report.parent.mkdir(parents=True,exist_ok=True)
        args.report.write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(report))
