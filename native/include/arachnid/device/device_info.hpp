// PROJECT ARACHNID - device snapshot used by the Home and Diagnostics screens.
#pragma once

#include <cstdint>
#include <string>

namespace arachnid::device {

struct StorageInfo {
    bool available = false;
    uint64_t totalBytes = 0;
    uint64_t freeBytes = 0;
    std::string path;
};

// Collects real device facts. storageDirectory may be empty when the caller has
// no writable directory to measure.
std::string collectDeviceSnapshotJson(const std::string& storageDirectory,
                                      const std::string& externalStorageDirectory);

}  // namespace arachnid::device
