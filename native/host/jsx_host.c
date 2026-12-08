/*
 * jsx_host.c -- libjsxhost.so, the native half of the launcher's game process (":game").
 *
 * Implements the JsxHostApi table (native/include/jsx_host_api.h) a game module is started with:
 *   - window: the SurfaceView's ANativeWindow with a generation counter (surface replaced or gone);
 *   - Vulkan: the system loader, or a custom driver (Turnip) loaded through libadrenotools in this process;
 *   - input: the pad state the Java side merges from the touch overlay and physical controllers;
 *   - game files: read-only descriptors from the Storage Access Framework (a JNI call to the Java side);
 *   - text for the port's overlay pages: Android's Canvas through JNI;
 *   - lifecycle: frame_gate blocks while the activity is in the background, returns 1 to end the module;
 *   - frame statistics, status and a log file for the diagnostics screen and the driver trial.
 *
 * It contains no CPU emulation of any kind: it loads the module (native ARM64 code) with dlopen and calls it.
 */
#define _GNU_SOURCE
#include "jsx_host_api.h"
#include "jsx_host_internal.h"

#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define TAG "jsxhost"

/* ---------------------------------------------------------------------------------------
 * JNI plumbing
 * -------------------------------------------------------------------------------------*/
static JavaVM*   s_vm;
static jobject   s_cb;            /* the GameBridge callbacks object (global ref) */
static jmethodID s_m_open, s_m_text, s_m_status, s_m_rumble;
static pthread_key_t s_detach_key;

static void jsx_detach(void* unused) { (void)unused; if (s_vm) (*s_vm)->DetachCurrentThread(s_vm); }

JNIEnv* jsx_env(void)
{
    JNIEnv* env = NULL;
    if (!s_vm) return NULL;
    if ((*s_vm)->GetEnv(s_vm, (void**)&env, JNI_VERSION_1_6) == JNI_OK) return env;
    if ((*s_vm)->AttachCurrentThread(s_vm, &env, NULL) != JNI_OK) return NULL;
    pthread_setspecific(s_detach_key, (void*)1);   /* detached when the thread ends */
    return env;
}

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void* reserved)
{
    (void)reserved;
    s_vm = vm;
    pthread_key_create(&s_detach_key, jsx_detach);
    return JNI_VERSION_1_6;
}

/* ---------------------------------------------------------------------------------------
 * Log: logcat + the session's log file
 * -------------------------------------------------------------------------------------*/
static FILE* s_logf;
static pthread_mutex_t s_log_mx = PTHREAD_MUTEX_INITIALIZER;

static double jsx_now_ms(void)
{
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1e3 + ts.tv_nsec / 1e6;
}

static double s_t0;

void jsx_log(int level, const char* tag, const char* msg)
{
    __android_log_print(level, tag ? tag : TAG, "%s", msg);
    pthread_mutex_lock(&s_log_mx);
    if (s_logf) {
        static const char lv[] = "??????DIWE";
        fprintf(s_logf, "%10.3f %c %s: %s\n", (jsx_now_ms() - s_t0) / 1e3, lv[level < 10 && level >= 0 ? level : 0],
                tag ? tag : TAG, msg);
        fflush(s_logf);
    }
    pthread_mutex_unlock(&s_log_mx);
}

void jsx_logf(int level, const char* fmt, ...)
{
    char b[1024]; va_list ap; va_start(ap, fmt); vsnprintf(b, sizeof b, fmt, ap); va_end(ap);
    jsx_log(level, TAG, b);
}

/* ---------------------------------------------------------------------------------------
 * Window, pause and exit
 * -------------------------------------------------------------------------------------*/
static pthread_mutex_t s_mx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t  s_cv = PTHREAD_COND_INITIALIZER;
static ANativeWindow*  s_window;          /* our reference to the current surface's window */
static uint32_t        s_gen = 1;         /* bumped on every surface change */
static int             s_paused, s_exit;
static ANativeWindow*  s_module_window;   /* the window the module holds (acquired, not yet released) */
static uint32_t        s_module_gen;

static void* api_acquire_window(uint32_t* w, uint32_t* h, uint32_t* gen)
{
    pthread_mutex_lock(&s_mx);
    while (!s_window && !s_exit) pthread_cond_wait(&s_cv, &s_mx);
    ANativeWindow* win = NULL;
    if (s_window && !s_exit) {
        win = s_window;
        ANativeWindow_acquire(win);
        s_module_window = win;
        s_module_gen = s_gen;
        if (w) *w = (uint32_t)ANativeWindow_getWidth(win);
        if (h) *h = (uint32_t)ANativeWindow_getHeight(win);
        if (gen) *gen = s_gen;
    }
    pthread_mutex_unlock(&s_mx);
    return win;
}

static void api_release_window(void* window)
{
    pthread_mutex_lock(&s_mx);
    if (window) ANativeWindow_release((ANativeWindow*)window);
    if (window == s_module_window) s_module_window = NULL;
    pthread_cond_broadcast(&s_cv);
    pthread_mutex_unlock(&s_mx);
}

static uint32_t api_window_generation(void)
{
    pthread_mutex_lock(&s_mx);
    uint32_t g = s_gen;
    pthread_mutex_unlock(&s_mx);
    return g;
}

/* Blocks while the activity is in the background; returns at once when the window the module renders to was replaced
 * or removed (so the renderer can drop its swapchain: it then blocks in acquire_window instead). 1 = end the module. */
static int api_frame_gate(void)
{
    pthread_mutex_lock(&s_mx);
    while (s_paused && !s_exit && s_module_window && s_module_gen == s_gen) pthread_cond_wait(&s_cv, &s_mx);
    int ex = s_exit;
    pthread_mutex_unlock(&s_mx);
    return ex;
}

JNIEXPORT void JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeSurface(JNIEnv* env, jclass cls, jobject surface)
{
    (void)cls;
    ANativeWindow* win = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
    pthread_mutex_lock(&s_mx);
    if (s_window) ANativeWindow_release(s_window);
    s_window = win;
    s_gen++;
    pthread_cond_broadcast(&s_cv);
    /* Surface gone: Android wants rendering to it stopped before surfaceDestroyed returns. Wait (bounded) until the
     * module let go of the old window; frame_gate and the renderer's window check see the new generation. */
    if (!win) {
        struct timespec dl; clock_gettime(CLOCK_REALTIME, &dl); dl.tv_sec += 2;
        while (s_module_window && !s_exit)
            if (pthread_cond_timedwait(&s_cv, &s_mx, &dl) == ETIMEDOUT) break;
    }
    pthread_mutex_unlock(&s_mx);
    jsx_logf(JSX_LOG_INFO, "surface %s (generation %u)", win ? "set" : "gone", s_gen);
}

JNIEXPORT void JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeSetPaused(JNIEnv* env, jclass cls, jboolean p)
{
    (void)env; (void)cls;
    pthread_mutex_lock(&s_mx);
    s_paused = p ? 1 : 0;
    pthread_cond_broadcast(&s_cv);
    pthread_mutex_unlock(&s_mx);
}

JNIEXPORT void JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeRequestExit(JNIEnv* env, jclass cls)
{
    (void)env; (void)cls;
    pthread_mutex_lock(&s_mx);
    s_exit = 1;
    pthread_cond_broadcast(&s_cv);
    pthread_mutex_unlock(&s_mx);
}

/* ---------------------------------------------------------------------------------------
 * Input
 * -------------------------------------------------------------------------------------*/
static pthread_mutex_t s_pad_mx = PTHREAD_MUTEX_INITIALIZER;
static JsxPadState s_pads[4];

JNIEXPORT void JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativePad(JNIEnv* env, jclass cls, jint port, jint connected,
        jint buttons, jint lx, jint ly, jint rx, jint ry, jint l2, jint r2, jint source)
{
    (void)env; (void)cls;
    if (port < 0 || port > 3) return;
    pthread_mutex_lock(&s_pad_mx);
    JsxPadState* p = &s_pads[port];
    p->size = sizeof *p;
    p->connected = (uint32_t)connected;
    p->buttons = (uint32_t)buttons & 0xFFFFu;
    p->lx = (uint8_t)lx; p->ly = (uint8_t)ly; p->rx = (uint8_t)rx; p->ry = (uint8_t)ry;
    p->l2 = (uint8_t)l2; p->r2 = (uint8_t)r2; p->source = (uint8_t)source;
    pthread_mutex_unlock(&s_pad_mx);
}

static void api_pad_read(uint32_t port, JsxPadState* out)
{
    if (!out || port > 3) return;
    uint32_t sz = out->size && out->size < sizeof *out ? out->size : (uint32_t)sizeof *out;
    pthread_mutex_lock(&s_pad_mx);
    JsxPadState p = s_pads[port];
    pthread_mutex_unlock(&s_pad_mx);
    p.size = sz;
    if (!p.connected) { p.lx = p.ly = p.rx = p.ry = 128; }
    memcpy(out, &p, sz);
}

static void api_pad_rumble(uint32_t port, uint8_t small_motor, uint8_t large_motor)
{
    JNIEnv* env = jsx_env();
    if (!env || !s_cb || !s_m_rumble) return;
    (*env)->CallVoidMethod(env, s_cb, s_m_rumble, (jint)port, (jint)small_motor, (jint)large_motor);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

/* ---------------------------------------------------------------------------------------
 * Game files through the Storage Access Framework
 * -------------------------------------------------------------------------------------*/
static int api_vfs_open(const char* rel)
{
    JNIEnv* env = jsx_env();
    if (!env || !s_cb || !rel) { errno = EIO; return -1; }
    jstring js = (*env)->NewStringUTF(env, rel);
    jint fd = (*env)->CallIntMethod(env, s_cb, s_m_open, js);
    (*env)->DeleteLocalRef(env, js);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); fd = -1; }
    if (fd < 0) { errno = ENOENT; return -1; }
    return fd;
}

/* ---------------------------------------------------------------------------------------
 * Text (the port's overlay pages): the Java side renders the string with the platform's
 * sans-serif into an 8-bit coverage mask of the rectangle; it is blended here in the colour.
 * -------------------------------------------------------------------------------------*/
static void api_text_draw(uint32_t* bits, int w, int h, const uint16_t* text, int len, int cell_px, int weight,
                          uint32_t colorref, int l, int t, int r, int b, int align, int valign)
{
    if (!bits || !text || len <= 0 || w <= 0 || h <= 0) return;
    if (l < 0) l = 0;
    if (t < 0) t = 0;
    if (r > w) r = w;
    if (b > h) b = h;
    const int rw = r - l, rh = b - t;
    if (rw <= 0 || rh <= 0) return;
    JNIEnv* env = jsx_env();
    if (!env || !s_cb || !s_m_text) return;
    jstring js = (*env)->NewString(env, (const jchar*)text, len);
    jbyteArray m = (jbyteArray)(*env)->CallObjectMethod(env, s_cb, s_m_text, js, (jint)rw, (jint)rh, (jint)cell_px,
                                                         (jint)weight, (jint)align, (jint)valign);
    (*env)->DeleteLocalRef(env, js);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return; }
    if (!m) return;
    if ((*env)->GetArrayLength(env, m) >= rw * rh) {
        jbyte* a = (*env)->GetByteArrayElements(env, m, NULL);
        const uint32_t cr = colorref & 0xFF, cg = (colorref >> 8) & 0xFF, cb = (colorref >> 16) & 0xFF;
        for (int y = 0; y < rh; y++) {
            uint32_t* row = bits + (size_t)(t + y) * w + l;
            const uint8_t* ar = (const uint8_t*)a + (size_t)y * rw;
            for (int x = 0; x < rw; x++) {
                const uint32_t k = ar[x];
                if (!k) continue;
                const uint32_t p = row[x];
                const uint32_t pb = p & 0xFF, pg = (p >> 8) & 0xFF, pr = (p >> 16) & 0xFF;
                const uint32_t nb = (cb * k + pb * (255 - k) + 127) / 255;
                const uint32_t ng = (cg * k + pg * (255 - k) + 127) / 255;
                const uint32_t nr = (cr * k + pr * (255 - k) + 127) / 255;
                row[x] = (p & 0xFF000000u) | (nr << 16) | (ng << 8) | nb;
            }
        }
        (*env)->ReleaseByteArrayElements(env, m, a, JNI_ABORT);
    }
    (*env)->DeleteLocalRef(env, m);
}

/* ---------------------------------------------------------------------------------------
 * Frame statistics and status
 * -------------------------------------------------------------------------------------*/
#define STATS_RING 1024
static pthread_mutex_t s_st_mx = PTHREAD_MUTEX_INITIALIZER;
static float    s_ft[STATS_RING];      /* ms between presented frames */
static uint32_t s_ft_n, s_ft_i;
static uint64_t s_presented, s_dropped, s_pipelines, s_draws_last;
static double   s_last_present_ms, s_gpu_wait_last;
static volatile int s_status_last;

static void api_report_frame(const JsxFrameStats* st)
{
    if (!st) return;
    const double now = jsx_now_ms();
    pthread_mutex_lock(&s_st_mx);
    if (st->presented) {
        if (s_last_present_ms > 0) {
            s_ft[s_ft_i] = (float)(now - s_last_present_ms);
            s_ft_i = (s_ft_i + 1) % STATS_RING;
            if (s_ft_n < STATS_RING) s_ft_n++;
        }
        s_last_present_ms = now;
        s_presented++;
    } else {
        s_dropped++;
    }
    s_pipelines += st->pipelines_built;
    s_draws_last = st->draws;
    s_gpu_wait_last = st->gpu_wait_ms;
    pthread_mutex_unlock(&s_st_mx);
}

static int cmp_float(const void* a, const void* b)
{
    const float x = *(const float*)a, y = *(const float*)b;
    return x < y ? -1 : x > y;
}

/* out: [0] fps over the last second, [1] average frame ms, [2] 99th percentile frame ms, [3] presented, [4] dropped
 *      by the FPS limit, [5] pipelines built, [6] draws in the last frame, [7] gpu wait ms, [8] last status code */
JNIEXPORT void JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeStats(JNIEnv* env, jclass cls, jdoubleArray out)
{
    (void)cls;
    double v[9] = {0};
    static float tmp[STATS_RING];
    pthread_mutex_lock(&s_st_mx);
    uint32_t n = s_ft_n;
    double sum = 0, last_sec = 0; uint32_t frames_sec = 0;
    for (uint32_t k = 0; k < n; k++) {
        const float f = s_ft[(s_ft_i + STATS_RING - 1 - k) % STATS_RING];
        tmp[k] = f; sum += f;
        if (last_sec < 1000.0) { last_sec += f; frames_sec++; }
    }
    v[3] = (double)s_presented; v[4] = (double)s_dropped; v[5] = (double)s_pipelines;
    v[6] = (double)s_draws_last; v[7] = s_gpu_wait_last; v[8] = s_status_last;
    pthread_mutex_unlock(&s_st_mx);
    if (n) {
        v[0] = last_sec > 0 ? frames_sec * 1000.0 / last_sec : 0;
        v[1] = sum / n;
        qsort(tmp, n, sizeof(float), cmp_float);
        v[2] = tmp[(n * 99) / 100 < n ? (n * 99) / 100 : n - 1];
    }
    (*env)->SetDoubleArrayRegion(env, out, 0, 9, v);
}

static char s_trial_path[1024];

static void api_report_status(int code, const char* message)
{
    s_status_last = code;
    jsx_logf(code >= JSX_STATUS_FATAL ? JSX_LOG_ERROR : JSX_LOG_INFO, "status %d: %s", code, message ? message : "");
    if (code == JSX_STATUS_FIRST_FRAME && s_trial_path[0]) {
        /* The driver trial passed: the launcher keeps this driver as the working one. */
        FILE* f = fopen(s_trial_path, "w");
        if (f) { fputs("ok\n", f); fclose(f); }
    }
    JNIEnv* env = jsx_env();
    if (!env || !s_cb || !s_m_status) return;
    jstring js = (*env)->NewStringUTF(env, message ? message : "");
    (*env)->CallVoidMethod(env, s_cb, s_m_status, (jint)code, js);
    (*env)->DeleteLocalRef(env, js);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

/* ---------------------------------------------------------------------------------------
 * Vulkan driver
 * -------------------------------------------------------------------------------------*/
static void* s_vk_lib;
static void* s_gipa;
static void* api_vk_gipa(void) { return s_gipa; }

/* Loads the system Vulkan loader (driver_name NULL/empty) or a custom driver through libadrenotools. */
int jsx_load_vulkan(const char* driver_dir, const char* driver_name, const char* hook_dir, const char* tmp_dir,
                    char* err, size_t errn)
{
    if (s_vk_lib) return 0;
    if (driver_name && *driver_name) {
        s_vk_lib = jsx_adrenotools_open(driver_dir, driver_name, hook_dir, tmp_dir);
        if (!s_vk_lib) { snprintf(err, errn, "libadrenotools could not load %s from %s: %s", driver_name, driver_dir, dlerror()); return -1; }
    } else {
        s_vk_lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        if (!s_vk_lib) { snprintf(err, errn, "dlopen(libvulkan.so) failed: %s", dlerror()); return -1; }
    }
    s_gipa = dlsym(s_vk_lib, "vkGetInstanceProcAddr");
    if (!s_gipa) { snprintf(err, errn, "the driver has no vkGetInstanceProcAddr"); return -1; }
    return 0;
}

void* jsx_vk_gipa(void) { return s_gipa; }

/* ---------------------------------------------------------------------------------------
 * Run a module
 * -------------------------------------------------------------------------------------*/
static char* jdup(JNIEnv* env, jstring s)
{
    if (!s) return strdup("");
    const char* c = (*env)->GetStringUTFChars(env, s, NULL);
    char* r = strdup(c ? c : "");
    if (c) (*env)->ReleaseStringUTFChars(env, s, c);
    return r;
}

static char** jstrings(JNIEnv* env, jobjectArray a, int* n)
{
    *n = a ? (*env)->GetArrayLength(env, a) : 0;
    char** v = calloc((size_t)*n + 1, sizeof(char*));
    for (int i = 0; i < *n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, a, i);
        v[i] = jdup(env, s);
        (*env)->DeleteLocalRef(env, s);
    }
    return v;
}

static JsxGraphicsSettings s_gfx;

/* gfx: vsync, fps_limit, frame_pacing, aspect, upscale_filter, post_aa, anisotropy, force_linear, pipeline_cache,
 *      show_overlay (the order of JsxGraphicsSettings after `size`) */
static void gfx_from(JNIEnv* env, jintArray gfx)
{
    jint g[16] = {0};
    const jsize n = gfx ? (*env)->GetArrayLength(env, gfx) : 0;
    if (n) (*env)->GetIntArrayRegion(env, gfx, 0, n < 16 ? n : 16, g);
    s_gfx.size = sizeof s_gfx;
    s_gfx.vsync = (uint32_t)g[0]; s_gfx.fps_limit = (uint32_t)g[1]; s_gfx.frame_pacing = (uint32_t)g[2];
    s_gfx.aspect = (uint32_t)g[3]; s_gfx.upscale_filter = (uint32_t)g[4]; s_gfx.post_aa = (uint32_t)g[5];
    s_gfx.anisotropy = (uint32_t)(g[6] ? g[6] : 1); s_gfx.force_linear = (uint32_t)g[7];
    s_gfx.pipeline_cache = (uint32_t)g[8]; s_gfx.show_overlay = (uint32_t)g[9];
    s_gfx.game_shadows = 1; s_gfx.game_effects = 1;
    s_gfx.internal_scale = 1;   /* only 1x: internal resolution scaling is not implemented on Vulkan */
}

/* Live changes from the in-game quick menu (FPS limit, VSync, pacing, filter, FXAA): the backend reads the table on
 * every present. */
JNIEXPORT void JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeUpdateGfx(JNIEnv* env, jclass cls, jintArray gfx)
{
    (void)cls;
    gfx_from(env, gfx);
}

/* paths: shadow_root, disc_root, hdd0_root, cache_root, log_root, eboot_path, title_id, trial_marker */
JNIEXPORT jint JNICALL Java_id_jstars_port_nativebridge_JsxNative_nativeRun(JNIEnv* env, jclass cls, jstring jmodule,
        jobjectArray jargv, jobjectArray jenv, jobjectArray jpaths, jintArray jgfx, jstring jdrvdir, jstring jdrvname,
        jstring jhookdir, jstring jtmpdir, jstring jdrvlabel, jobject callbacks)
{
    (void)cls;
    int argc = 0, nenv = 0, npaths = 0;
    char* module = jdup(env, jmodule);
    char** argv = jstrings(env, jargv, &argc);
    char** envs = jstrings(env, jenv, &nenv);
    char** paths = jstrings(env, jpaths, &npaths);
    char* drvdir = jdup(env, jdrvdir); char* drvname = jdup(env, jdrvname);
    char* hookdir = jdup(env, jhookdir); char* tmpdir = jdup(env, jtmpdir); char* drvlabel = jdup(env, jdrvlabel);
    if (npaths < 8) return 91;

    s_t0 = jsx_now_ms();
    {
        char lp[1100]; time_t now = time(NULL); struct tm tmv; localtime_r(&now, &tmv);
        snprintf(lp, sizeof lp, "%s/game-%04d%02d%02d-%02d%02d%02d.log", paths[4], tmv.tm_year + 1900, tmv.tm_mon + 1,
                 tmv.tm_mday, tmv.tm_hour, tmv.tm_min, tmv.tm_sec);
        mkdir(paths[4], 0700);
        s_logf = fopen(lp, "w");
    }
    snprintf(s_trial_path, sizeof s_trial_path, "%s", paths[7]);

    s_cb = (*env)->NewGlobalRef(env, callbacks);
    jclass k = (*env)->GetObjectClass(env, callbacks);
    s_m_open = (*env)->GetMethodID(env, k, "openRel", "(Ljava/lang/String;)I");
    s_m_text = (*env)->GetMethodID(env, k, "textMask", "(Ljava/lang/String;IIIIII)[B");
    s_m_status = (*env)->GetMethodID(env, k, "onStatus", "(ILjava/lang/String;)V");
    s_m_rumble = (*env)->GetMethodID(env, k, "rumble", "(III)V");
    if ((*env)->ExceptionCheck(env) || !s_m_open || !s_m_text || !s_m_status || !s_m_rumble) {
        (*env)->ExceptionClear(env);
        jsx_log(JSX_LOG_ERROR, TAG, "GameBridge callbacks are missing a method");
        return 92;
    }

    for (int i = 0; i < nenv; i++) {          /* KEY=VALUE: game settings (play_settings.txt) and port switches */
        char* eq = strchr(envs[i], '=');
        if (!eq || eq == envs[i]) continue;
        *eq = 0; setenv(envs[i], eq + 1, 1); *eq = '=';
    }
    setenv("PS3_GAMEDATA_ROOT", paths[2], 1);   /* <profile>/dev_hdd0/home/00000001/savedata */

    jsx_logf(JSX_LOG_INFO, "module %s, driver %s", module, drvlabel);
    char err[512] = "";
    if (jsx_load_vulkan(drvdir, drvname, hookdir, tmpdir, err, sizeof err)) {
        api_report_status(JSX_STATUS_FATAL, err);
        return 93;
    }

    void* mod = dlopen(module, RTLD_NOW | RTLD_LOCAL);
    if (!mod) {
        snprintf(err, sizeof err, "dlopen(%s): %s", module, dlerror());
        api_report_status(JSX_STATUS_FATAL, err);
        return 94;
    }
    jsx_module_main_fn mainfn = (jsx_module_main_fn)dlsym(mod, JSX_MODULE_MAIN_SYMBOL);
    jsx_module_info_fn infofn = (jsx_module_info_fn)dlsym(mod, JSX_MODULE_INFO_SYMBOL);
    if (!mainfn || !infofn) {
        api_report_status(JSX_STATUS_FATAL, "the module does not export jsx_module_main / jsx_module_info");
        return 95;
    }
    jsx_logf(JSX_LOG_INFO, "module info: %s", infofn());

    static JsxHostApi api;
    gfx_from(env, jgfx);
    memset(&api, 0, sizeof api);
    api.size = sizeof api;
    api.version = JSX_HOST_API_VERSION;
    api.log = jsx_log;
    api.acquire_window = api_acquire_window;
    api.release_window = api_release_window;
    api.window_generation = api_window_generation;
    api.vk_get_instance_proc_addr = api_vk_gipa;
    api.driver_label = drvlabel;
    api.pad_read = api_pad_read;
    api.pad_rumble = api_pad_rumble;
    api.vfs_open = api_vfs_open;
    api.shadow_root = paths[0]; api.disc_root = paths[1]; api.hdd0_root = paths[2]; api.cache_root = paths[3];
    api.log_root = paths[4]; api.eboot_path = paths[5]; api.title_id = paths[6];
    api.gfx = &s_gfx;
    api.frame_gate = api_frame_gate;
    api.report_frame = api_report_frame;
    api.report_status = api_report_status;
    api.text_draw = api_text_draw;

    char hdd0[1100]; snprintf(hdd0, sizeof hdd0, "%s/dev_hdd0", paths[2]);
    mkdir(hdd0, 0700);
    api.hdd0_root = strdup(hdd0);

    const int rc = mainfn(&api, argc, argv);
    jsx_logf(JSX_LOG_INFO, "module returned %d", rc);
    pthread_mutex_lock(&s_log_mx);
    if (s_logf) { fclose(s_logf); s_logf = NULL; }
    pthread_mutex_unlock(&s_log_mx);
    return rc;   /* the process ends after this (the runtime keeps guest threads); the Java side calls exit */
}
