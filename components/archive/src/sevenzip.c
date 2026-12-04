// SPDX-License-Identifier: GPL-3.0-or-later
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include "7z.h"
#include "7zAlloc.h"
#include "7zCrc.h"
#include "7zFile.h"

#include "sevenzip.h"

#define INPUT_BUFFER (1u << 18)
#define HEADER 64
/* Blocks this big are unpacked into a file rather than memory: browser packages hold one of ~500 MB. */
#define MAPPED_FROM ((size_t)32 << 20)

static void *heap_alloc(ISzAllocPtr p, size_t size) { (void)p; return size ? malloc(size) : NULL; }
static void heap_free(ISzAllocPtr p, void *address) { (void)p; free(address); }
static const ISzAlloc heap = { heap_alloc, heap_free };

struct block_alloc {
    ISzAlloc vt;
    int dir;
};

struct block_header {
    size_t length;
    int mapped;
};

/* Unpacked blocks: large ones live in an unlinked file in the output folder, so the page cache holds them. */
static void *block_alloc(ISzAllocPtr p, size_t size)
{
    const struct block_alloc *self = (const struct block_alloc *)p;
    size_t length = size + HEADER;
    struct block_header *h;
    if (!size || length < size) return NULL;
    if (size < MAPPED_FROM) {
        h = malloc(length);
        if (!h) return NULL;
        h->mapped = 0;
    } else {
        int fd = openat(self->dir, ".", O_TMPFILE | O_RDWR | O_CLOEXEC, 0600);
        if (fd < 0) {
            fd = openat(self->dir, ".lunaris-block", O_CREAT | O_EXCL | O_RDWR | O_CLOEXEC, 0600);
            if (fd < 0) return NULL;
            unlinkat(self->dir, ".lunaris-block", 0);
        }
        if (ftruncate(fd, (off_t)length) < 0) {
            close(fd);
            return NULL;
        }
        h = mmap(NULL, length, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        close(fd);
        if (h == MAP_FAILED) return NULL;
        h->mapped = 1;
    }
    h->length = length;
    return (char *)h + HEADER;
}

static void block_free(ISzAllocPtr p, void *address)
{
    (void)p;
    if (!address) return;
    struct block_header *h = (struct block_header *)((char *)address - HEADER);
    if (h->mapped) munmap(h, h->length);
    else free(h);
}

/* The archive file, counting what the decoder reads from it. */
struct counted {
    ISeekInStream vt;
    CFileInStream file;
    UInt64 read, total, reported;
    lunaris_progress progress;
    void *context;
};

#define REPORT_EVERY ((UInt64)1 << 20)

static SRes counted_read(ISeekInStreamPtr p, void *buf, size_t *size)
{
    struct counted *self = (struct counted *)p;
    SRes res = self->file.vt.Read(&self->file.vt, buf, size);
    self->read += *size;
    if (self->progress && self->read - self->reported >= REPORT_EVERY) {
        self->reported = self->read;
        self->progress(self->context, self->read, self->total);
    }
    return res;
}

static SRes counted_seek(ISeekInStreamPtr p, Int64 *pos, ESzSeek origin)
{
    struct counted *self = (struct counted *)p;
    return self->file.vt.Seek(&self->file.vt, pos, origin);
}

/* An archive's UTF-16 name as a relative UTF-8 path, or -1 for a name that would leave the folder. */
static int path_of(const UInt16 *name, char *out, size_t size)
{
    size_t n = 0;
    for (size_t i = 0; name[i]; i++) {
        UInt32 c = name[i];
        if (c >= 0xD800 && c < 0xDC00 && name[i + 1] >= 0xDC00 && name[i + 1] < 0xE000)
            c = 0x10000 + ((c - 0xD800) << 10) + (name[++i] - 0xDC00);
        if (c == '\\') c = '/';
        if (c == 0) return -1;
        char bytes[4];
        size_t len;
        if (c < 0x80) { bytes[0] = (char)c; len = 1; }
        else if (c < 0x800) { bytes[0] = (char)(0xC0 | c >> 6); bytes[1] = (char)(0x80 | (c & 0x3F)); len = 2; }
        else if (c < 0x10000) { bytes[0] = (char)(0xE0 | c >> 12); bytes[1] = (char)(0x80 | (c >> 6 & 0x3F)); bytes[2] = (char)(0x80 | (c & 0x3F)); len = 3; }
        else { bytes[0] = (char)(0xF0 | c >> 18); bytes[1] = (char)(0x80 | (c >> 12 & 0x3F)); bytes[2] = (char)(0x80 | (c >> 6 & 0x3F)); bytes[3] = (char)(0x80 | (c & 0x3F)); len = 4; }
        if (n + len >= size) return -1;
        memcpy(out + n, bytes, len);
        n += len;
    }
    out[n] = 0;
    if (n == 0 || out[0] == '/') return -1;
    for (char *s = out; *s;) {
        char *end = strchr(s, '/');
        size_t len = end ? (size_t)(end - s) : strlen(s);
        if (len == 0 || (len == 1 && s[0] == '.') || (len == 2 && s[0] == '.' && s[1] == '.')) return -1;
        s += len + (end != NULL);
    }
    return 0;
}

/* Makes the folders leading to [path] (and [path] itself when [last]) under [dir]. */
static int make_dirs(int dir, char *path, int last)
{
    for (char *s = path; (s = strchr(s, '/')) || last; ) {
        if (s) *s = 0;
        int r = mkdirat(dir, path, 0700);
        int e = errno;
        if (s) *s = '/';
        if (r < 0 && e != EEXIST) return -e;
        if (!s) break;
        s++;
    }
    return 0;
}

static int write_all(int dir, const char *path, const Byte *data, size_t size)
{
    int fd = openat(dir, path, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (fd < 0) return -errno;
    while (size) {
        ssize_t n = write(fd, data, size > (1u << 30) ? (1u << 30) : size);
        if (n < 0) {
            if (errno == EINTR) continue;
            int e = errno;
            close(fd);
            return -e;
        }
        data += n;
        size -= (size_t)n;
    }
    return close(fd) < 0 ? -errno : 0;
}

int lunaris_extract_7z(const char *archive, long long offset, const char *out, int *files,
                       lunaris_progress progress, void *context)
{
    static int crc_ready;
    if (!crc_ready) {
        CrcGenerateTable();
        crc_ready = 1;
    }
    *files = 0;
    int dir = open(out, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    if (dir < 0) return -errno;

    struct block_alloc blocks = { { block_alloc, block_free }, dir };
    struct counted stream = { .vt = { counted_read, counted_seek }, .progress = progress, .context = context };
    CLookToRead2 look;
    CSzArEx db;
    UInt16 *name = NULL;
    size_t name_size = 0;
    Byte *block = NULL;
    UInt32 block_index = 0xFFFFFFFF;
    size_t block_size = 0;
    char path[PATH_MAX];
    int res;

    if (InFile_Open(&stream.file.file, archive)) {
        res = -errno;
        close(dir);
        return res ? res : -EIO;
    }
    FileInStream_CreateVTable(&stream.file);
    struct stat st;
    if (fstat(stream.file.file.fd, &st) == 0 && st.st_size > offset) stream.total = (UInt64)(st.st_size - offset);
    LookToRead2_CreateVTable(&look, False);
    look.buf = malloc(INPUT_BUFFER);
    if (!look.buf) {
        File_Close(&stream.file.file);
        close(dir);
        return SZ_ERROR_MEM;
    }
    look.bufSize = INPUT_BUFFER;
    look.realStream = &stream.vt;
    LookToRead2_INIT(&look)
    SzArEx_Init(&db);

    /* The archive starts at [offset], as in self-extracting programs; the decoder takes that as its start. */
    Int64 start = offset;
    res = ILookInStream_Seek(&look.vt, &start, SZ_SEEK_SET);
    if (res == SZ_OK) res = SzArEx_Open(&db, &look.vt, &heap, &heap);

    for (UInt32 i = 0; res == SZ_OK && i < db.NumFiles; i++) {
        size_t length = SzArEx_GetFileNameUtf16(&db, i, NULL);
        if (length > name_size) {
            free(name);
            name = malloc(length * sizeof(*name));
            name_size = name ? length : 0;
            if (!name) { res = SZ_ERROR_MEM; break; }
        }
        SzArEx_GetFileNameUtf16(&db, i, name);
        if (path_of(name, path, sizeof(path)) < 0) { res = SZ_ERROR_ARCHIVE; break; }
        if (SzArEx_IsDir(&db, i)) {
            res = make_dirs(dir, path, 1);
            continue;
        }
        size_t at = 0, size = 0;
        res = SzArEx_Extract(&db, &look.vt, i, &block_index, &block, &block_size, &at, &size, &blocks.vt, &heap);
        if (res != SZ_OK) break;
        res = make_dirs(dir, path, 0);
        if (res == 0) res = write_all(dir, path, block + at, size);
        if (res == 0) (*files)++;
    }

    block_free(&blocks.vt, block);
    free(name);
    SzArEx_Free(&db, &heap);
    free(look.buf);
    File_Close(&stream.file.file);
    close(dir);
    return res;
}
