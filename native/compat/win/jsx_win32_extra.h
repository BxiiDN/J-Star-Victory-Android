/*
 * jsx_win32_extra.h -- the few Win32 names the jsp-vs-ex glue uses that the toolkit's
 * runtime/platform/win32_compat.h does not provide, for the Android build only.
 *
 * Everything here is either a direct POSIX equivalent (_putenv_s, _stricmp,
 * _byteswap_ulong, GetLocalTime, GetProcessIoCounters from /proc/self/io) or an
 * honest "not available" answer for Windows-only diagnostics (no foreground window,
 * no module handle, no stack capture). Nothing in here emulates guest code.
 */
#ifndef JSX_WIN32_EXTRA_H
#define JSX_WIN32_EXTRA_H

#if defined(__ANDROID__)
#include "win32_compat.h"
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <time.h>
#include <sys/time.h>

#ifdef __cplusplus
extern "C" {
#endif

/* _putenv_s(name, "") removes the variable on Windows. */
static inline int jsx_putenv_s(const char* k, const char* v)
{
    if (!v || !*v) return unsetenv(k);
    return setenv(k, v, 1);
}
#ifndef _putenv_s
#define _putenv_s(k, v) jsx_putenv_s((k), (v))
#endif
#ifndef _putenv
#define _putenv(s) putenv((char*)(s))
#endif
#ifndef _stricmp
#define _stricmp(a, b) strcasecmp((a), (b))
#endif
#ifndef _strnicmp
#define _strnicmp(a, b, n) strncasecmp((a), (b), (n))
#endif
#ifndef _byteswap_ulong
#define _byteswap_ulong(x) __builtin_bswap32((uint32_t)(x))
#endif
#ifndef _byteswap_ushort
#define _byteswap_ushort(x) __builtin_bswap16((uint16_t)(x))
#endif
#ifndef _byteswap_uint64
#define _byteswap_uint64(x) __builtin_bswap64((uint64_t)(x))
#endif

/* GetModuleHandleA(NULL) and RtlCaptureStackBackTrace: the toolkit's POSIX shims
 * (dladdr; an empty stack on bionic, which has no backtrace(3) before API 33). */
#ifdef __cplusplus
}
#endif
#include "win32_backtrace.h"
#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    WORD wYear, wMonth, wDayOfWeek, wDay, wHour, wMinute, wSecond, wMilliseconds;
} SYSTEMTIME;
static inline void GetLocalTime(SYSTEMTIME* t)
{
    struct timeval tv; gettimeofday(&tv, NULL);
    time_t s = tv.tv_sec; struct tm tm; localtime_r(&s, &tm);
    t->wYear = (WORD)(tm.tm_year + 1900); t->wMonth = (WORD)(tm.tm_mon + 1); t->wDayOfWeek = (WORD)tm.tm_wday;
    t->wDay = (WORD)tm.tm_mday; t->wHour = (WORD)tm.tm_hour; t->wMinute = (WORD)tm.tm_min;
    t->wSecond = (WORD)tm.tm_sec; t->wMilliseconds = (WORD)(tv.tv_usec / 1000);
}

/* Read counters of this process (feat_model_preview: "is the model still loading"). */
typedef struct {
    ULONGLONG ReadOperationCount, WriteOperationCount, OtherOperationCount;
    ULONGLONG ReadTransferCount, WriteTransferCount, OtherTransferCount;
} IO_COUNTERS;
static inline BOOL GetProcessIoCounters(HANDLE h, IO_COUNTERS* io)
{
    (void)h;
    memset(io, 0, sizeof *io);
    FILE* f = fopen("/proc/self/io", "r");
    if (!f) return FALSE;
    char k[32]; unsigned long long v;
    while (fscanf(f, "%31[^:]: %llu\n", k, &v) == 2) {
        if (!strcmp(k, "syscr")) io->ReadOperationCount = v;
        else if (!strcmp(k, "syscw")) io->WriteOperationCount = v;
        else if (!strcmp(k, "rchar")) io->ReadTransferCount = v;
        else if (!strcmp(k, "wchar")) io->WriteTransferCount = v;
    }
    fclose(f);
    return TRUE;
}

#ifdef __cplusplus
}
#endif
#include "jsx_gdi.h"

/* Keyboard and desktop windows: none in the game process (touch and pads only). */
#ifndef VK_F9
#define VK_F9 0x78
#endif
static inline short GetAsyncKeyState(int vk) { (void)vk; return 0; }
static inline void* GetForegroundWindow(void) { return NULL; }
static inline DWORD GetWindowThreadProcessId(void* wnd, DWORD* pid) { (void)wnd; if (pid) *pid = 0; return 0; }
#endif /* __ANDROID__ */
#endif /* JSX_WIN32_EXTRA_H */
