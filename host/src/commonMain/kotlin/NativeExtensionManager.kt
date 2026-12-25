package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.asException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

public const val ECHO_NATIVE_ABI_VERSION: String = "echo-0.0.1-kt2.5.0-cmp1.14.0"

public sealed interface AbiCompatibilityResult {
    public data object Compatible : AbiCompatibilityResult

    public data class Incompatible(
        public val expectedAbi: String,
        public val actualAbi: String?,
        public val message: String,
    ) : AbiCompatibilityResult
}

public fun checkAbiCompatibility(
    manifest: EchoManifest,
    hostAbiVersion: String = ECHO_NATIVE_ABI_VERSION,
): AbiCompatibilityResult {
    if (manifest.runtime != EchoRuntimeKind.Native) return AbiCompatibilityResult.Compatible
    val actual = manifest.abiVersion
    return if (actual == hostAbiVersion) {
        AbiCompatibilityResult.Compatible
    } else {
        AbiCompatibilityResult.Incompatible(
            expectedAbi = hostAbiVersion,
            actualAbi = actual,
            message = "Update required for Echo v${manifest.minEchoVersion} (host ABI '$hostAbiVersion', extension ABI '${actual ?: "missing"}')",
        )
    }
}

public interface NativeExtensionLoader {
    public suspend fun loadBundle(archive: EchoPackageArchive): EchoBundle
}

public class NativeExtensionManager(
    private val hostAbiVersion: String = ECHO_NATIVE_ABI_VERSION,
    private val loader: NativeExtensionLoader? = null,
    private val echoVersion: String = "0.0.1",
) {
    private val lock = Mutex()
    private val instances = linkedMapOf<String, EchoRuntimeInstance<FeedItem>>()
    private val loadingIds = hashSetOf<String>()

    public suspend fun activeExtensions(): List<EchoRuntimeInstance<FeedItem>> =
        lock.withLock { instances.values.toList() }

    public suspend fun get(id: String): EchoRuntimeInstance<FeedItem>? =
        lock.withLock { instances[id] }

    public suspend fun loadBundle(
        manifest: EchoManifest,
        bundle: EchoBundle,
        servicesFactory: (ExtensionInfo) -> EchoHostServices,
        enabledIds: Set<String> = manifest.extensions.map { it.id }.toSet(),
        startImmediately: Boolean = true,
    ): List<EchoRuntimeInstance<FeedItem>> {
        when (val compat = checkAbiCompatibility(manifest, hostAbiVersion)) {
            is AbiCompatibilityResult.Incompatible -> throw EchoError.Custom(
                code = "abi-mismatch",
                message = compat.message,
            ).asException()
            AbiCompatibilityResult.Compatible -> Unit
        }
        val targets = manifest.extensions.filter { it.id in enabledIds }
        val seenIds = hashSetOf<String>()
        for ((val id) in targets) {
            require(seenIds.add(id)) {
                "Duplicate native extension '$id' declared in manifest.json"
            }
        }
        val registeredIds = bundle.registeredIds()
        for (entry in targets) {
            if (entry.id !in registeredIds) {
                throw EchoError.Custom(
                    code = "extension-id-mismatch",
                    message = "Native extension '${entry.id}' declared in manifest.json was not found in EchoBundle",
                ).asException()
            }
        }
        if (targets.isEmpty()) return emptyList()

        val targetIds = targets.map { it.id }
        lock.withLock {
            for (id in targetIds) {
                require(instances[id] == null) { "Native extension '$id' is already loaded" }
                require(id !in loadingIds) { "Native extension '$id' is already loading" }
            }
            loadingIds.addAll(targetIds)
        }

        val created = mutableListOf<Pair<String, EchoRuntimeInstance<FeedItem>>>()
        val started = mutableListOf<EchoRuntimeInstance<FeedItem>>()
        try {
            for (entry in targets) {
                val info = ExtensionInfo(
                    id = entry.id,
                    packageId = manifest.packageId,
                    name = entry.name,
                    version = manifest.version,
                    echoVersion = echoVersion,
                    platform = currentHostPlatform(),
                    runtime = RuntimeTier.Native,
                )
                val instance = bundle.createRuntime(entry.id, servicesFactory(info))
                    ?: throw EchoError.Custom(
                        code = "extension-id-mismatch",
                        message = "Native extension '${entry.id}' declared in manifest.json could not be created from EchoBundle",
                    ).asException()
                created += entry.id to instance
                if (startImmediately) {
                    instance.start()
                    started += instance
                }
            }
            lock.withLock {
                for ([id, instance] in created) {
                    instances[id] = instance
                }
            }
            return created.map { it.second }
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                for (instance in started.asReversed()) {
                    try {
                        instance.stop()
                    } catch (_: Throwable) {
                    }
                }
            }
            throw error
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    loadingIds.removeAll(targetIds)
                }
            }
        }
    }

    public suspend fun loadRuntime(
        manifest: EchoManifest,
        entry: EchoExtensionEntry,
        servicesFactory: (ExtensionInfo) -> EchoHostServices,
        runtimeFactory: (EchoHostServices) -> EchoRuntimeInstance<FeedItem>,
        startImmediately: Boolean = true,
    ): EchoRuntimeInstance<FeedItem> {
        when (val compat = checkAbiCompatibility(manifest, hostAbiVersion)) {
            is AbiCompatibilityResult.Incompatible -> throw EchoError.Custom(
                code = "abi-mismatch",
                message = compat.message,
            ).asException()
            AbiCompatibilityResult.Compatible -> Unit
        }
        lock.withLock {
            require(instances[entry.id] == null) { "Native extension '${entry.id}' is already loaded" }
            require(entry.id !in loadingIds) { "Native extension '${entry.id}' is already loading" }
            loadingIds.add(entry.id)
        }
        var started: EchoRuntimeInstance<FeedItem>? = null
        try {
            val info = ExtensionInfo(
                id = entry.id,
                packageId = manifest.packageId,
                name = entry.name,
                version = manifest.version,
                echoVersion = echoVersion,
                platform = currentHostPlatform(),
                runtime = RuntimeTier.Native,
            )
            val instance = runtimeFactory(servicesFactory(info))
            if (startImmediately) {
                instance.start()
                started = instance
            }
            lock.withLock {
                instances[entry.id] = instance
            }
            return instance
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                try {
                    started?.stop()
                } catch (_: Throwable) {
                }
            }
            throw error
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    loadingIds.remove(entry.id)
                }
            }
        }
    }

    public suspend fun loadPackage(
        archive: EchoPackageArchive,
        servicesFactory: (ExtensionInfo) -> EchoHostServices,
        enabledIds: Set<String> = archive.manifest.extensions.map { it.id }.toSet(),
        startImmediately: Boolean = true,
    ): List<EchoRuntimeInstance<FeedItem>> {
        when (val compat = checkAbiCompatibility(archive.manifest, hostAbiVersion)) {
            is AbiCompatibilityResult.Incompatible -> throw EchoError.Custom(
                code = "abi-mismatch",
                message = compat.message,
            ).asException()
            AbiCompatibilityResult.Compatible -> Unit
        }
        val activeLoader = loader ?: throw EchoError.NotSupported.asException(
            "Native extension runtime loader is not configured on this host",
        )
        val bundle = activeLoader.loadBundle(archive)
        return loadBundle(archive.manifest, bundle, servicesFactory, enabledIds, startImmediately)
    }

    public suspend fun unload(id: String) {
        val instance = lock.withLock { instances.remove(id) } ?: return
        withContext(NonCancellable) {
            instance.stop()
        }
    }
}
