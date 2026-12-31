@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.brahmkshatriya.echo.app.platform

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsString
import kotlin.js.Promise

@JsFun(
    """(accept, multiple, maxBytes) => new Promise((resolve, reject) => {
        if (typeof document === 'undefined') { resolve(null); return; }
        const input = document.createElement('input');
        input.type = 'file';
        input.multiple = multiple;
        if (accept) input.accept = accept;
        let settled = false;
        let reading = false;
        let cancelTimer = null;
        const cleanup = () => {
            if (cancelTimer !== null) {
                clearTimeout(cancelTimer);
                cancelTimer = null;
            }
            window.removeEventListener('focus', onFocus);
            input.removeEventListener('cancel', onCancel);
        };
        const finishResolve = (val) => {
            if (settled) return;
            settled = true;
            cleanup();
            resolve(val);
        };
        const finishReject = (err) => {
            if (settled) return;
            settled = true;
            cleanup();
            reject(err instanceof Error ? err : new Error(String(err)));
        };
        const onCancel = () => {
            if (!reading) finishResolve(null);
        };
        const onFocus = () => {
            if (cancelTimer !== null) clearTimeout(cancelTimer);
            cancelTimer = setTimeout(() => {
                if (!reading && (!input.files || input.files.length === 0)) {
                    finishResolve(null);
                }
            }, 600);
        };
        input.addEventListener('cancel', onCancel, { once: true });
        window.addEventListener('focus', onFocus);
        input.onchange = async () => {
            reading = true;
            if (cancelTimer !== null) {
                clearTimeout(cancelTimer);
                cancelTimer = null;
            }
            try {
                const files = input.files ? Array.from(input.files) : [];
                if (files.length === 0) { finishResolve(null); return; }
                const payload = [];
                for (const file of files) {
                    if (maxBytes > 0 && file.size > maxBytes) {
                        finishReject(new Error('File exceeds size limit: ' + file.name));
                        return;
                    }
                    const buf = new Uint8Array(await file.arrayBuffer());
                    let bin = '';
                    const chunk = 0x4000;
                    for (let i = 0; i < buf.length; i += chunk) {
                        const end = Math.min(i + chunk, buf.length);
                        const parts = new Array(end - i);
                        for (let j = i; j < end; j++) {
                            parts[j - i] = String.fromCharCode(buf[j]);
                        }
                        bin += parts.join('');
                    }
                    payload.push({ name: file.name, b64: btoa(bin) });
                }
                finishResolve(JSON.stringify(payload));
            } catch (err) {
                finishReject(err);
            }
        };
        input.click();
    })""",
)
internal external fun jsPickBrowserFiles(accept: String, multiple: Boolean, maxBytes: Int): Promise<JsString?>

@JsFun(
    """(fileName, mimeType, base64) => {
        if (typeof document === 'undefined' || typeof URL === 'undefined') return false;
        const bin = base64 ? atob(base64) : '';
        const bytes = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) {
            bytes[i] = bin.charCodeAt(i);
        }
        const blob = new Blob([bytes], { type: mimeType || 'application/octet-stream' });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = fileName;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        return true;
    }""",
)
internal external fun jsSaveBrowserBinaryFile(
    fileName: String,
    mimeType: String,
    base64: String,
): Boolean
