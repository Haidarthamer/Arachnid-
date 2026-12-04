#include <filesystem>
#include <string>

#include "arachnid/process/process_manager.hpp"
#include "test_framework.hpp"

using namespace arachnid;

ARACHNID_TEST(process_manager, captures_stdout_and_exit_code) {
    process::ProcessRequest request;
    request.executable = "/bin/sh";
    request.arguments = {"-c", "echo arachnid-stdout; exit 3"};
    const auto result = process::runProcess(request);
    CHECK_TRUE(result.started);
    CHECK_TRUE(result.exitedNormally);
    CHECK_EQ(result.exitCode, 3);
    CHECK_TRUE(result.stdoutText.find("arachnid-stdout") != std::string::npos);
    CHECK_FALSE(result.timedOut);
    CHECK_EQ(arachnid::toString(result.errorCode), std::string("OK"));
}

ARACHNID_TEST(process_manager, separates_stderr) {
    process::ProcessRequest request;
    request.executable = "/bin/sh";
    request.arguments = {"-c", "echo out-marker; echo err-marker 1>&2"};
    const auto result = process::runProcess(request);
    CHECK_TRUE(result.exitedNormally);
    CHECK_TRUE(result.stdoutText.find("out-marker") != std::string::npos);
    CHECK_TRUE(result.stderrText.find("err-marker") != std::string::npos);
    CHECK_TRUE(result.stdoutText.find("err-marker") == std::string::npos);
}

ARACHNID_TEST(process_manager, enforces_timeout_and_reaps_child) {
    process::ProcessRequest request;
    request.executable = "/bin/sh";
    request.arguments = {"-c", "sleep 5"};
    request.timeoutMillis = 200;
    const auto result = process::runProcess(request);
    CHECK_TRUE(result.started);
    CHECK_TRUE(result.timedOut);
    CHECK_EQ(arachnid::toString(result.errorCode), std::string("TIMEOUT"));
    CHECK_TRUE(result.durationMillis < 3000);
}

ARACHNID_TEST(process_manager, truncates_excessive_output) {
    process::ProcessRequest request;
    request.executable = "/bin/sh";
    request.arguments = {"-c", "yes A | head -c 200000"};
    request.maxOutputBytes = 1024;
    const auto result = process::runProcess(request);
    CHECK_TRUE(result.exitedNormally);
    CHECK_TRUE(result.stdoutTruncated);
    CHECK_TRUE(result.stdoutText.size() <= 1024);
}

ARACHNID_TEST(process_manager, rejects_missing_executable) {
    process::ProcessRequest request;
    request.executable = "/definitely/not/here/binary";
    const auto result = process::runProcess(request);
    CHECK_FALSE(result.started);
    CHECK_EQ(arachnid::toString(result.errorCode), std::string("NOT_AVAILABLE"));
}

ARACHNID_TEST(process_manager, rejects_relative_path) {
    process::ProcessRequest request;
    request.executable = "sh";
    const auto result = process::runProcess(request);
    CHECK_FALSE(result.started);
    CHECK_EQ(arachnid::toString(result.errorCode), std::string("INVALID_ARGUMENT"));
}

ARACHNID_TEST(process_manager, honours_working_directory_override) {
    const auto directory = std::filesystem::temp_directory_path();
    process::ProcessRequest request;
    request.executable = "/bin/sh";
    request.arguments = {"-c", "pwd"};
    request.workingDirectory = directory.string();
    const auto result = process::runProcess(request);
    CHECK_TRUE(result.exitedNormally);
    CHECK_TRUE(result.stdoutText.find(directory.filename().string()) != std::string::npos);
}

ARACHNID_TEST(process_manager, json_shape) {
    process::ProcessRequest request;
    request.executable = "/bin/sh";
    request.arguments = {"-c", "true"};
    const auto result = process::runProcess(request);
    const std::string document = result.toJson();
    CHECK_TRUE(document.find("\"exitedNormally\":true") != std::string::npos);
}
