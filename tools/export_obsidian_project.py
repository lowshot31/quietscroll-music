"""Export prepared Voryve notes without overwriting user-edited vault files."""
from pathlib import Path
import argparse, hashlib, json, re

def digest(data):
    return hashlib.sha256(data).hexdigest()

def export(source, vault):
    source = source.resolve()
    vault = vault.resolve()
    if not vault.is_dir():
        raise ValueError("Select an existing Obsidian vault.")
    target = vault / "Voryve"
    record = target / ".voryve-export.json"
    previous = json.loads(record.read_text(encoding="utf-8")) if record.exists() else {}
    pending = {}
    for file in source.glob("*.md"):
        content = file.read_text(encoding="utf-8")
        if file.stem == "Voryve MOC":
            content = content.replace('parent: "[[Voryve/Voryve MOC]]"\n', "")
        pending[target / file.name] = content.encode("utf-8")
    for file in (source / "Wiki").glob("*.md"):
        pending[vault / "Wiki" / file.name] = file.read_bytes()
    if len(pending) < 10:
        raise ValueError("The prepared project export is incomplete.")
    for path, data in pending.items():
        relative = path.relative_to(vault).as_posix()
        if path.exists() and path.read_bytes() != data:
            if previous.get(relative) != digest(path.read_bytes()):
                raise ValueError("Existing user-edited note was preserved: " + relative)
        data.decode("utf-8")
    # Validate only links in new material that belong to this project.
    for data in pending.values():
        for link in re.findall(r"\[\[([^\]|#]+)", data.decode("utf-8")):
            if link.startswith(("Voryve/", "Wiki/")):
                destination = vault / (link + ".md")
                if destination not in pending and not destination.exists():
                    raise ValueError("Unresolved note link: " + link)
    target.mkdir(exist_ok=True)
    for path, data in pending.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    additions = {
        vault / "Wiki" / "Wiki MOC.md": (
            "<!-- voryve-project-concepts -->",
            "\n\n## 미디어 앱과 상태 관리\n\n"
            "- [[Wiki/재생 소유권과 지연 초기화]]\n"
            "- [[Wiki/인증 상태와 프로필 상태 분리]]\n"
            "- [[Wiki/미디어 다운로드 원자적 확정]]\n"
            "- 적용 프로젝트: [[Voryve/Voryve MOC]]\n"),
        vault / "Resume" / "Resume MOC.md": (
            "<!-- voryve-project-record -->",
            "\n\n## 추가 프로젝트 기록\n\n"
            "- [[Voryve/Voryve MOC|Voryve]]: 네이티브 음악·영상 통합, 계정 복원, 오프라인 저장과 공개 배포.\n"
            "- [[Voryve/면접 대비 - 설계와 장애 해결|Voryve 면접 대비]]: 기반 코드와 직접 기여, 검증 수치와 한계.\n"),
    }
    for path, (marker, addition) in additions.items():
        text = path.read_text(encoding="utf-8")
        if marker not in text:
            with path.open("a", encoding="utf-8", newline="\n") as handle:
                handle.write("\n" + marker + addition)
    hashes = {path.relative_to(vault).as_posix(): digest(data) for path, data in pending.items()}
    record.write_text(json.dumps(hashes, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    for path, data in pending.items():
        assert path.read_bytes() == data
    return {"vault": str(vault), "projectNotes": len(list(target.glob("*.md"))),
            "wikiNotes": len(list((source / "Wiki").glob("*.md"))),
            "bytes": sum(len(data) for data in pending.values()), "verified": True}

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--vault", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(export(args.source, args.vault), ensure_ascii=False))
