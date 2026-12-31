#ifndef DRIVER_CBOR_H
#define DRIVER_CBOR_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef struct {
    uint8_t *data;
    size_t len;
    size_t cap;
    bool error;
} cbor_buf_t;

void cbor_buf_init(cbor_buf_t *b);
void cbor_buf_free(cbor_buf_t *b);
bool cbor_buf_reserve(cbor_buf_t *b, size_t extra);

void cbor_write_uint(cbor_buf_t *b, uint64_t v);
void cbor_write_i64(cbor_buf_t *b, int64_t v);
void cbor_write_bool(cbor_buf_t *b, bool v);
void cbor_write_null(cbor_buf_t *b);
void cbor_write_f32(cbor_buf_t *b, float v);
void cbor_write_f64(cbor_buf_t *b, double v);
void cbor_write_bytes(cbor_buf_t *b, const uint8_t *data, size_t len);
void cbor_write_text(cbor_buf_t *b, const char *s);
void cbor_write_text_n(cbor_buf_t *b, const char *s, size_t len);
void cbor_write_array(cbor_buf_t *b, size_t count);
void cbor_write_map(cbor_buf_t *b, size_t count);

/* Indefinite-length map helpers (kotlinx.serialization.cbor compatible). */
void cbor_write_map_begin(cbor_buf_t *b);
void cbor_write_array_begin(cbor_buf_t *b);
void cbor_write_break(cbor_buf_t *b);

void cbor_kv_text(cbor_buf_t *b, const char *k, const char *v);
void cbor_kv_bytes(cbor_buf_t *b, const char *k, const uint8_t *data, size_t len);
void cbor_kv_i64(cbor_buf_t *b, const char *k, int64_t v);
void cbor_kv_bool(cbor_buf_t *b, const char *k, bool v);
void cbor_kv_f32(cbor_buf_t *b, const char *k, float v);
void cbor_kv_f64(cbor_buf_t *b, const char *k, double v);

typedef struct {
    const uint8_t *data;
    size_t len;
    size_t pos;
    int depth;
} cbor_reader_t;

typedef struct {
    bool indefinite;
    size_t remaining;
} cbor_container_t;

typedef struct {
    const char *ptr;
    size_t len;
} cbor_slice_t;

void cbor_reader_init(cbor_reader_t *r, const uint8_t *data, size_t len);
bool cbor_is_empty_or_null(const uint8_t *data, size_t len);
bool cbor_peek_null(const cbor_reader_t *r);
bool cbor_read_null(cbor_reader_t *r);
bool cbor_read_bool(cbor_reader_t *r, bool *out);
bool cbor_read_i64(cbor_reader_t *r, int64_t *out);
bool cbor_read_f64(cbor_reader_t *r, double *out);
bool cbor_read_f32(cbor_reader_t *r, float *out);
/* Allocates NUL-terminated copy (or NULL for CBOR null when allow_null=true). */
bool cbor_read_text_dup(cbor_reader_t *r, bool allow_null, char **out);
/* Allocates copy of byte string (or NULL+0 if empty/null). */
bool cbor_read_bytes_dup(cbor_reader_t *r, uint8_t **out_data, size_t *out_len);
/* Reads a definite-length key slice without allocating (falls back if indefinite). */
bool cbor_read_key(cbor_reader_t *r, char *buf, size_t buf_cap);

bool cbor_enter_map(cbor_reader_t *r, cbor_container_t *c);
bool cbor_enter_array(cbor_reader_t *r, cbor_container_t *c);
bool cbor_next_item(cbor_reader_t *r, cbor_container_t *c);
bool cbor_skip_value(cbor_reader_t *r);

#endif
