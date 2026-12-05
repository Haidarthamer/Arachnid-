// PROJECT ARACHNID - Vulkan capability probing.
//
// The probe is read-only: it creates a Vulkan instance, enumerates physical
// devices and their capabilities, and tears everything down. It never creates a
// device, swapchain, or surface, so it is safe to run from the diagnostics
// screen before any game is launched.
#pragma once

#include <cstdint>
#include <string>

namespace arachnid::gpu {

struct GpuInfo {
    bool vulkanAvailable = false;
    std::string errorDetail;
    uint32_t instanceApiVersion = 0;
    std::string instanceApiVersionText;
    std::string loaderVersionText;
    int physicalDeviceCount = 0;
    std::string deviceName;
    std::string deviceTypeName;
    uint32_t vendorId = 0;
    std::string vendorName;
    uint32_t deviceId = 0;
    uint32_t deviceApiVersion = 0;
    std::string deviceApiVersionText;
    uint32_t driverVersion = 0;
    std::string driverVersionText;
    uint32_t queueFamilyCount = 0;
    bool hasGraphicsQueue = false;
    bool hasComputeQueue = false;
    bool hasTransferQueue = false;
    uint64_t deviceLocalMemoryBytes = 0;
    uint64_t totalMemoryHeapBytes = 0;
    bool supportsSamplerAnisotropy = false;
    bool supportsFillModeNonSolid = false;
    bool supportsLargePoints = false;
    bool supportsDualSourceBlend = false;
    bool supportsIndependentBlend = false;
    bool supportsDepthClamp = false;
    uint32_t maxImageDimension2D = 0;
    uint32_t maxFramebufferWidth = 0;
    uint32_t maxFramebufferHeight = 0;
    uint32_t maxVertexInputAttributes = 0;
    uint32_t apiVersionConstrained = 0;
    int extensionCount = 0;
    // Extensions that matter for a D3D9/D3D11 translation layer.
    bool hasSwapchain = false;
    bool hasMaintenance1 = false;
    bool hasMaintenance3 = false;
    bool hasMemoryBudget = false;
    bool hasExternalMemoryFd = false;
    bool hasTimelineSemaphore = false;
    bool hasDescriptorIndexing = false;
    bool hasDrawIndirectCount = false;
    bool hasPipelineCreationCacheControl = false;
    bool hasRobustness2 = false;
    bool hasTransformFeedback = false;
    bool hasGeometryShader = false;
    std::string driverIdName;
    std::string driverInfo;
    std::string conformanceVersion;
    std::string androidHardwareBufferSupport;

    [[nodiscard]] std::string toJson() const;
};

// Probes the platform Vulkan loader. Called from JNI and from the diagnostics
// path; never throws.
GpuInfo probeVulkan();

}  // namespace arachnid::gpu
