#ifndef KMPLAYER_GST_BRIDGE_H
#define KMPLAYER_GST_BRIDGE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct kmplayer_gst_player kmplayer_gst_player;

enum kmplayer_gst_event {
    KMPLAYER_GST_EVENT_NONE = 0,
    KMPLAYER_GST_EVENT_READY = 1,
    KMPLAYER_GST_EVENT_ENDED = 2,
    KMPLAYER_GST_EVENT_ERROR = 3,
    KMPLAYER_GST_EVENT_BUFFERING = 4,
    KMPLAYER_GST_EVENT_TITLE = 5,
    KMPLAYER_GST_EVENT_AUDIO_INFO = 6,
    KMPLAYER_GST_EVENT_DURATION_CHANGED = 7,
    KMPLAYER_GST_EVENT_CLOCK_LOST = 8,
    KMPLAYER_GST_EVENT_STATE_CHANGED = 9
};

typedef struct kmplayer_gst_audio_info {
    int bitrate_bps;
    int sample_rate_hz;
    int bit_depth;
    int channel_count;
    char codec[128];
} kmplayer_gst_audio_info;

int kmplayer_gst_init(char *error_message, size_t error_message_size);
int kmplayer_gst_has_hls(void);

kmplayer_gst_player *kmplayer_gst_player_create(int audio_only, char *error_message, size_t error_message_size);
void kmplayer_gst_player_wake_poll(kmplayer_gst_player *player);
void kmplayer_gst_player_destroy(kmplayer_gst_player *player);

typedef struct kmplayer_gst_raw_callbacks {
    int64_t content_length;
    int seekable;
    int (*read)(void *user_data, uint8_t *buffer, int max_bytes);
    int (*seek)(void *user_data, int64_t offset);
    void (*destroy)(void *user_data);
    void *user_data;
} kmplayer_gst_raw_callbacks;

int kmplayer_gst_player_load(kmplayer_gst_player *player, const char *uri, int play_when_ready);
int kmplayer_gst_player_load_with_headers(
    kmplayer_gst_player *player,
    const char *uri,
    const char *const *header_names,
    const char *const *header_values,
    int header_count,
    int play_when_ready
);
int kmplayer_gst_player_load_raw(
    kmplayer_gst_player *player,
    const kmplayer_gst_raw_callbacks *raw,
    int play_when_ready
);
int kmplayer_gst_player_load_merged(
    kmplayer_gst_player *player,
    const char *audio_uri,
    const char *const *audio_header_names,
    const char *const *audio_header_values,
    int audio_header_count,
    const kmplayer_gst_raw_callbacks *audio_raw,
    const char *video_uri,
    const char *const *video_header_names,
    const char *const *video_header_values,
    int video_header_count,
    const kmplayer_gst_raw_callbacks *video_raw,
    int play_when_ready
);
int kmplayer_gst_player_play(kmplayer_gst_player *player);
int kmplayer_gst_player_pause(kmplayer_gst_player *player);
int kmplayer_gst_player_stop(kmplayer_gst_player *player);
int kmplayer_gst_player_seek_ms(kmplayer_gst_player *player, int64_t position_ms);
int kmplayer_gst_player_set_volume(kmplayer_gst_player *player, double volume_0_to_1);
int kmplayer_gst_player_set_muted(kmplayer_gst_player *player, int muted);
int kmplayer_gst_player_set_speed(kmplayer_gst_player *player, double speed);
int kmplayer_gst_player_set_video_enabled(kmplayer_gst_player *player, int enabled);

typedef void (*kmplayer_gst_pcm_callback)(
    void *user_data,
    const float *mono_samples,
    int frame_count,
    int sample_rate_hz,
    int64_t running_time_us
);

int kmplayer_gst_player_set_pcm_callback(
    kmplayer_gst_player *player,
    kmplayer_gst_pcm_callback callback,
    void *user_data
);
int64_t kmplayer_gst_player_running_time_us(kmplayer_gst_player *player);
int64_t kmplayer_gst_player_position_ms(kmplayer_gst_player *player);
int64_t kmplayer_gst_player_duration_ms(kmplayer_gst_player *player);
int64_t kmplayer_gst_player_buffered_end_ms(kmplayer_gst_player *player);
int kmplayer_gst_player_is_seekable(kmplayer_gst_player *player);
int kmplayer_gst_player_audio_info(kmplayer_gst_player *player, kmplayer_gst_audio_info *out_info);
uintptr_t kmplayer_gst_player_pipeline(kmplayer_gst_player *player);
int kmplayer_gst_player_render_bgra(
    kmplayer_gst_player *player,
    void *pixels,
    int width,
    int height,
    int stride,
    int scale_mode
);
int kmplayer_gst_player_poll_event(
    kmplayer_gst_player *player,
    char *message,
    size_t message_size,
    int *value,
    unsigned int timeout_ms
);

#ifdef __cplusplus
}
#endif

#endif
