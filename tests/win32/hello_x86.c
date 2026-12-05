/*
 * PROJECT ARACHNID - M1 execution probe (32-bit x86 Windows).
 *
 * This is a harmless console program. It exists to prove, on ARM64 hardware,
 * that a real 32-bit x86 PE can be loaded, that Windows APIs resolve, that the
 * CPU translator executes x86 instructions correctly, and that stdout and the
 * process exit code survive the whole chain.
 *
 * It deliberately does nothing else: no files, no network, no registry, no
 * installation, no game code.
 *
 * Build (CI, i686-w64-mingw32-gcc):
 *   i686-w64-mingw32-gcc -O2 -municode? no -o hello_x86.exe hello_x86.c
 *
 * Expected output (exact, so the runner can assert it):
 *   arachnid-m1: hello from 32-bit x86
 *   arachnid-m1: tick=nonzero
 *   arachnid-m1: sum=5050
 *   arachnid-m1: done
 * Exit code: 42
 */

#include <windows.h>

static void emit(const char *text) {
    HANDLE out = GetStdHandle(STD_OUTPUT_HANDLE);
    DWORD written = 0;
    if (out == NULL || out == INVALID_HANDLE_VALUE) {
        return;
    }
    WriteFile(out, text, (DWORD)lstrlenA(text), &written, NULL);
}

/* Formats an unsigned value without the CRT, so the probe depends on nothing
 * beyond kernel32 and stays readable in a dependency walker. */
static void emit_uint(unsigned long value) {
    char buffer[16];
    int index = 0;
    if (value == 0) {
        emit("0");
        return;
    }
    while (value > 0 && index < (int)sizeof(buffer) - 1) {
        buffer[index++] = (char)('0' + (value % 10));
        value /= 10;
    }
    while (index-- > 0) {
        char single[2];
        single[0] = buffer[index];
        single[1] = '\0';
        emit(single);
    }
}

int main(void) {
    unsigned long sum = 0;
    int index;
    DWORD tick;

    emit("arachnid-m1: hello from 32-bit x86\r\n");

    /* A real arithmetic loop: if translation is wrong, the sum is wrong. */
    for (index = 1; index <= 100; ++index) {
        sum += (unsigned long)index;
    }
    emit("arachnid-m1: sum=");
    emit_uint(sum);
    emit("\r\n");

    /* A Windows API that must return something non-zero. */
    tick = GetTickCount();
    emit("arachnid-m1: tick=");
    if (tick != 0) {
        emit("nonzero\r\n");
    } else {
        emit("zero\r\n");
    }

    /* Pointer size check: this binary must be 32-bit at run time. */
    emit("arachnid-m1: pointer=");
    emit_uint((unsigned long)(sizeof(void *)));
    emit(" bytes\r\n");

    emit("arachnid-m1: done\r\n");
    return 42;
}
