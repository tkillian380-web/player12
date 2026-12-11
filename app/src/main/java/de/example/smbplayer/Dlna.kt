package de.example.smbplayer

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Einfacher DLNA/UPnP-Client: Mediaserver per SSDP suchen und per ContentDirectory durchsuchen. */
object Dlna {

    /** Zusatzinfos zu einem Titel (Schlüssel: Abspiel-URL). */
    class Item(
        val artist: String?,
        val album: String?,
        val art: String?,
        val durMs: Long?
    )

    val meta = ConcurrentHashMap<String, Item>()

    // ---------------------------------------------------------------
    // Suche (SSDP)
    // ---------------------------------------------------------------

    /** Liefert Found(host = ContentDirectory-Adresse, name = Anzeigename). */
    fun discover(ctx: Context): List<Found> {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wm?.createMulticastLock("smbplayer-ssdp")
        lock?.setReferenceCounted(false)
        lock?.acquire()
        val locations = LinkedHashSet<String>()
        try {
            DatagramSocket().use { sock ->
                sock.soTimeout = 800
                val msg = (
                    "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: urn:schemas-upnp-org:device:MediaServer:1\r\n\r\n"
                    ).toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { sock.send(DatagramPacket(msg, msg.size, group, 1900)) }
                val end = System.currentTimeMillis() + 3500
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        sock.receive(p)
                        val text = String(p.data, 0, p.length, Charsets.ISO_8859_1)
                        text.lines()
                            .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                            ?.let { locations.add(it) }
                    } catch (e: SocketTimeoutException) {
                        // weiter warten, bis die Zeit um ist
                    }
                }
            }
        } finally {
            try {
                lock?.release()
            } catch (e: Exception) {
            }
        }

        val out = ArrayList<Found>()
        val seen = HashSet<String>()
        for (loc in locations) {
            val d = runCatching { describe(loc) }.getOrNull() ?: continue
            if (seen.add(d.second)) out += Found(d.second, d.first)
        }
        return out
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 6000
        return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** Liest die Gerätebeschreibung: (Name, absolute Adresse des ContentDirectory-Dienstes). */
    private fun describe(location: String): Pair<String, String>? {
        val xml = httpGet(location)
        val p = Xml.newPullParser()
        p.setInput(StringReader(xml))
        var name: String? = null
        var urlBase: String? = null
        var inService = false
        var type = ""
        var control: String? = null
        var cdControl: String? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "friendlyName" -> {
                        val t = p.nextText()
                        if (name == null) name = t
                    }
                    "URLBase" -> urlBase = p.nextText().trim()
                    "service" -> {
                        inService = true
                        type = ""
                        control = null
                    }
                    "serviceType" -> if (inService) type = p.nextText()
                    "controlURL" -> if (inService) control = p.nextText().trim()
                }
            } else if (ev == XmlPullParser.END_TAG && p.name == "service") {
                if (type.contains("ContentDirectory") && control != null) cdControl = control
                inService = false
            }
            ev = p.next()
        }
        val cd = cdControl ?: return null
        val base = if (urlBase.isNullOrBlank()) location else urlBase
        return (name ?: location) to URL(URL(base), cd).toString()
    }

    // ---------------------------------------------------------------
    // Durchsuchen (ContentDirectory:Browse)
    // ---------------------------------------------------------------

    /** Pfad-Format: dlna://<Server-ID>/<URL-codierte Objekt-ID>. */
    fun list(path: String): List<Entry> {
        val rest = path.removePrefix("dlna://")
        val serverId = rest.substringBefore('/')
        val objectId = URLDecoder.decode(rest.substringAfter('/', "0"), "UTF-8")
        val s = Src.server(serverId) ?: throw IOException("Mediaserver ist nicht gespeichert")
        return browse(s.host, objectId, serverId)
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    private fun browse(controlUrl: String, objectId: String, serverId: String): List<Entry> {
        val out = ArrayList<Entry>()
        var start = 0
        while (start < 10000) {
            val resp = soap(controlUrl, objectId, start, 300)
            val r = parseBrowse(resp)
            out += parseDidl(r.didl, serverId)
            if (r.returned <= 0) break
            start += r.returned
            if (r.total in 1..start) break
        }
        return out.sortedBy { !it.isDir } // Ordner zuerst, sonst Reihenfolge des Servers
    }

    private fun soap(controlUrl: String, objectId: String, start: Int, count: Int): String {
        val body = "<?xml version=\"1.0\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
            "<u:Browse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\">" +
            "<ObjectID>${esc(objectId)}</ObjectID>" +
            "<BrowseFlag>BrowseDirectChildren</BrowseFlag>" +
            "<Filter>*</Filter><StartingIndex>$start</StartingIndex>" +
            "<RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria>" +
            "</u:Browse></s:Body></s:Envelope>"
        val c = URL(controlUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 20000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        c.setRequestProperty("SOAPACTION", "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\"")
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private class BrowseResult(val didl: String, val returned: Int, val total: Int)

    private fun parseBrowse(xml: String): BrowseResult {
        val p = Xml.newPullParser()
        p.setInput(StringReader(xml))
        var didl = ""
        var returned = 0
        var total = 0
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name.substringAfter(':')) {
                    "Result" -> didl = p.nextText()
                    "NumberReturned" -> returned = p.nextText().trim().toIntOrNull() ?: 0
                    "TotalMatches" -> total = p.nextText().trim().toIntOrNull() ?: 0
                }
            }
            ev = p.next()
        }
        return BrowseResult(didl, returned, total)
    }

    private fun parseDuration(s: String?): Long? {
        if (s == null) return null
        val parts = s.split(":")
        if (parts.size != 3) return null
        val h = parts[0].toLongOrNull() ?: return null
        val m = parts[1].toLongOrNull() ?: return null
        val sec = parts[2].toDoubleOrNull() ?: return null
        return (h * 3600 + m * 60) * 1000 + (sec * 1000).toLong()
    }

    private fun parseDidl(didl: String, serverId: String): List<Entry> {
        if (didl.isBlank()) return emptyList()
        val p = Xml.newPullParser()
        p.setInput(StringReader(didl))
        val out = ArrayList<Entry>()
        var id = ""
        var title = ""
        var cls = ""
        var artist: String? = null
        var album: String? = null
        var art: String? = null
        var audioUrl: String? = null
        var firstUrl: String? = null
        var dur: Long? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "container", "item" -> {
                        id = p.getAttributeValue(null, "id") ?: ""
                        title = ""
                        cls = ""
                        artist = null
                        album = null
                        art = null
                        audioUrl = null
                        firstUrl = null
                        dur = null
                    }
                    "dc:title" -> title = p.nextText()
                    "upnp:class" -> cls = p.nextText()
                    "upnp:artist" -> {
                        val t = p.nextText()
                        if (artist == null) artist = t
                    }
                    "dc:creator" -> {
                        val t = p.nextText()
                        if (artist == null) artist = t
                    }
                    "upnp:album" -> album = p.nextText()
                    "upnp:albumArtURI" -> art = p.nextText().trim()
                    "res" -> {
                        val proto = p.getAttributeValue(null, "protocolInfo") ?: ""
                        val d = p.getAttributeValue(null, "duration")
                        val u = p.nextText().trim()
                        if (firstUrl == null) firstUrl = u
                        if (audioUrl == null && proto.contains("audio", ignoreCase = true)) {
                            audioUrl = u
                            dur = parseDuration(d)
                        }
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                when (p.name) {
                    "container" -> out += Entry(
                        title.ifBlank { id },
                        "dlna://$serverId/" + URLEncoder.encode(id, "UTF-8"),
                        true
                    )
                    "item" -> {
                        val url = audioUrl ?: if (cls.startsWith("object.item.audioItem")) firstUrl else null
                        if (url != null) {
                            meta[url] = Item(artist, album, art, dur)
                            out += Entry(title.ifBlank { id }, url, false)
                        }
                    }
                }
            }
            ev = p.next()
        }
        return out
    }

    fun cover(url: String): ByteArray? {
        val art = meta[url]?.art ?: return null
        return runCatching {
            val c = URL(art).openConnection() as HttpURLConnection
            c.connectTimeout = 4000
            c.readTimeout = 8000
            c.inputStream.use { it.readBytes() }
        }.getOrNull()?.takeIf { it.size < 8_000_000 }
    }
}
