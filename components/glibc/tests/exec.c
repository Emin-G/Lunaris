#define _GNU_SOURCE
#include <spawn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

// Exercises exec redirection.  Env: SPIKE_SELF (this program), optional
// SPIKE_SCRIPT (#! script in the data dir) and SPIKE_BIONIC (bionic program
// in the data dir).  "exec bench N" times N spawns.

extern char **environ;

static int wait_rc(pid_t pid) {
    int status = 0;
    waitpid(pid, &status, 0);
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

static int spawn(const char *path, char **args) {
    pid_t pid;
    int err = posix_spawn(&pid, path, NULL, NULL, args, environ);
    return err ? -err : wait_rc(pid);
}

static void report(const char *name, int rc, int want) {
    printf("%-16s %s (rc=%d want=%d)\n", name, rc == want ? "ok" : "FAIL", rc, want);
}

static double bench(const char *path, char **args, int n) {
    struct timespec a, b;
    clock_gettime(CLOCK_MONOTONIC, &a);
    for (int i = 0; i < n; i++) spawn(path, args);
    clock_gettime(CLOCK_MONOTONIC, &b);
    return ((b.tv_sec - a.tv_sec) * 1e6 + (b.tv_nsec - a.tv_nsec) / 1e3) / n;
}

int main(int argc, char **argv) {
    const char *self = getenv("SPIKE_SELF");
    const char *hook = getenv("LUNARIS_EXEC_HOOK");
    if (argc > 1 && strcmp(argv[1], "child") == 0) {
        if (argc > 2 && strcmp(argv[2], "quiet") == 0) return 7;
        const char *pre = getenv("LD_PRELOAD");
        printf("  child %-12s argv0=%s preload=%s\n", argc > 2 ? argv[2] : "",
               argv[0], pre && hook && strstr(pre, hook) ? "hook" : pre ? pre : "-");
        return 7;
    }
    if (argc > 2 && strcmp(argv[1], "system") == 0) {
        int rc = system(argv[2]);
        return WIFEXITED(rc) ? WEXITSTATUS(rc) : 128;
    }
    if (self == NULL) {
        fprintf(stderr, "SPIKE_SELF not set\n");
        return 2;
    }
    if (argc > 2 && strcmp(argv[1], "bench") == 0) {
        int n = atoi(argv[2]);
        char *t[] = {"true", NULL};
        char *c[] = {"exec", "child", "quiet", NULL};
        double us_true = bench("/system/bin/true", t, n);
        double us_self = bench(self, c, n);
        printf("spawn /system/bin/true  %.0f us\n", us_true);
        printf("spawn glibc via loader  %.0f us\n", us_self);
        return 0;
    }

    char *want = realpath(self, NULL);
    const char *links[] = {"/proc/self/exe", "/proc/thread-self/exe"};
    for (int i = 0; i < 2; i++) {
        char *got = realpath(links[i], NULL);
        printf("%-21s %s (%s)\n", links[i], got && want && !strcmp(got, want) ? "ok" : "FAIL",
               got ? got : "-");
        free(got);
    }
    free(want);

    fflush(stdout);
    pid_t pid = fork();
    if (pid == 0) {
        char *args[] = {"exec_child", "child", "execv", NULL};
        execv(self, args);
        _exit(127);
    }
    report("execv", wait_rc(pid), 7);

    char *sargs[] = {"exec_spawn", "child", "posix_spawn", NULL};
    report("posix_spawn", spawn(self, sargs), 7);

    char cmd[512];
    snprintf(cmd, sizeof cmd, "%s child system", self);
    int rc = system(cmd);
    report("system->sh->glibc", WIFEXITED(rc) ? WEXITSTATUS(rc) : -1, 7);

    rc = system("exit 3");
    report("system->sh", WIFEXITED(rc) ? WEXITSTATUS(rc) : -1, 3);

    const char *script = getenv("SPIKE_SCRIPT");
    if (script) {
        char *a[] = {(char *)script, "child", "script", NULL};
        report("#! script", spawn(script, a), 7);
    }
    const char *bionic = getenv("SPIKE_BIONIC");
    if (bionic) {
        char *a[] = {(char *)bionic, NULL};
        report("bionic data-dir", spawn(bionic, a), 0);
    }
    return 0;
}
