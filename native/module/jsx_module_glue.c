/*
 * jsx_module_glue.c -- linked into every game module (and the diagnostic module).
 *
 *  - holds g_jsx_host, the host API table the module was started with;
 *  - serves the game folder through the Storage Access Framework: the launcher prepared
 *    a mirror of the folder in private storage (real directories, sparse files of the
 *    right sizes, so stat/opendir/readdir work unchanged) and every open() of a file
 *    under that mirror is answered with a descriptor of the real file from the host
 *    (link-time --wrap of open/open64/openat/fopen/fopen64/__open_2, see the CMake of
 *    the module). Nothing is copied and the player's files are opened read-only;
 *  - routes stdout/stderr lines of the runtime into the host log;
 *  - exports jsx_module_main, which sets the runtime's environment from the host API
 *    and calls the title's own entry (jsx_title_main, the renamed main() of the port).
 */
#define _GNU_SOURCE
#include "jsx_host_api.h"

#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

const JsxHostApi* g_jsx_host = NULL;

/* ---------------------------------------------------------------------------------------
 * SAF-backed open()
 * -------------------------------------------------------------------------------------*/
int   __real_open(const char* path, int flags, ...);
int   __real_open64(const char* path, int flags, ...);
int   __real_openat(int dirfd, const char* path, int flags, ...);
int   __real___open_2(const char* path, int flags);
FILE* __real_fopen(const char* path, const char* mode);
FILE* __real_fopen64(const char* path, const char* mode);

static size_t s_shadow_len;

/* The path relative to the mirror root when `path` names something under it, else NULL.
 * Accepts "//" and "/./" runs the runtime sometimes produces when joining paths. */
static const char* jsx_shadow_rel(const char* path, char* buf, size_t bufsz)
{
    if (!g_jsx_host || !g_jsx_host->shadow_root || !path) return NULL;
    if (!s_shadow_len) s_shadow_len = strlen(g_jsx_host->shadow_root);
    if (strncmp(path, g_jsx_host->shadow_root, s_shadow_len) != 0) return NULL;
    const char* p = path + s_shadow_len;
    if (*p != '/' && *p != '\0') return NULL;
    size_t o = 0;
    while (*p) {
        while (*p == '/') p++;
        if (p[0] == '.' && (p[1] == '/' || p[1] == '\0')) { p++; continue; }
        if (!*p) break;
        if (o && o < bufsz - 1) buf[o++] = '/';
        while (*p && *p != '/' && o < bufsz - 1) buf[o++] = *p++;
        if (o >= bufsz - 1) return NULL;
    }
    buf[o] = '\0';
    return buf;
}

/* -1 with errno when the call is for the mirror and cannot be served, -2 when it is not
 * for the mirror at all (the caller falls through to libc). */
static int jsx_shadow_open(const char* path, int flags)
{
    char rel[1024];
    if (!jsx_shadow_rel(path, rel, sizeof rel)) return -2;
    struct stat st;
    /* A directory of the mirror is a real directory: let libc open it (O_DIRECTORY,
     * opendir via open). */
    if (stat(path, &st) == 0 && S_ISDIR(st.st_mode)) return -2;
    if ((flags & O_ACCMODE) != O_RDONLY || (flags & (O_CREAT | O_TRUNC | O_APPEND))) {
        /* The game folder is the player's: never written. A PS3 title cannot write to
         * its disc either, so this only fires on a runtime bug. */
        if (g_jsx_host->log) g_jsx_host->log(JSX_LOG_WARN, "vfs", "write to the game folder refused");
        errno = EROFS;
        return -1;
    }
    int fd = g_jsx_host->vfs_open(rel);
    if (fd < 0 && errno == 0) errno = ENOENT;
    if (fd >= 0 && (flags & O_CLOEXEC)) fcntl(fd, F_SETFD, FD_CLOEXEC);
    return fd;
}

static int jsx_mode_arg(int flags, va_list ap)
{
    return (flags & O_CREAT) ? va_arg(ap, int) : 0;
}

int __wrap_open(const char* path, int flags, ...)
{
    va_list ap; va_start(ap, flags); int mode = jsx_mode_arg(flags, ap); va_end(ap);
    int r = jsx_shadow_open(path, flags);
    if (r != -2) return r;
    return __real_open(path, flags, mode);
}

int __wrap_open64(const char* path, int flags, ...)
{
    va_list ap; va_start(ap, flags); int mode = jsx_mode_arg(flags, ap); va_end(ap);
    int r = jsx_shadow_open(path, flags);
    if (r != -2) return r;
    return __real_open64(path, flags, mode);
}

int __wrap___open_2(const char* path, int flags)
{
    int r = jsx_shadow_open(path, flags);
    if (r != -2) return r;
    return __real___open_2(path, flags);
}

int __wrap_openat(int dirfd, const char* path, int flags, ...)
{
    va_list ap; va_start(ap, flags); int mode = jsx_mode_arg(flags, ap); va_end(ap);
    if (path && path[0] == '/') {
        int r = jsx_shadow_open(path, flags);
        if (r != -2) return r;
    }
    return __real_openat(dirfd, path, flags, mode);
}

static FILE* jsx_shadow_fopen(const char* path, const char* mode, int* handled)
{
    char rel[1024];
    *handled = 0;
    if (!jsx_shadow_rel(path, rel, sizeof rel)) return NULL;
    struct stat st;
    if (stat(path, &st) == 0 && S_ISDIR(st.st_mode)) return NULL;
    *handled = 1;
    if (!mode || mode[0] != 'r' || strchr(mode, '+')) { errno = EROFS; return NULL; }
    int fd = jsx_shadow_open(path, O_RDONLY);
    if (fd < 0) return NULL;
    FILE* f = fdopen(fd, "rb");
    if (!f) close(fd);
    return f;
}

FILE* __wrap_fopen(const char* path, const char* mode)
{
    int handled; FILE* f = jsx_shadow_fopen(path, mode, &handled);
    return handled ? f : __real_fopen(path, mode);
}

FILE* __wrap_fopen64(const char* path, const char* mode)
{
    int handled; FILE* f = jsx_shadow_fopen(path, mode, &handled);
    return handled ? f : __real_fopen64(path, mode);
}

/* ---------------------------------------------------------------------------------------
 * stdout / stderr -> host log
 * -------------------------------------------------------------------------------------*/
#include <pthread.h>

static int s_log_pipe[2] = { -1, -1 };

static void* jsx_log_pump(void* arg)
{
    (void)arg;
    char buf[4096]; size_t used = 0;
    for (;;) {
        ssize_t n = read(s_log_pipe[0], buf + used, sizeof buf - 1 - used);
        if (n <= 0) break;
        used += (size_t)n;
        size_t start = 0;
        for (size_t i = 0; i < used; i++) {
            if (buf[i] == '\n') {
                buf[i] = '\0';
                if (g_jsx_host && g_jsx_host->log) g_jsx_host->log(JSX_LOG_INFO, "game", buf + start);
                start = i + 1;
            }
        }
        if (start == 0 && used == sizeof buf - 1) {           /* a line longer than the buffer */
            buf[used] = '\0';
            if (g_jsx_host && g_jsx_host->log) g_jsx_host->log(JSX_LOG_INFO, "game", buf);
            used = 0;
        } else if (start) {
            memmove(buf, buf + start, used - start);
            used -= start;
        }
    }
    return NULL;
}

static void jsx_capture_stdio(void)
{
    if (pipe(s_log_pipe) != 0) return;
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IOLBF, 0);
    dup2(s_log_pipe[1], 1);
    dup2(s_log_pipe[1], 2);
    pthread_t t;
    if (pthread_create(&t, NULL, jsx_log_pump, NULL) == 0) pthread_detach(t);
}

/* ---------------------------------------------------------------------------------------
 * Entry
 * -------------------------------------------------------------------------------------*/
extern int jsx_title_main(int argc, char** argv);      /* the port's main(), renamed       */
extern const char* jsx_title_module_info(void);         /* generated per module (JSON)      */

static void jsx_setenv_path(const char* name, const char* base, const char* tail)
{
    char p[1024];
    snprintf(p, sizeof p, "%s%s", base ? base : "", tail ? tail : "");
    setenv(name, p, 1);
}

__attribute__((visibility("default")))
const char* jsx_module_info(void) { return jsx_title_module_info(); }

__attribute__((visibility("default")))
int jsx_module_main(const JsxHostApi* api, int argc, char** argv)
{
    if (!api || api->version != JSX_HOST_API_VERSION || api->size < sizeof(JsxHostApi)) {
        return 90;   /* the launcher checks the manifest first; this is the last guard */
    }
    g_jsx_host = api;
    jsx_capture_stdio();
    api->report_status(JSX_STATUS_BOOTING, "module entered");

    /* The runtime's configuration is environment-driven (ps3recomp convention). */
    setenv("PS3_VFS_ROOT", api->disc_root, 1);          /* /dev_bdvd                        */
    setenv("PS3_HDD0_ROOT", api->hdd0_root, 1);         /* /dev_hdd0 (the save profile)      */
    setenv("PS3_TITLE_ID", api->title_id ? api->title_id : "", 1);
    setenv("PS3RECOMP_VK_WINDOW", "1", 1);              /* present to the Android surface    */
    setenv("PS3RECOMP_VK_GUEST_PROGRAMS", "1", 1);      /* the title's own shaders (glslang) */
    setenv("PS3RECOMP_RSX_VULKAN", "1", 1);
    /* ps3recomp's debug switch that routes un-lifted SPU thread groups to the interpreter: closed here so no
     * environment can turn it on (the AOT-only dispatcher would stop the game anyway; see jsx_spu_aot_only.c). */
    unsetenv("RD_SPU_INTERP");
    unsetenv("RD_SPU_INTERP_ASYNC");
    if (api->gfx && api->gfx->pipeline_cache) jsx_setenv_path("PS3RECOMP_SPIRV_CACHE", api->cache_root, "/spirv");
    else unsetenv("PS3RECOMP_SPIRV_CACHE");
    if (api->eboot_path) setenv("PS3_EBOOT", api->eboot_path, 1);

    /* Relative runtime paths ("gamedata/...") land in the save profile, never in the APK
     * or the game folder. */
    if (api->hdd0_root) {
        char cwd[1024]; snprintf(cwd, sizeof cwd, "%s/..", api->hdd0_root);
        if (chdir(cwd) != 0) api->log(JSX_LOG_WARN, "module", "chdir to the profile failed");
    }
    return jsx_title_main(argc, argv);
}
