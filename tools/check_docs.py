"""Check the repository layout and local Markdown paths without network access."""

import re
import sys
from pathlib import Path
from urllib.parse import unquote

REQUIRED = (
    "README.md", "LICENSE", "CONTRIBUTING.md",
    "apps/README.md", "packages/README.md", "tools/README.md",
)
LINK = re.compile(r"(?:\]\(|^ {0,3}\[[^]]+\]:)\s*(?:<([^>]+)>|([^\s)]+))")
FENCE = re.compile(r"^ {0,3}(`{3,}|~{3,})")


def entries(directory):
    for item in directory.iterdir():
        if item.is_symlink() or item.is_junction():
            continue
        if item.is_dir():
            if (item.name.startswith(".") and item.name != ".github") or item.name == "node_modules":
                continue
            yield item
            yield from entries(item)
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


def check(root):
    # Compare POSIX strings, since Windows Path equality ignores case.
    files, directories = set(), {""}
    for item in entries(root):
        names = directories if item.is_dir() else files
        names.add(item.relative_to(root).as_posix())

    errors = [f"Missing file: {name}" for name in REQUIRED if name not in files]
    for name in sorted(files):
        if name.lower().endswith(".md"):
            try:
                text = (root / name).read_text(encoding="utf-8")
            except UnicodeDecodeError:
                errors.append(f"{name}: invalid UTF-8")
                continue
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
