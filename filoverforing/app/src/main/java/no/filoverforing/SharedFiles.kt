package no.filoverforing

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns

/** En fil som telefonen deler. [path] er navnet Macen ser (kan inneholde mappenavn). */
data class SharedFile(val uri: Uri, val path: String, val size: Long)

/** Lista over filer som deles. Trådsikker, fordi serveren leser den fra andre tråder. */
object SharedFiles {
    private val files = mutableListOf<SharedFile>()

    @Synchronized
    fun all(): List<SharedFile> = files.toList()

    @Synchronized
    fun get(index: Int): SharedFile? = files.getOrNull(index)

    @Synchronized
    fun clear() = files.clear()

    @Synchronized
    private fun add(file: SharedFile) {
        if (files.none { it.uri == file.uri }) files.add(file)
    }

    /** Legger til enkeltfiler (fra filvelgeren eller «Del»-menyen). */
    fun addUris(context: Context, uris: List<Uri>) {
        val resolver = context.contentResolver
        for (uri in uris) {
            val (name, size) = nameAndSize(resolver, uri)
            add(SharedFile(uri, uniqueName(name), size))
        }
    }

    /** Legger til alt i en mappe, også undermapper. */
    fun addTree(context: Context, treeUri: Uri) {
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = queryName(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId))
            ?: "mappe"
        walk(resolver, treeUri, rootId, rootName)
    }

    private fun walk(resolver: ContentResolver, treeUri: Uri, docId: String, prefix: String) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val children = mutableListOf<Triple<String, String, Pair<String?, Long>>>()
        resolver.query(childrenUri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: id
                val mime = c.getString(2)
                val size = if (c.isNull(3)) -1L else c.getLong(3)
                children.add(Triple(id, name, mime to size))
            }
        }
        for ((id, name, info) in children.sortedBy { it.second.lowercase() }) {
            val (mime, size) = info
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                walk(resolver, treeUri, id, "$prefix/$name")
            } else {
                add(SharedFile(DocumentsContract.buildDocumentUriUsingTree(treeUri, id), "$prefix/$name", size))
            }
        }
    }

    private fun queryName(resolver: ContentResolver, uri: Uri): String? =
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }

    private fun nameAndSize(resolver: ContentResolver, uri: Uri): Pair<String, Long> {
        var name: String? = null
        var size = -1L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        if (!c.isNull(0)) name = c.getString(0)
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
        } catch (_: Exception) {
        }
        return (name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "fil") to size
    }

    /** Hindrer at to filer får samme navn (f.eks. «bilde.jpg» og «bilde (2).jpg»). */
    @Synchronized
    private fun uniqueName(name: String): String {
        val taken = files.map { it.path }.toSet()
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while ("$base ($n)$ext" in taken) n++
        return "$base ($n)$ext"
    }
}
