@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.extensions.kmplayer

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal actual suspend fun clearKmPlayerMediaCache(cacheName: String): KmCacheClearResult =
    suspendCancellableCoroutine { cont ->
        val browserName = "kmplayer-$cacheName-v1"
        clearBrowserMediaCache(browserName) { count, bytes, supported ->
            if (cont.isActive) {
                cont.resume(
                    KmCacheClearResult(
                        deletedFiles = count,
                        freedBytes = bytes.toLong().coerceAtLeast(0L),
                        supported = supported,
                    ),
                )
            }
        }
    }

@Suppress("UNUSED_PARAMETER")
private fun clearBrowserMediaCache(cacheName: String, done: (Int, Double, Boolean) -> Unit): Unit = js("""(() => {
    (async () => {
        if (!('caches' in globalThis)) return done(0, 0, false);
        if (!(await caches.has(cacheName))) return done(0, 0, true);
        let usageBefore = null;
        try {
            const est = await navigator.storage?.estimate?.();
            if (typeof est?.usage === 'number') usageBefore = est.usage;
        } catch (_) {}
        const cache = await caches.open(cacheName);
        const keys = await cache.keys();
        let bytes = 0;
        for (const req of keys) {
            const res = await cache.match(req);
            if (res) {
                const len = Number(res.headers.get('content-length'));
                if (Number.isFinite(len) && len > 0) bytes += len;
            }
        }
        await caches.delete(cacheName);
        if (bytes === 0 && usageBefore !== null) {
            try {
                const estAfter = await navigator.storage?.estimate?.();
                if (typeof estAfter?.usage === 'number' && usageBefore > estAfter.usage) {
                    bytes = usageBefore - estAfter.usage;
                }
            } catch (_) {}
        }
        done(keys.length, bytes, true);
    })().catch(() => done(0, 0, false));
})()""")
