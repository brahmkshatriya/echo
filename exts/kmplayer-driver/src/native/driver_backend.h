#ifndef DRIVER_BACKEND_H
#define DRIVER_BACKEND_H

#include "driver_fft.h"
#include "driver_platform.h"

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef enum {
    DECK_STATUS_IDLE = 0,
    DECK_STATUS_OPENING = 1,
    DECK_STATUS_READY = 2,
    DECK_STATUS_ENDED = 3,
    DECK_STATUS_ERROR = 4,
    DECK_STATUS_RELEASED = 5
} driver_media_status_t;

const char *driver_media_status_str(driver_media_status_t st);

typedef struct {
    bool has_info;
    int bitrate_bps;
    bool bitrate_estimated;
    int sample_rate_hz;
    int bit_depth;
    int channel_count;
    char codec[64];
    char mime_type[128];
} driver_audio_info_t;

typedef struct {
    driver_media_status_t status;
    bool play_when_ready;
    bool is_buffering;
    int64_t position_ms;
    bool has_buffered_position;
    int64_t buffered_position_ms;
    bool has_duration;
    int64_t duration_ms;
    double volume;
    bool muted;
    double speed;
    bool seekable;
    char *uri; /* owned by snapshot; free via driver_deck_state_free */
    bool is_live;
    char *error_message; /* owned by snapshot */
    bool seek_blocked_by_buffering;
    driver_audio_info_t audio_info;
    bool has_estimated_bandwidth;
    int64_t estimated_bandwidth_bps;
} driver_deck_state_t;

void driver_deck_state_free(driver_deck_state_t *st);

typedef enum {
    DECK_EVT_MEDIA_LOADED = 1,
    DECK_EVT_MEDIA_ENDED = 2,
    DECK_EVT_ERROR = 3
} driver_deck_event_kind_t;

typedef struct {
    driver_deck_event_kind_t kind;
    char code[64];
    char message[512];
} driver_deck_event_t;

typedef struct {
    bool audio;
    bool video;
    bool hls;
    bool dash;
    bool raw_byte_stream;
    bool custom_headers;
    double max_volume;
    bool prefers_large_analyzer_fft;
} driver_capabilities_t;

typedef struct driver_source {
    char *kind; /* "http", "local", "merged" */
    char *uri;
    driver_headers_t headers;
    char *method;
    char *mime_type;
    char *format; /* "auto", "progressive", "hls", "dash" */
    bool has_drm;
    char *drm_scheme;
    struct driver_source *audio;
    struct driver_source *video;
} driver_source_t;

void driver_source_free(driver_source_t *src);

typedef struct {
    bool require_hls;
    int audio_only; /* -1 = null/auto, 0 = false, 1 = true */
} driver_create_deck_cfg_t;

typedef struct driver_deck driver_deck_t;

typedef void (*driver_deck_update_cb)(
    const char *deck_id,
    const driver_deck_state_t *state,
    const driver_deck_event_t *events,
    size_t event_count,
    void *user_data
);

const char *driver_backend_name(void);

driver_deck_t *driver_backend_create_deck(
    const char *deck_id,
    const driver_create_deck_cfg_t *cfg,
    driver_deck_update_cb on_update,
    void *on_update_ud,
    driver_capabilities_t *out_caps,
    char *err_buf,
    size_t err_cap
);

void driver_backend_destroy_deck(driver_deck_t *deck);

bool driver_backend_load(
    driver_deck_t *deck,
    const driver_source_t *source,
    bool play_when_ready,
    const char *canonical_uri,
    char *err_buf,
    size_t err_cap
);

bool driver_backend_play(driver_deck_t *deck, char *err_buf, size_t err_cap);
bool driver_backend_pause(driver_deck_t *deck, char *err_buf, size_t err_cap);
bool driver_backend_stop(driver_deck_t *deck, char *err_buf, size_t err_cap);
bool driver_backend_seek(driver_deck_t *deck, int64_t pos_ms, char *err_buf, size_t err_cap);
bool driver_backend_set_volume(driver_deck_t *deck, double volume, char *err_buf, size_t err_cap);
bool driver_backend_set_muted(driver_deck_t *deck, bool muted, char *err_buf, size_t err_cap);
bool driver_backend_set_speed(driver_deck_t *deck, double speed, char *err_buf, size_t err_cap);
bool driver_backend_set_audio_output(driver_deck_t *deck, const char *device_id, char *err_buf, size_t err_cap);
bool driver_backend_set_video_enabled(driver_deck_t *deck, bool enabled);
bool driver_backend_render_bgra(driver_deck_t *deck, void *pixels, int width, int height, int stride, int scale_mode);
bool driver_backend_set_analyzer(driver_deck_t *deck, bool active, int fft_size, int update_rate_hz, float smoothing);
bool driver_backend_poll_analyzer(driver_deck_t *deck, driver_audio_frame_t *out_frame);

void driver_backend_snapshot(
    driver_deck_t *deck,
    driver_deck_state_t *out_state,
    driver_deck_event_t **out_events,
    size_t *out_event_count
);

#endif
