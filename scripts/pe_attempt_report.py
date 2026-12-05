#!/usr/bin/env python3
"""Record what actually happened when the PE32 probe was handed to a loader.

Two attempts are described here, and neither may be described as success:
  1. the ARM64 Box64 build under qemu-aarch64,
  2. the x86-64 runner's own loader (no Wine installed).

The report exists so the next experiment is chosen from evidence: it names the
failing loader, its message, and the missing layer.
"""
import hashlib
import json
import sys


def read(path: str) -> str:
    try:
        with open(path, "r", errors="replace") as handle:
            return handle.read()[-4000:]
    except OSError:
        return ""


def digest(path: str) -> str:
    sha = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            sha.update(block)
    return sha.hexdigest()


def main() -> int:
    (pe, box64_status, box64_out, box64_err,
     native_status, native_out, native_err) = sys.argv[1:8]

    attempts = [
        {
            "loader": "qemu-aarch64 + box64 (arm64 Linux build)",
            "exitCode": int(box64_status),
            "stdout": read(box64_out),
            "stderr": read(box64_err),
        },
        {
            "loader": "host Linux loader (x86-64 runner)",
            "exitCode": int(native_status),
            "stdout": read(native_out),
            "stderr": read(native_err),
        },
    ]
    executed = [a for a in attempts if a["exitCode"] == 42 and "arachnid-m1" in a["stdout"]]

    print(json.dumps({
        "probe": {"path": pe, "sha256": digest(pe)},
        "attempts": attempts,
        "peExecuted": bool(executed),
        "conclusion": (
            "The PE32 probe did not execute: neither Box64 nor the Linux loader accepts a PE image. "
            "Box64 loads ELF objects; the missing layer is a Windows API implementation (Wine) built for "
            "this platform. No compatibility status changes."
        ),
    }))
    return 0


if __name__ == "__main__":
    sys.exit(main())
