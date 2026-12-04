#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

#include "arachnid/archive/deflate.hpp"
#include "arachnid/archive/safe_extract.hpp"
#include "arachnid/archive/zip_archive.hpp"
#include "test_framework.hpp"

namespace fs = std::filesystem;
using namespace arachnid;
using namespace arachnid::archive;

namespace {

std::string fixtureDir() {
    const char* env = std::getenv("ARACHNID_TEST_FIXTURES");
    return env != nullptr ? std::string(env) : std::string("build/fixtures");
}

std::string fixture(const std::string& name) { return fixtureDir() + "/" + name; }

fs::path tempDir(const std::string& name) {
    const fs::path path = fs::temp_directory_path() / ("arachnid-test-" + name);
    std::error_code error;
    fs::remove_all(path, error);
    fs::create_directories(path, error);
    return path;
}

size_t countFiles(const fs::path& root) {
    size_t count = 0;
    std::error_code error;
    for (const auto& entry : fs::recursive_directory_iterator(root, error)) {
        if (entry.is_regular_file()) ++count;
    }
    return count;
}

}  // namespace

ARACHNID_TEST(safe_path, accepts_relative_paths) {
    const auto exe = sanitizeArchivePath("game/bin/game.exe");
    CHECK_TRUE(exe.hasValue());
    CHECK_EQ(*exe, std::string("game/bin/game.exe"));
    const auto plain = sanitizeArchivePath("a.txt");
    CHECK_TRUE(plain.hasValue());
    CHECK_EQ(*plain, std::string("a.txt"));
    const auto spaces = sanitizeArchivePath("deep/dir/with space/file.dat");
    CHECK_TRUE(spaces.hasValue());
    CHECK_EQ(*spaces, std::string("deep/dir/with space/file.dat"));
}

ARACHNID_TEST(safe_path, normalises_windows_separators) {
    const auto normalised = sanitizeArchivePath("game\\bin\\game.exe");
    CHECK_TRUE(normalised.hasValue());
    CHECK_EQ(*normalised, std::string("game/bin/game.exe"));
}

ARACHNID_TEST(safe_path, rejects_traversal_and_absolute_paths) {
    for (const char* path : {"..", "../evil", "a/../../evil", "/etc/passwd", "\\\\server\\share\\x",
                             "C:\\Windows\\evil.dll", "a\\..\\..\\evil", "./hidden", "a//b", "con.txt",
                             "LPT1", "COM9.log"}) {
        const auto result = sanitizeArchivePath(path);
        CHECK_FALSE(result.hasValue());
        CHECK_EQ(arachnid::toString(result.error().code), std::string("UNSAFE_PATH"));
    }
}

ARACHNID_TEST(safe_path, rejects_control_characters_and_odd_names) {
    CHECK_FALSE(sanitizeArchivePath(std::string("bad\x01name.txt")).hasValue());
    CHECK_FALSE(sanitizeArchivePath("trailing./file").hasValue());
    CHECK_FALSE(sanitizeArchivePath(std::string(600, 'a')).hasValue());
}

ARACHNID_TEST(zip, reads_deflate_entries) {
    auto opened = ZipArchive::open(fixture("pkg_deflate.zip"));
    CHECK_TRUE(opened.hasValue());
    CHECK_EQ(opened->entries().size(), size_t(3));
    const auto& entries = opened->entries();
    bool foundReadme = false;
    for (const auto& entry : entries) {
        if (entry.rawPath != "readme.txt") continue;
        foundReadme = true;
        CHECK_EQ(entry.method, uint16_t(8));
        auto data = opened->readEntry(entry, 1024 * 1024);
        CHECK_TRUE(data.hasValue());
        CHECK_EQ(data->size(), size_t(entry.uncompressedSize));
        const std::string text(reinterpret_cast<const char*>(data->data()), data->size());
        CHECK_TRUE(text.find("arachnid archive fixture") != std::string::npos);
    }
    CHECK_TRUE(foundReadme);
}

ARACHNID_TEST(zip, reads_stored_entries) {
    auto opened = ZipArchive::open(fixture("pkg_stored.zip"));
    CHECK_TRUE(opened.hasValue());
    for (const auto& entry : opened->entries()) {
        if (entry.rawPath != "data/image.bin") continue;
        CHECK_EQ(entry.method, uint16_t(0));
        auto data = opened->readEntry(entry, 1024 * 1024);
        CHECK_TRUE(data.hasValue());
        CHECK_EQ(data->size(), size_t(4096));
        CHECK_EQ((*data)[0], uint8_t(11));
    }
}

ARACHNID_TEST(zip, detects_crc_mismatch) {
    auto opened = ZipArchive::open(fixture("corrupt_crc.zip"));
    CHECK_TRUE(opened.hasValue());
    bool sawFailure = false;
    for (const auto& entry : opened->entries()) {
        auto data = opened->readEntry(entry, 1024 * 1024);
        if (!data) {
            sawFailure = true;
            CHECK_EQ(arachnid::toString(data.error().code), std::string("INTEGRITY_FAILURE"));
        }
    }
    CHECK_TRUE(sawFailure);
}

ARACHNID_TEST(zip, extracts_into_destination) {
    const fs::path destination = tempDir("extract-ok");
    auto report = extractZip(fixture("pkg_deflate.zip"), destination.string());
    CHECK_TRUE(report.hasValue());
    CHECK_TRUE(report->ok);
    CHECK_EQ(report->files.size(), size_t(3));
    CHECK_TRUE(fs::exists(destination / "readme.txt"));
    CHECK_TRUE(fs::exists(destination / "data/nested/deep.bin"));
    CHECK_EQ(countFiles(destination), size_t(3));
    // Digests must be recorded for every extracted file.
    for (const auto& file : report->files) CHECK_EQ(file.sha256.size(), size_t(64));
}

ARACHNID_TEST(zip, refuses_traversal_archives) {
    const fs::path destination = tempDir("extract-traversal");
    auto report = extractZip(fixture("evil_traversal.zip"), destination.string());
    CHECK_FALSE(report.hasValue());
    CHECK_EQ(arachnid::toString(report.error().code), std::string("UNSAFE_PATH"));
    CHECK_FALSE(fs::exists(destination / "ok.txt"));
    CHECK_FALSE(fs::exists(destination.parent_path() / "escape.txt"));
}

ARACHNID_TEST(zip, refuses_absolute_and_backslash_archives) {
    for (const char* name : {"evil_absolute.zip", "evil_backslash.zip", "evil_reserved.zip"}) {
        const fs::path destination = tempDir(std::string("extract-") + name);
        auto report = extractZip(fixture(name), destination.string());
        CHECK_FALSE(report.hasValue());
        CHECK_EQ(arachnid::toString(report.error().code), std::string("UNSAFE_PATH"));
        CHECK_EQ(countFiles(destination), size_t(0));
    }
}

ARACHNID_TEST(zip, refuses_symbolic_link_entries) {
    const fs::path destination = tempDir("extract-symlink");
    auto report = extractZip(fixture("evil_symlink.zip"), destination.string());
    CHECK_FALSE(report.hasValue());
    CHECK_EQ(arachnid::toString(report.error().code), std::string("UNSAFE_PATH"));
}

ARACHNID_TEST(zip, enforces_entry_count_limit) {
    const fs::path destination = tempDir("extract-count");
    ExtractLimits limits;
    limits.maxEntries = 50;
    auto report = extractZip(fixture("many_files.zip"), destination.string(), limits);
    CHECK_FALSE(report.hasValue());
    CHECK_EQ(arachnid::toString(report.error().code), std::string("LIMIT_EXCEEDED"));
    CHECK_EQ(countFiles(destination), size_t(0));
}

ARACHNID_TEST(zip, does_not_overwrite_without_permission) {
    const fs::path destination = tempDir("extract-overwrite");
    auto first = extractZip(fixture("pkg_stored.zip"), destination.string());
    CHECK_TRUE(first.hasValue());
    auto second = extractZip(fixture("pkg_stored.zip"), destination.string());
    CHECK_FALSE(second.hasValue());
    auto third = extractZip(fixture("pkg_stored.zip"), destination.string(), {}, true);
    CHECK_TRUE(third.hasValue());
}

ARACHNID_TEST(zip, rejects_non_zip_input) {
    const fs::path bogus = tempDir("extract-bogus") / "not-a-zip.zip";
    std::ofstream(bogus) << "this is definitely not a zip archive";
    auto opened = ZipArchive::open(bogus.string());
    CHECK_FALSE(opened.hasValue());
    CHECK_EQ(arachnid::toString(opened.error().code), std::string("BAD_MAGIC"));
}

ARACHNID_TEST(deflate, rejects_truncated_stream) {
    const std::vector<uint8_t> garbage = {0x01, 0x00, 0x00, 0xFF};
    auto result = inflateRaw(garbage, 0);
    CHECK_FALSE(result.hasValue());
}

ARACHNID_TEST(deflate, stored_block_round_trip) {
    // A single stored block containing "hello".
    const std::vector<uint8_t> stream = {0x01, 0x05, 0x00, 0xFA, 0xFF, 'h', 'e', 'l', 'l', 'o'};
    auto result = inflateRaw(stream, 5);
    CHECK_TRUE(result.hasValue());
    CHECK_EQ(std::string(result->begin(), result->end()), std::string("hello"));
}
