"""Check a pull request using Git objects, without importing candidate code.

C-style comments and literals are masked before scanning. Kotlin block comments
are masked with nesting; other C-style languages keep flat block comments.
Kotlin string templates with embedded strings are a known masking boundary:
quoted segments are masked independently, so code-shaped text inside an embedded
string is still scanned (see test_check_conventions).
"""

import argparse
import ast
from collections import Counter
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tokenize

TYPES = r"(?:feat|fix|docs|test|ci)"
BRANCH = re.compile(TYPES + r"/([a-z0-9]+(?:-[a-z0-9]+)*)")
TITLE = re.compile(TYPES + r"(?:\([^\s()]+(?: [^\s()]+)*\))?!?: \S(?:[^\r\n]*\S)?")
GOVERNANCE_TITLE = re.compile(r"^(?:ci(?:\([^\s()]+(?: [^\s()]+)*\))?|docs\(governance\))!?: ")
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
}
PROTECTED_PREFIXES = (".github/workflows/", ".github/scripts/")
PRODUCT_PREFIXES = ("apps/", "packages/", "assets/")
CODE_SUFFIXES = {".py", ".kt", ".kts", ".java", ".js", ".mjs", ".cjs", ".ts", ".tsx"}
JVM_SUFFIXES = {".kt", ".kts", ".java"}
KOTLIN_SUFFIXES = {".kt", ".kts"}
# Match entire literals and comments, including those spanning unchanged lines.
C_STYLE_TOKENS = re.compile(
    r'(?P<comment>//[^\n]*|/\*[\s\S]*?\*/)|"""[\s\S]*?"""'
    r'|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'|\x60(?:\\[\s\S]|[^\x60\\])*\x60'
)


def masked_token(token):
    return re.sub(r"[^\n]", " ", token)


def mask_c_style(text, nested_comments=False):
    """Mask C-style tokens while preserving offsets and line breaks."""
    comments = []
    if not nested_comments:
        def replace(match):
            comment = match.group("comment")
            if comment:
                comments.append(comment)
            return masked_token(match.group(0))

        return C_STYLE_TOKENS.sub(replace, text), comments
    parts = []
    start = index = 0
    length = len(text)
    while index < length:
        if text.startswith("/*", index):
            depth = 1
            cursor = index + 2
            while cursor < length and depth:
                if text.startswith("/*", cursor):
                    depth += 1
                    cursor += 2
                elif text.startswith("*/", cursor):
                    depth -= 1
                    cursor += 2
                else:
                    cursor += 1
            if depth == 0:
                token = text[index:cursor]
                parts.append(text[start:index])
                parts.append(masked_token(token))
                comments.append(token)
                start = index = cursor
                continue
        match = C_STYLE_TOKENS.match(text, index)
        if match:
            token = match.group(0)
            comment = match.group("comment")
            if comment:
                comments.append(comment)
            parts.append(text[start:index])
            parts.append(masked_token(token))
            start = index = match.end()
            continue
        index += 1
    parts.append(text[start:])
    return "".join(parts), comments


PYTHON_SUPPRESSIONS = (
    ("noqa", re.compile(r"#\s*noqa\b", re.IGNORECASE)),
    ("type_ignore", re.compile(r"#\s*type:\s*ignore\b", re.IGNORECASE)),
)
JS_SUPPRESSIONS = (
    ("ts_ignore", re.compile(r"@ts-(?:ignore|nocheck)\b")),
    ("eslint_disable", re.compile(r"eslint-disable\b")),
)
JVM_SUPPRESSIONS = (("ktlint_disable", re.compile(r"ktlint-disable\b")),)
JVM_ANNOTATION = re.compile(r"@(?:file:)?(?:kotlin\.|java\.lang\.)?Suppress(?:Warnings)?\s*\(")
JVM_SKIP = re.compile(r"@(?:(?:org\.junit\.|kotlin\.test\.)?Ignore|(?:org\.junit\.jupiter\.api\.)?Disabled)\b")
JVM_ASSUME_SKIP = re.compile(r"\b(?:assumeTrue\s*\(\s*false|assumeFalse\s*\(\s*true)\s*[,)]")
JS_SKIP = re.compile(r"\b(?:it|test|describe|suite|context)\s*\.\s*skip\b")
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
    path = PurePosixPath(name)
    checker = path.parent == PurePosixPath("tools") and path.match("check_*.py")
    checker_test = path.parent == PurePosixPath("tools") and path.match("test_check_*.py")
    return name in PROTECTED_EXACT or name.startswith(PROTECTED_PREFIXES) or checker or checker_test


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


def python_checks(text, markers):
    try:
        tree = ast.parse(text)
    except (SyntaxError, ValueError):
        # python_errors reports invalid candidates. Allow repairs to invalid old files.
        return 0
    for token in tokenize.generate_tokens(io.StringIO(text).readline):
        if token.type == tokenize.COMMENT:
            for label, pattern in PYTHON_SUPPRESSIONS:
                if pattern.search(token.string):
                    markers[("lint/type suppression", label, token.line.strip())] += 1

    skip_names = {"unittest.skip", "unittest.skipIf", "unittest.skipUnless", "self.skipTest",
                  "pytest.mark.skip", "pytest.mark.skipif", "pytest.skip"}
    for node in ast.walk(tree):
        if isinstance(node, ast.ImportFrom) and node.module == "unittest":
            for alias in node.names:
                if "unittest." + alias.name in skip_names:
                    skip_names.add(alias.asname or alias.name)

    assertions = 0
    for node in ast.walk(tree):
        if isinstance(node, ast.Assert):
            assertions += 1
        if isinstance(node, ast.Call) and isinstance(node.func, (ast.Name, ast.Attribute)):
            callee = ast.unparse(node.func)
            if re.fullmatch(r"self\.assert\w*|pytest\.raises", callee):
                assertions += 1
            if callee in skip_names:
                markers[("test skip", "python_skip", callee)] += 1
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef, ast.ClassDef)):
            for decorator in node.decorator_list:
                if isinstance(decorator, (ast.Name, ast.Attribute)) and ast.unparse(decorator) in skip_names:
                    markers[("test skip", "python_skip", ast.unparse(decorator))] += 1
    return assertions


def source_checks(path, text):
    """Compare whole files so unchanged lines inside new block comments do not count."""
    markers = Counter()
    if path.suffix.lower() == ".py":
        return python_checks(text, markers), markers

    jvm = path.suffix.lower() in JVM_SUFFIXES
    comments = JVM_SUPPRESSIONS if jvm else JS_SUPPRESSIONS
    code, comment_tokens = mask_c_style(text, path.suffix.lower() in KOTLIN_SUFFIXES)
    for comment in comment_tokens:
        for label, pattern in comments:
            if pattern.search(comment):
                markers[("lint/type suppression", label, comment.strip())] += 1
    if jvm:
        markers[("lint/type suppression", "kotlin_suppress", "")] = len(JVM_ANNOTATION.findall(code))
    label, pattern = ("junit_skip", JVM_SKIP) if jvm else ("js_skip", JS_SKIP)
    markers[("test skip", label, "")] = len(pattern.findall(code))
    if jvm:
        markers[("test skip", "junit_assume_skip", "")] = len(JVM_ASSUME_SKIP.findall(code))
    return sum(1 for line in code.splitlines() if ASSERTION_PATTERN.search(line)), markers


def jvm_assume_skips(text, nested_comments=False):
    code, _ = mask_c_style(text, nested_comments)
    for match in JVM_ASSUME_SKIP.finditer(code):
        line = code.count("\n", 0, match.start()) + 1
        yield line, " ".join(text[match.start():match.end()].split())


def file_errors(base, head):
    changed = sorted(set(git("diff", "--name-only", "--no-renames", "-z", base, head).split("\0")) - {""})
    previous = set(git("ls-tree", "-r", "--name-only", "-z", base).split("\0"))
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
        if path.suffix.lower() in CODE_SUFFIXES:
            old = git("show", f"{base}:{name}") if name in previous else ""
            new = git("show", f"{head}:{name}") if name in present else ""
            for line in Counter(new.split("\n")) - Counter(old.split("\n")):
                for label, pattern in SECRET_PATTERNS:
                    if pattern.search(line):
                        yield f"{name!r}: potential secret detected ({label})"
            before, old_markers = source_checks(path, old)
            after, new_markers = source_checks(path, new)
            for category, label, _ in new_markers - old_markers:
                if label == "junit_assume_skip":
                    nested = path.suffix.lower() in KOTLIN_SUFFIXES
                    for line, snippet in jvm_assume_skips(new, nested):
                        yield f"{name!r}:{line}: prohibited {category} ({label}): {snippet}"
                else:
                    yield f"{name!r}: prohibited {category} ({label})"
            if is_test_file(path) and after < before:
                yield f"{name!r}: net assertion decrease ({before} -> {after})"
        if name not in present:
            continue
        if "__pycache__" in path.parts or path.suffix in {".pyc", ".pyo"}:
            yield f"{name!r}: remove Python cache files"
        if path.suffix == ".py":
            yield from python_errors(path, new)


def check(branch, base, head):
    if not all(re.fullmatch("[0-9a-f]{40}", rev) for rev in (base, head)):
        raise ValueError("Expected full base and head commit IDs")
    if git("rev-parse", "--is-shallow-repository").strip() != "false":
        raise ValueError("Fetch full history before checking commits")
    common = git("merge-base", base, head).strip()
    errors = [] if valid_branch(branch) else ["Invalid branch. Example: fix/link-case"]
    # Skip only actual merges. Include commits introduced via a merged side branch.
    for rev in git("rev-list", "--no-merges", f"{base}..{head}").splitlines():
        title = git("cat-file", "commit", rev).partition("\n\n")[2].partition("\n")[0]
        if not valid_title(title):
            errors.append(f"{rev[:8]}: invalid title. Example: fix(tools): check links")
        names = [n for n in git("diff-tree", "--root", "-r", "--no-commit-id", "--name-only",
                                "--no-renames", "-z", rev).split("\0") if n]
        for pattern, prefix in PREFIXES.items():
            if any(n == pattern or n.startswith(pattern + "/") for n in names):
                if not title.startswith((prefix + ": ", prefix + "!: ")):
                    errors.append(f"{rev[:8]}: expected {prefix}: for {pattern}")
        if not GOVERNANCE_TITLE.match(title) and any(
                is_protected(n) and n != "CONTRIBUTING.md" for n in names):
            errors.append(f"{rev[:8]}: protected path requires a prefix from docs/control-partition.md")
    return errors + list(file_errors(common, head))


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
