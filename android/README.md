# Tourenplan – Android-App

Lädt die Tourenplan-Seite (Anmeldung, App, Logbuch) und ergänzt eine GPS-Aufzeichnung als
Vordergrunddienst, die auch bei gesperrtem Bildschirm weiterläuft. Enthält keine Tourdaten.

GitHub Actions baut bei jeder Änderung unter `android/` eine APK und hängt sie an ein Release:
https://github.com/Tom-0815xxxxx/Tourenplan/releases/latest/download/Tourenplan.apk

## Fernseher-App (`tv/`)

„Tourenplan TV“ für Android TV/Google TV ab Android 8. Zeigt eine laufende Aufzeichnung live auf der Karte:
https://github.com/Tom-0815xxxxx/Tourenplan/releases/latest/download/TourenplanTV.apk

Ablauf: Das Handy legt mit „Live auf dem Fernseher zeigen“ etwa jede Minute den Stand als `live.json` auf dem
Zweig `live` des privaten Daten-Repositorys ab (`Live.java`, immer nur ein Stand ohne Vorgeschichte). Der Fernseher
fragt alle 30 Sekunden nach. Er braucht einen eigenen Zugangsschlüssel mit **Contents: Read-only**.

## Signatur

Die APKs werden mit einem geheimen Schlüssel signiert. GitHub → Settings → Secrets and variables → Actions:
`SIGN_KEY_B64` (Schlüsseldatei als Base64) und `SIGN_PW` (Passwort). `wechsel.lineage` ist der öffentliche
Nachweis, dass der neue Schlüssel den alten (`app/tourenplan.p12`) ablöst.
