#include "arachnid/device/proc_parsing.hpp"

#include <cstdlib>
#include <sstream>

namespace arachnid::device {
namespace {

std::vector<std::string> splitWords(std::string_view text, char separator) {
    std::vector<std::string> words;
    size_t start = 0;
    while (start <= text.size()) {
        const size_t position = text.find(separator, start);
        const size_t end = position == std::string_view::npos ? text.size() : position;
        if (end > start) words.emplace_back(text.substr(start, end - start));
        if (position == std::string_view::npos) break;
        start = position + 1;
    }
    return words;
}

std::string trim(std::string_view text) {
    size_t begin = 0;
    size_t end = text.size();
    while (begin < end && (text[begin] == ' ' || text[begin] == '\t' || text[begin] == '\r' || text[begin] == '\n')) {
        ++begin;
    }
    while (end > begin && (text[end - 1] == ' ' || text[end - 1] == '\t' || text[end - 1] == '\r' ||
                           text[end - 1] == '\n')) {
        --end;
    }
    return std::string(text.substr(begin, end - begin));
}

}  // namespace

CpuInfo parseProcCpuInfo(std::string_view text) {
    CpuInfo info;
    std::stringstream stream{std::string(text)};
    std::string line;
    int processorEntries = 0;
    while (std::getline(stream, line)) {
        const size_t colon = line.find(':');
        if (colon == std::string::npos) continue;
        const std::string key = trim(std::string_view(line).substr(0, colon));
        const std::string value = trim(std::string_view(line).substr(colon + 1));
        if (value.empty()) continue;
        if (key == "processor") {
            ++processorEntries;
        } else if ((key == "Features" || key == "features") && info.features.empty()) {
            // Kernels repeat the feature list per CPU; keep the first complete one.
            info.features = splitWords(value, ' ');
        } else if (key == "CPU implementer" && info.implementer.empty()) {
            info.implementer = value;
        } else if (key == "CPU architecture") {
            info.architecture = value;
        } else if (key == "Hardware") {
            info.modelName = value;
        } else if (key == "model name" && info.modelName.empty()) {
            info.modelName = value;
        } else if (key == "CPU part") {
            info.partNumber = value;
        }
    }
    info.logicalProcessorCount = processorEntries;
    return info;
}

MemoryInfo parseProcMemInfo(std::string_view text) {
    MemoryInfo info;
    std::stringstream stream{std::string(text)};
    std::string line;
    while (std::getline(stream, line)) {
        const size_t colon = line.find(':');
        if (colon == std::string::npos) continue;
        const std::string key = trim(std::string_view(line).substr(0, colon));
        std::string rest = trim(std::string_view(line).substr(colon + 1));
        if (rest.size() > 3 && rest.compare(rest.size() - 3, 3, " kB") == 0) {
            rest.resize(rest.size() - 3);
        }
        const uint64_t value = std::strtoull(rest.c_str(), nullptr, 10);
        if (key == "MemTotal") {
            info.totalKb = value;
        } else if (key == "MemAvailable") {
            info.availableKb = value;
        } else if (key == "MemFree") {
            info.freeKb = value;
        } else if (key == "SwapTotal") {
            info.swapTotalKb = value;
        } else if (key == "SwapFree") {
            info.swapFreeKb = value;
        }
    }
    if (info.availableKb == 0) info.availableKb = info.freeKb;  // Kernels older than 3.14.
    return info;
}

Expected<double> parseThermalMillidegrees(std::string_view text) {
    const std::string value = trim(text);
    if (value.empty()) return makeError(ErrorCode::kInvalidArgument, "Thermal reading is empty.");
    char* end = nullptr;
    const long long millidegrees = std::strtoll(value.c_str(), &end, 10);
    if (end == nullptr || *end != '\0') {
        return makeError(ErrorCode::kInvalidArgument, "Thermal reading is not an integer: " + value);
    }
    const double celsius = static_cast<double>(millidegrees) / 1000.0;
    if (celsius < -100.0 || celsius > 200.0) {
        return makeError(ErrorCode::kOutOfBounds, "Thermal reading is outside a plausible range: " + value);
    }
    return celsius;
}

ThermalZone parseThermalZone(std::string_view type, std::string_view tempMillidegrees) {
    ThermalZone zone;
    zone.type = trim(type);
    const auto parsed = parseThermalMillidegrees(tempMillidegrees);
    if (parsed) {
        zone.valid = true;
        zone.celsius = *parsed;
    }
    return zone;
}

}  // namespace arachnid::device
