# Battery Monitor: Hintergrundempfang und stabile Anzeige

Stand: 21. Oktober 2026. App-Version: `0.5.0-alpha3` (`versionCode 22`).

## Ziel und Änderungen

Diese Überarbeitung behebt die Übergänge zwischen passivem BLE-Empfang,
Vordergrundsuche und GATT-Abfragen. Die bestehende Protokollreferenz unter
[`BM2_REFERENCE`](BM2_REFERENCE/README.md) bleibt maßgeblich. Insbesondere sind
gespeicherte Startwerte keine Belege für einen aktuellen Motorlauf.

### Hintergrund und Öffnen der App

- Android erhält einen MAC-gefilterten `BluetoothLeScanner`-Scan mit explizitem
  `PendingIntent`. Ein passender Fund kann den Prozess aktivieren; der Receiver
  dekodiert das Advertising, speichert den Wert gerätebezogen und wertet die
  Meldungsregeln für das ausgewählte Modul aus. Dafür braucht es keine dauerhaft
  geöffnete Activity und keine dauerhafte GATT-Verbindung.
- Bekannte Geräte werden erhalten. Das bisher allein gespeicherte Gerät wird in
  die bekannte Geräteliste übernommen. Messwerte und Warnungszustände werden nach
  MAC-Adresse getrennt gespeichert. Meldungen gelten weiterhin für das aktuell
  ausgewählte Gerät.
- Beim Wechsel in den Vordergrund startet eine aktive, gefilterte Suche nach den
  bekannten Geräten. Das Suchfenster beträgt 15 Sekunden; diese Dauer ist eine
  App-Regel. Der bestehende passive Scan läuft weiter. Ein zweiter Start aus einer
  Compose-Neuberechnung entfällt.
- Bei sichtbarer App hält der passive Scan auch nach dem aktiven Suchfenster die
  Anzeige aktuell. Ohne Hintergrundfreigabe endet diese Registrierung, wenn die
  Oberfläche verlassen wird; die Vordergrundfunktion bleibt verfügbar.
- Boot und App-Aktualisierung registrieren den Hintergrundscan erneut. Ein
  dynamischer Receiver stellt ihn nach Bluetooth aus/an wieder her, solange der
  App-Prozess lebt. Registrierung und Scanfehler sind protokolliert. Es gibt
  keine periodische Neustartschleife und keine Behauptung, ein gespeichertes Flag
  überlebe eine Prozess- oder Bluetooth-Neustartsituation zuverlässig.

### Berechtigungen

Das Manifest behält den bisherigen Kompatibilitätspfad ohne
`neverForLocation`. Zusätzlich zu den Android-Bluetoothrechten benötigt dieser
Pfad präzisen Standortzugriff; eine Registrierung aus dem Hintergrund braucht
die passende Hintergrundfreigabe. Die App bietet diese Freigabe getrennt und mit
Begründung an. Ablehnen bleibt möglich. Bei fehlender Freigabe gibt es in den
Geräteeinstellungen einen Hinweis mit einem Weg zu den Android-App-Einstellungen.
GPS-Positionen werden dabei weder abgefragt noch gespeichert. Die App hat
weiterhin keine Internetberechtigung.

### Messwerte und Zeitpunkte

- `latestMeasurement(address)` wählt den neuesten gültigen Live- oder
  Advertising-Wert anhand seiner Empfangszeit. `connected` entscheidet nicht
  mehr darüber, welcher Messwert angezeigt wird.
- Suche, Verbindungsaufbau, Trennung und erneute Auswahl desselben Geräts löschen
  die letzten Werte nicht. Erst ein jüngerer Messwert aktualisiert Wert und
  Zeitpunkt. Ein Namenspaket oder das Laden eines Caches erzeugt keinen neuen
  Messzeitpunkt.
- Verzögerte Scanergebnisse verwenden die Android-Beobachtungszeit, statt ihre
  spätere Zustellzeit als frische Messung auszugeben. Doppelte und ältere
  Ergebnisse dürfen den Cache nicht zurücksetzen.
- Letzte Live-Werte, bestätigter Batterietyp, SOC-Kurve und Firmwaredaten werden
  mit ihren ursprünglichen Zeitpunkten nach Geräteadresse gespeichert. Beim
  Prozessstart erscheinen diese Daten sofort; GATT-Abfrage-Caches gelten dabei
  zunächst als erneut zu prüfen.
- Die Modulreichweite wird getrennt dargestellt. Eine bestehende Verbindung oder
  eine bestätigte Sichtung innerhalb von 30 Sekunden gilt in der UI als aktuell.
  Diese 30 Sekunden sind eine Anzeige-Regel, kein nachgewiesenes Sendeintervall
  des BM2. Fehlende Rechte, ausgeschaltetes Bluetooth und fehlende aktuelle
  Sichtungen sind eigene Zustände. Ein alter Messwert bleibt auch dann sichtbar.

### Einstellungen und Bedienung

- Der Anzeigename wird reaktiv angezeigt. Speichern ist ohne gültige tatsächliche
  Änderung deaktiviert und nach erfolgreicher Übernahme wieder deaktiviert.
- Beim Öffnen der Batterieparameter ist der letzte bestätigte Batterietyp
  vorausgewählt. Ist er unbekannt, wird keine Batterieart erfunden.
- Batterietyp, benutzerdefinierter Modus und SOC-Kurve sind zunächst lokale
  Entwürfe. Erst „Einstellungen speichern“ überträgt sie. „Abbrechen“ verwirft
  den Entwurf. Der frühere manuelle Neuladen-Knopf entfällt.
- E8- und E9-Schreibvorgänge erfolgen nacheinander. Erfolg wird erst nach
  passendem Rücklesen gemeldet. Eine Änderung um 0,01 V bleibt eine echte Änderung;
  Vergleiche verwenden die Hundertstelauflösung des Protokolls.
- Während der Übertragung verhindert die Oberfläche einen zweiten Speichervorgang
  sowie Abbrechen/Trennen innerhalb des Dialogs. Ein Verbindungsabbruch oder das
  Verlassen der App führt zu einer Fehlermeldung, niemals zu einem behaupteten
  Speichererfolg. Ein bereits übertragener Teil kann dann im Modul stehen und
  wird beim erneuten Öffnen zurückgelesen.
- Geräteinformationen werden beim Eintritt automatisch geladen. Ein gültiger
  Cache derselben ununterbrochenen GATT-Sitzung wird wiederverwendet. Nach einer
  Trennung werden Firmware und History-Anzahl erneut abgefragt; vorhandene Daten
  bleiben währenddessen sichtbar. Der manuelle Firmware-Leseknopf entfällt.
- Einstellungen öffnen höchstens einen eigenen Verbindungsversuch pro Eintritt.
  Beim Schließen wird nur eine für diese Seite automatisch gestartete Verbindung
  beendet. Eine zuvor manuell aufgebaute Verbindung bleibt bestehen.
- Die obere Empfangsstatuszeile ist entfernt. Die untere Navigation heißt
  „Übersicht“, „Startvorgang“, „Ladetest“, „Fahrten“, „History“ und verwendet fünf
  konsistente VectorDrawables.

## Verifikation und Grenzen

Die Änderungen enthalten gezielte Regressionstests für den Erhalt von Messwerten,
Quellenwechsel, ältere/doppelte Snapshots, Geräteisolation, Cache-Invalidierung
und Zeitstempel. Der vollständige Android-Build und seine Testergebnisse werden
über den zugehörigen Pull Request dokumentiert.

Die fünf Navigationssymbole wurden aus den tatsächlichen VectorDrawable-Pfaden
gerendert und visuell geprüft. Ein Emulator- oder BM2-Hardwaretest wird dadurch
nicht ersetzt.

### Gezielter Gerätetest

1. Ein bekanntes BM2 auswählen, Messwert merken, App verlassen und erneut öffnen.
   Der alte Wert bleibt stehen; jüngere Daten aktualisieren den Zeitstempel.
2. Bei sichtbarer App GATT verbinden und trennen. Die Anzeige wird zu keinem
   Zeitpunkt zwischen vorhandenen Messwerten leer.
3. Hintergrundfreigabe erteilen, Bildschirm ausschalten und das Modul erst danach
   wieder erreichbar machen. Nach Empfang muss ein neuer Cache-Zeitpunkt
   vorliegen. Dies auch nach normalem Prozessverlust prüfen.
4. Hintergrundfreigabe ablehnen: Die geöffnete App empfängt auch nach Ablauf des
   aktiven Suchfensters weiter. Beim Verlassen verspricht sie keinen Empfang.
5. Bluetooth aus/an prüfen; Messwerte bleiben erhalten und die Erkennung nimmt
   bei lebendem Prozess wieder auf. Bei bereits beendetem Prozess ist die
   Wiederaufnahme nach zusätzlichem Bluetooth-Neustart gerätespezifisch zu prüfen.
6. Name unverändert/geändert/gespeichert prüfen. Batterietyp ändern und abbrechen;
   beim erneuten Öffnen muss der bestätigte Modulwert erscheinen. Anschließend
   speichern und Rücklesen prüfen, einschließlich einer Änderung um 0,01 V.
7. Geräteinformationen zweimal innerhalb derselben Verbindung öffnen, dann
   trennen und erneut öffnen: nur der letzte Fall benötigt eine neue Abfrage.
8. Zwischen zwei bekannten Modulen wechseln. Messwerte, Namen, Batterieparameter
   und Warnungszustände dürfen nicht zwischen Geräten übernommen werden.

**Plattformgrenze:** „Stopp erzwingen“ ist kein normaler Hintergrundwechsel.
Android hält eine ausdrücklich gestoppte App an; Android 15 und neuer löschen
dabei auch ihre PendingIntents. Erst eine Nutzeraktion wie das erneute Öffnen
ermöglicht die Registrierung wieder. Hersteller-Energiesparregeln und die
tatsächliche BM2-Hardware bleiben Gegenstand des Gerätetests.

## Primärquellen

Die folgenden Quellen wurden am 21. Oktober 2026 geprüft. Android-Dokumentation
und der AOSP-Hauptzweig können sich ändern.

- [Android: Communicate in the background](https://developer.android.com/develop/connectivity/bluetooth/ble/background)
- [Android: BluetoothLeScanner](https://developer.android.com/reference/android/bluetooth/le/BluetoothLeScanner)
- [Android: Android 15 package stopped state](https://developer.android.com/about/versions/15/behavior-changes-all)
- [AOSP: ScanController](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/android/app/src/com/android/bluetooth/le_scan/ScanController.java), `registerPiAndStartScan`
- [AOSP: Bluetooth Utils](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/android/app/src/com/android/bluetooth/Utils.java), `checkCallerHasFineLocation`

Kann Richtigkeit nicht garantieren – bitte verifizieren.
