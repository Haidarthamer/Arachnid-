#include "arachnid/common/status.hpp"

namespace arachnid {

const char* toString(ErrorCode code) {
    switch (code) {
        case ErrorCode::kOk: return "OK";
        case ErrorCode::kInvalidArgument: return "INVALID_ARGUMENT";
        case ErrorCode::kTruncated: return "TRUNCATED";
        case ErrorCode::kBadMagic: return "BAD_MAGIC";
        case ErrorCode::kUnsupported: return "UNSUPPORTED";
        case ErrorCode::kOutOfBounds: return "OUT_OF_BOUNDS";
        case ErrorCode::kIoError: return "IO_ERROR";
        case ErrorCode::kIntegrityFailure: return "INTEGRITY_FAILURE";
        case ErrorCode::kUnsafePath: return "UNSAFE_PATH";
        case ErrorCode::kLimitExceeded: return "LIMIT_EXCEEDED";
        case ErrorCode::kTimeout: return "TIMEOUT";
        case ErrorCode::kProcessFailure: return "PROCESS_FAILURE";
        case ErrorCode::kNotAvailable: return "NOT_AVAILABLE";
        case ErrorCode::kInternal: return "INTERNAL";
    }
    return "INTERNAL";
}

}  // namespace arachnid
