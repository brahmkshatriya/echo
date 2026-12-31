#ifndef _WIN32

#include "driver_backend.h"
#include "driver_audio_info.h"
#include "kmplayer_gst_bridge.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define GST_DRIFT_WATCHDOG_MS 1000
#define GST_IDLE_BUS_WAIT_MS 1000
#define GST_DRIFT_RESYNC_MS 150
#define GST_BUFFER_DELTA_MS 2000
#define GST_MAX_PENDING_EVENTS 64
#define KM_PLAYER_MAX_VOLUME 1000.0

struct driver_deck {
    char deck_id[64];
    kmplayer_gst_player *handle;
    bool video_allowed;
    driver_deck_update_cb on_update;
    void *on_update_ud;

    driver_mutex_t lock;
    bool closed;
    driver_deck_state_t state;
    char *canonical_uri;
    bool using_cached_file;
    char current_audio_uri[1024];
    char current_audio_mime[128];
    int64_t known_byte_length;

    /* Position drift anchor */
    int64_t anchor_pos_ms;
    int64_t anchor_mono_ms;
    bool anchor_playing;
    double anchor_speed;

    /* Event queue */
    driver_deck_event_t events[GST_MAX_PENDING_EVENTS];
    size_t event_count;

    /* Audio FFT analyzer & clock */
    driver_mutex_t analyzer_lock;
    driver_fft_analyzer_t *analyzer;
    int clock_generation;
    int64_t last_pcm_rt_us;

    driver_thread_t poll_thread;
    bool poll_started;
};

static bool state_is_playing(const driver_deck_state_t *s) {
    return s->status == DECK_STATUS_READY && s->play_when_ready && !s->is_buffering;
}

static void record_anchor_locked(driver_deck_t *d) {
    d->anchor_pos_ms = d->state.position_ms >= 0 ? d->state.position_ms : 0;
    d->anchor_mono_ms = driver_monotonic_ms();
    d->anchor_playing = state_is_playing(&d->state);
    d->anchor_speed = d->state.speed;
}

static int64_t predicted_pos_ms_locked(const driver_deck_t *d) {
    if (!d->anchor_playing) return d->anchor_pos_ms;
    double elapsed = (double)(driver_monotonic_ms() - d->anchor_mono_ms);
    int64_t pred = d->anchor_pos_ms + (int64_t)(elapsed * d->anchor_speed);
    return pred >= 0 ? pred : 0;
}

static void set_str_field(char **slot, const char *val) {
    free(*slot);
    *slot = val ? driver_strdup(val) : NULL;
}

static void push_event_locked(driver_deck_t *d, driver_deck_event_kind_t kind, const char *code, const char *msg) {
    if (d->event_count >= GST_MAX_PENDING_EVENTS) return;
    driver_deck_event_t *e = &d->events[d->event_count++];
    memset(e, 0, sizeof(*e));
    e->kind = kind;
    if (code) snprintf(e->code, sizeof(e->code), "%.*s", (int)(sizeof(e->code) - 1u), code);
    if (msg) snprintf(e->message, sizeof(e->message), "%.*s", (int)(sizeof(e->message) - 1u), msg);
}

static void clone_state_locked(driver_deck_t *d, driver_deck_state_t *out, int64_t live_pos_ms) {
    *out = d->state;
    out->uri = NULL;
    out->error_message = NULL;
    if (live_pos_ms >= 0) out->position_ms = live_pos_ms;
    if (d->using_cached_file && !out->has_buffered_position && out->has_duration) {
        out->has_buffered_position = true;
        out->buffered_position_ms = out->duration_ms;
    }
    const char *reported_uri = d->canonical_uri ? d->canonical_uri : d->state.uri;
    if (reported_uri) out->uri = driver_strdup(reported_uri);
    if (d->state.error_message) out->error_message = driver_strdup(d->state.error_message);
    out->seek_blocked_by_buffering = out->is_buffering;
}

static void emit_update_unlocked(driver_deck_t *d) {
    if (!d->on_update) return;
    int64_t live_pos = d->closed ? -1 : kmplayer_gst_player_position_ms(d->handle);

    driver_deck_state_t snap;
    driver_deck_event_t *evts = NULL;
    size_t evt_count = 0;

    driver_mutex_lock(&d->lock);
    if (d->closed) {
        driver_mutex_unlock(&d->lock);
        return;
    }
    clone_state_locked(d, &snap, live_pos);
    if (d->event_count > 0) {
        evts = (driver_deck_event_t *)malloc(d->event_count * sizeof(driver_deck_event_t));
        if (evts) {
            memcpy(evts, d->events, d->event_count * sizeof(driver_deck_event_t));
            evt_count = d->event_count;
            d->event_count = 0;
        }
    }
    driver_mutex_unlock(&d->lock);

    d->on_update(d->deck_id, &snap, evts, evt_count, d->on_update_ud);
    driver_deck_state_free(&snap);
    free(evts);
}

static void notify_analyzer_clock(driver_deck_t *d, bool discontinuity) {
    driver_mutex_lock(&d->analyzer_lock);
    if (discontinuity) {
        d->clock_generation++;
        d->last_pcm_rt_us = -1;
        if (d->analyzer) driver_fft_reset(d->analyzer);
    }
    if (d->analyzer) driver_fft_notify_clock(d->analyzer);
    driver_mutex_unlock(&d->analyzer_lock);
}

static driver_pcm_clock_state_t gst_clock_query(void *ud) {
    driver_deck_t *d = (driver_deck_t *)ud;
    driver_pcm_clock_state_t st;
    memset(&st, 0, sizeof(st));
    st.speed = 1.0f;

    driver_mutex_lock(&d->lock);
    bool closed = d->closed;
    bool playing = state_is_playing(&d->state);
    double speed = d->state.speed;
    driver_mutex_unlock(&d->lock);

    driver_mutex_lock(&d->analyzer_lock);
    st.clock_generation = d->clock_generation;
    driver_mutex_unlock(&d->analyzer_lock);

    if (closed) return st;
    int64_t rt = kmplayer_gst_player_running_time_us(d->handle);
    st.has_position = rt >= 0;
    st.position_us = rt >= 0 ? rt : 0;
    st.playing = playing;
    st.speed = (isfinite(speed) && speed > 0.05) ? (float)speed : 1.0f;
    return st;
}

static void gst_pcm_callback(
    void *ud,
    const float *mono_samples,
    int frame_count,
    int sample_rate_hz,
    int64_t running_time_us
) {
    driver_deck_t *d = (driver_deck_t *)ud;
    if (!d || !mono_samples || frame_count <= 0 || sample_rate_hz <= 0) return;

    driver_mutex_lock(&d->analyzer_lock);
    driver_fft_analyzer_t *a = d->analyzer;
    if (!a) {
        driver_mutex_unlock(&d->analyzer_lock);
        return;
    }
    bool has_pts = running_time_us >= 0;
    if (has_pts && d->last_pcm_rt_us >= 0 && running_time_us + 50000 < d->last_pcm_rt_us) {
        d->clock_generation++;
        driver_fft_reset(a);
    }
    if (has_pts) d->last_pcm_rt_us = running_time_us;
    int clk_gen = d->clock_generation;
    driver_fft_offer(a, mono_samples, frame_count, sample_rate_hz, has_pts, running_time_us, clk_gen);
    driver_mutex_unlock(&d->analyzer_lock);
}

static int64_t resolve_local_file_size(const char *uri) {
    if (!uri || !uri[0]) return 0;
    char *decoded = NULL;
    const char *path = NULL;
    if (driver_strncasecmp(uri, "file://", 7) == 0) {
        char raw[1024];
        snprintf(raw, sizeof(raw), "%s", uri + 7);
        char *q = strchr(raw, '?');
        if (q) *q = '\0';
        char *h = strchr(raw, '#');
        if (h) *h = '\0';
        decoded = driver_percent_decode(raw);
        path = decoded;
    } else if (uri[0] == '/') {
        path = uri;
    }
    int64_t sz = 0;
    if (path && path[0]) {
        if (!driver_fs_file_size(path, &sz)) sz = 0;
    }
    free(decoded);
    return sz;
}

static driver_audio_info_t query_audio_info(driver_deck_t *d, int64_t duration_ms) {
    driver_audio_info_t out;
    memset(&out, 0, sizeof(out));

    kmplayer_gst_audio_info native;
    memset(&native, 0, sizeof(native));
    bool has_native = kmplayer_gst_player_audio_info(d->handle, &native) != 0;

    driver_mutex_lock(&d->lock);
    char uri_copy[1024];
    char mime_copy[128];
    snprintf(uri_copy, sizeof(uri_copy), "%s", d->current_audio_uri);
    snprintf(mime_copy, sizeof(mime_copy), "%s", d->current_audio_mime);
    int64_t known_len = d->known_byte_length;
    driver_mutex_unlock(&d->lock);

    const char *raw_codec = (has_native && native.codec[0]) ? native.codec : NULL;
    const char *mime = mime_copy[0] ? mime_copy : NULL;
    const char *codec = driver_normalize_audio_codec(mime, raw_codec, uri_copy[0] ? uri_copy : NULL);
    int sample_rate = (has_native && native.sample_rate_hz > 0) ? native.sample_rate_hz : 0;
    int channels = (has_native && native.channel_count > 0) ? native.channel_count : 0;
    bool lossless = driver_is_lossless_codec(codec, mime);
    int bit_depth = (has_native && lossless && native.bit_depth > 0) ? native.bit_depth : 0;
    int exact_br = (has_native && native.bitrate_bps > 0) ? native.bitrate_bps : 0;

    int bitrate = 0;
    bool estimated = false;
    if (codec && strcmp(codec, "WAV") == 0 && sample_rate > 0 && channels > 0 && bit_depth > 0) {
        int64_t pcm_br = (int64_t)sample_rate * channels * bit_depth;
        if (pcm_br >= 8000 && pcm_br <= 100000000) bitrate = (int)pcm_br;
    } else if (exact_br > 0) {
        bitrate = exact_br;
    } else {
        bitrate = driver_estimate_bitrate_bps(known_len, duration_ms);
        estimated = bitrate > 0;
    }

    if (bitrate <= 0 && sample_rate <= 0 && bit_depth <= 0 && !codec && !mime) return out;
    out.has_info = true;
    out.bitrate_bps = bitrate;
    out.bitrate_estimated = estimated;
    out.sample_rate_hz = sample_rate;
    out.bit_depth = bit_depth;
    out.channel_count = channels;
    if (codec) snprintf(out.codec, sizeof(out.codec), "%s", codec);
    if (mime) snprintf(out.mime_type, sizeof(out.mime_type), "%s", mime);
    return out;
}

static bool audio_info_equal(const driver_audio_info_t *a, const driver_audio_info_t *b) {
    return a->has_info == b->has_info &&
           a->bitrate_bps == b->bitrate_bps &&
           a->bitrate_estimated == b->bitrate_estimated &&
           a->sample_rate_hz == b->sample_rate_hz &&
           a->bit_depth == b->bit_depth &&
           a->channel_count == b->channel_count &&
           strcmp(a->codec, b->codec) == 0 &&
           strcmp(a->mime_type, b->mime_type) == 0;
}

static void refresh_anchor_snapshot(driver_deck_t *d, bool always_push) {
    int64_t pos = kmplayer_gst_player_position_ms(d->handle);
    int64_t dur = kmplayer_gst_player_duration_ms(d->handle);
    int64_t buf = kmplayer_gst_player_buffered_end_ms(d->handle);
    bool seekable = kmplayer_gst_player_is_seekable(d->handle) != 0;
    driver_audio_info_t ainfo = query_audio_info(d, dur >= 0 ? dur : 0);

    bool changed = always_push;
    bool drifted = false;
    driver_mutex_lock(&d->lock);
    if (!d->closed) {
        if (!always_push) {
            int64_t pred = predicted_pos_ms_locked(d);
            drifted = pos >= 0 && llabs(pos - pred) > GST_DRIFT_RESYNC_MS;
            bool dur_chg = (dur >= 0) != d->state.has_duration || (dur >= 0 && dur != d->state.duration_ms);
            bool live_next = dur < 0 && d->state.status == DECK_STATUS_READY;
            bool buf_chg = false;
            if (buf >= 0) {
                if (!d->state.has_buffered_position) {
                    buf_chg = true;
                } else if (llabs(buf - d->state.buffered_position_ms) >= GST_BUFFER_DELTA_MS) {
                    buf_chg = true;
                } else if (dur > 0 && buf >= dur && d->state.buffered_position_ms < dur) {
                    buf_chg = true;
                }
            }
            bool ainfo_chg = ainfo.has_info && !audio_info_equal(&ainfo, &d->state.audio_info);
            changed = drifted || dur_chg || seekable != d->state.seekable ||
                      live_next != d->state.is_live || buf_chg || ainfo_chg;
        }
        if (changed) {
            if (pos >= 0) d->state.position_ms = pos;
            if (buf >= 0) {
                d->state.has_buffered_position = true;
                d->state.buffered_position_ms = buf;
            }
            if (dur >= 0) {
                d->state.has_duration = true;
                d->state.duration_ms = dur;
            }
            d->state.seekable = seekable;
            d->state.is_live = dur < 0 && d->state.status == DECK_STATUS_READY;
            if (ainfo.has_info) d->state.audio_info = ainfo;
            record_anchor_locked(d);
        }
    }
    driver_mutex_unlock(&d->lock);

    if (changed) emit_update_unlocked(d);
    if (drifted || always_push) notify_analyzer_clock(d, false);
}

static void handle_gst_event(driver_deck_t *d, int evt, const char *msg, int val) {
    if (evt == KMPLAYER_GST_EVENT_READY) {
        int64_t pos = kmplayer_gst_player_position_ms(d->handle);
        int64_t dur = kmplayer_gst_player_duration_ms(d->handle);
        int64_t buf = kmplayer_gst_player_buffered_end_ms(d->handle);
        bool seekable = kmplayer_gst_player_is_seekable(d->handle) != 0;
        driver_audio_info_t ainfo = query_audio_info(d, dur >= 0 ? dur : 0);

        driver_mutex_lock(&d->lock);
        d->state.status = DECK_STATUS_READY;
        d->state.is_buffering = false;
        set_str_field(&d->state.error_message, NULL);
        d->state.position_ms = pos >= 0 ? pos : 0;
        d->state.has_buffered_position = buf >= 0;
        d->state.buffered_position_ms = buf >= 0 ? buf : 0;
        d->state.has_duration = dur >= 0;
        d->state.duration_ms = dur >= 0 ? dur : 0;
        d->state.seekable = seekable;
        d->state.is_live = dur < 0;
        if (ainfo.has_info) d->state.audio_info = ainfo;
        record_anchor_locked(d);
        push_event_locked(d, DECK_EVT_MEDIA_LOADED, NULL, NULL);
        driver_mutex_unlock(&d->lock);

        notify_analyzer_clock(d, false);
        emit_update_unlocked(d);
        return;
    }
    if (evt == KMPLAYER_GST_EVENT_ENDED) {
        int64_t pos = kmplayer_gst_player_position_ms(d->handle);
        int64_t dur = kmplayer_gst_player_duration_ms(d->handle);
        driver_mutex_lock(&d->lock);
        int64_t end_pos = dur >= 0 ? dur : (pos >= 0 ? pos : d->state.position_ms);
        d->state.status = DECK_STATUS_ENDED;
        d->state.play_when_ready = false;
        d->state.is_buffering = false;
        d->state.position_ms = end_pos >= 0 ? end_pos : 0;
        record_anchor_locked(d);
        push_event_locked(d, DECK_EVT_MEDIA_ENDED, NULL, NULL);
        driver_mutex_unlock(&d->lock);

        notify_analyzer_clock(d, false);
        emit_update_unlocked(d);
        return;
    }
    if (evt == KMPLAYER_GST_EVENT_ERROR) {
        const char *text = (msg && msg[0]) ? msg : "GStreamer playback failed";
        driver_mutex_lock(&d->lock);
        if (d->state.status == DECK_STATUS_ERROR) {
            driver_mutex_unlock(&d->lock);
            return;
        }
        d->state.status = DECK_STATUS_ERROR;
        d->state.is_buffering = false;
        d->state.play_when_ready = false;
        set_str_field(&d->state.error_message, text);
        record_anchor_locked(d);
        push_event_locked(d, DECK_EVT_ERROR, "gstreamer", text);
        driver_mutex_unlock(&d->lock);

        notify_analyzer_clock(d, false);
        emit_update_unlocked(d);
        return;
    }
    if (evt == KMPLAYER_GST_EVENT_BUFFERING) {
        int64_t pos = kmplayer_gst_player_position_ms(d->handle);
        int64_t buf = kmplayer_gst_player_buffered_end_ms(d->handle);
        driver_mutex_lock(&d->lock);
        d->state.is_buffering = val < 100;
        if (pos >= 0) d->state.position_ms = pos;
        if (buf >= 0) {
            d->state.has_buffered_position = true;
            d->state.buffered_position_ms = buf;
        }
        record_anchor_locked(d);
        driver_mutex_unlock(&d->lock);

        notify_analyzer_clock(d, false);
        emit_update_unlocked(d);
        return;
    }
    if (evt == KMPLAYER_GST_EVENT_DURATION_CHANGED ||
        evt == KMPLAYER_GST_EVENT_CLOCK_LOST ||
        evt == KMPLAYER_GST_EVENT_STATE_CHANGED) {
        refresh_anchor_snapshot(d, true);
        return;
    }
    if (evt == KMPLAYER_GST_EVENT_TITLE || evt == KMPLAYER_GST_EVENT_AUDIO_INFO) {
        driver_mutex_lock(&d->lock);
        int64_t dur = d->state.has_duration ? d->state.duration_ms : 0;
        driver_mutex_unlock(&d->lock);
        driver_audio_info_t ainfo = query_audio_info(d, dur);
        if (ainfo.has_info) {
            bool changed = false;
            driver_mutex_lock(&d->lock);
            if (!audio_info_equal(&ainfo, &d->state.audio_info)) {
                d->state.audio_info = ainfo;
                changed = true;
            }
            driver_mutex_unlock(&d->lock);
            if (changed) emit_update_unlocked(d);
        }
    }
}

static void gst_poll_loop(void *arg) {
    driver_deck_t *d = (driver_deck_t *)arg;
    int64_t last_watchdog = driver_monotonic_ms();
    char msg[2048];

    for (;;) {
        driver_mutex_lock(&d->lock);
        bool closed = d->closed;
        bool active = state_is_playing(&d->state) || d->state.is_buffering || d->state.status == DECK_STATUS_OPENING;
        driver_mutex_unlock(&d->lock);
        if (closed) break;

        int64_t elapsed = driver_monotonic_ms() - last_watchdog;
        unsigned int wait_ms = GST_IDLE_BUS_WAIT_MS;
        if (active) {
            int64_t rem = GST_DRIFT_WATCHDOG_MS - elapsed;
            wait_ms = rem > 0 ? (unsigned int)rem : 0u;
        }

        for (int i = 0; i < 16; ++i) {
            driver_mutex_lock(&d->lock);
            closed = d->closed;
            driver_mutex_unlock(&d->lock);
            if (closed) break;

            msg[0] = '\0';
            int val = 0;
            int evt = kmplayer_gst_player_poll_event(d->handle, msg, sizeof(msg), &val, i == 0 ? wait_ms : 0u);
            if (evt == KMPLAYER_GST_EVENT_NONE) break;
            handle_gst_event(d, evt, msg, val);
        }

        driver_mutex_lock(&d->lock);
        closed = d->closed;
        active = state_is_playing(&d->state) || d->state.is_buffering || d->state.status == DECK_STATUS_OPENING;
        driver_mutex_unlock(&d->lock);
        if (closed) break;

        int64_t now = driver_monotonic_ms();
        if (active && now - last_watchdog >= GST_DRIFT_WATCHDOG_MS) {
            refresh_anchor_snapshot(d, false);
            last_watchdog = driver_monotonic_ms();
        } else if (!active) {
            last_watchdog = now;
        }
    }
}

const char *driver_backend_name(void) { return "GStreamer"; }

driver_deck_t *driver_backend_create_deck(
    const char *deck_id,
    const driver_create_deck_cfg_t *cfg,
    driver_deck_update_cb on_update,
    void *on_update_ud,
    driver_capabilities_t *out_caps,
    char *err_buf,
    size_t err_cap
) {
    char gst_err[1024] = {0};
    if (!kmplayer_gst_init(gst_err, sizeof(gst_err))) {
        snprintf(err_buf, err_cap, "%s", gst_err[0] ? gst_err : "Unable to initialize GStreamer");
        return NULL;
    }
    bool hls = kmplayer_gst_has_hls() != 0;
    if (cfg->require_hls && !hls) {
        snprintf(err_buf, err_cap,
                 "GStreamer is installed, but HLS requires playbin, hlsdemux/hlsdemux2, and an HTTP source plugin.");
        return NULL;
    }
    int init_audio_only = (cfg->audio_only == 0) ? 0 : 1;
    bool video_allowed = (cfg->audio_only != 1);

    gst_err[0] = '\0';
    kmplayer_gst_player *handle = kmplayer_gst_player_create(init_audio_only, gst_err, sizeof(gst_err));
    if (!handle) {
        snprintf(err_buf, err_cap, "%s", gst_err[0] ? gst_err : "Unable to create GStreamer playbin");
        return NULL;
    }

    driver_deck_t *d = (driver_deck_t *)calloc(1, sizeof(*d));
    if (!d) {
        kmplayer_gst_player_destroy(handle);
        snprintf(err_buf, err_cap, "Out of memory");
        return NULL;
    }
    snprintf(d->deck_id, sizeof(d->deck_id), "%s", deck_id);
    d->handle = handle;
    d->video_allowed = video_allowed;
    d->on_update = on_update;
    d->on_update_ud = on_update_ud;
    d->last_pcm_rt_us = -1;
    d->state.status = DECK_STATUS_IDLE;
    d->state.volume = 100.0;
    d->state.speed = 1.0;

    driver_mutex_init(&d->lock);
    driver_mutex_init(&d->analyzer_lock);
    record_anchor_locked(d);

    d->poll_started = driver_thread_create(&d->poll_thread, gst_poll_loop, d);
    if (!d->poll_started) {
        driver_mutex_destroy(&d->analyzer_lock);
        driver_mutex_destroy(&d->lock);
        kmplayer_gst_player_destroy(handle);
        free(d);
        snprintf(err_buf, err_cap, "Failed to start GStreamer event thread");
        return NULL;
    }

    if (out_caps) {
        out_caps->audio = true;
        out_caps->video = video_allowed;
        out_caps->hls = hls;
        out_caps->dash = true;
        out_caps->raw_byte_stream = false;
        out_caps->custom_headers = true;
        out_caps->max_volume = KM_PLAYER_MAX_VOLUME;
        out_caps->prefers_large_analyzer_fft = false;
    }
    return d;
}

void driver_backend_destroy_deck(driver_deck_t *d) {
    if (!d) return;
    driver_mutex_lock(&d->lock);
    d->closed = true;
    d->state.status = DECK_STATUS_RELEASED;
    d->state.play_when_ready = false;
    d->state.is_buffering = false;
    driver_mutex_unlock(&d->lock);

    kmplayer_gst_player_set_pcm_callback(d->handle, NULL, NULL);
    driver_mutex_lock(&d->analyzer_lock);
    driver_fft_analyzer_t *a = d->analyzer;
    d->analyzer = NULL;
    driver_mutex_unlock(&d->analyzer_lock);
    if (a) driver_fft_destroy(a);

    kmplayer_gst_player_wake_poll(d->handle);
    if (d->poll_started) driver_thread_join(d->poll_thread);
    kmplayer_gst_player_destroy(d->handle);

    driver_deck_state_free(&d->state);
    free(d->canonical_uri);
    driver_mutex_destroy(&d->analyzer_lock);
    driver_mutex_destroy(&d->lock);
    free(d);
}

static bool build_header_arrays(
    const driver_headers_t *h,
    const char ***out_names,
    const char ***out_values,
    int *out_count
) {
    *out_names = NULL;
    *out_values = NULL;
    *out_count = 0;
    if (!h || h->count == 0) return true;
    const char **names = (const char **)malloc(h->count * sizeof(char *));
    const char **vals = (const char **)malloc(h->count * sizeof(char *));
    if (!names || !vals) {
        free(names);
        free(vals);
        return false;
    }
    for (size_t i = 0; i < h->count; ++i) {
        names[i] = h->items[i].name;
        vals[i] = h->items[i].value;
    }
    *out_names = names;
    *out_values = vals;
    *out_count = (int)h->count;
    return true;
}

static bool gst_load_single_uri(
    kmplayer_gst_player *handle,
    const char *uri,
    const driver_headers_t *headers,
    bool play_when_ready
) {
    if (!headers || headers->count == 0) {
        return kmplayer_gst_player_load(handle, uri, play_when_ready ? 1 : 0) != 0;
    }
    const char **names = NULL, **vals = NULL;
    int count = 0;
    if (!build_header_arrays(headers, &names, &vals, &count)) return false;
    int ok = kmplayer_gst_player_load_with_headers(handle, uri, names, vals, count, play_when_ready ? 1 : 0);
    free(names);
    free(vals);
    return ok != 0;
}

bool driver_backend_load(
    driver_deck_t *d,
    const driver_source_t *source,
    bool play_when_ready,
    const char *canonical_uri,
    char *err_buf,
    size_t err_cap
) {
    if (!d || !source || !source->kind) {
        snprintf(err_buf, err_cap, "Invalid load source");
        return false;
    }

    bool is_merged = strcmp(source->kind, "merged") == 0;
    bool is_local = strcmp(source->kind, "local") == 0;
    bool is_http = strcmp(source->kind, "http") == 0;
    if (!is_merged && !is_local && !is_http) {
        snprintf(err_buf, err_cap, "Unsupported driver media source kind '%s'", source->kind);
        return false;
    }

    char *loaded_uri = NULL;
    char *a_uri = NULL;
    char *v_uri = NULL;
    const char **an = NULL, **av = NULL, **vn = NULL, **vv = NULL;
    int ac = 0, vc = 0;
    bool used_cache = false;
    const char *audio_uri_for_meta = NULL;
    const char *audio_mime_for_meta = NULL;

    if (is_merged) {
        if (!source->audio || !source->video || !source->audio->uri || !source->video->uri) {
            snprintf(err_buf, err_cap, "Merged source missing audio or video");
            return false;
        }
        a_uri = strcmp(source->audio->kind, "local") == 0
            ? driver_local_path_to_file_uri(source->audio->uri)
            : driver_strdup(source->audio->uri);
        v_uri = strcmp(source->video->kind, "local") == 0
            ? driver_local_path_to_file_uri(source->video->uri)
            : driver_strdup(source->video->uri);
        if (!a_uri || !v_uri ||
            !build_header_arrays(&source->audio->headers, &an, &av, &ac) ||
            !build_header_arrays(&source->video->headers, &vn, &vv, &vc)) {
            free(a_uri); free(v_uri);
            free(an); free(av); free(vn); free(vv);
            snprintf(err_buf, err_cap, "Out of memory");
            return false;
        }
        loaded_uri = driver_strdup(canonical_uri ? canonical_uri : "kmplayer-merged://stream");
        audio_uri_for_meta = source->audio->uri;
        audio_mime_for_meta = source->audio->mime_type ? source->audio->mime_type : source->mime_type;
    } else if (is_local) {
        if (!source->uri) {
            snprintf(err_buf, err_cap, "Local source missing path");
            return false;
        }
        loaded_uri = driver_local_path_to_file_uri(source->uri);
        used_cache = canonical_uri != NULL &&
                     (driver_strncasecmp(canonical_uri, "http://", 7) == 0 ||
                      driver_strncasecmp(canonical_uri, "https://", 8) == 0);
        audio_uri_for_meta = loaded_uri;
        audio_mime_for_meta = source->mime_type;
    } else {
        if (!source->uri) {
            snprintf(err_buf, err_cap, "HTTP source missing uri");
            return false;
        }
        loaded_uri = driver_strdup(source->uri);
        audio_uri_for_meta = loaded_uri;
        audio_mime_for_meta = source->mime_type;
    }

    if (!loaded_uri) {
        free(a_uri); free(v_uri);
        free(an); free(av); free(vn); free(vv);
        snprintf(err_buf, err_cap, "Out of memory");
        return false;
    }

    notify_analyzer_clock(d, true);
    int64_t known_len = resolve_local_file_size(audio_uri_for_meta);

    /* Stop any previous track before resetting state so stale bus events cannot
     * race with the new URI, and transition to OPENING before starting the new
     * pipeline so fast READY/ERROR events see the new URI and are not clobbered. */
    kmplayer_gst_player_stop(d->handle);

    driver_mutex_lock(&d->lock);
    double prev_vol = d->state.volume;
    bool prev_muted = d->state.muted;
    driver_deck_state_free(&d->state);
    d->event_count = 0;
    d->state.status = DECK_STATUS_OPENING;
    d->state.play_when_ready = play_when_ready;
    d->state.is_buffering = true;
    d->state.volume = prev_vol;
    d->state.muted = prev_muted;
    d->state.speed = 1.0;
    set_str_field(&d->state.uri, canonical_uri ? canonical_uri : loaded_uri);
    set_str_field(&d->canonical_uri, canonical_uri);
    d->using_cached_file = used_cache;
    snprintf(d->current_audio_uri, sizeof(d->current_audio_uri), "%s",
             audio_uri_for_meta ? audio_uri_for_meta : "");
    if (audio_mime_for_meta && !driver_is_manifest_mime(audio_mime_for_meta)) {
        snprintf(d->current_audio_mime, sizeof(d->current_audio_mime), "%s", audio_mime_for_meta);
    } else {
        d->current_audio_mime[0] = '\0';
    }
    d->known_byte_length = known_len;
    record_anchor_locked(d);
    driver_mutex_unlock(&d->lock);

    bool ok = false;
    if (is_merged) {
        ok = kmplayer_gst_player_load_merged(
            d->handle, a_uri, an, av, ac, NULL, v_uri, vn, vv, vc, NULL,
            play_when_ready ? 1 : 0
        ) != 0;
    } else if (is_local) {
        ok = gst_load_single_uri(d->handle, loaded_uri, NULL, play_when_ready);
    } else {
        ok = gst_load_single_uri(d->handle, loaded_uri, &source->headers, play_when_ready);
    }

    free(a_uri); free(v_uri);
    free(an); free(av); free(vn); free(vv);
    free(loaded_uri);

    if (!ok) {
        driver_mutex_lock(&d->lock);
        if (d->state.status == DECK_STATUS_OPENING) {
            d->state.status = DECK_STATUS_ERROR;
            d->state.is_buffering = false;
            d->state.play_when_ready = false;
            set_str_field(&d->state.error_message, "GStreamer rejected the media source");
            record_anchor_locked(d);
        }
        driver_mutex_unlock(&d->lock);
        emit_update_unlocked(d);
        snprintf(err_buf, err_cap, "GStreamer rejected the media source");
        return false;
    }

    notify_analyzer_clock(d, false);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_play(driver_deck_t *d, char *err_buf, size_t err_cap) {
    if (!kmplayer_gst_player_play(d->handle)) {
        snprintf(err_buf, err_cap, "GStreamer operation failed");
        return false;
    }
    int64_t pos = kmplayer_gst_player_position_ms(d->handle);
    driver_mutex_lock(&d->lock);
    d->state.play_when_ready = true;
    if (pos >= 0) d->state.position_ms = pos;
    record_anchor_locked(d);
    driver_mutex_unlock(&d->lock);
    notify_analyzer_clock(d, false);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_pause(driver_deck_t *d, char *err_buf, size_t err_cap) {
    if (!kmplayer_gst_player_pause(d->handle)) {
        snprintf(err_buf, err_cap, "GStreamer operation failed");
        return false;
    }
    int64_t pos = kmplayer_gst_player_position_ms(d->handle);
    driver_mutex_lock(&d->lock);
    d->state.play_when_ready = false;
    if (pos >= 0) d->state.position_ms = pos;
    record_anchor_locked(d);
    driver_mutex_unlock(&d->lock);
    notify_analyzer_clock(d, false);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_stop(driver_deck_t *d, char *err_buf, size_t err_cap) {
    notify_analyzer_clock(d, true);
    if (!kmplayer_gst_player_stop(d->handle)) {
        snprintf(err_buf, err_cap, "GStreamer operation failed");
        return false;
    }
    driver_mutex_lock(&d->lock);
    d->state.status = DECK_STATUS_IDLE;
    d->state.play_when_ready = false;
    d->state.is_buffering = false;
    d->state.position_ms = 0;
    memset(&d->state.audio_info, 0, sizeof(d->state.audio_info));
    set_str_field(&d->canonical_uri, NULL);
    d->using_cached_file = false;
    d->current_audio_uri[0] = '\0';
    d->current_audio_mime[0] = '\0';
    d->known_byte_length = 0;
    record_anchor_locked(d);
    driver_mutex_unlock(&d->lock);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_seek(driver_deck_t *d, int64_t pos_ms, char *err_buf, size_t err_cap) {
    if (pos_ms < 0) pos_ms = 0;
    notify_analyzer_clock(d, true);
    driver_mutex_lock(&d->lock);
    bool prev_buf = d->state.is_buffering;
    int64_t prev_pos = d->state.position_ms;
    d->state.is_buffering = true;
    d->state.position_ms = pos_ms;
    record_anchor_locked(d);
    driver_mutex_unlock(&d->lock);

    if (!kmplayer_gst_player_seek_ms(d->handle, pos_ms)) {
        driver_mutex_lock(&d->lock);
        d->state.is_buffering = prev_buf;
        d->state.position_ms = prev_pos;
        record_anchor_locked(d);
        driver_mutex_unlock(&d->lock);
        snprintf(err_buf, err_cap, "GStreamer operation failed");
        return false;
    }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_volume(driver_deck_t *d, double volume, char *err_buf, size_t err_cap) {
    if (!isfinite(volume) || volume < 0.0 || volume > KM_PLAYER_MAX_VOLUME) {
        snprintf(err_buf, err_cap, "volume must be between 0 and 1000");
        return false;
    }
    if (!kmplayer_gst_player_set_volume(d->handle, volume / 100.0)) {
        snprintf(err_buf, err_cap, "GStreamer operation failed");
        return false;
    }
    driver_mutex_lock(&d->lock);
    d->state.volume = volume;
    driver_mutex_unlock(&d->lock);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_muted(driver_deck_t *d, bool muted, char *err_buf, size_t err_cap) {
    if (!kmplayer_gst_player_set_muted(d->handle, muted ? 1 : 0)) {
        snprintf(err_buf, err_cap, "GStreamer operation failed");
        return false;
    }
    driver_mutex_lock(&d->lock);
    d->state.muted = muted;
    driver_mutex_unlock(&d->lock);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_speed(driver_deck_t *d, double speed, char *err_buf, size_t err_cap) {
    if (!isfinite(speed) || speed <= 0.0) {
        snprintf(err_buf, err_cap, "speed must be a positive finite value");
        return false;
    }
    notify_analyzer_clock(d, true);
    if (!kmplayer_gst_player_set_speed(d->handle, speed)) {
        snprintf(err_buf, err_cap, "GStreamer operation failed");
        return false;
    }
    int64_t pos = kmplayer_gst_player_position_ms(d->handle);
    driver_mutex_lock(&d->lock);
    d->state.speed = speed;
    if (pos >= 0) d->state.position_ms = pos;
    record_anchor_locked(d);
    driver_mutex_unlock(&d->lock);
    notify_analyzer_clock(d, false);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_audio_output(driver_deck_t *d, const char *device_id, char *err_buf, size_t err_cap) {
    (void)d;
    (void)device_id;
    snprintf(err_buf, err_cap, "This player cannot route audio to a specific output.");
    return false;
}

bool driver_backend_set_video_enabled(driver_deck_t *d, bool enabled) {
    if (!d || (enabled && !d->video_allowed)) return false;
    return kmplayer_gst_player_set_video_enabled(d->handle, enabled ? 1 : 0) != 0;
}

bool driver_backend_render_bgra(driver_deck_t *d, void *pixels, int width, int height, int stride, int scale_mode) {
    if (!d || !d->video_allowed) return false;
    return kmplayer_gst_player_render_bgra(d->handle, pixels, width, height, stride, scale_mode) != 0;
}

bool driver_backend_set_analyzer(driver_deck_t *d, bool active, int fft_size, int update_rate_hz, float smoothing) {
    if (!d) return false;
    kmplayer_gst_player_set_pcm_callback(d->handle, NULL, NULL);
    driver_mutex_lock(&d->analyzer_lock);
    driver_fft_analyzer_t *old = d->analyzer;
    d->analyzer = NULL;
    driver_mutex_unlock(&d->analyzer_lock);
    if (old) driver_fft_destroy(old);

    if (!active) return true;

    driver_fft_analyzer_t *created = driver_fft_create(fft_size, update_rate_hz, smoothing, gst_clock_query, d);
    if (!created) return false;
    driver_mutex_lock(&d->analyzer_lock);
    d->analyzer = created;
    d->last_pcm_rt_us = -1;
    driver_mutex_unlock(&d->analyzer_lock);

    if (!kmplayer_gst_player_set_pcm_callback(d->handle, gst_pcm_callback, d)) {
        driver_mutex_lock(&d->analyzer_lock);
        d->analyzer = NULL;
        driver_mutex_unlock(&d->analyzer_lock);
        driver_fft_destroy(created);
        return false;
    }
    notify_analyzer_clock(d, false);
    return true;
}

bool driver_backend_poll_analyzer(driver_deck_t *d, driver_audio_frame_t *out_frame) {
    if (!d) return false;
    driver_mutex_lock(&d->analyzer_lock);
    driver_fft_analyzer_t *a = d->analyzer;
    bool ok = a ? driver_fft_poll_latest(a, out_frame) : false;
    driver_mutex_unlock(&d->analyzer_lock);
    return ok;
}

void driver_backend_snapshot(
    driver_deck_t *d,
    driver_deck_state_t *out_state,
    driver_deck_event_t **out_events,
    size_t *out_event_count
) {
    memset(out_state, 0, sizeof(*out_state));
    *out_events = NULL;
    *out_event_count = 0;
    if (!d) return;

    int64_t live_pos = d->closed ? -1 : kmplayer_gst_player_position_ms(d->handle);
    driver_mutex_lock(&d->lock);
    clone_state_locked(d, out_state, live_pos);
    if (d->event_count > 0) {
        driver_deck_event_t *evts = (driver_deck_event_t *)malloc(d->event_count * sizeof(driver_deck_event_t));
        if (evts) {
            memcpy(evts, d->events, d->event_count * sizeof(driver_deck_event_t));
            *out_events = evts;
            *out_event_count = d->event_count;
            d->event_count = 0;
        }
    }
    driver_mutex_unlock(&d->lock);
}

#endif
