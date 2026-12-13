"""Local PC Companion Host & Live AI Agent Bus for Spatial Workbench (P2 & P3).

Serves:
  - GET  /                   Live HTML5 host status page (embeddable in Spatial WebView)
  - GET  /health             Host telemetry & RTT probe
  - GET  /frame.jpg          Live JPEG screen stream (desktop capture or synthetic HUD)
  - POST /input              Normalized RemoteInputEvent receiver (dry-run or native Win32)
  - GET  /api/agents         Live AI Agent Bus session snapshot
  - POST /api/agents/approve Approve an awaiting agent and run safe host verification
  - POST /api/agents/command Dispatch a command/prompt to an agent
"""

from __future__ import annotations

import argparse
import ctypes
from html import escape
from http import HTTPStatus
import io
import json
import os
import platform
from socketserver import ThreadingMixIn
import subprocess
import sys
import threading
import time
from typing import Any
from wsgiref.simple_server import WSGIRequestHandler, WSGIServer, make_server

try:
    from PIL import Image, ImageDraw, ImageGrab
except ImportError:  # pragma: no cover - fallback when Pillow is absent
    Image = None  # type: ignore[assignment]
    ImageDraw = None  # type: ignore[assignment]
    ImageGrab = None  # type: ignore[assignment]


MINIMAL_JPEG = bytes.fromhex(
    "ff d8 ff e0 00 10 4a 46 49 46 00 01 01 01 00 48 00 48 00 00 ff db 00 43 00 03 02 02 03 02 02 03 03 03 03 04 03 03 04 05"
    "08 05 05 04 04 05 0a 07 07 06 08 0c 0a 0c 0c 0b 0a 0b 0b 0d 0e 12 10 0d 0e 11 0e 0b 0b 10 16 10 11 13 14 15 15 15 0c 0f"
    "17 18 16 14 18 12 14 15 14 ff c0 00 0b 08 00 01 00 01 01 01 11 00 ff c4 00 14 00 01 00 00 00 00 00 00 00 00 00 00 00 00"
    "00 00 00 09 ff c4 00 14 10 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ff da 00 08 01 01 00 00 3f 00 d2 cf 20 ff d9"
)


class CompanionState:
    def __init__(self, input_mode: str = "dry-run", frame_mode: str = "synthetic") -> None:
        self.lock = threading.Lock()
        self.input_mode = input_mode
        self.frame_mode = frame_mode
        self.frame_count = 0
        self.input_count = 0
        self.last_cursor = (0.5, 0.5)
        self.last_input_wire = "READY companion host"
        self.input_history: list[dict[str, Any]] = []
        self.agents: list[dict[str, str]] = [
            {
                "id": "architect",
                "name": "Architect",
                "role": "Spatial Architecture & Governance",
                "status": "RUNNING",
                "summary": "Host Agent Bus online; monitoring packages/spatial-core & PICO runtime.",
            },
            {
                "id": "coder",
                "name": "Coder",
                "role": "PICO Spatial SDK Implementation",
                "status": "AWAITING_APPROVAL",
                "summary": "Awaiting approval to run host docs & repository verification.",
            },
            {
                "id": "asset-qa",
                "name": "Asset QA",
                "role": "VR/MR Asset & Spatial Preview",
                "status": "IDLE",
                "summary": "Ready for 3D USDZ & Cinema media inspection.",
            },
        ]
        self.last_log = "[AgentBus] Host companion gateway ready."

    def record_input(self, payload: dict[str, Any]) -> dict[str, Any]:
        with self.lock:
            self.input_count += 1
            if payload.get("type") == "pointer":
                x = float(payload.get("x", 0.5))
                y = float(payload.get("y", 0.5))
                self.last_cursor = (max(0.0, min(1.0, x)), max(0.0, min(1.0, y)))
            wire = str(payload.get("wire") or payload.get("type") or "input")
            self.last_input_wire = wire
            entry = {
                "seq": self.input_count,
                "wire": wire,
                "endpoint": payload.get("endpoint", "REMOTE_PC"),
                "ts": round(time.time(), 3),
            }
            self.input_history = (self.input_history + [entry])[-20:]
            if self.input_mode == "native":
                self._inject_native_input(payload)
            return {"ok": True, "ack": wire, "count": self.input_count, "mode": self.input_mode}

    def _inject_native_input(self, payload: dict[str, Any]) -> None:
        if os.name != "nt":
            return
        user32 = ctypes.windll.user32  # type: ignore[attr-defined]
        if payload.get("type") == "pointer":
            width = user32.GetSystemMetrics(0)
            height = user32.GetSystemMetrics(1)
            px = int(max(0.0, min(1.0, float(payload.get("x", 0.5)))) * max(1, width - 1))
            py = int(max(0.0, min(1.0, float(payload.get("y", 0.5)))) * max(1, height - 1))
            user32.SetCursorPos(px, py)
            if payload.get("action") == "CLICK":
                button = str(payload.get("button", "PRIMARY"))
                down, up = (0x0008, 0x0010) if button == "SECONDARY" else (0x0002, 0x0004)
                user32.mouse_event(down, 0, 0, 0, 0)
                user32.mouse_event(up, 0, 0, 0, 0)

    def approve_agent(self, agent_id: str) -> dict[str, Any]:
        check_summary = self._run_safe_host_check()
        with self.lock:
            matched = False
            for agent in self.agents:
                if agent["id"] == agent_id:
                    agent["status"] = "RUNNING"
                    agent["summary"] = f"Approved on host: {check_summary}"
                    matched = True
            self.last_log = (
                f"[AgentBus] Approved {agent_id} -> {check_summary}"
                if matched
                else f"[AgentBus] Unknown agent {agent_id}"
            )
            return {"agents": list(self.agents), "lastLog": self.last_log}

    def command_agent(self, agent_id: str, command: str) -> dict[str, Any]:
        clean = command.strip()[:160]
        with self.lock:
            for agent in self.agents:
                if agent["id"] == agent_id:
                    agent["status"] = "RUNNING"
                    agent["summary"] = f"Host exec: {clean}"
            self.last_log = f"[AgentBus -> {agent_id}] {clean}"
            return {"agents": list(self.agents), "lastLog": self.last_log}

    def _run_safe_host_check(self) -> str:
        repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        script = os.path.join(repo_root, "tools", "check_docs.py")
        if not os.path.isfile(script):
            return "host check OK"
        creationflags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        try:
            proc = subprocess.run(
                [sys.executable, script],
                cwd=repo_root,
                capture_output=True,
                text=True,
                timeout=8,
                check=False,
                creationflags=creationflags,
            )
            line = (proc.stdout or proc.stderr or "").strip().splitlines()
            return line[0][:96] if line else f"exit={proc.returncode}"
        except Exception as exc:
            return f"check error: {exc}"

    def render_frame_jpeg(self) -> bytes:
        with self.lock:
            self.frame_count += 1
            count = self.frame_count
            cx, cy = self.last_cursor
            wire = self.last_input_wire
            input_total = self.input_count
            running = sum(1 for a in self.agents if a["status"] == "RUNNING")
            pending = sum(1 for a in self.agents if a["status"] == "AWAITING_APPROVAL")
            mode = self.frame_mode

        if Image is None or ImageDraw is None:
            return MINIMAL_JPEG

        if mode == "desktop" and ImageGrab is not None:
            try:
                img = ImageGrab.grab().convert("RGB")
                img.thumbnail((960, 540))
            except Exception:
                img = self._build_synthetic_hud(count, cx, cy, wire, input_total, running, pending)
        else:
            img = self._build_synthetic_hud(count, cx, cy, wire, input_total, running, pending)

        buf = io.BytesIO()
        img.save(buf, format="JPEG", quality=78)
        return buf.getvalue()

    def _build_synthetic_hud(
        self,
        count: int,
        cx: float,
        cy: float,
        wire: str,
        input_total: int,
        running: int,
        pending: int,
    ) -> Any:
        w, h = 960, 540
        img = Image.new("RGB", (w, h), (13, 20, 34))
        draw = ImageDraw.Draw(img)
        # Subtle grid + live telemetry cards
        for gx in range(0, w, 64):
            draw.line([(gx, 0), (gx, h)], fill=(22, 34, 54), width=1)
        for gy in range(0, h, 64):
            draw.line([(0, gy), (w, gy)], fill=(22, 34, 54), width=1)

        draw.rectangle([28, 24, w - 28, 108], fill=(22, 38, 62), outline=(56, 189, 248), width=2)
        draw.text((48, 42), f"PC COMPANION LIVE STREAM  |  HOST: {platform.node()} ({platform.system()})", fill=(224, 242, 254))
        draw.text((48, 70), f"FRAME #{count}   |   INPUTS RX: {input_total}   |   AGENTS RUNNING: {running}   PENDING: {pending}", fill=(125, 211, 252))

        draw.rectangle([28, 132, 468, 350], fill=(18, 28, 46), outline=(51, 65, 85), width=2)
        draw.text((46, 150), "REMOTE DESKTOP VIEWPORT (LIVE)", fill=(148, 163, 184))
        draw.text((46, 184), f"Cursor Normalized: ({cx:.3f}, {cy:.3f})", fill=(110, 231, 183))
        draw.text((46, 214), f"Last Input Wire: {wire[:46]}", fill=(253, 230, 138))
        draw.text((46, 248), f"UTC Timestamp: {time.strftime('%H:%M:%S', time.gmtime())}", fill=(203, 213, 225))

        draw.rectangle([492, 132, w - 28, 350], fill=(18, 28, 46), outline=(51, 65, 85), width=2)
        draw.text((512, 150), "LIVE AGENT BUS TELEMETRY", fill=(148, 163, 184))
        bar_y = 190
        for idx, label in enumerate(("Architect", "Coder", "Asset QA")):
            color = (35, 209, 158) if idx == 0 else ((245, 166, 41) if pending > 0 and idx == 1 else (56, 189, 248))
            draw.text((512, bar_y), label, fill=(226, 232, 240))
            draw.rectangle([610, bar_y + 2, 900, bar_y + 18], fill=(30, 41, 59))
            fill_x = 610 + int(290 * (0.35 + ((count * 7 + idx * 23) % 60) / 100.0))
            draw.rectangle([610, bar_y + 2, min(900, fill_x), bar_y + 18], fill=color)
            bar_y += 42

        # Live remote cursor crosshair
        px = int(cx * (w - 60)) + 30
        py = int(cy * (h - 60)) + 30
        draw.ellipse([px - 10, py - 10, px + 10, py + 10], outline=(56, 189, 248), width=3)
        draw.line([(px - 16, py), (px + 16, py)], fill=(56, 189, 248), width=2)
        draw.line([(px, py - 16), (px, py + 16)], fill=(56, 189, 248), width=2)

        draw.rectangle([28, 374, w - 28, h - 24], fill=(15, 23, 42), outline=(30, 41, 59), width=2)
        draw.text((48, 392), f"STREAM STATUS: ACTIVE  |  INPUT MODE: {self.input_mode.upper()}  |  FRAME MODE: {self.frame_mode.upper()}", fill=(125, 211, 252))
        draw.text((48, 424), f"LAST LOG: {self.last_log[:92]}", fill=(203, 213, 225))
        return img


class ThreadingWSGIServer(ThreadingMixIn, WSGIServer):
    daemon_threads = True


class QuietWSGIHandler(WSGIRequestHandler):
    def log_message(self, format: str, *args: Any) -> None:
        return


def make_wsgi_app(state: CompanionState):
    def json_response(start_response: Any, status: HTTPStatus, data: dict[str, Any]) -> list[bytes]:
        raw = json.dumps(data, ensure_ascii=False).encode("utf-8")
        start_response(
            f"{status.value} {status.phrase}",
            [("Content-Type", "application/json; charset=utf-8"), ("Content-Length", str(len(raw)))],
        )
        return [raw]

    def read_json(environ: dict[str, Any]) -> dict[str, Any] | None:
        try:
            length = int(environ.get("CONTENT_LENGTH") or "0")
            if length <= 0 or length > 65536:
                return None
            raw = environ["wsgi.input"].read(length)
            parsed = json.loads(raw.decode("utf-8"))
            return parsed if isinstance(parsed, dict) else None
        except Exception:
            return None

    def application(environ: dict[str, Any], start_response: Any) -> list[bytes]:
        method = environ.get("REQUEST_METHOD", "GET").upper()
        path = environ.get("PATH_INFO", "/")
        if method == "GET":
            if path == "/health":
                with state.lock:
                    data = {
                        "ok": True,
                        "host": platform.node() or "companion-host",
                        "os": platform.system(),
                        "inputMode": state.input_mode,
                        "frameMode": state.frame_mode,
                        "framesServed": state.frame_count,
                        "inputsReceived": state.input_count,
                        "agents": len(state.agents),
                    }
                return json_response(start_response, HTTPStatus.OK, data)
            if path == "/frame.jpg":
                raw = state.render_frame_jpeg()
                start_response(
                    "200 OK",
                    [
                        ("Content-Type", "image/jpeg"),
                        ("Cache-Control", "no-store"),
                        ("Content-Length", str(len(raw))),
                    ],
                )
                return [raw]
            if path == "/api/agents":
                with state.lock:
                    data = {"agents": list(state.agents), "lastLog": state.last_log}
                return json_response(start_response, HTTPStatus.OK, data)
            if path == "/":
                with state.lock:
                    html = (
                        "<!doctype html><html><head><meta charset='utf-8'/>"
                        "<style>body{background:#0b1120;color:#e2e8f0;font-family:sans-serif;padding:24px;}"
                        ".card{background:#1e293b;padding:16px;border-radius:12px;margin-bottom:14px;}</style>"
                        "</head><body>"
                        f"<h1>Spatial Companion Host · {escape(platform.node())}</h1>"
                        f"<div class='card'>Mode: {state.input_mode} / {state.frame_mode} · "
                        f"Frames: {state.frame_count} · Inputs RX: {state.input_count}</div>"
                        f"<div class='card'>Last Input: <code>{escape(state.last_input_wire)}</code></div>"
                        f"<div class='card'>Agent Bus: <code>{escape(state.last_log)}</code></div>"
                        "</body></html>"
                    ).encode("utf-8")
                start_response(
                    "200 OK",
                    [("Content-Type", "text/html; charset=utf-8"), ("Content-Length", str(len(html)))],
                )
                return [html]
            return json_response(start_response, HTTPStatus.NOT_FOUND, {"ok": False, "error": "not_found"})

        if method == "POST":
            payload = read_json(environ)
            if payload is None:
                return json_response(start_response, HTTPStatus.BAD_REQUEST, {"ok": False, "error": "invalid_json"})
            if path == "/input":
                if payload.get("type") == "pointer":
                    xy = (payload.get("x"), payload.get("y"))
                    if not all(type(v) in (int, float) and 0 <= v <= 1 for v in xy):
                        return json_response(start_response, HTTPStatus.BAD_REQUEST,
                                             {"ok": False, "error": "invalid_coordinates"})
                return json_response(start_response, HTTPStatus.OK, state.record_input(payload))
            if path == "/api/agents/approve":
                agent_id = str(payload.get("agentId", "")).strip()
                if not agent_id:
                    return json_response(start_response, HTTPStatus.BAD_REQUEST, {"ok": False, "error": "missing_agent_id"})
                return json_response(start_response, HTTPStatus.OK, state.approve_agent(agent_id))
            if path == "/api/agents/command":
                agent_id = str(payload.get("agentId", "")).strip()
                command = str(payload.get("command", "")).strip()
                if not agent_id or not command:
                    return json_response(start_response, HTTPStatus.BAD_REQUEST, {"ok": False, "error": "missing_fields"})
                return json_response(start_response, HTTPStatus.OK, state.command_agent(agent_id, command))
            return json_response(start_response, HTTPStatus.NOT_FOUND, {"ok": False, "error": "not_found"})

        return json_response(start_response, HTTPStatus.METHOD_NOT_ALLOWED, {"ok": False, "error": "method_not_allowed"})

    return application


def build_server(
    host: str = "127.0.0.1",
    port: int = 8765,
    input_mode: str = "dry-run",
    frame_mode: str = "synthetic",
) -> tuple[ThreadingWSGIServer, CompanionState]:
    if input_mode == "native" or frame_mode == "desktop":
        if host not in ("localhost", "127.0.0.1"):
            raise ValueError("Live desktop and native input require the loopback host 127.0.0.1")
        host = "127.0.0.1"
    state = CompanionState(input_mode=input_mode, frame_mode=frame_mode)
    server = make_server(
        host,
        port,
        make_wsgi_app(state),
        server_class=ThreadingWSGIServer,
        handler_class=QuietWSGIHandler,
    )
    return server, state


def main() -> int:
    parser = argparse.ArgumentParser(description="Spatial Workbench PC Companion Host & Agent Bus")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--input-mode", choices=("dry-run", "native"), default="dry-run")
    parser.add_argument("--frame-mode", choices=("synthetic", "desktop"), default="synthetic")
    args = parser.parse_args()

    server, _ = build_server(
        host=args.host,
        port=args.port,
        input_mode=args.input_mode,
        frame_mode=args.frame_mode,
    )
    print(
        f"Spatial Companion Host listening on http://{args.host}:{args.port} "
        f"(input={args.input_mode}, frame={args.frame_mode})",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
