/* jsx_host_internal.h -- shared between the files of libjsxhost.so. */
#ifndef JSX_HOST_INTERNAL_H
#define JSX_HOST_INTERNAL_H
#include <jni.h>
#include <stddef.h>

JNIEnv* jsx_env(void);
void jsx_log(int level, const char* tag, const char* msg);
void jsx_logf(int level, const char* fmt, ...);

/* jsx_driver.c: libadrenotools (custom driver) */
void* jsx_adrenotools_open(const char* driver_dir, const char* driver_name, const char* hook_dir, const char* tmp_dir);

/* jsx_host.c */
int   jsx_load_vulkan(const char* driver_dir, const char* driver_name, const char* hook_dir, const char* tmp_dir,
                      char* err, size_t errn);
void* jsx_vk_gipa(void);
#endif
