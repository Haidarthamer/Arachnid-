#include "arachnid/device/device_info.hpp"

#include <sys/statvfs.h>
#include <sys/utsname.h>
#include <unistd.h>

#include <cerrno>
#include <cstring>
#include <dirent.h>
#include <fstream>
#include <sstream>
#include <vector>

#include "arachnid/device/proc_parsing.hpp"
#include "arachnid/json/json.hpp"

#if defined(__ANDROID__)
#include <android/api-level.h>
#include <sys/system_properties.h>
#endif

namespace arachnid::device {
namespace {

std::string readFile(const std::string& path, size_t limit = 256 * 1024) {
    std::ifstream stream(path, std::ios::binary);
    if (!stream) return {};
    std::string content;
    content.resize(limit);
    stream.read(content.data(), static_cast<std::streamsize>(limit));
    content.resize(static_cast<size_t>(stream.gcount()));
    return content;
}

[[maybe_unused]] std::string systemProperty(const char* name) {
#if defined(__ANDROID__)
    char value[PROP_VALUE_MAX] = {0};
    const int length = __system_property_get(name, value);
    if (length <= 0) return {};
    return std::string(value, static_cast<size_t>(length));
#else
    (void)name;
    return {};
#endif
}

StorageInfo storageAt(const std::string& path) {
    StorageInfo info;
    info.path = path;
    if (path.empty()) return info;
    struct statvfs stats {};
    if (statvfs(path.c_str(), &stats) != 0) return info;
    info.available = true;
    info.totalBytes = static_cast<uint64_t>(stats.f_frsize) * static_cast<uint64_t>(stats.f_blocks);
    info.freeBytes = static_cast<uint64_t>(stats.f_frsize) * static_cast<uint64_t>(stats.f_bavail);
    return info;
}

std::vector<ThermalZone> readThermalZones() {
    std::vector<ThermalZone> zones;
    DIR* directory = opendir("/sys/class/thermal");
    if (directory == nullptr) return zones;
    while (struct dirent* entry = readdir(directory)) {
        const std::string name(entry->d_name);
        if (name.rfind("thermal_zone", 0) != 0) continue;
        const std::string base = "/sys/class/thermal/" + name;
        const std::string type = readFile(base + "/type", 256);
        const std::string temperature = readFile(base + "/temp", 256);
        ThermalZone zone = parseThermalZone(type, temperature);
        if (zone.valid) zones.push_back(std::move(zone));
        if (zones.size() >= 32) break;
    }
    closedir(directory);
    return zones;
}

std::string abiName() {
#if defined(__aarch64__)
    return "arm64-v8a";
#elif defined(__arm__)
    return "armeabi-v7a";
#elif defined(__x86_64__)
    return "x86_64";
#elif defined(__i386__)
    return "x86";
#else
    return "unknown";
#endif
}

}  // namespace

std::string collectDeviceSnapshotJson(const std::string& storageDirectory,
                                     const std::string& externalStorageDirectory) {
    auto root = json::Value::object();

    struct utsname systemInfo {};
    if (uname(&systemInfo) == 0) {
        root->set("kernelSysname", json::Value::string(systemInfo.sysname));
        root->set("kernelRelease", json::Value::string(systemInfo.release));
        root->set("kernelVersion", json::Value::string(systemInfo.version));
        root->set("kernelMachine", json::Value::string(systemInfo.machine));
    } else {
        root->set("kernelSysname", json::Value::string(""));
        root->set("kernelRelease", json::Value::string(""));
        root->set("kernelVersion", json::Value::string(""));
        root->set("kernelMachine", json::Value::string(""));
    }

#if defined(__ANDROID__)
    root->set("androidApiLevel", json::Value::integer(android_get_device_api_level()));
    root->set("androidRelease", json::Value::string(systemProperty("ro.build.version.release")));
    root->set("androidSdk", json::Value::string(systemProperty("ro.build.version.sdk")));
    root->set("deviceManufacturer", json::Value::string(systemProperty("ro.product.manufacturer")));
    root->set("deviceModel", json::Value::string(systemProperty("ro.product.model")));
    root->set("deviceSoc", json::Value::string(systemProperty("ro.soc.model")));
    root->set("buildFingerprint", json::Value::string(systemProperty("ro.build.fingerprint")));
    root->set("securityPatch", json::Value::string(systemProperty("ro.build.version.security_patch")));
#else
    root->set("androidApiLevel", json::Value::integer(0));
    root->set("androidRelease", json::Value::string(""));
    root->set("androidSdk", json::Value::string(""));
    root->set("deviceManufacturer", json::Value::string(""));
    root->set("deviceModel", json::Value::string(""));
    root->set("deviceSoc", json::Value::string(""));
    root->set("buildFingerprint", json::Value::string(""));
    root->set("securityPatch", json::Value::string(""));
#endif

    root->set("nativeAbi", json::Value::string(abiName()));
    root->set("pointerWidth", json::Value::integer(static_cast<int64_t>(sizeof(void*) * 8)));
    root->set("pageSizeBytes", json::Value::integer(static_cast<int64_t>(sysconf(_SC_PAGESIZE))));
    root->set("configuredProcessors", json::Value::integer(static_cast<int64_t>(sysconf(_SC_NPROCESSORS_CONF))));
    root->set("onlineProcessors", json::Value::integer(static_cast<int64_t>(sysconf(_SC_NPROCESSORS_ONLN))));

    const CpuInfo cpu = parseProcCpuInfo(readFile("/proc/cpuinfo"));
    auto cpuObject = json::Value::object();
    cpuObject->set("logicalProcessors", json::Value::integer(cpu.logicalProcessorCount));
    cpuObject->set("implementer", json::Value::string(cpu.implementer));
    cpuObject->set("partNumber", json::Value::string(cpu.partNumber));
    cpuObject->set("architecture", json::Value::string(cpu.architecture));
    cpuObject->set("modelName", json::Value::string(cpu.modelName));
    auto featureArray = json::Value::array();
    for (const auto& feature : cpu.features) featureArray->push(json::Value::string(feature));
    cpuObject->set("features", featureArray);
    root->set("cpu", cpuObject);

    const MemoryInfo memory = parseProcMemInfo(readFile("/proc/meminfo"));
    auto memoryObject = json::Value::object();
    memoryObject->set("totalKb", json::Value::number(static_cast<double>(memory.totalKb)));
    memoryObject->set("availableKb", json::Value::number(static_cast<double>(memory.availableKb)));
    memoryObject->set("freeKb", json::Value::number(static_cast<double>(memory.freeKb)));
    memoryObject->set("swapTotalKb", json::Value::number(static_cast<double>(memory.swapTotalKb)));
    memoryObject->set("availableFraction", json::Value::number(memory.availableFraction()));
    root->set("memory", memoryObject);

    auto storageObject = json::Value::object();
    const StorageInfo internal = storageAt(storageDirectory);
    const StorageInfo external = storageAt(externalStorageDirectory);
    storageObject->set("internalTotalBytes", json::Value::number(static_cast<double>(internal.totalBytes)));
    storageObject->set("internalFreeBytes", json::Value::number(static_cast<double>(internal.freeBytes)));
    storageObject->set("externalTotalBytes", json::Value::number(static_cast<double>(external.totalBytes)));
    storageObject->set("externalFreeBytes", json::Value::number(static_cast<double>(external.freeBytes)));
    root->set("storage", storageObject);

    auto thermalArray = json::Value::array();
    for (const auto& zone : readThermalZones()) {
        auto item = json::Value::object();
        item->set("type", json::Value::string(zone.type));
        item->set("celsius", json::Value::number(zone.celsius));
        thermalArray->push(item);
    }
    root->set("thermalZones", thermalArray);

    return root->dump();
}

}  // namespace arachnid::device
