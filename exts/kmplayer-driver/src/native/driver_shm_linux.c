#ifndef _WIN32

#define _POSIX_C_SOURCE 200809L
#include "driver_shm.h"
#include "driver_platform.h"

#include <dirent.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#define SHM_HEADER_BYTES 32
#define SHM_PREFIX "echo_kmp_video_"
#define VIDEO_MAX_DIM 1920
#define VIDEO_MIN_DIM 64
#define VIDEO_FRAME_INTERVAL_MS 16

typedef struct shm_session {
    char *deck_id;
    char shm_name[128];
    char shm_path[192];
    int capacity_bytes;
    void *mapped;
    int width;
    int height;
    int stride;
    int scale_mode;
    void *deck_ctx;
    driver_shm_render_fn render_fn;
    driver_shm_video_enable_fn enable_fn;
    driver_mutex_t stop_lock;
    driver_cond_t stop_cond;
    bool stop_requested;
    driver_thread_t thread;
    struct shm_session *next;
} shm_session_t;

struct driver_shm_ctrl {
    driver_mutex_t lock;
    uint64_t next_id;
    shm_session_t *sessions;
};

static inline void shm_seqlock_begin(void *ptr, int64_t odd_seq) {
    __atomic_store_n((int64_t *)ptr, odd_seq, __ATOMIC_RELAXED);
    __atomic_thread_fence(__ATOMIC_SEQ_CST);
}

static inline void shm_seqlock_end(void *ptr, int64_t even_seq) {
    __atomic_store_n((int64_t *)ptr, even_seq, __ATOMIC_RELEASE);
}

void driver_shm_cleanup_stale(void) {
    int self_pid = driver_current_pid();
    DIR *dir = opendir("/dev/shm");
    if (!dir) return;
    size_t plen = strlen(SHM_PREFIX);
    struct dirent *ent;
    while ((ent = readdir(dir)) != NULL) {
        if (strncmp(ent->d_name, SHM_PREFIX, plen) != 0) continue;
        const char *num = ent->d_name + plen;
        char *end = NULL;
        long pid = strtol(num, &end, 10);
        if (!end || end == num || *end != '_' || pid <= 0 || (int)pid == self_pid) continue;
        if (!driver_is_pid_alive((int)pid)) {
            char path[320];
            snprintf(path, sizeof(path), "/dev/shm/%s", ent->d_name);
            unlink(path);
        }
    }
    closedir(dir);
}

bool driver_shm_is_supported(void) {
    return true;
}

static void shm_render_loop(void *arg) {
    shm_session_t *s = (shm_session_t *)arg;
    int payload_bytes = s->stride * s->height;
    uint8_t *scratch = (uint8_t *)malloc((size_t)payload_bytes);
    int64_t seq = 0;

    if (scratch) {
        uint8_t *base = (uint8_t *)s->mapped;
        int32_t *hdr_ints = (int32_t *)(base + 8);
        uint8_t *pixels = base + SHM_HEADER_BYTES;
        for (;;) {
            driver_mutex_lock(&s->stop_lock);
            bool stop = s->stop_requested;
            driver_mutex_unlock(&s->stop_lock);
            if (stop) break;

            if (s->render_fn(s->deck_ctx, scratch, s->width, s->height, s->stride, s->scale_mode)) {
                int64_t odd = seq + 1;
                shm_seqlock_begin(base, odd);
                hdr_ints[0] = s->width;
                hdr_ints[1] = s->height;
                hdr_ints[2] = s->stride;
                hdr_ints[3] = payload_bytes;
                memcpy(pixels, scratch, (size_t)payload_bytes);
                int64_t even = odd + 1;
                shm_seqlock_end(base, even);
                seq = even;
            }

            driver_mutex_lock(&s->stop_lock);
            if (!s->stop_requested) {
                driver_cond_wait_ms(&s->stop_cond, &s->stop_lock, VIDEO_FRAME_INTERVAL_MS);
            }
            driver_mutex_unlock(&s->stop_lock);
        }
        free(scratch);
    }

    if (s->enable_fn) s->enable_fn(s->deck_ctx, false);
}

static void shm_session_stop_and_free(shm_session_t *s) {
    if (!s) return;
    driver_mutex_lock(&s->stop_lock);
    s->stop_requested = true;
    driver_cond_broadcast(&s->stop_cond);
    driver_mutex_unlock(&s->stop_lock);
    driver_thread_join(s->thread);
    driver_cond_destroy(&s->stop_cond);
    driver_mutex_destroy(&s->stop_lock);
    if (s->mapped && s->mapped != MAP_FAILED) {
        munmap(s->mapped, (size_t)s->capacity_bytes);
    }
    if (s->shm_path[0]) unlink(s->shm_path);
    free(s->deck_id);
    free(s);
}

static shm_session_t *detach_session_locked(driver_shm_ctrl_t *ctrl, const char *deck_id) {
    shm_session_t **pp = &ctrl->sessions;
    while (*pp) {
        if (strcmp((*pp)->deck_id, deck_id) == 0) {
            shm_session_t *found = *pp;
            *pp = found->next;
            return found;
        }
        pp = &(*pp)->next;
    }
    return NULL;
}

driver_shm_ctrl_t *driver_shm_create(void) {
    driver_shm_ctrl_t *c = (driver_shm_ctrl_t *)calloc(1, sizeof(*c));
    if (!c) return NULL;
    driver_mutex_init(&c->lock);
    c->next_id = 1u;
    return c;
}

void driver_shm_destroy(driver_shm_ctrl_t *ctrl) {
    if (!ctrl) return;
    driver_mutex_lock(&ctrl->lock);
    shm_session_t *list = ctrl->sessions;
    ctrl->sessions = NULL;
    driver_mutex_unlock(&ctrl->lock);
    while (list) {
        shm_session_t *next = list->next;
        shm_session_stop_and_free(list);
        list = next;
    }
    driver_mutex_destroy(&ctrl->lock);
    free(ctrl);
}

bool driver_shm_attach(
    driver_shm_ctrl_t *ctrl,
    const char *deck_id,
    void *deck_ctx,
    driver_shm_render_fn render_fn,
    driver_shm_video_enable_fn enable_fn,
    int max_width,
    int max_height,
    const char *scale,
    char *out_shm_name,
    size_t out_shm_name_cap,
    int *out_size_bytes
) {
    if (!ctrl || !deck_id || !render_fn) return false;
    driver_shm_detach(ctrl, deck_id);

    int w = max_width;
    int h = max_height;
    if (w < VIDEO_MIN_DIM) w = VIDEO_MIN_DIM;
    if (w > VIDEO_MAX_DIM) w = VIDEO_MAX_DIM;
    if (h < VIDEO_MIN_DIM) h = VIDEO_MIN_DIM;
    if (h > VIDEO_MAX_DIM) h = VIDEO_MAX_DIM;
    int stride = w * 4;
    int max_bytes = stride * h;
    int total = SHM_HEADER_BYTES + max_bytes;
    if (total < 4096) total = 4096;

    if (enable_fn) enable_fn(deck_ctx, true);

    shm_session_t *s = (shm_session_t *)calloc(1, sizeof(*s));
    if (!s) {
        if (enable_fn) enable_fn(deck_ctx, false);
        return false;
    }
    s->deck_id = driver_strdup(deck_id);
    if (!s->deck_id) {
        free(s);
        if (enable_fn) enable_fn(deck_ctx, false);
        return false;
    }

    driver_mutex_lock(&ctrl->lock);
    uint64_t id = ++ctrl->next_id;
    driver_mutex_unlock(&ctrl->lock);

    snprintf(s->shm_name, sizeof(s->shm_name), "%s%d_%llu",
             SHM_PREFIX, driver_current_pid(), (unsigned long long)id);
    snprintf(s->shm_path, sizeof(s->shm_path), "/dev/shm/%s", s->shm_name);
    unlink(s->shm_path);
    int fd = open(s->shm_path, O_CREAT | O_RDWR | O_TRUNC, S_IRUSR | S_IWUSR);
    if (fd < 0) {
        free(s->deck_id);
        free(s);
        if (enable_fn) enable_fn(deck_ctx, false);
        return false;
    }
    if (ftruncate(fd, (off_t)total) != 0) {
        close(fd);
        unlink(s->shm_path);
        free(s->deck_id);
        free(s);
        if (enable_fn) enable_fn(deck_ctx, false);
        return false;
    }
    void *mapped = mmap(NULL, (size_t)total, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    close(fd);
    if (!mapped || mapped == MAP_FAILED) {
        unlink(s->shm_path);
        free(s->deck_id);
        free(s);
        if (enable_fn) enable_fn(deck_ctx, false);
        return false;
    }
    memset(mapped, 0, SHM_HEADER_BYTES);

    int scale_mode = 0;
    if (scale && driver_strcasecmp(scale, "crop") == 0) scale_mode = 1;
    else if (scale && driver_strcasecmp(scale, "fill") == 0) scale_mode = 2;

    s->mapped = mapped;
    s->capacity_bytes = total;
    s->width = w;
    s->height = h;
    s->stride = stride;
    s->scale_mode = scale_mode;
    s->deck_ctx = deck_ctx;
    s->render_fn = render_fn;
    s->enable_fn = enable_fn;
    driver_mutex_init(&s->stop_lock);
    driver_cond_init(&s->stop_cond);

    if (!driver_thread_create(&s->thread, shm_render_loop, s)) {
        driver_cond_destroy(&s->stop_cond);
        driver_mutex_destroy(&s->stop_lock);
        munmap(mapped, (size_t)total);
        unlink(s->shm_path);
        free(s->deck_id);
        free(s);
        if (enable_fn) enable_fn(deck_ctx, false);
        return false;
    }

    driver_mutex_lock(&ctrl->lock);
    s->next = ctrl->sessions;
    ctrl->sessions = s;
    driver_mutex_unlock(&ctrl->lock);

    snprintf(out_shm_name, out_shm_name_cap, "%s", s->shm_name);
    if (out_size_bytes) *out_size_bytes = total;
    return true;
}

void driver_shm_detach(driver_shm_ctrl_t *ctrl, const char *deck_id) {
    if (!ctrl || !deck_id) return;
    driver_mutex_lock(&ctrl->lock);
    shm_session_t *victim = detach_session_locked(ctrl, deck_id);
    driver_mutex_unlock(&ctrl->lock);
    if (victim) shm_session_stop_and_free(victim);
}

#endif
