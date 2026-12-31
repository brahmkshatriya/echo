#ifndef DRIVER_AUDIO_INFO_H
#define DRIVER_AUDIO_INFO_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

const char *driver_normalize_audio_codec(const char *mime_type, const char *codec_tag, const char *uri);
bool driver_is_lossless_codec(const char *codec, const char *mime_type);
bool driver_is_manifest_mime(const char *mime_type);
int driver_estimate_bitrate_bps(int64_t byte_count, int64_t duration_ms);

/* Converts local filesystem path to percent-encoded file:// URI. Caller frees result. */
char *driver_local_path_to_file_uri(const char *path);
/* Percent-decodes minimal %XX sequences. Caller frees result. */
char *driver_percent_decode(const char *input);

#endif
