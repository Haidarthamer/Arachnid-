/*
 * PROJECT ARACHNID - translator probe (x86-64 Linux ELF).
 *
 * Box64 translates x86-64 to ARM64. This program is the smallest thing that
 * proves the translation really happened: it does arithmetic, reads a clock,
 * writes to stdout and returns a distinctive exit code. It is compiled static so
 * the translator does not depend on the guest's dynamic loader.
 *
 * Build: gcc -O2 -static -o hello_x86_64 hello_x86_64.c
 * Exit code: 42
 */
#include <stdio.h>
#include <time.h>

int main(void) {
    unsigned long sum = 0;
    int i;
    for (i = 1; i <= 100; ++i) sum += (unsigned long)i;
    printf("arachnid-m1: hello from x86-64\n");
    printf("arachnid-m1: sum=%lu\n", sum);
    printf("arachnid-m1: pointer=%zu bytes\n", sizeof(void *));
    printf("arachnid-m1: clock=%s", (time(NULL) > 0) ? "nonzero\n" : "zero\n");
    fflush(stdout);
    printf("arachnid-m1: done\n");
    return 42;
}
