#include "driver_cbor.h"

#include <limits.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>

#define CBOR_MAX_DEPTH 32
#define CBOR_MAX_ALLOC (64u * 1024u * 1024u)

static void cbor_write_u8(cbor_buf_t *b, uint8_t v) {
    if (!cbor_buf_reserve(b, 1)) return;
    b->data[b->len++] = v;
}

static void cbor_write_head(cbor_buf_t *b, uint8_t major, uint64_t val) {
    uint8_t prefix = (uint8_t)(major << 5);
    if (val < 24u) {
        cbor_write_u8(b, (uint8_t)(prefix | val));
    } else if (val <= 0xFFu) {
        if (!cbor_buf_reserve(b, 2)) return;
        b->data[b->len++] = (uint8_t)(prefix | 24u);
        b->data[b->len++] = (uint8_t)val;
    } else if (val <= 0xFFFFu) {
        if (!cbor_buf_reserve(b, 3)) return;
        b->data[b->len++] = (uint8_t)(prefix | 25u);
        b->data[b->len++] = (uint8_t)(val >> 8);
        b->data[b->len++] = (uint8_t)(val & 0xFFu);
    } else if (val <= 0xFFFFFFFFu) {
        if (!cbor_buf_reserve(b, 5)) return;
        b->data[b->len++] = (uint8_t)(prefix | 26u);
        b->data[b->len++] = (uint8_t)(val >> 24);
        b->data[b->len++] = (uint8_t)(val >> 16);
        b->data[b->len++] = (uint8_t)(val >> 8);
        b->data[b->len++] = (uint8_t)(val & 0xFFu);
    } else {
        if (!cbor_buf_reserve(b, 9)) return;
        b->data[b->len++] = (uint8_t)(prefix | 27u);
        for (int shift = 56; shift >= 0; shift -= 8) {
            b->data[b->len++] = (uint8_t)((val >> shift) & 0xFFu);
        }
    }
}

void cbor_buf_init(cbor_buf_t *b) {
    b->data = NULL;
    b->len = 0;
    b->cap = 0;
    b->error = false;
}

void cbor_buf_free(cbor_buf_t *b) {
    free(b->data);
    b->data = NULL;
    b->len = 0;
    b->cap = 0;
    b->error = false;
}

bool cbor_buf_reserve(cbor_buf_t *b, size_t extra) {
    if (b->error) return false;
    if (extra > SIZE_MAX - b->len) {
        b->error = true;
        return false;
    }
    size_t need = b->len + extra;
    if (need <= b->cap) return true;
    size_t next = b->cap ? b->cap : 128u;
    while (next < need) {
        if (next > SIZE_MAX / 2u) {
            next = need;
            break;
        }
        next *= 2u;
    }
    uint8_t *grown = (uint8_t *)realloc(b->data, next);
    if (!grown) {
        b->error = true;
        return false;
    }
    b->data = grown;
    b->cap = next;
    return true;
}

void cbor_write_uint(cbor_buf_t *b, uint64_t v) {
    cbor_write_head(b, 0u, v);
}

void cbor_write_i64(cbor_buf_t *b, int64_t v) {
    if (v >= 0) {
        cbor_write_head(b, 0u, (uint64_t)v);
    } else {
        uint64_t mag = (uint64_t)(-(v + 1));
        cbor_write_head(b, 1u, mag);
    }
}

void cbor_write_bool(cbor_buf_t *b, bool v) {
    cbor_write_u8(b, v ? 0xF5u : 0xF4u);
}

void cbor_write_null(cbor_buf_t *b) {
    cbor_write_u8(b, 0xF6u);
}

void cbor_write_f32(cbor_buf_t *b, float v) {
    uint32_t bits = 0;
    memcpy(&bits, &v, sizeof(bits));
    if (!cbor_buf_reserve(b, 5)) return;
    b->data[b->len++] = 0xFAu;
    b->data[b->len++] = (uint8_t)(bits >> 24);
    b->data[b->len++] = (uint8_t)(bits >> 16);
    b->data[b->len++] = (uint8_t)(bits >> 8);
    b->data[b->len++] = (uint8_t)(bits & 0xFFu);
}

void cbor_write_f64(cbor_buf_t *b, double v) {
    uint64_t bits = 0;
    memcpy(&bits, &v, sizeof(bits));
    if (!cbor_buf_reserve(b, 9)) return;
    b->data[b->len++] = 0xFBu;
    for (int shift = 56; shift >= 0; shift -= 8) {
        b->data[b->len++] = (uint8_t)((bits >> shift) & 0xFFu);
    }
}

void cbor_write_bytes(cbor_buf_t *b, const uint8_t *data, size_t len) {
    cbor_write_head(b, 2u, (uint64_t)len);
    if (len == 0 || !data) return;
    if (!cbor_buf_reserve(b, len)) return;
    memcpy(b->data + b->len, data, len);
    b->len += len;
}

void cbor_write_text_n(cbor_buf_t *b, const char *s, size_t len) {
    cbor_write_head(b, 3u, (uint64_t)len);
    if (len == 0 || !s) return;
    if (!cbor_buf_reserve(b, len)) return;
    memcpy(b->data + b->len, s, len);
    b->len += len;
}

void cbor_write_text(cbor_buf_t *b, const char *s) {
    if (!s) {
        cbor_write_text_n(b, "", 0);
        return;
    }
    cbor_write_text_n(b, s, strlen(s));
}

void cbor_write_array(cbor_buf_t *b, size_t count) {
    cbor_write_head(b, 4u, (uint64_t)count);
}

void cbor_write_map(cbor_buf_t *b, size_t count) {
    cbor_write_head(b, 5u, (uint64_t)count);
}

void cbor_write_map_begin(cbor_buf_t *b) {
    cbor_write_u8(b, 0xBFu);
}

void cbor_write_array_begin(cbor_buf_t *b) {
    cbor_write_u8(b, 0x9Fu);
}

void cbor_write_break(cbor_buf_t *b) {
    cbor_write_u8(b, 0xFFu);
}

void cbor_kv_text(cbor_buf_t *b, const char *k, const char *v) {
    cbor_write_text(b, k);
    cbor_write_text(b, v);
}

void cbor_kv_bytes(cbor_buf_t *b, const char *k, const uint8_t *data, size_t len) {
    cbor_write_text(b, k);
    cbor_write_bytes(b, data, len);
}

void cbor_kv_i64(cbor_buf_t *b, const char *k, int64_t v) {
    cbor_write_text(b, k);
    cbor_write_i64(b, v);
}

void cbor_kv_bool(cbor_buf_t *b, const char *k, bool v) {
    cbor_write_text(b, k);
    cbor_write_bool(b, v);
}

void cbor_kv_f32(cbor_buf_t *b, const char *k, float v) {
    cbor_write_text(b, k);
    cbor_write_f32(b, v);
}

void cbor_kv_f64(cbor_buf_t *b, const char *k, double v) {
    cbor_write_text(b, k);
    cbor_write_f64(b, v);
}

void cbor_reader_init(cbor_reader_t *r, const uint8_t *data, size_t len) {
    r->data = data;
    r->len = len;
    r->pos = 0;
    r->depth = 0;
}

bool cbor_is_empty_or_null(const uint8_t *data, size_t len) {
    if (!data || len == 0) return true;
    if (len == 1 && (data[0] == 0xF6u || data[0] == 0xA0u)) return true;
    if (len == 2 && data[0] == 0xBFu && data[1] == 0xFFu) return true;
    return false;
}

static bool cbor_read_arg(cbor_reader_t *r, uint8_t ai, uint64_t *out) {
    if (ai < 24u) {
        *out = ai;
        return true;
    }
    if (ai == 24u) {
        if (r->len - r->pos < 1u) return false;
        *out = r->data[r->pos++];
        return true;
    }
    if (ai == 25u) {
        if (r->len - r->pos < 2u) return false;
        *out = ((uint64_t)r->data[r->pos] << 8) | r->data[r->pos + 1];
        r->pos += 2u;
        return true;
    }
    if (ai == 26u) {
        if (r->len - r->pos < 4u) return false;
        *out = ((uint64_t)r->data[r->pos] << 24) |
               ((uint64_t)r->data[r->pos + 1] << 16) |
               ((uint64_t)r->data[r->pos + 2] << 8) |
               (uint64_t)r->data[r->pos + 3];
        r->pos += 4u;
        return true;
    }
    if (ai == 27u) {
        if (r->len - r->pos < 8u) return false;
        uint64_t v = 0;
        for (int i = 0; i < 8; ++i) {
            v = (v << 8) | r->data[r->pos + (size_t)i];
        }
        r->pos += 8u;
        *out = v;
        return true;
    }
    return false;
}

static bool cbor_skip_tags(cbor_reader_t *r) {
    int count = 0;
    while (r->pos < r->len && (r->data[r->pos] >> 5) == 6u) {
        if (++count > CBOR_MAX_DEPTH) return false;
        uint8_t ai = r->data[r->pos++] & 0x1Fu;
        uint64_t tag = 0;
        if (!cbor_read_arg(r, ai, &tag)) return false;
    }
    return true;
}

static double decode_half_float(uint16_t h) {
    int sign = (h >> 15) & 1;
    int exp = (h >> 10) & 0x1F;
    int mant = h & 0x3FF;
    double val;
    if (exp == 0) {
        val = ldexp((double)mant, -24);
    } else if (exp == 31) {
        val = mant == 0 ? INFINITY : NAN;
    } else {
        val = ldexp((double)(mant + 1024), exp - 25);
    }
    return sign ? -val : val;
}

bool cbor_peek_null(const cbor_reader_t *r) {
    cbor_reader_t tmp = *r;
    if (!cbor_skip_tags(&tmp) || tmp.pos >= tmp.len) return false;
    uint8_t b = tmp.data[tmp.pos];
    return b == 0xF6u || b == 0xF7u;
}

bool cbor_read_null(cbor_reader_t *r) {
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    uint8_t b = r->data[r->pos];
    if (b != 0xF6u && b != 0xF7u) return false;
    r->pos++;
    return true;
}

bool cbor_read_bool(cbor_reader_t *r, bool *out) {
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    uint8_t b = r->data[r->pos];
    if (b == 0xF4u) {
        r->pos++;
        *out = false;
        return true;
    }
    if (b == 0xF5u) {
        r->pos++;
        *out = true;
        return true;
    }
    return false;
}

bool cbor_read_i64(cbor_reader_t *r, int64_t *out) {
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    uint8_t b = r->data[r->pos++];
    uint8_t major = b >> 5;
    uint8_t ai = b & 0x1Fu;
    uint64_t v = 0;
    if (major == 0u) {
        if (!cbor_read_arg(r, ai, &v) || v > (uint64_t)INT64_MAX) return false;
        *out = (int64_t)v;
        return true;
    }
    if (major == 1u) {
        if (!cbor_read_arg(r, ai, &v) || v > (uint64_t)INT64_MAX) return false;
        *out = -1 - (int64_t)v;
        return true;
    }
    return false;
}

bool cbor_read_f64(cbor_reader_t *r, double *out) {
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    uint8_t b = r->data[r->pos];
    uint8_t major = b >> 5;
    uint8_t ai = b & 0x1Fu;
    if (major == 0u || major == 1u) {
        int64_t iv = 0;
        if (!cbor_read_i64(r, &iv)) return false;
        *out = (double)iv;
        return true;
    }
    if (major != 7u) return false;
    r->pos++;
    if (ai == 25u) {
        uint64_t h = 0;
        if (!cbor_read_arg(r, ai, &h)) return false;
        *out = decode_half_float((uint16_t)h);
        return true;
    }
    if (ai == 26u) {
        uint64_t bits64 = 0;
        if (!cbor_read_arg(r, ai, &bits64)) return false;
        uint32_t bits32 = (uint32_t)bits64;
        float fv = 0.0f;
        memcpy(&fv, &bits32, sizeof(fv));
        *out = (double)fv;
        return true;
    }
    if (ai == 27u) {
        uint64_t bits64 = 0;
        if (!cbor_read_arg(r, ai, &bits64)) return false;
        double dv = 0.0;
        memcpy(&dv, &bits64, sizeof(dv));
        *out = dv;
        return true;
    }
    return false;
}

bool cbor_read_f32(cbor_reader_t *r, float *out) {
    double d = 0.0;
    if (!cbor_read_f64(r, &d)) return false;
    *out = (float)d;
    return true;
}

static bool cbor_read_string_chunks(
    cbor_reader_t *r,
    uint8_t expected_major,
    uint8_t **out_data,
    size_t *out_len,
    bool nul_terminate
) {
    cbor_buf_t acc;
    cbor_buf_init(&acc);
    while (r->pos < r->len) {
        if (r->data[r->pos] == 0xFFu) {
            r->pos++;
            if (nul_terminate) {
                cbor_write_u8(&acc, 0u);
                if (acc.error) {
                    cbor_buf_free(&acc);
                    return false;
                }
                acc.len--;
            }
            *out_data = acc.data;
            *out_len = acc.len;
            return true;
        }
        uint8_t b = r->data[r->pos++];
        if ((b >> 5) != expected_major || (b & 0x1Fu) == 31u) {
            cbor_buf_free(&acc);
            return false;
        }
        uint64_t chunk_len = 0;
        if (!cbor_read_arg(r, b & 0x1Fu, &chunk_len) || chunk_len > r->len - r->pos) {
            cbor_buf_free(&acc);
            return false;
        }
        if (acc.len + (size_t)chunk_len > CBOR_MAX_ALLOC) {
            cbor_buf_free(&acc);
            return false;
        }
        if (chunk_len > 0) {
            if (!cbor_buf_reserve(&acc, (size_t)chunk_len)) {
                cbor_buf_free(&acc);
                return false;
            }
            memcpy(acc.data + acc.len, r->data + r->pos, (size_t)chunk_len);
            acc.len += (size_t)chunk_len;
            r->pos += (size_t)chunk_len;
        }
    }
    cbor_buf_free(&acc);
    return false;
}

bool cbor_read_text_dup(cbor_reader_t *r, bool allow_null, char **out) {
    *out = NULL;
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    if (allow_null && cbor_read_null(r)) return true;
    uint8_t b = r->data[r->pos++];
    if ((b >> 5) != 3u) return false;
    uint8_t ai = b & 0x1Fu;
    if (ai == 31u) {
        uint8_t *buf = NULL;
        size_t len = 0;
        if (!cbor_read_string_chunks(r, 3u, &buf, &len, true)) return false;
        *out = buf ? (char *)buf : (char *)calloc(1, 1);
        return *out != NULL;
    }
    uint64_t slen = 0;
    if (!cbor_read_arg(r, ai, &slen) || slen > r->len - r->pos || slen > CBOR_MAX_ALLOC) {
        return false;
    }
    char *copy = (char *)malloc((size_t)slen + 1u);
    if (!copy) return false;
    if (slen > 0) memcpy(copy, r->data + r->pos, (size_t)slen);
    copy[slen] = '\0';
    r->pos += (size_t)slen;
    *out = copy;
    return true;
}

bool cbor_read_bytes_dup(cbor_reader_t *r, uint8_t **out_data, size_t *out_len) {
    *out_data = NULL;
    *out_len = 0;
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    if (cbor_read_null(r)) return true;
    uint8_t b = r->data[r->pos++];
    uint8_t major = b >> 5;
    uint8_t ai = b & 0x1Fu;
    if (major == 2u) {
        if (ai == 31u) {
            return cbor_read_string_chunks(r, 2u, out_data, out_len, false);
        }
        uint64_t blen = 0;
        if (!cbor_read_arg(r, ai, &blen) || blen > r->len - r->pos || blen > CBOR_MAX_ALLOC) {
            return false;
        }
        if (blen == 0) return true;
        uint8_t *copy = (uint8_t *)malloc((size_t)blen);
        if (!copy) return false;
        memcpy(copy, r->data + r->pos, (size_t)blen);
        r->pos += (size_t)blen;
        *out_data = copy;
        *out_len = (size_t)blen;
        return true;
    }
    /* Compatibility fallback: array of byte integers (alwaysUseByteString=false). */
    if (major == 4u) {
        r->pos--;
        cbor_container_t arr;
        if (!cbor_enter_array(r, &arr)) return false;
        cbor_buf_t acc;
        cbor_buf_init(&acc);
        while (cbor_next_item(r, &arr)) {
            int64_t byte_val = 0;
            if (!cbor_read_i64(r, &byte_val) || acc.len >= CBOR_MAX_ALLOC) {
                cbor_buf_free(&acc);
                return false;
            }
            cbor_write_u8(&acc, (uint8_t)(byte_val & 0xFF));
            if (acc.error) {
                cbor_buf_free(&acc);
                return false;
            }
        }
        *out_data = acc.data;
        *out_len = acc.len;
        return true;
    }
    return false;
}

bool cbor_read_key(cbor_reader_t *r, char *buf, size_t buf_cap) {
    if (!buf || buf_cap == 0) return false;
    buf[0] = '\0';
    char *tmp = NULL;
    if (!cbor_read_text_dup(r, false, &tmp) || !tmp) return false;
    size_t len = strlen(tmp);
    if (len >= buf_cap) len = buf_cap - 1u;
    memcpy(buf, tmp, len);
    buf[len] = '\0';
    free(tmp);
    return true;
}

static bool cbor_enter_container(cbor_reader_t *r, uint8_t expected_major, cbor_container_t *c) {
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    uint8_t b = r->data[r->pos++];
    if ((b >> 5) != expected_major) return false;
    uint8_t ai = b & 0x1Fu;
    if (ai == 31u) {
        c->indefinite = true;
        c->remaining = 0;
        return true;
    }
    uint64_t count = 0;
    if (!cbor_read_arg(r, ai, &count) || count > CBOR_MAX_ALLOC) return false;
    c->indefinite = false;
    c->remaining = (size_t)count;
    return true;
}

bool cbor_enter_map(cbor_reader_t *r, cbor_container_t *c) {
    return cbor_enter_container(r, 5u, c);
}

bool cbor_enter_array(cbor_reader_t *r, cbor_container_t *c) {
    return cbor_enter_container(r, 4u, c);
}

bool cbor_next_item(cbor_reader_t *r, cbor_container_t *c) {
    if (c->indefinite) {
        if (r->pos >= r->len) return false;
        if (r->data[r->pos] == 0xFFu) {
            r->pos++;
            return false;
        }
        return true;
    }
    if (c->remaining == 0) return false;
    c->remaining--;
    return true;
}

bool cbor_skip_value(cbor_reader_t *r) {
    if (r->depth >= CBOR_MAX_DEPTH) return false;
    if (!cbor_skip_tags(r) || r->pos >= r->len) return false;
    uint8_t b = r->data[r->pos++];
    uint8_t major = b >> 5;
    uint8_t ai = b & 0x1Fu;
    uint64_t arg = 0;

    if (major == 0u || major == 1u) {
        return cbor_read_arg(r, ai, &arg);
    }
    if (major == 2u || major == 3u) {
        if (ai == 31u) {
            while (r->pos < r->len) {
                if (r->data[r->pos] == 0xFFu) {
                    r->pos++;
                    return true;
                }
                if (!cbor_skip_value(r)) return false;
            }
            return false;
        }
        if (!cbor_read_arg(r, ai, &arg) || arg > r->len - r->pos) return false;
        r->pos += (size_t)arg;
        return true;
    }
    if (major == 4u || major == 5u) {
        r->depth++;
        bool ok = true;
        if (ai == 31u) {
            while (ok && r->pos < r->len) {
                if (r->data[r->pos] == 0xFFu) {
                    r->pos++;
                    r->depth--;
                    return true;
                }
                ok = cbor_skip_value(r);
                if (ok && major == 5u) ok = cbor_skip_value(r);
            }
            r->depth--;
            return false;
        }
        if (!cbor_read_arg(r, ai, &arg) || arg > CBOR_MAX_ALLOC) {
            r->depth--;
            return false;
        }
        for (uint64_t i = 0; i < arg && ok; ++i) {
            ok = cbor_skip_value(r);
            if (ok && major == 5u) ok = cbor_skip_value(r);
        }
        r->depth--;
        return ok;
    }
    if (major == 7u) {
        if (ai < 24u) return true;
        return cbor_read_arg(r, ai, &arg);
    }
    return false;
}
