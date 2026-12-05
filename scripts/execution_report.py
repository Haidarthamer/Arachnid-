#!/usr/bin/env python3
"""Turn one execution attempt into JSON evidence.

Kept out of the shell script so the pass/fail rule is readable and testable: the
guest must print every expected line and return the expected exit code. Anything
less is a failed execution, not a "partial success".
"""
import hashlib
import json
import sys

EXPECTED_LINES = [
    "arachnid-m1: hello from x86-64",
    "arachnid-m1: sum=5050",
    "arachnid-m1: pointer=8 bytes",
    "arachnid-m1: done",
]
EXPECTED_EXIT = 42


def digest(path: str) -> str:
    sha = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            sha.update(block)
    return sha.hexdigest()


def main() -> int:
    stdout_path, exit_code, translator, guest = sys.argv[1:5]
    text = open(stdout_path, "r", errors="replace").read()
    missing = [line for line in EXPECTED_LINES if line not in text]
    code = int(exit_code)
    report = {
        "environment": "Linux aarch64 under qemu-aarch64 user emulation (NOT Android)",
        "command": "qemu-aarch64 -L /usr/aarch64-linux-gnu box64 hello_x86_64",
        "stdout": text,
        "exitCode": code,
        "expectedExitCode": EXPECTED_EXIT,
        "missingExpectedLines": missing,
        "passed": code == EXPECTED_EXIT and not missing,
        "translatorSha256": digest(translator),
        "guestSha256": digest(guest),
    }
    print(json.dumps(report))
    return 0


if __name__ == "__main__":
    sys.exit(main())
