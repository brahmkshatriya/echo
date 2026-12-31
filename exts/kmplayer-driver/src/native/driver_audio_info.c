#include "driver_audio_info.h"
#include "driver_platform.h"

#include <ctype.h>
#include <stdlib.h>
#include <string.h>

static void str_to_lower_trim(const char *src, char *dst, size_t cap) {
    if (!dst || cap == 0) return;
    dst[0] = '\0';
    if (!src) return;
    while (*src && isspace((unsigned char)*src)) src++;
    size_t len = strlen(src);
    while (len > 0 && isspace((unsigned char)src[len - 1])) len--;
    if (len >= cap) len = cap - 1;
    for (size_t i = 0; i < len; ++i) {
        dst[i] = (char)tolower((unsigned char)src[i]);
    }
    dst[len] = '\0';
}

static const char *codec_from_token(const char *tok) {
    if (strstr(tok, "flac")) return "FLAC";
    if (strstr(tok, "alac")) return "ALAC";
    if (strstr(tok, "opus")) return "Opus";
    if (strstr(tok, "vorbis")) return "Vorbis";
    if (strstr(tok, "mp4a.6b") || strstr(tok, "mp4a.69") ||
        strstr(tok, "mp3") || strstr(tok, "mpeg-1 layer 3") || strstr(tok, "layer 3")) {
        return "MP3";
    }
    if (strstr(tok, "mp4a.40") || strstr(tok, "aac")) return "AAC";
    if (strstr(tok, "ac-4") || strstr(tok, "ac4")) return "AC-4";
    if (strstr(tok, "ec-3") || strstr(tok, "eac3") || strstr(tok, "e-ac-3")) return "E-AC-3";
    if (strstr(tok, "ac-3") || strstr(tok, "ac3")) return "AC-3";
    if (strstr(tok, "truehd") || strstr(tok, "mlpa")) return "TrueHD";
    if (strstr(tok, "wavpack")) return "WavPack";
    if (strstr(tok, "monkey") || strcmp(tok, "ape") == 0) return "APE";
    if (strstr(tok, "aiff")) return "AIFF";
    if (strstr(tok, "pcm") || strstr(tok, "wav") || strstr(tok, "lpcm") || strstr(tok, "raw")) {
        return "WAV";
    }
    if (strstr(tok, "wma")) return "WMA";
    return NULL;
}

static const char *codec_from_mime(const char *base) {
    if (strcmp(base, "audio/flac") == 0 || strcmp(base, "audio/x-flac") == 0) return "FLAC";
    if (strcmp(base, "audio/alac") == 0) return "ALAC";
    if (strcmp(base, "audio/opus") == 0) return "Opus";
    if (strcmp(base, "audio/vorbis") == 0) return "Vorbis";
    if (strcmp(base, "audio/mpeg") == 0 || strcmp(base, "audio/mp3") == 0 ||
        strcmp(base, "audio/mpeg-l3") == 0) return "MP3";
    if (strcmp(base, "audio/mp4a-latm") == 0 || strcmp(base, "audio/aac") == 0 ||
        strcmp(base, "audio/x-aac") == 0) return "AAC";
    if (strcmp(base, "audio/ogg") == 0) return "OGG";
    if (strcmp(base, "audio/raw") == 0 || strcmp(base, "audio/wav") == 0 ||
        strcmp(base, "audio/x-wav") == 0 || strcmp(base, "audio/wave") == 0 ||
        strcmp(base, "audio/l16") == 0 || strcmp(base, "audio/l24") == 0) return "WAV";
    if (strcmp(base, "audio/aiff") == 0 || strcmp(base, "audio/x-aiff") == 0) return "AIFF";
    if (strcmp(base, "audio/ac3") == 0) return "AC-3";
    if (strcmp(base, "audio/eac3") == 0 || strcmp(base, "audio/eac3-joc") == 0) return "E-AC-3";
    if (strcmp(base, "audio/ac4") == 0) return "AC-4";
    if (strcmp(base, "audio/true-hd") == 0) return "TrueHD";
    if (strcmp(base, "audio/x-ape") == 0) return "APE";
    if (strcmp(base, "audio/x-wavpack") == 0) return "WavPack";
    if (strcmp(base, "audio/x-ms-wma") == 0) return "WMA";
    return NULL;
}

static const char *codec_from_ext(const char *ext) {
    if (strcmp(ext, "flac") == 0) return "FLAC";
    if (strcmp(ext, "alac") == 0) return "ALAC";
    if (strcmp(ext, "opus") == 0) return "Opus";
    if (strcmp(ext, "ogg") == 0 || strcmp(ext, "oga") == 0) return "Vorbis";
    if (strcmp(ext, "mp3") == 0) return "MP3";
    if (strcmp(ext, "aac") == 0) return "AAC";
    if (strcmp(ext, "wav") == 0) return "WAV";
    if (strcmp(ext, "aif") == 0 || strcmp(ext, "aiff") == 0) return "AIFF";
    if (strcmp(ext, "ape") == 0) return "APE";
    if (strcmp(ext, "wv") == 0) return "WavPack";
    if (strcmp(ext, "wma") == 0) return "WMA";
    return NULL;
}

const char *driver_normalize_audio_codec(const char *mime_type, const char *codec_tag, const char *uri) {
    char buf[256];
    if (codec_tag && codec_tag[0]) {
        str_to_lower_trim(codec_tag, buf, sizeof(buf));
        const char *c = codec_from_token(buf);
        if (c) return c;
    }
    if (mime_type && mime_type[0]) {
        str_to_lower_trim(mime_type, buf, sizeof(buf));
        const char *codecs = strstr(buf, "codecs=");
        if (codecs) {
            char param[128];
            const char *p = codecs + 7;
            while (*p == '"' || *p == '\'' || *p == ' ') p++;
            size_t n = 0;
            while (p[n] && p[n] != ';' && p[n] != '"' && p[n] != '\'' && n + 1 < sizeof(param)) {
                param[n] = p[n];
                n++;
            }
            while (n > 0 && param[n - 1] == ' ') n--;
            param[n] = '\0';
            if (param[0]) {
                const char *c = codec_from_token(param);
                if (c) return c;
            }
        }
        char *semi = strchr(buf, ';');
        if (semi) *semi = '\0';
        size_t blen = strlen(buf);
        while (blen > 0 && isspace((unsigned char)buf[blen - 1])) buf[--blen] = '\0';
        const char *c = codec_from_mime(buf);
        if (c) return c;
    }
    if (uri && uri[0]) {
        const char *end = uri + strlen(uri);
        const char *q = strchr(uri, '?');
        const char *h = strchr(uri, '#');
        if (q && q < end) end = q;
        if (h && h < end) end = h;
        const char *slash = uri;
        for (const char *p = uri; p < end; ++p) {
            if (*p == '/') slash = p + 1;
        }
        const char *dot = NULL;
        for (const char *p = slash; p < end; ++p) {
            if (*p == '.') dot = p + 1;
        }
        if (dot && dot < end && (size_t)(end - dot) < sizeof(buf)) {
            size_t n = (size_t)(end - dot);
            for (size_t i = 0; i < n; ++i) buf[i] = (char)tolower((unsigned char)dot[i]);
            buf[n] = '\0';
            return codec_from_ext(buf);
        }
    }
    return NULL;
}

bool driver_is_lossless_codec(const char *codec, const char *mime_type) {
    const char *norm = codec && codec[0] ? codec : driver_normalize_audio_codec(mime_type, NULL, NULL);
    if (!norm) return false;
    return driver_strcasecmp(norm, "FLAC") == 0 ||
           driver_strcasecmp(norm, "ALAC") == 0 ||
           driver_strcasecmp(norm, "WAV") == 0 ||
           driver_strcasecmp(norm, "PCM") == 0 ||
           driver_strcasecmp(norm, "AIFF") == 0 ||
           driver_strcasecmp(norm, "APE") == 0 ||
           driver_strcasecmp(norm, "WAVPACK") == 0 ||
           driver_strcasecmp(norm, "TRUEHD") == 0 ||
           driver_strcasecmp(norm, "MLP") == 0 ||
           driver_strcasecmp(norm, "DSD") == 0;
}

bool driver_is_manifest_mime(const char *mime_type) {
    if (!mime_type || !mime_type[0]) return false;
    char buf[128];
    str_to_lower_trim(mime_type, buf, sizeof(buf));
    char *semi = strchr(buf, ';');
    if (semi) *semi = '\0';
    size_t len = strlen(buf);
    while (len > 0 && isspace((unsigned char)buf[len - 1])) buf[--len] = '\0';
    return strcmp(buf, "application/x-mpegurl") == 0 ||
           strcmp(buf, "application/vnd.apple.mpegurl") == 0 ||
           strcmp(buf, "audio/mpegurl") == 0 ||
           strcmp(buf, "audio/x-mpegurl") == 0 ||
           strcmp(buf, "application/dash+xml") == 0;
}

int driver_estimate_bitrate_bps(int64_t byte_count, int64_t duration_ms) {
    if (byte_count <= 0 || duration_ms < 1000) return 0;
    int64_t bps = (byte_count * 8000) / duration_ms;
    if (bps < 8000 || bps > 100000000) return 0;
    return (int)bps;
}

static bool is_unreserved_or_slash(unsigned char b) {
    return (b >= 'A' && b <= 'Z') ||
           (b >= 'a' && b <= 'z') ||
           (b >= '0' && b <= '9') ||
           b == '-' || b == '.' || b == '_' || b == '~' || b == '/';
}

char *driver_local_path_to_file_uri(const char *path) {
    if (!path) return NULL;
    if (driver_strncasecmp(path, "file://", 7) == 0 ||
        driver_strncasecmp(path, "content://", 10) == 0 ||
        driver_strncasecmp(path, "blob:", 5) == 0) {
        return driver_strdup(path);
    }
    size_t raw_len = strlen(path);
    char *norm = (char *)malloc(raw_len + 2u);
    if (!norm) return NULL;
    for (size_t i = 0; i < raw_len; ++i) {
        norm[i] = (path[i] == '\\') ? '/' : path[i];
    }
    norm[raw_len] = '\0';

    bool is_unc = raw_len >= 2 && norm[0] == '/' && norm[1] == '/';
    bool is_win_drive = raw_len >= 2 && isalpha((unsigned char)norm[0]) && norm[1] == ':';
    const char *src = norm;
    bool prepend_slash = false;
    if (is_unc) {
        src = norm + 2;
    } else if (is_win_drive || norm[0] != '/') {
        prepend_slash = true;
    }

    size_t src_len = strlen(src);
    size_t max_out = 7u + 1u + src_len * 3u + 1u;
    char *out = (char *)malloc(max_out);
    if (!out) {
        free(norm);
        return NULL;
    }
    static const char hex[] = "0123456789ABCDEF";
    memcpy(out, "file://", 7u);
    size_t pos = 7u;
    size_t uri_idx = 0;
    if (prepend_slash) {
        out[pos++] = '/';
        uri_idx = 1;
    }
    for (size_t i = 0; i < src_len; ++i, ++uri_idx) {
        unsigned char b = (unsigned char)src[i];
        bool is_drive_colon = is_win_drive && uri_idx == 2 && b == ':';
        if (is_unreserved_or_slash(b) || is_drive_colon) {
            out[pos++] = (char)b;
        } else {
            out[pos++] = '%';
            out[pos++] = hex[(b >> 4) & 0x0F];
            out[pos++] = hex[b & 0x0F];
        }
    }
    out[pos] = '\0';
    free(norm);
    return out;
}

static int hex_val(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

char *driver_percent_decode(const char *input) {
    if (!input) return NULL;
    size_t len = strlen(input);
    char *out = (char *)malloc(len + 1u);
    if (!out) return NULL;
    size_t oi = 0;
    for (size_t i = 0; i < len; ) {
        if (input[i] == '%' && i + 2 < len) {
            int hi = hex_val(input[i + 1]);
            int lo = hex_val(input[i + 2]);
            if (hi >= 0 && lo >= 0) {
                out[oi++] = (char)((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        out[oi++] = input[i++];
    }
    out[oi] = '\0';
    return out;
}
