/*
 * jsx_spu_aot_only.c -- replaces ps3recomp's runtime/spu/spu_interp.c in Android builds.
 *
 * ps3recomp keeps an SPU interpreter as a "correctness floor": when an SPU program, a
 * job overlay or a runtime-generated stub has no lifted (statically recompiled) body,
 * it interprets the local-store bytes. This port does not allow that: every SPU path
 * must be native ARM64 code produced before the game runs. So this file provides the
 * interpreter's symbols with no interpreter behind them. Reaching one of them stops the
 * game with a report that names the SPU image and local-store address, so the missing
 * lift can be added to the module build (tools/module/build_game_module.py) instead of
 * being emulated at run time.
 *
 * spu_smc_microstep (spu_channels.c), the small stub stepper, is disabled by the
 * android patch series the same way (PS3RECOMP_NO_SPU_INTERP).
 */
#include "spu_interp.h"
#include "jsx_host_api.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* Symbols other runtime files reference (kept so the runtime links unchanged). */
uint32_t g_spu_pending_evt[3];
int      g_spu_pending_evt_valid;
uint32_t g_spu_interp_last_pc = 0;
uint64_t g_spu_interp_steps   = 0;

void spu_trace_call(uint32_t from, uint32_t to) { (void)from; (void)to; }
void spu_trace_dump(uint32_t at) { (void)at; }

__attribute__((noreturn))
void jsx_aot_missing(const char* component, int image, uint32_t addr, const char* why)
{
    char msg[512];
    snprintf(msg, sizeof msg,
             "%s code without a native (statically recompiled) body: image %d, address 0x%05X (%s). "
             "This build has no interpreter by design; add this code to the module's lift and rebuild the module.",
             component, image, addr, why ? why : "");
    fprintf(stderr, "[aot] FATAL %s\n", msg);
    fflush(stderr);
    if (g_jsx_host && g_jsx_host->report_status) g_jsx_host->report_status(JSX_STATUS_FATAL, msg);
    abort();
}

/* The interpreter entry points, AOT-only: they run the lifted function at the address
 * (what the interpreter itself does when it reaches a lifted address) and stop the game
 * when there is none. */
static uint32_t jsx_run_lifted_or_die(spu_context* ctx, uint32_t lsa, const char* who)
{
    lsa &= 0x3FFFC;
    spu_lifted_fn fn = ctx ? spu_lifted_lookup(ctx, lsa) : NULL;
    if (!fn) jsx_aot_missing("SPU", ctx ? ctx->image_id : -1, lsa, who);
    ctx->pc = lsa;
    fn(ctx);
    return ctx->pc;
}

uint32_t spu_interp_run(spu_context* ctx, uint32_t start_lsa)
{
    return jsx_run_lifted_or_die(ctx, start_lsa, "spu_interp_run");
}

uint32_t spu_interp_run_until(spu_context* ctx, uint32_t start_lsa, uint32_t stop_lsa)
{
    (void)stop_lsa;
    return jsx_run_lifted_or_die(ctx, start_lsa, "spu_interp_run_until");
}

void spu_dispatch(spu_context* ctx, uint32_t target)
{
    target &= 0x3FFFC;
    spu_lifted_fn fn = spu_lifted_lookup(ctx, target);
    if (fn) { ctx->pc = target; fn(ctx); return; }
    jsx_aot_missing("SPU", ctx ? ctx->image_id : -1, target, "computed branch to an address with no lifted function");
}
