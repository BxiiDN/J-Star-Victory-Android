/* jsx_ucontext.h -- getcontext/makecontext/swapcontext/setcontext for Android arm64.
 *
 * Bionic has the ucontext_t type (for signal handlers) but none of the four functions.
 * cellFiber (ps3recomp libs/spurs/cellFiber.c) only needs cooperative switching between
 * a scheduler and fibers on their own host stacks, which is the AArch64 procedure-call
 * standard's callee-saved state: x19-x30, sp and d8-d15. jsx_ucontext_aarch64.S does the
 * switch; makecontext is C. No signal mask is saved (cellFiber never relies on one). */
#pragma once
#include <stddef.h>
#include <stdint.h>

#if !defined(__aarch64__)
#error "jsx_ucontext.h is the arm64 implementation"
#endif

typedef struct jsx_stack {
    void*  ss_sp;
    int    ss_flags;
    size_t ss_size;
} jsx_stack;

typedef struct jsx_ucontext {
    uint64_t gpr[13];              /* x19..x28, x29 (fp), x30 (lr), sp   -- offsets 0..96   */
    uint64_t fpr[8];               /* d8..d15                            -- offsets 104..160 */
    jsx_stack uc_stack;            /* offset 168                                             */
    struct jsx_ucontext* uc_link;  /* offset 192                                             */
} jsx_ucontext;

#ifdef __cplusplus
extern "C" {
#endif
int  jsx_getcontext(jsx_ucontext* uc);
int  jsx_setcontext(const jsx_ucontext* uc);
int  jsx_swapcontext(jsx_ucontext* from, const jsx_ucontext* to);
void jsx_makecontext(jsx_ucontext* uc, void (*fn)(void), int argc, ...);
#ifdef __cplusplus
}
#endif

#define ucontext_t  jsx_ucontext
#define getcontext  jsx_getcontext
#define setcontext  jsx_setcontext
#define swapcontext jsx_swapcontext
#define makecontext jsx_makecontext
