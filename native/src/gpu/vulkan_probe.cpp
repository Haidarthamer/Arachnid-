#include "arachnid/gpu/vulkan_probe.hpp"

#include <algorithm>
#include <cstring>
#include <vector>

#include "arachnid/json/json.hpp"

#if defined(__ANDROID__) || defined(ARACHNID_ENABLE_VULKAN)
#include <vulkan/vulkan.h>
#endif

namespace arachnid::gpu {
namespace {

#if defined(__ANDROID__) || defined(ARACHNID_ENABLE_VULKAN)

std::string versionText(uint32_t version) {
    return std::to_string(VK_VERSION_MAJOR(version)) + "." + std::to_string(VK_VERSION_MINOR(version)) + "." +
           std::to_string(VK_VERSION_PATCH(version));
}

std::string driverVersionText(uint32_t vendorId, uint32_t driverVersion) {
    // NVIDIA encodes its driver version differently from every other vendor.
    if (vendorId == 0x10DE) {
        const uint32_t major = (driverVersion >> 22) & 0x3FF;
        const uint32_t minor = (driverVersion >> 14) & 0xFF;
        const uint32_t secondary = (driverVersion >> 6) & 0xFF;
        const uint32_t tertiary = driverVersion & 0x3F;
        return std::to_string(major) + "." + std::to_string(minor) + "." + std::to_string(secondary) + "." +
               std::to_string(tertiary);
    }
    return std::to_string(VK_VERSION_MAJOR(driverVersion)) + "." + std::to_string(VK_VERSION_MINOR(driverVersion)) +
           "." + std::to_string(VK_VERSION_PATCH(driverVersion));
}

std::string deviceTypeName(VkPhysicalDeviceType type) {
    switch (type) {
        case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: return "Integrated GPU";
        case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: return "Discrete GPU";
        case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: return "Virtual GPU";
        case VK_PHYSICAL_DEVICE_TYPE_CPU: return "CPU (software)";
        default: return "Other";
    }
}

std::string vendorName(uint32_t vendorId) {
    switch (vendorId) {
        case 0x5143: return "Qualcomm";
        case 0x13B5: return "Arm";
        case 0x10DE: return "NVIDIA";
        case 0x1002: return "AMD";
        case 0x8086: return "Intel";
        case 0x1010: return "Imagination Technologies";
        default: return "Unknown vendor";
    }
}

bool hasExtension(const std::vector<VkExtensionProperties>& extensions, const char* name) {
    for (const auto& extension : extensions) {
        if (std::strcmp(extension.extensionName, name) == 0) return true;
    }
    return false;
}

#endif  // Vulkan toolchain available

}  // namespace

std::string GpuInfo::toJson() const {
    auto root = json::Value::object();
    root->set("vulkanAvailable", json::Value::boolean(vulkanAvailable));
    root->set("errorDetail", json::Value::string(errorDetail));
    root->set("instanceApiVersion", json::Value::string(instanceApiVersionText));
    root->set("loaderVersion", json::Value::string(loaderVersionText));
    root->set("physicalDeviceCount", json::Value::integer(physicalDeviceCount));
    root->set("deviceName", json::Value::string(deviceName));
    root->set("deviceType", json::Value::string(deviceTypeName));
    root->set("vendorId", json::Value::integer(static_cast<int64_t>(vendorId)));
    root->set("vendorName", json::Value::string(vendorName));
    root->set("deviceId", json::Value::integer(static_cast<int64_t>(deviceId)));
    root->set("deviceApiVersion", json::Value::string(deviceApiVersionText));
    root->set("driverVersion", json::Value::string(driverVersionText));
    root->set("driverId", json::Value::string(driverIdName));
    root->set("driverInfo", json::Value::string(driverInfo));
    root->set("conformanceVersion", json::Value::string(conformanceVersion));
    root->set("queueFamilyCount", json::Value::integer(queueFamilyCount));
    root->set("hasGraphicsQueue", json::Value::boolean(hasGraphicsQueue));
    root->set("hasComputeQueue", json::Value::boolean(hasComputeQueue));
    root->set("hasTransferQueue", json::Value::boolean(hasTransferQueue));
    root->set("deviceLocalMemoryBytes", json::Value::number(static_cast<double>(deviceLocalMemoryBytes)));
    root->set("totalMemoryHeapBytes", json::Value::number(static_cast<double>(totalMemoryHeapBytes)));
    root->set("extensionCount", json::Value::integer(extensionCount));
    root->set("supportsSamplerAnisotropy", json::Value::boolean(supportsSamplerAnisotropy));
    root->set("supportsFillModeNonSolid", json::Value::boolean(supportsFillModeNonSolid));
    root->set("supportsLargePoints", json::Value::boolean(supportsLargePoints));
    root->set("supportsDualSourceBlend", json::Value::boolean(supportsDualSourceBlend));
    root->set("supportsIndependentBlend", json::Value::boolean(supportsIndependentBlend));
    root->set("supportsDepthClamp", json::Value::boolean(supportsDepthClamp));
    root->set("maxImageDimension2D", json::Value::integer(maxImageDimension2D));
    root->set("maxFramebufferWidth", json::Value::integer(maxFramebufferWidth));
    root->set("maxFramebufferHeight", json::Value::integer(maxFramebufferHeight));
    root->set("maxVertexInputAttributes", json::Value::integer(maxVertexInputAttributes));
    root->set("hasSwapchain", json::Value::boolean(hasSwapchain));
    root->set("hasMaintenance1", json::Value::boolean(hasMaintenance1));
    root->set("hasMaintenance3", json::Value::boolean(hasMaintenance3));
    root->set("hasMemoryBudget", json::Value::boolean(hasMemoryBudget));
    root->set("hasExternalMemoryFd", json::Value::boolean(hasExternalMemoryFd));
    root->set("hasTimelineSemaphore", json::Value::boolean(hasTimelineSemaphore));
    root->set("hasDescriptorIndexing", json::Value::boolean(hasDescriptorIndexing));
    root->set("hasDrawIndirectCount", json::Value::boolean(hasDrawIndirectCount));
    root->set("hasPipelineCreationCacheControl", json::Value::boolean(hasPipelineCreationCacheControl));
    root->set("hasRobustness2", json::Value::boolean(hasRobustness2));
    root->set("hasTransformFeedback", json::Value::boolean(hasTransformFeedback));
    root->set("hasGeometryShader", json::Value::boolean(hasGeometryShader));
    root->set("androidHardwareBufferSupport", json::Value::string(androidHardwareBufferSupport));
    return root->dump();
}

#if defined(__ANDROID__) || defined(ARACHNID_ENABLE_VULKAN)

GpuInfo probeVulkan() {
    GpuInfo info;
    uint32_t loaderVersion = 0;
    if (vkEnumerateInstanceVersion(&loaderVersion) == VK_SUCCESS) {
        info.loaderVersionText = versionText(loaderVersion);
    }

    VkApplicationInfo application{};
    application.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    application.pApplicationName = "Arachnid";
    application.applicationVersion = VK_MAKE_VERSION(0, 1, 0);
    application.pEngineName = "Arachnid Runtime";
    application.engineVersion = VK_MAKE_VERSION(0, 1, 0);
    application.apiVersion = VK_API_VERSION_1_1;

    VkInstanceCreateInfo createInfo{};
    createInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    createInfo.pApplicationInfo = &application;

    VkInstance instance = VK_NULL_HANDLE;
    const VkResult instanceResult = vkCreateInstance(&createInfo, nullptr, &instance);
    if (instanceResult != VK_SUCCESS) {
        info.errorDetail = std::string("vkCreateInstance failed with result ") + std::to_string(instanceResult) +
                           " ("
                           "the platform loader is present but no usable driver was found).";
        return info;
    }

    uint32_t instanceVersion = VK_API_VERSION_1_0;
    if (vkEnumerateInstanceVersion != nullptr) vkEnumerateInstanceVersion(&instanceVersion);
    info.instanceApiVersion = instanceVersion;
    info.instanceApiVersionText = versionText(instanceVersion);

    uint32_t deviceCount = 0;
    if (vkEnumeratePhysicalDevices(instance, &deviceCount, nullptr) != VK_SUCCESS || deviceCount == 0) {
        info.errorDetail = "Vulkan instance created but no physical device was reported.";
        vkDestroyInstance(instance, nullptr);
        return info;
    }
    std::vector<VkPhysicalDevice> devices(deviceCount);
    if (vkEnumeratePhysicalDevices(instance, &deviceCount, devices.data()) != VK_SUCCESS) {
        info.errorDetail = "vkEnumeratePhysicalDevices failed on the second call.";
        vkDestroyInstance(instance, nullptr);
        return info;
    }
    info.physicalDeviceCount = static_cast<int>(devices.size());

    const VkPhysicalDevice device = devices.front();
    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(device, &properties);
    info.deviceName = properties.deviceName;
    info.deviceTypeName = deviceTypeName(properties.deviceType);
    info.vendorId = properties.vendorID;
    info.vendorName = vendorName(properties.vendorID);
    info.deviceId = properties.deviceID;
    info.deviceApiVersion = properties.apiVersion;
    info.deviceApiVersionText = versionText(properties.apiVersion);
    info.driverVersion = properties.driverVersion;
    info.driverVersionText = driverVersionText(properties.vendorID, properties.driverVersion);
    info.driverIdName = std::string("driverID ") + std::to_string(static_cast<int>(properties.driverID));
    info.maxImageDimension2D = properties.limits.maxImageDimension2D;
    info.maxFramebufferWidth = properties.limits.maxFramebufferWidth;
    info.maxFramebufferHeight = properties.limits.maxFramebufferHeight;
    info.maxVertexInputAttributes = properties.limits.maxVertexInputAttributes;

    VkPhysicalDeviceFeatures features{};
    vkGetPhysicalDeviceFeatures(device, &features);
    info.supportsSamplerAnisotropy = features.samplerAnisotropy == VK_TRUE;
    info.supportsFillModeNonSolid = features.fillModeNonSolid == VK_TRUE;
    info.supportsLargePoints = features.largePoints == VK_TRUE;
    info.supportsDualSourceBlend = features.dualSrcBlend == VK_TRUE;
    info.supportsIndependentBlend = features.independentBlend == VK_TRUE;
    info.supportsDepthClamp = features.depthClamp == VK_TRUE;
    info.hasGeometryShader = features.geometryShader == VK_TRUE;

    uint32_t queueFamilyCount = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(device, &queueFamilyCount, nullptr);
    std::vector<VkQueueFamilyProperties> queueFamilies(queueFamilyCount);
    if (queueFamilyCount > 0) vkGetPhysicalDeviceQueueFamilyProperties(device, &queueFamilyCount, queueFamilies.data());
    info.queueFamilyCount = queueFamilyCount;
    for (const auto& family : queueFamilies) {
        if ((family.queueFlags & VK_QUEUE_GRAPHICS_BIT) != 0) info.hasGraphicsQueue = true;
        if ((family.queueFlags & VK_QUEUE_COMPUTE_BIT) != 0) info.hasComputeQueue = true;
        if ((family.queueFlags & VK_QUEUE_TRANSFER_BIT) != 0) info.hasTransferQueue = true;
    }

    VkPhysicalDeviceMemoryProperties memory{};
    vkGetPhysicalDeviceMemoryProperties(device, &memory);
    for (uint32_t i = 0; i < memory.memoryHeapCount; ++i) {
        info.totalMemoryHeapBytes += memory.memoryHeaps[i].size;
        if ((memory.memoryHeaps[i].flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) {
            info.deviceLocalMemoryBytes += memory.memoryHeaps[i].size;
        }
    }

    uint32_t extensionCount = 0;
    std::vector<VkExtensionProperties> extensions;
    if (vkEnumerateDeviceExtensionProperties(device, nullptr, &extensionCount, nullptr) == VK_SUCCESS &&
        extensionCount > 0) {
        extensions.resize(extensionCount);
        if (vkEnumerateDeviceExtensionProperties(device, nullptr, &extensionCount, extensions.data()) !=
            VK_SUCCESS) {
            extensions.clear();
        }
    }
    info.extensionCount = static_cast<int>(extensions.size());
    info.hasSwapchain = hasExtension(extensions, VK_KHR_SWAPCHAIN_EXTENSION_NAME);
    info.hasMaintenance1 = hasExtension(extensions, VK_KHR_MAINTENANCE_1_EXTENSION_NAME);
    info.hasMaintenance3 = hasExtension(extensions, VK_KHR_MAINTENANCE_3_EXTENSION_NAME);
    info.hasMemoryBudget = hasExtension(extensions, "VK_EXT_memory_budget");
    info.hasExternalMemoryFd = hasExtension(extensions, "VK_KHR_external_memory_fd");
    info.hasTimelineSemaphore = hasExtension(extensions, "VK_KHR_timeline_semaphore");
    info.hasDescriptorIndexing = hasExtension(extensions, "VK_EXT_descriptor_indexing");
    info.hasDrawIndirectCount = hasExtension(extensions, "VK_KHR_draw_indirect_count");
    info.hasPipelineCreationCacheControl = hasExtension(extensions, "VK_EXT_pipeline_creation_cache_control");
    info.hasRobustness2 = hasExtension(extensions, "VK_EXT_robustness2");
    info.hasTransformFeedback = hasExtension(extensions, "VK_EXT_transform_feedback");
    info.androidHardwareBufferSupport = hasExtension(extensions, "VK_ANDROID_external_memory_android_hardware_buffer")
                                            ? "supported"
                                            : "not advertised";

    VkPhysicalDeviceDriverProperties driverProperties{};
    driverProperties.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES;
    VkPhysicalDeviceProperties2 properties2{};
    properties2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
    properties2.pNext = &driverProperties;
    // vkGetPhysicalDeviceProperties2 requires Vulkan 1.1; the Android loader
    // provides it. Query defensively in case a minimal loader is present.
    auto getProperties2 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(
        vkGetInstanceProcAddr(instance, "vkGetPhysicalDeviceProperties2"));
    if (getProperties2 != nullptr && info.instanceApiVersion >= VK_API_VERSION_1_1) {
        getProperties2(device, &properties2);
        info.driverInfo = driverProperties.driverInfo;
        info.conformanceVersion = std::to_string(driverProperties.conformanceVersion.major) + "." +
                                  std::to_string(driverProperties.conformanceVersion.minor) + "." +
                                  std::to_string(driverProperties.conformanceVersion.subpatch);
    }

    vkDestroyInstance(instance, nullptr);
    info.vulkanAvailable = true;
    return info;
}

#else

GpuInfo probeVulkan() {
    GpuInfo info;
    info.errorDetail = "Vulkan probing is only available in the Android build of the native library.";
    return info;
}

#endif

}  // namespace arachnid::gpu
