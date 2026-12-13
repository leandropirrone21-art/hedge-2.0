# HedgeFund Manager Free (Android)

Kostenloses, lokales Android-Projekt für ein Long-only Markt-Dashboard mit Watchlist, einfachen technischen Kennzahlen, Kurschart und lokalen Preisalarmen.

## APK über GitHub Actions bauen

1. Dieses Repository auf GitHub hochladen (Repository mit `main` oder `master` als Standardbranch).
2. In GitHub den Tab **Actions** öffnen und den Workflow **Build Android APK** auswählen.
3. Nach erfolgreichem Lauf unter **Artifacts** die Datei `hedgefund-manager-free-debug-apk` herunterladen und entpacken.
4. Darin liegt `app-debug.apk`. Auf dem Android-Gerät installieren (gegebenenfalls Installation aus dieser Quelle erlauben).

Der Workflow baut bei jedem Push automatisch erneut. Die APK ist eine Debug-APK, nicht für den Play Store signiert.

## Funktionen in Version 1.0

- Dunkles Dashboard und Watchlist
- Hinzufügen von Börsensymbolen (Stooq-Symbolsyntax, z. B. `AAPL.US`, `MSFT.US`, `NVDA.US`, `SPY.US`, `GLD.US`)
- Tageskurs-Historie und einfacher Kurschart
- RSI(14), SMA20, SMA50 und transparenter Long-Momentum-Score
- Einmalige Kursalarme oberhalb/unterhalb eines Zielkurses
- Lokale Android-Benachrichtigungen und Hintergrundprüfung via WorkManager
- Wissensbereich mit Erklärungen
- Lokale Speicherung ohne Konto

## Daten und Grenzen

Die App nutzt den kostenlosen CSV-Endpunkt von Stooq. Symbolabdeckung, Aktualität und Verfügbarkeit hängen vom Datenanbieter ab. Es gibt keine garantierten Echtzeitkurse. Die Hintergrundprüfung läuft ungefähr alle 15 Minuten, kann durch Android-Energiesparregeln verzögert werden. Preisalarme sind keine Kursüberwachung in Echtzeit.

JustETF ist in dieser Version nicht integriert; es gibt keinen vorausgesetzten kostenlosen offiziellen JustETF-API-Zugang. ETF-Daten können über unterstützte Marktsymbole ergänzt werden.

## Technik

- Kotlin, Jetpack Compose, Material 3
- Min SDK 29 (Android 10)
- WorkManager für periodische Hintergrundaufgaben
- SharedPreferences für lokale Watchlist und Alarme

## Hinweise

Dies ist eine private, nicht kommerzielle Startversion. Der Long-Momentum-Score ist eine einfache regelbasierte Kennzahl, keine KI-Prognose und keine Anlageberatung. Vor realem Einsatz Datenfeeds, Symbolzuordnung und Alarmverhalten auf dem Zielgerät testen.
