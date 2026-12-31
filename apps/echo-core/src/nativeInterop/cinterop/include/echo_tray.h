#ifndef ECHO_CORE_TRAY_H
#define ECHO_CORE_TRAY_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

int echo_tray_supported(void);
void *echo_tray_create(
    const char *title,
    const char *tooltip,
    const unsigned char *pixels,
    int width,
    int height,
    int stride,
    char **error_message);
int echo_tray_update(
    void *tray,
    const char *title,
    const char *tooltip,
    const unsigned char *pixels,
    int width,
    int height,
    int stride,
    char **error_message);
void echo_tray_menu_clear(void *tray);
int echo_tray_menu_add(
    void *tray,
    int parent_id,
    int item_id,
    int item_type,
    const char *label,
    int enabled,
    int checked);
int echo_tray_menu_commit(void *tray);
/* Event types: 1 activate, 2 secondary activate, 3 context request, 4 menu item. */
int echo_tray_poll(void *tray, int *event_type, int *item_id);
/* Blocks via poll(2) until D-Bus input arrives or echo_tray_wake/destroy is called.
 * Returns 1 when D-Bus is readable, 0 on timeout/wake, or -1 on bus disconnect/error. */
int echo_tray_wait_events(void *tray, int timeout_ms);
void echo_tray_wake(void *tray);
void echo_tray_destroy(void *tray);
void echo_tray_free_string(char *value);

/* Installs async-signal-safe SIGINT/SIGTERM self-pipe handlers for clean daemon shutdown.
 * Returns 1 on success, 0 on failure. */
int echo_core_shutdown_signal_start(void);
/* Blocks in poll(2) until SIGINT/SIGTERM arrives or echo_core_shutdown_signal_stop() is called.
 * Returns the signal number (> 0) if signaled, or 0 when stopped. */
int echo_core_shutdown_signal_wait(void);
/* Wakes any waiter, restores previous handlers, and releases the internal pipes. */
void echo_core_shutdown_signal_stop(void);

#ifdef __cplusplus
}
#endif

#endif
