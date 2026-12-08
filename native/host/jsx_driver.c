/*
 * jsx_driver.c -- custom Vulkan driver loading (Turnip / Mesa, or a vendor package) through libadrenotools
 * (BSD-2-Clause, github.com/bylaws/libadrenotools): it loads the driver's .so into this process's linker namespace
 * in place of the system Vulkan driver. Needs the APK's native libraries extracted (hook libraries in
 * nativeLibraryDir) and a writable tmp dir. No root.
 */
#include "jsx_host_internal.h"
#include <adrenotools/driver.h>
#include <dlfcn.h>
#include <stdio.h>
#include <string.h>

void* jsx_adrenotools_open(const char* driver_dir, const char* driver_name, const char* hook_dir, const char* tmp_dir)
{
    char dir[1024];
    snprintf(dir, sizeof dir, "%s/", driver_dir);   /* adrenotools concatenates dir + name */
    char tmp[1024];
    snprintf(tmp, sizeof tmp, "%s/", tmp_dir);
    char hook[1024];
    snprintf(hook, sizeof hook, "%s/", hook_dir);
    void* h = adrenotools_open_libvulkan(RTLD_NOW, ADRENOTOOLS_DRIVER_CUSTOM, tmp, hook, dir, driver_name, NULL, NULL);
    jsx_logf(4, "adrenotools: %s%s -> %s", dir, driver_name, h ? "loaded" : "FAILED");
    return h;
}
