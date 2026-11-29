#include <errno.h>
#include <spawn.h>
#include <stdio.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;

// Starts argv[1..] from a bionic process with posix_spawn, then with execvp in a fork.
int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: %s <program> [args...]\n", argv[0]);
        return 2;
    }
    pid_t pid;
    int status = 0;
    int err = posix_spawn(&pid, argv[1], NULL, NULL, argv + 1, environ);
    if (err == 0) waitpid(pid, &status, 0);
    printf("bionic posix_spawn err=%d rc=%d\n", err, err ? -1 : WEXITSTATUS(status));

    fflush(stdout);
    pid = fork();
    if (pid == 0) {
        execvp(argv[1], argv + 1);
        printf("bionic execvp failed: %s\n", strerror(errno));
        _exit(127);
    }
    waitpid(pid, &status, 0);
    printf("bionic execvp rc=%d\n", WEXITSTATUS(status));
    return 0;
}
