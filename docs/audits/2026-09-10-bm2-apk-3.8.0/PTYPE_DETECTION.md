# Exakte `ptype`-Erkennung in BM2 3.8.0

Stand: 2026-09-10

## Kurzfassung

Für die Firmwareabfrage verwendet die OEM-App genau folgende Priorität:

```text
ptype = "batterymonitor2"

if bleName ist NICHT leer:
    if bleName == "Li Battery Monitor":
        ptype = "bm2li"
    else if bleBluetooth.l == true:
        ptype = "bm2ch852"
```

Damit ist die Klassifikation für einen normal verbundenen BM2 sehr gut rekonstruierbar.

## DEX-Belege

Die drei Literale `batterymonitor2`, `bm2li` und `bm2ch852` kommen in `classes.dex` jeweils nur in drei firmwarebezogenen Requestmethoden vor:

1. `com.dc.battery.monitor2.activity.FirmUpActivity.w()`
2. `com.dc.battery.monitor2.ble.BleService.P(String)`
3. `com.dc.battery.monitor2.ui.devicemanagerview.f.o(String)`

Alle drei Methoden implementieren dieselbe Entscheidung und senden danach `ptype` an `https://api.quicklynks.com/v1/versionInterface?` mit `method=queryFirmUpgrade`.

Für `com.dc.battery.monitor2.ble.a.l:Z` wurde zusätzlich eine Feld-Xref-Prüfung über den gesamten App-DEX durchgeführt. Es gibt genau zwei explizite Schreibzugriffe (`iput-boolean`) auf dieses Feld; beide liegen in `com.dc.battery.monitor2.ble.a$d.handleMessage()` während der GATT-Diensterkennung:

```text
FFC0 vorhanden
  -> l = false

FFC0 nicht vorhanden, FEE0 vorhanden
  -> l = true
```

Die relevanten Dienste sind:

```text
klassischer OTA-Dienst:
f000ffc0-0451-4000-b000-000000000000

alternativer OTA-Dienst:
0000fee0-0000-1000-8000-00805f9b34fb
```

Das Feld `l` wird danach u. a. von den drei `ptype`-Requestpfaden und vom OTA-Dispatcher `ble.a.L(...)` gelesen. Im Konstruktor wird `l` nicht explizit gesetzt; als Java-Boolean-Instanzfeld startet es deshalb mit `false`.

## Entscheidungsmatrix

| Zustand zum Zeitpunkt der Anfrage | Gesendetes `ptype` |
|---|---|
| `bleName == "Li Battery Monitor"` | `bm2li` |
| anderer, nichtleerer Name + FFC0 erkannt | `batterymonitor2` |
| anderer, nichtleerer Name + FFC0 fehlt + FEE0 erkannt | `bm2ch852` |
| `bleName` leer | `batterymonitor2` |
| weder FFC0 noch FEE0 erkannt, Name nicht Lithium | `batterymonitor2` (Default; das beweist noch keine erfolgreiche OTA-Kompatibilität) |
| FFC0 und FEE0 beide vorhanden | `batterymonitor2`, weil FFC0 zuerst geprüft wird |

Wichtig: `Li Battery Monitor` hat Vorrang vor `l=true`. Ein Lithium-Gerät würde daher `bm2li` senden, auch wenn der alternative Dienst vorhanden wäre.

## Sicherheitsgrad

**Bestätigt / sehr hohe Sicherheit (ca. 99 % für App-Version 3.8.0):** Wir können aus den GATT-Diensten plus BLE-Namen vorhersagen, welches `ptype` die untersuchte OEM-App bei einer Firmwareabfrage verwendet. Die Aussage stützt sich nicht nur auf Stringsuche, sondern auf die vollständige Kontrollflusskette und die Xrefs auf das Auswahlfeld.

Die verbleibende Unsicherheit betrifft nicht den rekonstruierten App-Code, sondern Laufzeitzustände: unvollständige Service Discovery, leerer Geräte-Name, Verbindungsabbruch oder eine andere App-Version könnten zu einem anderen Zustand führen.

**Nicht dasselbe:** `ptype` ist eine Software-/Backend-Klassifikation der App. Daraus folgt nicht mit 99 % Sicherheit, welcher physische Mikrocontroller auf der Platine sitzt. Insbesondere identifiziert die generische 16-Bit-UUID FEE0 allein keinen bestimmten Chip.

## Bezug zum realen V9-Gerät

Der Logcat der OEM-App enthält einen tatsächlich von `FirmUpActivity` aufgebauten Request mit `ptype=bm2ch852` und `vm=9`. Damit ist zusätzlich dynamisch belegt, dass die App das untersuchte reale Gerät zum Zeitpunkt dieser Anfrage als `bm2ch852` klassifiziert hatte.

Die MAC-Adresse wird in der Repository-Dokumentation bewusst nicht ausgeschrieben.
