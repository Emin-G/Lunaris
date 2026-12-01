// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <stdbool.h>

// Listens for PulseAudio's module-lunaris-sink on this socket; later calls do nothing.
bool lunaris_audio_start(const char *socket_path);
