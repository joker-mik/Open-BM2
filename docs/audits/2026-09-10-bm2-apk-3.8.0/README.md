# BM2 3.8.0 APK – Firmware-/OTA-Audit

Stand: 2026-09-10

Untersuchte Datei: `BM2_3.8.0_APKPure.apk`

- Größe: `23,118,695` Byte
- SHA-256: `7fcdf2a2e2416f3f0655c8c704f97e1b2e37c6d8951a5bf84c82c93da1bbc94d`

Dieser Audit dokumentiert die statisch aus der hochgeladenen APK rekonstruierte Firmware-Auswahl und den Download-/OTA-Pfad. Die wichtigsten Aussagen sind direkt an Klassen, Methoden und DEX-Codepfade gebunden.

## Wichtigstes Ergebnis

**Bestätigt:** Die App entscheidet `batterymonitor2` versus `bm2ch852` **nicht anhand von V8 oder V9**, sondern anhand des am verbundenen Gerät erkannten OTA-GATT-Dienstes.

Für ein normales BM2 ist `ptype=batterymonitor2` der Default. Wenn der alternative OTA-Dienst erkannt wird, setzt die App `ptype=bm2ch852`.

Damit ist erklärt, warum das untersuchte V9-Gerät nicht denselben Serverpfad wie ein klassisches V8-Gerät verwendet: Die App hat für dieses konkrete Gerät bereits auf BLE-/GATT-Ebene einen anderen OTA-Typ erkannt.

Siehe [FIRMWARE_OTA.md](FIRMWARE_OTA.md) für den vollständigen Ablauf.

## Konsequenz für die V8/V9-Hypothese

**Glaube ich:** Die These „gleiche BM2-Funktionen, aber andere Hardware-/Bootloaderplattform“ ist durch die APK deutlich plausibler geworden. Beide Varianten verwenden die normale BM2-Kommunikation über FFF0/FFF3/FFF4, aber für Firmware-Updates existieren zwei getrennte OTA-Dienste und zwei getrennte Updateimplementierungen.

**Nicht bewiesen:** Dass V8 und V9 denselben Quellstand, dieselben Binärbytes oder exakt dieselben Algorithmen enthalten. Ebenfalls nicht bewiesen ist, dass beide Firmwarestände tatsächlich gleichzeitig veröffentlicht wurden.

## Wichtige Korrektur zur bisherigen Suche

Der alternative `bm2ch852`-Updater akzeptiert Intel-HEX-Dateien (`.hex`/`.HEX`). Deshalb war eine Suche nur nach `BatteryMonitor2_..._V0009_0_A/B.bin` zu eng. Für diese Gerätefamilie kann das Serverfeld `fileType` plausibel `hex` sein.

## Serverbeobachtung

Mit den vom realen Gerät abgeleiteten Parametern liefert `ptype=bm2ch852` bei `vm=1` und `vm=8` `NotUpgradeVersion` / `data=null`. Mit derselben MAC und `ptype=batterymonitor2` liefert der Server V8-A.

Das beweist, dass `ptype` einen anderen Firmwarekatalog bzw. eine andere Upgradeauswahl adressiert. Es beweist **nicht**, dass für `bm2ch852` grundsätzlich kein Firmwareimage auf dem Server liegt; nur `queryFirmUpgrade` gibt für die getesteten Kombinationen keinen Datensatz zurück.

## Sicherheitsrelevanter Hinweis

Ein per Hand erzwungenes `ptype=batterymonitor2` und der dadurch erhaltene V8-Link sind **kein Kompatibilitätsnachweis** für ein Gerät, das die Original-App als `bm2ch852` klassifiziert. Die APK wählt für beide Fälle sogar unterschiedliche Flash-/OTA-Implementierungen.
