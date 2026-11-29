#include <elf.h>
#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <sys/ptrace.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>
#include <asm/ptrace.h>

// Runs a program under ptrace (following threads and forks) and reports every syscall
// the seccomp filter traps, answering each with -ENOSYS so the program keeps going.
int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: %s <program> [args...]\n", argv[0]);
        return 2;
    }
    pid_t root = fork();
    if (root == 0) {
        ptrace(PTRACE_TRACEME, 0, 0, 0);
        execv(argv[1], argv + 1);
        perror("execv");
        _exit(127);
    }
    int status;
    waitpid(root, &status, 0);
    ptrace(PTRACE_SETOPTIONS, root, 0,
           PTRACE_O_EXITKILL | PTRACE_O_TRACECLONE | PTRACE_O_TRACEFORK | PTRACE_O_TRACEVFORK);
    ptrace(PTRACE_CONT, root, 0, 0);
    int root_rc = 0;
    for (;;) {
        pid_t pid = waitpid(-1, &status, __WALL);
        if (pid < 0) {
            if (errno == ECHILD) return root_rc;
            perror("waitpid");
            return 1;
        }
        if (WIFEXITED(status) || WIFSIGNALED(status)) {
            if (pid == root) {
                if (WIFEXITED(status)) {
                    root_rc = WEXITSTATUS(status);
                    fprintf(stderr, "[systrace] exit %d\n", root_rc);
                } else {
                    root_rc = 128 + WTERMSIG(status);
                    fprintf(stderr, "[systrace] killed by signal %d\n", WTERMSIG(status));
                }
            } else if (WIFSIGNALED(status)) {
                fprintf(stderr, "[systrace] tid %d killed by signal %d\n", pid, WTERMSIG(status));
            }
            continue;
        }
        int sig = WSTOPSIG(status);
        if (sig == SIGSYS) {
            siginfo_t si;
            ptrace(PTRACE_GETSIGINFO, pid, 0, &si);
            struct user_pt_regs regs;
            struct iovec iov = {&regs, sizeof(regs)};
            ptrace(PTRACE_GETREGSET, pid, NT_PRSTATUS, &iov);
            fprintf(stderr, "[systrace] tid %d SIGSYS nr=%d pc=%p args=%llx,%llx,%llx\n",
                    pid, si.si_syscall, si.si_call_addr,
                    regs.regs[0], regs.regs[1], regs.regs[2]);
            regs.regs[0] = (unsigned long long)-ENOSYS;
            ptrace(PTRACE_SETREGSET, pid, NT_PRSTATUS, &iov);
            sig = 0;
        } else if (sig == SIGTRAP || sig == SIGSTOP) {
            sig = 0;
        }
        ptrace(PTRACE_CONT, pid, 0, sig);
    }
}
