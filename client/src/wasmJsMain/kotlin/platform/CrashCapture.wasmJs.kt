@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlinx.serialization.builtins.ListSerializer

private const val WEB_PENDING_CRASHES_KEY: String = "echo_pending_crashes_v1"

@JsFun(
    """(storageKey, appVersion) => {
        if (typeof window === 'undefined' || window.__echoCrashHookInstalled) return;
        window.__echoCrashHookInstalled = true;
        const append = (header, title, details) => {
            try {
                if (typeof localStorage === 'undefined') return;
                const raw = localStorage.getItem(storageKey);
                const list = raw ? JSON.parse(raw) : [];
                if (!Array.isArray(list)) return;
                list.push({
                    createdAtMs: Date.now(),
                    header: header,
                    title: String(title || header).slice(0, 512),
                    details: String(details || title || header).slice(0, 65536),
                    platform: 'WebAssembly',
                    appVersion: appVersion,
                    threadName: 'main'
                });
                while (list.length > 20) list.shift();
                localStorage.setItem(storageKey, JSON.stringify(list));
            } catch (_) {}
        };
        window.addEventListener('error', (event) => {
            const err = event && event.error;
            const title = (event && event.message) || (err && err.message) || 'Unhandled browser error';
            const location = event && event.filename ? (event.filename + ':' + event.lineno + ':' + event.colno) : '';
            const stack = (err && err.stack) ? String(err.stack) : '';
            const details = [title, location, stack].filter(Boolean).join('\n\n');
            append('App Crash', title, details);
        });
        window.addEventListener('unhandledrejection', (event) => {
            const reason = event && event.reason;
            const title = (reason && reason.message) ? String(reason.message) : String(reason || 'Unhandled promise rejection');
            const stack = (reason && reason.stack) ? String(reason.stack) : title;
            append('App Crash', title, stack);
        });
    }""",
)
private external fun jsInstallWebCrashHandler(storageKey: String, appVersion: String)

@JsFun(
    """(storageKey) => {
        try {
            if (typeof localStorage === 'undefined') return '';
            const raw = localStorage.getItem(storageKey) || '';
            if (raw) localStorage.removeItem(storageKey);
            return raw;
        } catch (_) {
            return '';
        }
    }""",
)
private external fun jsDrainWebPendingCrashes(storageKey: String): String

actual fun installFatalCrashHandler() {
    jsInstallWebCrashHandler(WEB_PENDING_CRASHES_KEY, ECHO_APP_VERSION)
}

actual suspend fun drainPendingCrashRecords(): List<PendingCrashRecord> {
    val raw = jsDrainWebPendingCrashes(WEB_PENDING_CRASHES_KEY).trim()
    if (raw.isEmpty()) return emptyList()
    return runCatching {
        PendingCrashJson.decodeFromString(ListSerializer(PendingCrashRecord.serializer()), raw)
    }.getOrDefault(emptyList())
}
