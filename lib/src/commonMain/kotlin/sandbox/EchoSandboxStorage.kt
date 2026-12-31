package dev.brahmkshatriya.echo.sandbox

import dev.brahmkshatriya.echo.dsl.EchoDatabase
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.InMemoryEchoDatabase
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.DbSchema
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Validates and normalizes a sandbox-relative storage path, rejecting NUL bytes, absolute paths,
 * Windows drive prefixes, and `..` traversal segments.
 */
public fun normalizeEchoStoragePath(path: String, allowEmpty: Boolean = false): String {
    require('\u0000' !in path) { "storage path must not contain NUL bytes" }
    val normalized = path.replace('\\', '/')
    require(!normalized.startsWith('/')) { "storage path must be relative: '$path'" }
    val segments = normalized.split('/').filter { it.isNotEmpty() && it != "." }
    require(segments.none { it == ".." }) { "storage path must not escape root: '$path'" }
    val first = segments.firstOrNull()
    require(first == null || !(first.length >= 2 && first[0].isLetter() && first[1] == ':')) {
        "storage path must not contain a drive prefix: '$path'"
    }
    if (!allowEmpty) {
        require(segments.isNotEmpty()) { "storage path must not be blank" }
    }
    return segments.joinToString("/")
}

/**
 * Shared thread-safe in-memory [EchoStorage] implementation backing both host default storage and
 * `EchoTestStorage`.
 */
public open class SandboxInMemoryEchoStorage(
    private val checkAllowed: () -> Unit = {},
) : EchoStorage {
    private val lock = Mutex()
    private val files = linkedMapOf<Pair<EchoStorage.StorageArea, String>, ByteArray>()
    private val databases = linkedMapOf<Pair<EchoStorage.StorageArea, String>, InMemoryEchoDatabase>()

    protected fun seedBytesInternal(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
        files[area to normalizeEchoStoragePath(path)] = bytes.copyOf()
    }

    override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? {
        checkAllowed()
        val clean = normalizeEchoStoragePath(path)
        return lock.withLock { files[area to clean]?.copyOf() }
    }

    override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
        checkAllowed()
        val clean = normalizeEchoStoragePath(path)
        lock.withLock { files[area to clean] = bytes.copyOf() }
    }

    override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean {
        checkAllowed()
        val clean = normalizeEchoStoragePath(path)
        val dirPrefix = "$clean/"
        return lock.withLock {
            var deleted = files.remove(area to clean) != null
            val childKeys = files.keys.filter { it.first == area && it.second.startsWith(dirPrefix) }
            for (key in childKeys) {
                if (files.remove(key) != null) deleted = true
            }
            deleted
        }
    }

    override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> {
        checkAllowed()
        val cleanDir = if (dir.isBlank()) "" else normalizeEchoStoragePath(dir, allowEmpty = true)
        val prefix = if (cleanDir.isEmpty()) "" else "$cleanDir/"
        return lock.withLock {
            if (cleanDir.isNotEmpty() && (area to cleanDir) in files) return@withLock emptyList()
            files.keys
                .filter { it.first == area && it.second.startsWith(prefix) }
                .map { it.second.removePrefix(prefix).substringBefore('/') }
                .distinct()
                .sorted()
        }
    }

    override suspend fun openDatabase(
        name: String,
        schema: DbSchema,
        area: EchoStorage.StorageArea,
    ): EchoDatabase {
        checkAllowed()
        val clean = validateSafeExtensionIdentifier(name, "databaseName")
        val existing: InMemoryEchoDatabase?
        val db = lock.withLock {
            existing = databases[area to clean]
            existing ?: InMemoryEchoDatabase(schema).also { databases[area to clean] = it }
        }
        if (existing != null) {
            db.ensureSchema(schema)
        }
        return db
    }

    /** Returns an immutable snapshot of all stored files keyed by `(area, path)`. */
    public suspend fun snapshot(): Map<Pair<EchoStorage.StorageArea, String>, ByteArray> =
        lock.withLock { files.mapValues { it.value.copyOf() } }

    /** Clears all stored files and databases across every [EchoStorage.StorageArea]. */
    public suspend fun clear() {
        lock.withLock {
            files.clear()
            databases.clear()
        }
    }
}
