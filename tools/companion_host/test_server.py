"""Unit tests for the PC Companion Host & Live AI Agent Bus (tools/companion_host/server.py)."""

from __future__ import annotations

import json
import threading
import unittest
from unittest.mock import patch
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

    def test_status_page_treats_input_and_commands_as_text(self) -> None:
        body = json.dumps({"type": "text", "wire": "<b>event</b>"}).encode()
        self._post("/input", body)
        command = json.dumps({"agentId": "coder", "command": "<i>command</i>"}).encode()
        self._post("/api/agents/command", command)
        _, html = self._get("/")
        self.assertIn(b"&lt;b&gt;event&lt;/b&gt;", html)
        self.assertIn(b"&lt;i&gt;command&lt;/i&gt;", html)

    def test_bad_pointer_does_not_change_state(self) -> None:
        for coordinate in (None, True, "bad", -0.1, 1.1, float("nan")):
            with self.subTest(coordinate=coordinate):
                body = json.dumps({"type": "pointer", "x": coordinate, "y": 0.25}).encode()
                with self.assertRaises(HTTPError) as ctx:
                    self._post("/input", body)
                self.assertEqual(ctx.exception.code, 400)
                self.assertEqual(self.state.input_count, 0)
                self.assertEqual(self.state.last_cursor, (0.5, 0.5))

    def test_live_modes_require_loopback_before_binding(self) -> None:
        with patch("server.make_server") as bind:
            for options in ({"frame_mode": "desktop"}, {"input_mode": "native"}):
                with self.assertRaises(ValueError):
                    build_server(host="0.0.0.0", port=0, **options)
            bind.assert_not_called()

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
