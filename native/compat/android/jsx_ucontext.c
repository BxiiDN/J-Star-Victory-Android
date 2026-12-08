#include "jsx_ucontext.h"
#include <stdarg.h>
#include <string.h>

void jsx_ucontext_trampoline(void);

void jsx_makecontext(jsx_ucontext* uc, void (*fn)(void), int argc, ...)
{
    uint64_t a[2] = { 0, 0 };
    va_list ap;
    va_start(ap, argc);
    for (int i = 0; i < argc && i < 2; i++) a[i] = (uint64_t)va_arg(ap, unsigned);
    va_end(ap);
    jsx_stack st = uc->uc_stack;
    jsx_ucontext* link = uc->uc_link;
    memset(uc->gpr, 0, sizeof uc->gpr);
    memset(uc->fpr, 0, sizeof uc->fpr);
    uc->uc_stack = st;
    uc->uc_link = link;
    uintptr_t top = ((uintptr_t)st.ss_sp + st.ss_size) & ~(uintptr_t)15;
    uc->gpr[0]  = (uint64_t)(uintptr_t)fn;       /* x19 */
    uc->gpr[1]  = a[0];                          /* x20 */
    uc->gpr[2]  = a[1];                          /* x21 */
    uc->gpr[3]  = (uint64_t)(uintptr_t)link;     /* x22 */
    uc->gpr[10] = 0;                             /* x29: end of the frame chain */
    uc->gpr[11] = (uint64_t)(uintptr_t)jsx_ucontext_trampoline;   /* x30 */
    uc->gpr[12] = (uint64_t)top;                 /* sp */
}
