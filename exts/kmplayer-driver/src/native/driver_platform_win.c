#ifdef _WIN32

#include "driver_platform.h"

#include <process.h>
#include <stdlib.h>
#include <string.h>
#include <ws2tcpip.h>

typedef struct {
    driver_thread_fn fn;
    void *arg;
} win_thread_start_t;

static unsigned __stdcall win_thread_trampoline(void *p) {
    win_thread_start_t *st = (win_thread_start_t *)p;
    driver_thread_fn fn = st->fn;
    void *arg = st->arg;
    free(st);
    fn(arg);
    return 0;
}

void driver_mutex_init(driver_mutex_t *m) { InitializeCriticalSection(m); }
void driver_mutex_destroy(driver_mutex_t *m) { DeleteCriticalSection(m); }
void driver_mutex_lock(driver_mutex_t *m) { EnterCriticalSection(m); }
void driver_mutex_unlock(driver_mutex_t *m) { LeaveCriticalSection(m); }

void driver_cond_init(driver_cond_t *c) { InitializeConditionVariable(c); }
void driver_cond_destroy(driver_cond_t *c) { (void)c; }
void driver_cond_signal(driver_cond_t *c) { WakeConditionVariable(c); }
void driver_cond_broadcast(driver_cond_t *c) { WakeAllConditionVariable(c); }
void driver_cond_wait_ms(driver_cond_t *c, driver_mutex_t *m, uint32_t timeout_ms) {
    SleepConditionVariableCS(c, m, (DWORD)timeout_ms);
}

bool driver_thread_create(driver_thread_t *t, driver_thread_fn fn, void *arg) {
    win_thread_start_t *st = (win_thread_start_t *)malloc(sizeof(*st));
    if (!st) return false;
    st->fn = fn;
    st->arg = arg;
    uintptr_t h = _beginthreadex(NULL, 0, win_thread_trampoline, st, 0, NULL);
    if (h == 0) {
        free(st);
        return false;
    }
    *t = (HANDLE)h;
    return true;
}

void driver_thread_join(driver_thread_t t) {
    if (!t) return;
    WaitForSingleObject(t, INFINITE);
    CloseHandle(t);
}

int64_t driver_monotonic_ms(void) { return (int64_t)GetTickCount64(); }
void driver_sleep_ms(uint32_t ms) { Sleep((DWORD)ms); }

void driver_platform_init(void) {
    WSADATA wsa;
    WSAStartup(MAKEWORD(2, 2), &wsa);
}

const char *driver_platform_name(void) { return "windows"; }
int driver_current_pid(void) { return (int)GetCurrentProcessId(); }

bool driver_is_pid_alive(int pid) {
    if (pid <= 0) return false;
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, (DWORD)pid);
    if (!h) return false;
    DWORD code = 0;
    BOOL ok = GetExitCodeProcess(h, &code);
    CloseHandle(h);
    return ok && code == STILL_ACTIVE;
}

void driver_trim_heap(void) {}

const char *driver_getenv(const char *name) {
    const char *v = getenv(name);
    return (v && v[0]) ? v : NULL;
}

bool driver_fs_file_size(const char *path, int64_t *out_size) {
    if (!path) return false;
    int need = MultiByteToWideChar(CP_UTF8, 0, path, -1, NULL, 0);
    if (need <= 0) return false;
    wchar_t *w = (wchar_t *)malloc((size_t)need * sizeof(wchar_t));
    if (!w) return false;
    MultiByteToWideChar(CP_UTF8, 0, path, -1, w, need);
    WIN32_FILE_ATTRIBUTE_DATA data;
    BOOL ok = GetFileAttributesExW(w, GetFileExInfoStandard, &data);
    free(w);
    if (!ok || (data.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0) return false;
    if (out_size) {
        *out_size = ((int64_t)data.nFileSizeHigh << 32) | (int64_t)data.nFileSizeLow;
    }
    return true;
}

driver_sock_t driver_tcp_connect_loopback(int port) {
    SOCKET s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    if (s == INVALID_SOCKET) return DRIVER_INVALID_SOCK;
    int one = 1;
    setsockopt(s, IPPROTO_TCP, TCP_NODELAY, (const char *)&one, sizeof(one));
    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons((uint16_t)port);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (connect(s, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
        closesocket(s);
        return DRIVER_INVALID_SOCK;
    }
    return s;
}

void driver_sock_close(driver_sock_t s) {
    if (s == DRIVER_INVALID_SOCK) return;
    shutdown(s, SD_BOTH);
    closesocket(s);
}

int driver_sock_read_some(driver_sock_t s, uint8_t *buf, size_t len) {
    int n = recv(s, (char *)buf, (int)len, 0);
    return n < 0 ? -1 : n;
}

bool driver_sock_write_all(driver_sock_t s, const uint8_t *buf, size_t len) {
    size_t off = 0;
    while (off < len) {
        int n = send(s, (const char *)(buf + off), (int)(len - off), 0);
        if (n <= 0) return false;
        off += (size_t)n;
    }
    return true;
}

#endif
