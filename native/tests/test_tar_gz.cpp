// PROJECT ARACHNID - gzip/tar reader tests.
//
// The archives are built in the test itself with stored (uncompressed) deflate
// blocks, so the test depends on no compression library and no fixture file.
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

#include "arachnid/archive/tar_gz.hpp"
#include "test_framework.hpp"

namespace fs = std::filesystem;
using namespace arachnid;
using namespace arachnid::archive;

namespace {

void putLe32(std::vector<uint8_t>& out, uint32_t value) {
    out.push_back(static_cast<uint8_t>(value & 0xFF));
    out.push_back(static_cast<uint8_t>((value >> 8) & 0xFF));
    out.push_back(static_cast<uint8_t>((value >> 16) & 0xFF));
    out.push_back(static_cast<uint8_t>((value >> 24) & 0xFF));
}

/// A valid, uncompressed-at-the-deflate-level gzip member.
std::vector<uint8_t> makeGzip(const std::vector<uint8_t>& payload) {
    std::vector<uint8_t> out{0x1F, 0x8B, 0x08, 0x00, 0, 0, 0, 0, 0x00, 0xFF};
    size_t offset = 0;
    do {
        const size_t chunk = std::min<size_t>(65535, payload.size() - offset);
        const bool last = offset + chunk >= payload.size();
        out.push_back(last ? 0x01 : 0x00);  // BFINAL, BTYPE=00 (stored)
        out.push_back(static_cast<uint8_t>(chunk & 0xFF));
        out.push_back(static_cast<uint8_t>((chunk >> 8) & 0xFF));
        out.push_back(static_cast<uint8_t>(~chunk & 0xFF));
        out.push_back(static_cast<uint8_t>((~chunk >> 8) & 0xFF));
        out.insert(out.end(), payload.begin() + static_cast<std::ptrdiff_t>(offset),
                   payload.begin() + static_cast<std::ptrdiff_t>(offset + chunk));
        offset += chunk;
    } while (offset < payload.size());
    putLe32(out, crc32(payload));
    putLe32(out, static_cast<uint32_t>(payload.size()));
    return out;
}

void padTo512(std::vector<uint8_t>& out) {
    while (out.size() % 512 != 0) out.push_back(0);
}

void writeOctal(uint8_t* field, size_t length, uint64_t value) {
    std::string octal;
    if (value == 0) {
        octal = "0";
    } else {
        while (value > 0) {
            octal.push_back(static_cast<char>('0' + (value & 7)));
            value >>= 3;
        }
        std::reverse(octal.begin(), octal.end());
    }
    std::memset(field, '0', length - 1);
    field[length - 1] = '\0';
    const size_t start = (length - 1) > octal.size() ? (length - 1 - octal.size()) : 0;
    std::memcpy(field + start, octal.c_str(), octal.size());
}

void appendEntry(std::vector<uint8_t>& out, const std::string& name, const std::string& content,
                 char typeflag = '0') {
    std::vector<uint8_t> header(512, 0);
    std::memcpy(header.data(), name.c_str(), std::min<size_t>(name.size(), 100));
    writeOctal(header.data() + 100, 8, 0644);
    writeOctal(header.data() + 108, 8, 0);
    writeOctal(header.data() + 116, 8, 0);
    writeOctal(header.data() + 124, 12, content.size());
    writeOctal(header.data() + 136, 12, 0);
    header[156] = static_cast<uint8_t>(typeflag);
    std::memcpy(header.data() + 257, "ustar", 5);
    std::memcpy(header.data() + 263, "00", 2);
    std::memset(header.data() + 148, ' ', 8);
    uint32_t sum = 0;
    for (const uint8_t byte : header) sum += byte;
    writeOctal(header.data() + 148, 8, sum);
    header[154] = '\0';
    out.insert(out.end(), header.begin(), header.end());
    out.insert(out.end(), content.begin(), content.end());
    padTo512(out);
}

fs::path tempDir(const std::string& name) {
    const fs::path path = fs::temp_directory_path() / ("arachnid-targz-" + name);
    std::error_code error;
    fs::remove_all(path, error);
    fs::create_directories(path, error);
    return path;
}

std::string readText(const fs::path& path) {
    std::ifstream stream(path, std::ios::binary);
    return std::string(std::istreambuf_iterator<char>(stream), std::istreambuf_iterator<char>());
}

}  // namespace

ARACHNID_TEST(tar_gz, crc32_check_value) {
    const std::string input = "123456789";
    const auto bytes = std::vector<uint8_t>(input.begin(), input.end());
    CHECK_EQ(static_cast<uint32_t>(0xCBF43926u), crc32(bytes));
}

ARACHNID_TEST(tar_gz, gunzip_round_trip) {
    const std::string text = "DXVK placeholder payload for the gzip reader test.";
    const auto payload = std::vector<uint8_t>(text.begin(), text.end());
    const auto archive = makeGzip(payload);
    auto inflated = gunzip(archive);
    CHECK_TRUE(inflated.hasValue());
    CHECK_EQ(payload.size(), inflated->size());
    CHECK_TRUE(std::equal(payload.begin(), payload.end(), inflated->begin()));
}

ARACHNID_TEST(tar_gz, gunzip_rejects_bad_crc) {
    const std::string text = "the payload will be modified after the trailer is written";
    const auto payload = std::vector<uint8_t>(text.begin(), text.end());
    auto archive = makeGzip(payload);
    archive[16] ^= 0xFF;  // flip a byte inside the stored payload, leaving the trailer intact
    auto inflated = gunzip(archive);
    CHECK_FALSE(inflated.hasValue());
    CHECK_EQ(static_cast<int>(ErrorCode::kIntegrityFailure), static_cast<int>(inflated.error().code));
}

ARACHNID_TEST(tar_gz, gunzip_rejects_truncation) {
    const std::string text = "truncated";
    const auto payload = std::vector<uint8_t>(text.begin(), text.end());
    auto archive = makeGzip(payload);
    archive.resize(archive.size() - 4);
    auto inflated = gunzip(archive);
    CHECK_FALSE(inflated.hasValue());
}

ARACHNID_TEST(tar_gz, extract_writes_files) {
    std::vector<uint8_t> tar;
    appendEntry(tar, "dxvk-3.2/", "", '5');
    appendEntry(tar, "dxvk-3.2/x32/", "", '5');
    appendEntry(tar, "dxvk-3.2/x32/d3d9.dll", "MZfake-dll");
    padTo512(tar);
    tar.resize(tar.size() + 1024, 0);

    const auto destination = tempDir("extract");
    auto report = extractTar(tar, destination.string());
    CHECK_TRUE(report.hasValue());
    CHECK_TRUE(report->ok);
    CHECK_EQ(static_cast<size_t>(1), report->files.size());
    CHECK_EQ(std::string("dxvk-3.2/x32/d3d9.dll"), report->files[0].relativePath);
    CHECK_EQ(std::string("MZfake-dll"), readText(destination / "dxvk-3.2/x32/d3d9.dll"));
    CHECK_EQ(static_cast<uint64_t>(10), report->files[0].size);  // "MZfake-dll"
    CHECK_EQ(static_cast<size_t>(64), report->files[0].sha256.size());
}

ARACHNID_TEST(tar_gz, extract_refuses_traversal) {
    std::vector<uint8_t> tar;
    appendEntry(tar, "../escaped.txt", "should never be written");
    padTo512(tar);
    tar.resize(tar.size() + 1024, 0);

    const auto destination = tempDir("traversal");
    auto report = extractTar(tar, destination.string());
    CHECK_TRUE(report.hasValue());
    CHECK_FALSE(report->ok);
    CHECK_EQ(static_cast<int>(ErrorCode::kUnsafePath), static_cast<int>(report->errorCode));
    CHECK_FALSE(fs::exists(destination.parent_path() / "escaped.txt"));
    CHECK_FALSE(fs::exists(destination / "escaped.txt"));
}

ARACHNID_TEST(tar_gz, extract_skips_links) {
    std::vector<uint8_t> tar;
    appendEntry(tar, "dxvk-3.2/x32/d3d9.dll", "data");
    appendEntry(tar, "dxvk-3.2/link.dll", "/etc/passwd", '2');
    padTo512(tar);
    tar.resize(tar.size() + 1024, 0);

    const auto destination = tempDir("links");
    auto report = extractTar(tar, destination.string());
    CHECK_TRUE(report.hasValue());
    CHECK_TRUE(report->ok);
    CHECK_EQ(static_cast<size_t>(1), report->files.size());
    CHECK_EQ(static_cast<size_t>(1), report->skipped.size());
    CHECK_FALSE(fs::exists(destination / "dxvk-3.2/link.dll"));
}

ARACHNID_TEST(tar_gz, refuses_pax_headers) {
    std::vector<uint8_t> tar;
    appendEntry(tar, "PaxHeaders/d3d9.dll", "path=dxvk-3.2/x32/d3d9.dll\n", 'x');
    appendEntry(tar, "dxvk-3.2/x32/d3d9.dll", "data");
    padTo512(tar);
    tar.resize(tar.size() + 1024, 0);

    const auto destination = tempDir("pax");
    auto report = extractTar(tar, destination.string());
    CHECK_FALSE(report.hasValue());
    CHECK_EQ(static_cast<int>(ErrorCode::kUnsupported), static_cast<int>(report.error().code));
}

ARACHNID_TEST(tar_gz, extract_tar_gz_from_disk) {
    std::vector<uint8_t> tar;
    appendEntry(tar, "dxvk-3.2/x32/d3d9.dll", "MZ-payload-bytes");
    padTo512(tar);
    tar.resize(tar.size() + 1024, 0);
    const auto archive = makeGzip(tar);

    const auto directory = tempDir("tar-gz");
    const auto archivePath = directory / "dxvk-3.2.tar.gz";
    {
        std::ofstream stream(archivePath, std::ios::binary);
        stream.write(reinterpret_cast<const char*>(archive.data()), static_cast<std::streamsize>(archive.size()));
    }

    const auto destination = directory / "out";
    auto report = extractTarGz(archivePath.string(), destination.string());
    CHECK_TRUE(report.hasValue());
    CHECK_TRUE(report->ok);
    CHECK_EQ(static_cast<size_t>(1), report->files.size());
    CHECK_EQ(std::string("MZ-payload-bytes"), readText(destination / "dxvk-3.2/x32/d3d9.dll"));
}
