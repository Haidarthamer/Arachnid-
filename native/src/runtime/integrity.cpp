#include "arachnid/runtime/integrity.hpp"

#include <filesystem>
#include <system_error>

#include "arachnid/archive/safe_extract.hpp"
#include "arachnid/crypto/sha256.hpp"
#include "arachnid/json/json.hpp"

namespace fs = std::filesystem;

namespace arachnid::runtime {
namespace {

bool looksLikeSha256(const std::string& value) {
    if (value.size() != 64) return false;
    for (const char c : value) {
        const bool hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
        if (!hex) return false;
    }
    return true;
}

}  // namespace

std::string IntegrityReport::toJson() const {
    auto root = json::Value::object();
    root->set("verified", json::Value::boolean(verified));
    root->set("hashVerified", json::Value::boolean(hashVerified));
    root->set("checkedFiles", json::Value::number(static_cast<double>(checkedFiles)));
    root->set("totalExpected", json::Value::number(static_cast<double>(totalExpected)));
    root->set("totalBytes", json::Value::number(static_cast<double>(totalBytes)));
    auto issueArray = json::Value::array();
    for (const auto& issue : issues) {
        auto item = json::Value::object();
        item->set("path", json::Value::string(issue.relativePath));
        item->set("problem", json::Value::string(issue.problem));
        issueArray->push(item);
    }
    root->set("issues", issueArray);
    auto noteArray = json::Value::array();
    for (const auto& note : notes) noteArray->push(json::Value::string(note));
    root->set("notes", noteArray);
    return root->dump();
}

Expected<IntegrityReport> verifyTree(const std::string& root, const std::vector<ExpectedFile>& expected) {
    std::error_code fsError;
    if (!fs::is_directory(root, fsError)) {
        return makeError(ErrorCode::kNotAvailable, "Component directory does not exist: " + root);
    }
    IntegrityReport report;
    report.totalExpected = expected.size();
    bool sawDigest = false;

    for (const auto& file : expected) {
        auto sanitized = archive::sanitizeArchivePath(file.relativePath);
        if (!sanitized) {
            report.issues.push_back({file.relativePath, "manifest path is unsafe: " + sanitized.error().detail});
            continue;
        }
        const fs::path absolute = fs::path(root) / fs::path(*sanitized);
        if (!fs::is_regular_file(absolute, fsError)) {
            report.issues.push_back({*sanitized, "missing"});
            continue;
        }
        const uint64_t size = static_cast<uint64_t>(fs::file_size(absolute, fsError));
        if (fsError) {
            report.issues.push_back({*sanitized, "cannot read the file size"});
            continue;
        }
        if (file.size != 0 && size != file.size) {
            report.issues.push_back({*sanitized,
                                     "size mismatch: manifest " + std::to_string(file.size) + ", on disk " +
                                         std::to_string(size)});
            continue;
        }
        if (!looksLikeSha256(file.sha256)) {
            report.notes.push_back("No digest recorded for " + *sanitized + "; the file cannot be integrity-verified.");
            ++report.checkedFiles;
            report.totalBytes += size;
            continue;
        }
        sawDigest = true;
        const std::string actual = crypto::sha256FileHex(absolute.string());
        if (actual.empty()) {
            report.issues.push_back({*sanitized, "cannot be read for hashing"});
            continue;
        }
        if (actual != file.sha256) {
            report.issues.push_back({*sanitized, "SHA-256 mismatch: manifest " + file.sha256 + ", on disk " + actual});
            continue;
        }
        ++report.checkedFiles;
        report.totalBytes += size;
    }

    report.hashVerified = sawDigest && report.issues.empty();
    report.verified = report.issues.empty();
    if (!sawDigest) {
        report.notes.push_back("The manifest carries no SHA-256 digests; existence and size were checked only.");
    }
    return report;
}

}  // namespace arachnid::runtime
