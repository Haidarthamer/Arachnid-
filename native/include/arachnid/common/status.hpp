// PROJECT ARACHNID - shared error handling primitives.
// Original implementation, MIT licensed (see THIRD-PARTY-LICENSES.md).
#pragma once

#include <optional>
#include <string>
#include <utility>

namespace arachnid {

// Machine readable error codes are stable strings so they can cross the JNI
// boundary, be logged, and be asserted on in tests.
enum class ErrorCode {
    kOk,
    kInvalidArgument,
    kTruncated,
    kBadMagic,
    kUnsupported,
    kOutOfBounds,
    kIoError,
    kIntegrityFailure,
    kUnsafePath,
    kLimitExceeded,
    kTimeout,
    kProcessFailure,
    kNotAvailable,
    kInternal,
};

const char* toString(ErrorCode code);

struct Error {
    ErrorCode code = ErrorCode::kInternal;
    std::string detail;
};

inline Error makeError(ErrorCode code, std::string detail) {
    return Error{code, std::move(detail)};
}

// Minimal Expected<T> replacement so the code base builds with C++20 only and
// does not depend on std::expected availability in the Android NDK toolchain.
template <typename T>
class Expected {
  public:
    Expected(T value) : value_(std::move(value)) {}
    Expected(Error error) : error_(std::move(error)) {}

    [[nodiscard]] bool hasValue() const { return value_.has_value(); }
    explicit operator bool() const { return hasValue(); }

    [[nodiscard]] const T& operator*() const { return *value_; }
    [[nodiscard]] T& operator*() { return *value_; }
    [[nodiscard]] const T* operator->() const { return &*value_; }
    [[nodiscard]] T* operator->() { return &*value_; }

    [[nodiscard]] const Error& error() const {
        static const Error kNone{ErrorCode::kOk, ""};
        return error_ ? *error_ : kNone;
    }

  private:
    std::optional<T> value_;
    std::optional<Error> error_;
};

using Status = Expected<bool>;

inline Status okStatus() { return Status(true); }
inline Status fail(ErrorCode code, std::string detail) { return Status(makeError(code, std::move(detail))); }

}  // namespace arachnid
