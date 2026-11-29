/* SPDX-License-Identifier: LGPL-2.1-or-later */
/* LD_PRELOAD library for bionic processes started by Lunaris.  Overrides
   execve so that programs and scripts in the app data directory still run
   (see lunaris_exec.h).  Plain execs that already work cost nothing extra.  */

#include <errno.h>
#include <fcntl.h>
#include <stddef.h>
#include <sys/syscall.h>

extern char **environ;

static inline long
lx_raw (long nr, long a, long b, long c, long d)
{
  register long x8 __asm__ ("x8") = nr;
  register long x0 __asm__ ("x0") = a;
  register long x1 __asm__ ("x1") = b;
  register long x2 __asm__ ("x2") = c;
  register long x3 __asm__ ("x3") = d;
  __asm__ volatile ("svc #0" : "+r" (x0) : "r" (x8), "r" (x1), "r" (x2), "r" (x3) : "memory");
  return x0;
}

static long
lx_sys_open (const char *path)
{
  return lx_raw (__NR_openat, AT_FDCWD, (long) path, O_RDONLY | O_CLOEXEC, 0);
}

static long
lx_sys_pread (long fd, void *buf, size_t n, long off)
{
  return lx_raw (__NR_pread64, fd, (long) buf, (long) n, off);
}

static void
lx_sys_close (long fd)
{
  lx_raw (__NR_close, fd, 0, 0, 0);
}

static long
lx_sys_execve (const char *path, char *const argv[], char *const envp[])
{
  return lx_raw (__NR_execve, (long) path, (long) argv, (long) envp, 0);
}

static char **
lx_environ (void)
{
  return environ;
}

#include "lunaris_exec.h"

__attribute__ ((visibility ("default"))) int
execve (const char *path, char *const argv[], char *const envp[])
{
  long r = lx_sys_execve (path, argv, envp);
  if (r == -EACCES || r == -ENOENT || r == -ENOEXEC)
    r = lx_execve_redirect (path, argv, envp, r);
  errno = (int) -r;
  return -1;
}
