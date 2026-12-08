/* jsx_module_info.c -- the module's identity as JSON (see jsx_host_api.h,
 * JSX_MODULE_INFO_SYMBOL). jsx_module_info_gen.h is written at configure time from
 * the manifest tools/module/build_game_module.py makes. */
#include "jsx_module_info_gen.h"

const char* jsx_title_module_info(void) { return JSX_MODULE_INFO_JSON; }
