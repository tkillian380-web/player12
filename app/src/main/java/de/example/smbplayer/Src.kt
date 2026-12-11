package de.example.smbplayer

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.util.concurrent.ConcurrentHashMap

/**
 * Einheitlicher Zugriff auf alle Quellen. Der Pfad bestimmt die Quelle:
 *  smb://...      Netzwerkfreigabe (SMB)
 *  content://...  lokale Ordner und Dateien (Android-Dateiauswahl)
 *  dlna://id/obj  Ordner eines Mediaservers (DLNA/UPnP)
 *  http://...     Titel eines Mediaservers
 */
object Src {
    lateinit var app: Context

    private val sources = ConcurrentHashMap<String, Server>()

    fun server(id: String): Server? = sources[id]

    fun register(list: List<Server>) {
        sources.clear()
        list.forEach { sources[it.id] = it }
        Smb.register(list)
    }

    fun root(s: Server): String = when (s.kind) {
        "dlna" -> "dlna://${s.id}/0"
        "local" -> s.host
        else -> Smb.root(s)
    }

    fun list(path: String): List<Entry> = when {
        path.startsWith("smb://") -> Smb.list(path)
        path.startsWith("dlna://") -> Dlna.list(path)
        path.startsWith("content://") -> Local.list(app, path)
        else -> emptyList()
    }

    /** Alle Audiodateien eines Ordners inkl. Unterordner (höchstens 5000 Titel). */
    fun audioRecursive(path: String): List<Entry> {
        val out = ArrayList<Entry>()
        fun walk(p: String, depth: Int) {
            val items = list(p)
            out += items.filter { !it.isDir }
            if (depth < 12) {
                for (d in items.filter { it.isDir }) {
                    if (out.size >= 5000) return
                    walk(d.path, depth + 1)
                }
            }
        }
        walk(path, 0)
        return out
    }

    fun parentOf(path: String): String? = when {
        path.startsWith("smb://") -> Smb.parentOf(path)
        path.startsWith("content://") -> Local.parentOf(path)
        else -> null
    }

    fun cover(path: String): ByteArray? = when {
        path.startsWith("smb://") -> Smb.cover(path)
        path.startsWith("content://") -> Local.cover(app, path)
        path.startsWith("http") -> Dlna.cover(path)
        else -> null
    }

    fun durationMs(path: String): Long? = when {
        path.startsWith("smb://") -> Smb.durationMs(path)
        path.startsWith("content://") -> Local.durationMs(app, path)
        path.startsWith("http") -> Dlna.meta[path]?.durMs
        else -> null
    }

    /** Überschrift der Gruppe in der Warteschlange (Ordner bzw. Album). */
    fun group(path: String): String = when {
        path.startsWith("smb://") -> Smb.parentOf(path).trimEnd('/').substringAfterLast('/')
        path.startsWith("content://") -> Local.group(path)
        else -> Dlna.meta[path]?.album ?: "Mediaserver"
    }

    fun artist(path: String): String? =
        if (path.startsWith("http")) Dlna.meta[path]?.artist else null

    /** Welcher gespeicherten Quelle gehört dieser Pfad? */
    fun serverFor(path: String, list: List<Server>): Server? = when {
        path.startsWith("smb://") -> {
            val h = Smb.hostOf(path)
            list.firstOrNull { it.kind == "smb" && it.host.trim().equals(h, ignoreCase = true) }
        }
        path.startsWith("dlna://") -> {
            val id = path.removePrefix("dlna://").substringBefore('/')
            list.firstOrNull { it.kind == "dlna" && it.id == id }
        }
        path.startsWith("content://") ->
            list.firstOrNull { it.kind == "local" && path.startsWith(it.host.substringBefore("/document/")) }
        else -> null
    }

    fun title(path: String?, s: Server): String =
        if (s.kind == "smb" && path != null) path.removePrefix("smb://") else s.name
}

/** Lokale Dateien und Ordner über das Android Storage Access Framework. */
object Local {
    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")
    private val COVERS = setOf(
        "cover.jpg", "folder.jpg", "front.jpg", "cover.jpeg", "folder.jpeg",
        "cover.png", "folder.png", "front.png"
    )

    fun displayName(ctx: Context, uri: Uri): String {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) return c.getString(0) ?: "" }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Datei"
    }

    fun list(ctx: Context, path: String): List<Entry> {
        val doc = Uri.parse(path)
        val children =
            DocumentsContract.buildChildDocumentsUriUsingTree(doc, DocumentsContract.getDocumentId(doc))
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val out = ArrayList<Entry>()
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                val u = DocumentsContract.buildDocumentUriUsingTree(doc, id).toString()
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    out += Entry(name, u, true)
                } else if (name.substringAfterLast('.', "").lowercase() in AUDIO || mime.startsWith("audio/")) {
                    out += Entry(name, u, false)
                }
            }
        }
        return out.sortedWith(
            compareBy<Entry> { !it.isDir }.thenComparator { a, b -> Smb.natural(a.name, b.name) }
        )
    }

    fun parentOf(path: String): String? = try {
        val u = Uri.parse(path)
        val tree = DocumentsContract.getTreeDocumentId(u)
        val id = DocumentsContract.getDocumentId(u)
        val slash = id.lastIndexOf('/')
        val parent = if (slash >= 0) id.substring(0, slash) else id.substringBefore(':') + ":"
        if (parent.length < tree.length) null
        else DocumentsContract.buildDocumentUriUsingTree(u, parent).toString()
    } catch (e: Exception) {
        null
    }

    fun group(path: String): String = try {
        val id = DocumentsContract.getDocumentId(Uri.parse(path))
        val slash = id.lastIndexOf('/')
        if (slash < 0) "Lokale Dateien"
        else id.substring(0, slash).substringAfterLast('/').substringAfterLast(':').ifBlank { "Lokale Dateien" }
    } catch (e: Exception) {
        "Lokale Dateien"
    }

    fun cover(ctx: Context, path: String): ByteArray? {
        val embedded = runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, Uri.parse(path))
                r.embeddedPicture
            } finally {
                r.release()
            }
        }.getOrNull()
        return embedded ?: runCatching { folderCover(ctx, path) }.getOrNull()
    }

    private fun folderCover(ctx: Context, path: String): ByteArray? {
        val parent = parentOf(path) ?: return null
        val doc = Uri.parse(parent)
        val children =
            DocumentsContract.buildChildDocumentsUriUsingTree(doc, DocumentsContract.getDocumentId(doc))
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.lowercase() in COVERS) {
                    val u = DocumentsContract.buildDocumentUriUsingTree(doc, c.getString(0))
                    return ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }
                }
            }
        }
        return null
    }

    fun durationMs(ctx: Context, path: String): Long? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, Uri.parse(path))
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            r.release()
        }
    }.getOrNull()
}
