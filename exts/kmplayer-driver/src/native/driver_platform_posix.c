#ifndef _WIN32

#define _GNU_SOURCE
#include "driver_platform.h"

#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

typedef struct {
    driver_thread_fn fn;
    void *arg;
} posix_thread_start_t;

static void *posix_thread_trampoline(void *p) {
    posix_thread_start_t *st = (posix_thread_start_t *)p;
    driver_thread_fn fn = st->fn;
    void *arg = st->arg;
    free(st);
    fn(arg);
    return NULL;
}

void driver_mutex_init(driver_mutex_t *m) { pthread_mutex_init(m, NULL); }
void driver_mutex_destroy(driver_mutex_t *m) { pthread_mutex_destroy(m); }
void driver_mutex_lock(driver_mutex_t *m) { pthread_mutex_lock(m); }
void driver_mutex_unlock(driver_mutex_t *m) { pthread_mutex_unlock(m); }

void driver_cond_init(driver_cond_t *c) {
    pthread_condattr_t attr;
    pthread_condattr_init(&attr);
    pthread_condattr_setclock(&attr, CLOCK_MONOTONIC);
    pthread_cond_init(c, &attr);
    pthread_condattr_destroy(&attr);
}

void driver_cond_destroy(driver_cond_t *c) { pthread_cond_destroy(c); }
void driver_cond_signal(driver_cond_t *c) { pthread_cond_signal(c); }
void driver_cond_broadcast(driver_cond_t *c) { pthread_cond_broadcast(c); }

void driver_cond_wait_ms(driver_cond_t *c, driver_mutex_t *m, uint32_t timeout_ms) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    ts.tv_sec += (time_t)(timeout_ms / 1000u);
    ts.tv_nsec += (long)(timeout_ms % 1000u) * 1000000L;
    if (ts.tv_nsec >= 1000000000L) {
        ts.tv_sec += 1;
        ts.tv_nsec -= 1000000000L;
    }
    pthread_cond_timedwait(c, m, &ts);
}

bool driver_thread_create(driver_thread_t *t, driver_thread_fn fn, void *arg) {
    posix_thread_start_t *st = (posix_thread_start_t *)malloc(sizeof(*st));
    if (!st) return false;
    st->fn = fn;
    st->arg = arg;
    if (pthread_create(t, NULL, posix_thread_trampoline, st) != 0) {
        free(st);
        return false;
    }
    return true;
}

void driver_thread_join(driver_thread_t t) {
    pthread_join(t, NULL);
}

int64_t driver_monotonic_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000 + (int64_t)(ts.tv_nsec / 1000000L);
}

void driver_sleep_ms(uint32_t ms) {
    struct timespec req;
    req.tv_sec = (time_t)(ms / 1000u);
    req.tv_nsec = (long)(ms % 1000u) * 1000000L;
    while (nanosleep(&req, &req) == -1 && errno == EINTR) {}
}

void driver_platform_init(void) {
    signal(SIGPIPE, SIG_IGN);
}

const char *driver_platform_name(void) {
    return "linux";
}

int driver_current_pid(void) {
    return (int)getpid();
}

bool driver_is_pid_alive(int pid) {
    if (pid <= 0) return false;
    return kill((pid_t)pid, 0) == 0 || errno == EPERM;
}

void driver_trim_heap(void) {
    typedef int (*malloc_trim_fn)(size_t);
    static int resolved = 0;
    static malloc_trim_fn fn = NULL;
    if (!resolved) {
        resolved = 1;
        fn = (malloc_trim_fn)dlsym(RTLD_DEFAULT, "malloc_trim");
    }
    if (fn) fn(0);
}

const char *driver_getenv(const char *name) {
    const char *v = getenv(name);
    return (v && v[0]) ? v : NULL;
}

bool driver_fs_file_size(const char *path, int64_t *out_size) {
    struct stat st;
    if (!path || stat(path, &st) != 0 || !S_ISREG(st.st_mode)) return false;
    if (out_size) *out_size = (int64_t)st.st_size;
    return true;
}

driver_sock_t driver_tcp_connect_loopback(int port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return DRIVER_INVALID_SOCK;
    int one = 1;
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons((uint16_t)port);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (connect(fd, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
        close(fd);
        return DRIVER_INVALID_SOCK;
    }
    return fd;
}

void driver_sock_close(driver_sock_t s) {
    if (s == DRIVER_INVALID_SOCK) return;
    shutdown(s, SHUT_RDWR);
    close(s);
}

int driver_sock_read_some(driver_sock_t s, uint8_t *buf, size_t len) {
    for (;;) {
        ssize_t n = read(s, buf, len);
        if (n < 0 && errno == EINTR) continue;
        if (n < 0) return -1;
        return (int)n;
    }
}

bool driver_sock_write_all(driver_sock_t s, const uint8_t *buf, size_t len) {
    size_t off = 0;
    while (off < len) {
        ssize_t n = write(s, buf + off, len - off);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return false;
        off += (size_t)n;
    }
    return true;
}

#endif
