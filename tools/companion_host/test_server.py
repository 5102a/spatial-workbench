"""Unit tests for the PC Companion Host & Live AI Agent Bus (tools/companion_host/server.py)."""

from __future__ import annotations

import json
import threading
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from server import build_server


class CompanionHostServerTest(unittest.TestCase):
    def setUp(self) -> None:
        self.server, self.state = build_server(host="127.0.0.1", port=0, input_mode="dry-run", frame_mode="synthetic")
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self) -> None:
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=3)

    def _get(self, path: str) -> tuple[int, bytes]:
        with urlopen(f"http://127.0.0.1:{self.port}{path}", timeout=5) as resp:
            return resp.status, resp.read()

    def _post(self, path: str, body: bytes) -> tuple[int, bytes]:
        req = Request(
            f"http://127.0.0.1:{self.port}{path}",
            data=body,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with urlopen(req, timeout=5) as resp:
            return resp.status, resp.read()

    def test_health_html_and_jpeg_frame_stream(self) -> None:
        code, raw_health = self._get("/health")
        self.assertEqual(code, 200)
        health = json.loads(raw_health.decode("utf-8"))
        self.assertTrue(health["ok"])
        self.assertEqual(health["inputMode"], "dry-run")

        code, raw_html = self._get("/")
        self.assertEqual(code, 200)
        self.assertIn(b"Spatial Companion Host", raw_html)

        code, jpg = self._get("/frame.jpg")
        self.assertEqual(code, 200)
        self.assertTrue(jpg.startswith(b"\xff\xd8"))
        self.assertGreater(len(jpg), 100)

    def test_input_bridge_accepts_events_and_rejects_malformed_json(self) -> None:
        payload = json.dumps({
            "type": "pointer",
            "endpoint": "REMOTE_PC",
            "action": "CLICK",
            "button": "PRIMARY",
            "x": 0.42,
            "y": 0.68,
            "wire": "PTR CLICK PRIMARY (0.420,0.680) [GESTURE_PINCH]",
        }).encode("utf-8")
        code, raw = self._post("/input", payload)
        self.assertEqual(code, 200)
        ack = json.loads(raw.decode("utf-8"))
        self.assertTrue(ack["ok"])
        self.assertEqual(ack["count"], 1)

        with self.assertRaises(HTTPError) as ctx:
            self._post("/input", b"{bad-json")
        self.assertEqual(ctx.exception.code, 400)

        # Verify server continues working cleanly after invalid payload
        code, raw_after = self._post("/input", payload)
        self.assertEqual(code, 200)
        self.assertEqual(json.loads(raw_after.decode("utf-8"))["count"], 2)

    def test_live_agent_bus_approve_and_command(self) -> None:
        code, raw_agents = self._get("/api/agents")
        self.assertEqual(code, 200)
        initial = json.loads(raw_agents.decode("utf-8"))
        self.assertEqual(len(initial["agents"]), 3)

        code, raw_approved = self._post("/api/agents/approve", json.dumps({"agentId": "coder"}).encode("utf-8"))
        self.assertEqual(code, 200)
        approved = json.loads(raw_approved.decode("utf-8"))
        coder = [a for a in approved["agents"] if a["id"] == "coder"][0]
        self.assertEqual(coder["status"], "RUNNING")
        self.assertIn("Approved coder", approved["lastLog"])

        code, raw_cmd = self._post(
            "/api/agents/command",
            json.dumps({"agentId": "architect", "command": "audit layout"}).encode("utf-8"),
        )
        self.assertEqual(code, 200)
        cmd_res = json.loads(raw_cmd.decode("utf-8"))
        self.assertIn("audit layout", cmd_res["lastLog"])


if __name__ == "__main__":
    unittest.main()
