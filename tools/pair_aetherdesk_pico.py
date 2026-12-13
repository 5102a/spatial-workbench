#!/usr/bin/env python3
"""Auto-pair a local Windows/macOS/Linux AetherDesk host with Pico Spatial Workbench over ADB.

Reads the host's runtime endpoint_id & LAN direct_addr from an `aether-host --print-addr-file`
output file and pushes a local, device-scoped `aether_autopair.json` onto the target Pico headset's
app-external files directory so `StreamSurfaceWindow` connects automatically on open.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

PACKAGE_NAME = "com.spatialworkbench.agentworkbench"
REMOTE_AUTOPAIR_PATH = f"/sdcard/Android/data/{PACKAGE_NAME}/files/aether_autopair.json"


def _subprocess_kwargs() -> dict[str, object]:
    kwargs: dict[str, object] = {
        "capture_output": True,
        "text": True,
        "encoding": "utf-8",
        "errors": "replace",
    }
    if os.name == "nt":
        kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
    return kwargs


def parse_addr_file(path: Path, preferred_subnet: str = "") -> tuple[str, str]:
    endpoint_id = ""
    direct_addrs: list[str] = []
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if line.startswith("endpoint_id="):
            endpoint_id = line.split("=", 1)[1].strip()
        elif line.startswith("direct_addr="):
            addr = line.split("=", 1)[1].strip()
            if addr and not addr.startswith("127.") and not addr.startswith("["):
                direct_addrs.append(addr)
    if not endpoint_id:
        raise ValueError(f"Missing endpoint_id in {path}")
    chosen = ""
    if preferred_subnet:
        for addr in direct_addrs:
            if addr.startswith(preferred_subnet):
                chosen = addr
                break
    if not chosen and direct_addrs:
        chosen = direct_addrs[0]
    return endpoint_id, chosen


def main() -> int:
    parser = argparse.ArgumentParser(description="Pair local AetherDesk host with Pico Space Pro over ADB.")
    parser.add_argument("--adb", default="adb", help="Path to adb binary.")
    parser.add_argument("--serial", required=True, help="ADB device serial (e.g. <headset-ip>:5555).")
    parser.add_argument("--addr-file", required=True, type=Path, help="Path written by aether-host --print-addr-file.")
    parser.add_argument("--host-name", default="Windows PC", help="Friendly host label shown in headset UI.")
    parser.add_argument("--prefer-subnet", default="", help="Optional IPv4 prefix (e.g. 192.168.1.) to prefer.")
    parser.add_argument("--relay-url", default="", help="Optional custom relay URL.")
    args = parser.parse_args()

    endpoint_id, direct_addr = parse_addr_file(args.addr_file, preferred_subnet=args.prefer_subnet)
    payload = {
        "hostId": endpoint_id,
        "hostName": args.host_name,
        "directAddr": direct_addr,
        "relayUrl": args.relay_url,
        "autoConnect": True,
    }

    adb_base = [args.adb, "-s", args.serial]
    subprocess.run(
        adb_base + ["shell", "mkdir", "-p", f"/sdcard/Android/data/{PACKAGE_NAME}/files"],
        check=True,
        **_subprocess_kwargs(),
    )
    with tempfile.NamedTemporaryFile("w", suffix=".json", encoding="utf-8", delete=False) as tmp:
        json.dump(payload, tmp, ensure_ascii=False, indent=2)
        tmp_path = Path(tmp.name)
    try:
        subprocess.run(
            adb_base + ["push", str(tmp_path), REMOTE_AUTOPAIR_PATH],
            check=True,
            **_subprocess_kwargs(),
        )
    finally:
        tmp_path.unlink(missing_ok=True)

    print(f"Paired {args.host_name} ({direct_addr or 'auto'}) -> {args.serial}:{REMOTE_AUTOPAIR_PATH}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
