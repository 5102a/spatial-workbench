"""Offline comparison of completed Spatial Workbench reviews. Never publish or call a model."""

import argparse
from itertools import combinations
import json
import math
from pathlib import Path
import re
import sys

# Use only the trusted checkout containing this tool, never paths from the input.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / ".github" / "scripts"))
import pr_agent_publish as publisher
import pr_agent_review as reviewer


def require(condition):
    if not condition:
        raise ValueError("invalid evidence")


def sources(data):
    report = data["review"]
    require(report["repo"] == "5102a/spatial-workbench"
            and report["status"] in ("clean", "findings")
            and report["schema"] == 1 and report["run_attempt"] <= 2
            and all(publisher.positive(report[k]) for k in ("schema", "run_attempt", "number", "run_id"))
            and data["head"] == report["head"] != report["base"]
            and all(re.fullmatch(publisher.SHA, report[k]) for k in ("base", "head")))
    anchors = data["anchors"]
    require(isinstance(anchors, dict) and all(
        path and isinstance(lines, list) and all(map(publisher.positive, lines))
        for path, lines in anchors.items()))
    # Reuse the exact completed-role, anchor, severity and body checks. Discard rendered comments.
    publisher.grouped(report, anchors)
    return [dict(index=i, roles=[r["role"] for r in report["role_results"] if i in r["indices"]],
                 path=item["path"], line=item["line"], severity=item["severity"])
            for i, item in enumerate(report["findings"])]


def safe_summary(summary):
    return (isinstance(summary, dict) and set(summary) == {"trigger", "behavior", "evidence"}
            and all(isinstance(s, str) and s == s.strip() and 2 <= len(s) <= 120
                    and re.fullmatch(r"[\u4e00-\u9fffA-Za-z0-9 ，。、（）,.]+", s)
                    and not reviewer.SENSITIVE_TEXT.search(s)
                    and not re.search(r"(?i)[a-z0-9]{32}|password|token|secret|密钥|令牌|密码", s)
                    for s in summary.values()))


def candidates(data, rows):
    if data.get("authorized") is not True or data.get("redacted") is not True:
        return
    summaries = data.get("summaries", {})
    fingerprint = publisher.digest(data)
    for left, right in combinations(rows, 2):
        if left["path"] != right["path"] or set(left["roles"]).intersection(right["roles"]):
            continue
        indices = [left["index"], right["index"]]
        a, b = (summaries.get(str(i)) for i in indices)
        if not (safe_summary(a) and safe_summary(b) and a["trigger"] == b["trigger"]):
            continue
        arguments = dict(state=publisher.encode([a, b]),
                         proposition="两项证据明确指向同一根因，仅触发条件或症状相同不足以判定。")
        yield indices, dict(id=publisher.digest([fingerprint, indices, arguments]),
                            tool="decide_yes_no", arguments=arguments)


def decision(reply):
    require(isinstance(reply, dict) and set(reply) == {"isError", "structuredContent"}
            and reply["isError"] is False)
    result = reply["structuredContent"]
    require(isinstance(result, dict) and set(result) == {
        "model", "answer", "p_yes", "confidence", "needs_review", "cost_usd", "elapsed_ms"})
    require(isinstance(result["model"], str) and result["model"].strip()
            and type(result["needs_review"]) is bool)
    for key in ("p_yes", "confidence", "cost_usd", "elapsed_ms"):
        value = result[key]
        require(type(value) in (float, int) and math.isfinite(value) and value >= 0)
    probability, confidence = result["p_yes"], result["confidence"]
    require(max(probability, confidence) <= 1
            and result["answer"] is (None if probability == .5 else probability > .5))
    if result["needs_review"] or confidence < .9:
        return "review"
    if probability >= .9:
        return "read_together"
    return "separate" if probability <= .1 else "review"


def analyze(data, receipts=None):
    rows = sources(data)
    pairs, requests = [], []
    for indices, request in candidates(data, rows):
        requests.append(request)
        pairs.append(dict(indices=indices, decision="review"))
    if receipts is not None:
        require(isinstance(receipts, list) and len(receipts) == len(requests))
        for item, request, pair in zip(receipts, requests, pairs):
            require(isinstance(item, dict) and set(item) == {"request", "reply"}
                    and item["request"] == request)
            pair["decision"] = decision(item["reply"])
    return dict(requests=requests if receipts is None else [], pairs=pairs, sources=rows)


def load(path):
    value = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=reviewer.unique)
    reviewer.check_model_value(value)
    require(value is not None)
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("--receipts", type=Path)
    args = parser.parse_args()
    try:
        result = analyze(load(args.input), load(args.receipts) if args.receipts else None)
    except (OSError, ValueError, TypeError, KeyError, AttributeError, RecursionError,
            OverflowError, reviewer.Pending):
        print(json.dumps(dict(requests=[], pairs=[], error="invalid_input_or_receipts")))
        return 1
    print(json.dumps(result))
    return 0


if __name__ == "__main__":
    sys.exit(main())
