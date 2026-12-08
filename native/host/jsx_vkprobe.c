/*
 * jsx_vkprobe.c -- driver check and driver benchmark for the launcher's GPU driver screen.
 *
 * Both run in the launcher's separate ":probe" process (a driver that crashes takes only that process down; the launcher
 * then marks the driver as failed and keeps the built-in one).
 *
 *  - nativeVkProbe: loads the driver (system or custom through libadrenotools), creates a VkInstance, reads the device
 *    and driver properties (VK_KHR_driver_properties when present), the features the game's renderer uses (BC texture
 *    compression, anisotropy) and creates a VkDevice with one graphics queue. Returns JSON.
 *  - nativeBenchmark: an offscreen scene of our own (no game data): `frames` frames of 1280x720 drawn by a fragment
 *    shader that iterates an integer hash per pixel. Reports frame times (average, 1% low, worst), the process RSS
 *    before and after, device-lost/timeout errors, and checks the last frame BIT FOR BIT against the same hash computed
 *    on the CPU (integer arithmetic is exact on a conforming driver): a wrong pixel means a driver that renders wrongly.
 */
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include "jsx_host_internal.h"
#include "shaders/bench_spv.h"

#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define BW 1280
#define BH 720

typedef struct {
    PFN_vkGetInstanceProcAddr gipa;
    PFN_vkCreateInstance CreateInstance;
    PFN_vkEnumerateInstanceVersion EnumerateInstanceVersion;
    PFN_vkDestroyInstance DestroyInstance;
    PFN_vkEnumeratePhysicalDevices EnumeratePhysicalDevices;
    PFN_vkGetPhysicalDeviceProperties GetPhysicalDeviceProperties;
    PFN_vkGetPhysicalDeviceProperties2 GetPhysicalDeviceProperties2;
    PFN_vkGetPhysicalDeviceFeatures GetPhysicalDeviceFeatures;
    PFN_vkGetPhysicalDeviceMemoryProperties GetPhysicalDeviceMemoryProperties;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties GetPhysicalDeviceQueueFamilyProperties;
    PFN_vkEnumerateDeviceExtensionProperties EnumerateDeviceExtensionProperties;
    PFN_vkCreateDevice CreateDevice;
    PFN_vkGetDeviceProcAddr GetDeviceProcAddr;
} VkI;

typedef struct {
    PFN_vkDestroyDevice DestroyDevice;
    PFN_vkGetDeviceQueue GetDeviceQueue;
    PFN_vkDeviceWaitIdle DeviceWaitIdle;
    PFN_vkCreateImage CreateImage;
    PFN_vkDestroyImage DestroyImage;
    PFN_vkGetImageMemoryRequirements GetImageMemoryRequirements;
    PFN_vkAllocateMemory AllocateMemory;
    PFN_vkFreeMemory FreeMemory;
    PFN_vkBindImageMemory BindImageMemory;
    PFN_vkCreateImageView CreateImageView;
    PFN_vkDestroyImageView DestroyImageView;
    PFN_vkCreateBuffer CreateBuffer;
    PFN_vkDestroyBuffer DestroyBuffer;
    PFN_vkGetBufferMemoryRequirements GetBufferMemoryRequirements;
    PFN_vkBindBufferMemory BindBufferMemory;
    PFN_vkMapMemory MapMemory;
    PFN_vkUnmapMemory UnmapMemory;
    PFN_vkCreateRenderPass CreateRenderPass;
    PFN_vkDestroyRenderPass DestroyRenderPass;
    PFN_vkCreateFramebuffer CreateFramebuffer;
    PFN_vkDestroyFramebuffer DestroyFramebuffer;
    PFN_vkCreateShaderModule CreateShaderModule;
    PFN_vkDestroyShaderModule DestroyShaderModule;
    PFN_vkCreatePipelineLayout CreatePipelineLayout;
    PFN_vkDestroyPipelineLayout DestroyPipelineLayout;
    PFN_vkCreateGraphicsPipelines CreateGraphicsPipelines;
    PFN_vkDestroyPipeline DestroyPipeline;
    PFN_vkCreateCommandPool CreateCommandPool;
    PFN_vkDestroyCommandPool DestroyCommandPool;
    PFN_vkAllocateCommandBuffers AllocateCommandBuffers;
    PFN_vkBeginCommandBuffer BeginCommandBuffer;
    PFN_vkEndCommandBuffer EndCommandBuffer;
    PFN_vkResetCommandBuffer ResetCommandBuffer;
    PFN_vkCmdBeginRenderPass CmdBeginRenderPass;
    PFN_vkCmdEndRenderPass CmdEndRenderPass;
    PFN_vkCmdBindPipeline CmdBindPipeline;
    PFN_vkCmdPushConstants CmdPushConstants;
    PFN_vkCmdDraw CmdDraw;
    PFN_vkCmdCopyImageToBuffer CmdCopyImageToBuffer;
    PFN_vkCmdPipelineBarrier CmdPipelineBarrier;
    PFN_vkCreateFence CreateFence;
    PFN_vkDestroyFence DestroyFence;
    PFN_vkWaitForFences WaitForFences;
    PFN_vkResetFences ResetFences;
    PFN_vkQueueSubmit QueueSubmit;
} VkD;

static double now_ms(void)
{
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1e3 + ts.tv_nsec / 1e6;
}

static long rss_kb(void)
{
    FILE* f = fopen("/proc/self/status", "r");
    if (!f) return 0;
    char line[256]; long v = 0;
    while (fgets(line, sizeof line, f)) if (!strncmp(line, "VmRSS:", 6)) { v = atol(line + 6); break; }
    fclose(f);
    return v;
}

/* JSON string escaping for driver-provided text. */
static void jesc(char* out, size_t n, const char* s)
{
    size_t o = 0;
    for (; *s && o + 7 < n; s++) {
        unsigned char c = (unsigned char)*s;
        if (c == '"' || c == '\\') { out[o++] = '\\'; out[o++] = (char)c; }
        else if (c < 0x20) o += (size_t)snprintf(out + o, n - o, "\\u%04x", c);
        else out[o++] = (char)c;
    }
    out[o] = 0;
}

typedef struct {
    VkI i; VkD d;
    VkInstance inst; VkPhysicalDevice phys; VkDevice dev; VkQueue queue; uint32_t qf;
    VkPhysicalDeviceProperties props; VkPhysicalDeviceFeatures feats; VkPhysicalDeviceMemoryProperties mem;
    char driver_name[256], driver_info[256];
    int has_driver_props, has_swapchain;
} Ctx;

#define GI(name) c->i.name = (PFN_vk##name)c->i.gipa(c->inst, "vk" #name)
#define GD(name) c->d.name = (PFN_vk##name)c->i.GetDeviceProcAddr(c->dev, "vk" #name)

static int ctx_open(Ctx* c, char* err, size_t errn)
{
    memset(&c->i, 0, sizeof c->i);
    c->i.gipa = (PFN_vkGetInstanceProcAddr)jsx_vk_gipa();
    if (!c->i.gipa) { snprintf(err, errn, "no vkGetInstanceProcAddr"); return -1; }
    c->inst = VK_NULL_HANDLE;
    GI(CreateInstance); GI(EnumerateInstanceVersion);
    uint32_t iv = VK_API_VERSION_1_0;
    if (c->i.EnumerateInstanceVersion) c->i.EnumerateInstanceVersion(&iv);
    VkApplicationInfo app = { VK_STRUCTURE_TYPE_APPLICATION_INFO, NULL, "jsx-probe", 1, "jsx", 1,
                              iv >= VK_API_VERSION_1_1 ? VK_API_VERSION_1_1 : VK_API_VERSION_1_0 };
    VkInstanceCreateInfo ici = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, NULL, 0, &app, 0, NULL, 0, NULL };
    VkResult r = c->i.CreateInstance(&ici, NULL, &c->inst);
    if (r != VK_SUCCESS) { snprintf(err, errn, "vkCreateInstance failed (VkResult %d)", (int)r); return -1; }
    GI(DestroyInstance); GI(EnumeratePhysicalDevices); GI(GetPhysicalDeviceProperties); GI(GetPhysicalDeviceProperties2);
    GI(GetPhysicalDeviceFeatures); GI(GetPhysicalDeviceMemoryProperties); GI(GetPhysicalDeviceQueueFamilyProperties);
    GI(EnumerateDeviceExtensionProperties); GI(CreateDevice); GI(GetDeviceProcAddr);
    uint32_t n = 1;
    r = c->i.EnumeratePhysicalDevices(c->inst, &n, &c->phys);
    if ((r != VK_SUCCESS && r != VK_INCOMPLETE) || !n) { snprintf(err, errn, "no Vulkan device (VkResult %d)", (int)r); return -1; }
    c->i.GetPhysicalDeviceProperties(c->phys, &c->props);
    c->i.GetPhysicalDeviceFeatures(c->phys, &c->feats);
    c->i.GetPhysicalDeviceMemoryProperties(c->phys, &c->mem);

    uint32_t ne = 0;
    c->i.EnumerateDeviceExtensionProperties(c->phys, NULL, &ne, NULL);
    VkExtensionProperties* ex = calloc(ne ? ne : 1, sizeof *ex);
    c->i.EnumerateDeviceExtensionProperties(c->phys, NULL, &ne, ex);
    for (uint32_t k = 0; k < ne; k++) {
        if (!strcmp(ex[k].extensionName, VK_KHR_DRIVER_PROPERTIES_EXTENSION_NAME)) c->has_driver_props = 1;
        if (!strcmp(ex[k].extensionName, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) c->has_swapchain = 1;
    }
    free(ex);
    if ((c->has_driver_props || c->props.apiVersion >= VK_API_VERSION_1_2) && c->i.GetPhysicalDeviceProperties2 &&
        iv >= VK_API_VERSION_1_1) {
        VkPhysicalDeviceDriverProperties dp = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES };
        VkPhysicalDeviceProperties2 p2 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &dp };
        c->i.GetPhysicalDeviceProperties2(c->phys, &p2);
        snprintf(c->driver_name, sizeof c->driver_name, "%s", dp.driverName);
        snprintf(c->driver_info, sizeof c->driver_info, "%s", dp.driverInfo);
    }

    uint32_t nq = 0;
    c->i.GetPhysicalDeviceQueueFamilyProperties(c->phys, &nq, NULL);
    VkQueueFamilyProperties* qp = calloc(nq ? nq : 1, sizeof *qp);
    c->i.GetPhysicalDeviceQueueFamilyProperties(c->phys, &nq, qp);
    c->qf = UINT32_MAX;
    for (uint32_t k = 0; k < nq; k++) if (qp[k].queueFlags & VK_QUEUE_GRAPHICS_BIT) { c->qf = k; break; }
    free(qp);
    if (c->qf == UINT32_MAX) { snprintf(err, errn, "no graphics queue"); return -1; }
    float prio = 1.0f;
    VkDeviceQueueCreateInfo qci = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, NULL, 0, c->qf, 1, &prio };
    VkPhysicalDeviceFeatures want = {0};
    want.samplerAnisotropy = c->feats.samplerAnisotropy;
    want.textureCompressionBC = c->feats.textureCompressionBC;
    const char* dext[] = { VK_KHR_SWAPCHAIN_EXTENSION_NAME };
    VkDeviceCreateInfo dci = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, NULL, 0, 1, &qci, 0, NULL,
                               c->has_swapchain ? 1u : 0u, dext, &want };
    r = c->i.CreateDevice(c->phys, &dci, NULL, &c->dev);
    if (r != VK_SUCCESS) { snprintf(err, errn, "vkCreateDevice failed (VkResult %d)", (int)r); return -1; }
    GD(DestroyDevice); GD(GetDeviceQueue); GD(DeviceWaitIdle); GD(CreateImage); GD(DestroyImage);
    GD(GetImageMemoryRequirements); GD(AllocateMemory); GD(FreeMemory); GD(BindImageMemory); GD(CreateImageView);
    GD(DestroyImageView); GD(CreateBuffer); GD(DestroyBuffer); GD(GetBufferMemoryRequirements); GD(BindBufferMemory);
    GD(MapMemory); GD(UnmapMemory); GD(CreateRenderPass); GD(DestroyRenderPass); GD(CreateFramebuffer);
    GD(DestroyFramebuffer); GD(CreateShaderModule); GD(DestroyShaderModule); GD(CreatePipelineLayout);
    GD(DestroyPipelineLayout); GD(CreateGraphicsPipelines); GD(DestroyPipeline); GD(CreateCommandPool);
    GD(DestroyCommandPool); GD(AllocateCommandBuffers); GD(BeginCommandBuffer); GD(EndCommandBuffer);
    GD(ResetCommandBuffer); GD(CmdBeginRenderPass); GD(CmdEndRenderPass); GD(CmdBindPipeline); GD(CmdPushConstants);
    GD(CmdDraw); GD(CmdCopyImageToBuffer); GD(CmdPipelineBarrier); GD(CreateFence); GD(DestroyFence);
    GD(WaitForFences); GD(ResetFences); GD(QueueSubmit);
    c->d.GetDeviceQueue(c->dev, c->qf, 0, &c->queue);
    return 0;
}

static void ctx_close(Ctx* c)
{
    if (c->dev) { c->d.DeviceWaitIdle(c->dev); c->d.DestroyDevice(c->dev, NULL); c->dev = VK_NULL_HANDLE; }
    if (c->inst && c->i.DestroyInstance) { c->i.DestroyInstance(c->inst, NULL); c->inst = VK_NULL_HANDLE; }
}

static void ver_str(char* out, size_t n, uint32_t v)
{
    snprintf(out, n, "%u.%u.%u", VK_API_VERSION_MAJOR(v), VK_API_VERSION_MINOR(v), VK_API_VERSION_PATCH(v));
}

static int load_driver(JNIEnv* env, jstring jdir, jstring jname, jstring jhook, jstring jtmp, char* err, size_t errn)
{
    const char* dir = jdir ? (*env)->GetStringUTFChars(env, jdir, NULL) : "";
    const char* name = jname ? (*env)->GetStringUTFChars(env, jname, NULL) : "";
    const char* hook = jhook ? (*env)->GetStringUTFChars(env, jhook, NULL) : "";
    const char* tmp = jtmp ? (*env)->GetStringUTFChars(env, jtmp, NULL) : "";
    int r = jsx_load_vulkan(dir, name, hook, tmp, err, errn);
    if (jdir) (*env)->ReleaseStringUTFChars(env, jdir, dir);
    if (jname) (*env)->ReleaseStringUTFChars(env, jname, name);
    if (jhook) (*env)->ReleaseStringUTFChars(env, jhook, hook);
    if (jtmp) (*env)->ReleaseStringUTFChars(env, jtmp, tmp);
    return r;
}

static void props_json(Ctx* c, char* out, size_t n)
{
    char api[32], drv[32], dname[300], ename[300], einfo[300];
    ver_str(api, sizeof api, c->props.apiVersion);
    /* Mesa (Turnip) packs driverVersion as VK_MAKE_VERSION; Qualcomm's own driver too, with its build in the low bits. */
    ver_str(drv, sizeof drv, c->props.driverVersion);
    jesc(dname, sizeof dname, c->props.deviceName);
    jesc(ename, sizeof ename, c->driver_name);
    jesc(einfo, sizeof einfo, c->driver_info);
    uint64_t heap = 0;
    for (uint32_t k = 0; k < c->mem.memoryHeapCount; k++)
        if (c->mem.memoryHeaps[k].flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) heap += c->mem.memoryHeaps[k].size;
    snprintf(out, n,
             "\"device\":\"%s\",\"vendor_id\":%u,\"device_id\":%u,\"api_version\":\"%s\",\"driver_version_raw\":%u,"
             "\"driver_version\":\"%s\",\"driver_name\":\"%s\",\"driver_info\":\"%s\",\"bc_textures\":%s,"
             "\"anisotropy\":%s,\"max_anisotropy\":%.0f,\"swapchain\":%s,\"device_local_mb\":%llu",
             dname, c->props.vendorID, c->props.deviceID, api, c->props.driverVersion, drv, ename, einfo,
             c->feats.textureCompressionBC ? "true" : "false", c->feats.samplerAnisotropy ? "true" : "false",
             (double)c->props.limits.maxSamplerAnisotropy, c->has_swapchain ? "true" : "false",
             (unsigned long long)(heap >> 20));
}

/* With the driver loaded (jsx_load_vulkan): JSON of the device and driver, or of the failure. */
void jsx_probe_json(char* out, size_t n, double t0)
{
    char err[512] = "", props[1400];
    Ctx c; memset(&c, 0, sizeof c);
    if (ctx_open(&c, err, sizeof err)) {
        char e[600]; jesc(e, sizeof e, err);
        snprintf(out, n, "{\"ok\":false,\"stage\":\"init\",\"error\":\"%s\"}", e);
        ctx_close(&c);
        return;
    }
    props_json(&c, props, sizeof props);
    ctx_close(&c);
    snprintf(out, n, "{\"ok\":true,%s,\"init_ms\":%.1f}", props, now_ms() - t0);
}

static jstring load_failed(JNIEnv* env, const char* err)
{
    char e[600], out[800]; jesc(e, sizeof e, err);
    snprintf(out, sizeof out, "{\"ok\":false,\"stage\":\"load\",\"error\":\"%s\"}", e);
    return (*env)->NewStringUTF(env, out);
}

JNIEXPORT jstring JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeVkProbe(JNIEnv* env, jclass cls, jstring jdir,
        jstring jname, jstring jhook, jstring jtmp)
{
    (void)cls;
    char err[512] = "", out[2048];
    const double t0 = now_ms();
    if (load_driver(env, jdir, jname, jhook, jtmp, err, sizeof err)) return load_failed(env, err);
    jsx_probe_json(out, sizeof out, t0);
    return (*env)->NewStringUTF(env, out);
}

/* ---- benchmark ---------------------------------------------------------------------------------------------------- */
static uint32_t hash_u(uint32_t x)
{
    x ^= x >> 16; x *= 0x7feb352du;
    x ^= x >> 15; x *= 0x846ca68bu;
    x ^= x >> 16;
    return x;
}

static uint32_t bench_ref(uint32_t x, uint32_t y, uint32_t frame, uint32_t iters)
{
    uint32_t h = x * 73856093u ^ y * 19349663u ^ frame * 83492791u;
    for (uint32_t i = 0; i < iters; i++) h = hash_u(h + i);
    return h;
}

static int mem_type(Ctx* c, uint32_t bits, VkMemoryPropertyFlags want)
{
    for (uint32_t k = 0; k < c->mem.memoryTypeCount; k++)
        if ((bits & (1u << k)) && (c->mem.memoryTypes[k].propertyFlags & want) == want) return (int)k;
    return -1;
}

static int cmp_d(const void* a, const void* b)
{
    const double x = *(const double*)a, y = *(const double*)b;
    return x < y ? -1 : x > y;
}

/* With the driver loaded: the benchmark scene, JSON result in out. */
void jsx_bench_json(char* out, size_t outn, int frames, int iters)
{
    char err[512] = "", props[1400];
    const long rss0 = rss_kb();
    if (frames < 10) frames = 10;
    if (iters < 1) iters = 1;
    Ctx c; memset(&c, 0, sizeof c);
    if (ctx_open(&c, err, sizeof err)) {
        char e[600]; jesc(e, sizeof e, err);
        snprintf(out, outn, "{\"ok\":false,\"stage\":\"init\",\"error\":\"%s\"}", e);
        ctx_close(&c);
        return;
    }
    props_json(&c, props, sizeof props);
    VkD* d = &c.d;
    VkResult r = VK_SUCCESS;
    const char* stage = "setup";
    VkImage img = 0; VkDeviceMemory imem = 0, bmem = 0; VkImageView view = 0; VkBuffer buf = 0;
    VkRenderPass rp = 0; VkFramebuffer fb = 0; VkShaderModule vs = 0, fs = 0; VkPipelineLayout pl = 0; VkPipeline pipe = 0;
    VkCommandPool pool = 0; VkCommandBuffer cb = 0; VkFence fence = 0;
    double* ft = calloc((size_t)frames, sizeof(double));
    int bad_pixels = -1, done = 0;
    double pipe_ms = 0;

    VkImageCreateInfo ii = { VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, NULL, 0, VK_IMAGE_TYPE_2D, VK_FORMAT_R8G8B8A8_UNORM,
                             { BW, BH, 1 }, 1, 1, VK_SAMPLE_COUNT_1_BIT, VK_IMAGE_TILING_OPTIMAL,
                             VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, VK_SHARING_MODE_EXCLUSIVE,
                             0, NULL, VK_IMAGE_LAYOUT_UNDEFINED };
    if ((r = d->CreateImage(c.dev, &ii, NULL, &img))) goto fail;
    VkMemoryRequirements mr; d->GetImageMemoryRequirements(c.dev, img, &mr);
    VkMemoryAllocateInfo ai = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, mr.size,
                                (uint32_t)mem_type(&c, mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) };
    if ((r = d->AllocateMemory(c.dev, &ai, NULL, &imem)) || (r = d->BindImageMemory(c.dev, img, imem, 0))) goto fail;
    VkImageViewCreateInfo vi = { VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, NULL, 0, img, VK_IMAGE_VIEW_TYPE_2D,
                                 VK_FORMAT_R8G8B8A8_UNORM, { 0 }, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 } };
    if ((r = d->CreateImageView(c.dev, &vi, NULL, &view))) goto fail;
    VkBufferCreateInfo bi = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, NULL, 0, (VkDeviceSize)BW * BH * 4,
                              VK_BUFFER_USAGE_TRANSFER_DST_BIT, VK_SHARING_MODE_EXCLUSIVE, 0, NULL };
    if ((r = d->CreateBuffer(c.dev, &bi, NULL, &buf))) goto fail;
    d->GetBufferMemoryRequirements(c.dev, buf, &mr);
    int ht = mem_type(&c, mr.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    if (ht < 0) { snprintf(err, sizeof err, "no host-visible coherent memory"); r = VK_ERROR_FEATURE_NOT_PRESENT; goto fail; }
    ai.allocationSize = mr.size; ai.memoryTypeIndex = (uint32_t)ht;
    if ((r = d->AllocateMemory(c.dev, &ai, NULL, &bmem)) || (r = d->BindBufferMemory(c.dev, buf, bmem, 0))) goto fail;

    VkAttachmentDescription at = { 0, VK_FORMAT_R8G8B8A8_UNORM, VK_SAMPLE_COUNT_1_BIT, VK_ATTACHMENT_LOAD_OP_DONT_CARE,
                                   VK_ATTACHMENT_STORE_OP_STORE, VK_ATTACHMENT_LOAD_OP_DONT_CARE, VK_ATTACHMENT_STORE_OP_DONT_CARE,
                                   VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL };
    VkAttachmentReference ar = { 0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL };
    VkSubpassDescription sp = { 0, VK_PIPELINE_BIND_POINT_GRAPHICS, 0, NULL, 1, &ar, NULL, NULL, 0, NULL };
    VkSubpassDependency dep = { 0, VK_SUBPASS_EXTERNAL, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                                VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, 0 };
    VkRenderPassCreateInfo rpi = { VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, NULL, 0, 1, &at, 1, &sp, 1, &dep };
    if ((r = d->CreateRenderPass(c.dev, &rpi, NULL, &rp))) goto fail;
    VkFramebufferCreateInfo fbi = { VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, NULL, 0, rp, 1, &view, BW, BH, 1 };
    if ((r = d->CreateFramebuffer(c.dev, &fbi, NULL, &fb))) goto fail;
    VkShaderModuleCreateInfo smi = { VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, sizeof bench_vert_spv, bench_vert_spv };
    if ((r = d->CreateShaderModule(c.dev, &smi, NULL, &vs))) goto fail;
    smi.codeSize = sizeof bench_frag_spv; smi.pCode = bench_frag_spv;
    if ((r = d->CreateShaderModule(c.dev, &smi, NULL, &fs))) goto fail;
    VkPushConstantRange pcr = { VK_SHADER_STAGE_FRAGMENT_BIT, 0, 8 };
    VkPipelineLayoutCreateInfo pli = { VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 0, NULL, 1, &pcr };
    if ((r = d->CreatePipelineLayout(c.dev, &pli, NULL, &pl))) goto fail;
    VkPipelineShaderStageCreateInfo st[2] = {
        { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_VERTEX_BIT, vs, "main", NULL },
        { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_FRAGMENT_BIT, fs, "main", NULL } };
    VkPipelineVertexInputStateCreateInfo vin = { VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO };
    VkPipelineInputAssemblyStateCreateInfo ia = { VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO, NULL, 0,
                                                  VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST, VK_FALSE };
    VkViewport vp = { 0, 0, BW, BH, 0, 1 }; VkRect2D sc = { { 0, 0 }, { BW, BH } };
    VkPipelineViewportStateCreateInfo vps = { VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, NULL, 0, 1, &vp, 1, &sc };
    VkPipelineRasterizationStateCreateInfo rs = { VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO };
    rs.polygonMode = VK_POLYGON_MODE_FILL; rs.cullMode = VK_CULL_MODE_NONE; rs.lineWidth = 1.0f;
    VkPipelineMultisampleStateCreateInfo ms = { VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO };
    ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState cba = { 0 }; cba.colorWriteMask = 0xF;
    VkPipelineColorBlendStateCreateInfo cbs = { VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO };
    cbs.attachmentCount = 1; cbs.pAttachments = &cba;
    VkGraphicsPipelineCreateInfo gpi = { VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, NULL, 0, 2, st, &vin, &ia, NULL,
                                         &vps, &rs, &ms, NULL, &cbs, NULL, pl, rp, 0, VK_NULL_HANDLE, -1 };
    double tp = now_ms();
    if ((r = d->CreateGraphicsPipelines(c.dev, VK_NULL_HANDLE, 1, &gpi, NULL, &pipe))) goto fail;
    pipe_ms = now_ms() - tp;
    VkCommandPoolCreateInfo cpi = { VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, NULL,
                                    VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, c.qf };
    if ((r = d->CreateCommandPool(c.dev, &cpi, NULL, &pool))) goto fail;
    VkCommandBufferAllocateInfo cai = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, NULL, pool, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1 };
    if ((r = d->AllocateCommandBuffers(c.dev, &cai, &cb))) goto fail;
    VkFenceCreateInfo fci = { VK_STRUCTURE_TYPE_FENCE_CREATE_INFO };
    if ((r = d->CreateFence(c.dev, &fci, NULL, &fence))) goto fail;

    stage = "frames";
    for (int f = 0; f < frames; f++) {
        const double t = now_ms();
        d->ResetCommandBuffer(cb, 0);
        VkCommandBufferBeginInfo bgi = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, NULL,
                                         VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT };
        d->BeginCommandBuffer(cb, &bgi);
        VkRenderPassBeginInfo rbi = { VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, NULL, rp, fb, { { 0, 0 }, { BW, BH } }, 0, NULL };
        d->CmdBeginRenderPass(cb, &rbi, VK_SUBPASS_CONTENTS_INLINE);
        d->CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
        uint32_t pcv[2] = { (uint32_t)f, (uint32_t)iters };
        d->CmdPushConstants(cb, pl, VK_SHADER_STAGE_FRAGMENT_BIT, 0, 8, pcv);
        d->CmdDraw(cb, 3, 1, 0, 0);
        d->CmdEndRenderPass(cb);
        if (f == frames - 1) {
            VkBufferImageCopy cp = { 0, 0, 0, { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, { 0, 0, 0 }, { BW, BH, 1 } };
            d->CmdCopyImageToBuffer(cb, img, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buf, 1, &cp);
            VkMemoryBarrier mb = { VK_STRUCTURE_TYPE_MEMORY_BARRIER, NULL, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT };
            d->CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &mb, 0, NULL, 0, NULL);
        }
        d->EndCommandBuffer(cb);
        VkSubmitInfo si = { VK_STRUCTURE_TYPE_SUBMIT_INFO, NULL, 0, NULL, NULL, 1, &cb, 0, NULL };
        if ((r = d->QueueSubmit(c.queue, 1, &si, fence))) goto fail;
        r = d->WaitForFences(c.dev, 1, &fence, VK_TRUE, 5ull * 1000 * 1000 * 1000);   /* 5 s: a hung GPU fails */
        if (r) goto fail;
        d->ResetFences(c.dev, 1, &fence);
        ft[f] = now_ms() - t;
        done++;
    }
    stage = "verify";
    {
        void* p = NULL;
        if ((r = d->MapMemory(c.dev, bmem, 0, VK_WHOLE_SIZE, 0, &p))) goto fail;
        const uint8_t* px = (const uint8_t*)p;
        bad_pixels = 0;
        for (uint32_t y = 0; y < BH; y += 3)           /* every third row and column: 102,400 pixels */
            for (uint32_t x = 0; x < BW; x += 3) {
                const uint32_t h = bench_ref(x, y, (uint32_t)frames - 1, (uint32_t)iters);
                const uint8_t* q = px + ((size_t)y * BW + x) * 4;
                if (q[0] != (h & 255) || q[1] != ((h >> 8) & 255) || q[2] != ((h >> 16) & 255) || q[3] != 255) bad_pixels++;
            }
        d->UnmapMemory(c.dev, bmem);
    }
    stage = "done";
fail:;
    const long rss1 = rss_kb();
    double avg = 0, p99 = 0, worst = 0, warm_avg = 0;
    int warm = done > 5 ? done - 5 : done;   /* the first 5 frames include first-use costs */
    if (done) {
        for (int k = 0; k < done; k++) avg += ft[k];
        avg /= done;
        for (int k = done - warm; k < done; k++) warm_avg += ft[k];
        warm_avg /= warm;
        double* s = malloc(sizeof(double) * (size_t)done);
        memcpy(s, ft, sizeof(double) * (size_t)done);
        qsort(s, (size_t)done, sizeof(double), cmp_d);
        p99 = s[(done * 99) / 100 < done ? (done * 99) / 100 : done - 1];
        worst = s[done - 1];
        free(s);
    }
    if (c.dev) d->DeviceWaitIdle(c.dev);
    if (fence) d->DestroyFence(c.dev, fence, NULL);
    if (pool) d->DestroyCommandPool(c.dev, pool, NULL);
    if (pipe) d->DestroyPipeline(c.dev, pipe, NULL);
    if (pl) d->DestroyPipelineLayout(c.dev, pl, NULL);
    if (vs) d->DestroyShaderModule(c.dev, vs, NULL);
    if (fs) d->DestroyShaderModule(c.dev, fs, NULL);
    if (fb) d->DestroyFramebuffer(c.dev, fb, NULL);
    if (rp) d->DestroyRenderPass(c.dev, rp, NULL);
    if (buf) d->DestroyBuffer(c.dev, buf, NULL);
    if (bmem) d->FreeMemory(c.dev, bmem, NULL);
    if (view) d->DestroyImageView(c.dev, view, NULL);
    if (img) d->DestroyImage(c.dev, img, NULL);
    if (imem) d->FreeMemory(c.dev, imem, NULL);
    ctx_close(&c);
    free(ft);
    const int ok = !strcmp(stage, "done") && bad_pixels == 0;
    char e[600]; jesc(e, sizeof e, err);
    snprintf(out, outn,
             "{\"ok\":%s,\"stage\":\"%s\",\"vk_result\":%d,\"error\":\"%s\",%s,\"frames\":%d,\"frames_done\":%d,"
             "\"iters\":%d,\"avg_ms\":%.3f,\"warm_avg_ms\":%.3f,\"p99_ms\":%.3f,\"worst_ms\":%.3f,\"pipeline_ms\":%.2f,"
             "\"bad_pixels\":%d,\"checked_pixels\":%d,\"rss_before_kb\":%ld,\"rss_after_kb\":%ld}",
             ok ? "true" : "false", stage, (int)r, e, props, frames, done, iters, avg, warm_avg, p99, worst, pipe_ms,
             bad_pixels, ((BH + 2) / 3) * ((BW + 2) / 3), rss0, rss1);
}

JNIEXPORT jstring JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeBenchmark(JNIEnv* env, jclass cls, jstring jdir,
        jstring jname, jstring jhook, jstring jtmp, jint frames, jint iters)
{
    (void)cls;
    char err[512] = "", out[4096];
    if (load_driver(env, jdir, jname, jhook, jtmp, err, sizeof err)) return load_failed(env, err);
    jsx_bench_json(out, sizeof out, frames, iters);
    return (*env)->NewStringUTF(env, out);
}
