# AgentOS contract consumer

English · [简体中文](README.zh-CN.md)

Offline consumer verifier for the three AgentOS base contracts over the common correlation fields E (`correlation-v1`): `decision-receipt/v1` (D), `resource-lease/v1` (L) and `action-receipt/v1` (A). Python 3.12+ standard library only: no network, no clock, no Gradle. Nothing is written to disk.

- `verify.py` — Draft 2020-12 subset engine plus the receiver rules of E, D, L and A. Returns `accept` or the first contract error code.
- `fixtures.py` — synthetic spatial-workbench scenario (takeover approval, headset lease, estop audit) with accept and reject cases. Every value is synthetic; the only absolute paths use `/tmp/sw-synthetic/`.
- `schemas/` — byte copies of the four frozen upstream schemas, pinned by SHA-256 in `verify.py` and checked before use. MIT licensed, Copyright (c) 2026 5102a and AgentOS contributors.
- `test_verify.py` — unit tests for the matrix, the strict RFC 3339 parser, the pins and the upstream re-check.

Run from the [repository root](../../README.md):

```sh
python3 -I -B tools/agentos_contract_consumer/verify.py
python3 -B tools/agentos_contract_consumer/test_verify.py
python3 -I -B tools/agentos_contract_consumer/verify.py --upstream <agentos-checkout>
```

The first command prints every case per grid with its expected rejection code and exits `1` on any mismatch. The third command additionally re-checks a frozen upstream checkout read-only: `HEAD` against the pinned commit, the three `manifest.json` digests, every digest listed in each manifest, unlisted files, and replays the upstream `fixtures/index.json` samples through this verifier. Pass the checkout path yourself; it is never stored in the repository. Exit codes: `0` pass, `1` mismatch, `2` usage error.
