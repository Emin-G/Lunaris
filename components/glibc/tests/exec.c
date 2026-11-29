#define _GNU_SOURCE
#include <spawn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;

static int wait_rc(pid_t pid) {
    int status = 0;
    waitpid(pid, &status, 0);
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

int main(int argc, char **argv) {
    if (argc > 1 && strcmp(argv[1], "child") == 0) {
        printf("  child: argv0=%s argc=%d last=%s\n", argv[0], argc, argv[argc - 1]);
        return 7;
    }
    const char *self = argc > 0 ? argv[0] : "?";
    fflush(stdout);

    pid_t pid = fork();
    if (pid == 0) {
        char *args[] = {"spike_exec_child", "child", "via execv", NULL};
        execv(getenv("SPIKE_SELF"), args);
        perror("execv");
        _exit(127);
    }
    printf("%-14s rc=%d (expect 7)\n", "execv", wait_rc(pid));

    char *sargs[] = {"spike_exec_spawn", "child", "via posix_spawn", NULL};
    int err = posix_spawn(&pid, getenv("SPIKE_SELF"), NULL, NULL, sargs, environ);
    printf("%-14s err=%d rc=%d (expect 7)\n", "posix_spawn", err, err ? -1 : wait_rc(pid));

    char cmd[512];
    snprintf(cmd, sizeof cmd, "%s child 'via system()'", getenv("SPIKE_SELF"));
    int rc = system(cmd);
    printf("%-14s rc=%d (expect 7)\n", "system", WIFEXITED(rc) ? WEXITSTATUS(rc) : -1);

    rc = system("echo '  bionic sh ok'; exit 3");
    printf("%-14s rc=%d (expect 3)\n", "bionic", WIFEXITED(rc) ? WEXITSTATUS(rc) : -1);
    printf("%-14s %s\n", "self", self);
    return 0;
}
