#include <elf.h>
#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <sys/ptrace.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>
#include <asm/ptrace.h>

// Runs a program under ptrace and reports every syscall the seccomp filter traps,
// answering each with -ENOSYS so the program keeps going.
int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: %s <program> [args...]\n", argv[0]);
        return 2;
    }
    pid_t pid = fork();
    if (pid == 0) {
        ptrace(PTRACE_TRACEME, 0, 0, 0);
        execv(argv[1], argv + 1);
        perror("execv");
        _exit(127);
    }
    int status;
    waitpid(pid, &status, 0);
    ptrace(PTRACE_SETOPTIONS, pid, 0, PTRACE_O_EXITKILL);
    ptrace(PTRACE_CONT, pid, 0, 0);
    for (;;) {
        if (waitpid(pid, &status, 0) < 0) {
            perror("waitpid");
            return 1;
        }
        if (WIFEXITED(status)) {
            fprintf(stderr, "[systrace] exit %d\n", WEXITSTATUS(status));
            return WEXITSTATUS(status);
        }
        if (WIFSIGNALED(status)) {
            fprintf(stderr, "[systrace] killed by signal %d\n", WTERMSIG(status));
            return 128 + WTERMSIG(status);
        }
        int sig = WSTOPSIG(status);
        if (sig == SIGSYS) {
            siginfo_t si;
            ptrace(PTRACE_GETSIGINFO, pid, 0, &si);
            struct user_pt_regs regs;
            struct iovec iov = {&regs, sizeof(regs)};
            ptrace(PTRACE_GETREGSET, pid, NT_PRSTATUS, &iov);
            fprintf(stderr, "[systrace] SIGSYS nr=%d pc=%p args=%llx,%llx,%llx\n",
                    si.si_syscall, si.si_call_addr,
                    regs.regs[0], regs.regs[1], regs.regs[2]);
            regs.regs[0] = (unsigned long long)-ENOSYS;
            ptrace(PTRACE_SETREGSET, pid, NT_PRSTATUS, &iov);
            sig = 0;
        } else if (sig == SIGTRAP) {
            sig = 0;
        }
        ptrace(PTRACE_CONT, pid, 0, sig);
    }
}
