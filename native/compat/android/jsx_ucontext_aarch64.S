// Cooperative context switch for Android arm64, see jsx_ucontext.h.
    .text
    .p2align 2

    .global jsx_swapcontext
    .type   jsx_swapcontext, %function
jsx_swapcontext:            // x0 = from, x1 = to
    stp x19, x20, [x0, #0]
    stp x21, x22, [x0, #16]
    stp x23, x24, [x0, #32]
    stp x25, x26, [x0, #48]
    stp x27, x28, [x0, #64]
    stp x29, x30, [x0, #80]
    mov x9, sp
    str x9, [x0, #96]
    stp d8,  d9,  [x0, #104]
    stp d10, d11, [x0, #120]
    stp d12, d13, [x0, #136]
    stp d14, d15, [x0, #152]
    mov x0, x1
    // fall through into jsx_setcontext
    .size jsx_swapcontext, .-jsx_swapcontext

    .global jsx_setcontext
    .type   jsx_setcontext, %function
jsx_setcontext:             // x0 = to
    ldp x19, x20, [x0, #0]
    ldp x21, x22, [x0, #16]
    ldp x23, x24, [x0, #32]
    ldp x25, x26, [x0, #48]
    ldp x27, x28, [x0, #64]
    ldp x29, x30, [x0, #80]
    ldr x9, [x0, #96]
    mov sp, x9
    ldp d8,  d9,  [x0, #104]
    ldp d10, d11, [x0, #120]
    ldp d12, d13, [x0, #136]
    ldp d14, d15, [x0, #152]
    mov x0, #0
    ret
    .size jsx_setcontext, .-jsx_setcontext

    .global jsx_getcontext
    .type   jsx_getcontext, %function
jsx_getcontext:             // saves the caller's state; resuming it returns 0 here again
    stp x19, x20, [x0, #0]
    stp x21, x22, [x0, #16]
    stp x23, x24, [x0, #32]
    stp x25, x26, [x0, #48]
    stp x27, x28, [x0, #64]
    stp x29, x30, [x0, #80]
    mov x9, sp
    str x9, [x0, #96]
    stp d8,  d9,  [x0, #104]
    stp d10, d11, [x0, #120]
    stp d12, d13, [x0, #136]
    stp d14, d15, [x0, #152]
    mov x0, #0
    ret
    .size jsx_getcontext, .-jsx_getcontext

    // First frame of a context made by jsx_makecontext:
    // x19 = entry, x20/x21 = its two 32-bit arguments, x22 = uc_link.
    .global jsx_ucontext_trampoline
    .type   jsx_ucontext_trampoline, %function
jsx_ucontext_trampoline:
    mov w0, w20
    mov w1, w21
    blr x19
    cbz x22, 1f
    mov x0, x22
    b   jsx_setcontext
1:  brk #0x1                // a context with no uc_link returned: never expected
    .size jsx_ucontext_trampoline, .-jsx_ucontext_trampoline

    .section .note.GNU-stack,"",%progbits
