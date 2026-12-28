package dev.brahmkshatriya.echo.offline.source

import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.core.net.toUri
import dev.brahmkshatriya.echo.offline.MusicRoot
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

private const val MAX_ANDROID_SAF_WATCH_CURSORS = 48
private const val ANDROID_SAF_CURSOR_REFRESH_DEBOUNCE_MS = 600L

private val SAF_WATCH_PROJECTION = arrayOf(
    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE,
)

private data class WatchedSafCursor(
    val cursor: Cursor,
    val observer: ContentObserver,
)

private class AndroidSafWatchHandles(
    private val context: Context,
) {
    private val lock = Any()
    private val cursors = mutableListOf<WatchedSafCursor>()
    private val resolverObservers = mutableListOf<ContentObserver>()
    private var closed = false

    fun attachAll(
        roots: List<MusicRoot>,
        handler: Handler,
        onRootChanged: (String) -> Unit,
    ) {
        val nextCursors = mutableListOf<WatchedSafCursor>()
        val nextResolverObservers = mutableListOf<ContentObserver>()
        var remainingCursorBudget = MAX_ANDROID_SAF_WATCH_CURSORS

        for (root in roots) {
            val treeUri = runCatching { root.uri.toUri() }.getOrNull() ?: continue
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            attachTreeResolverObservers(
                treeUri = treeUri,
                rootDocId = rootDocId,
                handler = handler,
                outObservers = nextResolverObservers,
                onChanged = { onRootChanged(root.id) },
            )
            if (remainingCursorBudget > 0) {
                val opened = openDirectoryCursorsBreadthFirst(
                    treeUri = treeUri,
                    rootDocId = rootDocId,
                    maxCursors = remainingCursorBudget,
                    handler = handler,
                    onChanged = { onRootChanged(root.id) },
                )
                remainingCursorBudget -= opened.size
                nextCursors += opened
            }
        }

        val staleCursors: List<WatchedSafCursor>
        val staleObservers: List<ContentObserver>
        synchronized(lock) {
            if (closed) {
                staleCursors = nextCursors
                staleObservers = nextResolverObservers
            } else {
                staleCursors = cursors.toList()
                staleObservers = resolverObservers.toList()
                cursors.clear()
                cursors += nextCursors
                resolverObservers.clear()
                resolverObservers += nextResolverObservers
            }
        }
        releaseHandles(staleCursors, staleObservers)
    }

    fun closeAll() {
        val toCloseCursors: List<WatchedSafCursor>
        val toUnregisterObservers: List<ContentObserver>
        synchronized(lock) {
            closed = true
            toCloseCursors = cursors.toList()
            toUnregisterObservers = resolverObservers.toList()
            cursors.clear()
            resolverObservers.clear()
        }
        releaseHandles(toCloseCursors, toUnregisterObservers)
    }

    private fun attachTreeResolverObservers(
        treeUri: Uri,
        rootDocId: String,
        handler: Handler,
        outObservers: MutableList<ContentObserver>,
        onChanged: () -> Unit,
    ) {
        val resolver = context.contentResolver
        val uris = listOf(
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId),
            DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId),
        )
        for (uri in uris) {
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) = onChanged()
                override fun onChange(selfChange: Boolean, uri: Uri?) = onChanged()
            }
            val registered = runCatching {
                resolver.registerContentObserver(uri, true, observer)
                true
            }.getOrDefault(false)
            if (registered) {
                outObservers += observer
            }
        }
    }

    /**
     * Keeps lightweight SAF `DirectoryCursor`s open (with `registerContentObserver`) so Android's
     * `ExternalStorageProvider` keeps its privileged kernel `FileObserver` active for watched
     * directories without requiring `READ_MEDIA_AUDIO`. Closing the cursors stops observation.
     */
    private fun openDirectoryCursorsBreadthFirst(
        treeUri: Uri,
        rootDocId: String,
        maxCursors: Int,
        handler: Handler,
        onChanged: () -> Unit,
    ): List<WatchedSafCursor> {
        val resolver = context.contentResolver
        val opened = mutableListOf<WatchedSafCursor>()
        val queue = ArrayDeque<String>()
        val seen = hashSetOf<String>()
        queue.addLast(rootDocId)
        seen += rootDocId

        while (queue.isNotEmpty() && opened.size < maxCursors) {
            val dirDocId = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)
            val cursor = runCatching {
                resolver.query(childrenUri, SAF_WATCH_PROJECTION, null, null, null)
            }.getOrNull() ?: continue

            val childDirs = extractChildDirectoryIds(cursor)
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) = onChanged()
                override fun onChange(selfChange: Boolean, uri: Uri?) = onChanged()
            }
            val registered = runCatching {
                cursor.registerContentObserver(observer)
                true
            }.getOrDefault(false)
            if (registered) {
                opened += WatchedSafCursor(cursor = cursor, observer = observer)
            } else {
                closeCursorQuietly(cursor)
            }

            for (childId in childDirs) {
                if (opened.size + queue.size >= maxCursors) break
                if (seen.add(childId)) queue.addLast(childId)
            }
        }
        return opened
    }

    private fun extractChildDirectoryIds(cursor: Cursor): List<String> {
        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        if (idIdx < 0 || mimeIdx < 0) return emptyList()
        val result = mutableListOf<String>()
        try {
            if (!cursor.moveToFirst()) return emptyList()
            do {
                val mime = cursor.getString(mimeIdx)
                if (mime != DocumentsContract.Document.MIME_TYPE_DIR) continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                if (name != null && name.startsWith(".")) continue
                val docId = cursor.getString(idIdx)
                if (!docId.isNullOrBlank()) result += docId
            } while (cursor.moveToNext())
        } catch (_: Throwable) {
        }
        return result
    }

    private fun releaseHandles(
        cursorsToClose: List<WatchedSafCursor>,
        observersToUnregister: List<ContentObserver>,
    ) {
        val resolver = context.contentResolver
        for (observer in observersToUnregister) {
            try {
                resolver.unregisterContentObserver(observer)
            } catch (_: Throwable) {
            }
        }
        for (entry in cursorsToClose) {
            try {
                entry.cursor.unregisterContentObserver(entry.observer)
            } catch (_: Throwable) {
            }
            closeCursorQuietly(entry.cursor)
        }
    }

    private fun closeCursorQuietly(cursor: Cursor) {
        try {
            cursor.close()
        } catch (_: Throwable) {
        }
    }
}

internal fun observeAndroidSafMusicRoots(roots: List<MusicRoot>): Flow<String?> {
    val context = OfflineAndroid.contextOrNull() ?: return emptyFlow()
    if (roots.isEmpty()) return emptyFlow()

    return callbackFlow {
        val handles = AndroidSafWatchHandles(context)
        val handler = Handler(Looper.getMainLooper())
        val refreshSignals = Channel<Unit>(Channel.CONFLATED)

        val notifyRootChanged: (String) -> Unit = { rootId ->
            trySend(rootId)
            refreshSignals.trySend(Unit)
        }

        val managerJob = launch(Dispatchers.IO) {
            try {
                handles.attachAll(roots, handler, notifyRootChanged)
                for (ignored in refreshSignals) {
                    delay(ANDROID_SAF_CURSOR_REFRESH_DEBOUNCE_MS.milliseconds)
                    while (refreshSignals.tryReceive().isSuccess) {
                        // Drain coalesced refreshes before re-attaching directory cursors.
                    }
                    handles.attachAll(roots, handler, notifyRootChanged)
                }
            } finally {
                handles.closeAll()
            }
        }

        awaitClose {
            handles.closeAll()
            refreshSignals.close()
            managerJob.cancel()
        }
    }
}
