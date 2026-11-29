#include <stdio.h>
#include <unistd.h>

int main(int argc, char **argv) {
    printf("spike_hello: pid=%d uid=%d exe=%s\n", getpid(), getuid(), argv[0]);
    return 0;
}
