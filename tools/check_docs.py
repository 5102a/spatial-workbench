"""Check the repository layout and local Markdown paths without network access."""

import json
import re
import sys
from pathlib import Path
from urllib.parse import unquote

REQUIRED = (
    "README.md", "LICENSE", "CONTRIBUTING.md",
    "apps/README.md", "packages/README.md", "tools/README.md",
)
MANIFEST = ".harness/skills.json"
SKILL_NAMES = {
    "session-coordinator", "engineering-controls-auditor",
    "quality-assurance-coordinator", "skill-evaluator",
}
LINK = re.compile(r"(?:\]\(|^ {0,3}\[[^]]+\]:)\s*(?:<([^>]+)>|([^\s)]+))")
FENCE = re.compile(r"^ {0,3}(`{3,}|~{3,})")


def entries(directory, *, top=True):
    for item in directory.iterdir():
        if item.is_symlink() or item.is_junction():
            continue
        if item.is_dir():
            if top and item.name == ".harness":
                yield item
                for child in item.iterdir():
                    if child.name == "skills.json" and not child.is_symlink() and child.is_file():
                        yield child
                continue
            if (item.name.startswith(".") and item.name != ".github") or item.name == "node_modules":
                continue
            yield item
            yield from entries(item, top=False)
        elif item.is_file():
            yield item


def links(text):
    """Read single-line destinations, ignoring fenced examples and inline code."""
    fence = None
    for number, line in enumerate(text.splitlines(), 1):
        marker = FENCE.match(line)
        if fence:
            if marker and marker[1].startswith(fence) and not line[marker.end():].strip():
                fence = None
        elif marker:
            fence = marker[1]
        else:
            for match in LINK.finditer(re.sub(r"`[^`]*`", "", line)):
                yield number, match[1] or match[2]


def reachable(source, url, files, directories):
    if re.match(r"^(?:[a-z]|file):", url, re.IGNORECASE):
        return False
    if re.match(r"^[a-zA-Z][a-zA-Z0-9+.-]*:|^//", url):
        return True
    target = unquote(re.split(r"[?#]", url, 1)[0])
    if not target:
        return True
    if target.startswith("/") or "\\" in target:
        return False

    parts = source.split("/")[:-1]
    for part in target.split("/"):
        if "/".join(parts) not in directories:
            return False
        if part == "..":
            if not parts:
                return False
            parts.pop()
        elif part not in ("", "."):
            parts.append(part)
    name = "/".join(parts)
    return name in files or name in directories


def unique_fields(pairs):
    fields = dict(pairs)
    if len(fields) != len(pairs):
        raise ValueError("duplicate JSON field")
    return fields


def manifest_errors(root, files):
    if MANIFEST not in files:
        yield f"Missing file: {MANIFEST}"
        return
    try:
        data = json.loads((root / MANIFEST).read_text(encoding="utf-8"),
                          object_pairs_hook=unique_fields)
    except (ValueError, RecursionError):
        yield f"{MANIFEST}: expected valid UTF-8 JSON with unique keys"
        return

    if not isinstance(data, dict) or set(data) != {"schema", "skills", "guide", "check"}:
        yield f"{MANIFEST}: expected schema, skills, guide and check"
        return
    if type(data["schema"]) is not int or data["schema"] != 1:
        yield f"{MANIFEST}: schema must be 1"
    skills = data["skills"]
    if not isinstance(skills, dict):
        yield f"{MANIFEST}: skills must be an object"
    elif set(skills) != SKILL_NAMES:
        yield f"{MANIFEST}: invalid skill names"
    else:
        for name, version in skills.items():
            if not isinstance(version, str) or not re.fullmatch("[0-9a-f]{64}", version):
                yield f"{MANIFEST}: invalid SHA-256 fingerprint for {name}"

    # Only these two regular files serve as entry points. Never open paths from JSON.
    for field, target in (("guide", "AGENTS.md"), ("check", "tools/check_docs.py")):
        if data[field] != target or target not in files:
            yield f"{MANIFEST}: {field} must point to {target}"


def check(root):
    # Compare POSIX strings, since Windows Path equality ignores case.
    files, directories = set(), {""}
    for item in entries(root):
        names = directories if item.is_dir() else files
        names.add(item.relative_to(root).as_posix())

    errors = [f"Missing file: {name}" for name in REQUIRED if name not in files]
    errors.extend(manifest_errors(root, files))
    for name in sorted(files):
        if name.lower().endswith(".md"):
            try:
                text = (root / name).read_text(encoding="utf-8")
            except UnicodeDecodeError:
                errors.append(f"{name}: invalid UTF-8")
                continue
            if name == "AGENTS.md" and not any(url == MANIFEST for _, url in links(text)):
                errors.append(f"AGENTS.md: missing link to {MANIFEST}")
            for line, url in links(text):
                if not reachable(name, url, files, directories):
                    errors.append(f"{name}:{line}: invalid local path: {url}")
    return errors


if __name__ == "__main__":
    try:
        problems = check(Path(__file__).resolve().parents[1])
    except (OSError, UnicodeError) as error:
        sys.exit(str(error))
    if problems:
        sys.exit("\n".join(problems))
    print("OK: layout and local Markdown paths")
