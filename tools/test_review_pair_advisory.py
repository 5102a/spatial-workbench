"""Synthetic, offline checks. No review runs or model calls."""

from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
from review_pair_advisory import analyze, main


def sample():
    roles = ("correctness", "project")
    items = [dict(path="app/view", line=2, severity=level,
                  body=f"触发：恢复；影响：{text}；修复：刷新；验收：数据正确")
             for level, text in zip(("high", "medium"), ("过期数据", "残留旧页"))]
    report = dict(schema=1, repo="5102a/spatial-workbench", number=1, run_id=2,
                  run_attempt=1, head="a" * 40, base="b" * 40, findings=items,
                  status="findings", reason="reviewed",
                  agents=[dict(role=r, model="test", requested_model="test", effort="high")
                          for r in roles],
                  role_results=[dict(role=r, status="findings", reason="reviewed", indices=[i])
                                for i, r in enumerate(roles)])
    return dict(review=report, head=report["head"], anchors={"app/view": [2]},
                authorized=True, redacted=True, summaries={
                    str(i): dict(trigger="重连恢复", behavior="页面未更新", evidence=text)
                    for i, text in enumerate(("未清空缓存", "仍命中旧缓存"))})


def receipt(request, **changes):
    content = dict(model="test", answer=True, needs_review=False, p_yes=.95,
                   confidence=.93, cost_usd=.001, elapsed_ms=10)
    content.update(changes)
    return dict(request=request, reply=dict(isError=False, structuredContent=content))


class AdvisoryTest(unittest.TestCase):
    def test_sources_and_privacy(self):
        data = sample()
        original = deepcopy(data)
        result = analyze(data)
        request, = result["requests"]
        self.assertNotIn("过期数据", json.dumps(request, ensure_ascii=False))
        self.assertNotIn("app/view", str(request))
        self.assertEqual(result["sources"][1], dict(index=1, path="app/view", line=2,
                                                    severity="medium", roles=["project"]))
        self.assertEqual(result["pairs"], [dict(indices=[0, 1], decision="review")])
        self.assertEqual(data, original)

    def test_skip(self):
        for changes in (dict(authorized=1), dict(redacted=False), dict(summaries={})):
            self.assertFalse(analyze(sample() | changes)["requests"])
        for changes in (dict(trigger="切换"), dict(evidence=""), dict(evidence="@@ +1 @@"),
                        dict(evidence=sample()["review"]["findings"][1]["body"])):
            data = sample()
            data["summaries"]["1"].update(changes)
            self.assertFalse(analyze(data)["requests"])
        data = sample()
        first, second = data["review"]["role_results"]
        first["indices"].append(1)
        self.assertFalse(analyze(data)["requests"])
        second.update(indices=[], status="clean")
        self.assertFalse(analyze(data)["requests"])

    def test_bad_review(self):
        for changes in (dict(head="c" * 40), dict(anchors={}),
                        dict(review=sample()["review"] | dict(status="pending"))):
            with self.assertRaises(ValueError):
                analyze(sample() | changes)

    def test_replay_never_enqueues(self):
        data = sample()
        req, = analyze(data)["requests"]
        with TemporaryDirectory() as folder:
            origin = Path(folder, "input.json")
            batch = Path(folder, "batch.json")
            origin.write_text(json.dumps(data), encoding="utf-8")
            for value, status in ((None, 1), ([], 1), ([receipt(req | dict(id="old"))], 1),
                                  ([receipt(req)], 0)):
                batch.write_text(json.dumps(value), encoding="utf-8")
                args = ["tool", str(origin), "--receipts", str(batch)]
                with patch.object(sys, "argv", args), redirect_stdout(StringIO()) as output:
                    self.assertEqual(main(), status)
                self.assertEqual(json.loads(output.getvalue())["requests"], [])
                self.assertEqual(json.loads(origin.read_text(encoding="utf-8")), data)

    def test_replay(self):
        data = sample()
        req, = analyze(data)["requests"]
        for changes, expected in (({}, "read_together"), (dict(answer=False, p_yes=.02), "separate"),
                                  (dict(needs_review=True), "review"), (dict(p_yes=.51), "review"),
                                  (dict(confidence=.4), "review")):
            result = analyze(data, [receipt(req, **changes)])
            self.assertEqual(result["pairs"][0]["decision"], expected)
        good = receipt(req)
        for batch in ([], [good, good], [receipt(req, answer=False)], [receipt(req, p_yes=True)],
                      [receipt(req, cost_usd=float("nan"))], [receipt(req, elapsed_ms=-1)],
                      [receipt(req | dict(arguments={}))]):
            with self.assertRaises(ValueError):
                analyze(data, batch)
        data["review"]["run_id"] += 1
        with self.assertRaises(ValueError):
            analyze(data, [good])


if __name__ == "__main__":
    unittest.main()
