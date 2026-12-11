package de.example.smbplayer

import android.content.Context
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Ein gespeichertes Netzwerk (SMB-Server). Leere id = noch nicht gespeichert. */
data class Server(
    val id: String,
    val name: String,
    val host: String,
    val share: String = "",
    val user: String = "",
    val pass: String = "",
    /** "smb", "dlna" oder "local" */
    val kind: String = "smb"
)

/** Ein per Suche gefundener Server. */
data class Found(val host: String, val name: String)

/** Ein Eintrag im Verzeichnisbaum. Verzeichnis-Pfade enden immer auf "/". */
data class Entry(val name: String, val path: String, val isDir: Boolean)

object Smb {
    /** Zugangsdaten je Server (Schlüssel: Hostname klein geschrieben). */
    private val creds = ConcurrentHashMap<String, Pair<String, String>>()

    /** Verbindungs-Kontexte, werden erst beim ersten Zugriff erzeugt. */
    private val ctxCache = ConcurrentHashMap<String, CIFSContext>()

    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")
    private val COVER_NAMES = setOf(
        "cover.jpg", "folder.jpg", "front.jpg", "cover.jpeg", "folder.jpeg",
        "cover.png", "folder.png", "front.png"
    )

    private fun build(user: String, pass: String): CIFSContext {
        val p = Properties().apply {
            setProperty("jcifs.smb.client.connTimeout", "10000")
            setProperty("jcifs.smb.client.responseTimeout", "20000")
            setProperty("jcifs.smb.client.minVersion", "SMB1")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            setProperty("jcifs.smb.client.soTimeout", "300000")
            setProperty("jcifs.smb.client.sessionTimeout", "300000")
            setProperty("jcifs.smb.client.idleTimeout", "300000")
            setProperty("jcifs.smb.client.signingEnforced", "false")
            setProperty("jcifs.smb.client.ipcSigningEnforced", "false")
        }
        val base = BaseContext(PropertyConfiguration(p))
        val auth = when {
            user.isBlank() -> NtlmPasswordAuthenticator() // anonym, wie Total Commander
            user.contains('\\') ->
                NtlmPasswordAuthenticator(user.substringBefore('\\'), user.substringAfter('\\'), pass)
            else -> NtlmPasswordAuthenticator(null, user, pass)
        }
        return base.withCredentials(auth)
    }

    /** Merkt sich die Zugangsdaten aller gespeicherten Server. */
    fun register(list: List<Server>) {
        creds.clear()
        ctxCache.clear()
        list.filter { it.kind == "smb" }.forEach { creds[it.host.trim().lowercase()] = Pair(it.user, it.pass) }
    }

    fun hostOf(path: String): String =
        path.removePrefix("smb://").substringBefore('/').substringBefore(':').lowercase()

    fun ctxFor(path: String): CIFSContext {
        val h = hostOf(path)
        return ctxCache.getOrPut(h) {
            val c = creds[h] ?: creds.values.firstOrNull() ?: Pair("", "")
            build(c.first, c.second)
        }
    }

    fun root(s: Server): String {
        val share = s.share.trim('/')
        return "smb://${s.host.trim()}/" + if (share.isEmpty()) "" else "$share/"
    }

    fun parentOf(path: String): String =
        path.trimEnd('/').substringBeforeLast('/') + "/"

    /** Ordner zuerst, dann Audiodateien, jeweils natürlich sortiert. */
    fun list(path: String): List<Entry> {
        val dir = SmbFile(path, ctxFor(path))
        val out = ArrayList<Entry>()
        for (f in dir.listFiles()) {
            val name = f.name.trimEnd('/')
            if (name.startsWith(".") || name.endsWith("$")) continue
            val isDir = try {
                f.isDirectory
            } catch (e: Exception) {
                false
            }
            if (isDir) {
                val p = f.canonicalPath
                out += Entry(name, if (p.endsWith("/")) p else "$p/", true)
            } else if (name.substringAfterLast('.', "").lowercase() in AUDIO) {
                out += Entry(name, f.canonicalPath, false)
            }
        }
        return out.sortedWith(
            compareBy<Entry> { !it.isDir }.thenComparator { a, b -> natural(a.name, b.name) }
        )
    }

    /** Alle Audiodateien eines Ordners inkl. aller Unterordner. */
    fun audioRecursive(path: String, depth: Int = 0): List<Entry> {
        val items = list(path)
        val out = ArrayList<Entry>()
        out += items.filter { !it.isDir }
        if (depth < 12) {
            for (d in items.filter { it.isDir }) out += audioRecursive(d.path, depth + 1)
        }
        return out
    }

    private var lastFolder: String? = null
    private var lastFolderCover: ByteArray? = null

    /** Cover: zuerst eingebettetes ID3-Bild, sonst cover.jpg / folder.jpg im Ordner. */
    fun cover(filePath: String): ByteArray? =
        runCatching { embeddedCover(filePath) }.getOrNull() ?: folderCover(filePath)

    @Synchronized
    fun folderCover(filePath: String): ByteArray? {
        val parent = parentOf(filePath)
        if (parent == lastFolder) return lastFolderCover
        val found = runCatching {
            val dir = SmbFile(parent, ctxFor(parent))
            val f = dir.listFiles().firstOrNull { it.name.trimEnd('/').lowercase() in COVER_NAMES }
            if (f == null || f.length() > 8_000_000) null
            else f.openInputStream().use { it.readBytes() }
        }.getOrNull()
        lastFolder = parent
        lastFolderCover = found
        return found
    }

    // ---- ID3v2-Cover (APIC) direkt aus dem Dateianfang lesen ----

    private fun readFully(s: InputStream, b: ByteArray): Int {
        var n = 0
        while (n < b.size) {
            val r = s.read(b, n, b.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    private fun syncsafe(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7f) shl 21) or ((b[o + 1].toInt() and 0x7f) shl 14) or
            ((b[o + 2].toInt() and 0x7f) shl 7) or (b[o + 3].toInt() and 0x7f)

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or
            ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)

    private fun be24(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xff) shl 16) or ((b[o + 1].toInt() and 0xff) shl 8) or
            (b[o + 2].toInt() and 0xff)

    private fun deUnsync(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            val v = b[i].toInt() and 0xff
            out.write(v)
            if (v == 0xff && i + 1 < b.size && b[i + 1].toInt() == 0) i++
            i++
        }
        return out.toByteArray()
    }

    private fun embeddedCover(filePath: String): ByteArray? {
        if (!filePath.lowercase().endsWith(".mp3")) return null
        val file = SmbFile(filePath, ctxFor(filePath))
        file.openInputStream().use { s ->
            val head = ByteArray(10)
            if (readFully(s, head) < 10) return null
            if (String(head, 0, 3, Charsets.ISO_8859_1) != "ID3") return null
            val ver = head[3].toInt()
            if (ver < 2 || ver > 4) return null
            val flags = head[5].toInt() and 0xff
            val size = syncsafe(head, 6)
            if (size <= 0 || size > 12_000_000) return null
            var tag = ByteArray(size)
            if (readFully(s, tag) < size) return null
            if (flags and 0x80 != 0) tag = deUnsync(tag)

            var p = 0
            if (flags and 0x40 != 0 && ver >= 3) {
                if (tag.size < 4) return null
                p = if (ver == 4) syncsafe(tag, 0) else be32(tag, 0) + 4
            }
            val idLen = if (ver == 2) 3 else 4
            val hdrLen = if (ver == 2) 6 else 10
            while (p + hdrLen <= tag.size) {
                if (tag[p].toInt() == 0) break
                val id = String(tag, p, idLen, Charsets.ISO_8859_1)
                val fsize = when (ver) {
                    2 -> be24(tag, p + 3)
                    4 -> syncsafe(tag, p + 4)
                    else -> be32(tag, p + 4)
                }
                val start = p + hdrLen
                if (fsize <= 0 || start + fsize > tag.size) break
                if (id == "APIC" || id == "PIC") {
                    return parsePicture(tag, start, start + fsize, ver == 2)
                }
                p = start + fsize
            }
        }
        return null
    }

    private fun parsePicture(b: ByteArray, from: Int, to: Int, v22: Boolean): ByteArray? {
        var i = from
        if (i >= to) return null
        val enc = b[i].toInt()
        i++
        if (v22) {
            i += 3
        } else {
            while (i < to && b[i].toInt() != 0) i++
            i++
        }
        i++ // Bildtyp
        if (i >= to) return null
        if (enc == 1 || enc == 2) {
            while (i + 1 < to && !(b[i].toInt() == 0 && b[i + 1].toInt() == 0)) i += 2
            i += 2
        } else {
            while (i < to && b[i].toInt() != 0) i++
            i++
        }
        if (i >= to) return null
        return b.copyOfRange(i, to)
    }

    // ---- MP3-Laufzeit (Xing/VBRI-Kopf oder Schätzung aus Bitrate) ----

    private val BR_V1L1 = intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448)
    private val BR_V1L2 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
    private val BR_V1L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val BR_V2L1 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256)
    private val BR_V2L23 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)

    private fun readFully(s: InputStream, b: ByteArray, off: Int, len: Int): Int {
        var n = 0
        while (n < len) {
            val r = s.read(b, off + n, len - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    fun durationMs(path: String): Long? = runCatching { mp3Duration(path) }.getOrNull()

    private fun mp3Duration(path: String): Long? {
        if (!path.lowercase().endsWith(".mp3")) return null
        val f = SmbFile(path, ctxFor(path))
        val total = f.length()
        f.openInputStream().use { s ->
            val buf = ByteArray(8192)
            val head = ByteArray(10)
            val got = readFully(s, head, 0, 10)
            var start = 0L
            var len: Int
            if (got == 10 && String(head, 0, 3, Charsets.ISO_8859_1) == "ID3") {
                val tagSize = syncsafe(head, 6).toLong()
                val footer = if (head[5].toInt() and 0x10 != 0) 10L else 0L
                start = 10L + tagSize + footer
                var toSkip = tagSize + footer
                while (toSkip > 0) {
                    val n = s.skip(toSkip)
                    if (n <= 0) return null
                    toSkip -= n
                }
                len = readFully(s, buf, 0, buf.size)
            } else {
                System.arraycopy(head, 0, buf, 0, got)
                len = got + readFully(s, buf, got, buf.size - got)
            }

            var i = 0
            while (i + 4 < len) {
                if ((buf[i].toInt() and 0xff) == 0xff && (buf[i + 1].toInt() and 0xe0) == 0xe0) {
                    val h = be32(buf, i)
                    val ver = (h shr 19) and 3
                    val layer = (h shr 17) and 3
                    val br = (h shr 12) and 15
                    val sr = (h shr 10) and 3
                    if (ver != 1 && layer != 0 && br != 0 && br != 15 && sr != 3) {
                        val v1 = ver == 3
                        val bitrate = when {
                            v1 && layer == 3 -> BR_V1L1[br]
                            v1 && layer == 2 -> BR_V1L2[br]
                            v1 -> BR_V1L3[br]
                            layer == 3 -> BR_V2L1[br]
                            else -> BR_V2L23[br]
                        }
                        val rate = when (ver) {
                            3 -> intArrayOf(44100, 48000, 32000)[sr]
                            2 -> intArrayOf(22050, 24000, 16000)[sr]
                            else -> intArrayOf(11025, 12000, 8000)[sr]
                        }
                        val spf = when {
                            layer == 3 -> 384
                            layer == 2 -> 1152
                            v1 -> 1152
                            else -> 576
                        }
                        val mono = ((h shr 6) and 3) == 3
                        val side = if (v1) (if (mono) 17 else 32) else (if (mono) 9 else 17)
                        var frames = -1L
                        val xo = i + 4 + side
                        if (xo + 12 <= len) {
                            val tag = String(buf, xo, 4, Charsets.ISO_8859_1)
                            if (tag == "Xing" || tag == "Info") {
                                val flags = be32(buf, xo + 4)
                                if (flags and 1 != 0) frames = be32(buf, xo + 8).toLong() and 0xffffffffL
                            }
                        }
                        if (frames < 0 && i + 36 + 18 <= len &&
                            String(buf, i + 36, 4, Charsets.ISO_8859_1) == "VBRI"
                        ) {
                            frames = be32(buf, i + 36 + 14).toLong() and 0xffffffffL
                        }
                        return if (frames > 0) {
                            frames * spf * 1000L / rate
                        } else {
                            val audio = total - (start + i)
                            if (audio <= 0 || bitrate <= 0) null else audio * 8L / bitrate
                        }
                    }
                }
                i++
            }
        }
        return null
    }

    fun natural(a: String, b: String): Int {
        val re = Regex("\\d+|\\D+")
        val pa = re.findAll(a.lowercase()).map { it.value }.toList()
        val pb = re.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(pa.size, pb.size)) {
            val x = pa[i]
            val y = pb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) {
                x.toBigInteger().compareTo(y.toBigInteger())
            } else {
                x.compareTo(y)
            }
            if (c != 0) return c
        }
        return pa.size - pb.size
    }
}

/** Gespeicherte Netzwerke und Favoriten (SharedPreferences). */
class Store(context: Context) {
    private val p = context.getSharedPreferences("smb", Context.MODE_PRIVATE)

    fun loadServers(): List<Server> {
        val raw = p.getString("servers", null)
        if (raw == null) {
            // Übernahme des alten Einzel-Eintrags aus früheren Versionen
            val h = p.getString("host", "") ?: ""
            if (h.isBlank()) return emptyList()
            val s = Server(
                UUID.randomUUID().toString(), h, h,
                p.getString("share", "") ?: "",
                p.getString("user", "") ?: "",
                p.getString("pass", "") ?: ""
            )
            saveServers(listOf(s))
            return listOf(s)
        }
        val a = JSONArray(raw)
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Server(
                o.getString("id"), o.getString("name"), o.getString("host"),
                o.optString("share"), o.optString("user"), o.optString("pass"),
                o.optString("kind", "smb").ifBlank { "smb" }
            )
        }
    }

    fun saveServers(list: List<Server>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
                    .put("share", it.share).put("user", it.user).put("pass", it.pass)
                    .put("kind", it.kind)
            )
        }
        p.edit().putString("servers", a.toString()).apply()
    }

    fun loadFavs(): List<Entry> {
        val a = JSONArray(p.getString("favs", "[]"))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Entry(o.getString("n"), o.getString("p"), o.getBoolean("d"))
        }
    }

    fun saveFavs(list: List<Entry>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("n", it.name).put("p", it.path).put("d", it.isDir))
        }
        p.edit().putString("favs", a.toString()).apply()
    }
}
