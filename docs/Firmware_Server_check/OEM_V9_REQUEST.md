# Firmware-Check des beobachteten V9-/`bm2ch852`-Moduls

Stand: 2026-09-11

Dieses Dokument beschreibt die **tatsaechlich in BM2 3.8.0 rekonstruierte und im Logcat beobachtete Firmware-Abfrage** fuer das untersuchte V9-Modul. Geraetekenner sind absichtlich anonymisiert.

## Warum dieses Modul `ptype=bm2ch852` verwendet

Die OEM-App waehlt den Produkttyp nicht aus `vm=9`, sondern aus BLE-Name und erkanntem OTA-GATT-Dienst:

```text
Default: ptype=batterymonitor2
wenn BLE-Name == "Li Battery Monitor": ptype=bm2li
sonst wenn FFC0 fehlt und FEE0 erkannt wurde: ptype=bm2ch852
```

Fuer das untersuchte V9-Modul wurde der alternative OTA-Dienst `FEE0/FEE1` erkannt. Deshalb sendete die OEM-App **`ptype=bm2ch852`**.

## Tatsaechlich beobachtete Serveranfrage

```text
POST https://api.quicklynks.com/v1/versionInterface?
Content-Type: application/x-www-form-urlencoded

method=queryFirmUpgrade
vm=9
ptype=bm2ch852
localZone=2
lang=cn
mac=<DEVICE_MAC>
typeCode=c4dd4cd7dc0db51e
```

**Bestaetigt:** In diesem beobachteten Request war **kein `vflag`** enthalten. Der Mitschnitt scheiterte danach an der DNS-Aufloesung; es gab in diesem Lauf keine Serverantwort und keinen Firmwaredownload.

## Gesendete Parameter

| Parameter | Beobachteter Wert | Bedeutung / Herkunft |
|---|---|---|
| `method` | `queryFirmUpgrade` | fester Methodenname fuer die Upgrade-Abfrage |
| `mac` | `<DEVICE_MAC>` | BLE-MAC des ausgewaehlten Geraets; anonymisiert |
| `vm` | `9` | lokal bekannte Firmwareversion |
| `ptype` | `bm2ch852` | aus der FEE0-OTA-Servicefamilie abgeleitet |
| `lang` | `cn` | App setzt `en` nur bei englischer Locale, sonst `cn` |
| `typeCode` | `c4dd4cd7dc0db51e` | fester App-/Backendwert |
| `localZone` | `2` | UTC-Offset in Stunden |
| `vflag` | **nicht gesendet** | wird nur bei nichtleerem lokalem A/B-Wert hinzugefuegt |

## Nicht gesendete Parameter

Im rekonstruierten `queryFirmUpgrade`-Request gibt es **keine** zusaetzlichen Felder fuer:

```text
Firmware-Dateiname
Download-Pfad / downFile
fileType
HEX-/BIN-Auswahl
OTA-Service-UUID
Hardware-Revision
MCU-/Chipbezeichnung
Batterietyp
SOC-Kennlinie
separate Seriennummer
IMEI / Android-ID / Telefonnummer
GPS-Koordinaten
```

Download-URL und `fileType` kommen erst aus einer erfolgreichen Serverantwort. Die App konstruiert den Firmware-Dateinamen fuer `queryFirmUpgrade` nicht selbst.

## Rolle von `vflag`

Beim klassischen FFC0/BIN-Pfad kann die App aus einem lokalen Firmware-/Image-Header ein A/B-Flag uebernehmen und bei nichtleerem Wert als `vflag` mitsenden.

Beim beobachteten V9-/FEE0-Request war **kein `vflag`** vorhanden. Fuer die Nachbildung dieses konkreten Requests darf daher nicht kuenstlich `vflag=A` oder `vflag=B` ergaenzt werden.

## Neutralisiertes Beispiel

```text
method=queryFirmUpgrade&vm=9&ptype=bm2ch852&localZone=2&lang=cn&mac=11%3A22%3A33%3A44%3A55%3A66&typeCode=c4dd4cd7dc0db51e
```

Die Reihenfolge der Formfelder ist fuer die dokumentierte Semantik nicht entscheidend; relevant sind Namen und Werte.

## Bisherige Serverbeobachtung

**Bestaetigt:** Manuelle Abfragen mit `ptype=bm2ch852` lieferten fuer getestete `vm`-Werte keinen aktiven Upgrade-Datensatz (`NotUpgradeVersion`, `data=null`). Bei kuenstlich geaendertem `ptype=batterymonitor2` kann der Server dagegen eine klassische V8-BIN-Firmware anbieten.

Das ist **kein** Kompatibilitaetsnachweis fuer das V9-Modul. Die OEM-App koppelt `bm2ch852` an einen anderen FEE0/HEX-OTA-Pfad.

## Datenschutzregel

Echte BLE-MACs, persoenliche Geraete-Aliase, Kennzeichen, VINs, Accountdaten und lokale Benutzerpfade gehoeren nicht in die oeffentliche Dokumentation. Beispiele verwenden `11:22:33:44:55:66` oder `<DEVICE_MAC>`.
