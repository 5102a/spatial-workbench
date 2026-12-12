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
SNAKE = re.compile(r"_*[a-z][a-z0-9]*(?:_[a-z0-9]+)*_?")
CONSTANT = re.compile(r"_*[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*")
PREFIXES = {".github/workflows": "ci", "CONTRIBUTING.md": "docs(contributing)"}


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


def file_errors(base, head):
    changed = set(git("diff", "--name-only", "--no-renames", "-z", base, head).split("\0"))
    present = set(git("ls-tree", "-r", "--name-only", "-z", head).split("\0"))
    for name in sorted(changed - {""}):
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
    # Skip only actual merges. Include commits introduced via a merged side branch.
    for rev in git("rev-list", "--no-merges", f"{base}..{head}").splitlines():
        title = git("cat-file", "commit", rev).partition("\n\n")[2].partition("\n")[0]
        if not valid_title(title):
            errors.append(f"{rev[:8]}: invalid title. Example: fix(tools): check links")
        names = git("diff-tree", "--root", "-r", "--no-commit-id", "--name-only",
                    "--no-renames", "-z", rev).split("\0")
        for pattern, prefix in PREFIXES.items():
            if any(n == pattern or n.startswith(pattern + "/") for n in names):
                if not title.startswith((prefix + ": ", prefix + "!: ")):
                    errors.append(f"{rev[:8]}: expected {prefix}: for {pattern}")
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
