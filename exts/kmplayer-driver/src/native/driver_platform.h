#ifndef DRIVER_PLATFORM_H
#define DRIVER_PLATFORM_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <winsock2.h>
#include <windows.h>
typedef SOCKET driver_sock_t;
#define DRIVER_INVALID_SOCK INVALID_SOCKET
typedef CRITICAL_SECTION driver_mutex_t;
typedef CONDITION_VARIABLE driver_cond_t;
typedef HANDLE driver_thread_t;
#else
#include <pthread.h>
typedef int driver_sock_t;
#define DRIVER_INVALID_SOCK (-1)
typedef pthread_mutex_t driver_mutex_t;
typedef pthread_cond_t driver_cond_t;
typedef pthread_t driver_thread_t;
#endif

#define DRIVER_MAX_FRAME_BYTES (64u * 1024u * 1024u)

typedef struct {
    char *name;
    char *value;
} driver_header_t;

typedef struct {
    driver_header_t *items;
    size_t count;
} driver_headers_t;

void driver_headers_free(driver_headers_t *h);
bool driver_headers_add(driver_headers_t *h, const char *name, const char *value);

/* Threading & synchronization */
void driver_mutex_init(driver_mutex_t *m);
void driver_mutex_destroy(driver_mutex_t *m);
void driver_mutex_lock(driver_mutex_t *m);
void driver_mutex_unlock(driver_mutex_t *m);

void driver_cond_init(driver_cond_t *c);
void driver_cond_destroy(driver_cond_t *c);
void driver_cond_signal(driver_cond_t *c);
void driver_cond_broadcast(driver_cond_t *c);
void driver_cond_wait_ms(driver_cond_t *c, driver_mutex_t *m, uint32_t timeout_ms);

typedef void (*driver_thread_fn)(void *arg);
bool driver_thread_create(driver_thread_t *t, driver_thread_fn fn, void *arg);
void driver_thread_join(driver_thread_t t);

/* Time & OS */
int64_t driver_monotonic_ms(void);
void driver_sleep_ms(uint32_t ms);
void driver_platform_init(void);
const char *driver_platform_name(void);
int driver_current_pid(void);
bool driver_is_pid_alive(int pid);
void driver_trim_heap(void);
const char *driver_getenv(const char *name);
bool driver_fs_file_size(const char *path, int64_t *out_size);

/* Framing TCP client socket */
driver_sock_t driver_tcp_connect_loopback(int port);
void driver_sock_close(driver_sock_t s);
int driver_sock_read_some(driver_sock_t s, uint8_t *buf, size_t len);
bool driver_sock_write_all(driver_sock_t s, const uint8_t *buf, size_t len);
/* Returns 1 on frame read, 0 on clean EOF, -1 on protocol/IO error. */
int driver_sock_read_frame(driver_sock_t s, uint8_t **out_data, size_t *out_len);
bool driver_sock_write_frame(driver_sock_t s, const uint8_t *data, size_t len);

/* Portable ASCII case-insensitive helpers */
int driver_strcasecmp(const char *a, const char *b);
int driver_strncasecmp(const char *a, const char *b, size_t n);
char *driver_strdup(const char *s);

#endif
