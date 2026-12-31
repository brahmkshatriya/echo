#include "driver_platform.h"

#include <ctype.h>
#include <stdlib.h>
#include <string.h>

#define COALESCED_WRITE_THRESHOLD (64u * 1024u)

char *driver_strdup(const char *s) {
    if (!s) return NULL;
    size_t len = strlen(s);
    char *copy = (char *)malloc(len + 1u);
    if (!copy) return NULL;
    memcpy(copy, s, len + 1u);
    return copy;
}

int driver_strcasecmp(const char *a, const char *b) {
    if (!a && !b) return 0;
    if (!a) return -1;
    if (!b) return 1;
    while (*a && *b) {
        int ca = tolower((unsigned char)*a++);
        int cb = tolower((unsigned char)*b++);
        if (ca != cb) return ca - cb;
    }
    return tolower((unsigned char)*a) - tolower((unsigned char)*b);
}

int driver_strncasecmp(const char *a, const char *b, size_t n) {
    if (n == 0) return 0;
    if (!a && !b) return 0;
    if (!a) return -1;
    if (!b) return 1;
    for (size_t i = 0; i < n; ++i) {
        int ca = tolower((unsigned char)a[i]);
        int cb = tolower((unsigned char)b[i]);
        if (ca != cb || ca == 0) return ca - cb;
    }
    return 0;
}

void driver_headers_free(driver_headers_t *h) {
    if (!h) return;
    for (size_t i = 0; i < h->count; ++i) {
        free(h->items[i].name);
        free(h->items[i].value);
    }
    free(h->items);
    h->items = NULL;
    h->count = 0;
}

bool driver_headers_add(driver_headers_t *h, const char *name, const char *value) {
    if (!h || !name || !value) return false;
    driver_header_t *grown = (driver_header_t *)realloc(h->items, (h->count + 1u) * sizeof(driver_header_t));
    if (!grown) return false;
    h->items = grown;
    char *k = driver_strdup(name);
    char *v = driver_strdup(value);
    if (!k || !v) {
        free(k);
        free(v);
        return false;
    }
    h->items[h->count].name = k;
    h->items[h->count].value = v;
    h->count++;
    return true;
}

static int read_exact(driver_sock_t s, uint8_t *dst, size_t len) {
    size_t off = 0;
    while (off < len) {
        int n = driver_sock_read_some(s, dst + off, len - off);
        if (n < 0) return -1;
        if (n == 0) return (off == 0) ? 0 : -1;
        off += (size_t)n;
    }
    return 1;
}

int driver_sock_read_frame(driver_sock_t s, uint8_t **out_data, size_t *out_len) {
    *out_data = NULL;
    *out_len = 0;
    uint8_t hdr[4];
    int rc = read_exact(s, hdr, 4u);
    if (rc <= 0) return rc;
    uint32_t frame_len = ((uint32_t)hdr[0] << 24) |
                         ((uint32_t)hdr[1] << 16) |
                         ((uint32_t)hdr[2] << 8) |
                         (uint32_t)hdr[3];
    if (frame_len > DRIVER_MAX_FRAME_BYTES) return -1;
    if (frame_len == 0) return 1;
    uint8_t *body = (uint8_t *)malloc(frame_len);
    if (!body) return -1;
    if (read_exact(s, body, frame_len) != 1) {
        free(body);
        return -1;
    }
    *out_data = body;
    *out_len = frame_len;
    return 1;
}

bool driver_sock_write_frame(driver_sock_t s, const uint8_t *data, size_t len) {
    if (len > DRIVER_MAX_FRAME_BYTES) return false;
    uint8_t hdr[4] = {
        (uint8_t)((len >> 24) & 0xFFu),
        (uint8_t)((len >> 16) & 0xFFu),
        (uint8_t)((len >> 8) & 0xFFu),
        (uint8_t)(len & 0xFFu),
    };
    if (len == 0) {
        return driver_sock_write_all(s, hdr, 4u);
    }
    if (len <= COALESCED_WRITE_THRESHOLD) {
        uint8_t *combined = (uint8_t *)malloc(4u + len);
        if (combined) {
            memcpy(combined, hdr, 4u);
            memcpy(combined + 4u, data, len);
            bool ok = driver_sock_write_all(s, combined, 4u + len);
            free(combined);
            return ok;
        }
    }
    return driver_sock_write_all(s, hdr, 4u) && driver_sock_write_all(s, data, len);
}
