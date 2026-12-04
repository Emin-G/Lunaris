// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

/* How much of the archive has been read so far, out of its whole size. */
typedef void (*lunaris_progress)(void *context, unsigned long long done, unsigned long long total);

/*
 * Unpacks the 7z archive that starts at [offset] in [archive] into the folder [out], calling
 * [progress] now and then. Returns 0, a negative errno, or a positive LZMA SDK error (SZ_ERROR_*);
 * [files] counts what was written.
 */
int lunaris_extract_7z(const char *archive, long long offset, const char *out, int *files,
                       lunaris_progress progress, void *context);
