// PROJECT ARACHNID - runtime component integrity verification.
#pragma once

#include <cstdint>
#include <string>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::runtime {

struct ExpectedFile {
    std::string relativePath;
    uint64_t size = 0;
    std::string sha256;  // Lowercase hex. Empty means "not verifiable".
};

struct IntegrityIssue {
    std::string relativePath;
    std::string problem;
};

struct IntegrityReport {
    bool verified = false;      // True only when every expected file matched.
    bool hashVerified = false;  // False when the manifest carried no digests.
    size_t checkedFiles = 0;
    size_t totalExpected = 0;
    uint64_t totalBytes = 0;
    std::vector<IntegrityIssue> issues;
    std::vector<std::string> notes;

    [[nodiscard]] std::string toJson() const;
};

// Verifies that every expected file exists under root, has the declared size,
// and matches the declared SHA-256. Paths are validated before use, so a
// manifest cannot escape the root it is verified against.
Expected<IntegrityReport> verifyTree(const std::string& root, const std::vector<ExpectedFile>& expected);

}  // namespace arachnid::runtime
