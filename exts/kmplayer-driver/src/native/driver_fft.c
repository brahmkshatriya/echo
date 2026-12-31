#include "driver_fft.h"
#include "driver_platform.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

#define FFT_MAX_CHUNKS 256
#define FFT_MAX_TIMED 256
#define FFT_PACER_MAX_WAIT_MS 8

typedef struct {
    int generation;
    int clock_generation;
    int sample_rate_hz;
    bool has_pts;
    int64_t start_pts_us;
    int count;
    float *samples;
} pcm_chunk_t;

typedef struct {
    int generation;
    int clock_generation;
    int64_t pts_us;
    int sample_rate_hz;
    int fft_size;
    float peak;
    float *magnitudes_db;
} timed_frame_t;

struct driver_fft_analyzer {
    int fft_size;
    int bin_count;
    int update_rate_hz;
    float smoothing;

    driver_pcm_clock_fn clock_fn;
    void *clock_ud;

    driver_mutex_t lock;
    driver_cond_t chunk_cond;
    driver_cond_t timed_cond;
    bool stopped;
    int generation;

    /* Incoming PCM chunk ring */
    pcm_chunk_t chunks[FFT_MAX_CHUNKS];
    size_t chunk_head;
    size_t chunk_count;

    /* Timed frame ring (when clock_fn != NULL) */
    timed_frame_t timed[FFT_MAX_TIMED];
    size_t timed_head;
    size_t timed_count;

    /* Latest published frame */
    bool has_latest;
    int latest_sample_rate;
    float latest_peak;
    float *latest_mags;

    /* Worker-owned DSP buffers */
    int observed_gen;
    int rate;
    int next_sample;
    int filled;
    int since_frame;
    float *window;
    double *weights;
    double *fft_re;
    double *fft_im;
    float *mags;
    float *prev_mags;

    driver_thread_t dsp_thread;
    bool dsp_started;
    driver_thread_t pacer_thread;
    bool pacer_started;
};

void driver_audio_frame_free(driver_audio_frame_t *frame) {
    if (!frame) return;
    free(frame->magnitudes_db);
    memset(frame, 0, sizeof(*frame));
}

static bool is_valid_fft_size(int n) {
    return n >= 256 && n <= 8192 && (n & (n - 1)) == 0;
}

static void radix2_fft(double *re, double *im, int n) {
    int rev = 0;
    for (int i = 1; i < n; ++i) {
        int bit = n >> 1;
        while ((rev & bit) != 0) {
            rev ^= bit;
            bit >>= 1;
        }
        rev ^= bit;
        if (i < rev) {
            double tr = re[i], ti = im[i];
            re[i] = re[rev]; im[i] = im[rev];
            re[rev] = tr; im[rev] = ti;
        }
    }
    for (int span = 2; span <= n; span <<= 1) {
        double angle = -2.0 * M_PI / (double)span;
        double step_r = cos(angle);
        double step_i = sin(angle);
        int half = span >> 1;
        for (int start = 0; start < n; start += span) {
            double wr = 1.0, wi = 0.0;
            for (int off = 0; off < half; ++off) {
                int a = start + off;
                int b = a + half;
                double tr = wr * re[b] - wi * im[b];
                double ti = wr * im[b] + wi * re[b];
                re[b] = re[a] - tr;
                im[b] = im[a] - ti;
                re[a] += tr;
                im[a] += ti;
                double nwr = wr * step_r - wi * step_i;
                wi = wr * step_i + wi * step_r;
                wr = nwr;
            }
        }
    }
}

static void publish_latest_locked(driver_fft_analyzer_t *a, int sample_rate, float peak, const float *mags_db) {
    if (a->stopped) return;
    a->latest_sample_rate = sample_rate;
    a->latest_peak = peak;
    memcpy(a->latest_mags, mags_db, (size_t)a->bin_count * sizeof(float));
    a->has_latest = true;
}

static void reset_dsp_state(driver_fft_analyzer_t *a, int sample_rate, int gen) {
    a->observed_gen = gen;
    a->rate = sample_rate;
    a->next_sample = 0;
    a->filled = 0;
    a->since_frame = 0;
    memset(a->window, 0, (size_t)a->fft_size * sizeof(float));
    memset(a->prev_mags, 0, (size_t)a->bin_count * sizeof(float));
    driver_mutex_lock(&a->lock);
    a->has_latest = false;
    driver_mutex_unlock(&a->lock);
}

static float *compute_frame_mags(driver_fft_analyzer_t *a, float *out_peak) {
    const int n = a->fft_size;
    float peak = 0.0f;
    for (int i = 0; i < n; ++i) {
        float s = a->window[(a->next_sample + i) % n];
        float abs_s = fabsf(s);
        if (abs_s > peak) peak = abs_s;
        a->fft_re[i] = (double)s * a->weights[i];
        a->fft_im[i] = 0.0;
    }
    radix2_fft(a->fft_re, a->fft_im, n);
    float *mags_db = (float *)malloc((size_t)a->bin_count * sizeof(float));
    if (!mags_db) return NULL;

    const float scale = 4.0f / (float)n;
    const float smooth = a->smoothing;
    const float one_minus = 1.0f - smooth;
    for (int bin = 0; bin < a->bin_count; ++bin) {
        float mag = (float)hypot(a->fft_re[bin], a->fft_im[bin]) * scale;
        float sm = a->prev_mags[bin] * smooth + mag * one_minus;
        a->prev_mags[bin] = sm;
        float clamped = sm > 1e-6f ? sm : 1e-6f;
        float db = 20.0f * log10f(clamped);
        if (db > 0.0f) db = 0.0f;
        mags_db[bin] = db;
    }
    *out_peak = peak;
    return mags_db;
}

static void enqueue_timed_frame(
    driver_fft_analyzer_t *a,
    int gen,
    int clock_gen,
    int64_t pts_us,
    int sample_rate,
    float peak,
    float *mags_db
) {
    driver_mutex_lock(&a->lock);
    if (a->stopped || a->generation != gen) {
        driver_mutex_unlock(&a->lock);
        free(mags_db);
        return;
    }
    if (a->timed_count == FFT_MAX_TIMED) {
        free(a->timed[a->timed_head].magnitudes_db);
        a->timed_head = (a->timed_head + 1u) % FFT_MAX_TIMED;
        a->timed_count--;
    }
    size_t tail = (a->timed_head + a->timed_count) % FFT_MAX_TIMED;
    a->timed[tail].generation = gen;
    a->timed[tail].clock_generation = clock_gen;
    a->timed[tail].pts_us = pts_us;
    a->timed[tail].sample_rate_hz = sample_rate;
    a->timed[tail].fft_size = a->fft_size;
    a->timed[tail].peak = peak;
    a->timed[tail].magnitudes_db = mags_db;
    a->timed_count++;
    driver_cond_signal(&a->timed_cond);
    driver_mutex_unlock(&a->lock);
}

static void process_chunk(driver_fft_analyzer_t *a, const pcm_chunk_t *chunk) {
    driver_mutex_lock(&a->lock);
    bool stale = a->stopped || chunk->generation != a->generation;
    driver_mutex_unlock(&a->lock);
    if (stale) return;

    if (a->rate != chunk->sample_rate_hz || a->observed_gen != chunk->generation) {
        reset_dsp_state(a, chunk->sample_rate_hz, chunk->generation);
    }
    int hop = chunk->sample_rate_hz / a->update_rate_hz;
    if (hop < 1) hop = 1;
    int64_t center_offset_us = ((int64_t)(a->fft_size - 1) * 500000) / chunk->sample_rate_hz;

    for (int i = 0; i < chunk->count; ++i) {
        float s = chunk->samples[i];
        if (s < -1.0f) s = -1.0f;
        if (s > 1.0f) s = 1.0f;
        a->window[a->next_sample] = s;
        a->next_sample = (a->next_sample + 1) % a->fft_size;
        if (a->filled < a->fft_size) a->filled++;
        a->since_frame++;
        if (a->filled < a->fft_size || a->since_frame < hop) continue;
        a->since_frame = 0;

        float peak = 0.0f;
        float *mags_db = compute_frame_mags(a, &peak);
        if (!mags_db) continue;

        if (!a->clock_fn || !chunk->has_pts) {
            driver_mutex_lock(&a->lock);
            if (!a->stopped && chunk->generation == a->generation) {
                publish_latest_locked(a, chunk->sample_rate_hz, peak, mags_db);
            }
            driver_mutex_unlock(&a->lock);
            free(mags_db);
        } else {
            int64_t pts_us = chunk->start_pts_us +
                             ((int64_t)i * 1000000) / chunk->sample_rate_hz -
                             center_offset_us;
            enqueue_timed_frame(a, chunk->generation, chunk->clock_generation,
                                pts_us, chunk->sample_rate_hz, peak, mags_db);
        }
    }
}

static void dsp_worker_main(void *arg) {
    driver_fft_analyzer_t *a = (driver_fft_analyzer_t *)arg;
    for (;;) {
        driver_mutex_lock(&a->lock);
        while (!a->stopped && a->chunk_count == 0) {
            driver_cond_wait_ms(&a->chunk_cond, &a->lock, 100u);
        }
        if (a->stopped) {
            driver_mutex_unlock(&a->lock);
            break;
        }
        pcm_chunk_t chunk = a->chunks[a->chunk_head];
        a->chunk_head = (a->chunk_head + 1u) % FFT_MAX_CHUNKS;
        a->chunk_count--;
        driver_mutex_unlock(&a->lock);

        process_chunk(a, &chunk);
        free(chunk.samples);
    }
}

static void pacer_worker_main(void *arg) {
    driver_fft_analyzer_t *a = (driver_fft_analyzer_t *)arg;
    for (;;) {
        driver_mutex_lock(&a->lock);
        while (!a->stopped && a->timed_count == 0) {
            driver_cond_wait_ms(&a->timed_cond, &a->lock, 50u);
        }
        if (a->stopped) {
            driver_mutex_unlock(&a->lock);
            break;
        }
        driver_mutex_unlock(&a->lock);

        driver_pcm_clock_state_t clk = a->clock_fn(a->clock_ud);

        driver_mutex_lock(&a->lock);
        while (a->timed_count > 0) {
            timed_frame_t *head = &a->timed[a->timed_head];
            if (head->generation != a->generation || head->clock_generation < clk.clock_generation) {
                free(head->magnitudes_db);
                a->timed_head = (a->timed_head + 1u) % FFT_MAX_TIMED;
                a->timed_count--;
                continue;
            }
            break;
        }
        if (a->stopped || a->timed_count == 0) {
            driver_mutex_unlock(&a->lock);
            continue;
        }
        if (!clk.has_position || !clk.playing) {
            driver_cond_wait_ms(&a->timed_cond, &a->lock, 25u);
            driver_mutex_unlock(&a->lock);
            continue;
        }

        timed_frame_t due = {0};
        bool has_due = false;
        while (a->timed_count > 0) {
            timed_frame_t *head = &a->timed[a->timed_head];
            if (head->generation != a->generation || head->clock_generation < clk.clock_generation) {
                free(head->magnitudes_db);
                a->timed_head = (a->timed_head + 1u) % FFT_MAX_TIMED;
                a->timed_count--;
                continue;
            }
            if (head->clock_generation > clk.clock_generation || head->pts_us > clk.position_us) break;
            if (has_due) free(due.magnitudes_db);
            due = *head;
            has_due = true;
            a->timed_head = (a->timed_head + 1u) % FFT_MAX_TIMED;
            a->timed_count--;
        }
        if (has_due) {
            if (due.generation == a->generation && !a->stopped) {
                publish_latest_locked(a, due.sample_rate_hz, due.peak, due.magnitudes_db);
            }
            free(due.magnitudes_db);
        }

        uint32_t wait_ms = 0;
        if (a->timed_count > 0) {
            timed_frame_t *next = &a->timed[a->timed_head];
            if (next->clock_generation > clk.clock_generation) {
                wait_ms = 25u;
            } else {
                int64_t rem_us = next->pts_us - clk.position_us;
                if (rem_us < 0) rem_us = 0;
                float spd = (isfinite(clk.speed) && clk.speed > 0.05f) ? clk.speed : 1.0f;
                int64_t ms = (int64_t)(((double)rem_us / (double)spd) / 1000.0);
                if (ms < 1) ms = 1;
                if (ms > FFT_PACER_MAX_WAIT_MS) ms = FFT_PACER_MAX_WAIT_MS;
                wait_ms = (uint32_t)ms;
            }
        }
        if (wait_ms > 0 && !a->stopped) {
            driver_cond_wait_ms(&a->timed_cond, &a->lock, wait_ms);
        }
        driver_mutex_unlock(&a->lock);
    }
}

driver_fft_analyzer_t *driver_fft_create(
    int fft_size,
    int update_rate_hz,
    float smoothing,
    driver_pcm_clock_fn clock_fn,
    void *clock_ud
) {
    if (!is_valid_fft_size(fft_size)) return NULL;
    if (update_rate_hz < 1 || update_rate_hz > 60) return NULL;
    if (!isfinite(smoothing) || smoothing < 0.0f || smoothing >= 1.0f) return NULL;

    driver_fft_analyzer_t *a = (driver_fft_analyzer_t *)calloc(1, sizeof(*a));
    if (!a) return NULL;
    a->fft_size = fft_size;
    a->bin_count = fft_size / 2;
    a->update_rate_hz = update_rate_hz;
    a->smoothing = smoothing;
    a->clock_fn = clock_fn;
    a->clock_ud = clock_ud;
    a->observed_gen = -1;

    a->latest_mags = (float *)calloc((size_t)a->bin_count, sizeof(float));
    a->window = (float *)calloc((size_t)fft_size, sizeof(float));
    a->weights = (double *)calloc((size_t)fft_size, sizeof(double));
    a->fft_re = (double *)calloc((size_t)fft_size, sizeof(double));
    a->fft_im = (double *)calloc((size_t)fft_size, sizeof(double));
    a->mags = (float *)calloc((size_t)a->bin_count, sizeof(float));
    a->prev_mags = (float *)calloc((size_t)a->bin_count, sizeof(float));
    if (!a->latest_mags || !a->window || !a->weights || !a->fft_re ||
        !a->fft_im || !a->mags || !a->prev_mags) {
        driver_fft_destroy(a);
        return NULL;
    }
    for (int i = 0; i < fft_size; ++i) {
        a->weights[i] = 0.5 - 0.5 * cos(2.0 * M_PI * (double)i / (double)(fft_size - 1));
    }

    driver_mutex_init(&a->lock);
    driver_cond_init(&a->chunk_cond);
    driver_cond_init(&a->timed_cond);

    a->dsp_started = driver_thread_create(&a->dsp_thread, dsp_worker_main, a);
    if (!a->dsp_started) {
        driver_fft_destroy(a);
        return NULL;
    }
    if (clock_fn) {
        a->pacer_started = driver_thread_create(&a->pacer_thread, pacer_worker_main, a);
        if (!a->pacer_started) {
            driver_fft_destroy(a);
            return NULL;
        }
    }
    return a;
}

void driver_fft_destroy(driver_fft_analyzer_t *a) {
    if (!a) return;
    if (a->dsp_started || a->pacer_started) {
        driver_mutex_lock(&a->lock);
        a->stopped = true;
        driver_cond_broadcast(&a->chunk_cond);
        driver_cond_broadcast(&a->timed_cond);
        driver_mutex_unlock(&a->lock);
        if (a->dsp_started) driver_thread_join(a->dsp_thread);
        if (a->pacer_started) driver_thread_join(a->pacer_thread);
    }
    while (a->chunk_count > 0) {
        free(a->chunks[a->chunk_head].samples);
        a->chunk_head = (a->chunk_head + 1u) % FFT_MAX_CHUNKS;
        a->chunk_count--;
    }
    while (a->timed_count > 0) {
        free(a->timed[a->timed_head].magnitudes_db);
        a->timed_head = (a->timed_head + 1u) % FFT_MAX_TIMED;
        a->timed_count--;
    }
    if (a->dsp_started || a->pacer_started) {
        driver_cond_destroy(&a->timed_cond);
        driver_cond_destroy(&a->chunk_cond);
        driver_mutex_destroy(&a->lock);
    }
    free(a->latest_mags);
    free(a->window);
    free(a->weights);
    free(a->fft_re);
    free(a->fft_im);
    free(a->mags);
    free(a->prev_mags);
    free(a);
}

void driver_fft_reset(driver_fft_analyzer_t *a) {
    if (!a) return;
    driver_mutex_lock(&a->lock);
    if (!a->stopped) {
        a->generation++;
        a->has_latest = false;
        driver_cond_broadcast(&a->timed_cond);
    }
    driver_mutex_unlock(&a->lock);
}

void driver_fft_notify_clock(driver_fft_analyzer_t *a) {
    if (!a) return;
    driver_mutex_lock(&a->lock);
    driver_cond_broadcast(&a->timed_cond);
    driver_mutex_unlock(&a->lock);
}

void driver_fft_offer(
    driver_fft_analyzer_t *a,
    const float *mono_samples,
    int frame_count,
    int sample_rate_hz,
    bool has_pts,
    int64_t start_pts_us,
    int clock_generation
) {
    if (!a || !mono_samples || frame_count <= 0 || sample_rate_hz <= 0) return;
    float *copy = (float *)malloc((size_t)frame_count * sizeof(float));
    if (!copy) return;
    memcpy(copy, mono_samples, (size_t)frame_count * sizeof(float));

    driver_mutex_lock(&a->lock);
    if (a->stopped) {
        driver_mutex_unlock(&a->lock);
        free(copy);
        return;
    }
    if (a->chunk_count == FFT_MAX_CHUNKS) {
        free(a->chunks[a->chunk_head].samples);
        a->chunk_head = (a->chunk_head + 1u) % FFT_MAX_CHUNKS;
        a->chunk_count--;
    }
    size_t tail = (a->chunk_head + a->chunk_count) % FFT_MAX_CHUNKS;
    a->chunks[tail].generation = a->generation;
    a->chunks[tail].clock_generation = clock_generation;
    a->chunks[tail].sample_rate_hz = sample_rate_hz;
    a->chunks[tail].has_pts = has_pts;
    a->chunks[tail].start_pts_us = start_pts_us;
    a->chunks[tail].count = frame_count;
    a->chunks[tail].samples = copy;
    a->chunk_count++;
    driver_cond_signal(&a->chunk_cond);
    driver_mutex_unlock(&a->lock);
}

bool driver_fft_poll_latest(driver_fft_analyzer_t *a, driver_audio_frame_t *out) {
    memset(out, 0, sizeof(*out));
    if (!a) return false;
    driver_mutex_lock(&a->lock);
    if (!a->has_latest || a->latest_sample_rate <= 0) {
        driver_mutex_unlock(&a->lock);
        return false;
    }
    float *copy = (float *)malloc((size_t)a->bin_count * sizeof(float));
    if (!copy) {
        driver_mutex_unlock(&a->lock);
        return false;
    }
    memcpy(copy, a->latest_mags, (size_t)a->bin_count * sizeof(float));
    out->sample_rate_hz = a->latest_sample_rate;
    out->fft_size = a->fft_size;
    out->frequency_resolution_hz = (float)a->latest_sample_rate / (float)a->fft_size;
    out->peak = a->latest_peak;
    out->bin_count = a->bin_count;
    out->magnitudes_db = copy;
    driver_mutex_unlock(&a->lock);
    return true;
}
