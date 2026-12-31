#ifdef _WIN32

#include "driver_shm.h"

void driver_shm_cleanup_stale(void) {}
bool driver_shm_is_supported(void) { return false; }
driver_shm_ctrl_t *driver_shm_create(void) { return NULL; }
void driver_shm_destroy(driver_shm_ctrl_t *ctrl) { (void)ctrl; }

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
    (void)ctrl; (void)deck_id; (void)deck_ctx; (void)render_fn; (void)enable_fn;
    (void)max_width; (void)max_height; (void)scale; (void)out_shm_name;
    (void)out_shm_name_cap; (void)out_size_bytes;
    return false;
}

void driver_shm_detach(driver_shm_ctrl_t *ctrl, const char *deck_id) {
    (void)ctrl; (void)deck_id;
}

#endif
