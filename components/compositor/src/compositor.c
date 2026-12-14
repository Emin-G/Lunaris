// SPDX-License-Identifier: GPL-3.0-or-later
// Minimal Wayland compositor for Wine's winewayland.drv: wl_shm buffers are uploaded as textures on
// commit and composited with GLES into an ANativeWindow; touch is forwarded as a pointer and keys go
// to the active window with a bundled US keymap.
#include "compositor.h"
#include "renderer.h"

#include <android/log.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/input-event-codes.h>
#include <linux/memfd.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>
#include <wayland-server.h>

#include "lunaris-foreign-v1-server-protocol.h"
#include "text-input-unstable-v3-server-protocol.h"
#include "viewporter-server-protocol.h"
#include "xdg-shell-server-protocol.h"

#define TAG "LunarisCompositor"
#define LOG(prio, ...) __android_log_print(ANDROID_LOG_##prio, TAG, __VA_ARGS__)

struct viewport_state {
    bool has_source;
    double sx, sy, sw, sh;
    int32_t dw, dh;
};

// A region as the client built it, rectangles added and taken away in turn: replaying them is all a
// point test needs.
struct region {
    struct region_op {
        int32_t x, y, w, h;
        bool add;
    } *ops;
    int count;
};

struct surface {
    struct wl_resource *resource;
    struct wl_list link;

    struct wl_resource *buffer;
    bool attached;
    struct wl_listener buffer_destroy;
    int32_t pending_scale, scale;
    struct viewport_state pending_vp, vp;
    struct wl_resource *viewport;
    struct region pending_input, input; // where it takes pointer input, unless everywhere
    bool pending_input_all, input_all;
    struct wl_list pending_frames, frames;
    struct texture tex;

    struct surface *parent;
    struct wl_resource *subsurface;
    int32_t pending_x, pending_y, x, y;
    struct wl_list children; // bottom to top
    struct wl_list child_link;

    struct window *window;

    uint32_t hwnd;               // the Win32 window it shows, unique within its client's prefix
    struct wl_resource *foreign; // shown inside a window of another client of the same prefix
    uint32_t foreign_parent;
    int32_t foreign_x, foreign_y;
};

struct window {
    struct surface *surface;
    struct wl_resource *xdg_surface, *toplevel;
    int32_t min_w, min_h, max_w, max_h;
    struct window *parent; // the window a dialog belongs to
    bool maximized;
    uint32_t hold_until, last_configure; // see hold_maximized
    struct wl_list link; // comp.windows, bottom to top
    int32_t x, y;
    bool configured, placed;
};

struct event {
    int type;
    float x, y;
    uint32_t key;
    char *text, *preedit;
};

enum { EV_WINDOW = 100, EV_KEY_DOWN, EV_KEY_UP, EV_TEXT, EV_SCROLL, EV_SHOW, EV_EXPECT };

// Each program runs in its own Wine prefix; its windows are grouped by the prefix its client runs in.
struct client_prefix {
    struct wl_list link;
    struct wl_client *client;
    struct wl_listener destroy;
    char path[PATH_MAX];
};

struct caret {
    int32_t x, y, w, h;
};

struct text_input {
    struct wl_resource *resource;
    struct wl_list link;
    bool enabled, pending_enable, pending_disable, pending_caret_set;
    struct caret caret, pending_caret;
    uint32_t serial;
};

#define QUEUE_SIZE 256
#define MAX_KEYS 32
#define HOLD_MAXIMIZED_MS 5000
#define RECONFIGURE_MS 300
#define FIT_SLACK 48

// Real modifier bits of the bundled keymap (xkbcommon fixes the first eight indices).
#define MOD_SHIFT (1u << 0)
#define MOD_LOCK (1u << 1)
#define MOD_CONTROL (1u << 2)
#define MOD_ALT (1u << 3)
#define MOD_NUM (1u << 4)
#define MOD_SUPER (1u << 6)

static const char keymap[] = {
#embed "../../../third_party/xkeyboard-config/us.xkb"
    , 0
};

static struct {
    struct wl_display *display;
    struct wl_event_loop *loop;
    struct wl_list surfaces, windows, outputs, pointers, keyboards, text_inputs;
    int32_t width, height, dpi;
    bool repaint_scheduled;

    struct window *active, *moving;
    struct surface *focus, *grab;
    double px, py, move_dx, move_dy;
    bool pressed;
    uint32_t button;

    struct surface *key_focus;
    uint32_t keys[MAX_KEYS];
    unsigned nkeys;
    uint32_t mods_depressed, mods_locked;
    int keymap_fd;

    lunaris_text_input_callback text_input_callback;
    bool reported_enabled;
    struct caret reported_caret;

    struct wl_list prefixes; // struct client_prefix
    char shown[PATH_MAX];    // the Wine prefix whose windows are on screen; empty shows all
    char expect[PATH_MAX]; // a program launching in this prefix: report its first window
    char maximize[PATH_MAX]; // and the next main window from this prefix opens maximised
    lunaris_window_ready_callback ready_callback;

    pthread_mutex_t lock; // guards the window handoff and the queue
    pthread_cond_t window_done;
    ANativeWindow *native; // set from Java, not yet taken by the renderer
    unsigned window_serial, window_applied;
    int wake_fd;
    struct event queue[QUEUE_SIZE];
    unsigned head, tail;
} comp = { .lock = PTHREAD_MUTEX_INITIALIZER, .window_done = PTHREAD_COND_INITIALIZER, .wake_fd = -1,
            .keymap_fd = -1 };

static void set_key_focus(struct surface *s);
static const char *client_prefix(struct wl_client *client);
static void report_text_input(void);

static uint32_t now_ms(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint32_t)(ts.tv_sec * 1000 + ts.tv_nsec / 1000000);
}

static void list_unlink(struct wl_list *l)
{
    wl_list_remove(l);
    wl_list_init(l);
}

static void unlink_resource(struct wl_resource *r)
{
    wl_list_remove(wl_resource_get_link(r));
}

// For interfaces whose requests we can ignore: only honour the destructor.
static int inert_dispatch(const void *impl, void *target, uint32_t opcode, const struct wl_message *msg,
                          union wl_argument *args)
{
    if (!strcmp(msg->name, "destroy") || !strcmp(msg->name, "release")) wl_resource_destroy(target);
    return 0;
}

static struct wl_resource *create_inert(struct wl_client *client, const struct wl_interface *iface,
                                        int version, uint32_t id, struct wl_list *list)
{
    struct wl_resource *r = wl_resource_create(client, iface, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return NULL;
    }
    wl_resource_set_dispatcher(r, inert_dispatch, NULL, NULL, list ? unlink_resource : NULL);
    if (list) wl_list_insert(list, wl_resource_get_link(r));
    return r;
}

static void surface_size(const struct surface *s, int32_t *w, int32_t *h)
{
    int32_t scale = s->scale > 0 ? s->scale : 1;
    if (s->vp.dw > 0) {
        *w = s->vp.dw;
        *h = s->vp.dh;
    } else if (s->vp.has_source) {
        *w = (int32_t)s->vp.sw;
        *h = (int32_t)s->vp.sh;
    } else {
        *w = s->tex.width / scale;
        *h = s->tex.height / scale;
    }
}

/* Rendering */

static inline int32_t clamp(int32_t v, int32_t lo, int32_t hi)
{
    return v < lo ? lo : v > hi ? hi : v;
}

static void draw_surface(const struct surface *s, int32_t x, int32_t y);

// Children of this window drawn by other processes, such as a web view: above the window's own
// contents, below its subsurfaces.
static void draw_foreign(const struct surface *parent, int32_t x, int32_t y)
{
    const char *prefix = NULL;
    const struct surface *f;
    wl_list_for_each(f, &comp.surfaces, link) {
        if (!f->foreign || f->foreign_parent != parent->hwnd || f == parent) continue;
        if (!prefix) prefix = client_prefix(wl_resource_get_client(parent->resource));
        if (strcmp(client_prefix(wl_resource_get_client(f->resource)), prefix)) continue;
        draw_surface(f, x + f->foreign_x, y + f->foreign_y);
    }
}

static void draw_surface(const struct surface *s, int32_t x, int32_t y)
{
    if (!s->tex.id) return;
    int32_t scale = s->scale > 0 ? s->scale : 1, dw, dh;
    float sx = 0, sy = 0, sw = s->tex.width, sh = s->tex.height;
    if (s->vp.has_source) {
        sx = s->vp.sx * scale;
        sy = s->vp.sy * scale;
        sw = s->vp.sw * scale;
        sh = s->vp.sh * scale;
    }
    surface_size(s, &dw, &dh);
    renderer_draw(&s->tex, sx, sy, sw, sh, x, y, dw, dh);
    if (s->hwnd) draw_foreign(s, x, y);

    const struct surface *c;
    wl_list_for_each(c, &s->children, child_link) draw_surface(c, x + c->x, y + c->y);
}

static void fire_frames(void)
{
    uint32_t time = now_ms();
    struct surface *s;
    wl_list_for_each(s, &comp.surfaces, link) {
        struct wl_resource *r, *tmp;
        wl_resource_for_each_safe(r, tmp, &s->frames) {
            wl_callback_send_done(r, time);
            wl_resource_destroy(r);
        }
    }
}

static void forget_prefix(struct wl_listener *listener, void *data)
{
    struct client_prefix *p = wl_container_of(listener, p, destroy);
    wl_list_remove(&p->link);
    free(p);
}

// WINEPREFIX from the client's environment, read once: Wine's processes are ours, so it is readable.
static const char *client_prefix(struct wl_client *client)
{
    struct client_prefix *p;
    wl_list_for_each(p, &comp.prefixes, link) {
        if (p->client == client) return p->path;
    }
    p = calloc(1, sizeof *p);
    if (!p) return "";
    p->client = client;
    pid_t pid;
    wl_client_get_credentials(client, &pid, NULL, NULL);
    char name[64], env[16384];
    snprintf(name, sizeof name, "/proc/%d/environ", pid);
    int fd = open(name, O_RDONLY | O_CLOEXEC);
    ssize_t n = fd >= 0 ? read(fd, env, sizeof env - 1) : -1;
    if (fd >= 0) close(fd);
    if (n > 0) env[n] = 0;
    for (ssize_t i = 0; n > 0 && i < n; i += (ssize_t)strlen(env + i) + 1) {
        if (!strncmp(env + i, "WINEPREFIX=", 11)) {
            snprintf(p->path, sizeof p->path, "%s", env + i + 11);
            break;
        }
    }
    p->destroy.notify = forget_prefix;
    wl_client_add_destroy_listener(client, &p->destroy);
    wl_list_insert(&comp.prefixes, &p->link);
    LOG(INFO, "client %d runs in %s", pid, p->path[0] ? p->path : "(no prefix)");
    return p->path;
}

static bool shown(const struct window *w)
{
    return !comp.shown[0] || (w->surface && !strcmp(client_prefix(wl_resource_get_client(w->surface->resource)), comp.shown));
}

static void repaint(void *data)
{
    comp.repaint_scheduled = false;
    int32_t width, height;
    if (renderer_begin(&width, &height)) {
        struct window *w;
        wl_list_for_each(w, &comp.windows, link) {
            if (w->surface && w->placed && shown(w)) draw_surface(w->surface, w->x, w->y);
        }
        renderer_end();
    }
    fire_frames();
}

static void schedule_repaint(void)
{
    if (comp.repaint_scheduled) return;
    comp.repaint_scheduled = true;
    wl_event_loop_add_idle(comp.loop, repaint, NULL);
}

/* Windows */

static void send_configure(struct window *w)
{
    struct wl_array states;
    wl_array_init(&states);
    uint32_t *state;
    if (w == comp.active && (state = wl_array_add(&states, sizeof *state))) *state = XDG_TOPLEVEL_STATE_ACTIVATED;
    if (w->maximized && (state = wl_array_add(&states, sizeof *state))) *state = XDG_TOPLEVEL_STATE_MAXIMIZED;
    if (w->maximized) xdg_toplevel_send_configure(w->toplevel, comp.width, comp.height, &states);
    else xdg_toplevel_send_configure(w->toplevel, 0, 0, &states);
    wl_array_release(&states);
    xdg_surface_send_configure(w->xdg_surface, wl_display_next_serial(comp.display));
}

// Dialogs left behind by a window that goes away no longer belong to it.
static void orphan(struct window *gone)
{
    struct window *w;
    wl_list_for_each(w, &comp.windows, link) if (w->parent == gone) w->parent = NULL;
}

static bool belongs_to(const struct window *w, const struct window *owner)
{
    int depth = 0;
    for (const struct window *p = w->parent; p && depth < 16; p = p->parent, depth++)
        if (p == owner) return true;
    return false;
}

// Brings w to the top with the windows it owns, its dialogs say, kept above it, as on Windows.
// Focus stays with w: Wine itself sends input on to a dialog that blocks its owner.
static void bring_to_top(struct window *w)
{
    struct wl_list dialogs;
    struct window *o, *tmp;
    wl_list_init(&dialogs);
    list_unlink(&w->link);
    wl_list_insert(comp.windows.prev, &w->link);
    wl_list_for_each_safe(o, tmp, &comp.windows, link) {
        if (o == w || !belongs_to(o, w)) continue;
        wl_list_remove(&o->link);
        wl_list_insert(dialogs.prev, &o->link);
    }
    wl_list_insert_list(comp.windows.prev, &dialogs);
}

static void activate(struct window *w)
{
    if (w) bring_to_top(w);
    if (w == comp.active) return;
    struct window *old = comp.active;
    comp.active = w;
    if (old && old->toplevel && old->configured) send_configure(old);
    if (w && w->toplevel && w->configured) send_configure(w);
    set_key_focus(w ? w->surface : NULL);
}

// Fills the screen, as if the window's maximise button were pressed; Wine follows the request.
static void maximize(struct window *w, bool on)
{
    if (w->maximized == on) return;
    LOG(INFO, "%s a window", on ? "maximising" : "restoring");
    w->maximized = on;
    if (on) {
        w->x = w->y = 0;
    } else {
        // Centre the window again once it is back at its own size.
        w->placed = false;
    }
    if (w->configured) send_configure(w);
    schedule_repaint();
}

// Resizable top-level windows are main windows; dialogs and splashes have a fixed size or a parent.
static bool main_window(const struct window *w)
{
    bool fixed = w->min_w > 0 && w->min_w == w->max_w && w->min_h == w->max_h;
    return !w->parent && !fixed;
}

static bool expected(const struct window *w)
{
    return comp.expect[0] && !strcmp(client_prefix(wl_resource_get_client(w->surface->resource)), comp.expect);
}

// The program being launched has a window worth showing: tell Java, once.
static void window_ready(void)
{
    char prefix[PATH_MAX];
    snprintf(prefix, sizeof prefix, "%s", comp.expect);
    comp.expect[0] = 0;
    LOG(INFO, "window ready in %s", prefix);
    if (comp.ready_callback) comp.ready_callback(prefix);
}

// A window held maximised while its program settles: programs often restore a saved size right
// after creating their window, so ask again until it fits, and report it ready once it does.
static void hold_maximized(struct window *w)
{
    uint32_t now = now_ms();
    if ((int32_t)(now - w->hold_until) > 0) {
        w->hold_until = 0;
        if (expected(w)) window_ready();
        return;
    }
    int32_t width, height;
    surface_size(w->surface, &width, &height);
    if (abs(width - comp.width) <= FIT_SLACK && abs(height - comp.height) <= FIT_SLACK) {
        if (expected(w)) window_ready();
    } else if (w->maximized && now - w->last_configure > RECONFIGURE_MS) {
        w->last_configure = now;
        send_configure(w);
    }
}

static void place(struct window *w)
{
    // A dialog shown first (say, a startup error) leaves the maximise for the main window after it.
    bool hold = comp.maximize[0] && main_window(w) &&
                !strcmp(client_prefix(wl_resource_get_client(w->surface->resource)), comp.maximize);
    if (hold) {
        comp.maximize[0] = 0;
        maximize(w, true);
        w->hold_until = w->last_configure = now_ms();
        w->hold_until += HOLD_MAXIMIZED_MS;
    }
    int32_t width, height, count = 0;
    struct window *other;
    wl_list_for_each(other, &comp.windows, link) count += other->placed;
    surface_size(w->surface, &width, &height);
    int32_t offset = (count % 8) * 32;
    if (w->maximized) {
        w->x = w->y = 0;
    } else {
        w->x = clamp((comp.width - width) / 2 + offset, 0, comp.width > width ? comp.width - width : 0);
        w->y = clamp((comp.height - height) / 2 + offset, 0, comp.height > height ? comp.height - height : 0);
    }
    w->placed = true;
    LOG(INFO, "placed %dx%d (buffer %dx%d scale %d) at %d,%d", width, height, w->surface->tex.width,
        w->surface->tex.height, w->surface->scale, w->x, w->y);
    // A program in the background doesn't take focus from the one on screen.
    if (shown(w)) activate(w);
    // Dialogs and windows meant to keep their size are ready as soon as they show.
    if (hold) hold_maximized(w);
    else if (expected(w)) window_ready();
}

static struct window *root_window(struct surface *s)
{
    while (s->parent) s = s->parent;
    return s->window && s->window->toplevel ? s->window : NULL;
}

/* wl_surface */

static void copy_buffer(struct surface *s, struct wl_resource *buffer)
{
    struct wl_shm_buffer *shm = wl_shm_buffer_get(buffer);
    if (!shm) {
        LOG(WARN, "ignoring non-shm buffer");
        return;
    }
    // GL copies the pixels before returning, so the buffer can be released right after.
    wl_shm_buffer_begin_access(shm);
    renderer_upload(&s->tex, wl_shm_buffer_get_data(shm), wl_shm_buffer_get_width(shm),
                    wl_shm_buffer_get_height(shm), wl_shm_buffer_get_stride(shm),
                    wl_shm_buffer_get_format(shm) != WL_SHM_FORMAT_ARGB8888);
    wl_shm_buffer_end_access(shm);
}

static void set_buffer(struct surface *s, struct wl_resource *buffer)
{
    if (s->buffer) wl_list_remove(&s->buffer_destroy.link);
    s->buffer = buffer;
    if (buffer) wl_resource_add_destroy_listener(buffer, &s->buffer_destroy);
}

static void handle_buffer_destroy(struct wl_listener *listener, void *data)
{
    struct surface *s = wl_container_of(listener, s, buffer_destroy);
    wl_list_remove(&s->buffer_destroy.link);
    s->buffer = NULL;
}

static void destroy_resource(struct wl_client *client, struct wl_resource *r)
{
    wl_resource_destroy(r);
}

static void surface_attach(struct wl_client *client, struct wl_resource *r, struct wl_resource *buffer,
                           int32_t x, int32_t y)
{
    struct surface *s = wl_resource_get_user_data(r);
    set_buffer(s, buffer);
    s->attached = true;
}

static void surface_damage(struct wl_client *client, struct wl_resource *r, int32_t x, int32_t y,
                           int32_t w, int32_t h)
{
}

static void surface_frame(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    struct surface *s = wl_resource_get_user_data(r);
    struct wl_resource *cb = wl_resource_create(client, &wl_callback_interface, 1, id);
    if (!cb) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(cb, NULL, NULL, unlink_resource);
    wl_list_insert(&s->pending_frames, wl_resource_get_link(cb));
}

static bool region_contains(const struct region *region, int32_t x, int32_t y)
{
    bool in = false;
    for (int i = 0; i < region->count; i++) {
        const struct region_op *op = &region->ops[i];
        if (x >= op->x && y >= op->y && x < op->x + op->w && y < op->y + op->h) in = op->add;
    }
    return in;
}

static void region_copy(struct region *to, const struct region *from)
{
    struct region_op *ops = from->count ? malloc(from->count * sizeof *ops) : NULL;
    if (from->count && !ops) return;
    if (ops) memcpy(ops, from->ops, from->count * sizeof *ops);
    free(to->ops);
    to->ops = ops;
    to->count = ops ? from->count : 0;
}

static void surface_set_opaque_region(struct wl_client *client, struct wl_resource *r, struct wl_resource *region)
{
}

// Wine gives the surfaces it draws Vulkan and OpenGL into an empty one, so clicks reach the window below.
static void surface_set_input_region(struct wl_client *client, struct wl_resource *r, struct wl_resource *region)
{
    struct surface *s = wl_resource_get_user_data(r);
    s->pending_input_all = !region;
    if (region) region_copy(&s->pending_input, wl_resource_get_user_data(region));
}

static void surface_commit(struct wl_client *client, struct wl_resource *r)
{
    struct surface *s = wl_resource_get_user_data(r);
    s->scale = s->pending_scale;
    s->vp = s->pending_vp;
    s->input_all = s->pending_input_all;
    if (!s->input_all) region_copy(&s->input, &s->pending_input);
    if (s->attached) {
        s->attached = false;
        if (s->buffer) {
            copy_buffer(s, s->buffer);
            wl_buffer_send_release(s->buffer);
            set_buffer(s, NULL);
        } else {
            renderer_release(&s->tex);
        }
    }
    struct surface *c;
    wl_list_for_each(c, &s->children, child_link) {
        c->x = c->pending_x;
        c->y = c->pending_y;
    }
    wl_list_insert_list(&s->frames, &s->pending_frames);
    wl_list_init(&s->pending_frames);

    struct window *w = s->window;
    if (w && w->toplevel) {
        if (!w->configured) {
            w->configured = true;
            send_configure(w);
        } else if (!w->placed && s->tex.id) {
            place(w);
        } else if (w->hold_until) {
            hold_maximized(w);
        }
    }
    schedule_repaint();
}

static void surface_set_buffer_transform(struct wl_client *client, struct wl_resource *r, int32_t transform)
{
}

static void surface_set_buffer_scale(struct wl_client *client, struct wl_resource *r, int32_t scale)
{
    struct surface *s = wl_resource_get_user_data(r);
    s->pending_scale = scale;
}

static const struct wl_surface_interface surface_impl = {
    .destroy = destroy_resource,
    .attach = surface_attach,
    .damage = surface_damage,
    .frame = surface_frame,
    .set_opaque_region = surface_set_opaque_region,
    .set_input_region = surface_set_input_region,
    .commit = surface_commit,
    .set_buffer_transform = surface_set_buffer_transform,
    .set_buffer_scale = surface_set_buffer_scale,
    .damage_buffer = surface_damage,
};

static void destroy_frames(struct wl_list *frames)
{
    struct wl_resource *cb, *tmp;
    wl_resource_for_each_safe(cb, tmp, frames) wl_resource_destroy(cb);
}

static void surface_free(struct wl_resource *r)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (comp.focus == s) comp.focus = NULL;
    if (comp.grab == s) comp.grab = NULL;
    if (comp.key_focus == s) {
        comp.key_focus = NULL;
        report_text_input();
    }
    struct surface *c, *tmp;
    wl_list_for_each_safe(c, tmp, &s->children, child_link) {
        c->parent = NULL;
        list_unlink(&c->child_link);
    }
    list_unlink(&s->child_link);
    if (s->window) {
        list_unlink(&s->window->link);
        s->window->surface = NULL;
    }
    if (s->viewport) wl_resource_set_user_data(s->viewport, NULL);
    if (s->subsurface) wl_resource_set_user_data(s->subsurface, NULL);
    if (s->foreign) wl_resource_set_user_data(s->foreign, NULL);
    set_buffer(s, NULL);
    destroy_frames(&s->pending_frames);
    destroy_frames(&s->frames);
    renderer_release(&s->tex);
    wl_list_remove(&s->link);
    free(s->pending_input.ops);
    free(s->input.ops);
    free(s);
    schedule_repaint();
}

/* wl_compositor */

static void compositor_create_surface(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    struct surface *s = calloc(1, sizeof *s);
    struct wl_resource *res = s ? wl_resource_create(client, &wl_surface_interface,
                                                     wl_resource_get_version(r), id) : NULL;
    if (!res) {
        free(s);
        wl_client_post_no_memory(client);
        return;
    }
    s->resource = res;
    s->scale = s->pending_scale = 1;
    s->vp.dw = s->pending_vp.dw = -1;
    s->input_all = s->pending_input_all = true;
    s->buffer_destroy.notify = handle_buffer_destroy;
    wl_list_init(&s->pending_frames);
    wl_list_init(&s->frames);
    wl_list_init(&s->children);
    wl_list_init(&s->child_link);
    wl_list_insert(&comp.surfaces, &s->link);
    wl_resource_set_implementation(res, &surface_impl, s, surface_free);
}

static void region_change(struct wl_resource *r, int32_t x, int32_t y, int32_t w, int32_t h, bool add)
{
    struct region *region = wl_resource_get_user_data(r);
    struct region_op *ops = realloc(region->ops, (region->count + 1) * sizeof *ops);
    if (!ops) {
        wl_resource_post_no_memory(r);
        return;
    }
    ops[region->count++] = (struct region_op){ x, y, w, h, add };
    region->ops = ops;
}

static void region_add(struct wl_client *client, struct wl_resource *r, int32_t x, int32_t y, int32_t w, int32_t h)
{
    region_change(r, x, y, w, h, true);
}

static void region_subtract(struct wl_client *client, struct wl_resource *r, int32_t x, int32_t y, int32_t w, int32_t h)
{
    region_change(r, x, y, w, h, false);
}

static const struct wl_region_interface region_impl = {
    .destroy = destroy_resource,
    .add = region_add,
    .subtract = region_subtract,
};

static void region_free(struct wl_resource *r)
{
    struct region *region = wl_resource_get_user_data(r);
    free(region->ops);
    free(region);
}

static void compositor_create_region(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    struct region *region = calloc(1, sizeof *region);
    struct wl_resource *res = region ? wl_resource_create(client, &wl_region_interface, 1, id) : NULL;
    if (!res) {
        free(region);
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(res, &region_impl, region, region_free);
}

static const struct wl_compositor_interface compositor_impl = {
    .create_surface = compositor_create_surface,
    .create_region = compositor_create_region,
};

static void bind_compositor(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = wl_resource_create(client, &wl_compositor_interface, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(r, &compositor_impl, NULL, NULL);
}

/* lunaris_foreign_v1 */

static void foreign_child_set_position(struct wl_client *client, struct wl_resource *r, int32_t x, int32_t y)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (!s) return;
    s->foreign_x = x;
    s->foreign_y = y;
    schedule_repaint();
}

static const struct lunaris_foreign_child_v1_interface foreign_child_impl = {
    .destroy = destroy_resource,
    .set_position = foreign_child_set_position,
};

static void foreign_child_free(struct wl_resource *r)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (!s) return;
    s->foreign = NULL;
    schedule_repaint();
}

static void foreign_set_window(struct wl_client *client, struct wl_resource *r, struct wl_resource *surface,
                               uint32_t window)
{
    struct surface *s = wl_resource_get_user_data(surface);
    s->hwnd = window;
}

static void foreign_get_child(struct wl_client *client, struct wl_resource *r, uint32_t id,
                              struct wl_resource *surface, uint32_t parent)
{
    struct surface *s = wl_resource_get_user_data(surface);
    struct wl_resource *res = wl_resource_create(client, &lunaris_foreign_child_v1_interface, 1, id);
    if (!res) {
        wl_client_post_no_memory(client);
        return;
    }
    if (s->foreign) wl_resource_set_user_data(s->foreign, NULL);
    s->foreign = res;
    s->foreign_parent = parent;
    s->foreign_x = s->foreign_y = 0;
    wl_resource_set_implementation(res, &foreign_child_impl, s, foreign_child_free);
}

static const struct lunaris_foreign_v1_interface foreign_impl = {
    .destroy = destroy_resource,
    .set_window = foreign_set_window,
    .get_child = foreign_get_child,
};

static void bind_foreign(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = wl_resource_create(client, &lunaris_foreign_v1_interface, 1, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(r, &foreign_impl, NULL, NULL);
}

/* wl_subcompositor */

static void subsurface_destroy(struct wl_client *client, struct wl_resource *r)
{
    wl_resource_destroy(r);
}

static void subsurface_set_position(struct wl_client *client, struct wl_resource *r, int32_t x, int32_t y)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (!s) return;
    s->pending_x = x;
    s->pending_y = y;
}

static void subsurface_restack(struct wl_resource *r, struct wl_resource *sibling_res, bool above)
{
    struct surface *s = wl_resource_get_user_data(r);
    struct surface *sibling = wl_resource_get_user_data(sibling_res);
    if (!s || !s->parent || !sibling) return;
    list_unlink(&s->child_link);
    if (sibling == s->parent)
        wl_list_insert(&s->parent->children, &s->child_link);
    else if (above)
        wl_list_insert(&sibling->child_link, &s->child_link);
    else
        wl_list_insert(sibling->child_link.prev, &s->child_link);
    schedule_repaint();
}

static void subsurface_place_above(struct wl_client *client, struct wl_resource *r, struct wl_resource *sibling)
{
    subsurface_restack(r, sibling, true);
}

static void subsurface_place_below(struct wl_client *client, struct wl_resource *r, struct wl_resource *sibling)
{
    subsurface_restack(r, sibling, false);
}

static void subsurface_set_sync(struct wl_client *client, struct wl_resource *r)
{
}

static const struct wl_subsurface_interface subsurface_impl = {
    .destroy = subsurface_destroy,
    .set_position = subsurface_set_position,
    .place_above = subsurface_place_above,
    .place_below = subsurface_place_below,
    .set_sync = subsurface_set_sync,
    .set_desync = subsurface_set_sync,
};

static void subsurface_free(struct wl_resource *r)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (!s) return;
    s->subsurface = NULL;
    s->parent = NULL;
    list_unlink(&s->child_link);
    schedule_repaint();
}

static void subcompositor_get_subsurface(struct wl_client *client, struct wl_resource *r, uint32_t id,
                                         struct wl_resource *surface_res, struct wl_resource *parent_res)
{
    struct surface *s = wl_resource_get_user_data(surface_res);
    struct surface *parent = wl_resource_get_user_data(parent_res);
    if (s->subsurface || s->window) {
        wl_resource_post_error(r, WL_SUBCOMPOSITOR_ERROR_BAD_SURFACE, "surface already has a role");
        return;
    }
    struct wl_resource *res = wl_resource_create(client, &wl_subsurface_interface, 1, id);
    if (!res) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(res, &subsurface_impl, s, subsurface_free);
    s->subsurface = res;
    s->parent = parent;
    wl_list_insert(parent->children.prev, &s->child_link);
}

static const struct wl_subcompositor_interface subcompositor_impl = {
    .destroy = destroy_resource,
    .get_subsurface = subcompositor_get_subsurface,
};

static void bind_subcompositor(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = wl_resource_create(client, &wl_subcompositor_interface, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(r, &subcompositor_impl, NULL, NULL);
}

/* wp_viewporter */

static void viewport_set_source(struct wl_client *client, struct wl_resource *r, wl_fixed_t x, wl_fixed_t y,
                                wl_fixed_t w, wl_fixed_t h)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (!s) return;
    struct viewport_state *vp = &s->pending_vp;
    vp->has_source = !(x == wl_fixed_from_int(-1) && y == x && w == x && h == x);
    vp->sx = wl_fixed_to_double(x);
    vp->sy = wl_fixed_to_double(y);
    vp->sw = wl_fixed_to_double(w);
    vp->sh = wl_fixed_to_double(h);
}

static void viewport_set_destination(struct wl_client *client, struct wl_resource *r, int32_t w, int32_t h)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (!s) return;
    s->pending_vp.dw = w;
    s->pending_vp.dh = h;
}

static const struct wp_viewport_interface viewport_impl = {
    .destroy = destroy_resource,
    .set_source = viewport_set_source,
    .set_destination = viewport_set_destination,
};

static void viewport_free(struct wl_resource *r)
{
    struct surface *s = wl_resource_get_user_data(r);
    if (!s) return;
    s->viewport = NULL;
    s->pending_vp = (struct viewport_state){ .dw = -1 };
}

static void viewporter_get_viewport(struct wl_client *client, struct wl_resource *r, uint32_t id,
                                    struct wl_resource *surface_res)
{
    struct surface *s = wl_resource_get_user_data(surface_res);
    if (s->viewport) {
        wl_resource_post_error(r, WP_VIEWPORTER_ERROR_VIEWPORT_EXISTS, "surface already has a viewport");
        return;
    }
    struct wl_resource *res = wl_resource_create(client, &wp_viewport_interface, 1, id);
    if (!res) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(res, &viewport_impl, s, viewport_free);
    s->viewport = res;
}

static const struct wp_viewporter_interface viewporter_impl = {
    .destroy = destroy_resource,
    .get_viewport = viewporter_get_viewport,
};

static void bind_viewporter(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = wl_resource_create(client, &wp_viewporter_interface, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(r, &viewporter_impl, NULL, NULL);
}

/* xdg_shell */

static int toplevel_dispatch(const void *impl, void *target, uint32_t opcode, const struct wl_message *msg,
                             union wl_argument *args)
{
    struct wl_resource *r = target;
    struct window *w = wl_resource_get_user_data(r);
    if (!strcmp(msg->name, "destroy")) {
        wl_resource_destroy(r);
    } else if (!strcmp(msg->name, "set_title")) {
        LOG(INFO, "toplevel title: %s", args[0].s ? args[0].s : "");
    } else if (!w) {
        return 0;
    } else if (!strcmp(msg->name, "set_parent")) {
        struct window *parent = args[0].o ? wl_resource_get_user_data((struct wl_resource *)args[0].o) : NULL;
        w->parent = parent != w ? parent : NULL;
    } else if (!strcmp(msg->name, "set_min_size")) {
        w->min_w = args[0].i;
        w->min_h = args[1].i;
    } else if (!strcmp(msg->name, "set_max_size")) {
        w->max_w = args[0].i;
        w->max_h = args[1].i;
    } else if (!strcmp(msg->name, "set_maximized")) {
        maximize(w, true);
    } else if (!strcmp(msg->name, "unset_maximized")) {
        // The user restored it: stop holding it maximised.
        w->hold_until = 0;
        maximize(w, false);
    } else if (!strcmp(msg->name, "move") && comp.pressed && comp.button == BTN_LEFT) {
        comp.moving = w;
        comp.move_dx = comp.px - w->x;
        comp.move_dy = comp.py - w->y;
    }
    return 0;
}

static void toplevel_free(struct wl_resource *r)
{
    struct window *w = wl_resource_get_user_data(r);
    if (!w) return;
    w->toplevel = NULL;
    w->parent = NULL;
    orphan(w);
    w->configured = w->placed = false;
    list_unlink(&w->link);
    if (comp.moving == w) comp.moving = NULL;
    if (comp.active == w) {
        comp.active = NULL;
        set_key_focus(NULL);
    }
    schedule_repaint();
}

static void xdg_surface_get_toplevel(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    struct window *w = wl_resource_get_user_data(r);
    if (!w || !w->surface || w->toplevel) {
        wl_resource_post_error(r, XDG_SURFACE_ERROR_ALREADY_CONSTRUCTED, "xdg_surface already has a role");
        return;
    }
    struct wl_resource *res = wl_resource_create(client, &xdg_toplevel_interface, wl_resource_get_version(r), id);
    if (!res) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_dispatcher(res, toplevel_dispatch, NULL, w, toplevel_free);
    w->toplevel = res;
    wl_list_insert(comp.windows.prev, &w->link);
}

static void xdg_surface_get_popup(struct wl_client *client, struct wl_resource *r, uint32_t id,
                                  struct wl_resource *parent, struct wl_resource *positioner)
{
    LOG(WARN, "xdg_popup is not supported");
    create_inert(client, &xdg_popup_interface, wl_resource_get_version(r), id, NULL);
}

static void xdg_surface_set_window_geometry(struct wl_client *client, struct wl_resource *r, int32_t x,
                                            int32_t y, int32_t w, int32_t h)
{
}

static void xdg_surface_ack_configure(struct wl_client *client, struct wl_resource *r, uint32_t serial)
{
}

static const struct xdg_surface_interface xdg_surface_impl = {
    .destroy = destroy_resource,
    .get_toplevel = xdg_surface_get_toplevel,
    .get_popup = xdg_surface_get_popup,
    .set_window_geometry = xdg_surface_set_window_geometry,
    .ack_configure = xdg_surface_ack_configure,
};

static void xdg_surface_free(struct wl_resource *r)
{
    struct window *w = wl_resource_get_user_data(r);
    orphan(w);
    if (w->toplevel) wl_resource_set_user_data(w->toplevel, NULL);
    if (w->surface) w->surface->window = NULL;
    list_unlink(&w->link);
    if (comp.moving == w) comp.moving = NULL;
    if (comp.active == w) {
        comp.active = NULL;
        set_key_focus(NULL);
    }
    free(w);
    schedule_repaint();
}

static void wm_base_get_xdg_surface(struct wl_client *client, struct wl_resource *r, uint32_t id,
                                    struct wl_resource *surface_res)
{
    struct surface *s = wl_resource_get_user_data(surface_res);
    if (s->window || s->subsurface) {
        wl_resource_post_error(r, XDG_WM_BASE_ERROR_ROLE, "surface already has a role");
        return;
    }
    struct window *w = calloc(1, sizeof *w);
    struct wl_resource *res = w ? wl_resource_create(client, &xdg_surface_interface,
                                                     wl_resource_get_version(r), id) : NULL;
    if (!res) {
        free(w);
        wl_client_post_no_memory(client);
        return;
    }
    w->surface = s;
    w->xdg_surface = res;
    wl_list_init(&w->link);
    s->window = w;
    wl_resource_set_implementation(res, &xdg_surface_impl, w, xdg_surface_free);
}

static void wm_base_create_positioner(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    create_inert(client, &xdg_positioner_interface, wl_resource_get_version(r), id, NULL);
}

static void wm_base_pong(struct wl_client *client, struct wl_resource *r, uint32_t serial)
{
}

static const struct xdg_wm_base_interface wm_base_impl = {
    .destroy = destroy_resource,
    .create_positioner = wm_base_create_positioner,
    .get_xdg_surface = wm_base_get_xdg_surface,
    .pong = wm_base_pong,
};

static void bind_wm_base(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = wl_resource_create(client, &xdg_wm_base_interface, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(r, &wm_base_impl, NULL, NULL);
}

/* wl_output */

static void send_output(struct wl_resource *r)
{
    int32_t dpi = comp.dpi > 0 ? comp.dpi : 160;
    wl_output_send_geometry(r, 0, 0, comp.width * 254 / (dpi * 10), comp.height * 254 / (dpi * 10),
                            WL_OUTPUT_SUBPIXEL_UNKNOWN, "Lunaris", "Display", WL_OUTPUT_TRANSFORM_NORMAL);
    wl_output_send_mode(r, WL_OUTPUT_MODE_CURRENT | WL_OUTPUT_MODE_PREFERRED, comp.width, comp.height, 60000);
    if (wl_resource_get_version(r) >= WL_OUTPUT_SCALE_SINCE_VERSION) wl_output_send_scale(r, 1);
    if (wl_resource_get_version(r) >= WL_OUTPUT_DONE_SINCE_VERSION) wl_output_send_done(r);
}

static void bind_output(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = create_inert(client, &wl_output_interface, version, id, &comp.outputs);
    if (r) send_output(r);
}

/* wl_seat */

#define for_each_pointer(r, client)                         \
    wl_resource_for_each(r, &comp.pointers)                 \
        if (wl_resource_get_client(r) == (client))

static void pointer_frame(struct wl_resource *r)
{
    if (wl_resource_get_version(r) >= WL_POINTER_FRAME_SINCE_VERSION) wl_pointer_send_frame(r);
}

static bool local_coords(struct surface *s, wl_fixed_t *x, wl_fixed_t *y)
{
    int32_t ox = 0, oy = 0;
    struct surface *root = s;
    for (; root->parent; root = root->parent) {
        ox += root->x;
        oy += root->y;
    }
    if (!root->window || !root->window->toplevel) return false;
    *x = wl_fixed_from_double(comp.px - root->window->x - ox);
    *y = wl_fixed_from_double(comp.py - root->window->y - oy);
    return true;
}

static void pointer_enter(struct surface *s)
{
    wl_fixed_t x, y;
    if (!local_coords(s, &x, &y)) return;
    uint32_t serial = wl_display_next_serial(comp.display);
    struct wl_resource *r;
    for_each_pointer(r, wl_resource_get_client(s->resource)) {
        wl_pointer_send_enter(r, serial, s->resource, x, y);
        pointer_frame(r);
    }
}

static void pointer_leave(struct surface *s)
{
    uint32_t serial = wl_display_next_serial(comp.display);
    struct wl_resource *r;
    for_each_pointer(r, wl_resource_get_client(s->resource)) {
        wl_pointer_send_leave(r, serial, s->resource);
        pointer_frame(r);
    }
}

static void pointer_motion(struct surface *s)
{
    wl_fixed_t x, y;
    if (!local_coords(s, &x, &y)) return;
    uint32_t time = now_ms();
    struct wl_resource *r;
    for_each_pointer(r, wl_resource_get_client(s->resource)) {
        wl_pointer_send_motion(r, time, x, y);
        pointer_frame(r);
    }
}

static void pointer_button(struct surface *s, uint32_t button, uint32_t state)
{
    uint32_t serial = wl_display_next_serial(comp.display), time = now_ms();
    struct wl_resource *r;
    for_each_pointer(r, wl_resource_get_client(s->resource)) {
        wl_pointer_send_button(r, serial, time, button, state);
        pointer_frame(r);
    }
}

static void send_axis(struct wl_resource *r, uint32_t time, uint32_t axis, float steps)
{
    if (steps == 0) return;
    int32_t notches = (int32_t)(steps + (steps > 0 ? 0.5f : -0.5f));
    if (notches && wl_resource_get_version(r) >= WL_POINTER_AXIS_DISCRETE_SINCE_VERSION)
        wl_pointer_send_axis_discrete(r, axis, notches);
    wl_pointer_send_axis(r, time, axis, wl_fixed_from_double(steps * 15.0));
}

// dx and dy are in wheel notches, positive right and down.
static void pointer_scroll(float dx, float dy)
{
    struct surface *s = comp.pressed ? comp.grab : comp.focus;
    if (!s) return;
    uint32_t time = now_ms();
    struct wl_resource *r;
    for_each_pointer(r, wl_resource_get_client(s->resource)) {
        if (wl_resource_get_version(r) >= WL_POINTER_AXIS_SOURCE_SINCE_VERSION)
            wl_pointer_send_axis_source(r, WL_POINTER_AXIS_SOURCE_WHEEL);
        send_axis(r, time, WL_POINTER_AXIS_VERTICAL_SCROLL, dy);
        send_axis(r, time, WL_POINTER_AXIS_HORIZONTAL_SCROLL, dx);
        pointer_frame(r);
    }
}

static struct surface *hit_tree(struct surface *s, int32_t x, int32_t y)
{
    if (!s->tex.id) return NULL;
    struct surface *c;
    wl_list_for_each_reverse(c, &s->children, child_link) {
        struct surface *hit = hit_tree(c, x + c->x, y + c->y);
        if (hit) return hit;
    }
    int32_t w, h;
    surface_size(s, &w, &h);
    if (comp.px < x || comp.py < y || comp.px >= x + w || comp.py >= y + h) return NULL;
    return s->input_all || region_contains(&s->input, (int32_t)comp.px - x, (int32_t)comp.py - y) ? s : NULL;
}

static struct surface *hit_test(void)
{
    struct window *w;
    wl_list_for_each_reverse(w, &comp.windows, link) {
        if (!w->surface || !w->placed || !shown(w)) continue;
        struct surface *s = hit_tree(w->surface, w->x, w->y);
        if (s) return s;
    }
    return NULL;
}

static void pointer_moved(float x, float y)
{
    comp.px = x;
    comp.py = y;
    if (comp.moving) {
        comp.moving->x = (int32_t)(x - comp.move_dx);
        comp.moving->y = (int32_t)(y - comp.move_dy);
        schedule_repaint();
        return;
    }
    struct surface *target = comp.pressed ? comp.grab : hit_test();
    if (target != comp.focus) {
        if (comp.focus) pointer_leave(comp.focus);
        comp.focus = target;
        if (target) pointer_enter(target);
    } else if (target) {
        pointer_motion(target);
    }
}

static void handle_pointer(const struct event *ev)
{
    switch (ev->type) {
    case LUNARIS_POINTER_DOWN:
        pointer_moved(ev->x, ev->y);
        comp.pressed = true;
        comp.button = ev->key;
        comp.grab = comp.focus;
        if (comp.grab) {
            activate(root_window(comp.grab));
            pointer_button(comp.grab, comp.button, WL_POINTER_BUTTON_STATE_PRESSED);
            schedule_repaint();
        }
        break;
    case LUNARIS_POINTER_MOVE:
        pointer_moved(ev->x, ev->y);
        break;
    case LUNARIS_POINTER_UP:
        pointer_moved(ev->x, ev->y);
        if (comp.grab && !comp.moving) pointer_button(comp.grab, comp.button, WL_POINTER_BUTTON_STATE_RELEASED);
        if (comp.moving) report_text_input();
        comp.moving = NULL;
        comp.pressed = false;
        comp.grab = NULL;
        pointer_moved(ev->x, ev->y);
        break;
    }
}

#define for_each_keyboard(r, client)                        \
    wl_resource_for_each(r, &comp.keyboards)                \
        if (wl_resource_get_client(r) == (client))

static int create_keymap_fd(void)
{
    int fd = (int)syscall(__NR_memfd_create, "lunaris-keymap", MFD_CLOEXEC | MFD_ALLOW_SEALING);
    if (fd < 0) return -1;
    size_t done = 0;
    while (done < sizeof keymap) {
        ssize_t n = pwrite(fd, keymap + done, sizeof keymap - done, (off_t)done);
        if (n <= 0) {
            close(fd);
            return -1;
        }
        done += (size_t)n;
    }
    fcntl(fd, F_ADD_SEALS, F_SEAL_SHRINK | F_SEAL_GROW | F_SEAL_WRITE | F_SEAL_SEAL);
    return fd;
}

static void keyboard_send_modifiers(struct wl_resource *r, uint32_t serial)
{
    wl_keyboard_send_modifiers(r, serial, comp.mods_depressed, 0, comp.mods_locked, 0);
}

static void keyboard_enter(struct wl_resource *r, struct surface *s, uint32_t serial)
{
    struct wl_array keys = { .size = comp.nkeys * sizeof comp.keys[0], .alloc = 0, .data = comp.keys };
    wl_keyboard_send_enter(r, serial, s->resource, &keys);
    keyboard_send_modifiers(r, serial);
}

#define for_each_text_input(ti, client)                     \
    wl_list_for_each(ti, &comp.text_inputs, link)           \
        if (wl_resource_get_client(ti->resource) == (client))

static void set_key_focus(struct surface *s)
{
    if (s == comp.key_focus) return;
    struct wl_resource *r;
    struct text_input *ti;
    if (comp.key_focus) {
        struct wl_client *client = wl_resource_get_client(comp.key_focus->resource);
        uint32_t serial = wl_display_next_serial(comp.display);
        for_each_keyboard(r, client) wl_keyboard_send_leave(r, serial, comp.key_focus->resource);
        for_each_text_input(ti, client) zwp_text_input_v3_send_leave(ti->resource, comp.key_focus->resource);
    }
    comp.key_focus = s;
    if (s) {
        struct wl_client *client = wl_resource_get_client(s->resource);
        uint32_t serial = wl_display_next_serial(comp.display);
        for_each_keyboard(r, client) keyboard_enter(r, s, serial);
        for_each_text_input(ti, client) zwp_text_input_v3_send_enter(ti->resource, s->resource);
    }
    report_text_input();
}

static uint32_t held_modifier(uint32_t key)
{
    switch (key) {
    case KEY_LEFTSHIFT:
    case KEY_RIGHTSHIFT:
        return MOD_SHIFT;
    case KEY_LEFTCTRL:
    case KEY_RIGHTCTRL:
        return MOD_CONTROL;
    case KEY_LEFTALT:
    case KEY_RIGHTALT:
        return MOD_ALT;
    case KEY_LEFTMETA:
    case KEY_RIGHTMETA:
        return MOD_SUPER;
    }
    return 0;
}

static bool update_keys(uint32_t key, bool pressed)
{
    for (unsigned i = 0; i < comp.nkeys; i++) {
        if (comp.keys[i] != key) continue;
        if (pressed) return false;
        comp.keys[i] = comp.keys[--comp.nkeys];
        return true;
    }
    if (!pressed || comp.nkeys == MAX_KEYS) return false;
    comp.keys[comp.nkeys++] = key;
    return true;
}

static void handle_key(uint32_t key, bool pressed)
{
    if (!update_keys(key, pressed)) return;
    uint32_t depressed = 0, locked = comp.mods_locked;
    for (unsigned i = 0; i < comp.nkeys; i++) depressed |= held_modifier(comp.keys[i]);
    if (pressed && key == KEY_CAPSLOCK) locked ^= MOD_LOCK;
    if (pressed && key == KEY_NUMLOCK) locked ^= MOD_NUM;
    bool mods_changed = depressed != comp.mods_depressed || locked != comp.mods_locked;
    comp.mods_depressed = depressed;
    comp.mods_locked = locked;

    if (!comp.key_focus) return;
    uint32_t serial = wl_display_next_serial(comp.display), time = now_ms();
    struct wl_resource *r;
    for_each_keyboard(r, wl_resource_get_client(comp.key_focus->resource)) {
        wl_keyboard_send_key(r, serial, time, key,
                             pressed ? WL_KEYBOARD_KEY_STATE_PRESSED : WL_KEYBOARD_KEY_STATE_RELEASED);
        if (mods_changed) keyboard_send_modifiers(r, serial);
    }
}

static void seat_get_pointer(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    create_inert(client, &wl_pointer_interface, wl_resource_get_version(r), id, &comp.pointers);
}

static void seat_get_keyboard(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    struct wl_resource *kb = create_inert(client, &wl_keyboard_interface, wl_resource_get_version(r), id,
                                          &comp.keyboards);
    if (!kb) return;
    if (comp.keymap_fd >= 0)
        wl_keyboard_send_keymap(kb, WL_KEYBOARD_KEYMAP_FORMAT_XKB_V1, comp.keymap_fd, sizeof keymap);
    if (wl_resource_get_version(kb) >= WL_KEYBOARD_REPEAT_INFO_SINCE_VERSION) wl_keyboard_send_repeat_info(kb, 25, 400);
    if (comp.key_focus && wl_resource_get_client(comp.key_focus->resource) == client)
        keyboard_enter(kb, comp.key_focus, wl_display_next_serial(comp.display));
}

static void seat_get_touch(struct wl_client *client, struct wl_resource *r, uint32_t id)
{
    create_inert(client, &wl_touch_interface, wl_resource_get_version(r), id, NULL);
}

static const struct wl_seat_interface seat_impl = {
    .get_pointer = seat_get_pointer,
    .get_keyboard = seat_get_keyboard,
    .get_touch = seat_get_touch,
    .release = destroy_resource,
};

static void bind_seat(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = wl_resource_create(client, &wl_seat_interface, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(r, &seat_impl, NULL, NULL);
    wl_seat_send_capabilities(r, WL_SEAT_CAPABILITY_POINTER | WL_SEAT_CAPABILITY_KEYBOARD);
    if (version >= WL_SEAT_NAME_SINCE_VERSION) wl_seat_send_name(r, "seat0");
}

/* zwp_text_input_v3 */

static struct text_input *focused_text_input(void)
{
    if (!comp.key_focus) return NULL;
    struct text_input *ti;
    for_each_text_input(ti, wl_resource_get_client(comp.key_focus->resource)) {
        if (ti->enabled) return ti;
    }
    return NULL;
}

static void report_text_input(void)
{
    struct text_input *ti = focused_text_input();
    struct window *w = comp.key_focus ? comp.key_focus->window : NULL;
    struct caret caret = { 0 };
    if (ti && w && (ti->caret.w > 0 || ti->caret.h > 0)) {
        caret = ti->caret;
        caret.x += w->x;
        caret.y += w->y;
    }
    bool enabled = ti != NULL;
    if (enabled == comp.reported_enabled && !memcmp(&caret, &comp.reported_caret, sizeof caret)) return;
    comp.reported_enabled = enabled;
    comp.reported_caret = caret;
    if (comp.text_input_callback) comp.text_input_callback(enabled, caret.x, caret.y, caret.w, caret.h);
}

static void text_input_enable(struct wl_client *client, struct wl_resource *r)
{
    struct text_input *ti = wl_resource_get_user_data(r);
    ti->pending_enable = true;
    ti->pending_disable = false;
}

static void text_input_disable(struct wl_client *client, struct wl_resource *r)
{
    struct text_input *ti = wl_resource_get_user_data(r);
    ti->pending_disable = true;
    ti->pending_enable = false;
}

static void text_input_set_surrounding_text(struct wl_client *client, struct wl_resource *r, const char *text,
                                            int32_t cursor, int32_t anchor)
{
}

static void text_input_set_text_change_cause(struct wl_client *client, struct wl_resource *r, uint32_t cause)
{
}

static void text_input_set_content_type(struct wl_client *client, struct wl_resource *r, uint32_t hint,
                                        uint32_t purpose)
{
}

static void text_input_set_cursor_rectangle(struct wl_client *client, struct wl_resource *r, int32_t x,
                                            int32_t y, int32_t width, int32_t height)
{
    struct text_input *ti = wl_resource_get_user_data(r);
    ti->pending_caret = (struct caret){ x, y, width, height };
    ti->pending_caret_set = true;
}

static void text_input_commit(struct wl_client *client, struct wl_resource *r)
{
    struct text_input *ti = wl_resource_get_user_data(r);
    ti->serial++;
    if (ti->pending_enable) {
        ti->enabled = true;
        ti->caret = (struct caret){ 0 };
    } else if (ti->pending_disable) {
        ti->enabled = false;
    }
    if (ti->pending_caret_set) ti->caret = ti->pending_caret;
    ti->pending_enable = ti->pending_disable = ti->pending_caret_set = false;
    report_text_input();
}

static const struct zwp_text_input_v3_interface text_input_impl = {
    .destroy = destroy_resource,
    .enable = text_input_enable,
    .disable = text_input_disable,
    .set_surrounding_text = text_input_set_surrounding_text,
    .set_text_change_cause = text_input_set_text_change_cause,
    .set_content_type = text_input_set_content_type,
    .set_cursor_rectangle = text_input_set_cursor_rectangle,
    .commit = text_input_commit,
};

static void text_input_free(struct wl_resource *r)
{
    struct text_input *ti = wl_resource_get_user_data(r);
    wl_list_remove(&ti->link);
    free(ti);
    report_text_input();
}

static void text_input_manager_get_text_input(struct wl_client *client, struct wl_resource *r, uint32_t id,
                                              struct wl_resource *seat)
{
    struct text_input *ti = calloc(1, sizeof *ti);
    struct wl_resource *res = ti ? wl_resource_create(client, &zwp_text_input_v3_interface,
                                                      wl_resource_get_version(r), id) : NULL;
    if (!res) {
        free(ti);
        wl_client_post_no_memory(client);
        return;
    }
    ti->resource = res;
    wl_list_insert(&comp.text_inputs, &ti->link);
    wl_resource_set_implementation(res, &text_input_impl, ti, text_input_free);
    if (comp.key_focus && wl_resource_get_client(comp.key_focus->resource) == client)
        zwp_text_input_v3_send_enter(res, comp.key_focus->resource);
}

static const struct zwp_text_input_manager_v3_interface text_input_manager_impl = {
    .destroy = destroy_resource,
    .get_text_input = text_input_manager_get_text_input,
};

static void bind_text_input_manager(struct wl_client *client, void *data, uint32_t version, uint32_t id)
{
    struct wl_resource *r = wl_resource_create(client, &zwp_text_input_manager_v3_interface, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return;
    }
    wl_resource_set_implementation(r, &text_input_manager_impl, NULL, NULL);
}

static void handle_text(const char *commit, const char *preedit)
{
    struct text_input *ti = focused_text_input();
    if (!ti) return;
    if (commit) zwp_text_input_v3_send_commit_string(ti->resource, commit);
    int32_t end = preedit ? (int32_t)strlen(preedit) : 0;
    zwp_text_input_v3_send_preedit_string(ti->resource, end ? preedit : NULL, end, end);
    zwp_text_input_v3_send_done(ti->resource, ti->serial);
}

/* Main loop */

// Hands the window set from Java to the renderer and tells the waiting caller it's done.
static void take_window(void)
{
    pthread_mutex_lock(&comp.lock);
    if (comp.window_applied == comp.window_serial) {
        pthread_mutex_unlock(&comp.lock);
        return;
    }
    ANativeWindow *window = comp.native;
    unsigned serial = comp.window_serial;
    comp.native = NULL;
    pthread_mutex_unlock(&comp.lock);

    int32_t w = window ? ANativeWindow_getWidth(window) : 0, h = window ? ANativeWindow_getHeight(window) : 0;
    renderer_set_window(window);

    pthread_mutex_lock(&comp.lock);
    comp.window_applied = serial;
    pthread_cond_broadcast(&comp.window_done);
    pthread_mutex_unlock(&comp.lock);

    if (w <= 0 || h <= 0 || (w == comp.width && h == comp.height)) return;
    comp.width = w;
    comp.height = h;
    struct wl_resource *r;
    wl_resource_for_each(r, &comp.outputs) send_output(r);
}

static void show_prefix(const char *prefix)
{
    snprintf(comp.shown, sizeof comp.shown, "%s", prefix ? prefix : "");
    LOG(INFO, "showing %s", comp.shown[0] ? comp.shown : "every program");
    if (comp.focus) {
        pointer_leave(comp.focus);
        comp.focus = NULL;
    }
    struct window *top = NULL, *w;
    wl_list_for_each_reverse(w, &comp.windows, link) {
        if (w->placed && w->toplevel && shown(w)) {
            top = w;
            break;
        }
    }
    activate(top);
    schedule_repaint();
}

static int handle_wake(int fd, uint32_t mask, void *data)
{
    uint64_t count;
    if (read(fd, &count, sizeof count) < 0) return 0;
    struct event events[QUEUE_SIZE];
    unsigned n = 0;
    pthread_mutex_lock(&comp.lock);
    while (comp.head != comp.tail) events[n++] = comp.queue[comp.head++ % QUEUE_SIZE];
    pthread_mutex_unlock(&comp.lock);
    for (unsigned i = 0; i < n; i++) {
        if (events[i].type == EV_WINDOW) {
            take_window();
            schedule_repaint();
        } else if (events[i].type == EV_KEY_DOWN || events[i].type == EV_KEY_UP) {
            handle_key(events[i].key, events[i].type == EV_KEY_DOWN);
        } else if (events[i].type == EV_SCROLL) {
            pointer_scroll(events[i].x, events[i].y);
        } else if (events[i].type == EV_TEXT) {
            handle_text(events[i].text, events[i].preedit);
            free(events[i].text);
            free(events[i].preedit);
        } else if (events[i].type == EV_SHOW) {
            show_prefix(events[i].text);
            free(events[i].text);
        } else if (events[i].type == EV_EXPECT) {
            snprintf(comp.expect, sizeof comp.expect, "%s", events[i].text ? events[i].text : "");
            snprintf(comp.maximize, sizeof comp.maximize, "%s", events[i].x && events[i].text ? events[i].text : "");
            free(events[i].text);
        } else {
            handle_pointer(&events[i]);
        }
    }
    return 0;
}

static void push_event(struct event ev)
{
    pthread_mutex_lock(&comp.lock);
    bool ok = comp.tail - comp.head < QUEUE_SIZE;
    if (ok) comp.queue[comp.tail++ % QUEUE_SIZE] = ev;
    pthread_mutex_unlock(&comp.lock);
    if (!ok) {
        free(ev.text);
        free(ev.preedit);
    }
    uint64_t one = 1;
    if (ok && comp.wake_fd >= 0 && write(comp.wake_fd, &one, sizeof one) < 0) LOG(WARN, "wake failed");
}

static void log_handler(const char *fmt, va_list ap)
{
    __android_log_vprint(ANDROID_LOG_WARN, TAG, fmt, ap);
}

static void *run(void *arg)
{
    if (!renderer_init()) LOG(ERROR, "no GPU renderer; windows won't be drawn");
    wl_display_run(comp.display);
    return NULL;
}

bool lunaris_compositor_start(const char *socket_path, int32_t width, int32_t height, int32_t dpi)
{
    if (comp.display) return true;
    wl_log_set_handler_server(log_handler);
    wl_list_init(&comp.surfaces);
    wl_list_init(&comp.windows);
    wl_list_init(&comp.outputs);
    wl_list_init(&comp.pointers);
    wl_list_init(&comp.keyboards);
    wl_list_init(&comp.text_inputs);
    wl_list_init(&comp.prefixes);
    comp.keymap_fd = create_keymap_fd();
    if (comp.keymap_fd < 0) LOG(ERROR, "cannot create keymap fd; keyboard input disabled");
    comp.width = width;
    comp.height = height;
    comp.dpi = dpi;

    struct wl_display *display = wl_display_create();
    if (!display) return false;
    if (wl_display_add_socket(display, socket_path) < 0) {
        LOG(ERROR, "cannot listen on %s", socket_path);
        wl_display_destroy(display);
        return false;
    }
    comp.display = display;
    comp.loop = wl_display_get_event_loop(display);
    wl_display_init_shm(display);
    wl_global_create(display, &wl_compositor_interface, 4, NULL, bind_compositor);
    wl_global_create(display, &wl_subcompositor_interface, 1, NULL, bind_subcompositor);
    wl_global_create(display, &wp_viewporter_interface, 1, NULL, bind_viewporter);
    wl_global_create(display, &xdg_wm_base_interface, 2, NULL, bind_wm_base);
    wl_global_create(display, &wl_output_interface, 2, NULL, bind_output);
    wl_global_create(display, &wl_seat_interface, 5, NULL, bind_seat);
    wl_global_create(display, &zwp_text_input_manager_v3_interface, 1, NULL, bind_text_input_manager);
    wl_global_create(display, &lunaris_foreign_v1_interface, 1, NULL, bind_foreign);

    comp.wake_fd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    wl_event_loop_add_fd(comp.loop, comp.wake_fd, WL_EVENT_READABLE, handle_wake, NULL);

    pthread_t thread;
    if (pthread_create(&thread, NULL, run, NULL) != 0) {
        LOG(ERROR, "cannot start compositor thread");
        return false;
    }
    pthread_detach(thread);
    LOG(INFO, "listening on %s (%dx%d)", socket_path, width, height);
    return true;
}

void lunaris_compositor_set_window(ANativeWindow *window)
{
    pthread_mutex_lock(&comp.lock);
    if (comp.native) ANativeWindow_release(comp.native);
    comp.native = window;
    unsigned serial = ++comp.window_serial;
    pthread_mutex_unlock(&comp.lock);
    push_event((struct event){ .type = EV_WINDOW });

    // Android wants a destroyed surface out of use before surfaceDestroyed returns.
    struct timespec deadline;
    clock_gettime(CLOCK_REALTIME, &deadline);
    deadline.tv_sec += 2;
    pthread_mutex_lock(&comp.lock);
    while ((int)(comp.window_applied - serial) < 0) {
        if (pthread_cond_timedwait(&comp.window_done, &comp.lock, &deadline)) {
            LOG(WARN, "compositor thread did not take the window in time");
            break;
        }
    }
    pthread_mutex_unlock(&comp.lock);
}

void lunaris_compositor_pointer(int action, float x, float y, uint32_t button)
{
    push_event((struct event){ .type = action, .x = x, .y = y, .key = button });
}

void lunaris_compositor_key(uint32_t code, bool pressed)
{
    push_event((struct event){ .type = pressed ? EV_KEY_DOWN : EV_KEY_UP, .key = code });
}

void lunaris_compositor_set_text_input_callback(lunaris_text_input_callback callback)
{
    comp.text_input_callback = callback;
}

void lunaris_compositor_text(const char *commit, const char *preedit)
{
    push_event((struct event){ .type = EV_TEXT, .text = commit && *commit ? strdup(commit) : NULL,
                               .preedit = preedit && *preedit ? strdup(preedit) : NULL });
}

void lunaris_compositor_scroll(float dx, float dy)
{
    push_event((struct event){ .type = EV_SCROLL, .x = dx, .y = dy });
}

void lunaris_compositor_expect_window(const char *prefix, bool maximize)
{
    push_event((struct event){ .type = EV_EXPECT, .text = prefix ? strdup(prefix) : NULL, .x = maximize });
}

void lunaris_compositor_set_window_ready_callback(lunaris_window_ready_callback callback)
{
    comp.ready_callback = callback;
}

void lunaris_compositor_show_prefix(const char *prefix)
{
    push_event((struct event){ .type = EV_SHOW, .text = prefix ? strdup(prefix) : NULL });
}
