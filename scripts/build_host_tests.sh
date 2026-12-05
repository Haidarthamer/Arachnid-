#!/usr/bin/env bash
# Builds and runs the native host test suite. Independent of Android tooling so
# the same tests can run on a developer machine and in CI.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CXX="${CXX:-g++}"
BUILD_DIR="${ROOT}/build/host-tests"
BIN="${BUILD_DIR}/arachnid_tests"
FIXTURES="${BUILD_DIR}/fixtures"

mkdir -p "${BUILD_DIR}" "${FIXTURES}"

SOURCES=(
  "${ROOT}/native/src/common/status.cpp"
  "${ROOT}/native/src/crypto/sha256.cpp"
  "${ROOT}/native/src/json/json.cpp"
  "${ROOT}/native/src/pe/pe_image.cpp"
  "${ROOT}/native/src/archive/deflate.cpp"
  "${ROOT}/native/src/archive/zip_archive.cpp"
  "${ROOT}/native/src/archive/safe_extract.cpp"
  "${ROOT}/native/src/archive/tar_gz.cpp"
  "${ROOT}/native/src/elf/elf_image.cpp"
  "${ROOT}/native/src/pe/pe_loader.cpp"
  "${ROOT}/native/src/process/process_manager.cpp"
  "${ROOT}/native/src/device/proc_parsing.cpp"
  "${ROOT}/native/src/device/device_info.cpp"
  "${ROOT}/native/src/runtime/integrity.cpp"
  "${ROOT}/native/src/gpu/vulkan_probe.cpp"
  "${ROOT}"/native/tests/test_*.cpp
)

echo "==> Compiling native host tests with ${CXX}"
"${CXX}" -std=c++20 -O1 -g -Wall -Wextra -Wpedantic -Werror \
  -I"${ROOT}/native/include" -I"${ROOT}/native/tests" \
  "${SOURCES[@]}" -o "${BIN}"

echo "==> Generating archive fixtures"
python3 "${ROOT}/native/tests/make_fixtures.py" "${FIXTURES}"

echo "==> Running native host tests"
ARACHNID_TEST_FIXTURES="${FIXTURES}" "${BIN}"
