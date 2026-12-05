// PROJECT ARACHNID - process creation, capture, and teardown.
//
// Android restricts execve() of files that live in app-writable storage
// (W^X enforcement from API 29). This layer therefore reports what actually
// happened instead of assuming POSIX behaviour: callers get a precise error
// code, and the diagnostics screen surfaces the capability probe result.
#pragma once

#include <cstdint>
#include <string>
#include <vector>

#include "arachnid/common/status.hpp"

namespace arachnid::process {

struct ProcessRequest {
    std::string executable;                 // Absolute path to an executable file.
    std::vector<std::string> arguments;     // argv[1..]; argv[0] is derived from the executable name.
    std::vector<std::string> environment;   // "KEY=VALUE" entries. When empty the parent environment is inherited.
    std::string workingDirectory;           // Empty means "keep the current directory".
    uint32_t timeoutMillis = 30000;
    size_t maxOutputBytes = 256 * 1024;     // Per stream; further output is discarded and flagged.
    bool mergeStderrIntoStdout = false;
};

struct ProcessResult {
    bool started = false;
    int exitCode = -1;
    bool exitedNormally = false;
    bool timedOut = false;
    bool killedBySignal = false;
    int terminationSignal = 0;
    bool stdoutTruncated = false;
    bool stderrTruncated = false;
    uint64_t durationMillis = 0;
    std::string stdoutText;
    std::string stderrText;
    ErrorCode errorCode = ErrorCode::kOk;
    std::string errorDetail;

    [[nodiscard]] std::string toJson() const;
};

// Runs a process to completion (or timeout) and captures its output.
ProcessResult runProcess(const ProcessRequest& request);

struct ExecCapability {
    bool executableExists = false;
    bool executablePermission = false;
    bool spawned = false;         // True when the probe process was created.
    bool executed = false;        // True when the probe process reached its own entry point.
    std::string detail;
    [[nodiscard]] std::string toJson() const;
};

// Probes whether a binary in the given directory can actually be executed.
// The probe writes a small helper script/binary marker into the directory and
// attempts to run it; the result is evidence, not an assumption.
ExecCapability probeExecCapability(const std::string& directory, bool directoryIsAppWritable);

}  // namespace arachnid::process
