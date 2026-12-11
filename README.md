# SMB Musik – Android-Player für Netzwerkfreigaben

Kotlin + Jetpack Compose + Media3 (ExoPlayer) + jcifs-ng (SMB2/3).

## APK bauen

**Variante A – Android Studio**
1. Ordner `SmbMusicPlayer` öffnen, Gradle-Sync abwarten.
2. Menü *Build > Build Bundle(s) / APK(s) > Build APK(s)*.
3. Die APK liegt unter `app/build/outputs/apk/debug/app-debug.apk`.

**Variante B – ohne lokale Installation (GitHub)**
1. Neues GitHub-Repository anlegen und den Inhalt dieses Ordners hochladen (inkl. `.github`).
2. Reiter *Actions* > *Build APK* > Lauf abwarten.
3. Unter *Artifacts* die Datei `SmbMusicPlayer-debug-apk` herunterladen, entpacken, `app-debug.apk` aufs Handy kopieren und installieren
   (Installation aus unbekannten Quellen erlauben).

## Bedienung
- **Startbildschirm „Meine Netzwerke“:** Beim Start sucht die App automatisch im WLAN nach Servern (Geräte mit SMB-Port 445). Mit **Netzwerk suchen** startest du die Suche erneut.
- **Gefundenen Server antippen:** Es öffnet sich ein Fenster, in dem du Benutzer und Passwort einträgst (oder „Als Gast verbinden“ ankreuzt). Mit **Verbinden** wird der Server gespeichert und geöffnet.
- **Manuell:** Server per IP oder Name selbst hinzufügen, optional mit Freigabe (z. B. `Musik`).
- **Mehrere Netzwerke** lassen sich gleichzeitig speichern. Antippen öffnet den Server, der Stift ändert die Anmeldung, der Papierkorb entfernt ihn.
- **Tipp auf einen Titel:** dieser Titel und alle folgenden im selben Ordner werden abgespielt.
- **Play-Symbol am Ordner oder langes Drücken auf den Ordner:** alle Titel des Ordners inklusive Unterordnern werden abgespielt.
- **Symbol „Playlist+“ (neben Play/Stern):** hängt den Titel oder den ganzen Ordner (inkl. Unterordner) hinten an die Warteschlange an, hinter die aktuell laufenden Titel.
- **Stern:** Datei oder Ordner als Favorit merken, Liste im Reiter *Favoriten* (über alle Netzwerke hinweg).
- Mini-Player unten antippen für den Vollbild-Player (Cover, Seekbar, Shuffle, Repeat, Vor/Zurück).
- Reiter *Queue* zeigt die Warteschlange, Tipp springt zum Titel.
- **Farben (Palette-Symbol oben):** Farbschema wie bei foobar2000. Voreinstellungen (Braun, Blau, Grün, Violett, Dunkel) oder Regler für Hintergrundfarbe, Sättigung, Helligkeit, Akzentfarbe und **Zeilen dunkler/heller** (jede zweite Zeile abgesetzt).
- **Warteschlange:** nach Ordner gruppiert, mit Laufzeit am Zeilenende. Im großen Player öffnet der Knopf oben rechts die Warteschlange, das Cover dient als verschwommener Hintergrund.
- **Lokale Dateien:** Auf dem Startbildschirm **Ordner am Handy** wählt einen Ordner aus und speichert ihn als Quelle (er erscheint unter „Gespeicherte Quellen“). **Dateien** spielt einzeln ausgewählte Audiodateien sofort ab.
- **Mediaserver (DLNA/UPnP):** **Mediaserver suchen** findet Server im WLAN (z. B. Fritz!Box, Plex, Jellyfin, Minidlna). Antippen speichert den Server, danach lässt er sich wie ein Ordner durchsuchen.
- **Warteschlange leeren:** Im Reiter *Queue* und in der Warteschlange des großen Players gibt es oben rechts das Symbol „Besen“ (mit Rückfrage).
- Haus-Symbol oben rechts: zurück zur Quellenliste, die Musik läuft weiter.
- Wiedergabe läuft im Hintergrund weiter, mit Benachrichtigung, Sperrbildschirm- und Bluetooth-/Kopfhörer-Tasten.

## Cover
Das in der MP3 eingebettete Cover (ID3v2) wird angezeigt. Fehlt es, wird `cover.jpg` / `folder.jpg` / `front.jpg` aus dem Ordner geladen.

## Hinweise
- Das Passwort wird unverschlüsselt in den App-Einstellungen gespeichert.
- Außer MP3 werden auch m4a, aac, flac, ogg, opus und wav erkannt.
- Falls eine Abhängigkeitsversion nicht mehr auffindbar ist, in `app/build.gradle.kts` auf die aktuelle Version anheben.
