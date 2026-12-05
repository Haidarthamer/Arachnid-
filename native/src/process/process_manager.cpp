#include "arachnid/process/process_manager.hpp"

#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <spawn.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

#include <cerrno>
#include <chrono>
#include <cstring>
#include <filesystem>
#include <thread>

#include "arachnid/json/json.hpp"

extern char** environ;

namespace arachnid::process {
namespace {

using Clock = std::chrono::steady_clock;

uint64_t elapsedMillis(Clock::time_point start) {
    return static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - start).count());
}

std::string errnoText(const char* operation, int error) {
    return std::string(operation) + " failed: " + std::strerror(error) + " (errno " + std::to_string(error) + ")";
}

void appendBounded(std::string& target, const char* data, size_t length, size_t limit, bool& truncated) {
    if (target.size() >= limit) {
        truncated = true;
        return;
    }
    const size_t room = limit - target.size();
    if (length > room) {
        truncated = true;
        target.append(data, room);
        return;
    }
    target.append(data, length);
}

struct PipePair {
    int readFd = -1;
    int writeFd = -1;
    bool ok = false;
};

PipePair makePipe() {
    PipePair pair;
    int fds[2] = {-1, -1};
    if (pipe2(fds, O_CLOEXEC) != 0) return pair;
    pair.readFd = fds[0];
    pair.writeFd = fds[1];
    pair.ok = true;
    return pair;
}

}  // namespace

std::string ProcessResult::toJson() const {
    auto root = json::Value::object();
    root->set("started", json::Value::boolean(started));
    root->set("exitCode", json::Value::integer(exitCode));
    root->set("exitedNormally", json::Value::boolean(exitedNormally));
    root->set("timedOut", json::Value::boolean(timedOut));
    root->set("killedBySignal", json::Value::boolean(killedBySignal));
    root->set("terminationSignal", json::Value::integer(terminationSignal));
    root->set("stdoutTruncated", json::Value::boolean(stdoutTruncated));
    root->set("stderrTruncated", json::Value::boolean(stderrTruncated));
    root->set("durationMillis", json::Value::number(static_cast<double>(durationMillis)));
    root->set("stdout", json::Value::string(stdoutText));
    root->set("stderr", json::Value::string(stderrText));
    root->set("errorCode", json::Value::string(arachnid::toString(errorCode)));
    root->set("errorDetail", json::Value::string(errorDetail));
    return root->dump();
}

ProcessResult runProcess(const ProcessRequest& request) {
    const Clock::time_point start = Clock::now();
    ProcessResult result;

    auto failWith = [&](ErrorCode code, std::string detail) {
        result.errorCode = code;
        result.errorDetail = std::move(detail);
        result.durationMillis = elapsedMillis(start);
        return result;
    };

    if (request.executable.empty()) return failWith(ErrorCode::kInvalidArgument, "Executable path is empty.");
    if (request.executable.front() != '/') {
        return failWith(ErrorCode::kInvalidArgument, "Executable path must be absolute: " + request.executable);
    }
    if (request.executable.find('\0') != std::string::npos) {
        return failWith(ErrorCode::kInvalidArgument, "Executable path contains a NUL byte.");
    }
    std::error_code fsError;
    if (!std::filesystem::exists(request.executable, fsError)) {
        return failWith(ErrorCode::kNotAvailable, "Executable does not exist: " + request.executable);
    }

    PipePair outPipe = makePipe();
    if (!outPipe.ok) return failWith(ErrorCode::kInternal, errnoText("pipe2(stdout)", errno));
    PipePair errPipe;
    if (!request.mergeStderrIntoStdout) {
        errPipe = makePipe();
        if (!errPipe.ok) {
            close(outPipe.readFd);
            close(outPipe.writeFd);
            return failWith(ErrorCode::kInternal, errnoText("pipe2(stderr)", errno));
        }
    }

    // Build argv and envp as stable C arrays before forking.
    std::vector<std::string> argvStorage;
    argvStorage.push_back(request.executable);
    for (const auto& argument : request.arguments) argvStorage.push_back(argument);
    std::vector<char*> argv;
    argv.reserve(argvStorage.size() + 1);
    for (auto& argument : argvStorage) argv.push_back(argument.data());
    argv.push_back(nullptr);

    std::vector<std::string> envStorage;
    std::vector<char*> envp;
    if (!request.environment.empty()) {
        envStorage = request.environment;
        for (auto& entry : envStorage) envp.push_back(entry.data());
        envp.push_back(nullptr);
    }

    posix_spawn_file_actions_t actions;
    posix_spawn_file_actions_init(&actions);
    posix_spawn_file_actions_adddup2(&actions, outPipe.writeFd, STDOUT_FILENO);
    if (request.mergeStderrIntoStdout) {
        posix_spawn_file_actions_adddup2(&actions, outPipe.writeFd, STDERR_FILENO);
    } else {
        posix_spawn_file_actions_adddup2(&actions, errPipe.writeFd, STDERR_FILENO);
    }
    posix_spawn_file_actions_addopen(&actions, STDIN_FILENO, "/dev/null", O_RDONLY, 0);
    if (!request.workingDirectory.empty()) {
#if defined(__ANDROID__) && (__ANDROID_API__ < 34)
        // posix_spawn_file_actions_addchdir_np() only exists from Android 14
        // (API 34). Report the limitation instead of ignoring the request, so a
        // caller never believes the child ran somewhere it did not.
        posix_spawn_file_actions_destroy(&actions);
        close(outPipe.readFd);
        close(outPipe.writeFd);
        if (!request.mergeStderrIntoStdout) {
            close(errPipe.readFd);
            close(errPipe.writeFd);
        }
        return failWith(ErrorCode::kUnsupported,
                        "A working-directory override requires Android 14 (API 34) or newer; this device's API "
                        "level does not provide posix_spawn_file_actions_addchdir_np().");
#else
        posix_spawn_file_actions_addchdir_np(&actions, request.workingDirectory.c_str());
#endif
    }

    posix_spawnattr_t attributes;
    posix_spawnattr_init(&attributes);
    posix_spawnattr_setflags(&attributes, POSIX_SPAWN_SETPGROUP);
    posix_spawnattr_setpgroup(&attributes, 0);

    pid_t childPid = -1;
    const int spawnError =
        posix_spawn(&childPid, request.executable.c_str(), &actions, &attributes, argv.data(),
                    request.environment.empty() ? environ : envp.data());
    posix_spawn_file_actions_destroy(&actions);
    posix_spawnattr_destroy(&attributes);

    close(outPipe.writeFd);
    if (!request.mergeStderrIntoStdout) close(errPipe.writeFd);

    if (spawnError != 0) {
        close(outPipe.readFd);
        if (!request.mergeStderrIntoStdout) close(errPipe.readFd);
        // EACCES for an app-writable path is the Android W^X restriction.
        if (spawnError == EACCES) {
            return failWith(ErrorCode::kNotAvailable,
                            "Executing " + request.executable +
                                " was refused with EACCES. Android blocks execve() for files in app-writable "
                                "storage; runtime binaries must be packaged as shared libraries.");
        }
        if (spawnError == ENOEXEC) {
            return failWith(ErrorCode::kUnsupported,
                            "Executable format is not supported by the kernel: " + request.executable);
        }
        return failWith(ErrorCode::kProcessFailure, errnoText("posix_spawn", spawnError));
    }

    result.started = true;

    // Drain stdout/stderr until both close, honouring the timeout.
    const Clock::time_point deadline = start + std::chrono::milliseconds(request.timeoutMillis);
    bool outOpen = true;
    bool errOpen = !request.mergeStderrIntoStdout;
    char buffer[4096];
    while (outOpen || errOpen) {
        if (Clock::now() >= deadline) {
            result.timedOut = true;
            break;
        }
        struct pollfd fds[2];
        int count = 0;
        if (outOpen) {
            fds[count].fd = outPipe.readFd;
            fds[count].events = POLLIN;
            ++count;
        }
        if (errOpen) {
            fds[count].fd = errPipe.readFd;
            fds[count].events = POLLIN;
            ++count;
        }
        const int waitMillis =
            static_cast<int>(std::min<int64_t>(100, std::chrono::duration_cast<std::chrono::milliseconds>(
                                                        deadline - Clock::now()).count() + 1));
        const int ready = poll(fds, static_cast<nfds_t>(count), std::max(1, waitMillis));
        if (ready < 0) {
            if (errno == EINTR) continue;
            result.errorDetail = errnoText("poll", errno);
            result.errorCode = ErrorCode::kInternal;
            break;
        }
        if (ready == 0) continue;
        for (int i = 0; i < count; ++i) {
            if ((fds[i].revents & (POLLIN | POLLHUP | POLLERR)) == 0) continue;
            const bool isStdout = fds[i].fd == outPipe.readFd;
            const ssize_t read = ::read(fds[i].fd, buffer, sizeof(buffer));
            if (read > 0) {
                if (isStdout) {
                    appendBounded(result.stdoutText, buffer, static_cast<size_t>(read), request.maxOutputBytes,
                                  result.stdoutTruncated);
                } else {
                    appendBounded(result.stderrText, buffer, static_cast<size_t>(read), request.maxOutputBytes,
                                  result.stderrTruncated);
                }
                continue;
            }
            if (read == 0) {
                if (isStdout) {
                    outOpen = false;
                } else {
                    errOpen = false;
                }
                continue;
            }
            if (errno == EINTR || errno == EAGAIN) continue;
            if (isStdout) {
                outOpen = false;
            } else {
                errOpen = false;
            }
        }
    }

    if (result.timedOut) {
        // Terminate the whole process group so children cannot outlive the call.
        kill(-childPid, SIGKILL);
        kill(childPid, SIGKILL);
    }

    // Reap the child; never leave a zombie behind.
    int status = 0;
    const Clock::time_point reapDeadline = Clock::now() + std::chrono::seconds(5);
    while (true) {
        const pid_t waited = waitpid(childPid, &status, WNOHANG);
        if (waited == childPid) break;
        if (waited < 0 && errno != EINTR) {
            result.errorCode = ErrorCode::kProcessFailure;
            result.errorDetail = errnoText("waitpid", errno);
            break;
        }
        if (Clock::now() >= reapDeadline) {
            result.errorCode = ErrorCode::kProcessFailure;
            result.errorDetail = "Child process did not terminate within the reap window.";
            break;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    close(outPipe.readFd);
    if (!request.mergeStderrIntoStdout) close(errPipe.readFd);

    if (WIFEXITED(status)) {
        result.exitedNormally = true;
        result.exitCode = WEXITSTATUS(status);
    } else if (WIFSIGNALED(status)) {
        result.killedBySignal = true;
        result.terminationSignal = WTERMSIG(status);
        result.exitCode = 128 + WTERMSIG(status);
    } else if (result.errorCode == ErrorCode::kOk && !result.timedOut) {
        result.errorCode = ErrorCode::kProcessFailure;
        result.errorDetail = "Child process ended without an exit status.";
    }
    if (result.errorCode == ErrorCode::kOk && result.timedOut) {
        result.errorCode = ErrorCode::kTimeout;
    }
    result.durationMillis = elapsedMillis(start);
    return result;
}

std::string ExecCapability::toJson() const {
    auto root = json::Value::object();
    root->set("executableExists", json::Value::boolean(executableExists));
    root->set("executablePermission", json::Value::boolean(executablePermission));
    root->set("spawned", json::Value::boolean(spawned));
    root->set("executed", json::Value::boolean(executed));
    root->set("detail", json::Value::string(detail));
    return root->dump();
}

ExecCapability probeExecCapability(const std::string& directory, bool directoryIsAppWritable) {
    ExecCapability capability;
    std::error_code fsError;
    if (directory.empty() || !std::filesystem::is_directory(directory, fsError)) {
        capability.detail = "Directory does not exist: " + directory;
        return capability;
    }
    // Probe script: a shell script is enough to distinguish "kernel refused
    // execve" from "file was not executable".
    const std::string probePath = directory + "/.arachnid-exec-probe.sh";
    {
        std::FILE* file = std::fopen(probePath.c_str(), "wb");
        if (file == nullptr) {
            capability.detail = std::string("Cannot create the probe file: ") + std::strerror(errno);
            return capability;
        }
        const char* script = "#!/system/bin/sh\necho arachnid-exec-probe-ok\n";
        std::fwrite(script, 1, std::strlen(script), file);
        std::fclose(file);
    }
    {
        struct stat info {};
        if (stat(probePath.c_str(), &info) == 0) {
            capability.executableExists = true;
            capability.executablePermission = (info.st_mode & S_IXUSR) != 0;
        }
    }
    ProcessRequest request;
    request.executable = probePath;
    request.timeoutMillis = 5000;
    request.maxOutputBytes = 4096;
    const ProcessResult result = runProcess(request);
    capability.spawned = result.started;
    capability.executed = result.started && result.exitedNormally && result.exitCode == 0 &&
                          result.stdoutText.find("arachnid-exec-probe-ok") != std::string::npos;
    if (capability.executed) {
        capability.detail = "Executing a helper from this directory succeeded.";
    } else if (directoryIsAppWritable) {
        capability.detail =
            "Executing a helper from app-writable storage was refused or failed (" +
            std::string(arachnid::toString(result.errorCode)) + "): " + result.errorDetail +
            " Android requires runtime binaries to be packaged in the APK native library directory.";
    } else {
        capability.detail = "Probe failed (" + std::string(arachnid::toString(result.errorCode)) +
                            "): " + result.errorDetail;
    }
    std::error_code cleanupError;
    std::filesystem::remove(probePath, cleanupError);
    return capability;
}

}  // namespace arachnid::process
