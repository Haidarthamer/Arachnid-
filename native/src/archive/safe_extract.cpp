#include "arachnid/archive/safe_extract.hpp"

#include <algorithm>
#include <array>
#include <cctype>
#include <filesystem>
#include <fstream>
#include <system_error>

#include "arachnid/archive/zip_archive.hpp"
#include "arachnid/crypto/sha256.hpp"
#include "arachnid/json/json.hpp"

namespace fs = std::filesystem;

namespace arachnid::archive {
namespace {

constexpr size_t kMaxComponentLength = 255;

bool isReservedDeviceStem(std::string_view stem) {
    std::string upper;
    upper.reserve(stem.size());
    for (const char c : stem) upper.push_back(static_cast<char>(std::toupper(static_cast<unsigned char>(c))));
    static const std::array<const char*, 4> kFixed = {"CON", "PRN", "AUX", "NUL"};
    for (const char* candidate : kFixed) {
        if (upper == candidate) return true;
    }
    if (upper.size() == 4) {
        const std::string prefix = upper.substr(0, 3);
        const char digit = upper[3];
        if ((prefix == "COM" || prefix == "LPT") && digit >= '1' && digit <= '9') return true;
    }
    return false;
}

}  // namespace

bool isWindowsReservedName(std::string_view component) {
    const size_t dot = component.find('.');
    const std::string_view stem = dot == std::string_view::npos ? component : component.substr(0, dot);
    if (stem.empty()) return false;
    return isReservedDeviceStem(stem);
}

Expected<std::string> sanitizeArchivePath(std::string_view rawPath, size_t maxLength, size_t maxComponents) {
    if (rawPath.empty()) return makeError(ErrorCode::kUnsafePath, "Archive entry has an empty path.");
    if (rawPath.size() > maxLength) {
        return makeError(ErrorCode::kUnsafePath, "Archive entry path exceeds the length limit.");
    }
    std::string normalized;
    normalized.reserve(rawPath.size());
    for (const char c : rawPath) {
        const unsigned char uc = static_cast<unsigned char>(c);
        if (uc == '\\') {
            normalized.push_back('/');
        } else if (uc < 0x20 || uc == 0x7F) {
            return makeError(ErrorCode::kUnsafePath, "Archive entry path contains a control character.");
        } else {
            normalized.push_back(c);
        }
    }
    // Trailing separator marks a directory entry; drop it for validation.
    while (normalized.size() > 1 && normalized.back() == '/') normalized.pop_back();
    if (normalized.empty() || normalized == "." ) {
        return makeError(ErrorCode::kUnsafePath, "Archive entry path is empty after normalisation.");
    }
    if (normalized.front() == '/') {
        return makeError(ErrorCode::kUnsafePath, "Absolute archive entry path rejected: " + normalized);
    }
    if (normalized.size() >= 2 && normalized[1] == ':' &&
        std::isalpha(static_cast<unsigned char>(normalized[0])) != 0) {
        return makeError(ErrorCode::kUnsafePath, "Drive-qualified archive entry path rejected: " + normalized);
    }
    if (normalized.rfind("//", 0) == 0) {
        return makeError(ErrorCode::kUnsafePath, "UNC-style archive entry path rejected: " + normalized);
    }

    size_t componentCount = 0;
    size_t start = 0;
    while (start <= normalized.size()) {
        const size_t slash = normalized.find('/', start);
        const size_t end = slash == std::string::npos ? normalized.size() : slash;
        const std::string component = normalized.substr(start, end - start);
        if (component.empty()) {
            return makeError(ErrorCode::kUnsafePath, "Archive entry path contains an empty component: " + normalized);
        }
        if (component == "." || component == "..") {
            return makeError(ErrorCode::kUnsafePath, "Parent or current directory traversal rejected: " + normalized);
        }
        if (component.size() > kMaxComponentLength) {
            return makeError(ErrorCode::kUnsafePath, "Archive entry component is too long: " + component);
        }
        if (component.back() == ' ' || component.back() == '.') {
            return makeError(ErrorCode::kUnsafePath,
                             "Archive entry component ends with a space or dot: " + component);
        }
        for (const char c : component) {
            if (c == '<' || c == '>' || c == ':' || c == '"' || c == '|' || c == '?' || c == '*') {
                return makeError(ErrorCode::kUnsafePath,
                                 "Archive entry component contains a character Windows rejects: " + component);
            }
        }
        if (isWindowsReservedName(component)) {
            return makeError(ErrorCode::kUnsafePath, "Archive entry uses a reserved Windows device name: " + component);
        }
        ++componentCount;
        if (slash == std::string::npos) break;
        start = slash + 1;
    }
    if (componentCount > maxComponents) {
        return makeError(ErrorCode::kUnsafePath, "Archive entry path has too many components.");
    }
    return normalized;
}

std::string ExtractReport::toJson() const {
    auto root = json::Value::object();
    root->set("ok", json::Value::boolean(ok));
    root->set("errorCode", json::Value::string(arachnid::toString(errorCode)));
    root->set("errorDetail", json::Value::string(errorDetail));
    root->set("destination", json::Value::string(destination));
    root->set("totalBytes", json::Value::number(static_cast<double>(totalBytes)));
    auto fileArray = json::Value::array();
    for (const auto& file : files) {
        auto item = json::Value::object();
        item->set("path", json::Value::string(file.relativePath));
        item->set("size", json::Value::number(static_cast<double>(file.size)));
        item->set("sha256", json::Value::string(file.sha256));
        fileArray->push(item);
    }
    root->set("files", fileArray);
    auto skippedArray = json::Value::array();
    for (const auto& entry : skipped) {
        auto item = json::Value::object();
        item->set("path", json::Value::string(entry.rawPath));
        item->set("reason", json::Value::string(entry.reason));
        skippedArray->push(item);
    }
    root->set("skipped", skippedArray);
    return root->dump();
}

Expected<ExtractReport> extractZip(const std::string& archivePath, const std::string& destinationDir,
                                   ExtractLimits limits, bool overwriteExisting) {
    auto opened = ZipArchive::open(archivePath);
    if (!opened) return opened.error();
    const ZipArchive& archive = *opened;

    if (archive.entries().size() > limits.maxEntries) {
        return makeError(ErrorCode::kLimitExceeded, "Archive has more entries than the configured limit.");
    }

    ExtractReport report;
    report.destination = destinationDir;

    // Phase 1: validate every entry before touching the filesystem.
    std::vector<std::pair<std::string, const ZipEntry*>> plan;
    plan.reserve(archive.entries().size());
    for (const auto& entry : archive.entries()) {
        auto sanitized = sanitizeArchivePath(entry.rawPath, limits.maxPathLength, limits.maxPathComponents);
        if (!sanitized) {
            if (entry.isSymlink && !limits.allowSymlinks) {
                return makeError(ErrorCode::kUnsafePath,
                                 "Archive contains a symbolic link, which is not allowed: " + entry.rawPath);
            }
            return sanitized.error();
        }
        if (entry.isSymlink) {
            if (!limits.allowSymlinks) {
                return makeError(ErrorCode::kUnsafePath,
                                 "Archive contains a symbolic link, which is not allowed: " + entry.rawPath);
            }
            report.skipped.push_back({entry.rawPath, "symbolic links are not extracted"});
            continue;
        }
        if (entry.isDirectory) continue;
        plan.emplace_back(*sanitized, &entry);
    }

    std::error_code fsError;
    fs::create_directories(fs::path(destinationDir), fsError);
    if (fsError) {
        return makeError(ErrorCode::kIoError, "Cannot create the destination directory: " + fsError.message());
    }
    const fs::path root = fs::weakly_canonical(fs::path(destinationDir), fsError);
    if (fsError) return makeError(ErrorCode::kIoError, "Cannot resolve the destination directory: " + fsError.message());

    for (const auto& [relativePath, entry] : plan) {
        if (entry->uncompressedSize > limits.maxEntryBytes) {
            return makeError(ErrorCode::kLimitExceeded, "Entry exceeds the per-file size limit: " + relativePath);
        }
        if (limits.maxCompressionRatio > 0 && entry->compressedSize > 0) {
            const uint64_t ratio = entry->uncompressedSize / std::max<uint64_t>(1, entry->compressedSize);
            if (ratio > limits.maxCompressionRatio && entry->uncompressedSize > 1024 * 1024) {
                return makeError(ErrorCode::kLimitExceeded,
                                 "Entry compression ratio exceeds the limit (possible archive bomb): " + relativePath);
            }
        }
        if (report.totalBytes + entry->uncompressedSize > limits.maxTotalBytes) {
            return makeError(ErrorCode::kLimitExceeded, "Archive total extracted size exceeds the limit.");
        }

        const fs::path target = root / fs::path(relativePath);
        // Defence in depth: the resolved parent must stay inside the root.
        fs::path parent = target.parent_path();
        fs::create_directories(parent, fsError);
        if (fsError) return makeError(ErrorCode::kIoError, "Cannot create directory: " + fsError.message());
        const fs::path canonicalParent = fs::weakly_canonical(parent, fsError);
        if (fsError) return makeError(ErrorCode::kIoError, "Cannot resolve directory: " + fsError.message());
        const std::string parentString = canonicalParent.string();
        const std::string rootString = root.string();
        if (parentString.compare(0, rootString.size(), rootString) != 0) {
            return makeError(ErrorCode::kUnsafePath, "Entry escapes the extraction root: " + relativePath);
        }
        if (!overwriteExisting && fs::exists(target, fsError)) {
            return makeError(ErrorCode::kIoError,
                             "Destination file already exists and overwriting was not requested: " + relativePath);
        }

        auto data = archive.readEntry(*entry, limits.maxEntryBytes);
        if (!data) return data.error();

        const fs::path temporary = parent / (target.filename().string() + ".arachnid-part");
        {
            std::ofstream out(temporary, std::ios::binary | std::ios::trunc);
            if (!out) return makeError(ErrorCode::kIoError, "Cannot open a temporary file for " + relativePath);
            out.write(reinterpret_cast<const char*>(data->data()), static_cast<std::streamsize>(data->size()));
            out.flush();
            if (!out) {
                std::error_code cleanupError;
                fs::remove(temporary, cleanupError);
                return makeError(ErrorCode::kIoError, "Cannot write " + relativePath);
            }
        }
        fs::rename(temporary, target, fsError);
        if (fsError) {
            std::error_code cleanupError;
            fs::remove(temporary, cleanupError);
            return makeError(ErrorCode::kIoError, "Cannot finalise " + relativePath + ": " + fsError.message());
        }

        ExtractedFile file;
        file.relativePath = relativePath;
        file.size = data->size();
        file.sha256 = crypto::sha256Hex(*data);
        report.totalBytes += file.size;
        report.files.push_back(std::move(file));
    }

    report.ok = true;
    return report;
}

}  // namespace arachnid::archive
