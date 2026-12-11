package de.example.smbplayer

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.net.ConnectivityManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID

/** Ein Eintrag der Warteschlange (id = Pfad bzw. Adresse, group = Ordner/Album für die Überschrift). */
data class QItem(val id: String, val title: String, val group: String = "")

class MainVm(app: Application) : AndroidViewModel(app) {

    private val store = Store(app)

    // ---- Gespeicherte Netzwerke / Suche ----
    var servers by mutableStateOf(store.loadServers())
        private set
    var active by mutableStateOf<Server?>(null)
        private set
    var found by mutableStateOf<List<Found>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var scanDone by mutableStateOf(false)
        private set

    // ---- Mediaserver (DLNA) ----
    var dlnaFound by mutableStateOf<List<Found>>(emptyList())
        private set
    var dlnaScanning by mutableStateOf(false)
        private set
    var dlnaDone by mutableStateOf(false)
        private set

    // ---- Browser ----
    var path by mutableStateOf<String?>(null)
        private set
    var entries by mutableStateOf<List<Entry>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    private val history = mutableStateListOf<String>()
    val canGoUp get() = history.isNotEmpty()

    // ---- Favoriten ----
    var favs by mutableStateOf(store.loadFavs())
        private set

    // ---- Player-Zustand ----
    private var controller: MediaController? = null
    var hasMedia by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var title by mutableStateOf("")
        private set
    var artist by mutableStateOf("")
        private set
    var cover by mutableStateOf<ByteArray?>(null)
        private set
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
        private set
    var shuffle by mutableStateOf(false)
        private set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set
    var queue by mutableStateOf<List<QItem>>(emptyList())
        private set

    /** Laufzeiten in ms je Titel-Pfad (werden im Hintergrund ermittelt). */
    val durations = mutableStateMapOf<String, Long>()
    private val durRequested = HashSet<String>()
    var currentIndex by mutableIntStateOf(0)
        private set
    private var lastMediaId: String? = null

    init {
        Src.app = app.applicationContext
        Src.register(servers)

        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            val c = future.get()
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = sync(player)
                override fun onPlayerError(error: PlaybackException) {
                    this@MainVm.error = "Wiedergabefehler: ${error.message}"
                }
            })
            sync(c)
        }, ContextCompat.getMainExecutor(app))

        viewModelScope.launch {
            while (true) {
                controller?.let {
                    position = it.currentPosition
                    duration = it.duration.coerceAtLeast(0L)
                    val cid = it.currentMediaItem?.mediaId
                    if (cid != null && duration > 0) {
                        val known = durations[cid]
                        if (known == null || Math.abs(known - duration) > 1000) durations[cid] = duration
                    }
                }
                delay(500)
            }
        }
    }

    private fun sync(p: Player) {
        hasMedia = p.mediaItemCount > 0
        isPlaying = p.isPlaying
        shuffle = p.shuffleModeEnabled
        repeatMode = p.repeatMode
        currentIndex = p.currentMediaItemIndex
        val md = p.mediaMetadata
        title = md.title?.toString() ?: ""
        artist = md.artist?.toString() ?: ""
        queue = (0 until p.mediaItemCount).map {
            val mi = p.getMediaItemAt(it)
            QItem(
                mi.mediaId,
                mi.mediaMetadata.title?.toString() ?: "?",
                mi.mediaMetadata.albumTitle?.toString() ?: ""
            )
        }
        requestDurations(queue)
        if (p.mediaItemCount == 0) {
            lastMediaId = null
            cover = null
        }
        val id = p.currentMediaItem?.mediaId
        if (id != null && id != lastMediaId) {
            lastMediaId = id
            cover = null
            viewModelScope.launch {
                val c = withContext(Dispatchers.IO) { runCatching { Src.cover(id) }.getOrNull() }
                if (lastMediaId == id) cover = c
            }
        }
    }

    // ---------------------------------------------------------------
    // Netzwerksuche: sucht im lokalen Netz nach Geräten mit offenem SMB-Port 445
    // ---------------------------------------------------------------

    /** Ermittelt die Laufzeiten der Warteschlange im Hintergrund (3 Verbindungen gleichzeitig). */
    private fun requestDurations(items: List<QItem>) {
        val todo = items.map { it.id }.filter { it !in durations && durRequested.add(it) }
        if (todo.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val gate = Semaphore(3)
            coroutineScope {
                todo.forEach { id ->
                    launch {
                        gate.withPermit {
                            val d = Src.durationMs(id)
                            if (d != null && d > 0) withContext(Dispatchers.Main) { durations[id] = d }
                        }
                    }
                }
            }
        }
    }

    fun scanIfNeeded() {
        if (!scanning && !scanDone) scan()
    }

    fun scan() {
        if (scanning) return
        scanning = true
        scanDone = false
        error = null
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { discover() }
            } catch (e: Exception) {
                error = "Suche fehlgeschlagen: ${e.message}"
                scanning = false
                scanDone = true
                return@launch
            }
            if (result == null) {
                error = "Kein Netzwerk gefunden. Bitte mit dem WLAN verbinden."
            } else {
                found = result
            }
            scanning = false
            scanDone = true
        }
    }

    private suspend fun discover(): List<Found>? = coroutineScope {
        val own = localAddress() ?: return@coroutineScope null
        val prefix = own.substringBeforeLast('.')
        val gate = Semaphore(48)
        val hits = (1..254).map { i ->
            async {
                val ip = "$prefix.$i"
                if (ip == own) null else gate.withPermit { if (isSmbOpen(ip)) ip else null }
            }
        }.awaitAll().filterNotNull()
        hits.map { ip -> async { Found(ip, resolveName(ip)) } }.awaitAll()
            .sortedBy { it.host.substringAfterLast('.').toIntOrNull() ?: 0 }
    }

    private fun localAddress(): String? {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
            ?: return null
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return lp.linkAddresses.map { it.address }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }

    private fun isSmbOpen(ip: String): Boolean = try {
        Socket().use {
            it.connect(InetSocketAddress(ip, 445), 700)
            true
        }
    } catch (e: Exception) {
        false
    }

    /** Anzeigename über Reverse-DNS, maximal 1,5 Sekunden warten, sonst die IP. */
    private suspend fun resolveName(ip: String): String {
        val d = viewModelScope.async(Dispatchers.IO) {
            runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrNull()
        }
        val n = withTimeoutOrNull(1500) { d.await() }
        return if (n.isNullOrBlank() || n == ip) ip else n.substringBefore('.')
    }

    // ---------------------------------------------------------------
    // Netzwerke verwalten
    // ---------------------------------------------------------------

    /** Speichert (neu oder geändert) und verbindet sofort. */
    fun saveServer(input: Server) {
        val same = if (input.id.isBlank() && input.kind != "smb")
            servers.firstOrNull { it.kind == input.kind && it.host == input.host } else null
        val s = when {
            same != null -> input.copy(id = same.id)
            input.id.isBlank() -> input.copy(id = UUID.randomUUID().toString())
            else -> input
        }
        servers = if (servers.any { it.id == s.id }) {
            servers.map { if (it.id == s.id) s else it }
        } else {
            servers + s
        }
        store.saveServers(servers)
        Src.register(servers)
        openServer(s)
    }

    fun deleteServer(s: Server) {
        servers = servers.filter { it.id != s.id }
        store.saveServers(servers)
        Src.register(servers)
        favs = favs.filterNot { Src.serverFor(it.path, listOf(s)) != null }
        store.saveFavs(favs)
        if (active?.id == s.id) closeServer()
    }

    fun openServer(s: Server) {
        active = s
        history.clear()
        load(Src.root(s))
    }

    fun closeServer() {
        active = null
        path = null
        entries = emptyList()
        history.clear()
        error = null
        loading = false
    }

    /** Öffnet einen Ordner, z. B. aus den Favoriten, auch auf einem anderen Server. */
    fun openPath(dir: String) {
        val s = Src.serverFor(dir, servers)
        if (s == null) {
            error = "Dieses Netzwerk ist nicht mehr gespeichert"
            return
        }
        active = s
        history.clear()
        load(dir)
    }

    // ---- Navigation ----
    private fun load(p: String) {
        path = p
        loading = true
        error = null
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { Src.list(p) } }
                .onSuccess { entries = it }
                .onFailure { entries = emptyList(); error = friendly(it) }
            loading = false
        }
    }

    private fun friendly(e: Throwable): String {
        var t: Throwable? = e
        while (t != null) {
            if (t.javaClass.simpleName.contains("Auth")) {
                return "Anmeldung fehlgeschlagen oder kein Zugriff. Benutzer, Passwort und Freigabe prüfen."
            }
            if (t is SecurityException) return "Kein Zugriff auf diesen Ordner. Bitte den Ordner neu auswählen."
            if (t is UnknownHostException) return "Server nicht gefunden."
            if (t is ConnectException || t is SocketTimeoutException) return "Server nicht erreichbar."
            t = t.cause
        }
        if ((e.message ?: "").contains("Failed to connect")) {
            return "Verbindung fehlgeschlagen. Adresse, Freigabe und Anmeldung prüfen."
        }
        return "Fehler: ${e.message}"
    }

    fun open(dir: String) {
        path?.let { history.add(it) }
        load(dir)
    }

    fun up() {
        if (history.isNotEmpty()) load(history.removeAt(history.lastIndex))
    }

    fun reload() {
        path?.let { load(it) }
    }

    // ---- Favoriten ----
    fun isFav(e: Entry) = favs.any { it.path == e.path }

    fun toggleFav(e: Entry) {
        favs = if (isFav(e)) favs.filter { it.path != e.path } else favs + e
        store.saveFavs(favs)
    }

    // ---- Wiedergabe ----
    private fun item(e: Entry): MediaItem {
        val web = e.path.startsWith("http")
        val md = MediaMetadata.Builder()
            .setTitle(if (web) e.name else e.name.substringBeforeLast('.'))
            .setAlbumTitle(Src.group(e.path))
        Src.artist(e.path)?.let { md.setArtist(it) }
        return MediaItem.Builder()
            .setMediaId(e.path)
            .setUri(e.path)
            .setMediaMetadata(md.build())
            .build()
    }

    private fun start(list: List<Entry>, index: Int) {
        val c = controller ?: return
        c.setMediaItems(list.map { item(it) }, index, 0L)
        c.prepare()
        c.play()
    }

    /** Tipp auf eine Datei: Datei + alle folgenden Dateien des Ordners spielen. */
    fun playFile(e: Entry) {
        viewModelScope.launch {
            val parent = Src.parentOf(e.path)
            runCatching {
                if (entries.any { it.path == e.path }) entries.filter { !it.isDir }
                else if (parent != null) withContext(Dispatchers.IO) { Src.list(parent).filter { !it.isDir } }
                else listOf(e)
            }.onSuccess { siblings ->
                val idx = siblings.indexOfFirst { it.path == e.path }
                if (idx >= 0) start(siblings, idx) else start(listOf(e), 0)
            }.onFailure { error = friendly(it) }
        }
    }

    /** Ordner: alle Audiodateien inkl. Unterordner abspielen. */
    fun playFolder(dir: String) {
        viewModelScope.launch {
            loading = true
            runCatching { withContext(Dispatchers.IO) { Src.audioRecursive(dir) } }
                .onSuccess {
                    if (it.isEmpty()) error = "Keine Audiodateien gefunden" else start(it, 0)
                }
                .onFailure { error = friendly(it) }
            loading = false
        }
    }

    // ---- An die Warteschlange anhängen (hinter die aktuell laufenden Titel) ----

    private fun toast(text: String) {
        Toast.makeText(getApplication<Application>(), text, Toast.LENGTH_SHORT).show()
    }

    private fun append(list: List<Entry>) {
        val c = controller ?: return
        if (list.isEmpty()) return
        if (c.mediaItemCount == 0) {
            start(list, 0)
            toast("Wiedergabe gestartet")
            return
        }
        val firstNew = c.mediaItemCount
        val wasEnded = c.playbackState == Player.STATE_ENDED
        c.addMediaItems(list.map { item(it) })
        if (wasEnded) {
            c.seekToDefaultPosition(firstNew)
            c.play()
        }
        toast(
            if (list.size == 1) "Zur Warteschlange hinzugefügt"
            else "${list.size} Titel zur Warteschlange hinzugefügt"
        )
    }

    fun enqueueFile(e: Entry) {
        append(listOf(e))
    }

    /** Ordner (inkl. Unterordner) hinten an die Warteschlange anhängen. */
    fun enqueueFolder(dir: String) {
        viewModelScope.launch {
            loading = true
            runCatching { withContext(Dispatchers.IO) { Src.audioRecursive(dir) } }
                .onSuccess {
                    if (it.isEmpty()) toast("Keine Audiodateien gefunden") else append(it)
                }
                .onFailure { error = friendly(it) }
            loading = false
        }
    }

    // ---- Lokale Dateien ----

    private fun persist(uri: Uri) {
        try {
            getApplication<Application>().contentResolver
                .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            // nicht jede Quelle erlaubt dauerhaften Zugriff, für diese Sitzung reicht es
        }
    }

    /** Merkt sich einen Ordner des Handys als Quelle und öffnet ihn. */
    fun addLocalFolder(tree: Uri) {
        persist(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val id = DocumentsContract.getTreeDocumentId(tree)
        val name = id.substringAfterLast('/').substringAfterLast(':').ifBlank { "Handy-Speicher" }
        saveServer(Server("", name, root.toString(), kind = "local"))
    }

    /** Spielt einzeln ausgewählte Dateien vom Handy ab. */
    fun playLocalFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                uris.map { u ->
                    persist(u)
                    Entry(Local.displayName(ctx, u), u.toString(), false)
                }
            }
            start(list, 0)
        }
    }

    // ---- Mediaserver (DLNA) ----

    fun scanDlna() {
        if (dlnaScanning) return
        dlnaScanning = true
        dlnaDone = false
        viewModelScope.launch {
            try {
                dlnaFound = withContext(Dispatchers.IO) { Dlna.discover(getApplication<Application>()) }
            } catch (e: Exception) {
                error = "Mediaserver-Suche fehlgeschlagen: ${e.message}"
            }
            dlnaScanning = false
            dlnaDone = true
        }
    }

    fun addDlna(f: Found) {
        saveServer(Server("", f.name, f.host, kind = "dlna"))
    }

    // ---- Warteschlange leeren ----
    fun clearQueue() {
        val c = controller ?: return
        c.stop()
        c.clearMediaItems()
        toast("Warteschlange geleert")
    }

    // ---- Steuerung ----
    fun playPause() {
        controller?.let { if (it.isPlaying) it.pause() else it.play() }
    }
    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    fun seekTo(ms: Long) { controller?.seekTo(ms) }
    fun skipTo(index: Int) {
        controller?.seekToDefaultPosition(index)
        controller?.play()
    }
    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }
    fun cycleRepeat() {
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    override fun onCleared() {
        controller?.release()
        super.onCleared()
    }
}
