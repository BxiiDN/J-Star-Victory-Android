/* Desktop harness for native/host/jsx_vkprobe.c: runs the driver probe and the benchmark scene on the build host's
 * Vulkan (lavapipe in CI) so the shader, the readback and the bit-exact check against the CPU reference are tested
 * without a phone. Usage: vkbench_desktop [frames] [iters] */
#include <dlfcn.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
void jsx_probe_json(char* out, size_t n, double t0);
void jsx_bench_json(char* out, size_t outn, int frames, int iters);
static void* s_gipa;
void* jsx_vk_gipa(void) { return s_gipa; }
int jsx_load_vulkan(const char* a, const char* b, const char* c, const char* d, char* err, size_t n)
{
    (void)a; (void)b; (void)c; (void)d;
    void* h = dlopen("libvulkan.so.1", RTLD_NOW);
    if (!h) { snprintf(err, n, "%s", dlerror()); return -1; }
    s_gipa = dlsym(h, "vkGetInstanceProcAddr");
    return s_gipa ? 0 : -1;
}
void jsx_log(int level, const char* tag, const char* msg) { (void)level; fprintf(stderr, "%s: %s\n", tag, msg); }
void jsx_logf(int level, const char* fmt, ...) { (void)level; va_list ap; va_start(ap, fmt); vfprintf(stderr, fmt, ap); va_end(ap); }
void* jsx_env(void) { return NULL; }
int main(int argc, char** argv)
{
    char err[256], out[4096];
    if (jsx_load_vulkan(0, 0, 0, 0, err, sizeof err)) { printf("no Vulkan: %s\n", err); return 2; }
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    jsx_probe_json(out, sizeof out, ts.tv_sec * 1e3 + ts.tv_nsec / 1e6);
    printf("probe: %s\n", out);
    jsx_bench_json(out, sizeof out, argc > 1 ? atoi(argv[1]) : 30, argc > 2 ? atoi(argv[2]) : 8);
    printf("bench: %s\n", out);
    return strstr(out, "\"ok\":true") && strstr(out, "\"bad_pixels\":0,") ? 0 : 1;
}
