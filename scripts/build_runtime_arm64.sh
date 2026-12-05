#!/usr/bin/env bash
# PROJECT ARACHNID - build the ARM64 runtime and record exactly what happened.
#
# Everything this script produces is written to runtime/builds/ as JSON plus a
# raw log, and CI commits those files back to the branch. That matters: the
# build environment for this branch cannot read GitHub job logs (the log and
# artifact endpoints answer EOF), so the repository itself is the evidence
# channel. If a build fails, the failure text is in the repository, not only in
# a transient console.
#
# Usage: scripts/build_runtime_arm64.sh <step>
#   step = inputs | box64-linux | box64-android | testpe | execute | pe-attempt
#
# Exit status: 0 when the step produced what it claims, 1 otherwise. A failing
# step still writes its report, so a red CI run leaves readable evidence.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${ROOT}/runtime/builds"
LOGS="${OUT}/logs"
STEP="${1:-inputs}"
mkdir -p "${OUT}" "${LOGS}"

JSON="${OUT}/${STEP}.json"
LOG="${LOGS}/${STEP}.log"
: >"${LOG}"

log() { echo "$*" | tee -a "${LOG}"; }

# run <label> <command...> : logs the command and its output, returns its status.
run() {
    local label="$1"; shift
    log "== ${label}"
    log "\$ $*"
    "$@" >>"${LOG}" 2>&1
    local status=$?
    log "-- ${label} exit=${status}"
    return ${status}
}

json_escape() {
    python3 -c 'import json,sys; print(json.dumps(sys.stdin.read()))'
}

tail_log() {
    tail -n 80 "${LOG}" | json_escape
}

write_report() {
    local status="$1" extra="$2"
    python3 - "${JSON}" "${STEP}" "${status}" "${LOG}" "${extra}" <<'PY'
import json, sys, time
path, step, status, log_path, extra = sys.argv[1:6]
report = {
    "step": step,
    "status": status,
    "generatedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    "runner": {
        "os": "ubuntu-latest (GitHub Actions)",
        "arch": __import__("platform").machine(),
    },
    "log": log_path.split("runtime/builds/")[-1],
    "logTail": open(log_path, "r", errors="replace").read()[-6000:],
}
try:
    report.update(json.loads(extra) if extra else {})
except json.JSONDecodeError:
    report["extraParseError"] = extra
with open(path, "w") as handle:
    json.dump(report, handle, indent=2, sort_keys=False)
    handle.write("\n")
print(f"wrote {path} status={status}")
PY
}

ndk_info() {
    local ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
    local version="unknown"
    if [[ -n "${ndk}" && -f "${ndk}/source.properties" ]]; then
        version="$(grep -i 'Pkg.Revision' "${ndk}/source.properties" | head -1 | cut -d= -f2 | tr -d ' ')"
    fi
    echo "${version}"
}

step_inputs() {
    local ndk_version
    ndk_version="$(ndk_info)"
    log "kernel: $(uname -a)"
    log "cmake: $(cmake --version 2>/dev/null | head -1)"
    log "clang: $(clang --version 2>/dev/null | head -1)"
    log "ndk: ${ANDROID_NDK_HOME:-unset} version=${ndk_version}"
    log "mingw: $(i686-w64-mingw32-gcc --version 2>/dev/null | head -1)"
    log "qemu-aarch64: $(command -v qemu-aarch64 || echo 'not installed')"
    local extra
    extra="$(python3 - <<PY
import json
print(json.dumps({
  "ndkVersion": "${ndk_version}",
  "ndkPath": "${ANDROID_NDK_HOME:-}",
  "cmake": "$(cmake --version 2>/dev/null | head -1)",
  "clang": "$(clang --version 2>/dev/null | head -1)",
  "mingw": "$(i686-w64-mingw32-gcc --version 2>/dev/null | head -1)",
  "qemu": "$(command -v qemu-aarch64 || echo '')",
}))
PY
)"
    write_report "recorded" "${extra}"
}

# Box64 for arm64 Linux: this is the build the CI can actually execute under
# qemu-aarch64, so it proves the translator on ARM64 before Android packaging.
step_box64_linux() {
    local src="${RUNNER_TEMP:-/tmp}/box64"
    rm -rf "${src}"
    mkdir -p "${src}"
    local tarball="${RUNNER_TEMP:-/tmp}/box64.tar.gz"

    run "download tag archive" curl -fsSL --retry 3 -o "${tarball}" \
        "https://codeload.github.com/ptitSeb/box64/tar.gz/refs/tags/v0.4.4" || {
        write_report "download-failed" "{}"; return 1; }
    log "archive sha256: $(sha256sum "${tarball}" | cut -d' ' -f1)"

    run "extract" tar -xzf "${tarball}" -C "${src}" --strip-components=1 || {
        write_report "extract-failed" "{}"; return 1; }

    local cc cxx
    cc="$(command -v aarch64-linux-gnu-gcc || echo aarch64-linux-gnu-gcc)"
    cxx="$(command -v aarch64-linux-gnu-g++ || echo aarch64-linux-gnu-g++)"
    if [[ ! -x "${cc}" ]]; then
        write_report "toolchain-missing" '{"reason": "aarch64-linux-gnu-gcc is not installed, so no ARM64 build can be attempted"}'
        return 1
    fi
    log "cross compiler: ${cc} ($(${cc} --version | head -1))"

    run "configure (arm64 linux, dynarec)" cmake -S "${src}" -B "${src}/build-linux" \
        -DCMAKE_BUILD_TYPE=RelWithDebInfo \
        -DCMAKE_C_COMPILER="${cc}" \
        -DCMAKE_CXX_COMPILER="${cxx}" \
        -DCMAKE_SYSTEM_NAME=Linux \
        -DCMAKE_SYSTEM_PROCESSOR=aarch64 \
        -DARM_DYNAREC=ON \
        -DNOGIT=ON

    run "build" cmake --build "${src}/build-linux" -j"$(nproc)"

    local binary="${src}/build-linux/box64"
    if [[ ! -x "${binary}" ]]; then
        write_report "build-failed" "{\"reason\": \"box64 binary not produced\"}"
        return 1
    fi

    local sha size file_out
    sha="$(sha256sum "${binary}" | cut -d' ' -f1)"
    size="$(stat -c%s "${binary}")"
    file_out="$(file -b "${binary}")"
    log "box64 linux artifact: ${sha} ${size} ${file_out}"

    local extra
    extra="$(python3 - "${sha}" "${size}" "${file_out}" <<'PY'
import json, sys
sha, size, file_out = sys.argv[1:4]
print(json.dumps({
    "artifact": {"sha256": sha, "bytes": int(size), "file": file_out, "abi": "arm64-v8a (aarch64 Linux)"},
    "build": {"system": "cmake", "buildType": "RelWithDebInfo", "dynarec": True},
}))
PY
)"
    write_report "built" "${extra}"
}

# Box64 for Android: what the APK would need. NDK toolchain, bionic target.
step_box64_android() {
    local src="${RUNNER_TEMP:-/tmp}/box64-android"
    local ndk="${ANDROID_NDK_HOME:-}"
    rm -rf "${src}"
    mkdir -p "${src}"

    if [[ -z "${ndk}" || ! -f "${ndk}/build/cmake/android.toolchain.cmake" ]]; then
        write_report "no-ndk" "{\"reason\": \"ANDROID_NDK_HOME is unset or incomplete\"}"
        return 1
    fi

    local tarball="${RUNNER_TEMP:-/tmp}/box64-android.tar.gz"
    run "download tag archive" curl -fsSL --retry 3 -o "${tarball}" \
        "https://codeload.github.com/ptitSeb/box64/tar.gz/refs/tags/v0.4.4" || {
        write_report "download-failed" "{}"; return 1; }
    run "extract" tar -xzf "${tarball}" -C "${src}" --strip-components=1 || {
        write_report "extract-failed" "{}"; return 1; }

    # Box64 assumes a desktop Linux userland (execinfo, /proc, glibc symbols).
    # Configuring against bionic is the honest first test of whether that
    # assumption survives Android; the log records exactly what breaks.
    run "configure (android arm64-v8a)" cmake -S "${src}" -B "${src}/build-android" \
        -DCMAKE_TOOLCHAIN_FILE="${ndk}/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI=arm64-v8a \
        -DANDROID_PLATFORM=android-29 \
        -DCMAKE_BUILD_TYPE=RelWithDebInfo \
        -DARM_DYNAREC=ON \
        -DNOGIT=ON
    local configure_status=$?

    local build_status=1
    if [[ ${configure_status} -eq 0 ]]; then
        run "build" cmake --build "${src}/build-android" -j"$(nproc)"
        build_status=$?
    fi

    local candidates
    candidates="$(find "${src}/build-android" -maxdepth 2 -type f \( -name 'box64' -o -name 'libbox64*.so' \) 2>/dev/null | head -5)"
    local first=""
    [[ -n "${candidates}" ]] && first="$(echo "${candidates}" | head -1)"

    local extra
    if [[ -n "${first}" ]]; then
        local sha size file_out
        sha="$(sha256sum "${first}" | cut -d' ' -f1)"
        size="$(stat -c%s "${first}")"
        file_out="$(file -b "${first}")"
        extra="$(python3 - "${sha}" "${size}" "${file_out}" "${first##*/}" <<'PY'
import json, sys
sha, size, file_out, name = sys.argv[1:5]
print(json.dumps({
    "artifact": {"sha256": sha, "bytes": int(size), "file": file_out, "name": name},
    "ndkVersion": __import__("os").environ.get("NDK_VERSION", ""),
    "abi": "arm64-v8a (bionic)",
}))
PY
)"
        write_report "artifact-produced" "${extra}"
        return 0
    fi

    extra="$(python3 - "${configure_status}" "${build_status}" <<'PY'
import json, sys
configure_status, build_status = sys.argv[1:3]
print(json.dumps({
  "configureExit": int(configure_status),
  "buildExit": int(build_status),
  "reason": "No arm64 Android artifact was produced. The log above contains the compiler output; "
            "Box64 expects a glibc/Linux userland (execinfo, dlopen paths, /proc) that bionic does not provide."
}))
PY
)"
    write_report "blocked" "${extra}"
    return 1
}

# The 32-bit x86 test program: built here so its digest is reproducible.
step_testpe() {
    local src="${ROOT}/tests/win32/hello_x86.c"
    local out="${RUNNER_TEMP:-/tmp}/hello_x86.exe"
    run "compile with mingw (i686)" i686-w64-mingw32-gcc -O2 -m32 -Wall -Wextra \
        -Werror -o "${out}" "${src}" || {
        write_report "compile-failed" "{}"; return 1; }

    local sha size file_out
    sha="$(sha256sum "${out}" | cut -d' ' -f1)"
    size="$(stat -c%s "${out}")"
    file_out="$(file -b "${out}")"
    log "test PE: ${sha} ${size} ${file_out}"

    local extra
    extra="$(python3 - "${sha}" "${size}" "${file_out}" <<'PY'
import json, sys
sha, size, file_out = sys.argv[1:4]
print(json.dumps({
    "artifact": {"sha256": sha, "bytes": int(size), "file": file_out, "abi": "x86 (PE32)"},
    "source": "tests/win32/hello_x86.c",
    "compiler": "i686-w64-mingw32-gcc",
    "expectedStdout": [
        "arachnid-m1: hello from 32-bit x86",
        "arachnid-m1: sum=5050",
        "arachnid-m1: tick=nonzero",
        "arachnid-m1: pointer=4 bytes",
        "arachnid-m1: done",
    ],
    "expectedExitCode": 42,
}))
PY
)"
    write_report "built" "${extra}"
}

# Execute an x86-64 ELF through the ARM64 box64 build, under qemu-aarch64.
# This is the translator half of M1: real x86 instructions executing on a real
# ARM64 binary. It is a Linux environment, not Android, and the report says so.
step_execute() {
    local box64="${BOX64_BIN:-${RUNNER_TEMP:-/tmp}/box64/build-linux/box64}"
    if [[ ! -x "${box64}" ]]; then
        write_report "no-box64" '{"reason": "the arm64 box64 build is missing, so nothing can be executed"}'
        return 1
    fi

    local guest="${RUNNER_TEMP:-/tmp}/hello_x86_64"
    if ! run "compile x86-64 test program (static)" gcc -O2 -static -o "${guest}" "${ROOT}/tests/linux/hello_x86_64.c"; then
        write_report "guest-build-failed" '{}'
        return 1
    fi
    log "guest sha256: $(sha256sum "${guest}" | cut -d' ' -f1)"
    log "guest file: $(file -b "${guest}")"
    log "translator file: $(file -b "${box64}")"

    local stdout_file="${RUNNER_TEMP:-/tmp}/execution.stdout"
    : >"${stdout_file}"
    log "== execute under qemu-aarch64"
    BOX64_NOBANNER=1 qemu-aarch64 -L /usr/aarch64-linux-gnu "${box64}" "${guest}" \
        >"${stdout_file}" 2>>"${LOG}"
    local exit_code=$?
    log "-- guest exit=${exit_code}"
    log "== guest stdout"
    cat "${stdout_file}" | tee -a "${LOG}"

    local extra
    extra="$(python3 "${ROOT}/scripts/execution_report.py" "${stdout_file}" "${exit_code}" "${box64}" "${guest}")"
    if [[ "${extra}" == *'"passed": true'* ]]; then
        write_report "executed" "${extra}"
        return 0
    fi
    write_report "execution-failed" "${extra}"
    return 1
}

# Attempt to execute the PE32 probe directly through the translator.
#
# Box64 loads ELF objects, not PE images, so this is expected to fail. The point
# is to record *how* it fails and under which loader, because "it does not work"
# is not evidence. Both attempts are captured: the ARM64 translator under qemu,
# and the x86-64 runner itself (which also has no Windows loader).
step_pe_attempt() {
    local box64="${BOX64_BIN:-${RUNNER_TEMP:-/tmp}/box64/build-linux/box64}"
    local pe="${RUNNER_TEMP:-/tmp}/hello_x86.exe"
    if [[ ! -f "${pe}" ]]; then
        write_report "no-probe" '{"reason": "the PE32 probe was not built, so nothing could be attempted"}'
        return 1
    fi

    local dir="${RUNNER_TEMP:-/tmp}"
    local via_box64_out="${dir}/pe-box64.out" via_box64_err="${dir}/pe-box64.err"
    local native_out="${dir}/pe-native.out" native_err="${dir}/pe-native.err"
    : >"${via_box64_out}"; : >"${via_box64_err}"; : >"${native_out}"; : >"${native_err}"

    local box64_status=127
    if [[ -x "${box64}" ]]; then
        log "== attempt 1: qemu-aarch64 + box64 + hello_x86.exe"
        qemu-aarch64 -L /usr/aarch64-linux-gnu "${box64}" "${pe}" \
            >"${via_box64_out}" 2>"${via_box64_err}"
        box64_status=$?
        log "-- exit=${box64_status}"
        head -20 "${via_box64_err}" | tee -a "${LOG}"
    fi

    log "== attempt 2: the runner's own loader"
    "${pe}" >"${native_out}" 2>"${native_err}"
    local native_status=$?
    log "-- exit=${native_status}"
    head -5 "${native_err}" | tee -a "${LOG}"

    local extra
    extra="$(python3 "${ROOT}/scripts/pe_attempt_report.py" \
        "${pe}" "${box64_status}" "${via_box64_out}" "${via_box64_err}" \
        "${native_status}" "${native_out}" "${native_err}")"
    log "== conclusion"
    log "$(echo "${extra}" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("conclusion",""))')"
    write_report "attempted" "${extra}"
    return 0
}

case "${STEP}" in
    inputs) step_inputs ;;
    box64-linux) step_box64_linux ;;
    box64-android) step_box64_android ;;
    testpe) step_testpe ;;
    execute) step_execute ;;
    pe-attempt) step_pe_attempt ;;
    *) echo "unknown step '${STEP}'" >&2; exit 2 ;;
esac

