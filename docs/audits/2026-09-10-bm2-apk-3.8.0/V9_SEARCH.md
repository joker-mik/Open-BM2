# Suche nach V9-/`bm2ch852`-Hinweisen

Stand: 2026-09-10

## APK-interne Suche

Die hochgeladene BM2-3.8.0-APK wurde zusätzlich nach folgenden Begriffen und Artefakten durchsucht:

```text
bm2ch852
batterymonitor2
bm2li
V0009
V9
version 9
firmware
queryFirmUpgrade
fileType
.hex / .HEX
quicklynks
```

Ergebnis:

- `bm2ch852` erscheint im App-Code nur in den drei `queryFirmUpgrade`-Requestpfaden, die in `PTYPE_DETECTION.md` dokumentiert sind.
- `batterymonitor2` und `bm2li` erscheinen dort in derselben Auswahlkette.
- Es wurde kein eingebetteter V9-Firmwaredateiname und kein alternativer Quicklynks-Firmwareendpunkt gefunden.
- Die APK enthält keine eingebettete `.hex`- oder BM2-`.bin`-Firmwaredatei. Der einzige `.bin`-Eintrag im APK-ZIP ist `DebugProbesKt.bin` und hat mit der BM2-Firmware nichts zu tun.
- Der alternative OTA-Parser `z0.d` akzeptiert Dateien, deren Name auf `hex` oder `HEX` endet, und verarbeitet Intel-HEX-artige Records.
- Der einzige Quicklynks-Endpunkt für die Firmwareabfrage, der im App-Code direkt referenziert wird, ist `https://api.quicklynks.com/v1/versionInterface?`.
- Die Strings `V009_O_MR1` und ähnliche `V001_N`, `V005_O`, `V010_P`, `V015_S` liegen in einem Android-/Bibliothekskontext und sind keine BM2-Firmwarebezeichnungen; es gibt keine Code-Xref, die sie mit `FirmUpActivity`, `BleService`, `queryFirmUpgrade` oder dem OTA-Pfad verbindet.

## Logcat

Im untersuchten Logcat gibt es genau eine konkrete `versionInterface`-Firmwareabfrage der OEM-App. Sie enthält:

```text
method=queryFirmUpgrade
vm=9
ptype=bm2ch852
```

und scheitert in diesem Lauf an DNS-Auflösung (`UnknownHostException`). Es gibt in diesem Log keinen erfolgreichen BM2-Firmwaredownload, keinen `downFile`-Aufruf und keine `.hex`-URL.

## Öffentliche Suche

Öffentliche Web- und GitHub-Suchen nach `bm2ch852`, `BatteryMonitor2 V0009`, `BatteryMonitor2 .hex`, `bm2ch852 firmware` und Kombinationen mit Quicklynks ergaben keinen belastbaren V9-Dateinamen oder Downloadpfad.

Die FEE0/FEE1-UUIDs sind öffentlich in vielen anderen BLE-Projekten zu finden und daher **keine eindeutige Chip- oder Herstellerkennung**. Beispiele sind Mi-Band-/Huami-Projekte und andere BLE-Geräte. Die Tatsache, dass BM2 3.8.0 FEE0/FEE1 als alternativen OTA-Pfad nutzt, ist app-spezifisch; aus der UUID allein lässt sich kein bestimmter Mikrocontroller ableiten.

Externe Treffer können falsch oder unvollständig sein: **Kann Richtigkeit nicht garantieren – bitte verifizieren.**

## Schlussfolgerung

**Bestätigt:** In der untersuchten APK existiert kein versteckter statischer V9-Link, kein eingebetteter V9-Dateiname und kein zweiter offensichtlicher Firmware-Serverpfad.

**Glaube ich:** Wenn V9 jemals als OTA für `bm2ch852` verteilt wurde, kam die konkrete URL dynamisch aus dem Backend oder aus einem inzwischen nicht mehr aktiven Datensatz. Die aktuelle App enthält die technische Fähigkeit, eine solche Datei herunterzuladen und als HEX zu verarbeiten, aber keinen konkreten V9-Pfad.

**Nicht bewiesen:** dass V9 nie serverseitig existiert hat oder nie OTA-fähig war.
