package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.sandbox.SandboxInMemoryEchoStorage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public interface EchoSettingsStore {
    public suspend fun getAll(extensionId: String): Map<String, String>

    public suspend fun set(extensionId: String, key: String, encodedValue: String)

    public suspend fun remove(extensionId: String, key: String): Unit = Unit
}

public class InMemoryEchoSettingsStore : EchoSettingsStore {
    private val lock = Mutex()
    private val store = mutableMapOf<String, MutableMap<String, String>>()

    override suspend fun getAll(extensionId: String): Map<String, String> =
        lock.withLock { store[extensionId]?.toMap().orEmpty() }

    override suspend fun set(extensionId: String, key: String, encodedValue: String) {
        lock.withLock {
            store.getOrPut(extensionId) { linkedMapOf() }[key] = encodedValue
        }
    }

    override suspend fun remove(extensionId: String, key: String) {
        lock.withLock {
            store[extensionId]?.remove(key)
        }
    }
}

public fun interface EchoWebViewRunner {
    public suspend fun run(task: WebViewTask): WebViewResult
}

public object UnsupportedEchoWebViewRunner : EchoWebViewRunner {
    override suspend fun run(task: WebViewTask): WebViewResult {
        throw EchoError.NotSupported.asException("WebView authentication is not available in this host")
    }
}

public fun interface EchoMessageSink {
    public suspend fun show(extensionId: String, text: String, actionLabel: String?): Boolean
}

public object NoOpEchoMessageSink : EchoMessageSink {
    override suspend fun show(extensionId: String, text: String, actionLabel: String?): Boolean = false
}

public fun interface EchoEventSink {
    public suspend fun onEvent(extensionId: String, event: ExtensionEvent)
}

public object NoOpEchoEventSink : EchoEventSink {
    override suspend fun onEvent(extensionId: String, event: ExtensionEvent): Unit = Unit
}

public class InMemoryEchoStorage : SandboxInMemoryEchoStorage()
