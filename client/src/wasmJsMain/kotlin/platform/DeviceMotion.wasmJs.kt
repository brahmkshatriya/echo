@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect

private object BrowserMotionPermission {
    val status = mutableStateOf(initialMotionPermission())
    val requesting = mutableStateOf(false)
    val sensorAvailable = mutableStateOf<Boolean?>(null)

    init {
        if (status.value == "checking") queryMotionPermission { status.value = it }
    }

    fun request() {
        if (requesting.value) return
        requesting.value = true
        requestMotionPermission { result ->
            status.value = result
            requesting.value = false
        }
    }
}

@Composable
internal actual fun deviceMotionAccess(): DeviceMotionAccess {
    val status by BrowserMotionPermission.status
    val requesting by BrowserMotionPermission.requesting
    val sensorAvailable by BrowserMotionPermission.sensorAvailable
    DisposableEffect(status) {
        val stop = if (status == "granted" && sensorAvailable == null) {
            detectMotionSensor { BrowserMotionPermission.sensorAvailable.value = it }
        } else null
        onDispose { stop?.invoke() }
    }
    return when (status) {
        "granted" -> DeviceMotionAccess(
            granted = sensorAvailable == true,
            supported = sensorAvailable == true
        )

        "prompt" -> DeviceMotionAccess(
            granted = false,
            requestPermission = if (requesting) null else BrowserMotionPermission::request,
        )

        "denied" -> DeviceMotionAccess(
            granted = false,
            explanation = "Allow motion access in your browser settings to use these effects.",
        )

        "insecure" -> DeviceMotionAccess(
            granted = false,
            supported = false,
            explanation = "Motion effects require an HTTPS connection.",
        )

        else -> DeviceMotionAccess(granted = false, supported = false)
    }
}

@Composable
internal actual fun rememberDeviceMotion(enabled: Boolean): State<DeviceMotion> {
    val motion = remember { mutableStateOf(DeviceMotion()) }
    LifecycleResumeEffect(enabled) {
        val filter = DeviceMotionFilter()
        motion.value = DeviceMotion()
        val stop = if (enabled) observeDeviceMotion(
            onSample = { x, y, z, seconds, rotation ->
                filter.update(x.toFloat(), y.toFloat(), z.toFloat(), seconds, rotation)
                    ?.let { motion.value = it }
            },
            onReset = {
                filter.reset()
                motion.value = DeviceMotion()
            },
        ) else null
        onPauseOrDispose { stop?.invoke() }
    }
    return motion
}

@JsFun(
    """() => {
        if (!window.isSecureContext) return 'insecure';
        if (typeof window.DeviceMotionEvent !== 'function') return 'unavailable';
        const policy = document.permissionsPolicy || document.featurePolicy;
        if (policy && (!policy.allowsFeature('accelerometer') || !policy.allowsFeature('gyroscope'))) return 'unavailable';
        return 'checking';
    }"""
)
private external fun initialMotionPermission(): String

@JsFun(
    """(onResult) => {
        const canRequest = typeof DeviceMotionEvent.requestPermission === 'function';
        Promise.resolve().then(() => Promise.all(['accelerometer', 'gyroscope'].map(name =>
            navigator.permissions.query({ name })
        ))).then(permissions => {
            if (permissions.some(permission => permission.state === 'denied')) onResult('denied');
            else if (permissions.every(permission => permission.state === 'granted')) onResult('granted');
            else onResult(canRequest ? 'prompt' : 'denied');
        }, () => onResult(canRequest ? 'prompt' : 'granted'));
    }"""
)
private external fun queryMotionPermission(onResult: (String) -> Unit)

@JsFun(
    """(onResult) => {
        let timer = null;
        const stopWaiting = () => { clearTimeout(timer); timer = null; };
        const visible = () => document.visibilityState === 'visible' && document.hasFocus();
        const stop = () => {
            stopWaiting();
            window.removeEventListener('devicemotion', onMotion);
            window.removeEventListener('focus', sync);
            window.removeEventListener('blur', sync);
            document.removeEventListener('visibilitychange', sync);
        };
        const finish = available => { stop(); onResult(available); };
        const onMotion = ({accelerationIncludingGravity: a}) => {
            if (a && [a.x, a.y, a.z].every(Number.isFinite)) finish(true);
        };
        const sync = () => {
            if (!visible()) stopWaiting();
            else if (timer === null) timer = setTimeout(() => finish(false), 1500);
        };
        // A browser may expose DeviceMotionEvent even when it has no sensor to read.
        window.addEventListener('devicemotion', onMotion, { passive: true });
        window.addEventListener('focus', sync);
        window.addEventListener('blur', sync);
        document.addEventListener('visibilitychange', sync);
        sync();
        return stop;
    }"""
)
private external fun detectMotionSensor(onResult: (Boolean) -> Unit): () -> Unit

@JsFun(
    """(onResult) => {
        // Called directly from the button, while the browser's user activation is still valid.
        try {
            if (typeof window.DeviceMotionEvent?.requestPermission !== 'function') {
                onResult('granted');
            } else {
                DeviceMotionEvent.requestPermission().then(
                    result => onResult(result === 'granted' ? 'granted' : 'denied'),
                    () => onResult('denied')
                );
            }
        } catch (_) { onResult('denied'); }
    }"""
)
private external fun requestMotionPermission(onResult: (String) -> Unit)

@JsFun(
    """(onSample, onReset) => {
        let active = true;
        let attached = false;
        let last = -Infinity;
        const onMotion = event => {
            if (!active || !attached) return;
            const a = event.accelerationIncludingGravity;
            if (!a || ![a.x, a.y, a.z].every(v => typeof v === 'number' && Number.isFinite(v))) return;
            const now = performance.now();
            // Allow a little event-timing jitter when downsampling 60/120 Hz browser events.
            if (now - last < 32) return;
            last = now;
            const angle = screen.orientation?.angle ?? window.orientation ?? 0;
            const rotation = ((Math.round(angle) % 360) + 360) % 360;
            onSample(a.x / 9.80665, a.y / 9.80665, a.z / 9.80665, now / 1000, rotation);
        };
        const sync = () => {
            const visible = active && document.visibilityState === 'visible' && document.hasFocus();
            if (visible === attached) return;
            attached = visible;
            last = -Infinity;
            onReset();
            if (attached) window.addEventListener('devicemotion', onMotion, { passive: true });
            else window.removeEventListener('devicemotion', onMotion);
        };
        document.addEventListener('visibilitychange', sync);
        window.addEventListener('focus', sync);
        window.addEventListener('blur', sync);
        sync();
        return () => {
            active = false;
            sync();
            document.removeEventListener('visibilitychange', sync);
            window.removeEventListener('focus', sync);
            window.removeEventListener('blur', sync);
        };
    }"""
)
private external fun observeDeviceMotion(
    onSample: (Double, Double, Double, Double, Int) -> Unit,
    onReset: () -> Unit,
): () -> Unit
