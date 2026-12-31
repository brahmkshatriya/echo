#ifdef _WIN32

#include "driver_backend.h"
#include "driver_audio_info.h"
#include "kmplayer_mf_bridge.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MF_MAX_PENDING_EVENTS 64
#define KM_PLAYER_MAX_VOLUME 1000.0

struct driver_deck {
    char deck_id[64];
    kmplayer_mf_player *handle;
    kmplayer_mf_player *audio_handle; /* non-NULL in merged mode */
    driver_deck_update_cb on_update;
    void *on_update_ud;

    driver_mutex_t lock;
    bool closed;
    driver_deck_state_t state;
    char *canonical_uri;
    bool using_cached_file;
    bool audio_ready;
    bool video_ready;
    bool audio_buffering;
    bool video_buffering;

    driver_deck_event_t events[MF_MAX_PENDING_EVENTS];
    size_t event_count;

    driver_fft_analyzer_t *analyzer;
    uint32_t analyzer_poll_ms;

    driver_thread_t poll_thread;
    bool poll_started;
};

static kmplayer_mf_player *master_handle_locked(driver_deck_t *d) {
    return d->audio_handle ? d->audio_handle : d->handle;
}

static void set_str_field(char **slot, const char *val) {
    free(*slot);
    *slot = val ? driver_strdup(val) : NULL;
}

static void push_event_locked(driver_deck_t *d, driver_deck_event_kind_t kind, const char *code, const char *msg) {
    if (d->event_count >= MF_MAX_PENDING_EVENTS) return;
    driver_deck_event_t *e = &d->events[d->event_count++];
    memset(e, 0, sizeof(*e));
    e->kind = kind;
    if (code) snprintf(e->code, sizeof(e->code), "%.*s", (int)(sizeof(e->code) - 1u), code);
    if (msg) snprintf(e->message, sizeof(e->message), "%.*s", (int)(sizeof(e->message) - 1u), msg);
}

static void clone_state_locked(driver_deck_t *d, driver_deck_state_t *out) {
    *out = d->state;
    out->uri = NULL;
    out->error_message = NULL;
    if (!d->closed) {
        int64_t live = kmplayer_mf_player_position_ms(master_handle_locked(d));
        if (live >= 0) out->position_ms = live;
    }
    if (d->using_cached_file && !out->has_buffered_position && out->has_duration) {
        out->has_buffered_position = true;
        out->buffered_position_ms = out->duration_ms;
    }
    const char *uri = d->canonical_uri ? d->canonical_uri : d->state.uri;
    if (uri) out->uri = driver_strdup(uri);
    if (d->state.error_message) out->error_message = driver_strdup(d->state.error_message);
    out->seek_blocked_by_buffering = false;
}

static void emit_update_unlocked(driver_deck_t *d) {
    if (!d->on_update) return;
    driver_deck_state_t snap;
    driver_deck_event_t *evts = NULL;
    size_t evt_count = 0;

    driver_mutex_lock(&d->lock);
    if (d->closed) {
        driver_mutex_unlock(&d->lock);
        return;
    }
    clone_state_locked(d, &snap);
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

static bool mf_load_single(
    kmplayer_mf_player *h,
    const char *uri,
    const driver_headers_t *headers,
    bool play_when_ready
) {
    if (!headers || headers->count == 0) {
        return kmplayer_mf_player_load(h, uri, play_when_ready ? 1 : 0) != 0;
    }
    const char **names = (const char **)malloc(headers->count * sizeof(char *));
    const char **vals = (const char **)malloc(headers->count * sizeof(char *));
    if (!names || !vals) {
        free(names);
        free(vals);
        return false;
    }
    for (size_t i = 0; i < headers->count; ++i) {
        names[i] = headers->items[i].name;
        vals[i] = headers->items[i].value;
    }
    int ok = kmplayer_mf_player_load_with_headers(h, uri, names, vals, (int)headers->count, play_when_ready ? 1 : 0);
    free(names);
    free(vals);
    return ok != 0;
}

static bool is_terminal_or_idle(driver_media_status_t st) {
    return st == DECK_STATUS_IDLE || st == DECK_STATUS_ERROR ||
           st == DECK_STATUS_ENDED || st == DECK_STATUS_RELEASED;
}

static bool refresh_progress_locked(driver_deck_t *d, kmplayer_mf_player *h, bool force) {
    if (!force && d->state.status != DECK_STATUS_READY && d->state.status != DECK_STATUS_OPENING) {
        return false;
    }
    int64_t pos = kmplayer_mf_player_position_ms(h);
    int64_t dur = kmplayer_mf_player_duration_ms(h);
    int64_t buf = kmplayer_mf_player_buffered_end_ms(h);
    bool seekable = kmplayer_mf_player_is_seekable(h) != 0;
    bool live = kmplayer_mf_player_is_live(h) != 0;
    bool changed = (dur >= 0) != d->state.has_duration ||
                   (dur >= 0 && dur != d->state.duration_ms) ||
                   seekable != d->state.seekable ||
                   live != d->state.is_live;
    if (pos >= 0) d->state.position_ms = pos;
    d->state.has_duration = dur >= 0;
    d->state.duration_ms = dur >= 0 ? dur : 0;
    d->state.has_buffered_position = buf >= 0;
    d->state.buffered_position_ms = buf >= 0 ? buf : 0;
    d->state.seekable = seekable;
    d->state.is_live = live;
    return changed;
}

static bool poll_single_events_locked(driver_deck_t *d, kmplayer_mf_player *h) {
    bool changed = false;
    char msg[1024];
    for (int i = 0; i < 16; ++i) {
        msg[0] = '\0';
        int evt = kmplayer_mf_player_poll_event(h, msg, sizeof(msg));
        if (evt == KMPLAYER_MF_EVENT_NONE) break;
        if (evt == KMPLAYER_MF_EVENT_READY) {
            if (is_terminal_or_idle(d->state.status)) continue;
            bool first_load = !d->audio_ready;
            d->audio_ready = true;
            d->state.status = DECK_STATUS_READY;
            d->state.is_buffering = false;
            set_str_field(&d->state.error_message, NULL);
            refresh_progress_locked(d, h, true);
            if (first_load) push_event_locked(d, DECK_EVT_MEDIA_LOADED, NULL, NULL);
            changed = true;
        } else if (evt == KMPLAYER_MF_EVENT_ENDED) {
            if (is_terminal_or_idle(d->state.status)) continue;
            d->state.status = DECK_STATUS_ENDED;
            d->state.play_when_ready = false;
            d->state.is_buffering = false;
            if (d->state.has_duration) d->state.position_ms = d->state.duration_ms;
            push_event_locked(d, DECK_EVT_MEDIA_ENDED, NULL, NULL);
            changed = true;
        } else if (evt == KMPLAYER_MF_EVENT_ERROR) {
            if (d->state.status == DECK_STATUS_IDLE || d->state.status == DECK_STATUS_ERROR ||
                d->state.status == DECK_STATUS_RELEASED) {
                continue;
            }
            const char *txt = msg[0] ? msg : "Media Foundation playback failed";
            d->state.status = DECK_STATUS_ERROR;
            d->state.play_when_ready = false;
            d->state.is_buffering = false;
            set_str_field(&d->state.error_message, txt);
            push_event_locked(d, DECK_EVT_ERROR, "media-foundation", txt);
            changed = true;
        } else if (evt == KMPLAYER_MF_EVENT_BUFFERING_STARTED) {
            if (is_terminal_or_idle(d->state.status)) continue;
            d->state.is_buffering = true;
            changed = true;
        } else if (evt == KMPLAYER_MF_EVENT_BUFFERING_ENDED) {
            if (is_terminal_or_idle(d->state.status)) continue;
            d->state.is_buffering = false;
            refresh_progress_locked(d, h, true);
            changed = true;
        }
    }
    return changed;
}

static void mf_poll_loop(void *arg) {
    driver_deck_t *d = (driver_deck_t *)arg;
    float pcm_buf[8192];
    int tick = 0;

    for (;;) {
        bool changed = false;
        uint32_t delay_ms = 100u;

        driver_mutex_lock(&d->lock);
        if (d->closed) {
            driver_mutex_unlock(&d->lock);
            break;
        }
        kmplayer_mf_player *master = master_handle_locked(d);
        if (poll_single_events_locked(d, master)) changed = true;

        if (d->analyzer) {
            delay_ms = d->analyzer_poll_ms;
            int rate = 0;
            int count = kmplayer_mf_player_copy_audio_samples(master, pcm_buf, 8192, &rate);
            if (count > 0 && rate > 0) {
                driver_fft_offer(d->analyzer, pcm_buf, count, rate, false, 0, 0);
            }
        }

        int cadence = (int)(100u / delay_ms);
        if (cadence < 1) cadence = 1;
        if (!d->analyzer || (tick++ % cadence) == 0) {
            if (refresh_progress_locked(d, master, false)) changed = true;
        }
        driver_mutex_unlock(&d->lock);

        if (changed) emit_update_unlocked(d);
        driver_sleep_ms(delay_ms);
    }
}

const char *driver_backend_name(void) { return "MediaFoundation"; }

driver_deck_t *driver_backend_create_deck(
    const char *deck_id,
    const driver_create_deck_cfg_t *cfg,
    driver_deck_update_cb on_update,
    void *on_update_ud,
    driver_capabilities_t *out_caps,
    char *err_buf,
    size_t err_cap
) {
    char mf_err[1024] = {0};
    kmplayer_mf_player *h = kmplayer_mf_player_create(1, mf_err, sizeof(mf_err));
    if (!h) {
        snprintf(err_buf, err_cap, "%s", mf_err[0] ? mf_err : "Unable to create IMFMediaEngine");
        return NULL;
    }
    bool hls = kmplayer_mf_player_has_hls(h) != 0;
    if (cfg->require_hls && !hls) {
        kmplayer_mf_player_destroy(h);
        snprintf(err_buf, err_cap, "Media Foundation HLS support is unavailable");
        return NULL;
    }

    driver_deck_t *d = (driver_deck_t *)calloc(1, sizeof(*d));
    if (!d) {
        kmplayer_mf_player_destroy(h);
        snprintf(err_buf, err_cap, "Out of memory");
        return NULL;
    }
    snprintf(d->deck_id, sizeof(d->deck_id), "%s", deck_id);
    d->handle = h;
    d->on_update = on_update;
    d->on_update_ud = on_update_ud;
    d->state.status = DECK_STATUS_IDLE;
    d->state.volume = 100.0;
    d->state.speed = 1.0;
    d->analyzer_poll_ms = 16u;
    driver_mutex_init(&d->lock);

    d->poll_started = driver_thread_create(&d->poll_thread, mf_poll_loop, d);
    if (!d->poll_started) {
        driver_mutex_destroy(&d->lock);
        kmplayer_mf_player_destroy(h);
        free(d);
        snprintf(err_buf, err_cap, "Failed to start Media Foundation poll thread");
        return NULL;
    }

    if (out_caps) {
        out_caps->audio = true;
        out_caps->video = false;
        out_caps->hls = hls;
        out_caps->dash = false;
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
    driver_fft_analyzer_t *a = d->analyzer;
    d->analyzer = NULL;
    driver_mutex_unlock(&d->lock);

    if (d->poll_started) driver_thread_join(d->poll_thread);
    if (a) driver_fft_destroy(a);
    if (d->audio_handle) kmplayer_mf_player_destroy(d->audio_handle);
    if (d->handle) kmplayer_mf_player_destroy(d->handle);
    driver_deck_state_free(&d->state);
    free(d->canonical_uri);
    driver_mutex_destroy(&d->lock);
    free(d);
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
    const driver_source_t *target = strcmp(source->kind, "merged") == 0 ? source->audio : source;
    if (!target || !target->uri) {
        snprintf(err_buf, err_cap, "Source missing uri");
        return false;
    }

    char mf_err[512] = {0};
    kmplayer_mf_player *next_h = kmplayer_mf_player_create(1, mf_err, sizeof(mf_err));
    if (!next_h) {
        snprintf(err_buf, err_cap, "%s", mf_err[0] ? mf_err : "Unable to create IMFMediaEngine");
        return false;
    }

    driver_mutex_lock(&d->lock);
    double prev_vol = d->state.volume;
    bool prev_muted = d->state.muted;
    double prev_speed = d->state.speed;
    bool has_analyzer = d->analyzer != NULL;
    driver_mutex_unlock(&d->lock);

    kmplayer_mf_player_set_volume(next_h, prev_vol / 100.0);
    kmplayer_mf_player_set_muted(next_h, prev_muted ? 1 : 0);
    kmplayer_mf_player_set_speed(next_h, prev_speed);
    if (has_analyzer) kmplayer_mf_player_set_audio_analysis(next_h, 1);

    char *loaded_uri = NULL;
    bool used_cache = false;
    bool ok = false;
    if (strcmp(target->kind, "local") == 0) {
        loaded_uri = driver_local_path_to_file_uri(target->uri);
        if (loaded_uri) ok = mf_load_single(next_h, loaded_uri, NULL, play_when_ready);
        used_cache = canonical_uri != NULL &&
                     (driver_strncasecmp(canonical_uri, "http://", 7) == 0 ||
                      driver_strncasecmp(canonical_uri, "https://", 8) == 0);
    } else {
        loaded_uri = driver_strdup(target->uri);
        if (loaded_uri) {
            ok = mf_load_single(next_h, loaded_uri, &target->headers, play_when_ready);
        }
    }

    if (!ok) {
        kmplayer_mf_player_destroy(next_h);
        free(loaded_uri);
        snprintf(err_buf, err_cap, "Media Foundation rejected the media source");
        return false;
    }

    driver_mutex_lock(&d->lock);
    kmplayer_mf_player *old_h = d->handle;
    kmplayer_mf_player *old_a = d->audio_handle;
    d->handle = next_h;
    d->audio_handle = NULL;
    d->audio_ready = false;
    if (d->analyzer) driver_fft_reset(d->analyzer);
    driver_deck_state_free(&d->state);
    d->state.status = DECK_STATUS_OPENING;
    d->state.play_when_ready = play_when_ready;
    d->state.is_buffering = true;
    d->state.volume = prev_vol;
    d->state.muted = prev_muted;
    d->state.speed = prev_speed;
    set_str_field(&d->state.uri, canonical_uri ? canonical_uri : loaded_uri);
    set_str_field(&d->canonical_uri, canonical_uri);
    d->using_cached_file = used_cache;
    driver_mutex_unlock(&d->lock);

    if (old_a) kmplayer_mf_player_destroy(old_a);
    if (old_h) kmplayer_mf_player_destroy(old_h);
    free(loaded_uri);
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_play(driver_deck_t *d, char *err_buf, size_t err_cap) {
    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_play(master_handle_locked(d)) != 0;
    if (ok) {
        if (d->state.status == DECK_STATUS_ENDED) d->state.status = DECK_STATUS_READY;
        d->state.play_when_ready = true;
    }
    driver_mutex_unlock(&d->lock);
    if (!ok) { snprintf(err_buf, err_cap, "Media Foundation play failed"); return false; }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_pause(driver_deck_t *d, char *err_buf, size_t err_cap) {
    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_pause(master_handle_locked(d)) != 0;
    if (ok) {
        d->state.play_when_ready = false;
        d->state.is_buffering = false;
    }
    driver_mutex_unlock(&d->lock);
    if (!ok) { snprintf(err_buf, err_cap, "Media Foundation pause failed"); return false; }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_stop(driver_deck_t *d, char *err_buf, size_t err_cap) {
    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_stop(master_handle_locked(d)) != 0;
    if (ok) {
        d->audio_ready = false;
        d->state.status = DECK_STATUS_IDLE;
        d->state.play_when_ready = false;
        d->state.is_buffering = false;
        d->state.position_ms = 0;
        set_str_field(&d->canonical_uri, NULL);
        d->using_cached_file = false;
        if (d->analyzer) driver_fft_reset(d->analyzer);
    }
    driver_mutex_unlock(&d->lock);
    if (!ok) { snprintf(err_buf, err_cap, "Media Foundation stop failed"); return false; }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_seek(driver_deck_t *d, int64_t pos_ms, char *err_buf, size_t err_cap) {
    if (pos_ms < 0) pos_ms = 0;
    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_seek_ms(master_handle_locked(d), pos_ms) != 0;
    if (ok) {
        if (d->state.status == DECK_STATUS_ENDED) d->state.status = DECK_STATUS_READY;
        d->state.position_ms = pos_ms;
        if (d->analyzer) driver_fft_reset(d->analyzer);
    }
    driver_mutex_unlock(&d->lock);
    if (!ok) { snprintf(err_buf, err_cap, "Media Foundation seek failed"); return false; }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_volume(driver_deck_t *d, double volume, char *err_buf, size_t err_cap) {
    if (!isfinite(volume) || volume < 0.0 || volume > KM_PLAYER_MAX_VOLUME) {
        snprintf(err_buf, err_cap, "volume must be between 0 and 1000");
        return false;
    }
    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_set_volume(master_handle_locked(d), volume / 100.0) != 0;
    if (ok) d->state.volume = volume;
    driver_mutex_unlock(&d->lock);
    if (!ok) { snprintf(err_buf, err_cap, "Media Foundation volume failed"); return false; }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_muted(driver_deck_t *d, bool muted, char *err_buf, size_t err_cap) {
    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_set_muted(master_handle_locked(d), muted ? 1 : 0) != 0;
    if (ok) d->state.muted = muted;
    driver_mutex_unlock(&d->lock);
    if (!ok) { snprintf(err_buf, err_cap, "Media Foundation mute failed"); return false; }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_speed(driver_deck_t *d, double speed, char *err_buf, size_t err_cap) {
    if (!isfinite(speed) || speed <= 0.0) {
        snprintf(err_buf, err_cap, "speed must be a positive finite value");
        return false;
    }
    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_set_speed(master_handle_locked(d), speed) != 0;
    if (ok) d->state.speed = speed;
    driver_mutex_unlock(&d->lock);
    if (!ok) { snprintf(err_buf, err_cap, "Media Foundation speed failed"); return false; }
    emit_update_unlocked(d);
    return true;
}

bool driver_backend_set_audio_output(driver_deck_t *d, const char *device_id, char *err_buf, size_t err_cap) {
    (void)d; (void)device_id;
    snprintf(err_buf, err_cap, "This player cannot route audio to a specific output.");
    return false;
}

bool driver_backend_set_video_enabled(driver_deck_t *d, bool enabled) {
    (void)d; (void)enabled;
    return false;
}

bool driver_backend_render_bgra(driver_deck_t *d, void *pixels, int width, int height, int stride, int scale_mode) {
    (void)d; (void)pixels; (void)width; (void)height; (void)stride; (void)scale_mode;
    return false;
}

bool driver_backend_set_analyzer(driver_deck_t *d, bool active, int fft_size, int update_rate_hz, float smoothing) {
    if (!d) return false;
    driver_mutex_lock(&d->lock);
    driver_fft_analyzer_t *old = d->analyzer;
    d->analyzer = NULL;
    kmplayer_mf_player_set_audio_analysis(master_handle_locked(d), 0);
    driver_mutex_unlock(&d->lock);
    if (old) driver_fft_destroy(old);

    if (!active) return true;
    driver_fft_analyzer_t *created = driver_fft_create(fft_size, update_rate_hz, smoothing, NULL, NULL);
    if (!created) return false;

    driver_mutex_lock(&d->lock);
    bool ok = kmplayer_mf_player_set_audio_analysis(master_handle_locked(d), 1) != 0;
    if (ok) {
        d->analyzer = created;
        uint32_t ms = (uint32_t)(1000 / (update_rate_hz > 0 ? update_rate_hz : 20));
        if (ms < 4u) ms = 4u;
        if (ms > 16u) ms = 16u;
        d->analyzer_poll_ms = ms;
    }
    driver_mutex_unlock(&d->lock);
    if (!ok) {
        driver_fft_destroy(created);
        return false;
    }
    return true;
}

bool driver_backend_poll_analyzer(driver_deck_t *d, driver_audio_frame_t *out_frame) {
    if (!d) return false;
    driver_mutex_lock(&d->lock);
    driver_fft_analyzer_t *a = d->analyzer;
    bool ok = a ? driver_fft_poll_latest(a, out_frame) : false;
    driver_mutex_unlock(&d->lock);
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
    driver_mutex_lock(&d->lock);
    clone_state_locked(d, out_state);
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
