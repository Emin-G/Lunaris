/* SPDX-License-Identifier: LGPL-2.1-or-later */
/* Exec redirection for Android app sandboxes.

   untrusted_app processes cannot execve files in their data directory, but
   loaders may still map them.  So glibc programs are started through
   LUNARIS_LD_SO, bionic programs through linker64 and #! scripts through
   their interpreter.  LD_PRELOAD carries LUNARIS_EXEC_HOOK into bionic
   processes only, and the LUNARIS_* variables are kept across execs.

   Shared by Lunaris' glibc (execve) and the bionic LD_PRELOAD hook.  It runs
   in vfork children that share memory with the parent and may have a small
   stack: no allocation, raw syscalls, bounded stack use.

   The includer defines:
     long lx_sys_open (const char *path);                 fd or -errno
     long lx_sys_pread (long fd, void *buf, size_t n, long off);
     void lx_sys_close (long fd);
     long lx_sys_execve (const char *path, char *const argv[],
                         char *const envp[]);              -errno
     char **lx_environ (void);  */

#include <elf.h>
#include <errno.h>
#include <stdbool.h>
#include <stddef.h>
#include <string.h>

#define LX_GLIBC_INTERP "/lib/ld-linux-aarch64.so.1"
#define LX_BIONIC_INTERP "/system/bin/linker64"
#define LX_LINE_MAX 256         /* the kernel's BINPRM_BUF_SIZE */
#define LX_MAX_SCRIPTS 4        /* nested interpreters, as in the kernel */
#define LX_ENV_BUDGET 12288     /* stack bytes for a rewritten environment */
#define LX_ARGV_HEAD 6          /* slots reserved in front for a loader */
#define LX_MAX_ARGS 8192        /* bounds the argv copy on a vfork stack */

enum lx_kind { LX_MISSING, LX_OTHER, LX_GLIBC, LX_BIONIC, LX_SCRIPT };

static char *
lx_find (char *const *env, const char *name, size_t len)
{
  if (env != NULL)
    for (; *env != NULL; env++)
      if (strncmp (*env, name, len) == 0 && (*env)[len] == '=')
        return *env;
  return NULL;
}

static bool
lx_interp_is (long fd, const Elf64_Phdr *ph, const char *want, size_t size)
{
  char buf[32];
  return ph->p_filesz == size && size <= sizeof buf
         && lx_sys_pread (fd, buf, size, ph->p_offset) == (long) size
         && memcmp (buf, want, size) == 0;
}

/* Classifies PATH by its first bytes, which are left NUL-terminated in LINE.
   Files that exist but cannot be read (system executables are execute-only
   for apps) are LX_OTHER.  */
static enum lx_kind
lx_inspect (const char *path, char line[LX_LINE_MAX + 1])
{
  long fd = lx_sys_open (path);
  if (fd < 0)
    return fd == -ENOENT || fd == -ENOTDIR ? LX_MISSING : LX_OTHER;

  enum lx_kind kind = LX_OTHER;
  long n = lx_sys_pread (fd, line, LX_LINE_MAX, 0);
  line[n > 0 ? n : 0] = '\0';
  if (n >= 2 && line[0] == '#' && line[1] == '!')
    kind = LX_SCRIPT;
  else if (n >= (long) sizeof (Elf64_Ehdr) && memcmp (line, ELFMAG, SELFMAG) == 0)
    {
      Elf64_Ehdr eh;
      memcpy (&eh, line, sizeof eh);
      if (eh.e_ident[EI_CLASS] == ELFCLASS64 && eh.e_machine == EM_AARCH64
          && eh.e_phentsize == sizeof (Elf64_Phdr))
        for (unsigned int i = 0; i < eh.e_phnum && i < 64; i++)
          {
            Elf64_Phdr ph;
            if (lx_sys_pread (fd, &ph, sizeof ph, eh.e_phoff + i * sizeof ph)
                != (long) sizeof ph)
              break;
            if (ph.p_type != PT_INTERP)
              continue;
            if (lx_interp_is (fd, &ph, LX_GLIBC_INTERP, sizeof LX_GLIBC_INTERP))
              kind = LX_GLIBC;
            else if (lx_interp_is (fd, &ph, LX_BIONIC_INTERP, sizeof LX_BIONIC_INTERP))
              kind = LX_BIONIC;
            break;
          }
    }

  lx_sys_close (fd);
  return kind;
}

/* Splits "#!interp [arg]" the way the kernel does.  */
static bool
lx_parse_shebang (char *line, char **interp, char **arg)
{
  char *end = strchr (line, '\n');
  if (end == NULL)
    {
      end = line + strlen (line);
      if (end - line >= LX_LINE_MAX)
        return false;
    }
  *end = '\0';
  while (end > line + 2 && (end[-1] == ' ' || end[-1] == '\t'))
    *--end = '\0';

  char *p = line + 2;
  while (*p == ' ' || *p == '\t')
    p++;
  if (*p == '\0')
    return false;
  *interp = p;
  while (*p != '\0' && *p != ' ' && *p != '\t')
    p++;
  if (*p != '\0')
    {
      *p++ = '\0';
      while (*p == ' ' || *p == '\t')
        p++;
    }
  *arg = *p != '\0' ? p : NULL;
  return true;
}

static bool
lx_list_has (const char *list, const char *item)
{
  size_t len = strlen (item);
  while (list != NULL && *list != '\0')
    {
      size_t n = strcspn (list, ": ");
      if (n == len && memcmp (list, item, len) == 0)
        return true;
      list += n;
      list += strspn (list, ": ");
    }
  return false;
}

/* Writes "LD_PRELOAD=" into BUF: HOOK first when WANT, then OLD without HOOK.
   Returns false when the value would be empty.  */
static bool
lx_write_preload (char *buf, const char *old, const char *hook, bool want)
{
  static const char key[] = "LD_PRELOAD=";
  char *p = buf + sizeof key - 1;
  memcpy (buf, key, sizeof key - 1);
  size_t hook_len = strlen (hook);
  if (want)
    {
      memcpy (p, hook, hook_len);
      p += hook_len;
    }
  while (old != NULL && *old != '\0')
    {
      size_t n = strcspn (old, ": ");
      if (n > 0 && !(n == hook_len && memcmp (old, hook, n) == 0))
        {
          if (p != buf + sizeof key - 1)
            *p++ = ':';
          memcpy (p, old, n);
          p += n;
        }
      old += n;
      old += strspn (old, ": ");
    }
  *p = '\0';
  return p != buf + sizeof key - 1;
}

/* Executes PATH, redirecting as described above.  DIRECT_ERR is the error of
   a plain execve the caller already tried, or 0.  Returns -errno.  */
static long
lx_execve_redirect (const char *path, char *const argv[], char *const envp[],
                    long direct_err)
{
  static const char ld_so_key[] = "LUNARIS_LD_SO";
  static const char lib_key[] = "LUNARIS_LD_LIBRARY_PATH";
  static const char hook_key[] = "LUNARIS_EXEC_HOOK";
  static const char preload_key[] = "LD_PRELOAD";

  char **self_env = lx_environ ();
  char *keep[3];
  size_t nkeep = 0;
  char *conf[3];
  const char *keys[3] = { ld_so_key, lib_key, hook_key };
  for (int i = 0; i < 3; i++)
    {
      size_t len = strlen (keys[i]);
      conf[i] = lx_find (envp, keys[i], len);
      if (conf[i] == NULL && (conf[i] = lx_find (self_env, keys[i], len)) != NULL)
        keep[nkeep++] = conf[i];
    }
  const char *ld_so = conf[0] != NULL ? conf[0] + sizeof ld_so_key : NULL;
  const char *lib_path = conf[1] != NULL ? conf[1] + sizeof lib_key : NULL;
  const char *hook = conf[2] != NULL ? conf[2] + sizeof hook_key : NULL;
  if (ld_so != NULL && *ld_so != '/')
    ld_so = NULL;
  if (hook != NULL && *hook != '/')
    hook = NULL;

  if (argv == NULL || (ld_so == NULL && hook == NULL))
    return direct_err != 0 ? direct_err : lx_sys_execve (path, argv, envp);

  /* Follow #! lines down to the program that actually runs.  */
  char lines[LX_MAX_SCRIPTS + 1][LX_LINE_MAX + 1];
  char *interp[LX_MAX_SCRIPTS], *iarg[LX_MAX_SCRIPTS];
  int depth = 0;
  const char *target = path;
  enum lx_kind kind;
  while ((kind = lx_inspect (target, lines[depth])) == LX_SCRIPT)
    {
      if (depth == LX_MAX_SCRIPTS)
        return -ELOOP;
      if (!lx_parse_shebang (lines[depth], &interp[depth], &iarg[depth]))
        return direct_err != 0 ? direct_err : -ENOEXEC;
      target = interp[depth++];
    }
  if (kind == LX_MISSING)
    {
      if (depth > 0)
        return -ENOENT;
      return direct_err != 0 ? direct_err : lx_sys_execve (path, argv, envp);
    }

  /* av = [head slots][interp_k, arg_k, ..., interp_1, arg_1, path][argv[1..]] */
  size_t argc = 0;
  while (argv[argc] != NULL)
    if (++argc > LX_MAX_ARGS)
      return direct_err != 0 ? direct_err : -E2BIG;
  char *av[LX_ARGV_HEAD + 2 * LX_MAX_SCRIPTS + argc + 2];
  char **prog = av + LX_ARGV_HEAD;
  size_t n = 0;
  if (depth == 0)
    prog[n++] = argc > 0 ? argv[0] : (char *) path;
  else
    {
      for (int i = depth - 1; i >= 0; i--)
        {
          prog[n++] = interp[i];
          if (iarg[i] != NULL)
            prog[n++] = iarg[i];
        }
      prog[n++] = (char *) path;
    }
  for (size_t i = 1; i < argc; i++)
    prog[n++] = argv[i];
  prog[n] = NULL;

  bool via_ld_so = kind == LX_GLIBC && ld_so != NULL;

  /* Environment for the child, rewritten on the stack only when needed.  */
  char *old_preload = lx_find (envp, preload_key, sizeof preload_key - 1);
  const char *old_value = old_preload != NULL ? old_preload + sizeof preload_key : NULL;
  bool fix_preload = hook != NULL && lx_list_has (old_value, hook) == via_ld_so;
  size_t envc = 0;
  if (envp != NULL)
    while (envp[envc] != NULL)
      envc++;
  size_t preload_size = fix_preload
      ? sizeof preload_key + 1 + (old_value ? strlen (old_value) : 0) + strlen (hook) + 1
      : 1;
  bool rewrite = (fix_preload || nkeep > 0)
                 && (envc + 5) * sizeof (char *) + preload_size <= LX_ENV_BUDGET;
  char *env_buf[rewrite ? envc + 5 : 1];
  char preload_buf[rewrite ? preload_size : 1];
  char *const *env = envp;
  if (rewrite)
    {
      size_t m = 0;
      for (size_t i = 0; i < envc; i++)
        if (!(fix_preload && envp[i] == old_preload))
          env_buf[m++] = envp[i];
      for (size_t i = 0; i < nkeep; i++)
        env_buf[m++] = keep[i];
      if (fix_preload && lx_write_preload (preload_buf, old_value, hook, !via_ld_so))
        env_buf[m++] = preload_buf;
      env_buf[m] = NULL;
      env = env_buf;
    }

  if (via_ld_so)
    {
      char **head = prog;
      *--head = prog[0];
      *--head = (char *) "--argv0";
      if (lib_path != NULL && *lib_path != '\0')
        {
          *--head = (char *) lib_path;
          *--head = (char *) "--library-path";
        }
      *--head = (char *) ld_so;
      prog[0] = (char *) target;
      return lx_sys_execve (ld_so, head, env);
    }

  long r = direct_err != 0 && depth == 0 && env == envp
           ? direct_err : lx_sys_execve (target, prog, env);
  if (r == -EACCES && kind == LX_BIONIC)
    {
      prog[-1] = (char *) LX_BIONIC_INTERP;
      prog[0] = (char *) target;
      r = lx_sys_execve (LX_BIONIC_INTERP, prog - 1, env);
    }
  return r;
}
