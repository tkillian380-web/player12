@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package de.example.smbplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private fun decodeScaled(b: ByteArray, max: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(b, 0, b.size, o)
    var sample = 1
    while (o.outWidth / sample > max || o.outHeight / sample > max) sample *= 2
    val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(b, 0, b.size, o2)
}

/** Zeilenfarbe im Zebra-Muster (jede zweite Zeile heller oder dunkler, einstellbar). */
@Composable
private fun rowColor(i: Int, translucent: Boolean = false): Color {
    val l = LookStore.look
    val c = if (i % 2 == 0) l.bg() else l.rowAlt()
    return if (translucent) c.copy(alpha = 0.55f) else c
}

@Composable
private fun Cover(bytes: ByteArray?, modifier: Modifier) {
    val bmp = remember(bytes) {
        bytes?.let { runCatching { decodeScaled(it, 1024)?.asImageBitmap() }.getOrNull() }
    }
    Box(
        modifier.clip(MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center
    ) {
        if (bmp != null) {
            Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.MusicNote, null, Modifier.size(48.dp))
                }
            }
        }
    }
}

// =====================================================================
// Einstieg
// =====================================================================

@Composable
fun App(vm: MainVm) {
    var showPlayer by remember { mutableStateOf(false) }
    var showLook by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<Server?>(null) }
    var deleting by remember { mutableStateOf<Server?>(null) }

    LaunchedEffect(vm.hasMedia) { if (!vm.hasMedia) showPlayer = false }

    if (showPlayer) {
        BackHandler { showPlayer = false }
        PlayerScreen(vm) { showPlayer = false }
    } else if (vm.active == null) {
        HomeScreen(
            vm,
            onEdit = { dialog = it },
            onDelete = { deleting = it },
            onPlayer = { showPlayer = true },
            onLook = { showLook = true }
        )
    } else {
        BrowseScreen(
            vm,
            onEdit = { dialog = it },
            onPlayer = { showPlayer = true },
            onLook = { showLook = true }
        )
    }

    if (showLook) LookDialog { showLook = false }

    dialog?.let { s ->
        ServerDialog(
            s,
            onDismiss = { dialog = null },
            onSave = {
                vm.saveServer(it)
                dialog = null
            }
        )
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Netzwerk entfernen?") },
            text = { Text("„${s.name}“ wird aus der Liste gelöscht, ebenso seine Favoriten.") },
            confirmButton = {
                TextButton({
                    vm.deleteServer(s)
                    deleting = null
                }) { Text("Entfernen") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Abbrechen") } }
        )
    }
}

// =====================================================================
// Farben-Dialog
// =====================================================================

@Composable
private fun LookSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
    Slider(
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onChange,
        valueRange = range
    )
}

@Composable
private fun LookDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val look = LookStore.look
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Farben") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    LOOK_PRESETS.forEach { (name, preset) ->
                        TextButton({ LookStore.update(ctx, preset) }) { Text(name) }
                    }
                }
                Box(Modifier.fillMaxWidth().background(look.bg()).padding(12.dp)) {
                    Text("Beispielzeile 1", color = MaterialTheme.colorScheme.onSurface)
                }
                Box(Modifier.fillMaxWidth().background(look.rowAlt()).padding(12.dp)) {
                    Text("Beispielzeile 2 (Akzentfarbe)", color = MaterialTheme.colorScheme.primary)
                }
                LookSlider("Hintergrundfarbe", look.hue, 0f..360f) {
                    LookStore.update(ctx, look.copy(hue = it))
                }
                LookSlider("Farbsättigung", look.sat, 0f..1f) {
                    LookStore.update(ctx, look.copy(sat = it))
                }
                LookSlider("Helligkeit", look.light, 0.04f..0.35f) {
                    LookStore.update(ctx, look.copy(light = it))
                }
                LookSlider("Zeilen: dunkler (links) / heller (rechts)", look.contrast, -0.08f..0.08f) {
                    LookStore.update(ctx, look.copy(contrast = it))
                }
                LookSlider("Akzentfarbe (Titel, Überschriften)", look.accentHue, 0f..360f) {
                    LookStore.update(ctx, look.copy(accentHue = it))
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Fertig") } },
        dismissButton = { TextButton({ LookStore.update(ctx, Look()) }) { Text("Zurücksetzen") } }
    )
}

// =====================================================================
// Startbildschirm: Netzwerke
// =====================================================================

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun HomeScreen(
    vm: MainVm,
    onEdit: (Server) -> Unit,
    onDelete: (Server) -> Unit,
    onPlayer: () -> Unit,
    onLook: () -> Unit
) {
    LaunchedEffect(Unit) { vm.scanIfNeeded() }

    val saved = vm.servers.filter { it.kind == "smb" }.map { it.host.trim().lowercase() }.toSet()
    val newFound = vm.found.filter { it.host.lowercase() !in saved }
    val savedDlna = vm.servers.filter { it.kind == "dlna" }.map { it.host }.toSet()
    val newDlna = vm.dlnaFound.filter { it.host !in savedDlna }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.addLocalFolder(uri)
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.playLocalFiles(uris)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Meine Netzwerke  (v12)") },
                actions = {
                    IconButton(onLook) { Icon(Icons.Default.Palette, "Farben") }
                }
            )
        },
        bottomBar = { if (vm.hasMedia) MiniPlayer(vm, onPlayer) }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "buttons") {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(onClick = { vm.scan() }, enabled = !vm.scanning) {
                        Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                        Text("Netzwerk suchen", Modifier.padding(start = 8.dp))
                    }
                    OutlinedButton(onClick = { onEdit(Server("", "", "")) }) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                        Text("Manuell", Modifier.padding(start = 8.dp))
                    }
                }
            }

            item(key = "buttons_src") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { pickFolder.launch(null) }) {
                            Icon(Icons.Default.FolderOpen, null, Modifier.size(18.dp))
                            Text("Ordner am Handy", Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = { pickFiles.launch(arrayOf("audio/*")) }) {
                            Icon(Icons.Default.MusicNote, null, Modifier.size(18.dp))
                            Text("Dateien", Modifier.padding(start = 8.dp))
                        }
                    }
                    OutlinedButton(
                        onClick = { vm.scanDlna() },
                        enabled = !vm.dlnaScanning,
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        Icon(Icons.Default.Cast, null, Modifier.size(18.dp))
                        Text("Mediaserver suchen", Modifier.padding(start = 8.dp))
                    }
                }
            }

            if (vm.dlnaScanning || vm.dlnaDone) {
                item(key = "dlna_title") { SectionTitle("Mediaserver gefunden") }
                if (vm.dlnaScanning) {
                    item(key = "dlna_scanning") {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Suche läuft …", Modifier.padding(start = 12.dp))
                        }
                    }
                }
                itemsIndexed(newDlna, key = { _, f -> "d_" + f.host }) { i, f ->
                    ListItem(
                        headlineContent = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("Mediaserver (DLNA)") },
                        leadingContent = { Icon(Icons.Default.Cast, null) },
                        trailingContent = { Icon(Icons.Default.Add, "Hinzufügen") },
                        colors = ListItemDefaults.colors(containerColor = rowColor(i)),
                        modifier = Modifier.clickable { vm.addDlna(f) }
                    )
                }
                if (!vm.dlnaScanning && newDlna.isEmpty()) {
                    item(key = "dlna_none") {
                        Text(
                            if (vm.dlnaFound.isEmpty())
                                "Kein Mediaserver gefunden. Prüfe, ob Handy und Server im selben WLAN " +
                                    "sind und der Server DLNA/UPnP eingeschaltet hat."
                            else
                                "Keine weiteren Mediaserver gefunden.",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            vm.error?.let {
                item(key = "error") {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            if (vm.servers.isNotEmpty()) {
                item(key = "saved_title") { SectionTitle("Gespeicherte Quellen") }
                itemsIndexed(vm.servers, key = { _, s -> "s_" + s.id }) { i, s ->
                    ListItem(
                        headlineContent = { Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Text(
                                when (s.kind) {
                                    "local" -> "Ordner am Handy"
                                    "dlna" -> "Mediaserver (DLNA)"
                                    else -> s.host + if (s.share.isNotBlank()) " / ${s.share}" else ""
                                },
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingContent = {
                            Icon(
                                when (s.kind) {
                                    "local" -> Icons.Default.PhoneAndroid
                                    "dlna" -> Icons.Default.Cast
                                    else -> Icons.Default.Dns
                                },
                                null
                            )
                        },
                        trailingContent = {
                            Row {
                                if (s.kind == "smb") {
                                    IconButton({ onEdit(s) }) { Icon(Icons.Default.Edit, "Bearbeiten") }
                                }
                                IconButton({ onDelete(s) }) { Icon(Icons.Default.Delete, "Entfernen") }
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = rowColor(i)),
                        modifier = Modifier.clickable { vm.openServer(s) }
                    )
                }
            }

            item(key = "found_title") { SectionTitle("Im Netzwerk gefunden") }
            if (vm.scanning) {
                item(key = "scanning") {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Suche läuft …", Modifier.padding(start = 12.dp))
                    }
                }
            }
            itemsIndexed(newFound, key = { _, f -> "f_" + f.host }) { i, f ->
                ListItem(
                    headlineContent = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(f.host) },
                    leadingContent = { Icon(Icons.Default.Dns, null) },
                    trailingContent = { Icon(Icons.Default.Add, "Hinzufügen") },
                    colors = ListItemDefaults.colors(containerColor = rowColor(i)),
                    modifier = Modifier.clickable { onEdit(Server("", f.name, f.host)) }
                )
            }
            if (!vm.scanning && vm.scanDone && newFound.isEmpty()) {
                item(key = "none") {
                    Text(
                        if (vm.found.isEmpty())
                            "Kein Server gefunden. Prüfe, ob Handy und Server im selben WLAN sind, " +
                                "oder füge das Netzwerk mit „Manuell“ hinzu."
                        else
                            "Keine weiteren Server gefunden.",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerDialog(s: Server, onDismiss: () -> Unit, onSave: (Server) -> Unit) {
    var name by remember { mutableStateOf(s.name) }
    var host by remember { mutableStateOf(s.host) }
    var share by remember { mutableStateOf(s.share) }
    var guest by remember { mutableStateOf(s.id.isNotBlank() && s.user.isBlank()) }
    var user by remember { mutableStateOf(s.user) }
    var pass by remember { mutableStateOf(s.pass) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (s.id.isBlank()) "Netzwerk hinzufügen" else "Netzwerk bearbeiten") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    host, { host = it },
                    label = { Text("Server (IP oder Name)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    name, { name = it },
                    label = { Text("Anzeigename (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                OutlinedTextField(
                    share, { share = it },
                    label = { Text("Freigabe (optional, z. B. Musik)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                Row(
                    Modifier.fillMaxWidth().clickable { guest = !guest }.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(guest, { guest = it })
                    Text("Als Gast verbinden (ohne Anmeldung)")
                }
                if (!guest) {
                    OutlinedTextField(
                        user, { user = it },
                        label = { Text("Benutzer") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    OutlinedTextField(
                        pass, { pass = it },
                        label = { Text("Passwort") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = host.isNotBlank() && (guest || user.isNotBlank()),
                onClick = {
                    onSave(
                        s.copy(
                            name = name.trim().ifBlank { host.trim() },
                            host = host.trim(),
                            share = share.trim().trim('/'),
                            user = if (guest) "" else user.trim(),
                            pass = if (guest) "" else pass
                        )
                    )
                }
            ) { Text("Verbinden") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } }
    )
}

// =====================================================================
// Browser mit Reitern
// =====================================================================

@Composable
private fun BrowseScreen(
    vm: MainVm,
    onEdit: (Server) -> Unit,
    onPlayer: () -> Unit,
    onLook: () -> Unit
) {
    val server = vm.active ?: return
    var tab by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }

    fun goBack() {
        if (tab != 0) {
            tab = 0
        } else if (vm.canGoUp) {
            vm.up()
        } else {
            vm.closeServer()
        }
    }
    BackHandler { goBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (tab) {
                            0 -> Src.title(vm.path, server)
                            1 -> "Favoriten"
                            else -> "Warteschlange"
                        },
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton({ goBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück")
                    }
                },
                actions = {
                    if (tab == 0) {
                        IconButton({ vm.reload() }) { Icon(Icons.Default.Refresh, "Neu laden") }
                    }
                    if (tab == 2 && vm.queue.isNotEmpty()) {
                        IconButton({ confirmClear = true }) {
                            Icon(Icons.Default.DeleteSweep, "Warteschlange leeren")
                        }
                    }
                    IconButton(onLook) { Icon(Icons.Default.Palette, "Farben") }
                    IconButton({ vm.closeServer() }) { Icon(Icons.Default.Home, "Netzwerke") }
                }
            )
        },
        bottomBar = {
            Column {
                if (vm.hasMedia) MiniPlayer(vm, onPlayer)
                NavigationBar {
                    NavigationBarItem(tab == 0, { tab = 0 },
                        { Icon(Icons.Default.Folder, null) }, label = { Text("Browser") })
                    NavigationBarItem(tab == 1, { tab = 1 },
                        { Icon(Icons.Default.Star, null) }, label = { Text("Favoriten") })
                    NavigationBarItem(tab == 2, { tab = 2 },
                        { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) }, label = { Text("Queue") })
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            vm.error?.let {
                Column(Modifier.padding(12.dp)) {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    if (server.kind == "smb") {
                        OutlinedButton(
                            onClick = { onEdit(server) },
                            modifier = Modifier.padding(top = 8.dp)
                        ) { Text("Anmeldedaten ändern") }
                    }
                }
            }
            when (tab) {
                0 -> EntryList(vm, vm.entries, onDir = { vm.open(it) })
                1 -> EntryList(vm, vm.favs, onDir = { vm.openPath(it); tab = 0 })
                else -> QueueList(vm, Modifier.fillMaxSize(), translucent = false)
            }
        }
    }
    if (confirmClear) {
        ClearQueueDialog(onYes = { vm.clearQueue() }, onDismiss = { confirmClear = false })
    }
}

@Composable
private fun ClearQueueDialog(onYes: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Warteschlange leeren?") },
        text = { Text("Die Wiedergabe wird gestoppt und alle Titel werden aus der Warteschlange entfernt.") },
        confirmButton = {
            TextButton({
                onYes()
                onDismiss()
            }) { Text("Leeren") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } }
    )
}

@Composable
private fun EntryList(vm: MainVm, list: List<Entry>, onDir: (String) -> Unit) {
    if (list.isEmpty() && !vm.loading) {
        Text("Keine Einträge", Modifier.padding(16.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(list, key = { _, e -> e.path }) { i, e ->
            ListItem(
                headlineContent = { Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                leadingContent = {
                    Icon(if (e.isDir) Icons.Default.Folder else Icons.Default.MusicNote, null)
                },
                trailingContent = {
                    Row {
                        if (e.isDir) {
                            IconButton({ vm.playFolder(e.path) }) {
                                Icon(Icons.Default.PlayArrow, "Ordner abspielen")
                            }
                        }
                        IconButton({ if (e.isDir) vm.enqueueFolder(e.path) else vm.enqueueFile(e) }) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Zur Warteschlange hinzufügen")
                        }
                        IconButton({ vm.toggleFav(e) }) {
                            Icon(
                                if (vm.isFav(e)) Icons.Default.Star else Icons.Default.StarBorder,
                                "Favorit"
                            )
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = rowColor(i)),
                modifier = Modifier.combinedClickable(
                    onClick = { if (e.isDir) onDir(e.path) else vm.playFile(e) },
                    onLongClick = { if (e.isDir) vm.playFolder(e.path) }
                )
            )
        }
    }
}

// =====================================================================
// Warteschlange: nach Ordner gruppiert, mit Laufzeit hinter dem Titel
// =====================================================================

private sealed interface QRow {
    data class Header(val text: String) : QRow
    data class Track(val index: Int, val item: QItem, val zebra: Int) : QRow
}

@Composable
private fun QueueList(vm: MainVm, modifier: Modifier, translucent: Boolean) {
    if (vm.queue.isEmpty()) {
        Text("Die Warteschlange ist leer", Modifier.padding(16.dp))
        return
    }
    val rows = remember(vm.queue) {
        val out = ArrayList<QRow>()
        var last: String? = null
        var z = 0
        vm.queue.forEachIndexed { i, q ->
            val folder = q.group.ifBlank { "Warteschlange" }
            if (folder != last) {
                out += QRow.Header(folder)
                last = folder
            }
            out += QRow.Track(i, q, z)
            z++
        }
        out
    }
    val state = rememberLazyListState()
    LaunchedEffect(vm.currentIndex, rows) {
        val ri = rows.indexOfFirst { it is QRow.Track && it.index == vm.currentIndex }
        if (ri >= 0) state.scrollToItem(maxOf(0, ri - 2))
    }
    LazyColumn(modifier, state = state) {
        items(rows) { r ->
            when (r) {
                is QRow.Header -> Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        r.text,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        Modifier.padding(start = 12.dp).weight(1f).height(1.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
                is QRow.Track -> {
                    val current = r.index == vm.currentIndex
                    ListItem(
                        headlineContent = {
                            Text(
                                r.item.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (current) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        leadingContent = {
                            Icon(
                                if (current) Icons.Default.PlayArrow else Icons.Default.MusicNote,
                                null
                            )
                        },
                        trailingContent = {
                            val d = vm.durations[r.item.id]
                            if (d != null) Text(fmt(d))
                        },
                        colors = ListItemDefaults.colors(containerColor = rowColor(r.zebra, translucent)),
                        modifier = Modifier.clickable { vm.skipTo(r.index) }
                    )
                }
            }
        }
    }
}

// =====================================================================
// Player
// =====================================================================

@Composable
private fun MiniPlayer(vm: MainVm, onOpen: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            val frac = if (vm.duration > 0) (vm.position.toFloat() / vm.duration).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
            Row(
                Modifier.fillMaxWidth().clickable { onOpen() }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Cover(vm.cover, Modifier.size(48.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(vm.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (vm.artist.isNotBlank()) {
                        Text(vm.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                IconButton({ vm.previous() }) { Icon(Icons.Default.SkipPrevious, "Zurück") }
                IconButton({ vm.playPause() }) {
                    Icon(if (vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause")
                }
                IconButton({ vm.next() }) { Icon(Icons.Default.SkipNext, "Weiter") }
            }
        }
    }
}

@Composable
private fun PlayerScreen(vm: MainVm, onClose: () -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var showQueue by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    BackHandler(enabled = showQueue) { showQueue = false }

    // Winziges Bild, hochskaliert und zusätzlich weichgezeichnet = verschwommener Hintergrund
    val blurBmp = remember(vm.cover) {
        vm.cover?.let { runCatching { decodeScaled(it, 64)?.asImageBitmap() }.getOrNull() }
    }

    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            if (blurBmp != null) {
                Image(
                    blurBmp, null,
                    Modifier.fillMaxSize().blur(16.dp),
                    contentScale = ContentScale.Crop,
                    alpha = 0.5f
                )
                Box(
                    Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.3f))
                )
            }
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Schließen") }
                    Spacer(Modifier.weight(1f))
                    if (showQueue && vm.queue.isNotEmpty()) {
                        IconButton({ confirmClear = true }) {
                            Icon(Icons.Default.DeleteSweep, "Warteschlange leeren")
                        }
                    }
                    IconButton({ showQueue = !showQueue }) {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic, "Warteschlange",
                            tint = if (showQueue) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (showQueue) {
                    QueueList(vm, Modifier.weight(1f).fillMaxWidth(), translucent = true)
                } else {
                    Column(
                        Modifier.weight(1f).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Cover(vm.cover, Modifier.fillMaxWidth(0.9f).aspectRatio(1f))
                        Text(
                            vm.title, style = MaterialTheme.typography.titleLarge, maxLines = 2,
                            modifier = Modifier.padding(top = 16.dp)
                        )
                        if (vm.artist.isNotBlank()) {
                            Text(vm.artist, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                val max = vm.duration.coerceAtLeast(1L).toFloat()
                Slider(
                    value = dragging ?: vm.position.toFloat().coerceIn(0f, max),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { vm.seekTo(it.toLong()) }; dragging = null },
                    valueRange = 0f..max,
                    modifier = Modifier.padding(top = 12.dp)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmt((dragging ?: vm.position.toFloat()).toLong()))
                    Text(fmt(vm.duration))
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton({ vm.toggleShuffle() }) {
                        Icon(Icons.Default.Shuffle, "Zufall",
                            tint = if (vm.shuffle) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ vm.previous() }) {
                        Icon(Icons.Default.SkipPrevious, "Zurück", Modifier.size(36.dp))
                    }
                    FilledIconButton({ vm.playPause() }, Modifier.size(72.dp)) {
                        Icon(if (vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            "Play/Pause", Modifier.size(40.dp))
                    }
                    IconButton({ vm.next() }) {
                        Icon(Icons.Default.SkipNext, "Weiter", Modifier.size(36.dp))
                    }
                    IconButton({ vm.cycleRepeat() }) {
                        Icon(
                            if (vm.repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            "Wiederholen",
                            tint = if (vm.repeatMode != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
    if (confirmClear) {
        ClearQueueDialog(onYes = { vm.clearQueue() }, onDismiss = { confirmClear = false })
    }
}
