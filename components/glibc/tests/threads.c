#define _GNU_SOURCE
#include <errno.h>
#include <pthread.h>
#include <sched.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <sys/random.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

static __thread int tls_value;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t cond = PTHREAD_COND_INITIALIZER;
static int counter;

static void *worker(void *arg) {
    tls_value = (int)(long)arg;
    for (int i = 0; i < 10000; i++) {
        pthread_mutex_lock(&lock);
        counter++;
        pthread_cond_broadcast(&cond);
        pthread_mutex_unlock(&lock);
    }
    return (void *)(long)tls_value;
}

static volatile sig_atomic_t got_signal;
static void on_usr1(int sig) { got_signal = sig; }

#define CHECK(name, expr) do { errno = 0; long r_ = (long)(expr); \
    printf("%-16s %s (r=%ld errno=%d %s)\n", name, r_ >= 0 ? "ok" : "FAIL", r_, errno, errno ? strerror(errno) : ""); } while (0)

int main(void) {
    enum { N = 8 };
    pthread_t t[N];
    long sum = 0;
    for (long i = 0; i < N; i++) pthread_create(&t[i], NULL, worker, (void *)(i + 1));
    for (int i = 0; i < N; i++) { void *ret; pthread_join(t[i], &ret); sum += (long)ret; }
    printf("%-16s %s (counter=%d tls_sum=%ld)\n", "threads", counter == N * 10000 && sum == 36 ? "ok" : "FAIL", counter, sum);

    cpu_set_t set;
    CHECK("sched_getaffinity", sched_getaffinity(0, sizeof(set), &set));
    struct timespec ts;
    CHECK("clock_gettime", clock_gettime(CLOCK_MONOTONIC, &ts));
    char buf[16];
    CHECK("getrandom", getrandom(buf, sizeof(buf), 0));
    CHECK("eventfd", eventfd(0, EFD_CLOEXEC));
    CHECK("epoll_create1", epoll_create1(EPOLL_CLOEXEC));
    CHECK("memfd_create", memfd_create("lunaris", MFD_CLOEXEC));
    int sv[2];
    CHECK("socketpair", socketpair(AF_UNIX, SOCK_STREAM, 0, sv));
    void *p = mmap(NULL, 1 << 20, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    CHECK("mmap", p == MAP_FAILED ? -1 : 0);
    CHECK("mprotect", mprotect(p, 4096, PROT_READ));

    signal(SIGUSR1, on_usr1);
    raise(SIGUSR1);
    printf("%-16s %s\n", "signal", got_signal == SIGUSR1 ? "ok" : "FAIL");

    pid_t pid = fork();
    if (pid == 0) _exit(42);
    int status = 0;
    waitpid(pid, &status, 0);
    printf("%-16s %s (status=%d)\n", "fork", WIFEXITED(status) && WEXITSTATUS(status) == 42 ? "ok" : "FAIL", WEXITSTATUS(status));
    return 0;
}
