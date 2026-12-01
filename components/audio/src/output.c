// SPDX-License-Identifier: GPL-3.0-or-later
// Lunaris' Android audio output: plays what PulseAudio's module-lunaris-sink queues in a shared ring
// (see lunaris_audio.h) through an AAudio stream. One sink at a time.
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <errno.h>
#include <linux/memfd.h>
#include <poll.h>
#include <pthread.h>
#include <stdbool.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <unistd.h>

#include "lunaris_audio.h"
#include "output.h"

#define TAG "LunarisAudio"
#define LOG(level, ...) __android_log_print(ANDROID_LOG_##level, TAG, __VA_ARGS__)
#define MIN_CAPACITY 4096u

struct session {
    int fd, restart;
    struct lunaris_audio_hello hello;
    struct lunaris_audio_ring *ring;
    size_t ring_size;
    AAudioStream *stream;
    bool playing;
};

static pthread_mutex_t start_lock = PTHREAD_MUTEX_INITIALIZER;
static int listen_fd = -1;

static aaudio_data_callback_result_t on_data(AAudioStream *stream, void *user, void *audio, int32_t frames)
{
    struct session *s = user;
    struct lunaris_audio_ring *ring = s->ring;
    uint32_t fb = ring->frame_bytes, mask = ring->capacity - 1;
    uint64_t read = atomic_load_explicit(&ring->read, memory_order_relaxed);
    uint64_t written = atomic_load_explicit(&ring->written, memory_order_acquire);
    uint32_t n = written - read < (uint64_t)frames ? (uint32_t)(written - read) : (uint32_t)frames;

    uint32_t slot = (uint32_t)(read & mask), first = n < ring->capacity - slot ? n : ring->capacity - slot;
    uint8_t *out = audio, *frames_in = lunaris_audio_frames(ring);
    memcpy(out, frames_in + (size_t)slot * fb, (size_t)first * fb);
    memcpy(out + (size_t)first * fb, frames_in, (size_t)(n - first) * fb);
    if (n < (uint32_t)frames) {
        memset(out + (size_t)n * fb, 0, (size_t)(frames - n) * fb);
        atomic_fetch_add_explicit(&ring->underruns, 1, memory_order_relaxed);
    }
    atomic_store_explicit(&ring->read, read + n, memory_order_release);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

// The device went away (headphones unplugged, say): reopen on the default one, off this thread.
static void on_error(AAudioStream *stream, void *user, aaudio_result_t error)
{
    struct session *s = user;
    LOG(WARN, "stream error %s", AAudio_convertResultToText(error));
    eventfd_write(s->restart, 1);
}

static aaudio_result_t open_stream(struct session *s)
{
    AAudioStreamBuilder *builder;
    aaudio_result_t r = AAudio_createStreamBuilder(&builder);
    if (r != AAUDIO_OK) return r;
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setSampleRate(builder, (int32_t)s->hello.rate);
    AAudioStreamBuilder_setChannelCount(builder, (int32_t)s->hello.channels);
    AAudioStreamBuilder_setFormat(builder, s->hello.format == LUNARIS_AUDIO_F32 ? AAUDIO_FORMAT_PCM_FLOAT : AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setDataCallback(builder, on_data, s);
    AAudioStreamBuilder_setErrorCallback(builder, on_error, s);
    r = AAudioStreamBuilder_openStream(builder, &s->stream);
    AAudioStreamBuilder_delete(builder);
    if (r != AAUDIO_OK) return r;

    // The ring holds the sink's queue; the device's own buffer only needs to ride out scheduling.
    int32_t burst = AAudioStream_getFramesPerBurst(s->stream);
    if (burst > 0) AAudioStream_setBufferSizeInFrames(s->stream, burst * 2);
    LOG(INFO, "stream %d Hz, %d ch, burst %d, buffer %d, %s", AAudioStream_getSampleRate(s->stream),
        AAudioStream_getChannelCount(s->stream), burst, AAudioStream_getBufferSizeInFrames(s->stream),
        AAudioStream_getPerformanceMode(s->stream) == AAUDIO_PERFORMANCE_MODE_LOW_LATENCY ? "low latency" : "normal");
    if (s->playing) AAudioStream_requestStart(s->stream);
    return AAUDIO_OK;
}

static void close_stream(struct session *s)
{
    if (!s->stream) return;
    AAudioStream_requestStop(s->stream);
    AAudioStream_close(s->stream);
    s->stream = NULL;
}

static int make_ring(struct session *s, uint32_t *capacity)
{
    uint32_t fb = s->hello.channels * (s->hello.format == LUNARIS_AUDIO_F32 ? 4u : 2u);
    uint32_t cap = MIN_CAPACITY;
    while (cap < 4 * s->hello.buffer_frames) cap <<= 1;

    int fd = (int)syscall(__NR_memfd_create, "lunaris-audio", MFD_CLOEXEC);
    if (fd < 0) return -errno;
    s->ring_size = lunaris_audio_ring_size(cap, fb);
    if (ftruncate(fd, (off_t)s->ring_size) < 0) {
        int e = errno;
        close(fd);
        return -e;
    }
    void *ring = mmap(NULL, s->ring_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (ring == MAP_FAILED) {
        int e = errno;
        close(fd);
        return -e;
    }
    s->ring = ring;
    s->ring->capacity = cap;
    s->ring->frame_bytes = fb;
    *capacity = cap;
    return fd;
}

static void reply(int fd, int32_t status, uint32_t capacity, int ring_fd)
{
    struct lunaris_audio_reply r = { .status = status, .capacity = capacity };
    struct iovec iov = { .iov_base = &r, .iov_len = sizeof r };
    union {
        struct cmsghdr header;
        char space[CMSG_SPACE(sizeof(int))];
    } control = { 0 };
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1 };
    if (ring_fd >= 0) {
        msg.msg_control = &control;
        msg.msg_controllen = sizeof control;
        struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
        c->cmsg_level = SOL_SOCKET;
        c->cmsg_type = SCM_RIGHTS;
        c->cmsg_len = CMSG_LEN(sizeof(int));
        memcpy(CMSG_DATA(c), &ring_fd, sizeof ring_fd);
    }
    if (sendmsg(fd, &msg, MSG_NOSIGNAL) < 0) LOG(WARN, "cannot answer the sink: %s", strerror(errno));
}

static bool valid(const struct lunaris_audio_hello *h)
{
    return h->magic == LUNARIS_AUDIO_MAGIC && h->version == LUNARIS_AUDIO_VERSION && h->rate >= 8000 &&
           h->rate <= 192000 && h->channels >= 1 && h->channels <= 8 &&
           (h->format == LUNARIS_AUDIO_S16 || h->format == LUNARIS_AUDIO_F32) && h->buffer_frames >= 1 &&
           h->buffer_frames <= h->rate;
}

static void serve(int fd)
{
    struct session s = { .fd = fd, .restart = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK) };
    if (recv(fd, &s.hello, sizeof s.hello, 0) != sizeof s.hello || !valid(&s.hello)) {
        LOG(WARN, "a sink sent a bad hello");
        reply(fd, -EPROTO, 0, -1);
        goto done;
    }
    LOG(INFO, "sink connected: %u Hz, %u ch, %s, %u frames queued", s.hello.rate, s.hello.channels,
        s.hello.format == LUNARIS_AUDIO_F32 ? "float" : "16-bit", s.hello.buffer_frames);

    uint32_t capacity = 0;
    int ring_fd = make_ring(&s, &capacity);
    if (ring_fd < 0) {
        reply(fd, ring_fd, 0, -1);
        goto done;
    }
    aaudio_result_t r = open_stream(&s);
    if (r != AAUDIO_OK) {
        LOG(ERROR, "cannot open a stream: %s", AAudio_convertResultToText(r));
        reply(fd, -EIO, 0, -1);
        close(ring_fd);
        goto done;
    }
    reply(fd, 0, capacity, ring_fd);
    close(ring_fd);

    for (;;) {
        struct pollfd fds[] = { { .fd = fd, .events = POLLIN }, { .fd = s.restart, .events = POLLIN } };
        if (poll(fds, 2, -1) < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (fds[1].revents & POLLIN) {
            eventfd_t ignored;
            eventfd_read(s.restart, &ignored);
            close_stream(&s);
            r = open_stream(&s);
            if (r != AAUDIO_OK) LOG(ERROR, "cannot reopen the stream: %s", AAudio_convertResultToText(r));
        }
        if (fds[0].revents & (POLLIN | POLLHUP | POLLERR)) {
            uint32_t cmd;
            if (recv(fd, &cmd, sizeof cmd, 0) != sizeof cmd) break;
            s.playing = cmd == LUNARIS_AUDIO_PLAY;
            if (s.stream) {
                if (s.playing) AAudioStream_requestStart(s.stream);
                else AAudioStream_requestPause(s.stream);
            }
            if (!s.playing) {
                LOG(INFO, "paused, %u underruns so far", atomic_load(&s.ring->underruns));
            }
        }
    }
    LOG(INFO, "sink disconnected");

done:
    close_stream(&s);
    if (s.ring) munmap(s.ring, s.ring_size);
    close(s.restart);
    close(fd);
}

static void *accept_loop(void *arg)
{
    for (;;) {
        int fd = accept4(listen_fd, NULL, NULL, SOCK_CLOEXEC);
        if (fd < 0) {
            if (errno == EINTR || errno == ECONNABORTED) continue;
            LOG(ERROR, "accept: %s", strerror(errno));
            return NULL;
        }
        serve(fd);
    }
}

bool lunaris_audio_start(const char *socket_path)
{
    pthread_mutex_lock(&start_lock);
    bool ok = listen_fd >= 0;
    if (ok) goto out;

    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    if (strlen(socket_path) >= sizeof addr.sun_path) goto out;
    strcpy(addr.sun_path, socket_path);
    unlink(socket_path);
    int fd = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
    if (fd < 0 || bind(fd, (struct sockaddr *)&addr, sizeof addr) < 0 || listen(fd, 1) < 0) {
        LOG(ERROR, "cannot listen on %s: %s", socket_path, strerror(errno));
        if (fd >= 0) close(fd);
        goto out;
    }
    listen_fd = fd;
    pthread_t thread;
    if (pthread_create(&thread, NULL, accept_loop, NULL) != 0) {
        close(fd);
        listen_fd = -1;
        goto out;
    }
    pthread_detach(thread);
    ok = true;
out:
    pthread_mutex_unlock(&start_lock);
    return ok;
}
