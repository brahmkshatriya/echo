#ifndef DRIVER_FFT_H
#define DRIVER_FFT_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef struct {
    int sample_rate_hz;
    int fft_size;
    float frequency_resolution_hz;
    float peak;
    int bin_count;
    float *magnitudes_db; /* owned copy returned by snapshot */
} driver_audio_frame_t;

void driver_audio_frame_free(driver_audio_frame_t *frame);

typedef struct {
    int clock_generation;
    bool has_position;
    int64_t position_us;
    bool playing;
    float speed;
} driver_pcm_clock_state_t;

typedef driver_pcm_clock_state_t (*driver_pcm_clock_fn)(void *user_data);

typedef struct driver_fft_analyzer driver_fft_analyzer_t;

driver_fft_analyzer_t *driver_fft_create(
    int fft_size,
    int update_rate_hz,
    float smoothing,
    driver_pcm_clock_fn clock_fn,
    void *clock_ud
);

void driver_fft_destroy(driver_fft_analyzer_t *a);
void driver_fft_reset(driver_fft_analyzer_t *a);
void driver_fft_notify_clock(driver_fft_analyzer_t *a);

/* Safe to invoke from audio callback thread; copies samples into async queue. */
void driver_fft_offer(
    driver_fft_analyzer_t *a,
    const float *mono_samples,
    int frame_count,
    int sample_rate_hz,
    bool has_pts,
    int64_t start_pts_us,
    int clock_generation
);

/* Copies the latest published spectrum frame; returns false if none ready. */
bool driver_fft_poll_latest(driver_fft_analyzer_t *a, driver_audio_frame_t *out);

#endif
