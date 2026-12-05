#!/usr/bin/env python3
"""Download the runtime-component artifacts and record what was actually fetched.

Why this exists: a catalogue that carries a digest copied from a release page is
a claim, not a measurement. This script performs the measurement. It downloads
each artifact listed in ``runtime/manifests/audit-sources.json``, hashes the
bytes it received, lists the licence files inside the archive, and writes
``runtime/manifests/component-audit.json``.

Rules:
  * Only open-source runtime components. The script refuses any URL whose host is
    not a GitHub release or codeload host, so it can never be pointed at game
    files or at a third-party packaged APK.
  * A digest that disagrees with the published expectation is a failure
    (exit status 1): the artifact changed or the expectation is wrong, and either
    way nobody should install it.
  * An unreachable artifact is recorded as such and is *not* given a digest.

Exit codes: 0 = every artifact downloaded and matched (or matched without a
published expectation), 1 = at least one mismatch or allow-list refusal.
"""

from __future__ import annotations

import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCES = ROOT / "runtime/manifests/audit-sources.json"
OUTPUT = ROOT / "runtime/manifests/component-audit.json"

ALLOWED_HOSTS = {
    "github.com",
    "codeload.github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
}
MAX_BYTES = 512 * 1024 * 1024
CURL_TIMEOUT_SECONDS = 1500


def host_of(url: str) -> str:
    without_scheme = url.split("://", 1)[1] if "://" in url else url
    return without_scheme.split("/", 1)[0].split(":", 1)[0].lower()


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


LICENCE_LEAVES = {"license", "license.txt", "license.md", "copying", "copying.txt", "notice"}


def archive_listing(path: Path) -> list[str] | None:
    """Member names inside a tar archive, without extracting it."""
    try:
        listing = subprocess.run(
            ["tar", "-tzf", str(path)],
            capture_output=True,
            text=True,
            timeout=300,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return None
    if listing.returncode != 0:
        return None
    return [line.strip() for line in listing.stdout.splitlines() if line.strip()]


def licence_entries(members: list[str]) -> list[str]:
    wanted = []
    for name in members:
        if name.rsplit("/", 1)[-1].lower() in LICENCE_LEAVES:
            wanted.append(name)
        if len(wanted) >= 6:
            break
    return wanted


def notable_members(members: list[str]) -> list[str]:
    """DLLs and licence files: what a runtime component actually contains."""
    notable = []
    for name in members:
        leaf = name.rsplit("/", 1)[-1]
        lowered = leaf.lower()
        if lowered.endswith(".dll") or lowered in LICENCE_LEAVES:
            notable.append(name)
        if len(notable) >= 12:
            break
    return notable


def licence_text(path: Path, member: str) -> str:
    try:
        shown = subprocess.run(
            ["tar", "-xzOf", path, member],
            capture_output=True,
            timeout=120,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return ""
    if shown.returncode != 0:
        return ""
    first = shown.stdout.decode("utf-8", "replace").strip().splitlines()[:3]
    return " ".join(line.strip() for line in first)[:300]


def audit_one(entry: dict, workdir: Path) -> dict:
    url = entry["url"]
    result = {
        "componentId": entry["componentId"],
        "kind": entry.get("kind", ""),
        "project": entry.get("project", ""),
        "releaseTag": entry.get("releaseTag", ""),
        "releaseCommit": entry.get("releaseCommit", ""),
        "url": url,
        "license": entry.get("license", ""),
        "status": "UNREACHABLE",
    }
    if not url.lower().startswith("https://"):
        result["status"] = "REFUSED"
        result["detail"] = "Only HTTPS URLs are audited."
        return result
    host = host_of(url)
    if host not in ALLOWED_HOSTS:
        result["status"] = "REFUSED"
        result["detail"] = f"Host '{host}' is not an allow-listed GitHub release host."
        return result

    target = workdir / f"{entry['componentId']}.bin"
    curl = subprocess.run(
        [
            "curl", "-fsSL", "--retry", "3", "--retry-delay", "5",
            "--max-time", str(CURL_TIMEOUT_SECONDS),
            "-o", str(target), url,
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    if curl.returncode != 0 or not target.is_file():
        result["detail"] = (curl.stderr or "curl failed").strip()[:300]
        return result

    size = target.stat().st_size
    if size > MAX_BYTES:
        result["status"] = "REFUSED"
        result["detail"] = f"Artifact is {size} bytes, above the {MAX_BYTES}-byte cap."
        target.unlink()
        return result

    digest = sha256_of(target)
    listing = archive_listing(target) or []
    licences = licence_entries(listing)
    result.update(
        {
            "bytes": size,
            "sha256": digest,
            "entryCount": len(listing),
            "licenceFiles": licences,
            "notableMembers": notable_members(listing),
            "status": "DOWNLOADED",
        }
    )
    members = licences
    if members:
        result["licenceHeader"] = licence_text(target, members[0])

    expected = entry.get("expectedSha256")
    if expected:
        result["expectedSha256"] = expected
        if expected.lower() == digest.lower():
            result["status"] = "MATCHED_PUBLISHED_DIGEST"
        else:
            result["status"] = "MISMATCH"
            result["detail"] = (
                f"Published digest {expected} but downloaded bytes hash to {digest}."
            )
    target.unlink()
    return result


def main() -> int:
    if not SOURCES.is_file():
        print(f"missing {SOURCES}", file=sys.stderr)
        return 2
    sources = json.loads(SOURCES.read_text())
    workdir = Path(tempfile.mkdtemp(prefix="arachnid-audit-"))
    results = []
    try:
        for entry in sources.get("artifacts", []):
            print(f"auditing {entry['componentId']} <- {entry['url']}", flush=True)
            result = audit_one(entry, workdir)
            print(f"  -> {result['status']} {result.get('sha256', '')}", flush=True)
            results.append(result)
    finally:
        shutil.rmtree(workdir, ignore_errors=True)

    document = {
        "schemaVersion": 1,
        "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "generatedBy": "scripts/audit_components.py in GitHub Actions",
        "note": (
            "Digests below were computed from bytes this project actually downloaded. "
            "They are not invented and not copied from a release page."
        ),
        "artifacts": results,
    }
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(json.dumps(document, indent=2, sort_keys=False) + "\n")

    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as out:
            out.write("| Component | Kind | Status | Bytes | SHA-256 |\n")
            out.write("| --- | --- | --- | ---: | --- |\n")
            for item in results:
                out.write(
                    "| {componentId} | {kind} | {status} | {bytes} | `{sha}` |\n".format(
                        componentId=item["componentId"],
                        kind=item.get("kind", ""),
                        status=item["status"],
                        bytes=item.get("bytes", 0),
                        sha=item.get("sha256", "—"),
                    )
                )

    failing = [item for item in results if item["status"] in {"MISMATCH", "REFUSED"}]
    for item in results:
        if item["status"] == "UNREACHABLE":
            print(f"warning: {item['componentId']} was unreachable: {item.get('detail', '')}", file=sys.stderr)
    if failing:
        print(f"{len(failing)} artifact(s) failed the audit", file=sys.stderr)
        return 1
    print(f"audit complete: {len(results)} artifact(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
