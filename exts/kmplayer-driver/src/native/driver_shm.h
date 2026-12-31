#ifndef DRIVER_SHM_H
#define DRIVER_SHM_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef struct driver_shm_ctrl driver_shm_ctrl_t;

/* Callback rendering a BGRA frame into pixels; returns true if frame was rendered. */
typedef bool (*driver_shm_render_fn)(void *deck_ctx, void *pixels, int width, int height, int stride, int scale_mode);
typedef void (*driver_shm_video_enable_fn)(void *deck_ctx, bool enabled);

void driver_shm_cleanup_stale(void);
bool driver_shm_is_supported(void);

driver_shm_ctrl_t *driver_shm_create(void);
void driver_shm_destroy(driver_shm_ctrl_t *ctrl);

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
);

void driver_shm_detach(driver_shm_ctrl_t *ctrl, const char *deck_id);

#endif
