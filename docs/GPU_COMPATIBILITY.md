# GPU compatibility

## What is measured

`native/src/gpu/vulkan_probe.cpp` creates a Vulkan instance, enumerates physical
devices, and reports:

* instance API version and loader version;
* device name, type, vendor id, device id, device API version;
* driver id, driver info string, and conformance version (via
  `VkPhysicalDeviceDriverProperties`);
* queue families with graphics/compute/transfer bits;
* memory heaps, including device-local total;
* feature bits relevant to translation layers: `samplerAnisotropy`,
  `fillModeNonSolid`, `largePoints`, `dualSrcBlend`, `independentBlend`,
  `depthClamp`, `geometryShader`;
* limits: `maxImageDimension2D`, framebuffer width/height, vertex attributes;
* extensions that matter for D3D translation: `VK_KHR_swapchain`,
  `VK_KHR_maintenance1/3`, `VK_EXT_memory_budget`, `VK_KHR_external_memory_fd`,
  `VK_KHR_timeline_semaphore`, `VK_EXT_descriptor_indexing`,
  `VK_KHR_draw_indirect_count`, `VK_EXT_pipeline_creation_cache_control`,
  `VK_EXT_robustness2`, `VK_EXT_transform_feedback`,
  `VK_ANDROID_external_memory_android_hardware_buffer`.

The probe never creates a `VkDevice`, swapchain, or surface, so it is safe to run
at startup and cannot disturb a running game.

## D3D9 readiness heuristic

`VulkanSnapshot.supportsD3D9Translation` requires a graphics queue, the swapchain
extension, and either `VK_KHR_maintenance1` or Vulkan 1.1+. This is a
**necessary-condition check**, not a guarantee: it says the device advertises the
features a D3D9→Vulkan layer needs, not that a particular layer will work.

## Qualcomm Adreno (target: Adreno 750)

* Baseline is the **installed Qualcomm Vulkan driver**. It is the only driver the
  system loads for the app process.
* Adreno drivers commonly advertise Vulkan 1.1/1.3 with a large extension list;
  the probe reports the real values rather than a spec.
* **Turnip** (Mesa's Freedreno Vulkan driver) is listed in the runtime catalogue
  as an *optional* component. It cannot be substituted for the system driver
  without a vendor mechanism or root, and it is not assumed to be faster. It must
  never be offered on non-Adreno hardware — the manifest entry is Adreno-specific.
* Known D3D9-on-Adreno issues reported by the ecosystem (pipeline cache
  behaviour, barrier/stall patterns) are the reason shader-cache and frame-pacing
  settings exist as first-class options rather than afterthoughts. No measured
  numbers are published here because no rendering path exists yet.

## ARM Mali

* Baseline is the OEM Vulkan driver.
* Mesa **PanVK** is experimental and device-specific; it is not offered at all.
* The probe's capability list is what the app relies on; there is no
  "Mali-specific" code path beyond reading what the driver reports.

## Other vendors

The probe is vendor-agnostic. A future driver policy would key off `vendorId`
(0x5143 Qualcomm, 0x13B5 Arm, 0x10DE NVIDIA, 0x1002 AMD, 0x8086 Intel,
0x1010 Imagination), which is already reported.

## Verification steps on a device

1. Open **Diagnostics → Vulkan** and confirm: device name, API version, driver
   version, extension count, swapchain presence.
2. Confirm `supportsD3D9Translation` shows "queue + swapchain present" (Home
   screen) or the failing requirement.
3. If extension count is 0 or the device name is empty, the vendor driver did not
   enumerate — that is a real finding, not a UI bug.
