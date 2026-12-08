/*
 * jsx_host_api.h -- the C ABI between the Android host (libjsxhost.so, shipped in the APK)
 * and a game module (libjsx_game_<title>.so, built on the player's own machine from the
 * player's own game files, never shipped).
 *
 * The host owns everything Android: the Activity, the Surface, the Vulkan loader or the
 * custom (Turnip) driver chosen through libadrenotools, touch/controller input, the
 * Storage Access Framework, the save profile directories and the diagnostic log.
 * The module owns the game: the statically recompiled PPU/SPU code, the ps3recomp HLE
 * runtime and its Vulkan RSX backend.
 *
 * Rules:
 *   - Plain C, no C++ types, no ownership transfer of heap memory across the boundary.
 *   - Every struct starts with `size` so either side can be newer; read only what fits.
 *   - JSX_HOST_API_VERSION changes on every incompatible change; the launcher refuses a
 *     module whose manifest names another version.
 */
#ifndef JSX_HOST_API_H
#define JSX_HOST_API_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define JSX_HOST_API_VERSION 1u

/* ---- input --------------------------------------------------------------------------
 * Buttons use the CELL_PAD_CTRL_* bit layout of libpad's 16-bit digital word
 * (the same bits the runtime's PadHostState.buttons holds):                      */
enum {
    JSX_BTN_SELECT   = 1u << 0,  JSX_BTN_L3      = 1u << 1,  JSX_BTN_R3     = 1u << 2,
    JSX_BTN_START    = 1u << 3,  JSX_BTN_UP      = 1u << 4,  JSX_BTN_RIGHT  = 1u << 5,
    JSX_BTN_DOWN     = 1u << 6,  JSX_BTN_LEFT    = 1u << 7,  JSX_BTN_L2     = 1u << 8,
    JSX_BTN_R2       = 1u << 9,  JSX_BTN_L1      = 1u << 10, JSX_BTN_R1     = 1u << 11,
    JSX_BTN_TRIANGLE = 1u << 12, JSX_BTN_CIRCLE  = 1u << 13, JSX_BTN_CROSS  = 1u << 14,
    JSX_BTN_SQUARE   = 1u << 15,
};

typedef struct JsxPadState {
    uint32_t size;
    uint32_t connected;      /* 0: no device on this port                               */
    uint32_t buttons;        /* JSX_BTN_* bits                                           */
    uint8_t  lx, ly, rx, ry; /* 0..255, 128 = centre, y grows downwards (as on the PS3)  */
    uint8_t  l2, r2;         /* analog triggers 0..255                                   */
    uint8_t  source;         /* 0 none, 1 touch overlay, 2 physical controller            */
    uint8_t  reserved;
} JsxPadState;

/* ---- graphics settings (read by the Vulkan RSX backend) ------------------------------ */
typedef struct JsxGraphicsSettings {
    uint32_t size;
    uint32_t vsync;            /* 1: FIFO; 0: MAILBOX if the driver has it, else IMMEDIATE  */
    uint32_t fps_limit;        /* presents per second, 0 = unlimited. Never slows the game:
                                  frames over the limit are dropped, not delayed            */
    uint32_t frame_pacing;     /* 1: space presents evenly on the limit's period            */
    uint32_t aspect;           /* 0: keep the game's 16:9 (letterbox on 16:10), 1: 4:3      */
    uint32_t upscale_filter;   /* 0: linear, 1: nearest (final blit to the screen)         */
    uint32_t post_aa;          /* 0: off, 1: FXAA on the final image                        */
    uint32_t anisotropy;       /* 1, 2, 4, 8, 16 (clamped to the device limit)             */
    uint32_t force_linear;     /* 1: linear min/mag filtering for every guest texture       */
    uint32_t pipeline_cache;   /* 1: keep a VkPipelineCache + SPIR-V cache on disk         */
    uint32_t show_overlay;     /* 1: FPS / frame time overlay (drawn by the host UI)       */
    uint32_t game_shadows;     /* game option pass-through: 0 low, 1 normal (jsp settings) */
    uint32_t game_effects;     /* game option pass-through: 0 reduced, 1 normal            */
    uint32_t internal_scale;   /* 1 only: other values are refused (not implemented)        */
} JsxGraphicsSettings;

/* ---- frame statistics, pushed by the module once per present ------------------------- */
typedef struct JsxFrameStats {
    uint32_t size;
    uint32_t presented;        /* 1 if this flip reached the screen, 0 if dropped by limit */
    double   cpu_frame_ms;     /* time since the previous flip                             */
    double   gpu_wait_ms;      /* time the present waited for the GPU                     */
    uint32_t draws;            /* guest draw calls in the frame                            */
    uint32_t pipelines_built;  /* pipelines created in the frame (shader-compile hitches)  */
} JsxFrameStats;

typedef struct JsxDirEntry {
    const char* name;
    uint64_t    size;
    int         is_dir;
} JsxDirEntry;

enum { JSX_LOG_DEBUG = 3, JSX_LOG_INFO = 4, JSX_LOG_WARN = 5, JSX_LOG_ERROR = 6 };

enum {               /* report_status codes */
    JSX_STATUS_BOOTING = 1,      /* module entered                                     */
    JSX_STATUS_RENDERER_UP = 2,  /* Vulkan device + swapchain created                  */
    JSX_STATUS_FIRST_FRAME = 3,  /* first frame presented: the driver trial passed     */
    JSX_STATUS_FATAL = 100,      /* unrecoverable: message says which component        */
};

typedef struct JsxHostApi {
    uint32_t size;
    uint32_t version;                          /* JSX_HOST_API_VERSION */

    /* log: one line, no trailing newline needed. stdout/stderr are captured as well. */
    void (*log)(int level, const char* tag, const char* msg);

    /* Window. acquire blocks until a surface exists (or returns NULL when the activity
     * is finishing); returns an ANativeWindow* the module may use until it calls
     * release_window. When window_generation() differs from the value returned by
     * acquire, the surface is gone or replaced: the module destroys its swapchain and
     * VkSurfaceKHR, calls release_window, and acquires again. */
    void*    (*acquire_window)(uint32_t* width, uint32_t* height, uint32_t* generation);
    void     (*release_window)(void* window);
    uint32_t (*window_generation)(void);

    /* Vulkan entry point of the driver the player chose (system loader, or a custom
     * driver loaded through libadrenotools in this process). Never NULL once the
     * module is started. */
    void* (*vk_get_instance_proc_addr)(void);
    const char* driver_label;                  /* "system" or the package name/version */

    /* Input: copy of the merged touch/controller state for `port` (0..3). */
    void (*pad_read)(uint32_t port, JsxPadState* out);
    void (*pad_rumble)(uint32_t port, uint8_t small_motor, uint8_t large_motor);

    /* Game files (read-only, Storage Access Framework). `rel` is relative to the game
     * folder root the player picked, '/' separated. vfs_open returns a file descriptor
     * the caller owns (close() it), or -1 with errno set. */
    int (*vfs_open)(const char* rel);

    /* Paths inside the app's private storage (absolute, no trailing slash). */
    const char* shadow_root;     /* the prepared mirror: real directories, sparse files of
                                    the right sizes; an open() of a file under it is served
                                    by vfs_open of the same relative path               */
    const char* disc_root;       /* <shadow_root>/<the folder that holds PS3_GAME>        */
    const char* hdd0_root;       /* the active save profile's dev_hdd0                    */
    const char* cache_root;      /* shader / pipeline caches                             */
    const char* log_root;        /* diagnostic logs                                       */
    const char* eboot_path;      /* <shadow path> of the decrypted EBOOT.elf              */
    const char* title_id;        /* e.g. BLUS31519                                        */

    const JsxGraphicsSettings* gfx;

    /* Lifecycle. frame_gate is called once per flip by the renderer; it blocks while the
     * activity is in the background and returns 1 when the module should exit. */
    int  (*frame_gate)(void);
    void (*report_frame)(const JsxFrameStats* stats);
    void (*report_status)(int code, const char* message);

    /* Text for the port's own overlays (the glue draws them with GDI on Windows; the
     * module's GDI subset, native/compat/win/jsx_gdi.cpp, calls this). Draws UTF-16
     * `text` into the 32-bit top-down BGRX bitmap `bits` (w x h), inside the rectangle
     * l,t,r,b, with Android's default sans-serif typeface at `cell_px` (the font's cell
     * height, as CreateFont's positive height), `weight` 100..900, colour 0x00BBGGRR
     * (COLORREF), `align` 0 left, 1 centre, 2 right, `valign` 0 top, 1 centre, 2 bottom.
     * Leaves pixels outside the glyphs untouched (TRANSPARENT background). May be NULL. */
    void (*text_draw)(uint32_t* bits, int w, int h, const uint16_t* text, int len,
                      int cell_px, int weight, uint32_t colorref,
                      int l, int t, int r, int b, int align, int valign);
} JsxHostApi;

/* Exported by every module. argv[0] is the module name; the rest come from the launch
 * request. Returns the process exit code. */
typedef int (*jsx_module_main_fn)(const JsxHostApi* api, int argc, char** argv);
#define JSX_MODULE_MAIN_SYMBOL "jsx_module_main"

/* Exported by every module: a static string, JSON, describing the module (title id,
 * region, api version, hashes of the inputs it was built from). */
typedef const char* (*jsx_module_info_fn)(void);
#define JSX_MODULE_INFO_SYMBOL "jsx_module_info"

/* Inside a module: the host API, valid once jsx_module_main has been entered. */
extern const JsxHostApi* g_jsx_host;

#ifdef __cplusplus
}
#endif
#endif /* JSX_HOST_API_H */
