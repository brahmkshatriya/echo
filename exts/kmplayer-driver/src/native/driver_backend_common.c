#include "driver_backend.h"

#include <stdlib.h>
#include <string.h>

const char *driver_media_status_str(driver_media_status_t st) {
    switch (st) {
        case DECK_STATUS_IDLE: return "Idle";
        case DECK_STATUS_OPENING: return "Opening";
        case DECK_STATUS_READY: return "Ready";
        case DECK_STATUS_ENDED: return "Ended";
        case DECK_STATUS_ERROR: return "Error";
        case DECK_STATUS_RELEASED: return "Released";
        default: return "Idle";
    }
}

void driver_deck_state_free(driver_deck_state_t *st) {
    if (!st) return;
    free(st->uri);
    free(st->error_message);
    memset(st, 0, sizeof(*st));
}

void driver_source_free(driver_source_t *src) {
    if (!src) return;
    free(src->kind);
    free(src->uri);
    driver_headers_free(&src->headers);
    free(src->method);
    free(src->mime_type);
    free(src->format);
    free(src->drm_scheme);
    if (src->audio) {
        driver_source_free(src->audio);
        free(src->audio);
    }
    if (src->video) {
        driver_source_free(src->video);
        free(src->video);
    }
    memset(src, 0, sizeof(*src));
}
