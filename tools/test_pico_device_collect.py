"""Offline tests for the read-only PICO evidence collector. No device or network."""

from __future__ import annotations

from contextlib import redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import stat
import struct
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest import mock
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pico_device_collect as collector


def make_proc(stdout: str = "", stderr: str = "", code: int = 0):
    return subprocess.CompletedProcess(["pico-cli"], code, stdout, stderr)


def make_png(
    width: int = 8,
    height: int = 8,
    pixel=(20, 120, 220),
    *,
    pattern: bool = False,
    idat_parts: int = 1,
    color_type: int = 2,
) -> bytes:
    """Build a valid PNG entirely with the standard library."""

    def chunk(kind: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(kind + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", crc)

    if color_type == 6:
        base_pixel = (*pixel, 255)
    else:
        base_pixel = tuple(pixel)
    rows = []
    for y in range(height):
        row = bytearray()
        for x in range(width):
            if pattern:
                value = (
                    (x * 37 + y * 19) % 256,
                    (x * 53 + y * 29 + 40) % 256,
                    (x * 71 + y * 13 + 90) % 256,
                )
                final_pixel = (*value, 255) if color_type == 6 else value
            else:
                final_pixel = base_pixel
            row.extend(final_pixel)
        rows.append(b"\x00" + bytes(row))
    raw = b"".join(rows)
    compressed = zlib.compress(raw)
    pieces: list[bytes] = []
    if idat_parts > 1:
        size = max(1, (len(compressed) + idat_parts - 1) // idat_parts)
        pieces = [compressed[i : i + size] for i in range(0, len(compressed), size)]
    else:
        pieces = [compressed]
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, color_type, 0, 0, 0))
        + b"".join(chunk(b"IDAT", part) for part in pieces)
        + chunk(b"IEND", b"")
    )


def device_info_json(serial: str = "PICO123456"):
    return json.dumps(
        {
            "data": {
                "id": serial,
                "state": "device",
                "model": "PICO 4 Ultra",
                "androidVersion": "14",
                "sdk": "34",
                "abi": "arm64-v8a",
                "product": "PICO",
            }
        }
    )


class FakeRunner:
    def __init__(self, responses=None, default=None):
        self.responses = responses or {}
        self.default = default or make_proc("{}")
        self.calls = []

    def __call__(self, argv, timeout):
        args = list(argv)
        self.calls.append((args, timeout))
        if args[1:] == ["--version"] and "--version" not in self.responses:
            return make_proc("pico-cli/1.0.0 (test)")
        key = self._command_key(args)
        response = self.responses.get(key, self.default)
        if callable(response):
            return response(args)
        return response

    @staticmethod
    def _command_key(args):
        tokens = args[1:]
        if tokens and tokens[0] in {"device", "app", "capture", "perf", "files"} and len(tokens) > 1:
            return tokens[0] + ":" + tokens[1]
        return tokens[0] if tokens else ""


class CollectorTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.output = Path(self.temp.name) / "evidence"
        self.cwd = Path(self.temp.name) / "repo"
        self.cwd.mkdir()
        self.commands = [
            ("device-list", ["device", "list", "--format", "json"]),
            ("device-info", ["device", "info", "--format", "json"]),
        ]

    def run_collect(self, runner, commands=None, include_serial=False, output=None):
        if commands is None:
            commands = self.commands
        return collector.collect(
            device="PICO123456",
            output_dir=output or self.output,
            commands=commands,
            include_serial=include_serial,
            runner=runner,
            cwd=self.cwd,
        )

    def test_success_writes_receipt_hashes_and_passes(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps({"data": {"devices": [{"state": "device"}]}})),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 0)
        self.assertEqual(receipt["status"], "passed")
        self.assertEqual(receipt["counts"]["passed"], 2)
        self.assertEqual(receipt["tool_version"], "pico-cli/1.0.0 (test)")
        saved = json.loads((self.output / "receipt.json").read_text(encoding="utf-8"))
        self.assertEqual(saved["status"], "passed")
        self.assertEqual(saved["artifact_hash_scope"], "redacted_evidence_files")
        self.assertEqual(receipt["artifact_hash_scope"], "redacted_evidence_files")
        stored_receipt_hash = saved.pop("receipt_sha256")
        recomputed_receipt_hash = collector.sha256_bytes(
            (json.dumps(saved, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
        )
        self.assertEqual(stored_receipt_hash, recomputed_receipt_hash)
        self.assertEqual(len(saved["artifacts"]), 4)
        for artifact in saved["artifacts"]:
            path = self.output / artifact["path"]
            self.assertTrue(path.is_file())
            self.assertEqual(collector.sha256_bytes(path.read_bytes()), artifact["sha256"])
        self.assertNotIn("--device", runner.calls[1][0])
        self.assertEqual(runner.calls[1][0][:4], ["pico-cli", "device", "list", "--format"])
        self.assertIn("--device", runner.calls[2][0])
        self.assertEqual(runner.calls[2][0][-2:], ["--device", "PICO123456"])

    def test_successful_screenshot_artifact_is_hashed_and_passes(self):
        commands = [
            ("device-info", ["device", "info", "--format", "json"]),
            ("capture-screenshot", ["capture", "screenshot", "--format", "json"]),
        ]

        def capture_response(argv):
            out_index = argv.index("--out")
            Path(argv[out_index + 1]).write_bytes(make_png(pattern=True))
            return make_proc(
                json.dumps(
                    {
                        "tool_status": "SUCCESS",
                        "success": True,
                        "data": {"captured": True},
                    }
                )
            )

        runner = FakeRunner(
            {
                "device:info": make_proc(device_info_json()),
                "capture:screenshot": capture_response,
            }
        )
        receipt, code = self.run_collect(
            runner, commands=commands, output=Path(self.temp.name) / "capture-ok"
        )
        self.assertEqual(code, 0)
        self.assertEqual(receipt["status"], "passed")
        self.assertEqual(receipt["counts"]["passed"], 2)
        screenshots = [
            item for item in receipt["artifacts"] if item["kind"] == "screenshot"
        ]
        self.assertEqual(len(screenshots), 1)
        screenshot = screenshots[0]
        self.assertEqual(screenshot["path"], "artifacts/screenshot-00.png")
        saved = (
            Path(self.temp.name) / "capture-ok" / screenshot["path"]
        ).read_bytes()
        self.assertEqual(screenshot["sha256"], collector.sha256_bytes(saved))
        self.assertEqual(screenshot["size_bytes"], len(saved))

    def test_multiple_idat_chunks_are_decoded_and_nonblank_succeeds(self):
        png = make_png(pattern=True, idat_parts=4)
        self.assertGreater(png.count(b"IDAT"), 1)
        self.assertEqual(collector._png_problem(png), "")
        self.assertEqual(collector._screenshot_pixel_problem(png), "")
        rows = collector._decode_png(png)
        self.assertIsNotNone(rows)
        self.assertEqual(len(rows), 8)
        self.assertNotEqual(rows[0], rows[7])

    def test_target_device_online_not_blocked_by_other_device_unauthorized(self):
        listing = {
            "tool_status": "SUCCESS",
            "data": {
                "devices": [
                    {"id": "OTHER-DEVICE", "state": "unauthorized"},
                    {"id": "PICO123456", "state": "device"},
                ]
            },
        }
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps(listing)),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 0)
        self.assertEqual(receipt["status"], "passed")
        self.assertEqual(receipt["commands"][0]["status"], "passed")

    def test_target_failure_status_variants_are_never_passed(self):
        base_commands = [
            ("device-list", ["device", "list", "--format", "json"]),
            ("device-info", ["device", "info", "--format", "json"]),
        ]
        cases = [
            (
                "tool_status_failed",
                make_proc(json.dumps({"tool_status": "FAILED", "data": {"devices": []}})),
            ),
            (
                "tool_status_partial",
                make_proc(json.dumps({"tool_status": "PARTIAL", "data": {"devices": []}})),
            ),
            (
                "success_false",
                make_proc(json.dumps({"success": False, "data": {"devices": []}})),
            ),
            (
                "errors_nonempty",
                make_proc(json.dumps({"errors": ["boom"], "data": {"devices": []}})),
            ),
        ]
        for name, response in cases:
            with self.subTest(case=name):
                output = Path(self.temp.name) / f"variant-{name}"
                runner = FakeRunner(
                    {
                        "device:list": response,
                        "device:info": make_proc(device_info_json()),
                    }
                )
                receipt, code = self.run_collect(
                    runner, commands=base_commands, output=output
                )
                self.assertNotEqual(code, 0)
                self.assertEqual(receipt["status"], "failed")
                self.assertEqual(receipt["commands"][0]["status"], "failed")

    def test_failed_or_partial_top_level_status_is_never_passed(self):
        commands = [
            ("device-list", ["device", "list", "--format", "json"]),
            ("device-info", ["device", "info", "--format", "json"]),
            ("app-list", ["app", "list", "--format", "json"]),
            ("app-info", ["app", "info", "com.example.app", "--format", "json"]),
            ("app-logcat", ["app", "logcat", "--format", "json"]),
            ("device-battery", ["device", "battery", "--format", "json"]),
            ("device-props", ["device", "props", "--format", "json"]),
            ("log-snapshot", ["log", "--lines", "5", "--format", "json"]),
        ]
        valid_responses = {
            "device:list": make_proc(
                json.dumps(
                    {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                )
            ),
            "device:info": make_proc(device_info_json()),
        }
        for status in ("failed", "FAILED", "partial", "error"):
            with self.subTest(status=status):
                output = Path(self.temp.name) / f"status-{status}"
                responses = {
                    **valid_responses,
                    "app:list": make_proc(json.dumps({"status": status, "data": []})),
                }
                receipt, code = self.run_collect(
                    FakeRunner(responses),
                    commands=[
                        ("device-list", ["device", "list", "--format", "json"]),
                        ("device-info", ["device", "info", "--format", "json"]),
                        ("app-list", ["app", "list", "--format", "json"]),
                    ],
                    output=output,
                )
                self.assertEqual(code, 1)
                self.assertEqual(receipt["status"], "failed")
                app_record = next(
                    item for item in receipt["commands"] if item["name"] == "app-list"
                )
                self.assertEqual(app_record["status"], "failed")
                self.assertIn("status=", app_record["reason"])

        # Every non-device-list JSON query must reject a failed top-level status.
        for command_name, argv in commands[2:]:
            with self.subTest(command=command_name):
                output = Path(self.temp.name) / f"status-{command_name}"
                key = FakeRunner._command_key(["pico-cli", *argv])
                responses = {
                    **valid_responses,
                    key: make_proc(json.dumps({"status": "failed", "data": []})),
                }
                receipt, code = self.run_collect(
                    FakeRunner(responses), commands=[(command_name, argv)], output=output
                )
                self.assertEqual(code, 1)
                self.assertEqual(receipt["status"], "failed")
                self.assertEqual(receipt["commands"][0]["status"], "failed")

    def test_empty_json_object_and_empty_data_are_failed_for_queries(self):
        commands = [
            ("app-list", ["app", "list", "--format", "json"]),
            ("app-info", ["app", "info", "com.example.app", "--format", "json"]),
            ("app-logcat", ["app", "logcat", "--format", "json"]),
            ("device-battery", ["device", "battery", "--format", "json"]),
            ("device-props", ["device", "props", "--format", "json"]),
            ("log-snapshot", ["log", "--lines", "5", "--format", "json"]),
        ]
        payloads = {
            "empty-object": {},
            "empty-data-object": {"status": "SUCCESS", "data": {}},
            "empty-data-list": {"status": "SUCCESS", "data": []},
            "null-data": {"status": "SUCCESS", "data": None},
        }
        for command_name, argv in commands:
            for case_name, payload in payloads.items():
                with self.subTest(command=command_name, case=case_name):
                    output = Path(self.temp.name) / f"empty-{command_name}-{case_name}"
                    key = FakeRunner._command_key(["pico-cli", *argv])
                    runner = FakeRunner({key: make_proc(json.dumps(payload))})
                    receipt, code = self.run_collect(
                        runner, commands=[(command_name, argv)], output=output
                    )
                    self.assertEqual(code, 1)
                    self.assertEqual(receipt["status"], "failed")
                    self.assertEqual(receipt["commands"][0]["status"], "failed")

    def test_device_list_connected_false_is_blocked_not_passed(self):
        listing = {
            "tool_status": "SUCCESS",
            "data": {
                "devices": [
                    {"id": "PICO123456", "state": "device", "connected": False}
                ]
            },
        }
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps(listing)),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 2)
        self.assertEqual(receipt["status"], "blocked")
        self.assertEqual(receipt["commands"][0]["status"], "blocked")
        self.assertIn("connected=false", receipt["commands"][0]["reason"])

    def test_invalid_json_outputs_for_various_commands_are_failed(self):
        commands = [
            ("device-info", ["device", "info", "--format", "json"]),
            ("app-list", ["app", "list", "--format", "json"]),
            ("device-battery", ["device", "battery", "--format", "json"]),
            ("device-props", ["device", "props", "--format", "json"]),
            ("log-snapshot", ["log", "--lines", "5", "--format", "json"]),
        ]
        for name in ("device:info", "app:list", "device:battery", "device:props", "log"):
            with self.subTest(command=name):
                responses = {key: make_proc("not-json") for key in (
                    "device:info", "app:list", "device:battery", "device:props", "log"
                )}
                runner = FakeRunner(responses)
                output = Path(self.temp.name) / f"invalid-json-{name.replace(':', '-')}"
                receipt, code = self.run_collect(
                    runner, commands=commands, output=output
                )
                self.assertEqual(code, 1)
                self.assertEqual(receipt["status"], "failed")
                bad = [
                    item for item in receipt["commands"] if item["position"] == list(
                        {"device:info": ("device", "info"), "app:list": ("app", "list"),
                         "device:battery": ("device", "battery"),
                         "device:props": ("device", "props"),
                         "log": ("log",)}[name]
                    )
                ]
                self.assertTrue(bad)
                self.assertEqual(bad[0]["status"], "failed")
                self.assertIn("invalid JSON", bad[0]["reason"])

    def test_runner_timeout_and_os_error_are_failed_and_cli_nonzero(self):
        for error_type in (subprocess.TimeoutExpired, OSError):
            with self.subTest(error=error_type.__name__):
                output = Path(self.temp.name) / f"runner-error-{error_type.__name__}"

                def fail_runner(argv, timeout, error_type=error_type):
                    raise error_type("simulated runner failure")

                receipt, code = collector.collect(
                    device="PICO123456",
                    output_dir=output,
                    commands=[("device-info", ["device", "info", "--format", "json"])],
                    runner=fail_runner,
                    cwd=self.cwd,
                )
                self.assertEqual(code, 1)
                self.assertEqual(receipt["status"], "failed")
                self.assertEqual(receipt["commands"][0]["status"], "failed")
                self.assertEqual(receipt["commands"][0]["exit_code"], 1)
                self.assertIn(error_type.__name__, receipt["commands"][0]["reason"])

    def test_screenshot_missing_empty_black_corrupt_and_non_png_fail(self):
        commands = [
            ("device-info", ["device", "info", "--format", "json"]),
            ("capture-screenshot", ["capture", "screenshot", "--format", "json"]),
        ]
        valid_png = make_png(pattern=True)
        black_png = make_png(pixel=(0, 0, 0))
        corrupt = bytearray(valid_png)
        corrupt[-1] ^= 0xFF
        cases = [
            ("missing", None),
            ("empty", b""),
            ("black", black_png),
            ("corrupt", bytes(corrupt)),
            ("not-png", b"GIF89a not a png"),
        ]
        for name, payload in cases:
            with self.subTest(case=name):
                output = Path(self.temp.name) / f"screenshot-{name}"

                def capture_response(argv, payload=payload):
                    target = Path(argv[argv.index("--out") + 1])
                    if payload is not None:
                        target.write_bytes(payload)
                    return make_proc(
                        json.dumps({"tool_status": "SUCCESS", "data": {"captured": True}})
                    )

                runner = FakeRunner(
                    {
                        "device:info": make_proc(device_info_json()),
                        "capture:screenshot": capture_response,
                    }
                )
                receipt, code = self.run_collect(
                    runner, commands=commands, output=output
                )
                self.assertNotEqual(code, 0)
                self.assertNotEqual(receipt["status"], "passed")
                self.assertNotEqual(receipt["commands"][1]["status"], "passed")
                self.assertFalse(receipt["screenshot_captured"])

    def test_structured_props_and_comments_redact_non_requested_identifiers(self):
        props = {
            "tool_status": "SUCCESS",
            "data": {
                "deviceId": "PICO123456",
                "props": [
                    {"key": "ro.serialno", "value": "ROTHERSERIAL9999"},
                    {"key": "wifi.mac", "value": "aa:bb:cc:dd:ee:ff"},
                    {"key": "debug.token", "value": "secret-token-value"},
                    {"key": "app.note", "value": "server 10.20.30.40 and ::1 token=abc"},
                ],
            },
        }
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(device_info_json()),
                "device:props": make_proc(json.dumps(props)),
            }
        )
        commands = self.commands + [
            ("device-props", ["device", "props", "--format", "json"])
        ]
        receipt, code = self.run_collect(runner, commands=commands)
        self.assertEqual(code, 0)
        raw = (self.output / "raw/device-props.stdout").read_text(encoding="utf-8")
        for forbidden in (
            "PICO123456", "ROTHERSERIAL9999", "aa:bb:cc:dd:ee:ff",
            "secret-token-value", "10.20.30.40", "::1", "token=abc",
        ):
            self.assertNotIn(forbidden, raw)
            self.assertNotIn(forbidden, json.dumps(receipt))

    def test_include_serial_keeps_only_target_serial_and_still_redacts_credentials(self):
        props = {
            "tool_status": "SUCCESS",
            "data": {
                "deviceId": "PICO123456",
                "props": [
                    {"key": "ro.serialno", "value": "PICO123456"},
                    {"key": "other.serialno", "value": "OTHER999999"},
                    {"key": "debug.token", "value": "secret-token-value"},
                    {"key": "text", "value": "Authorization: Bearer abcdef1234567890"},
                ],
            },
        }
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(device_info_json()),
                "device:props": make_proc(json.dumps(props)),
            }
        )
        commands = self.commands + [
            ("device-props", ["device", "props", "--format", "json"])
        ]
        receipt, code = self.run_collect(
            runner, commands=commands, include_serial=True
        )
        self.assertEqual(code, 0)
        self.assertEqual(receipt["device"]["serial"], "PICO123456")
        raw = (self.output / "raw/device-props.stdout").read_text(encoding="utf-8")
        self.assertIn("PICO123456", raw)
        self.assertIn("PICO123456", json.dumps(receipt))
        for forbidden in ("OTHER999999", "secret-token-value", "abcdef1234567890"):
            self.assertNotIn(forbidden, raw)
            self.assertNotIn(forbidden, json.dumps(receipt))

    def test_include_serial_keeps_target_serial_but_redacts_credentials_in_text(self):
        text = "owner PICO123456 token=extra-token"
        redacted = collector.redact_text(
            text, include_serial=True, requested_serial="PICO123456"
        )
        self.assertIn("PICO123456", redacted)
        self.assertNotIn("extra-token", redacted)

    def test_manifest_and_validate_reject_side_effectful_options(self):
        unsafe = [
            ["log", "-C"],
            ["log", "--clear=1"],
            ["log", "-f"],
            ["log", "--follow=1"],
            ["capture", "screenshot", "--replace=1"],
            ["capture", "screenshot", "--launch"],
            ["perf", "session", "close"],
            ["device", "info", "--format", "json", "-d", "PICO123456", "-d", "OTHER"],
            ["app", "install", "x.apk"],
            ["app", "uninstall", "pkg"],
            ["device", "reboot"],
            ["app", "kill", "pkg"],
        ]
        for argv in unsafe:
            with self.subTest(argv=argv):
                with self.assertRaises(collector.CollectorError):
                    collector.validate_command("unsafe", argv)

    def test_manifest_name_cannot_mask_unsafe_argv(self):
        with self.assertRaises(collector.CollectorError):
            collector.validate_command(
                "device-info", ["app", "install", "x.apk"]
            )

    def test_default_commands_are_read_only_exact_queries(self):
        allowed = {
            ("device", "list"),
            ("device", "info"),
            ("device", "battery"),
            ("device", "props"),
            ("app", "list"),
            ("log",),
        }
        forbidden = (
            "install", "uninstall", "clear", "kill", "reboot", "status",
            "connect", "disconnect", "push", "pull",
        )
        for name, argv in collector.DEFAULT_COMMANDS:
            parsed = collector.validate_command(name, argv)
            self.assertIn(parsed.position, allowed)
            joined = " ".join(argv).lower()
            for token in forbidden:
                self.assertNotIn(token, joined)
        default_positions = {
            collector.validate_command(name, argv).position
            for name, argv in collector.DEFAULT_COMMANDS
        }
        self.assertNotIn(("capture", "screenshot"), default_positions)
        self.assertNotIn(("perf", "session", "list"), default_positions)

    def test_output_dir_inside_git_worktree_via_cli_is_rejected_before_write(self):
        subprocess.run(["git", "init", "-q"], cwd=self.cwd, check=True)
        inside = self.cwd / "cli-inside"
        stdout = io.StringIO()
        stderr = io.StringIO()
        with redirect_stdout(stdout), redirect_stderr(stderr):
            code = collector.main(
                [
                    "--device",
                    "PICO123456",
                    "--output-dir",
                    str(inside),
                    "--json",
                ],
                runner=FakeRunner(),
                cwd=self.cwd,
            )
        self.assertNotEqual(code, 0)
        self.assertEqual(json.loads(stdout.getvalue())["status"], "failed")
        self.assertFalse(inside.exists())

    def test_output_dir_inside_worktree_metadata_is_rejected(self):
        subprocess.run(["git", "init", "-q"], cwd=self.cwd, check=True)
        with self.assertRaises(collector.CollectorError):
            collector.validate_output_dir(self.cwd / ".git" / "evidence", self.cwd)

    def test_relative_output_dir_is_resolved_against_cwd(self):
        self.assertEqual(
            collector.validate_output_dir(Path("relative-outside"), self.cwd),
            (self.cwd / "relative-outside").resolve(),
        )
        subprocess.run(["git", "init", "-q"], cwd=self.cwd, check=True)
        with self.assertRaises(collector.CollectorError):
            collector.validate_output_dir(Path("relative-inside"), self.cwd)

    def test_default_and_named_device_list_handles_target_and_other_states(self):
        commands = [("device-list", ["device", "list", "--format", "json"])]
        cases = [
            (
                "target-offline",
                {"data": {"devices": [{"id": "PICO123456", "state": "offline"}]}},
                "blocked",
                2,
            ),
            (
                "target-asleep",
                {"data": {"devices": [{"id": "PICO123456", "state": "asleep"}]}},
                "blocked",
                2,
            ),
            (
                "target-absent",
                {"data": {"devices": [{"id": "OTHER", "state": "device"}]}},
                "blocked",
                2,
            ),
            (
                "empty-list",
                {"data": {"devices": []}},
                "blocked",
                2,
            ),
            (
                "not-json",
                None,
                "failed",
                1,
            ),
        ]
        for name, payload, expected_status, expected_code in cases:
            with self.subTest(case=name):
                raw = "not-json" if payload is None else json.dumps(payload)
                runner = FakeRunner({"device:list": make_proc(raw)})
                output = Path(self.temp.name) / f"list-{name}"
                receipt, code = self.run_collect(
                    runner, commands=commands, output=output
                )
                self.assertEqual(receipt["status"], expected_status)
                self.assertEqual(code, expected_code)
                self.assertEqual(receipt["commands"][0]["status"], expected_status)

    def test_capture_screenshot_must_stay_inside_output_dir(self):
        outside = Path(self.temp.name) / "outside.png"
        commands = [
            (
                "capture-screenshot",
                ["capture", "screenshot", "--format", "json", "--out", str(outside)],
            )
        ]
        with self.assertRaises(collector.CollectorError):
            self.run_collect(FakeRunner(), commands=commands)
        self.assertFalse(outside.exists())

    def test_capture_screenshot_cannot_overlap_raw_or_receipt_paths(self):
        cases = (
            "raw/device-info.stdout",
            "raw/shot.png",
            "RAW/x.png",
            "receipt.json",
            "RECEIPT.JSON",
            "raw./device-info.stdout",
            "raw./x.png",
            "raw.",
            "raw /device-info.stdout",
            "raw /x.png",
            "raw ",
            "RAW./x.png",
            "Raw. /device-info.stdout",
            "RAW . /x.png",
            "receipt.json ",
            "receipt.json.",
            "RECEIPT.JSON...",
            "RECEIPT.JSON   ",
            "receipt.json. ",
            "ReCeIpT.JsOn .",
            "receipt.json/sub.png",
            "receipt.json /sub.png",
            "receipt.json./sub.png",
            r"raw.\device-info.stdout",
            r"RAW \x.png",
            r"receipt.json\sub.png",
            "artifacts/../raw/x.png",
            "artifacts/../raw./x.png",
            "artifacts/../receipt.json ",
        )
        for index, supplied in enumerate(cases):
            with self.subTest(supplied=supplied):
                output = Path(self.temp.name) / f"reserved-{index}"
                runner = FakeRunner()
                commands = [
                    (
                        "capture-screenshot",
                        ["capture", "screenshot", "--format", "json", "--out", supplied],
                    )
                ]
                with self.assertRaises(collector.CollectorError):
                    self.run_collect(runner, commands=commands, output=output)
                self.assertEqual(runner.calls, [])
                self.assertFalse(output.exists())

        # Also test --out=, -o, and absolute paths inside output_dir.
        output = Path(self.temp.name) / "reserved-forms"
        form_cases = (
            ["capture", "screenshot", "--format", "json", "--out=raw./device-info.stdout"],
            ["capture", "screenshot", "--format", "json", "-o", "receipt.json "],
            [
                "capture", "screenshot", "--format", "json",
                "--out", str(output / "raw." / "device-info.stdout"),
            ],
            [
                "capture", "screenshot", "--format", "json",
                "--out", str(output / "receipt.json "),
            ],
        )
        for argv in form_cases:
            with self.subTest(argv=argv):
                runner = FakeRunner()
                with self.assertRaises(collector.CollectorError):
                    self.run_collect(
                        runner,
                        commands=[("capture-screenshot", argv)],
                        output=output,
                    )
                self.assertEqual(runner.calls, [])
                self.assertFalse(output.exists())

    def test_windows_invalid_paths_ads_and_reserved_names_are_rejected(self):
        output = Path(self.temp.name) / "invalid-win-paths"
        bad_outs = (
            "artifacts/shot.png:stream",
            "raw:stream",
            "artifacts/sub:dir/shot.png",
            ":stream",
            "C:artifacts/shot.png",
            str(output / "artifacts" / "shot.png:ads"),
            "CON",
            "artifacts/CON",
            "artifacts/CON.png",
            "artifacts/nul.txt",
            "artifacts/PRN",
            "artifacts/aux.png",
            "artifacts/COM1.png",
            "artifacts/lpt9.png",
            "artifacts/con. ",
            "artifacts/a<b>c.png",
            "artifacts/a>b.png",
            'artifacts/a"b.png',
            "artifacts/a|b.png",
            "artifacts/a?b.png",
            "artifacts/a*b.png",
            "artifacts/...",
            "artifacts/   ",
            "artifacts/. .",
            "artifacts/",
            "raw./",
        )
        for supplied in bad_outs:
            with self.subTest(supplied=supplied):
                runner = FakeRunner()
                with self.assertRaises(collector.CollectorError):
                    self.run_collect(
                        runner,
                        commands=[
                            (
                                "capture-screenshot",
                                ["capture", "screenshot", "--format", "json", "--out", supplied],
                            )
                        ],
                        output=output,
                    )
                self.assertEqual(runner.calls, [])
                self.assertFalse(output.exists())

        # Direct predicate checks.
        for reserved_rel in (
            Path("raw") / "device-info.stdout",
            Path("raw.") / "device-info.stdout",
            Path("raw ") / "x.png",
            Path("RAW. ") / "x.png",
            Path("receipt.json "),
            Path("receipt.json."),
            Path("RECEIPT.JSON. "),
            Path("raw:stream"),
            Path("artifacts") / "CON.png",
        ):
            with self.subTest(reserved_rel=str(reserved_rel)):
                self.assertTrue(
                    collector._is_reserved_evidence_path(output / reserved_rel, output)
                )
        self.assertFalse(
            collector._is_reserved_evidence_path(output / "artifacts" / "shot.png", output)
        )

        # Output directory validation rejects trailing dot/space, ADS, and reserved names.
        for bad_name in ("evidence.", "evidence ", "ev:ads", "CON", "nul.dir"):
            with self.subTest(output_dir=bad_name):
                with self.assertRaises(collector.CollectorError):
                    collector.validate_output_dir(Path(self.temp.name) / bad_name, self.cwd)

    def test_duplicate_screenshot_targets_are_rejected_before_write(self):
        alias_pairs = (
            ("artifacts/same.png", "artifacts/./same.png"),
            ("artifacts/same.png", "artifacts/same.png "),
            ("artifacts/same.png", "artifacts/same.png."),
            ("artifacts/same.png", "ARTIFACTS/SAME.PNG."),
            ("artifacts/same.png", r"artifacts\SAME.png "),
        )
        for index, (first, second) in enumerate(alias_pairs):
            with self.subTest(first=first, second=second):
                output = Path(self.temp.name) / f"dup-{index}"
                runner = FakeRunner()
                commands = [
                    (
                        "capture-one",
                        ["capture", "screenshot", "--format", "json", "--out", first],
                    ),
                    (
                        "capture-two",
                        ["capture", "screenshot", "--format", "json", "--out", second],
                    ),
                ]
                with self.assertRaises(collector.CollectorError):
                    self.run_collect(runner, commands=commands, output=output)
                self.assertEqual(runner.calls, [])
                self.assertFalse(output.exists())

    def test_capture_screenshot_trailing_dot_and_space_are_canonicalized_in_argv(self):
        for index, (supplied, expected_rel) in enumerate(
            (
                ("custom/shot.png ", "custom/shot.png"),
                ("custom/shot. ", "custom/shot.png"),
            )
        ):
            with self.subTest(supplied=supplied):
                output = Path(self.temp.name) / f"canon-{index}"
                captured = {}

                def capture_response(argv, captured=captured):
                    out = argv[argv.index("--out") + 1]
                    captured["out"] = out
                    Path(out).write_bytes(make_png(pattern=True))
                    return make_proc(
                        json.dumps({"tool_status": "SUCCESS", "data": {"captured": True}})
                    )

                runner = FakeRunner(
                    {
                        "device:info": make_proc(device_info_json()),
                        "capture:screenshot": capture_response,
                    }
                )
                commands = [
                    ("device-info", ["device", "info", "--format", "json"]),
                    (
                        "capture-screenshot",
                        ["capture", "screenshot", "--format", "json", "--out", supplied],
                    ),
                ]
                receipt, code = self.run_collect(runner, commands=commands, output=output)
                self.assertEqual(code, 0)
                self.assertFalse(captured["out"].endswith((" ", ".")))
                self.assertEqual(
                    receipt["commands"][1]["screenshot_path"], expected_rel
                )
                shot_artifacts = [
                    item for item in receipt["artifacts"] if item["kind"] == "screenshot"
                ]
                self.assertEqual(len(shot_artifacts), 1)
                self.assertEqual(shot_artifacts[0]["path"], expected_rel)
                self.assertEqual(
                    shot_artifacts[0]["sha256"],
                    collector.sha256_bytes((output / expected_rel).read_bytes()),
                )

    def test_reserved_command_names_are_sanitized_in_derived_raw_paths(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(device_info_json()),
            }
        )
        commands = [
            ("CON", ["device", "list", "--format", "json"]),
            ("nul", ["device", "info", "--format", "json"]),
            ("COM1.", ["device", "list", "--format", "json"]),
            ("LPT9 ", ["device", "list", "--format", "json"]),
        ]
        receipt, code = self.run_collect(runner, commands=commands)
        self.assertEqual(code, 0)
        names = [item["name"] for item in receipt["commands"]]
        self.assertEqual(names, ["cmd-con", "cmd-nul", "cmd-com1", "cmd-lpt9"])
        for item in receipt["commands"]:
            self.assertTrue((self.output / item["stdout_path"]).is_file())
            self.assertTrue((self.output / item["stderr_path"]).is_file())

    def test_receipt_hardlink_is_refused_without_modifying_victim(self):
        victim = Path(self.temp.name) / "victim.txt"
        victim.write_text("untouched victim\n", encoding="utf-8")
        self.output.mkdir(parents=True)
        os.link(victim, self.output / "receipt.json")
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(device_info_json()),
            }
        )
        with self.assertRaises(collector.CollectorError):
            self.run_collect(runner)
        self.assertEqual(victim.read_text(encoding="utf-8"), "untouched victim\n")
        self.assertEqual(runner.calls, [])

    def test_artifact_hardlink_is_refused_before_runner_executes(self):
        victim = Path(self.temp.name) / "victim-artifact.txt"
        victim.write_text("untouched artifact victim\n", encoding="utf-8")
        raw = self.output / "raw"
        raw.mkdir(parents=True)
        os.link(victim, raw / "device-list.stdout")
        runner = FakeRunner()
        with self.assertRaises(collector.CollectorError):
            self.run_collect(runner)
        self.assertEqual(victim.read_text(encoding="utf-8"), "untouched artifact victim\n")
        self.assertEqual(runner.calls, [])

    def test_receipt_symlink_and_reparse_are_refused(self):
        victim = Path(self.temp.name) / "victim-symlink.txt"
        victim.write_text("untouched symlink victim\n", encoding="utf-8")
        self.output.mkdir(parents=True)
        link = self.output / "receipt.json"
        link.write_text("placeholder\n", encoding="utf-8")
        real_lstat = os.lstat
        fake_stats = (
            ("symlink", SimpleNamespace(st_mode=stat.S_IFLNK | 0o777, st_nlink=1, st_file_attributes=0)),
            ("reparse", SimpleNamespace(st_mode=stat.S_IFREG | 0o644, st_nlink=1, st_file_attributes=0x0400)),
        )
        for label, fake_info in fake_stats:
            with self.subTest(kind=label):
                runner = FakeRunner()

                def fake_lstat(path, fake_info=fake_info):
                    if Path(path) == link:
                        return fake_info
                    return real_lstat(path)

                with mock.patch.object(
                    collector.stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x0400, create=True
                ), mock.patch.object(collector.os, "lstat", side_effect=fake_lstat):
                    with self.assertRaises(collector.CollectorError):
                        self.run_collect(runner)
                self.assertEqual(runner.calls, [])
                self.assertEqual(victim.read_text(encoding="utf-8"), "untouched symlink victim\n")

    def test_linked_output_subdirectory_is_refused(self):
        other_repo = Path(self.temp.name) / "other-repo"
        other_repo.mkdir()
        subprocess.run(["git", "init", "-q"], cwd=other_repo, check=True)
        linked = self.output / "linked"
        linked.mkdir(parents=True)
        real_lstat = os.lstat
        fake_stats = (
            ("symlink", SimpleNamespace(st_mode=stat.S_IFLNK | 0o777, st_nlink=1, st_file_attributes=0)),
            ("reparse", SimpleNamespace(st_mode=stat.S_IFDIR | 0o755, st_nlink=1, st_file_attributes=0x0400)),
        )
        for label, fake_info in fake_stats:
            with self.subTest(kind=label):
                runner = FakeRunner()

                def fake_lstat(path, fake_info=fake_info):
                    if Path(path) == linked:
                        return fake_info
                    return real_lstat(path)

                with mock.patch.object(
                    collector.stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x0400, create=True
                ), mock.patch.object(collector.os, "lstat", side_effect=fake_lstat):
                    with self.assertRaises(collector.CollectorError):
                        self.run_collect(
                            runner,
                            commands=[
                                (
                                    "capture-screenshot",
                                    ["capture", "screenshot", "--format", "json", "--out", "linked/shot.png"],
                                )
                            ],
                        )
                self.assertEqual(runner.calls, [])
                self.assertFalse((other_repo / "shot.png").exists())

        if os.name == "nt":
            import _winapi

            junction_output = Path(self.temp.name) / "junction-evidence"
            junction_output.mkdir(parents=True)
            junction = junction_output / "linked"
            _winapi.CreateJunction(str(other_repo), str(junction))
            runner = FakeRunner()
            with self.assertRaises(collector.CollectorError):
                self.run_collect(
                    runner,
                    commands=[
                        (
                            "capture-screenshot",
                            ["capture", "screenshot", "--format", "json", "--out", "linked/shot.png"],
                        )
                    ],
                    output=junction_output,
                )
            self.assertEqual(runner.calls, [])
            self.assertFalse((other_repo / "shot.png").exists())

    def test_output_target_guards_reject_links_hardlinks_and_nonregular_files(self):
        self.output.mkdir(parents=True)
        target = self.output / "receipt.json"
        target.write_text("x", encoding="utf-8")
        cases = (
            ("symlink", SimpleNamespace(st_mode=stat.S_IFLNK | 0o777, st_nlink=1, st_file_attributes=0)),
            ("reparse", SimpleNamespace(st_mode=stat.S_IFREG | 0o644, st_nlink=1, st_file_attributes=0x0400)),
            ("hardlink", SimpleNamespace(st_mode=stat.S_IFREG | 0o644, st_nlink=2, st_file_attributes=0)),
            ("directory", SimpleNamespace(st_mode=stat.S_IFDIR | 0o755, st_nlink=1, st_file_attributes=0)),
        )
        for label, fake_info in cases:
            with self.subTest(kind=label):
                with mock.patch.object(
                    collector.stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x0400, create=True
                ), mock.patch.object(collector.os, "lstat", return_value=fake_info):
                    with self.assertRaises(collector.CollectorError):
                        collector._assert_safe_writable_target(target)

    def test_capture_screenshot_explicit_relative_out_is_normalized_inside(self):
        captured = {}

        def capture_response(argv):
            out = Path(argv[argv.index("--out") + 1])
            captured["out"] = out
            out.write_bytes(make_png(pattern=True))
            return make_proc(
                json.dumps({"tool_status": "SUCCESS", "data": {"captured": True}})
            )

        runner = FakeRunner(
            {
                "device:info": make_proc(device_info_json()),
                "capture:screenshot": capture_response,
            }
        )
        commands = [
            ("device-info", ["device", "info", "--format", "json"]),
            (
                "capture-screenshot",
                [
                    "capture", "screenshot", "--format", "json",
                    "--out", "custom/shot",
                ],
            ),
        ]
        receipt, code = self.run_collect(runner, commands=commands)
        self.assertEqual(code, 0)
        self.assertTrue(str(captured["out"]).endswith(".png"))
        self.assertIn("custom/shot.png", json.dumps(receipt))

    def test_required_cli_arguments_and_invalid_timeout_are_rejected(self):
        for argv in (
            ["--output-dir", str(self.output)],
            ["--device", "PICO123456"],
            ["--device", "PICO123456", "--output-dir", str(self.output), "--timeout", "0"],
            ["--device", "PICO123456", "--output-dir", str(self.output), "--timeout", "nan"],
        ):
            with self.subTest(argv=argv):
                with redirect_stderr(io.StringIO()):
                    if "--timeout" in argv:
                        code = collector.main(argv, runner=FakeRunner(), cwd=self.cwd)
                        self.assertNotEqual(code, 0)
                    else:
                        with self.assertRaises(SystemExit) as raised:
                            collector.main(argv, runner=FakeRunner(), cwd=self.cwd)
                        self.assertNotEqual(raised.exception.code, 0)

    def test_windows_cmd_prepare_quotes_and_rejects_unsafe_characters(self):
        shim = Path(self.temp.name) / "pico-cli.cmd"
        shim.write_text("@echo off\n", encoding="utf-8")
        previous_comspec = os.environ.get("COMSPEC")
        previous_which = collector.shutil.which
        try:
            os.environ["COMSPEC"] = r"C:\Windows\system32\cmd.exe"
            collector.shutil.which = lambda name: str(shim) if name == "pico-cli" else None
            prepared = collector._prepare_command(["pico-cli", "device", "info"])
        finally:
            collector.shutil.which = previous_which
            if previous_comspec is None:
                os.environ.pop("COMSPEC", None)
            else:
                os.environ["COMSPEC"] = previous_comspec
        self.assertIsInstance(prepared, str)
        self.assertTrue(prepared.startswith(r'"C:\Windows\system32\cmd.exe" /d /s /c '))
        self.assertIn(str(shim), prepared)
        self.assertNotIn('""C:\\Windows', prepared)
        for unsafe in ("a&b", "a|b", "a>b", "a<b", "a^b", "a\nb", "a%b", "a!b", 'a"b'):
            with self.subTest(arg=unsafe):
                with self.assertRaises(collector.CollectorError):
                    collector._windows_cmd_quote(unsafe)

    def test_png_decoder_rejects_blank_and_malformed_images(self):
        self.assertIn("entirely black", collector._screenshot_pixel_problem(
            make_png(pixel=(0, 0, 0))
        ))
        self.assertIn("entirely white", collector._screenshot_pixel_problem(
            make_png(pixel=(255, 255, 255))
        ))
        self.assertIn("single dominant color", collector._screenshot_pixel_problem(
            make_png(pixel=(20, 120, 220))
        ))
        rgba = make_png(pattern=True, color_type=6)
        self.assertEqual(collector._screenshot_pixel_problem(rgba), "")
        self.assertIn("empty", collector._png_problem(b""))
        self.assertIn("not a PNG", collector._png_problem(b"not-png"))

    def test_non_json_text_output_for_json_command_fails(self):
        commands = [("log-snapshot", ["log", "--lines", "1", "--format", "json"])]
        receipt, code = self.run_collect(
            FakeRunner({"log": make_proc("plain log line")}), commands=commands
        )
        self.assertEqual(code, 1)
        self.assertEqual(receipt["status"], "failed")
        self.assertEqual(receipt["commands"][0]["status"], "failed")

    def test_logcat_accepts_package_option_and_rejects_side_effect_options(self):
        parsed = collector.validate_command(
            "logcat",
            ["app", "logcat", "-p", "com.example.app", "--lines", "20", "--format", "json"],
        )
        self.assertEqual(parsed.position, ("app", "logcat"))
        for argv in (
            ["app", "logcat", "-C"],
            ["app", "logcat", "--clear"],
            ["app", "logcat", "--follow"],
        ):
            with self.subTest(argv=argv):
                with self.assertRaises(collector.CollectorError):
                    collector.validate_command("logcat", argv)

    def test_tool_version_failure_marks_receipt_failed_even_with_successful_queries(self):
        def fail_version(argv, timeout):
            if argv[1:] == ["--version"]:
                return make_proc(stderr="version failed", code=3)
            return make_proc(device_info_json())

        receipt, code = self.run_collect(fail_version)
        self.assertEqual(code, 1)
        self.assertEqual(receipt["status"], "failed")
        self.assertEqual(receipt["tool_version"], "unknown")
        self.assertTrue(
            any(item["path"] == "raw/version-error.txt" for item in receipt["artifacts"])
        )

    def test_tool_version_and_error_are_redacted_by_default(self):
        def leaky_version(argv, timeout):
            if argv[1:] == ["--version"]:
                return make_proc(
                    "pico-cli/1.0.0 PICO123456 secret=abc\nsecond line PICO123456"
                )
            if argv[:3] == ["pico-cli", "device", "list"]:
                return make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                )
            return make_proc(device_info_json())

        receipt, code = self.run_collect(leaky_version)
        self.assertEqual(code, 0)
        self.assertNotIn("PICO123456", json.dumps(receipt))
        self.assertNotIn("secret=abc", json.dumps(receipt))
        self.assertIn("[REDACTED]", receipt["tool_version"])

        def explode_version(argv, timeout):
            if argv[1:] == ["--version"]:
                raise OSError("runner exploded serial=PICO123456 secret=abc")
            if argv[:3] == ["pico-cli", "device", "list"]:
                return make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                )
            return make_proc(device_info_json())

        output = Path(self.temp.name) / "version-error-redaction"
        receipt, code = self.run_collect(
            explode_version, output=output
        )
        self.assertEqual(code, 1)
        version_error = (output / "raw/version-error.txt").read_text(encoding="utf-8")
        self.assertNotIn("PICO123456", version_error)
        self.assertNotIn("secret=abc", version_error)
        self.assertNotIn("PICO123456", json.dumps(receipt))
        self.assertNotIn("secret=abc", json.dumps(receipt))

    def test_missing_pico_cli_runner_oserror_is_failed(self):
        def missing(argv, timeout):
            raise FileNotFoundError("pico-cli not found")

        receipt, code = self.run_collect(missing)
        self.assertEqual(code, 1)
        self.assertEqual(receipt["status"], "failed")
        self.assertTrue(all(item["status"] != "passed" for item in receipt["commands"]))

    def test_real_shaped_device_list_injects_device_only_for_targeted_commands(self):
        listing = {
            "tool_name": "device list",
            "tool_status": "SUCCESS",
            "data": {
                "devices": [
                    {"id": "OTHER-DEVICE", "state": "offline"},
                    {"id": "PICO123456", "state": "device"},
                ]
            },
            "errors": [],
        }
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps(listing)),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 0)
        self.assertEqual(receipt["status"], "passed")
        list_call = runner.calls[1][0]
        info_call = runner.calls[2][0]
        self.assertNotIn("--device", list_call)
        self.assertEqual(info_call[-2:], ["--device", "PICO123456"])
        self.assertNotIn("OTHER-DEVICE", json.dumps(receipt))

    def test_device_info_nested_shapes_are_extracted(self):
        nested = {
            "tool_status": "SUCCESS",
            "data": {
                "device": {"id": "PICO123456", "model": "PICO 4 Ultra"},
                "android": {"androidVersion": "14", "abi": "arm64-v8a"},
                "picoOs": {"version": "6.0.0"},
            },
        }
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(json.dumps(nested)),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 0)
        self.assertEqual(receipt["device"]["model"], "PICO 4 Ultra")
        self.assertEqual(receipt["device"]["os"], "14")
        self.assertEqual(receipt["device"]["abi"], "arm64-v8a")
        self.assertEqual(receipt["device"]["pico_os"], "6.0.0")

    def test_targeted_command_with_wrong_explicit_device_is_rejected(self):
        commands = [
            (
                "wrong-device",
                ["device", "info", "--format", "json", "--device", "OTHER-DEVICE"],
            )
        ]
        with self.assertRaises(collector.CollectorError):
            self.run_collect(FakeRunner(), commands=commands)

    def test_duplicate_device_option_is_rejected(self):
        with self.assertRaises(collector.CollectorError):
            collector.validate_command(
                "dup-device",
                [
                    "device", "info", "--format", "json",
                    "--device", "PICO123456", "--device", "OTHER",
                ],
            )

    def test_custom_command_name_cannot_escape_raw_directory(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(device_info_json()),
            }
        )
        commands = [
            ("../../escaped", ["device", "list", "--format", "json"]),
            ("../../escaped", ["device", "info", "--format", "json"]),
        ]
        receipt, code = self.run_collect(runner, commands=commands)
        self.assertEqual(code, 0)
        names = [item["name"] for item in receipt["commands"]]
        self.assertEqual(names, ["escaped", "escaped-2"])
        for item in receipt["commands"]:
            self.assertTrue(item["stdout_path"].startswith("raw/"))
            self.assertNotIn("..", item["stdout_path"])
        self.assertFalse((self.cwd.parent / "escaped").exists())
        self.assertFalse((self.output.parent / "escaped").exists())

    def test_manifest_rejects_non_string_name(self):
        with self.assertRaises(collector.CollectorError):
            collector.parse_command_manifest(
                json.dumps([{"name": 123, "argv": ["device", "list"]}])
            )

    def test_manifest_rejects_unsafe_output_names_are_normalized(self):
        parsed = collector.parse_command_manifest(
            json.dumps(
                [
                    {"name": "../../same", "argv": ["device", "list", "--format", "json"]},
                    {"name": "../../same", "argv": ["device", "info", "--format", "json"]},
                ]
            )
        )
        self.assertEqual([name for name, _ in parsed], ["same", "same-2"])

    def test_manifest_deduplicates_normalized_command_names(self):
        parsed = collector.parse_command_manifest(
            json.dumps(
                [
                    {"name": "a/b", "argv": ["device", "list", "--format", "json"]},
                    {"name": "a\\b", "argv": ["device", "info", "--format", "json"]},
                ]
            )
        )
        self.assertEqual([name for name, _ in parsed], ["a-b", "a-b-2"])

    def test_serial_is_redacted_by_default_even_in_raw_stdout(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 0)
        self.assertEqual(receipt["device"]["serial"], "[REDACTED]")
        self.assertNotIn("PICO123456", json.dumps(receipt))
        raw_info = (self.output / "raw/device-info.stdout").read_text(encoding="utf-8")
        raw_list = (self.output / "raw/device-list.stdout").read_text(encoding="utf-8")
        self.assertNotIn("PICO123456", raw_info)
        self.assertNotIn("PICO123456", raw_list)

    def test_include_serial_allows_serial_in_receipt(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner, include_serial=True)
        self.assertEqual(code, 0)
        self.assertEqual(receipt["device"]["serial"], "PICO123456")

    def test_command_nonzero_exit_is_failed_and_cli_nonzero(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps({"data": {"devices": []}})),
                "device:info": make_proc(stderr="device command failed", code=7),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 1)
        self.assertEqual(receipt["status"], "failed")
        info = next(item for item in receipt["commands"] if item["name"] == "device-info")
        self.assertEqual(info["status"], "failed")
        self.assertEqual(info["exit_code"], 7)
        self.assertIn("exit code 7", info["reason"])

    def test_missing_device_is_failed_or_blocked_and_nonzero(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(stderr="No ADB devices found. Device not connected", code=1),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertNotEqual(code, 0)
        self.assertIn(receipt["status"], {"failed", "blocked"})
        list_record = receipt["commands"][0]
        self.assertNotEqual(list_record["status"], "passed")
        self.assertEqual(list_record["exit_code"], 1)

    def test_asleep_or_screen_off_is_blocked(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps({"data": {"state": "asleep", "screenOn": False}})),
                "device:info": make_proc(device_info_json()),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 2)
        self.assertEqual(receipt["status"], "blocked")
        self.assertEqual(receipt["commands"][0]["status"], "blocked")
        self.assertIn("asleep", receipt["commands"][0]["reason"])

    def test_screenshot_failure_is_blocked_never_passed(self):
        commands = [
            ("device-info", ["device", "info", "--format", "json"]),
            ("capture-screenshot", ["capture", "screenshot", "--format", "json"]),
        ]
        runner = FakeRunner(
            {
                "device:info": make_proc(device_info_json()),
                "capture:screenshot": make_proc(stderr="screenshot failed: black screen", code=1),
            }
        )
        receipt, code = self.run_collect(runner, commands=commands)
        self.assertIn(code, {1, 2})
        self.assertIn(receipt["status"], {"failed", "blocked"})
        self.assertNotEqual(receipt["commands"][1]["status"], "passed")

    def test_invalid_device_info_json_is_failed(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps({"data": {"devices": []}})),
                "device:info": make_proc("not json at all"),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 1)
        self.assertEqual(receipt["status"], "failed")
        self.assertIn("invalid JSON", receipt["commands"][1]["reason"])

    def test_incomplete_device_info_is_failed_not_passed(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(json.dumps({"data": {"devices": []}})),
                "device:info": make_proc(json.dumps({"data": {"model": "PICO"}})),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 1)
        self.assertEqual(receipt["status"], "failed")
        self.assertIn("missing model/OS/ABI", receipt["commands"][1]["reason"])

    def test_output_dir_inside_repository_is_rejected_before_write(self):
        subprocess.run(["git", "init", "-q"], cwd=self.cwd, check=True)
        inside = self.cwd / "evidence"
        with self.assertRaises(collector.CollectorError):
            self.run_collect(FakeRunner(), output=inside)
        self.assertFalse(inside.exists())

    def test_output_dir_inside_other_repo_from_outside_cwd_is_rejected(self):
        outside = Path(self.temp.name) / "outside"
        outside.mkdir()
        other_repo = Path(self.temp.name) / "other-repo"
        other_repo.mkdir()
        subprocess.run(["git", "init", "-q"], cwd=other_repo, check=True)
        target = other_repo / "nested" / "evidence"
        with self.assertRaises(collector.CollectorError):
            collector.validate_output_dir(target, outside)
        with self.assertRaises(collector.CollectorError):
            collector.collect(
                device="PICO123456",
                output_dir=target,
                commands=self.commands,
                runner=FakeRunner(),
                cwd=outside,
            )
        self.assertFalse(target.exists())

    def test_output_dir_inside_other_worktree_git_file_is_rejected(self):
        outside = Path(self.temp.name) / "outside-wt"
        outside.mkdir()
        worktree = Path(self.temp.name) / "linked-worktree"
        worktree.mkdir()
        (worktree / ".git").write_text("gitdir: ../somewhere\n", encoding="utf-8")
        target = worktree / "evidence"
        with self.assertRaises(collector.CollectorError):
            collector.validate_output_dir(target, outside)
        self.assertFalse(target.exists())

    def test_output_dir_outside_repository_passes_validation(self):
        resolved = collector.validate_output_dir(self.output, self.cwd)
        self.assertEqual(resolved, self.output.resolve())

    def test_default_runner_disables_pico_cli_telemetry_per_call(self):
        original = os.environ.get("PICO_CLI_NO_TELEMETRY")
        os.environ.pop("PICO_CLI_NO_TELEMETRY", None)
        try:
            with mock.patch.object(
                collector.subprocess,
                "run",
                return_value=make_proc(),
            ) as run_mock:
                collector.default_runner(["pico-cli", "device", "list"], 5.0)
            self.assertNotIn("PICO_CLI_NO_TELEMETRY", os.environ)
            kwargs = run_mock.call_args.kwargs
            self.assertEqual(kwargs["env"].get("PICO_CLI_NO_TELEMETRY"), "1")
            self.assertFalse(kwargs["shell"])
        finally:
            if original is None:
                os.environ.pop("PICO_CLI_NO_TELEMETRY", None)
            else:
                os.environ["PICO_CLI_NO_TELEMETRY"] = original

    def test_sensitive_json_fields_and_credentials_are_redacted(self):
        secret_payload = {
            "data": {
                "id": "PICO123456",
                "model": "PICO 4 Ultra",
                "androidVersion": "14",
                "abi": "arm64-v8a",
                "token": "should-not-leak",
                "nested": {
                    "authorization": "Bearer abcdef1234567890",
                    "password": "hunter2",
                    "cookie": "session=xyz",
                    "note": "Authorization: Bearer abcdef1234567890 password=secret",
                },
            }
        }
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                ),
                "device:info": make_proc(json.dumps(secret_payload)),
            }
        )
        receipt, code = self.run_collect(runner)
        self.assertEqual(code, 0)
        raw = (self.output / "raw/device-info.stdout").read_text(encoding="utf-8")
        for forbidden in ("should-not-leak", "abcdef1234567890", "hunter2", "session=xyz", "password=secret"):
            self.assertNotIn(forbidden, raw)
            self.assertNotIn(forbidden, json.dumps(receipt))
        self.assertIn("[REDACTED]", raw)

    def test_redact_text_handles_private_key_and_url_credentials(self):
        # Build the marker at runtime so the source itself contains no key literal.
        marker = "-----BEGIN " + "PRIVATE KEY-----"
        end_marker = "-----END " + "PRIVATE KEY-----"
        text = f"{marker}\nabc123\n{end_marker}\n"
        text += "https://user:pass@example.test/path\n"
        text += "Proxy-Authorization: Basic dXNlcjpwYXNz\n"
        redacted = collector.redact_text(text, include_serial=False)
        self.assertNotIn("abc123", redacted)
        self.assertNotIn("user:pass", redacted)
        self.assertNotIn("dXNlcjpwYXNz", redacted)
        self.assertIn("[REDACTED]", redacted)

    def test_side_effectful_commands_are_rejected(self):
        for argv in (
            ["app", "install", "x.apk"],
            ["app", "uninstall", "com.example"],
            ["log", "--clear"],
            ["app", "stop", "com.example"],
            ["device", "connect", "host:5555"],
            ["files", "rm", "/sdcard/x"],
            ["perf", "session", "list"],
            ["perf", "session", "list", "--port", "8080"],
        ):
            with self.subTest(argv=argv):
                with self.assertRaises(collector.CollectorError):
                    collector.validate_command("unsafe", argv)

    def test_perf_session_list_is_not_exposed_as_read_only(self):
        with self.assertRaises(collector.CollectorError):
            collector.validate_command(
                "perf-session-list", ["perf", "session", "list"]
            )
        self.assertNotIn(("perf", "session", "list"), collector.ALLOWED_POSITIONS)

    def test_manifest_json_parsing_and_default_queries(self):
        parsed = collector.parse_command_manifest(
            json.dumps([["device", "info", "--format", "json"], {"name": "apps", "argv": ["app", "list", "--format", "json"]}])
        )
        self.assertEqual(parsed[0][1][0], "device")
        self.assertEqual(parsed[1][0], "apps")
        self.assertTrue(any(name == "device-info" for name, _ in collector.DEFAULT_COMMANDS))
        self.assertFalse(any(name == "capture-screenshot" for name, _ in collector.DEFAULT_COMMANDS))
        self.assertFalse(any("install" in argv or "uninstall" in argv for _, argv in collector.DEFAULT_COMMANDS))

    def test_cli_json_summary_returns_nonzero_on_failure(self):
        output = Path(self.temp.name) / "cli-evidence"
        runner = FakeRunner(
            {
                "device:list": make_proc(stderr="device disconnected", code=1),
                "device:info": make_proc(stderr="device disconnected", code=1),
            }
        )
        stdout = io.StringIO()
        stderr = io.StringIO()
        with redirect_stdout(stdout), redirect_stderr(stderr):
            code = collector.main(
                [
                    "--device", "PICO123456",
                    "--output-dir", str(output),
                    "--commands", json.dumps([["device", "info", "--format", "json"]]),
                    "--json",
                ],
                runner=runner,
                cwd=self.cwd,
            )
        self.assertEqual(code, 1)
        summary = json.loads(stdout.getvalue())
        self.assertEqual(summary["status"], "failed")
        self.assertEqual(summary["exit_code"], 1)

    def test_cli_rejects_missing_device_argument(self):
        stdout = io.StringIO()
        stderr = io.StringIO()
        with redirect_stdout(stdout), redirect_stderr(stderr):
            with self.assertRaises(SystemExit) as raised:
                collector.main(
                    ["--output-dir", str(self.output)],
                    runner=FakeRunner(),
                    cwd=self.cwd,
                )
        self.assertNotEqual(raised.exception.code, 0)

    def test_unverified_when_no_device_info_command_was_requested(self):
        runner = FakeRunner(
            {
                "device:list": make_proc(
                    json.dumps(
                        {"data": {"devices": [{"id": "PICO123456", "state": "device"}]}}
                    )
                )
            }
        )
        receipt, code = self.run_collect(
            runner,
            commands=[("device-list", ["device", "list", "--format", "json"])],
        )
        self.assertEqual(code, 2)
        self.assertEqual(receipt["status"], "unverified")


if __name__ == "__main__":
    unittest.main(verbosity=2)
