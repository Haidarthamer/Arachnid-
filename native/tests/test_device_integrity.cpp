#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

#include "arachnid/crypto/sha256.hpp"
#include "arachnid/device/device_info.hpp"
#include "arachnid/device/proc_parsing.hpp"
#include "arachnid/gpu/vulkan_probe.hpp"
#include "arachnid/json/json.hpp"
#include "arachnid/runtime/integrity.hpp"
#include "test_framework.hpp"

namespace fs = std::filesystem;
using namespace arachnid;

ARACHNID_TEST(device_parsing, reads_arm64_cpuinfo) {
    const char* sample = R"(processor	: 0
BogoMIPS	: 38.40
Features	: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm jscvt fcma
CPU implementer	: 0x51
CPU architecture: 8
CPU variant	: 0x1
CPU part	: 0x001
Hardware	: Qualcomm Technologies, Inc SM8650

processor	: 1
Features	: fp asimd evtstrm aes
CPU part	: 0x001
)";
    const auto info = device::parseProcCpuInfo(sample);
    CHECK_EQ(info.logicalProcessorCount, 2);
    CHECK_EQ(info.implementer, std::string("0x51"));
    CHECK_EQ(info.partNumber, std::string("0x001"));
    CHECK_EQ(info.architecture, std::string("8"));
    CHECK_EQ(info.modelName, std::string("Qualcomm Technologies, Inc SM8650"));
    CHECK_TRUE(info.features.size() >= 5);
    bool hasSha2 = false;
    for (const auto& feature : info.features) {
        if (feature == "sha2") hasSha2 = true;
    }
    CHECK_TRUE(hasSha2);
}

ARACHNID_TEST(device_parsing, reads_meminfo) {
    const char* sample = R"(MemTotal:       11234567 kB
MemFree:         1123456 kB
MemAvailable:    8234567 kB
SwapTotal:       4194304 kB
SwapFree:        4000000 kB
)";
    const auto info = device::parseProcMemInfo(sample);
    CHECK_EQ(info.totalKb, 11234567ull);
    CHECK_EQ(info.availableKb, 8234567ull);
    CHECK_EQ(info.swapTotalKb, 4194304ull);
    CHECK_TRUE(info.availableFraction() > 0.7 && info.availableFraction() < 0.75);
}

ARACHNID_TEST(device_parsing, falls_back_to_memfree_without_memavailable) {
    const char* sample = "MemTotal: 1000 kB\nMemFree: 250 kB\n";
    const auto info = device::parseProcMemInfo(sample);
    CHECK_EQ(info.availableKb, 250ull);
}

ARACHNID_TEST(device_parsing, thermal_readings) {
    auto value = device::parseThermalMillidegrees("42000\n");
    CHECK_TRUE(value.hasValue());
    CHECK_TRUE(*value > 41.9 && *value < 42.1);
    CHECK_FALSE(device::parseThermalMillidegrees("").hasValue());
    CHECK_FALSE(device::parseThermalMillidegrees("hot").hasValue());
    CHECK_FALSE(device::parseThermalMillidegrees("9990000").hasValue());
    const auto zone = device::parseThermalZone("cpu-0-0", "38500");
    CHECK_TRUE(zone.valid);
    CHECK_TRUE(zone.celsius > 38.4 && zone.celsius < 38.6);
    CHECK_FALSE(device::parseThermalZone("bad", "nonsense").valid);
}

ARACHNID_TEST(integrity, verifies_matching_tree) {
    const fs::path root = fs::temp_directory_path() / "arachnid-integrity-ok";
    std::error_code error;
    fs::remove_all(root, error);
    fs::create_directories(root / "bin", error);
    std::ofstream(root / "bin" / "wine") << "wine-binary";
    std::ofstream(root / "README.txt") << "runtime";

    const auto wineHash = crypto::sha256FileHex((root / "bin" / "wine").string());
    CHECK_EQ(wineHash.size(), size_t(64));

    std::vector<runtime::ExpectedFile> expected = {
        {"bin/wine", 11, wineHash},
        {"README.txt", 7, crypto::sha256FileHex((root / "README.txt").string())},
    };
    auto report = runtime::verifyTree(root.string(), expected);
    CHECK_TRUE(report.hasValue());
    CHECK_TRUE(report->verified);
    CHECK_TRUE(report->hashVerified);
    CHECK_EQ(report->checkedFiles, size_t(2));
    CHECK_EQ(report->issues.size(), size_t(0));
}

ARACHNID_TEST(integrity, detects_missing_and_corrupted_files) {
    const fs::path root = fs::temp_directory_path() / "arachnid-integrity-bad";
    std::error_code error;
    fs::remove_all(root, error);
    fs::create_directories(root, error);
    std::ofstream(root / "present.txt") << "content";

    std::vector<runtime::ExpectedFile> expected = {
        {"present.txt", 7, std::string(64, 'a')},  // Wrong digest.
        {"absent.txt", 10, std::string(64, 'b')},
    };
    auto report = runtime::verifyTree(root.string(), expected);
    CHECK_TRUE(report.hasValue());
    CHECK_FALSE(report->verified);
    CHECK_FALSE(report->hashVerified);
    CHECK_EQ(report->issues.size(), size_t(2));
}

ARACHNID_TEST(integrity, marks_unverifiable_manifests) {
    const fs::path root = fs::temp_directory_path() / "arachnid-integrity-nodigest";
    std::error_code error;
    fs::remove_all(root, error);
    fs::create_directories(root, error);
    std::ofstream(root / "payload.bin") << "payload";

    std::vector<runtime::ExpectedFile> expected = {{"payload.bin", 7, ""}};
    auto report = runtime::verifyTree(root.string(), expected);
    CHECK_TRUE(report.hasValue());
    CHECK_TRUE(report->verified);      // Existence and size matched.
    CHECK_FALSE(report->hashVerified); // But nothing could be authenticated.
    CHECK_EQ(report->notes.size(), size_t(2));  // Per-file note plus the summary note.
}

ARACHNID_TEST(integrity, rejects_unsafe_manifest_paths) {
    const fs::path root = fs::temp_directory_path() / "arachnid-integrity-escape";
    std::error_code error;
    fs::remove_all(root, error);
    fs::create_directories(root, error);
    std::vector<runtime::ExpectedFile> expected = {{"../escape.txt", 0, ""}};
    auto report = runtime::verifyTree(root.string(), expected);
    CHECK_TRUE(report.hasValue());
    CHECK_FALSE(report->verified);
    CHECK_EQ(report->issues.size(), size_t(1));
}

ARACHNID_TEST(integrity, reports_missing_root) {
    auto report = runtime::verifyTree("/nonexistent/arachnid/component", {});
    CHECK_FALSE(report.hasValue());
    CHECK_EQ(arachnid::toString(report.error().code), std::string("NOT_AVAILABLE"));
}

ARACHNID_TEST(gpu, host_build_reports_vulkan_unavailable) {
    // On the host build the Vulkan path is compiled as a stub; it must report a
    // clear reason rather than pretending a GPU was probed.
    const auto info = arachnid::gpu::probeVulkan();
    CHECK_FALSE(info.vulkanAvailable);
    CHECK_FALSE(info.errorDetail.empty());
    const std::string document = info.toJson();
    CHECK_TRUE(document.find("\"vulkanAvailable\":false") != std::string::npos);
}

ARACHNID_TEST(device_snapshot, produces_parseable_json_on_host) {
    const std::string document = device::collectDeviceSnapshotJson("/tmp", "/tmp");
    auto parsed = arachnid::json::parse(document);
    CHECK_TRUE(parsed.hasValue());
    const auto& snapshot = **parsed;
    CHECK_TRUE(snapshot.get("cpu") != nullptr);
    CHECK_TRUE(snapshot.get("memory") != nullptr);
    CHECK_EQ(snapshot.get("pointerWidth")->asNumber(), 64.0);
    CHECK_TRUE(snapshot.get("pageSizeBytes")->asNumber() > 0);
    CHECK_TRUE(snapshot.get("storage")->numberOr("internalTotalBytes") > 0);
}
