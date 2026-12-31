#include "driver_backend.h"
#include "driver_cbor.h"
#include "driver_platform.h"
#include "driver_shm.h"

#include <ctype.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct deck_entry {
    char id[64];
    driver_deck_t *deck;
    struct deck_entry *next;
} deck_entry_t;

typedef struct {
    driver_sock_t sock;
    driver_mutex_t write_lock;
    driver_mutex_t decks_lock;
    deck_entry_t *decks;
    uint64_t next_deck_id;
    driver_shm_ctrl_t *shm_ctrl;
    bool shutting_down;

    int parent_pid;
    driver_mutex_t watchdog_lock;
    driver_cond_t watchdog_cond;
    bool watchdog_stop;
    driver_thread_t watchdog_thread;
    bool watchdog_started;
} driver_app_t;

/* ---------- CBOR encoders for DTOs ---------- */

static void encode_audio_info(cbor_buf_t *b, const driver_audio_info_t *ai) {
    cbor_write_map_begin(b);
    if (ai->bitrate_bps > 0) cbor_kv_i64(b, "bitrateBps", ai->bitrate_bps);
    if (ai->bitrate_estimated) cbor_kv_bool(b, "bitrateEstimated", true);
    if (ai->sample_rate_hz > 0) cbor_kv_i64(b, "sampleRateHz", ai->sample_rate_hz);
    if (ai->bit_depth > 0) cbor_kv_i64(b, "bitDepth", ai->bit_depth);
    if (ai->channel_count > 0) cbor_kv_i64(b, "channelCount", ai->channel_count);
    if (ai->codec[0]) cbor_kv_text(b, "codec", ai->codec);
    if (ai->mime_type[0]) cbor_kv_text(b, "mimeType", ai->mime_type);
    cbor_write_break(b);
}

static void encode_deck_state(cbor_buf_t *b, const driver_deck_state_t *st) {
    cbor_write_map_begin(b);
    cbor_kv_text(b, "status", driver_media_status_str(st->status));
    cbor_kv_bool(b, "playWhenReady", st->play_when_ready);
    cbor_kv_bool(b, "isBuffering", st->is_buffering);
    cbor_kv_i64(b, "positionMs", st->position_ms);
    if (st->has_buffered_position) cbor_kv_i64(b, "bufferedPositionMs", st->buffered_position_ms);
    if (st->has_duration) cbor_kv_i64(b, "durationMs", st->duration_ms);
    cbor_kv_f64(b, "volume", st->volume);
    cbor_kv_bool(b, "muted", st->muted);
    cbor_kv_f64(b, "speed", st->speed);
    cbor_kv_bool(b, "seekable", st->seekable);
    if (st->uri) cbor_kv_text(b, "uri", st->uri);
    cbor_kv_bool(b, "isLive", st->is_live);
    if (st->error_message) cbor_kv_text(b, "errorMessage", st->error_message);
    cbor_kv_bool(b, "seekBlockedByBuffering", st->seek_blocked_by_buffering);
    if (st->audio_info.has_info) {
        cbor_write_text(b, "audioInfo");
        encode_audio_info(b, &st->audio_info);
    }
    if (st->has_estimated_bandwidth) {
        cbor_kv_i64(b, "estimatedBandwidthBps", st->estimated_bandwidth_bps);
    }
    cbor_write_break(b);
}

static void encode_deck_events(cbor_buf_t *b, const driver_deck_event_t *evts, size_t count) {
    cbor_write_array(b, count);
    for (size_t i = 0; i < count; ++i) {
        cbor_write_array(b, 2);
        if (evts[i].kind == DECK_EVT_MEDIA_LOADED) {
            cbor_write_text(b, "dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.MediaLoaded");
            cbor_write_map(b, 0);
        } else if (evts[i].kind == DECK_EVT_MEDIA_ENDED) {
            cbor_write_text(b, "dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.MediaEnded");
            cbor_write_map(b, 0);
        } else {
            cbor_write_text(b, "dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.Error");
            cbor_write_map(b, 2);
            cbor_kv_text(b, "code", evts[i].code[0] ? evts[i].code : "driver-error");
            cbor_kv_text(b, "message", evts[i].message);
        }
    }
}

static void encode_bool_reply(cbor_buf_t *b, bool ok) {
    cbor_write_map(b, 1);
    cbor_kv_bool(b, "ok", ok);
}

static bool send_rpc_frame(driver_app_t *app, const uint8_t *data, size_t len) {
    driver_mutex_lock(&app->write_lock);
    bool ok = !app->shutting_down && app->sock != DRIVER_INVALID_SOCK &&
              driver_sock_write_frame(app->sock, data, len);
    driver_mutex_unlock(&app->write_lock);
    return ok;
}

static void send_rpc_reply(
    driver_app_t *app,
    int64_t id,
    bool ok,
    const uint8_t *result,
    size_t result_len,
    const char *error_msg,
    const char *code,
    const char *event_name
) {
    cbor_buf_t frame;
    cbor_buf_init(&frame);
    cbor_write_map_begin(&frame);
    cbor_kv_i64(&frame, "id", id);
    cbor_kv_bool(&frame, "ok", ok);
    if (result && result_len > 0) cbor_kv_bytes(&frame, "result", result, result_len);
    if (error_msg && error_msg[0]) cbor_kv_text(&frame, "error", error_msg);
    if (code && code[0]) cbor_kv_text(&frame, "code", code);
    if (event_name && event_name[0]) cbor_kv_text(&frame, "event", event_name);
    cbor_write_break(&frame);
    if (!frame.error) send_rpc_frame(app, frame.data, frame.len);
    cbor_buf_free(&frame);
}

static void on_deck_push_update(
    const char *deck_id,
    const driver_deck_state_t *state,
    const driver_deck_event_t *events,
    size_t event_count,
    void *ud
) {
    driver_app_t *app = (driver_app_t *)ud;
    if (!app || app->shutting_down) return;

    cbor_buf_t push;
    cbor_buf_init(&push);
    cbor_write_map_begin(&push);
    cbor_kv_text(&push, "deckId", deck_id);
    cbor_write_text(&push, "state");
    encode_deck_state(&push, state);
    if (event_count > 0) {
        cbor_write_text(&push, "events");
        encode_deck_events(&push, events, event_count);
    }
    cbor_write_break(&push);
    if (!push.error) {
        send_rpc_reply(app, 0, true, push.data, push.len, NULL, NULL, "__player.deckUpdate");
    }
    cbor_buf_free(&push);
}

/* ---------- CBOR decoders for request payloads ---------- */

static bool decode_headers_map(cbor_reader_t *r, driver_headers_t *out) {
    if (cbor_peek_null(r)) return cbor_read_null(r);
    cbor_container_t m;
    if (!cbor_enter_map(r, &m)) return false;
    while (cbor_next_item(r, &m)) {
        char *k = NULL, *v = NULL;
        if (!cbor_read_text_dup(r, false, &k) || !cbor_read_text_dup(r, true, &v)) {
            free(k);
            free(v);
            return false;
        }
        if (k && v) driver_headers_add(out, k, v);
        free(k);
        free(v);
    }
    return true;
}

static bool decode_drm_dto(cbor_reader_t *r, driver_source_t *src) {
    if (cbor_peek_null(r)) return cbor_read_null(r);
    cbor_container_t m;
    if (!cbor_enter_map(r, &m)) return false;
    src->has_drm = true;
    char key[64];
    while (cbor_next_item(r, &m)) {
        if (!cbor_read_key(r, key, sizeof(key))) return false;
        if (strcmp(key, "scheme") == 0) {
            free(src->drm_scheme);
            if (!cbor_read_text_dup(r, true, &src->drm_scheme)) return false;
        } else if (!cbor_skip_value(r)) {
            return false;
        }
    }
    return true;
}

static bool decode_source_dto(cbor_reader_t *r, driver_source_t *src, int depth) {
    memset(src, 0, sizeof(*src));
    if (depth > 8) return false;
    cbor_container_t m;
    if (!cbor_enter_map(r, &m)) return false;
    char key[64];
    while (cbor_next_item(r, &m)) {
        if (!cbor_read_key(r, key, sizeof(key))) return false;
        if (strcmp(key, "kind") == 0) {
            free(src->kind);
            if (!cbor_read_text_dup(r, false, &src->kind)) return false;
        } else if (strcmp(key, "uri") == 0) {
            free(src->uri);
            if (!cbor_read_text_dup(r, true, &src->uri)) return false;
        } else if (strcmp(key, "headers") == 0) {
            if (!decode_headers_map(r, &src->headers)) return false;
        } else if (strcmp(key, "method") == 0) {
            free(src->method);
            if (!cbor_read_text_dup(r, true, &src->method)) return false;
        } else if (strcmp(key, "mimeType") == 0) {
            free(src->mime_type);
            if (!cbor_read_text_dup(r, true, &src->mime_type)) return false;
        } else if (strcmp(key, "format") == 0) {
            free(src->format);
            if (!cbor_read_text_dup(r, true, &src->format)) return false;
        } else if (strcmp(key, "drm") == 0) {
            if (!decode_drm_dto(r, src)) return false;
        } else if (strcmp(key, "audio") == 0) {
            if (cbor_peek_null(r)) {
                cbor_read_null(r);
            } else {
                src->audio = (driver_source_t *)calloc(1, sizeof(driver_source_t));
                if (!src->audio || !decode_source_dto(r, src->audio, depth + 1)) return false;
            }
        } else if (strcmp(key, "video") == 0) {
            if (cbor_peek_null(r)) {
                cbor_read_null(r);
            } else {
                src->video = (driver_source_t *)calloc(1, sizeof(driver_source_t));
                if (!src->video || !decode_source_dto(r, src->video, depth + 1)) return false;
            }
        } else if (!cbor_skip_value(r)) {
            return false;
        }
    }
    return src->kind != NULL;
}

static bool decode_deck_id_arg(const uint8_t *payload, size_t len, char **out_id) {
    *out_id = NULL;
    if (cbor_is_empty_or_null(payload, len)) return false;
    cbor_reader_t r;
    cbor_reader_init(&r, payload, len);
    cbor_container_t m;
    if (!cbor_enter_map(&r, &m)) return false;
    char key[64];
    while (cbor_next_item(&r, &m)) {
        if (!cbor_read_key(&r, key, sizeof(key))) return false;
        if (strcmp(key, "deckId") == 0) {
            free(*out_id);
            if (!cbor_read_text_dup(&r, false, out_id)) return false;
        } else if (!cbor_skip_value(&r)) {
            return false;
        }
    }
    return *out_id != NULL;
}

/* ---------- Deck lookup & validation helpers ---------- */

static driver_deck_t *find_deck(driver_app_t *app, const char *deck_id, char *err, size_t err_cap) {
    driver_mutex_lock(&app->decks_lock);
    for (deck_entry_t *e = app->decks; e; e = e->next) {
        if (strcmp(e->id, deck_id) == 0) {
            driver_deck_t *d = e->deck;
            driver_mutex_unlock(&app->decks_lock);
            return d;
        }
    }
    driver_mutex_unlock(&app->decks_lock);
    snprintf(err, err_cap, "Unknown KMPlayer driver deck '%s'", deck_id);
    return NULL;
}

static int active_deck_count(driver_app_t *app) {
    int count = 0;
    driver_mutex_lock(&app->decks_lock);
    for (deck_entry_t *e = app->decks; e; e = e->next) count++;
    driver_mutex_unlock(&app->decks_lock);
    return count;
}

static const char *source_first_drm(const driver_source_t *s) {
    if (!s) return NULL;
    if (s->has_drm) return s->drm_scheme ? s->drm_scheme : "unknown";
    const char *a = source_first_drm(s->audio);
    return a ? a : source_first_drm(s->video);
}

static const char *source_first_non_get_method(const driver_source_t *s) {
    if (!s) return NULL;
    if (s->method && s->method[0] && driver_strcasecmp(s->method, "GET") != 0) {
        return s->method;
    }
    const char *a = source_first_non_get_method(s->audio);
    return a ? a : source_first_non_get_method(s->video);
}

/* ---------- SHM callbacks ---------- */

static bool shm_render_cb(void *ctx, void *pixels, int w, int h, int stride, int scale) {
    return driver_backend_render_bgra((driver_deck_t *)ctx, pixels, w, h, stride, scale);
}

static void shm_enable_cb(void *ctx, bool enabled) {
    driver_backend_set_video_enabled((driver_deck_t *)ctx, enabled);
}

/* ---------- RPC handlers ---------- */

static bool handle_info(driver_app_t *app, cbor_buf_t *out) {
    cbor_write_map(out, 5);
    cbor_kv_text(out, "backend", driver_backend_name());
    cbor_kv_text(out, "platform", driver_platform_name());
    cbor_kv_bool(out, "supportsAudioOffload", false);
    cbor_kv_bool(out, "supportsVideoShm", driver_shm_is_supported());
    cbor_kv_i64(out, "activeDecks", active_deck_count(app));
    return !out->error;
}

static bool handle_unsupported_cache(cbor_buf_t *out) {
    cbor_write_map(out, 1);
    cbor_kv_bool(out, "supported", false);
    return !out->error;
}

static bool handle_create_deck(driver_app_t *app, const uint8_t *payload, size_t len, cbor_buf_t *out, char *err, size_t err_cap) {
    driver_create_deck_cfg_t cfg = { false, -1 };

    if (!cbor_is_empty_or_null(payload, len)) {
        cbor_reader_t r;
        cbor_reader_init(&r, payload, len);
        cbor_container_t m;
        if (cbor_enter_map(&r, &m)) {
            char key[64];
            while (cbor_next_item(&r, &m)) {
                if (!cbor_read_key(&r, key, sizeof(key))) break;
                bool bv = false;
                if (strcmp(key, "requireHls") == 0 && cbor_read_bool(&r, &bv)) {
                    cfg.require_hls = bv;
                } else if (strcmp(key, "audioOnly") == 0) {
                    if (cbor_peek_null(&r)) { cbor_read_null(&r); cfg.audio_only = -1; }
                    else if (cbor_read_bool(&r, &bv)) cfg.audio_only = bv ? 1 : 0;
                } else if (!cbor_skip_value(&r)) {
                    break;
                }
            }
        }
    }

    char deck_id[64];
    driver_mutex_lock(&app->decks_lock);
    uint64_t num = ++app->next_deck_id;
    driver_mutex_unlock(&app->decks_lock);
    snprintf(deck_id, sizeof(deck_id), "kmp-deck-%llu", (unsigned long long)num);

    driver_capabilities_t caps = {0};
    driver_deck_t *deck = driver_backend_create_deck(
        deck_id, &cfg, on_deck_push_update, app, &caps, err, err_cap
    );
    if (!deck) return false;

    deck_entry_t *ent = (deck_entry_t *)calloc(1, sizeof(*ent));
    if (!ent) {
        driver_backend_destroy_deck(deck);
        snprintf(err, err_cap, "Out of memory");
        return false;
    }
    snprintf(ent->id, sizeof(ent->id), "%s", deck_id);
    ent->deck = deck;

    driver_mutex_lock(&app->decks_lock);
    ent->next = app->decks;
    app->decks = ent;
    driver_mutex_unlock(&app->decks_lock);

    cbor_write_map(out, 2);
    cbor_kv_text(out, "deckId", deck_id);
    cbor_write_text(out, "capabilities");
    cbor_write_map(out, 8);
    cbor_kv_bool(out, "audio", caps.audio);
    cbor_kv_bool(out, "video", caps.video && driver_shm_is_supported());
    cbor_kv_bool(out, "hls", caps.hls);
    cbor_kv_bool(out, "dash", caps.dash);
    cbor_kv_bool(out, "rawByteStream", caps.raw_byte_stream);
    cbor_kv_bool(out, "customHeaders", caps.custom_headers);
    cbor_kv_f64(out, "maxVolume", caps.max_volume);
    cbor_kv_bool(out, "prefersLargeAnalyzerFft", caps.prefers_large_analyzer_fft);
    return !out->error;
}

static bool handle_load(driver_app_t *app, const uint8_t *payload, size_t len, cbor_buf_t *out, char *err, size_t err_cap) {
    if (cbor_is_empty_or_null(payload, len)) {
        snprintf(err, err_cap, "Missing payload for load");
        return false;
    }
    cbor_reader_t r;
    cbor_reader_init(&r, payload, len);
    cbor_container_t m;
    if (!cbor_enter_map(&r, &m)) {
        snprintf(err, err_cap, "Invalid CBOR payload for load");
        return false;
    }
    char *deck_id = NULL, *uri_override = NULL;
    driver_source_t source;
    memset(&source, 0, sizeof(source));
    bool has_source = false;
    bool play_when_ready = false;
    char key[64];
    bool parse_ok = true;

    while (parse_ok && cbor_next_item(&r, &m)) {
        if (!cbor_read_key(&r, key, sizeof(key))) { parse_ok = false; break; }
        if (strcmp(key, "deckId") == 0) {
            free(deck_id);
            parse_ok = cbor_read_text_dup(&r, false, &deck_id);
        } else if (strcmp(key, "source") == 0) {
            driver_source_free(&source);
            parse_ok = decode_source_dto(&r, &source, 0);
            has_source = parse_ok;
        } else if (strcmp(key, "playWhenReady") == 0) {
            parse_ok = cbor_read_bool(&r, &play_when_ready);
        } else if (strcmp(key, "uriOverride") == 0) {
            free(uri_override);
            parse_ok = cbor_read_text_dup(&r, true, &uri_override);
        } else {
            parse_ok = cbor_skip_value(&r);
        }
    }

    if (!parse_ok || !deck_id || !has_source) {
        free(deck_id);
        free(uri_override);
        driver_source_free(&source);
        snprintf(err, err_cap, "Malformed load arguments");
        return false;
    }

    driver_deck_t *deck = find_deck(app, deck_id, err, err_cap);
    if (!deck) {
        free(deck_id);
        free(uri_override);
        driver_source_free(&source);
        return false;
    }

    const char *drm_scheme = source_first_drm(&source);
    if (drm_scheme) {
        snprintf(err, err_cap, "DRM (%s) playback is not supported on %s", drm_scheme, driver_platform_name());
        free(deck_id);
        free(uri_override);
        driver_source_free(&source);
        return false;
    }

    const char *non_get = source_first_non_get_method(&source);
    if (non_get) {
        snprintf(err, err_cap, "HTTP method '%s' requires host HTTP proxy on %s", non_get, driver_platform_name());
        free(deck_id);
        free(uri_override);
        driver_source_free(&source);
        return false;
    }

    const char *canonical = uri_override ? uri_override :
        (source.uri ? source.uri : (strcmp(source.kind, "merged") == 0 ? "kmplayer-merged://stream" : NULL));
    bool ok = driver_backend_load(deck, &source, play_when_ready, canonical, err, err_cap);

    free(deck_id);
    free(uri_override);
    driver_source_free(&source);
    if (!ok) return false;
    encode_bool_reply(out, true);
    return !out->error;
}

static bool handle_close_deck(driver_app_t *app, const uint8_t *payload, size_t len, cbor_buf_t *out, char *err, size_t err_cap) {
    char *deck_id = NULL;
    if (!decode_deck_id_arg(payload, len, &deck_id)) {
        snprintf(err, err_cap, "Missing deckId");
        return false;
    }
    driver_shm_detach(app->shm_ctrl, deck_id);

    deck_entry_t *removed = NULL;
    int remaining = 0;
    driver_mutex_lock(&app->decks_lock);
    deck_entry_t **pp = &app->decks;
    while (*pp) {
        if (strcmp((*pp)->id, deck_id) == 0) {
            removed = *pp;
            *pp = removed->next;
            continue;
        }
        remaining++;
        pp = &(*pp)->next;
    }
    driver_mutex_unlock(&app->decks_lock);
    free(deck_id);

    if (removed) {
        driver_backend_destroy_deck(removed->deck);
        free(removed);
    }
    if (remaining == 0) driver_trim_heap();
    encode_bool_reply(out, true);
    return !out->error;
}

static bool handle_poll_state(driver_app_t *app, const uint8_t *payload, size_t len, cbor_buf_t *out, char *err, size_t err_cap) {
    char *deck_id = NULL;
    if (!decode_deck_id_arg(payload, len, &deck_id)) {
        snprintf(err, err_cap, "Missing deckId");
        return false;
    }
    driver_deck_t *deck = find_deck(app, deck_id, err, err_cap);
    free(deck_id);
    if (!deck) return false;

    driver_deck_state_t st;
    driver_deck_event_t *evts = NULL;
    size_t evt_count = 0;
    driver_backend_snapshot(deck, &st, &evts, &evt_count);

    cbor_write_map_begin(out);
    cbor_write_text(out, "state");
    encode_deck_state(out, &st);
    if (evt_count > 0) {
        cbor_write_text(out, "events");
        encode_deck_events(out, evts, evt_count);
    }
    cbor_write_break(out);

    driver_deck_state_free(&st);
    free(evts);
    return !out->error;
}

static bool handle_attach_shm(driver_app_t *app, const uint8_t *payload, size_t len, cbor_buf_t *out, char *err, size_t err_cap) {
    cbor_reader_t r;
    cbor_reader_init(&r, payload, len);
    cbor_container_t m;
    if (cbor_is_empty_or_null(payload, len) || !cbor_enter_map(&r, &m)) {
        snprintf(err, err_cap, "Malformed attachVideoShm payload");
        return false;
    }
    char *deck_id = NULL, *scale = NULL;
    int64_t max_w = 1280, max_h = 720;
    char key[64];
    while (cbor_next_item(&r, &m)) {
        if (!cbor_read_key(&r, key, sizeof(key))) break;
        if (strcmp(key, "deckId") == 0) { free(deck_id); cbor_read_text_dup(&r, false, &deck_id); }
        else if (strcmp(key, "maxWidth") == 0) cbor_read_i64(&r, &max_w);
        else if (strcmp(key, "maxHeight") == 0) cbor_read_i64(&r, &max_h);
        else if (strcmp(key, "scale") == 0) { free(scale); cbor_read_text_dup(&r, true, &scale); }
        else cbor_skip_value(&r);
    }
    if (!deck_id) { free(scale); snprintf(err, err_cap, "Missing deckId"); return false; }
    driver_deck_t *deck = find_deck(app, deck_id, err, err_cap);
    if (!deck) { free(deck_id); free(scale); return false; }

    char shm_name[128] = {0};
    int size_bytes = 0;
    bool attached = app->shm_ctrl && driver_shm_attach(
        app->shm_ctrl, deck_id, deck, shm_render_cb, shm_enable_cb,
        (int)max_w, (int)max_h, scale ? scale : "fit",
        shm_name, sizeof(shm_name), &size_bytes
    );
    free(deck_id);
    free(scale);
    if (!attached) {
        cbor_write_null(out);
        return !out->error;
    }
    cbor_write_map(out, 2);
    cbor_kv_text(out, "shmName", shm_name);
    cbor_kv_i64(out, "sizeBytes", size_bytes);
    return !out->error;
}

static bool handle_set_analyzer(driver_app_t *app, const uint8_t *payload, size_t len, cbor_buf_t *out, char *err, size_t err_cap) {
    cbor_reader_t r;
    cbor_reader_init(&r, payload, len);
    cbor_container_t m;
    if (cbor_is_empty_or_null(payload, len) || !cbor_enter_map(&r, &m)) {
        snprintf(err, err_cap, "Malformed setAudioAnalyzer payload");
        return false;
    }
    char *deck_id = NULL;
    bool active = false;
    int64_t fft_size = 1024, update_rate = 20;
    float smoothing = 0.0f;
    char key[64];
    while (cbor_next_item(&r, &m)) {
        if (!cbor_read_key(&r, key, sizeof(key))) break;
        if (strcmp(key, "deckId") == 0) { free(deck_id); cbor_read_text_dup(&r, false, &deck_id); }
        else if (strcmp(key, "active") == 0) cbor_read_bool(&r, &active);
        else if (strcmp(key, "fftSize") == 0) cbor_read_i64(&r, &fft_size);
        else if (strcmp(key, "updateRateHz") == 0) cbor_read_i64(&r, &update_rate);
        else if (strcmp(key, "smoothing") == 0) cbor_read_f32(&r, &smoothing);
        else cbor_skip_value(&r);
    }
    if (!deck_id) { snprintf(err, err_cap, "Missing deckId"); return false; }
    driver_deck_t *deck = find_deck(app, deck_id, err, err_cap);
    free(deck_id);
    if (!deck) return false;
    bool ok = driver_backend_set_analyzer(deck, active, (int)fft_size, (int)update_rate, smoothing);
    encode_bool_reply(out, ok);
    return !out->error;
}

static bool handle_poll_analyzer(driver_app_t *app, const uint8_t *payload, size_t len, cbor_buf_t *out, char *err, size_t err_cap) {
    char *deck_id = NULL;
    if (!decode_deck_id_arg(payload, len, &deck_id)) {
        snprintf(err, err_cap, "Missing deckId");
        return false;
    }
    driver_deck_t *deck = find_deck(app, deck_id, err, err_cap);
    free(deck_id);
    if (!deck) return false;

    driver_audio_frame_t frame;
    if (!driver_backend_poll_analyzer(deck, &frame)) {
        cbor_write_null(out);
        return !out->error;
    }
    cbor_write_map(out, 5);
    cbor_kv_i64(out, "sampleRateHz", frame.sample_rate_hz);
    cbor_kv_i64(out, "fftSize", frame.fft_size);
    cbor_kv_f32(out, "frequencyResolutionHz", frame.frequency_resolution_hz);
    cbor_write_text(out, "magnitudesDb");
    cbor_write_array(out, (size_t)frame.bin_count);
    for (int i = 0; i < frame.bin_count; ++i) {
        cbor_write_f32(out, frame.magnitudes_db[i]);
    }
    cbor_kv_f32(out, "peak", frame.peak);
    driver_audio_frame_free(&frame);
    return !out->error;
}

static bool handle_deck_scalar_op(
    driver_app_t *app,
    const char *method,
    const uint8_t *payload,
    size_t len,
    cbor_buf_t *out,
    char *err,
    size_t err_cap
) {
    cbor_reader_t r;
    cbor_reader_init(&r, payload, len);
    cbor_container_t m;
    if (cbor_is_empty_or_null(payload, len) || !cbor_enter_map(&r, &m)) {
        snprintf(err, err_cap, "Missing payload for %s", method);
        return false;
    }
    char *deck_id = NULL, *device_id = NULL;
    int64_t pos_ms = 0;
    double dval = 0.0;
    bool bval = false;
    char key[64];
    while (cbor_next_item(&r, &m)) {
        if (!cbor_read_key(&r, key, sizeof(key))) break;
        if (strcmp(key, "deckId") == 0) { free(deck_id); cbor_read_text_dup(&r, false, &deck_id); }
        else if (strcmp(key, "positionMs") == 0) cbor_read_i64(&r, &pos_ms);
        else if (strcmp(key, "volume") == 0 || strcmp(key, "speed") == 0) cbor_read_f64(&r, &dval);
        else if (strcmp(key, "muted") == 0) cbor_read_bool(&r, &bval);
        else if (strcmp(key, "deviceId") == 0) { free(device_id); cbor_read_text_dup(&r, true, &device_id); }
        else cbor_skip_value(&r);
    }
    if (!deck_id) { free(device_id); snprintf(err, err_cap, "Missing deckId"); return false; }
    driver_deck_t *deck = find_deck(app, deck_id, err, err_cap);
    if (!deck) { free(deck_id); free(device_id); return false; }

    bool ok = false;
    if (strcmp(method, "play") == 0 || strcmp(method, "__player.play") == 0) {
        ok = driver_backend_play(deck, err, err_cap);
    } else if (strcmp(method, "pause") == 0 || strcmp(method, "__player.pause") == 0) {
        ok = driver_backend_pause(deck, err, err_cap);
    } else if (strcmp(method, "stop") == 0 || strcmp(method, "__player.stop") == 0) {
        ok = driver_backend_stop(deck, err, err_cap);
    } else if (strcmp(method, "seekTo") == 0 || strcmp(method, "__player.seekTo") == 0) {
        ok = driver_backend_seek(deck, pos_ms, err, err_cap);
    } else if (strcmp(method, "setVolume") == 0 || strcmp(method, "__player.setVolume") == 0) {
        ok = driver_backend_set_volume(deck, dval, err, err_cap);
    } else if (strcmp(method, "setMuted") == 0 || strcmp(method, "__player.setMuted") == 0) {
        ok = driver_backend_set_muted(deck, bval, err, err_cap);
    } else if (strcmp(method, "setSpeed") == 0 || strcmp(method, "__player.setSpeed") == 0) {
        ok = driver_backend_set_speed(deck, dval, err, err_cap);
    } else if (strcmp(method, "setAudioOutput") == 0 || strcmp(method, "__player.setAudioOutput") == 0) {
        ok = driver_backend_set_audio_output(deck, device_id, err, err_cap);
    } else if (strcmp(method, "__player.detachVideoShm") == 0) {
        driver_shm_detach(app->shm_ctrl, deck_id);
        ok = true;
    }

    free(deck_id);
    free(device_id);
    if (!ok) return false;
    encode_bool_reply(out, true);
    return !out->error;
}

static bool dispatch_rpc(
    driver_app_t *app,
    const char *method,
    const uint8_t *payload,
    size_t payload_len,
    cbor_buf_t *out,
    char *err,
    size_t err_cap
) {
    if (strcmp(method, "info") == 0) return handle_info(app, out);
    if (strcmp(method, "cacheStats") == 0 || strcmp(method, "clearCache") == 0) {
        return handle_unsupported_cache(out);
    }
    if (strcmp(method, "createDeck") == 0) return handle_create_deck(app, payload, payload_len, out, err, err_cap);
    if (strcmp(method, "load") == 0 || strcmp(method, "__player.load") == 0) {
        return handle_load(app, payload, payload_len, out, err, err_cap);
    }
    if (strcmp(method, "closeDeck") == 0 || strcmp(method, "__player.closeDeck") == 0) {
        return handle_close_deck(app, payload, payload_len, out, err, err_cap);
    }
    if (strcmp(method, "__player.pollState") == 0) {
        return handle_poll_state(app, payload, payload_len, out, err, err_cap);
    }
    if (strcmp(method, "__player.attachVideoShm") == 0) {
        return handle_attach_shm(app, payload, payload_len, out, err, err_cap);
    }
    if (strcmp(method, "__player.setAudioAnalyzer") == 0) {
        return handle_set_analyzer(app, payload, payload_len, out, err, err_cap);
    }
    if (strcmp(method, "__player.pollAudioAnalyzer") == 0) {
        return handle_poll_analyzer(app, payload, payload_len, out, err, err_cap);
    }
    if (strcmp(method, "play") == 0 || strcmp(method, "__player.play") == 0 ||
        strcmp(method, "pause") == 0 || strcmp(method, "__player.pause") == 0 ||
        strcmp(method, "stop") == 0 || strcmp(method, "__player.stop") == 0 ||
        strcmp(method, "seekTo") == 0 || strcmp(method, "__player.seekTo") == 0 ||
        strcmp(method, "setVolume") == 0 || strcmp(method, "__player.setVolume") == 0 ||
        strcmp(method, "setMuted") == 0 || strcmp(method, "__player.setMuted") == 0 ||
        strcmp(method, "setSpeed") == 0 || strcmp(method, "__player.setSpeed") == 0 ||
        strcmp(method, "setAudioOutput") == 0 || strcmp(method, "__player.setAudioOutput") == 0 ||
        strcmp(method, "__player.detachVideoShm") == 0) {
        return handle_deck_scalar_op(app, method, payload, payload_len, out, err, err_cap);
    }
    snprintf(err, err_cap, "Unknown kmplayer-driver method: '%s'", method);
    return false;
}

static bool decode_rpc_request(
    const uint8_t *frame,
    size_t len,
    int64_t *out_id,
    char **out_method,
    uint8_t **out_payload,
    size_t *out_payload_len
) {
    *out_id = 0;
    *out_method = NULL;
    *out_payload = NULL;
    *out_payload_len = 0;

    cbor_reader_t r;
    cbor_reader_init(&r, frame, len);
    cbor_container_t m;
    if (!cbor_enter_map(&r, &m)) return false;
    char key[64];
    while (cbor_next_item(&r, &m)) {
        if (!cbor_read_key(&r, key, sizeof(key))) goto fail;
        if (strcmp(key, "id") == 0) {
            if (!cbor_read_i64(&r, out_id)) goto fail;
        } else if (strcmp(key, "method") == 0) {
            free(*out_method);
            if (!cbor_read_text_dup(&r, false, out_method)) goto fail;
        } else if (strcmp(key, "payload") == 0) {
            free(*out_payload);
            *out_payload = NULL;
            *out_payload_len = 0;
            if (!cbor_read_bytes_dup(&r, out_payload, out_payload_len)) goto fail;
        } else if (!cbor_skip_value(&r)) {
            goto fail;
        }
    }
    if (*out_method) return true;

fail:
    free(*out_method);
    free(*out_payload);
    *out_method = NULL;
    *out_payload = NULL;
    *out_payload_len = 0;
    return false;
}

static void parent_watchdog_loop(void *arg) {
    driver_app_t *app = (driver_app_t *)arg;
    for (;;) {
        driver_mutex_lock(&app->watchdog_lock);
        if (!app->watchdog_stop) {
            driver_cond_wait_ms(&app->watchdog_cond, &app->watchdog_lock, 2000u);
        }
        bool stop = app->watchdog_stop;
        driver_mutex_unlock(&app->watchdog_lock);
        if (stop) break;
        if (!driver_is_pid_alive(app->parent_pid)) {
            driver_mutex_lock(&app->write_lock);
            app->shutting_down = true;
            if (app->sock != DRIVER_INVALID_SOCK) {
                driver_sock_close(app->sock);
                app->sock = DRIVER_INVALID_SOCK;
            }
            driver_mutex_unlock(&app->write_lock);
            break;
        }
    }
}

int main(int argc, char **argv) {
    driver_platform_init();
    driver_shm_cleanup_stale();

    int port = 0;
    const char *token = driver_getenv("ECHO_DRIVER_TOKEN");
    int parent_pid = 0;
    for (int i = 1; i < argc; ++i) {
        if (strcmp(argv[i], "--port") == 0 && i + 1 < argc) {
            port = atoi(argv[++i]);
        } else if (strcmp(argv[i], "--token") == 0 && i + 1 < argc) {
            token = argv[++i];
        } else if (strcmp(argv[i], "--parent-pid") == 0 && i + 1 < argc) {
            parent_pid = atoi(argv[++i]);
        }
    }
    if (port < 1 || port > 65535 || !token || !token[0]) {
        fprintf(stderr, "kmplayer-driver requires --port <1..65535> and ECHO_DRIVER_TOKEN or --token <secret>\n");
        return 2;
    }

    driver_sock_t sock = driver_tcp_connect_loopback(port);
    if (sock == DRIVER_INVALID_SOCK) {
        fprintf(stderr, "kmplayer-driver failed to connect to 127.0.0.1:%d\n", port);
        return 1;
    }

    driver_app_t app;
    memset(&app, 0, sizeof(app));
    app.sock = sock;
    app.parent_pid = parent_pid;
    driver_mutex_init(&app.write_lock);
    driver_mutex_init(&app.decks_lock);
    driver_mutex_init(&app.watchdog_lock);
    driver_cond_init(&app.watchdog_cond);
    app.shm_ctrl = driver_shm_create();

    if (parent_pid > 0) {
        app.watchdog_started = driver_thread_create(&app.watchdog_thread, parent_watchdog_loop, &app);
    }

    cbor_buf_t hello;
    cbor_buf_init(&hello);
    cbor_write_map(&hello, 4);
    cbor_kv_text(&hello, "auth", token);
    cbor_kv_bool(&hello, "supportsDeckPush", true);
    cbor_kv_bool(&hello, "hostManagedCache", true);
    cbor_kv_bool(&hello, "hostManagedHttpProxy", true);
    bool hello_ok = !hello.error && send_rpc_frame(&app, hello.data, hello.len);
    cbor_buf_free(&hello);

    if (hello_ok) {
        for (;;) {
            uint8_t *frame = NULL;
            size_t frame_len = 0;
            int rc = driver_sock_read_frame(sock, &frame, &frame_len);
            if (rc <= 0) {
                free(frame);
                break;
            }
            if (frame_len == 0) {
                free(frame);
                continue;
            }
            int64_t req_id = 0;
            char *method = NULL;
            uint8_t *req_payload = NULL;
            size_t req_payload_len = 0;
            bool parsed = decode_rpc_request(frame, frame_len, &req_id, &method, &req_payload, &req_payload_len);
            free(frame);
            if (!parsed) continue;

            if (strcmp(method, "__shutdown") == 0) {
                free(method);
                free(req_payload);
                break;
            }

            cbor_buf_t res_buf;
            cbor_buf_init(&res_buf);
            char err_buf[512] = {0};
            bool ok = dispatch_rpc(&app, method, req_payload, req_payload_len, &res_buf, err_buf, sizeof(err_buf));
            if (ok) {
                send_rpc_reply(&app, req_id, true, res_buf.data, res_buf.len, NULL, NULL, NULL);
            } else {
                const char *msg = err_buf[0] ? err_buf : "Driver error";
                send_rpc_reply(&app, req_id, false, NULL, 0, msg, "kmplayer-driver-error", NULL);
            }
            cbor_buf_free(&res_buf);
            free(method);
            free(req_payload);
        }
    }

    driver_mutex_lock(&app.write_lock);
    app.shutting_down = true;
    driver_mutex_unlock(&app.write_lock);

    if (app.watchdog_started) {
        driver_mutex_lock(&app.watchdog_lock);
        app.watchdog_stop = true;
        driver_cond_broadcast(&app.watchdog_cond);
        driver_mutex_unlock(&app.watchdog_lock);
        driver_thread_join(app.watchdog_thread);
    }

    driver_shm_destroy(app.shm_ctrl);

    driver_mutex_lock(&app.decks_lock);
    deck_entry_t *dlist = app.decks;
    app.decks = NULL;
    driver_mutex_unlock(&app.decks_lock);
    while (dlist) {
        deck_entry_t *next = dlist->next;
        driver_backend_destroy_deck(dlist->deck);
        free(dlist);
        dlist = next;
    }

    driver_mutex_lock(&app.write_lock);
    if (app.sock != DRIVER_INVALID_SOCK) {
        driver_sock_close(app.sock);
        app.sock = DRIVER_INVALID_SOCK;
    }
    driver_mutex_unlock(&app.write_lock);

    driver_cond_destroy(&app.watchdog_cond);
    driver_mutex_destroy(&app.watchdog_lock);
    driver_mutex_destroy(&app.decks_lock);
    driver_mutex_destroy(&app.write_lock);
    return 0;
}
