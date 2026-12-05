#!/usr/bin/env python3
"""Build Wine 10.0 and try to execute the PE32 probe through it.

Two experiments, each of which stands on its own:

  wow64  Build Wine on the CI runner (x86-64) with the *WoW64 configuration*
         (--enable-archs=i386): the 64-bit unix side with 32-bit PE libraries
         built by mingw. Then run tests/win32/hello_x86.exe and record whether
         a 32-bit PE really executed.

  cross  Cross-configure the same Wine tree for aarch64-linux-gnu, which is what
         an ARM64 runtime would need, and record exactly what the toolchain is
         missing. This is expected to fail; the point is to fail with a named
         cause instead of an opinion.

Everything is written to runtime/builds/wine-<stage>.json, committed by CI.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BUILDS = ROOT / "runtime/builds"
SOURCE_URL = "https://codeload.github.com/wine-mirror/wine/tar.gz/refs/tags/wine-10.0"
# Measured by the component audit (run 47516143051) and re-checked here.
EXPECTED_SHA256 = "b3edf134a5698d55bd210f11c3ae833c943abcece75810f6aa8cbd7a9f293ff7"
PROBE_SOURCE = ROOT / "tests/win32/hello_x86.c"
PROBE_PATH = Path(os.environ.get("RUNNER_TEMP", "/tmp")) / "hello_x86.exe"


def now() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def run(cmd: list[str], cwd: Path | None, log: Path, env: dict | None = None,
        timeout: int = 3600) -> int:
    with log.open("a", encoding="utf-8") as handle:
        handle.write(f"\n$ {' '.join(cmd)}\n")
        handle.flush()
        try:
            completed = subprocess.run(cmd, cwd=str(cwd) if cwd else None, env=env,
                                       stdout=handle, stderr=subprocess.STDOUT,
                                       timeout=timeout, check=False)
            code = completed.returncode
        except subprocess.TimeoutExpired:
            handle.write(f"\n!! timeout after {timeout}s\n")
            code = 124
        handle.write(f"-- exit={code}\n")
    return code


def tail(path: Path, limit: int = 8000) -> str:
    try:
        return path.read_text(errors="replace")[-limit:]
    except OSError:
        return ""


def fetch_source(dest: Path, log: Path) -> dict:
    tarball = dest / "wine-10.0.tar.gz"
    if not tarball.is_file():
        run(["curl", "-fsSL", "--retry", "3", "-o", str(tarball), SOURCE_URL], None, log)
    if not tarball.is_file():
        return {"downloaded": False}
    actual = sha256_of(tarball)
    return {
        "downloaded": True,
        "sha256": actual,
        "expectedSha256": EXPECTED_SHA256,
        "matchesAudit": actual == EXPECTED_SHA256,
        "bytes": tarball.stat().st_size,
    }


def extract(tarball_dir: Path, into: Path, log: Path) -> None:
    if (into / "configure").is_file():
        return
    into.mkdir(parents=True, exist_ok=True)
    run(["tar", "-xzf", str(tarball_dir / "wine-10.0.tar.gz"), "-C", str(into),
         "--strip-components=1"], None, log)


def build_probe(log: Path) -> dict:
    code = run(["i686-w64-mingw32-gcc", "-O2", "-m32", "-Wall", "-Wextra", "-Werror",
                "-o", str(PROBE_PATH), str(PROBE_SOURCE)], None, log)
    if code != 0 or not PROBE_PATH.is_file():
        return {"built": False}
    return {"built": True, "sha256": sha256_of(PROBE_PATH), "bytes": PROBE_PATH.stat().st_size}


def execute_probe(wine: Path, log: Path, env_extra: dict | None = None) -> dict:
    """Runs the probe and captures what Wine actually did."""
    stdout_path = PROBE_PATH.with_suffix(".out")
    stderr_path = PROBE_PATH.with_suffix(".err")
    env = dict(os.environ)
    env.update({
        "WINEPREFIX": str(Path(os.environ.get("RUNNER_TEMP", "/tmp")) / "wineprefix"),
        "WINEDEBUG": "-all",
        "WINEDLLOVERRIDES": "mscoree,mshtml=",
    })
    if env_extra:
        env.update(env_extra)
    started = time.time()
    with stdout_path.open("w") as out, stderr_path.open("w") as err:
        try:
            completed = subprocess.run([str(wine), str(PROBE_PATH)], stdout=out, stderr=err,
                                       env=env, timeout=900, check=False)
            code = completed.returncode
        except subprocess.TimeoutExpired:
            code = 124
    elapsed = round(time.time() - started, 1)
    text_out = stdout_path.read_text(errors="replace")[-4000:]
    text_err = stderr_path.read_text(errors="replace")[-4000:]
    log.write_text(log.read_text() + f"\n== probe stdout\n{text_out}\n== probe stderr\n{text_err}\n")
    expected = [
        "arachnid-m1: hello from 32-bit x86",
        "arachnid-m1: sum=5050",
        "arachnid-m1: tick=nonzero",
        "arachnid-m1: pointer=4 bytes",
        "arachnid-m1: done",
    ]
    missing = [line for line in expected if line not in text_out]
    return {
        "command": f"{wine} {PROBE_PATH}",
        "environment": {k: v for k, v in env.items() if k.startswith("WINE")},
        "stdout": text_out,
        "stderr": text_err,
        "exitCode": code,
        "expectedExitCode": 42,
        "missingExpectedLines": missing,
        "elapsedSeconds": elapsed,
        "peExecuted": code == 42 and not missing,
    }


def stage_wow64(args) -> dict:
    work = Path(os.environ.get("RUNNER_TEMP", "/tmp")) / "wine"
    work.mkdir(parents=True, exist_ok=True)
    log = BUILDS / "logs" / "wine-wow64.log"
    BUILDS.joinpath("logs").mkdir(parents=True, exist_ok=True)
    log.write_text(f"# wine wow64 build, {now()}\n")

    report: dict = {
        "stage": "wow64",
        "status": "started",
        "generatedAt": now(),
        "host": {"os": platform.platform(), "machine": platform.machine()},
        "source": fetch_source(work, log),
    }
    extract(work, work / "src", log)
    src = work / "src"
    if not (src / "configure").is_file():
        report["status"] = "source-unavailable"
        return report

    # The WoW64 configuration: a 64-bit unix side plus 32-bit PE modules built by
    # the i686 mingw cross compiler. No 32-bit unix libraries are needed.
    report["configure"] = {
        "args": ["--enable-win64", "--enable-archs=i386", "--without-x", "--without-freetype",
                 "--without-gnutls", "--without-pulse", "--without-oss", "--without-alsa",
                 "--without-cups", "--without-dbus", "--without-sane", "--disable-tests"],
        "mingw": shutil.which("i686-w64-mingw32-gcc") or "",
    }
    install_prefix = work / "install"
    configure_code = run([str(src / "configure"), "--prefix=" + str(install_prefix),
                          "--enable-win64", "--enable-archs=i386",
                          "--without-x", "--without-freetype", "--without-gnutls",
                          "--without-pulse", "--without-oss", "--without-alsa",
                          "--without-cups", "--without-dbus", "--without-sane",
                          "--disable-tests"], src, log)
    report["configure"]["exit"] = configure_code
    config_log = src / "config.log"
    if configure_code != 0:
        report["status"] = "configure-failed"
        report["detail"] = tail(log, 6000)
        if config_log.is_file():
            report["configLogTail"] = tail(config_log, 4000)
        return report

    # Does the generated build really contain 32-bit PE modules? A successful
    # configure is not evidence; the generated Makefile and the built files are.
    makefile = src / "Makefile"
    makefile_text = makefile.read_text(errors="replace") if makefile.is_file() else ""
    report["wow64Declared"] = {
        "enableWin64": "--enable-win64" in makefile_text or "enable_win64" in makefile_text,
        "i386InArchs": "i386" in makefile_text and "archs" in makefile_text.lower(),
    }

    build_code = run(["make", "-j" + str(max(2, os.cpu_count() or 2))], src, log,
                     timeout=5400)
    report["build"] = {"exit": build_code}

    # The build-tree `wine` is a wrapper that expects the uninstalled layout; a
    # real `make install` is what produces a runnable Wine. Skipping it produced a
    # first failure (`failed to load ntdll.dll.so error c0000135`) that said
    # nothing about WoW64.
    install_code = run(["make", "install"], src, log, timeout=1800)
    report["install"] = {"exit": install_code, "prefix": str(install_prefix)}
    wine_binary = install_prefix / "bin" / "wine"
    if not wine_binary.is_file():
        wine_binary = src / "wine"
    report["artifacts"] = {}
    if wine_binary.is_file():
        file_out = subprocess.run(["file", "-b", str(wine_binary)], capture_output=True,
                                  text=True).stdout.strip()
        report["artifacts"]["wine"] = {
            "sha256": sha256_of(wine_binary),
            "bytes": wine_binary.stat().st_size,
            "file": file_out,
        }
    # 32-bit PE modules are the proof that wow64 is present.
    pe32_modules = sorted(str(p.relative_to(src)) for p in src.glob("dlls/*/i386-windows/*.dll"))[:10]
    report["pe32Modules"] = pe32_modules
    report["wow64Enabled"] = bool(pe32_modules)
    if not wine_binary.is_file():
        report["status"] = "build-failed"
        report["detail"] = tail(log, 8000)
        return report

    report["probe"] = build_probe(log)
    if report["probe"].get("built"):
        report["execution"] = execute_probe(wine_binary, log)
        if not report["execution"].get("peExecuted"):
            # Second attempt with loader tracing, so missing DLLs are named
            # instead of inferred.
            trace = execute_probe(wine_binary, log, {"WINEDEBUG": "+loaddll,+module"})
            report["executionTrace"] = {
                "exitCode": trace.get("exitCode"),
                "stderr": (trace.get("stderr") or "")[-4000:],
            }
    report["status"] = "built"
    return report


def stage_cross(args) -> dict:
    work = Path(os.environ.get("RUNNER_TEMP", "/tmp")) / "wine"
    work.mkdir(parents=True, exist_ok=True)
    log = BUILDS / "logs" / "wine-cross.log"
    BUILDS.joinpath("logs").mkdir(parents=True, exist_ok=True)
    log.write_text(f"# wine aarch64 cross-configure, {now()}\n")

    report: dict = {"stage": "cross", "status": "started", "generatedAt": now()}
    src = work / "src"
    if not (src / "configure").is_file():
        extract(work, src, log)
    if not (src / "configure").is_file():
        report["status"] = "source-unavailable"
        return report

    # Wine's cross build needs tools compiled for the build machine, so those are
    # built first; the previous run failed with "you must use the --with-wine-tools
    # option when cross-compiling", which is exactly this step.
    tools_dir = work / "tools-build"
    tools_dir.mkdir(parents=True, exist_ok=True)
    tools_code = run([str(src / "configure"), "--enable-win64", "--without-x",
                      "--without-freetype", "--without-gnutls", "--without-cups",
                      "--without-dbus", "--without-sane", "--disable-tests"],
                     tools_dir, log)
    tools_build = 1
    if tools_code == 0:
        tools_build = run(["make", "-j" + str(max(2, os.cpu_count() or 2)), "tools"], tools_dir, log,
                          timeout=3600)
    report["wineTools"] = {"configure": tools_code, "build": tools_build}

    build_dir = work / "build-aarch64"
    build_dir.mkdir(parents=True, exist_ok=True)
    code = run([str(src / "configure"), "--host=aarch64-linux-gnu", "--build=x86_64-linux-gnu",
                "--with-wine-tools=" + str(tools_dir),
                "--enable-win64", "--without-x", "--without-freetype", "--without-gnutls",
                "--without-cups", "--without-dbus", "--without-sane", "--disable-tests"],
               build_dir, log)
    report["configure"] = {"exit": code, "host": "aarch64-linux-gnu"}
    report["status"] = "configured" if code == 0 else "configure-failed"
    report["detail"] = tail(log, 6000)
    if code == 0:
        build = run(["make", "-j" + str(max(2, os.cpu_count() or 2))], build_dir, log, timeout=5400)
        report["build"] = {"exit": build}
        candidates = sorted(build_dir.rglob("wine*"))
        report["artifacts"] = [
            {"path": str(p.relative_to(build_dir)), "bytes": p.stat().st_size,
             "file": subprocess.run(["file", "-b", str(p)], capture_output=True, text=True).stdout.strip()}
            for p in candidates if p.is_file()
        ][:6]
        if candidates:
            report["status"] = "built"
    return report


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("stage", choices=["wow64", "cross"])
    args = parser.parse_args()
    BUILDS.mkdir(parents=True, exist_ok=True)
    report = stage_wow64(args) if args.stage == "wow64" else stage_cross(args)
    out = BUILDS / f"wine-{args.stage}.json"
    out.write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps({k: report.get(k) for k in ("stage", "status", "wow64Enabled")}, indent=2))
    execution = report.get("execution") or {}
    if execution:
        print("peExecuted:", execution.get("peExecuted"), "exit:", execution.get("exitCode"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
