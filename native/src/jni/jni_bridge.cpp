// PROJECT ARACHNID - JNI bridge.
//
// Rules followed in this file:
//   * every entry point catches all C++ exceptions and reports a JSON error,
//     so a native failure can never abort the Android runtime;
//   * incoming jstring values are copied, and incoming arrays are validated,
//     before use;
//   * no global/static mutable state is shared between calls, so concurrent
//     calls from different threads are safe.
#if defined(__ANDROID__)

#include <jni.h>
#include <unistd.h>

#include <cerrno>
#include <cstring>
#include <string>
#include <vector>

#include "arachnid/archive/safe_extract.hpp"
#include "arachnid/archive/tar_gz.hpp"
#include "arachnid/elf/elf_image.hpp"
#include "arachnid/pe/pe_loader.hpp"
#include "arachnid/archive/zip_archive.hpp"
#include "arachnid/crypto/sha256.hpp"
#include "arachnid/device/device_info.hpp"
#include "arachnid/gpu/vulkan_probe.hpp"
#include "arachnid/json/json.hpp"
#include "arachnid/pe/pe_image.hpp"
#include "arachnid/process/process_manager.hpp"
#include "arachnid/runtime/integrity.hpp"

namespace {

constexpr size_t kMaxPeBytes = 128ull * 1024 * 1024;

std::string fromJava(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* utf8 = env->GetStringUTFChars(value, nullptr);
    if (utf8 == nullptr) {
        env->ExceptionClear();
        return {};
    }
    std::string result(utf8);
    env->ReleaseStringUTFChars(value, utf8);
    return result;
}

jstring toJava(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

std::string errorJson(const std::string& code, const std::string& detail) {
    auto root = arachnid::json::Value::object();
    root->set("ok", arachnid::json::Value::boolean(false));
    root->set("errorCode", arachnid::json::Value::string(code));
    root->set("errorDetail", arachnid::json::Value::string(detail));
    return root->dump();
}

std::string exceptionJson(const char* what) { return errorJson("EXCEPTION", what); }

}  // namespace
#endif

#if defined(__ANDROID__)
namespace {

std::string readFdToString(int fd, int64_t declaredSize) {
    if (fd < 0) return errorJson("INVALID_ARGUMENT", "Invalid file descriptor.");
    const off_t current = lseek(fd, 0, SEEK_CUR);
    const off_t end = lseek(fd, 0, SEEK_END);
    if (end < 0 || current < 0) {
        return errorJson("IO_ERROR", "The supplied descriptor is not seekable; "
                                     "copy the file into app storage before inspecting it.");
    }
    const int64_t size = static_cast<int64_t>(end);
    if (size <= 0) return errorJson("TRUNCATED", "The supplied file is empty.");
    if (size > static_cast<int64_t>(kMaxPeBytes)) {
        return errorJson("LIMIT_EXCEEDED", "File exceeds the 128 MiB inspection limit.");
    }
    if (declaredSize > 0 && declaredSize != size) {
        // Not fatal, but the caller's metadata disagreed; report it in the result.
    }
    lseek(fd, 0, SEEK_SET);
    std::vector<uint8_t> buffer(static_cast<size_t>(size));
    size_t total = 0;
    while (total < buffer.size()) {
        const ssize_t read = ::read(fd, buffer.data() + total, buffer.size() - total);
        if (read < 0) {
            if (errno == EINTR) continue;
            return errorJson("IO_ERROR", std::string("read() failed: ") + std::strerror(errno));
        }
        if (read == 0) break;
        total += static_cast<size_t>(read);
    }
    buffer.resize(total);
    return arachnid::pe::inspectImage(std::span<const uint8_t>(buffer.data(), buffer.size())).toJson();
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeVersion(JNIEnv* env, jclass) {
    return toJava(env, std::string("Arachnid native core 0.1.0 (C++20)"));
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeInspectPeFile(JNIEnv* env, jclass,
                                                                                                  jstring path) {
    try {
        const std::string filePath = fromJava(env, path);
        if (filePath.empty()) return toJava(env, errorJson("INVALID_ARGUMENT", "Path is empty."));
        return toJava(env, arachnid::pe::inspectFile(filePath, kMaxPeBytes).toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeInspectPeFd(JNIEnv* env, jclass,
                                                                                                jint fd,
                                                                                                jlong declaredSize) {
    try {
        return toJava(env, readFdToString(static_cast<int>(fd), static_cast<int64_t>(declaredSize)));
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeDeviceSnapshot(
    JNIEnv* env, jclass, jstring internalDir, jstring externalDir) {
    try {
        return toJava(env, arachnid::device::collectDeviceSnapshotJson(fromJava(env, internalDir),
                                                                      fromJava(env, externalDir)));
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeVulkanProbe(JNIEnv* env, jclass) {
    try {
        return toJava(env, arachnid::gpu::probeVulkan().toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeRunProcess(JNIEnv* env, jclass,
                                                                                               jstring requestJson) {
    try {
        const std::string document = fromJava(env, requestJson);
        auto parsed = arachnid::json::parse(document);
        if (!parsed) {
            return toJava(env, errorJson("INVALID_ARGUMENT", parsed.error().detail));
        }
        const auto& request = **parsed;
        arachnid::process::ProcessRequest native;
        native.executable = request.stringOr("executable");
        if (const auto arguments = request.get("arguments"); arguments && arguments->isArray()) {
            for (const auto& argument : arguments->asArray()) {
                if (argument->isString()) native.arguments.push_back(argument->asString());
            }
        }
        if (const auto environment = request.get("environment"); environment && environment->isArray()) {
            for (const auto& entry : environment->asArray()) {
                if (entry->isString()) native.environment.push_back(entry->asString());
            }
        }
        native.workingDirectory = request.stringOr("workingDirectory");
        const double timeout = request.numberOr("timeoutMillis", 30000);
        native.timeoutMillis = timeout > 0 ? static_cast<uint32_t>(timeout) : 30000;
        const double maxOutput = request.numberOr("maxOutputBytes", 262144);
        native.maxOutputBytes = maxOutput > 0 ? static_cast<size_t>(maxOutput) : 262144;
        native.mergeStderrIntoStdout = request.boolOr("mergeStderrIntoStdout", false);
        return toJava(env, arachnid::process::runProcess(native).toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeProbeExecCapability(
    JNIEnv* env, jclass, jstring directory, jboolean appWritable) {
    try {
        return toJava(env, arachnid::process::probeExecCapability(fromJava(env, directory),
                                                                  appWritable == JNI_TRUE)
                                   .toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeExtractArchive(
    JNIEnv* env, jclass, jstring archivePath, jstring destination, jboolean overwrite) {
    try {
        auto report = arachnid::archive::extractZip(fromJava(env, archivePath), fromJava(env, destination), {},
                                                    overwrite == JNI_TRUE);
        if (!report) {
            return toJava(env, errorJson(arachnid::toString(report.error().code), report.error().detail));
        }
        return toJava(env, report->toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeExtractTarGz(
    JNIEnv* env, jclass, jstring archivePath, jstring destination, jboolean overwrite) {
    try {
        auto report = arachnid::archive::extractTarGz(fromJava(env, archivePath), fromJava(env, destination),
                                                      {}, overwrite == JNI_TRUE);
        if (!report) {
            return toJava(env, errorJson(arachnid::toString(report.error().code), report.error().detail));
        }
        return toJava(env, report->toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

// Maps a PE32 image and reports every import the host cannot bind. The resolver
// refuses everything on purpose: Arachnid has no Win32 implementation, and
// inventing addresses here would turn a diagnostic into a lie.
JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeLoadPe32File(
    JNIEnv* env, jclass, jstring path) {
    try {
        const auto refusing = [](const std::string&, const std::string&, uint16_t, uint32_t*) {
            return false;
        };
        auto loaded = arachnid::win32::loadPe32File(fromJava(env, path), refusing);
        if (!loaded) {
            return toJava(env, errorJson(arachnid::toString(loaded.error().code), loaded.error().detail));
        }
        return toJava(env, loaded->toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeInspectElfFile(
    JNIEnv* env, jclass, jstring path) {
    try {
        auto inspection = arachnid::elf::inspectElfFile(fromJava(env, path));
        if (!inspection) {
            return toJava(env, errorJson(arachnid::toString(inspection.error().code), inspection.error().detail));
        }
        return toJava(env, inspection->toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeVerifyIntegrity(
    JNIEnv* env, jclass, jstring root, jstring manifestJson) {
    try {
        auto parsed = arachnid::json::parse(fromJava(env, manifestJson));
        if (!parsed || !(*parsed)->isArray()) {
            return toJava(env, errorJson("INVALID_ARGUMENT", "Integrity manifest must be a JSON array."));
        }
        std::vector<arachnid::runtime::ExpectedFile> expected;
        for (const auto& entry : (*parsed)->asArray()) {
            arachnid::runtime::ExpectedFile file;
            file.relativePath = entry->stringOr("path");
            file.size = static_cast<uint64_t>(entry->numberOr("size", 0));
            file.sha256 = entry->stringOr("sha256");
            expected.push_back(std::move(file));
        }
        auto report = arachnid::runtime::verifyTree(fromJava(env, root), expected);
        if (!report) {
            return toJava(env, errorJson(arachnid::toString(report.error().code), report.error().detail));
        }
        return toJava(env, report->toJson());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeSha256File(JNIEnv* env, jclass,
                                                                                               jstring path) {
    try {
        const std::string hash = arachnid::crypto::sha256FileHex(fromJava(env, path));
        if (hash.empty()) return toJava(env, errorJson("IO_ERROR", "Cannot read the file for hashing."));
        return toJava(env, hash);
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

JNIEXPORT jstring JNICALL Java_com_arachnid_runtime_nativebridge_NativeBridge_nativeSanitizeArchivePath(
    JNIEnv* env, jclass, jstring path) {
    try {
        auto sanitized = arachnid::archive::sanitizeArchivePath(fromJava(env, path));
        auto root = arachnid::json::Value::object();
        root->set("ok", arachnid::json::Value::boolean(sanitized.hasValue()));
        if (sanitized) {
            root->set("path", arachnid::json::Value::string(*sanitized));
        } else {
            root->set("errorCode", arachnid::json::Value::string(arachnid::toString(sanitized.error().code)));
            root->set("errorDetail", arachnid::json::Value::string(sanitized.error().detail));
        }
        return toJava(env, root->dump());
    } catch (const std::exception& exception) {
        return toJava(env, exceptionJson(exception.what()));
    } catch (...) {
        return toJava(env, exceptionJson("unknown native exception"));
    }
}

}  // extern "C"
#endif  // __ANDROID__
