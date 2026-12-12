"""Check a pull request using Git objects, without importing candidate code."""

import argparse
import ast
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys

TYPES = r"(?:feat|fix|docs|test|ci)"
BRANCH = re.compile(TYPES + r"/([a-z0-9]+(?:-[a-z0-9]+)*)")
TITLE = re.compile(TYPES + r"(?:\([^\s()]+(?: [^\s()]+)*\))?!?: \S(?:[^\r\n]*\S)?")
GOVERNANCE_TITLE = re.compile(r"^(?:ci(?:\([^\s()]+(?: [^\s()]+)*\))?|docs\((?:contributing|governance)\))!?: ")
SNAKE = re.compile(r"_*[a-z][a-z0-9]*(?:_[a-z0-9]+)*_?")
CONSTANT = re.compile(r"_*[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*")
PREFIXES = {
    ".github/workflows": "ci",
    ".github/scripts": "ci",
    ".github/CODEOWNERS": "ci",
    "CONTRIBUTING.md": "docs(contributing)",
}
PROTECTED_EXACT = {
    ".github/CODEOWNERS",
    "AGENTS.md",
    "CONTRIBUTING.md",
    "LICENSE",
    "SECURITY.md",
    "docs/control-partition.md",
    "tools/check_conventions.py",
    "tools/check_docs.py",
}
PROTECTED_PREFIXES = (".github/workflows/", ".github/scripts/")
PRODUCT_PREFIXES = ("apps/", "packages/", "assets/")
CODE_SUFFIXES = {".py", ".kt", ".kts", ".java", ".js", ".mjs", ".cjs", ".ts", ".tsx"}
SELF_EXEMPT_SCAN = {"tools/check_conventions.py", "tools/test_check_conventions.py"}
SUPPRESSION_PATTERNS = (
    ("noqa", re.compile(r"#\s*" + "noqa" + r"\b", re.IGNORECASE)),
    ("type_ignore", re.compile(r"#\s*" + r"type:\s*ignore\b", re.IGNORECASE)),
    ("kotlin_suppress", re.compile(r"@(?:file:)?" + r"Suppress(?:Warnings)?\s*\(")),
    ("ktlint_disable", re.compile(r"ktlint-" + r"disable\b")),
    ("ts_ignore", re.compile(r"@ts-" + r"(?:ignore|nocheck)\b")),
    ("eslint_disable", re.compile(r"eslint-" + r"disable\b")),
)
TEST_SKIP_PATTERNS = (
    ("python_skip", re.compile(r"(?:@unittest\." + r"skip(?:If|Unless)?|\bself\." + r"skipTest|\bpytest\.mark\." + r"skip(?:if)?)\b")),
    ("junit_skip", re.compile(r"@(?:" + r"Ignore|Disabled)\b")),
    ("js_skip", re.compile(r"\." + r"skip\s*\(")),
)
SECRET_PATTERNS = (
    ("private_key", re.compile(r"-----BEGIN [A-Z ]*" + r"PRIVATE KEY-----")),
    ("github_pat", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_" + r"[A-Za-z0-9]{20,}\b")),
    ("aws_access_key", re.compile(r"\bAKIA" + r"[0-9A-Z]{16}\b")),
    ("api_secret_key", re.compile(r"\bsk-(?:proj-)?" + r"[A-Za-z0-9]{20,}\b")),
)
ASSERTION_PATTERN = re.compile(
    r"(?:^\s*assert\b|\bself\.assert\w*\s*\(|\bassert(?:Equals|NotEquals|True|False|Null|NotNull|Throws|Same|NotSame|That|Contains|Is)\s*\(|\bexpect\s*\(|\bpytest\.raises\s*\()"
)


def git(*args):
    result = subprocess.run(
        ["git", "--no-replace-objects", *args], capture_output=True,
        env={**os.environ, "GIT_NO_LAZY_FETCH": "1"},
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    )
    if result.returncode:
        raise ValueError(f"git {args[0]} failed. Check the refs and fetch full history.")
    return result.stdout.decode("utf-8")


def valid_branch(name):
    match = BRANCH.fullmatch(name)
    return bool(match and re.search("[a-z]", match[1]))


def create_branch(name):
    if not valid_branch(name):
        raise ValueError("Expected a short branch name such as fix/link-case")
    git("switch", "-c", name)


def valid_title(title):
    return bool(TITLE.fullmatch(title))


def event_range(path):
    pr = json.loads(path.read_text(encoding="utf-8"))["pull_request"]
    return pr["head"]["ref"], pr["base"]["sha"], pr["head"]["sha"]


def python_errors(path, text):
    if path.stem not in {"__init__", "__main__"} and not SNAKE.fullmatch(path.stem):
        yield f"{path!r}: invalid module name"
    try:
        tree = ast.parse(text)
        compile(tree, str(path), "exec")
    except (SyntaxError, ValueError) as error:
        yield f"{path!r}: invalid Python syntax at line {getattr(error, 'lineno', '?')}"
        return
    for node in ast.walk(tree):
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            name = node.name
            if name in {"setUp", "tearDown", "setUpClass", "tearDownClass"}:
                continue
            if not SNAKE.fullmatch(name) and not re.fullmatch(r"__[a-z0-9_]+__", name):
                yield f"{path!r}:{node.lineno}: invalid function name"
    for node in tree.body:
        if isinstance(node, (ast.Assign, ast.AnnAssign)):
            targets = node.targets if isinstance(node, ast.Assign) else [node.target]
            for target in targets:
                if isinstance(target, ast.Name) and not CONSTANT.fullmatch(target.id):
                    yield f"{path!r}:{node.lineno}: invalid constant name"


def is_protected(name):
    return name in PROTECTED_EXACT or any(name.startswith(prefix) for prefix in PROTECTED_PREFIXES)


def is_product(name):
    return any(name.startswith(prefix) for prefix in PRODUCT_PREFIXES)


def is_test_file(path):
    posix = path.as_posix()
    name = path.name
    if "src/test/" in posix or "src/androidTest/" in posix:
        return True
    return (
        (name.startswith("test_") and name.endswith(".py"))
        or name.endswith("_test.py")
        or name.endswith(("Test.kt", "Tests.kt", "Test.java", "Tests.java"))
        or ".test." in name
        or ".spec." in name
    )


def diff_lines(base, head, name, present):
    if name not in present:
        return [], git("show", f"{base}:{name}").splitlines()
    patch = git(
        "--literal-pathspecs", "diff", "--no-renames", "--unified=0",
        "--text", "--no-color", "--no-ext-diff", "--no-textconv",
        f"{base}..{head}", "--", name,
    )
    added, removed = [], []
    in_hunk = False
    for line in patch.splitlines():
        if line.startswith("diff --git "):
            in_hunk = False
        elif line.startswith("@@ "):
            in_hunk = True
        elif in_hunk and line.startswith("+"):
            added.append(line[1:])
        elif in_hunk and line.startswith("-"):
            removed.append(line[1:])
    return added, removed


def count_assertions(lines):
    return sum(1 for line in lines if ASSERTION_PATTERN.search(line))


def file_errors(base, head, governance_pr=False):
    changed = sorted(set(git("diff", "--name-only", "--no-renames", "-z", base, head).split("\0")) - {""})
    present = set(git("ls-tree", "-r", "--name-only", "-z", head).split("\0"))
    protected_touched = [name for name in changed if is_protected(name)]
    product_touched = [name for name in changed if is_product(name)]
    if protected_touched and product_touched:
        yield "Separate protected governance changes from apps/, packages/, or assets/ changes"
    for name in changed:
        path = PurePosixPath(name)
        if path.name in {"README.md", "README.zh-CN.md"}:
            other = "README.md" if path.name == "README.zh-CN.md" else "README.zh-CN.md"
            peer = str(path.with_name(other))
            if peer not in changed or (peer in present) != (name in present):
                yield f"Update both README versions: {peer!r}"
        if path.parent == PurePosixPath("tools") and path.match("check_*.py"):
            test = str(path.with_name("test_" + path.name))
            if test not in changed or (test in present) != (name in present):
                yield f"Update the matching tests: {test!r}"
        scan_code = name in present and path.suffix.lower() in CODE_SUFFIXES and name not in SELF_EXEMPT_SCAN
        scan_test = is_test_file(path) and name not in SELF_EXEMPT_SCAN and not governance_pr
        if scan_code or scan_test:
            added, removed = diff_lines(base, head, name, present)
            if scan_code:
                for line in added:
                    for label, pattern in SUPPRESSION_PATTERNS:
                        if pattern.search(line):
                            yield f"{name!r}: prohibited lint/type suppression ({label})"
                    for label, pattern in TEST_SKIP_PATTERNS:
                        if pattern.search(line):
                            yield f"{name!r}: prohibited test skip ({label})"
                    for label, pattern in SECRET_PATTERNS:
                        if pattern.search(line):
                            yield f"{name!r}: potential secret detected ({label})"
            if scan_test:
                removed_count = count_assertions(removed)
                added_count = count_assertions(added)
                if added_count < removed_count:
                    yield f"{name!r}: net assertion decrease (-{removed_count} / +{added_count})"
        if name not in present:
            continue
        if "__pycache__" in path.parts or path.suffix in {".pyc", ".pyo"}:
            yield f"{name!r}: remove Python cache files"
        if path.suffix == ".py":
            yield from python_errors(path, git("show", f"{head}:{name}"))


def check(branch, base, head):
    if not all(re.fullmatch("[0-9a-f]{40}", rev) for rev in (base, head)):
        raise ValueError("Expected full base and head commit IDs")
    if git("rev-parse", "--is-shallow-repository").strip() != "false":
        raise ValueError("Fetch full history before checking commits")
    common = git("merge-base", base, head).strip()
    errors = [] if valid_branch(branch) else ["Invalid branch. Example: fix/link-case"]
    titles = []
    # Skip only actual merges. Include commits introduced via a merged side branch.
    for rev in git("rev-list", "--no-merges", f"{base}..{head}").splitlines():
        title = git("cat-file", "commit", rev).partition("\n\n")[2].partition("\n")[0]
        titles.append(title)
        if not valid_title(title):
            errors.append(f"{rev[:8]}: invalid title. Example: fix(tools): check links")
        names = [n for n in git("diff-tree", "--root", "-r", "--no-commit-id", "--name-only",
                                "--no-renames", "-z", rev).split("\0") if n]
        for pattern, prefix in PREFIXES.items():
            if any(n == pattern or n.startswith(pattern + "/") for n in names):
                if not title.startswith((prefix + ": ", prefix + "!: ")):
                    errors.append(f"{rev[:8]}: expected {prefix}: for {pattern}")
        if any(is_protected(n) for n in names) and not GOVERNANCE_TITLE.match(title):
            errors.append(f"{rev[:8]}: protected path requires ci: or docs(governance): prefix")
    governance_pr = bool(titles) and all(GOVERNANCE_TITLE.match(title) for title in titles)
    return errors + list(file_errors(common, head, governance_pr=governance_pr))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--create-branch", metavar="NAME", help="validate and create a work branch")
    mode.add_argument("--pr", action="store_true", help="read the GitHub pull_request event")
    args = parser.parse_args()
    if args.create_branch is not None:
        create_branch(args.create_branch)
        return
    if args.pr:
        refs = event_range(Path(os.environ["GITHUB_EVENT_PATH"]))
    else:
        refs = (git("branch", "--show-current").rstrip("\r\n"),
                git("rev-parse", "--verify", "refs/remotes/origin/main").strip(),
                git("rev-parse", "--verify", "HEAD").strip())
    errors = check(*refs)
    if errors:
        sys.exit("\n".join(errors))
    print("OK: branch, commits and changed files")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, TypeError, KeyError) as error:
        sys.exit(str(error))
