// SPDX-License-Identifier: LGPL-2.1-or-later
// A sink that plays through Lunaris' Android audio output (see lunaris_audio.h).
//
// The output's device clock drives it: the sink keeps a set amount of sound queued in the shared
// ring and tops it up as the device reads, so the two never drift apart.

#ifdef HAVE_CONFIG_H
#include <config.h>
#endif

#include <errno.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#include <pulsecore/core-error.h>
#include <pulse/sample.h>
#include <pulse/timeval.h>
#include <pulse/xmalloc.h>

#include <pulsecore/core-util.h>
#include <pulsecore/log.h>
#include <pulsecore/macro.h>
#include <pulsecore/modargs.h>
#include <pulsecore/module.h>
#include <pulsecore/rtpoll.h>
#include <pulsecore/sink.h>
#include <pulsecore/thread-mq.h>
#include <pulsecore/thread.h>

#include "lunaris_audio.h"

PA_MODULE_AUTHOR("Lunaris");
PA_MODULE_DESCRIPTION("Plays through Lunaris' Android audio output");
PA_MODULE_VERSION(PACKAGE_VERSION);
PA_MODULE_LOAD_ONCE(true);
PA_MODULE_USAGE("socket=<output socket> sink_name=<name> format=<s16le|float32le> rate=<rate> "
                "channels=<channels> buffer_msec=<sound kept queued>");

#define DEFAULT_BUFFER_MSEC 40
#define MIN_WAKE_USEC 1000

static const char *const valid_modargs[] = {
    "socket", "sink_name", "format", "rate", "channels", "buffer_msec", NULL,
};

struct userdata {
    pa_core *core;
    pa_module *module;
    pa_sink *sink;
    pa_thread *thread;
    pa_thread_mq thread_mq;
    pa_rtpoll *rtpoll;

    int fd;
    pa_io_event *io;
    struct lunaris_audio_ring *ring;
    size_t ring_size;
    uint32_t capacity, frame_bytes;
    uint32_t target; // frames kept queued
};

static void command(struct userdata *u, uint32_t cmd)
{
    if (send(u->fd, &cmd, sizeof cmd, MSG_DONTWAIT | MSG_NOSIGNAL) < 0)
        pa_log_warn("Cannot reach the audio output: %s", pa_cstrerror(errno));
}

static uint64_t queued(struct userdata *u)
{
    return atomic_load_explicit(&u->ring->written, memory_order_relaxed) -
           atomic_load_explicit(&u->ring->read, memory_order_acquire);
}

// Tops the ring up to the target and returns how long until it is half empty.
static pa_usec_t fill(struct userdata *u)
{
    uint64_t written = atomic_load_explicit(&u->ring->written, memory_order_relaxed);
    uint64_t have = queued(u);
    size_t max_frames = u->sink->thread_info.max_request / u->frame_bytes;
    uint8_t *frames = lunaris_audio_frames(u->ring);

    while (have < u->target) {
        uint32_t slot = (uint32_t)(written & (u->capacity - 1));
        size_t n = PA_MIN(PA_MIN((size_t)(u->target - have), (size_t)(u->capacity - slot)), max_frames);
        pa_memchunk chunk;
        pa_sink_render_full(u->sink, n * u->frame_bytes, &chunk);
        uint8_t *p = pa_memblock_acquire(chunk.memblock);
        memcpy(frames + (size_t)slot * u->frame_bytes, p + chunk.index, chunk.length);
        pa_memblock_release(chunk.memblock);
        pa_memblock_unref(chunk.memblock);
        written += n;
        have += n;
        atomic_store_explicit(&u->ring->written, written, memory_order_release);
    }

    have = queued(u);
    uint64_t half = u->target / 2;
    if (have <= half) return MIN_WAKE_USEC;
    return PA_MAX((pa_usec_t)((have - half) * PA_USEC_PER_SEC / u->sink->sample_spec.rate), (pa_usec_t)MIN_WAKE_USEC);
}

static int sink_process_msg(pa_msgobject *o, int code, void *data, int64_t offset, pa_memchunk *chunk)
{
    struct userdata *u = PA_SINK(o)->userdata;

    if (code == PA_SINK_MESSAGE_GET_LATENCY) {
        *((int64_t *)data) = (int64_t)(queued(u) * PA_USEC_PER_SEC / u->sink->sample_spec.rate);
        return 0;
    }
    return pa_sink_process_msg(o, code, data, offset, chunk);
}

static int sink_set_state_in_io_thread_cb(pa_sink *s, pa_sink_state_t state, pa_suspend_cause_t cause)
{
    struct userdata *u = s->userdata;
    bool was_open = PA_SINK_IS_OPENED(s->thread_info.state);

    if (PA_SINK_IS_OPENED(state) && !was_open) {
        // Start from an empty queue: what was left before the pause is stale.
        atomic_store_explicit(&u->ring->written, atomic_load_explicit(&u->ring->read, memory_order_acquire),
                              memory_order_release);
        command(u, LUNARIS_AUDIO_PLAY);
    } else if (state == PA_SINK_SUSPENDED && was_open) {
        command(u, LUNARIS_AUDIO_PAUSE);
    }
    return 0;
}

static void thread_func(void *userdata)
{
    struct userdata *u = userdata;

    pa_thread_mq_install(&u->thread_mq);
    for (;;) {
        if (PA_SINK_IS_OPENED(u->sink->thread_info.state)) {
            if (u->sink->thread_info.rewind_requested) pa_sink_process_rewind(u->sink, 0);
            pa_rtpoll_set_timer_relative(u->rtpoll, fill(u));
        } else {
            pa_rtpoll_set_timer_disabled(u->rtpoll);
        }

        int ret = pa_rtpoll_run(u->rtpoll);
        if (ret < 0) goto fail;
        if (ret == 0) return;
    }

fail:
    pa_asyncmsgq_post(u->thread_mq.outq, PA_MSGOBJECT(u->core), PA_CORE_MESSAGE_UNLOAD_MODULE, u->module, 0, NULL, NULL);
    pa_asyncmsgq_wait_for(u->thread_mq.inq, PA_MESSAGE_SHUTDOWN);
}

// The output lives in the app: when it goes away, so does this daemon.
static void output_event(pa_mainloop_api *api, pa_io_event *e, int fd, pa_io_event_flags_t events, void *userdata)
{
    struct userdata *u = userdata;
    char buf[16];

    if (!(events & (PA_IO_EVENT_HANGUP | PA_IO_EVENT_ERROR))) {
        ssize_t n = recv(fd, buf, sizeof buf, MSG_DONTWAIT);
        if (n > 0 || (n < 0 && (errno == EAGAIN || errno == EINTR))) return;
    }
    pa_log_info("The audio output has gone, exiting");
    api->io_free(e);
    u->io = NULL;
    pa_core_exit(u->core, true, 0);
}

static int connect_output(struct userdata *u, const char *path, const pa_sample_spec *ss, uint32_t buffer_frames)
{
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    if (strlen(path) >= sizeof addr.sun_path) {
        pa_log("Socket path too long: %s", path);
        return -1;
    }
    strcpy(addr.sun_path, path);

    u->fd = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
    if (u->fd < 0 || connect(u->fd, (struct sockaddr *)&addr, sizeof addr) < 0) {
        pa_log("Cannot connect to the audio output at %s: %s", path, pa_cstrerror(errno));
        return -1;
    }

    struct lunaris_audio_hello hello = {
        .magic = LUNARIS_AUDIO_MAGIC,
        .version = LUNARIS_AUDIO_VERSION,
        .rate = ss->rate,
        .channels = ss->channels,
        .format = ss->format == PA_SAMPLE_FLOAT32LE ? LUNARIS_AUDIO_F32 : LUNARIS_AUDIO_S16,
        .buffer_frames = buffer_frames,
    };
    if (send(u->fd, &hello, sizeof hello, MSG_NOSIGNAL) != sizeof hello) {
        pa_log("Cannot greet the audio output: %s", pa_cstrerror(errno));
        return -1;
    }

    struct lunaris_audio_reply reply;
    union {
        struct cmsghdr header;
        char space[CMSG_SPACE(sizeof(int))];
    } control;
    struct iovec iov = { .iov_base = &reply, .iov_len = sizeof reply };
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = &control, .msg_controllen = sizeof control };
    if (recvmsg(u->fd, &msg, MSG_CMSG_CLOEXEC) != sizeof reply) {
        pa_log("No answer from the audio output");
        return -1;
    }
    if (reply.status != 0) {
        pa_log("The audio output refused: %s", pa_cstrerror(-reply.status));
        return -1;
    }
    struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
    if (!c || c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) {
        pa_log("The audio output sent no ring");
        return -1;
    }
    int ring_fd;
    memcpy(&ring_fd, CMSG_DATA(c), sizeof ring_fd);

    u->frame_bytes = (uint32_t)pa_frame_size(ss);
    u->capacity = reply.capacity;
    u->ring_size = lunaris_audio_ring_size(u->capacity, u->frame_bytes);
    void *ring = mmap(NULL, u->ring_size, PROT_READ | PROT_WRITE, MAP_SHARED, ring_fd, 0);
    close(ring_fd);
    if (ring == MAP_FAILED) {
        pa_log("Cannot map the audio ring: %s", pa_cstrerror(errno));
        return -1;
    }
    u->ring = ring;
    if (u->ring->capacity != u->capacity || u->ring->frame_bytes != u->frame_bytes ||
        (u->capacity & (u->capacity - 1)) || u->capacity < 2 * buffer_frames) {
        pa_log("The audio ring doesn't match what was asked");
        return -1;
    }
    return 0;
}

int pa__init(pa_module *m)
{
    struct userdata *u;
    pa_modargs *ma;
    pa_sample_spec ss;
    pa_channel_map map;
    uint32_t buffer_msec = DEFAULT_BUFFER_MSEC;
    const char *path;

    if (!(ma = pa_modargs_new(m->argument, valid_modargs))) {
        pa_log("Failed to parse module arguments.");
        return -1;
    }

    m->userdata = u = pa_xnew0(struct userdata, 1);
    u->core = m->core;
    u->module = m;
    u->fd = -1;

    ss = m->core->default_sample_spec;
    map = m->core->default_channel_map;
    if (pa_modargs_get_sample_spec_and_channel_map(ma, &ss, &map, PA_CHANNEL_MAP_DEFAULT) < 0) {
        pa_log("Invalid sample format specification or channel map");
        goto fail;
    }
    if (ss.format != PA_SAMPLE_S16LE && ss.format != PA_SAMPLE_FLOAT32LE) {
        pa_log("Only s16le and float32le are supported");
        goto fail;
    }
    if (pa_modargs_get_value_u32(ma, "buffer_msec", &buffer_msec) < 0 || buffer_msec < 5 || buffer_msec > 1000) {
        pa_log("buffer_msec must be between 5 and 1000");
        goto fail;
    }
    if (!(path = pa_modargs_get_value(ma, "socket", NULL))) {
        pa_log("socket= is required");
        goto fail;
    }

    u->target = (uint32_t)((uint64_t)ss.rate * buffer_msec / 1000);
    if (connect_output(u, path, &ss, u->target) < 0) goto fail;

    u->rtpoll = pa_rtpoll_new();
    if (pa_thread_mq_init(&u->thread_mq, m->core->mainloop, u->rtpoll) < 0) {
        pa_log("pa_thread_mq_init() failed.");
        goto fail;
    }

    pa_sink_new_data data;
    pa_sink_new_data_init(&data);
    data.driver = __FILE__;
    data.module = m;
    pa_sink_new_data_set_name(&data, pa_modargs_get_value(ma, "sink_name", "lunaris"));
    pa_sink_new_data_set_sample_spec(&data, &ss);
    pa_sink_new_data_set_channel_map(&data, &map);
    pa_proplist_sets(data.proplist, PA_PROP_DEVICE_DESCRIPTION, "Android");
    pa_proplist_sets(data.proplist, PA_PROP_DEVICE_CLASS, "sound");
    u->sink = pa_sink_new(m->core, &data, PA_SINK_LATENCY);
    pa_sink_new_data_done(&data);
    if (!u->sink) {
        pa_log("Failed to create sink object.");
        goto fail;
    }

    u->sink->parent.process_msg = sink_process_msg;
    u->sink->set_state_in_io_thread = sink_set_state_in_io_thread_cb;
    u->sink->userdata = u;
    pa_sink_set_asyncmsgq(u->sink, u->thread_mq.inq);
    pa_sink_set_rtpoll(u->sink, u->rtpoll);
    pa_sink_set_max_rewind(u->sink, 0);
    pa_sink_set_max_request(u->sink, (size_t)u->target * u->frame_bytes);
    pa_sink_set_fixed_latency(u->sink, (pa_usec_t)buffer_msec * PA_USEC_PER_MSEC);

    u->io = m->core->mainloop->io_new(m->core->mainloop, u->fd,
                                      PA_IO_EVENT_INPUT | PA_IO_EVENT_HANGUP | PA_IO_EVENT_ERROR, output_event, u);

    if (!(u->thread = pa_thread_new("lunaris-sink", thread_func, u))) {
        pa_log("Failed to create thread.");
        goto fail;
    }
    pa_sink_put(u->sink);
    pa_modargs_free(ma);
    return 0;

fail:
    pa_modargs_free(ma);
    pa__done(m);
    return -1;
}

int pa__get_n_used(pa_module *m)
{
    struct userdata *u = m->userdata;
    return pa_sink_linked_by(u->sink);
}

void pa__done(pa_module *m)
{
    struct userdata *u = m->userdata;
    if (!u) return;

    if (u->sink) pa_sink_unlink(u->sink);
    if (u->thread) {
        pa_asyncmsgq_send(u->thread_mq.inq, NULL, PA_MESSAGE_SHUTDOWN, NULL, 0, NULL);
        pa_thread_free(u->thread);
    }
    if (u->thread_mq.inq) pa_thread_mq_done(&u->thread_mq);
    if (u->sink) pa_sink_unref(u->sink);
    if (u->rtpoll) pa_rtpoll_free(u->rtpoll);
    if (u->io) m->core->mainloop->io_free(u->io);
    if (u->ring) munmap(u->ring, u->ring_size);
    if (u->fd >= 0) close(u->fd);
    pa_xfree(u);
}
