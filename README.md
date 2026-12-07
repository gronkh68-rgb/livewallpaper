# Video Wallpaper

Eigene Android-App: mp4 als Live-Hintergrund. Keine Werbung, keine Käufe, keine Berechtigungen, keine Dependencies.

## APK bauen (ohne PC-Setup, per GitHub)

1. Auf github.com ein neues **privates** Repository anlegen.
2. Den Inhalt dieses Ordners hochladen (Web-Oberfläche: "Add file" -> "Upload files"; der Ordner `.github` muss mit hoch).
3. Tab **Actions** -> "Build APK" läuft automatisch (oder "Run workflow").
4. Nach ca. 2-3 Minuten im fertigen Lauf unter **Artifacts** `VideoWallpaper-APK` herunterladen (ZIP, darin `app-debug.apk`).
5. APK entpacken, installieren ("Aus unbekannten Quellen" für den Browser/Dateimanager erlauben).

Alternative: Ordner in Android Studio öffnen -> Build -> Build APK.

## Benutzung

1. App öffnen -> **VIDEO WAEHLEN** -> mp4 auswählen (wird in den App-Speicher kopiert).
2. **ALS HINTERGRUND SETZEN** -> im System-Dialog bestätigen (Homescreen / Sperrbildschirm / beides).
3. Neues Video: erneut wählen, der Hintergrund lädt automatisch neu.

## Verhalten

- Loop, ohne Ton, Zuschnitt auf Bildschirmfüllung (Center-Crop).
- Pausiert, wenn der Hintergrund nicht sichtbar ist (spart Akku).
- Bei RedMagic: Akku-Einstellungen der App auf "Keine Einschränkung" stellen.

## Einstellungen (ab 1.1)

- **Ton an:** Standard aus.
- **Einpassen statt Füllen:** Video mit Seitenverhältnis und schwarzen Rändern (OpenGL). Bei Fehlern fällt die App auf Füllen zurück.
- **Bei Energiesparmodus pausieren:** Standard an.

## Lautstärke und Update (ab 1.3)

- Lautstärke-Regler für den Videoton (wirkt nur bei aktivem Schalter „Ton an“).
- **NACH UPDATE SUCHEN** fragt die neueste GitHub-Release ab (Repo muss öffentlich sein) und öffnet den APK-Download im Browser. Die Versionsnummer (versionCode) ist die Build-Nummer des Workflows.
- Neue Berechtigung: INTERNET (nur für die Update-Suche).

## GIF (ab 1.2)

Mit **GIF WAEHLEN** wird eine animierte GIF als Hintergrund genutzt (Android 9+). Füllen/Einpassen und Energiespar-Pause gelten auch dafür. Ton entfällt.
