// SPDX-License-Identifier: LGPL-2.1-or-later
// How PulseAudio's module-lunaris-sink hands sound to Lunaris' output, which plays it on Android.
//
// The sink connects to the output's SOCK_SEQPACKET socket and sends a hello. The output opens its
// audio stream and answers with a reply carrying a memfd: a ring of frames the sink writes ahead
// of the output, which reads them as the device plays. The sink then sends single commands as it
// starts or stops playing. Either side closing the socket ends the session.
//
// Built by both Lunaris' glibc (the sink) and bionic (the app), so only fixed-size types.
#pragma once

#include <stdatomic.h>
#include <stdint.h>

#define LUNARIS_AUDIO_MAGIC 0x4c4e4155u // "LNAU"
#define LUNARIS_AUDIO_VERSION 1u

enum lunaris_audio_format {
    LUNARIS_AUDIO_S16 = 1,
    LUNARIS_AUDIO_F32 = 2,
};

struct lunaris_audio_hello {
    uint32_t magic, version;
    uint32_t rate, channels, format;
    // Frames the sink keeps queued ahead of the device.
    uint32_t buffer_frames;
};

struct lunaris_audio_reply {
    int32_t status; // 0, or a negative errno
    uint32_t capacity; // frames the ring holds, a power of two
};

enum lunaris_audio_command {
    LUNARIS_AUDIO_PLAY = 1, // the sink has sound: start the device
    LUNARIS_AUDIO_PAUSE = 2, // silence for a while: let the device sleep
};

// Counters only grow; a frame's slot is its counter modulo capacity.
struct lunaris_audio_ring {
    _Atomic uint64_t written; // by the sink
    _Atomic uint64_t read; // by the output
    _Atomic uint32_t underruns; // times the output found too little
    uint32_t capacity, frame_bytes;
};

#define LUNARIS_AUDIO_RING_DATA 64

static inline uint8_t *lunaris_audio_frames(struct lunaris_audio_ring *ring)
{
    return (uint8_t *)ring + LUNARIS_AUDIO_RING_DATA;
}

static inline uint64_t lunaris_audio_ring_size(uint32_t capacity, uint32_t frame_bytes)
{
    return LUNARIS_AUDIO_RING_DATA + (uint64_t)capacity * frame_bytes;
}
