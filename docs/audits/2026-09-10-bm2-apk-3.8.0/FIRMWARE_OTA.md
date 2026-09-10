# Firmwareabfrage und OTA-Auswahl in BM2 3.8.0

## 1. Woher kommt `ptype`?

Die zentrale Methode ist:

`com.dc.battery.monitor2.activity.FirmUpActivity.w()`

Sie beginnt mit:

```text
ptype = "batterymonitor2"

if bleName == "Li Battery Monitor":
    ptype = "bm2li"
else if DeviceBean.bleBluetooth.l == true:
    ptype = "bm2ch852"
```

Danach baut sie den POST für

```text
https://api.quicklynks.com/v1/versionInterface?
```

mit folgenden Feldern:

```text
mac       = aktuelle Geräte-MAC
vm        = lokal gespeicherte Firmwareversion
vflag     = lokal gespeichertes A/B-Flag, falls vorhanden
method    = queryFirmUpgrade
lang      = en oder cn
ptype     = Ergebnis der obigen Auswahl
typeCode  = c4dd4cd7dc0db51e
localZone = Zeitzonenoffset in Stunden
```

**Bestätigt:** `vm=9` bewirkt also nicht `bm2ch852`. Entscheidend ist das Bool-Feld `ble/a.l`.

## 2. Was ist `ble/a.l`?

Die Klasse `com.dc.battery.monitor2.ble.a` enthält neben dem normalen BM2-Messdienst zwei OTA-Servicefamilien.

### Klassischer OTA-Dienst

```text
Service:        f000ffc0-0451-4000-b000-000000000000
Characteristic: f000ffc1-0451-4000-b000-000000000000
Characteristic: f000ffc2-0451-4000-b000-000000000000
```

### Alternativer OTA-Dienst

```text
Service:        0000fee0-0000-1000-8000-00805f9b34fb
Characteristic: 0000fee1-0000-1000-8000-00805f9b34fb
```

### Normaler BM2-Kommunikationsdienst

```text
Service:        0000fff0-0000-1000-8000-00805f9b34fb
Notify/Read:    0000fff4-0000-1000-8000-00805f9b34fb
Write:          0000fff3-0000-1000-8000-00805f9b34fb
```

In `com.dc.battery.monitor2.ble.a$d.handleMessage()` wird nach der GATT-Service-Erkennung zuerst nach `f000ffc0...` gesucht. Ist dieser Dienst vorhanden, wird:

```text
l = false
```

gesetzt und FFC1/FFC2 werden eingerichtet.

Ist FFC0 nicht vorhanden, sucht die App nach `0000fee0...`. Wird FEE0 gefunden, setzt sie:

```text
l = true
```

und richtet FEE1 ein.

Damit lautet die nachgewiesene Kette:

```text
GATT enthält FFC0
    -> l=false
    -> ptype=batterymonitor2 (außer Li-Sonderfall)
    -> klassischer OTA-Updater

GATT enthält kein FFC0, aber FEE0
    -> l=true
    -> ptype=bm2ch852 (außer Li-Sonderfall)
    -> alternativer OTA-Updater
```

**Bestätigt:** Das ist die Ursache, warum ein Gerät mit demselben sichtbaren BM2-Messprotokoll eine andere Firmwarefamilie beim Server anfragen kann.

## 3. Wann wird `queryFirmUpgrade` ausgeführt?

Es gibt mindestens zwei relevante Wege.

### A. Firmware-Aktualisierungsseite

`FirmUpActivity.t()` zeigt zunächst `LastFirmwareFragment`. Wenn keine bereits per Intent übergebene Upgradeinformation vorhanden ist und die App das Gerät als verbunden betrachtet, ruft sie `FirmUpActivity.w()` auf.

`w()` führt dann direkt den oben beschriebenen POST aus.

Die Antwort wird in `FirmUpActivity$a.onSuccess()` als `FirmUpResponse` geparst. Nur wenn

```text
data != null
und
data.url nicht leer
```

ist, ruft die App

```text
FirmUpActivity.A(Float.parseFloat(data.vm), data.url, data.fileType)
```

auf und zeigt damit die Oberfläche für ein verfügbares Update.

**Wichtig:** Der Server muss also bereits bei `queryFirmUpgrade` die Download-URL liefern. Die App konstruiert den Firmware-Dateinamen nicht selbst.

### B. Automatische Abfrage nach Ermittlung der klassischen Firmwareinformationen

`BleService.P(mac)` baut praktisch denselben `queryFirmUpgrade`-Request mit derselben `ptype`-Auswahl.

Beim klassischen OTA-Pfad liest `BleService.a(BluetoothGatt, BluetoothGattCharacteristic)` einen kleinen Firmware-/Image-Header vom Gerät. Daraus werden mindestens gespeichert:

- Firmwareversion
- `vFlag` A oder B

Danach ruft die Methode unmittelbar `BleService.P(mac)` auf.

Das ist wichtig: Für klassische Geräte findet die Serverabfrage **nach** dem Einlesen des lokalen Firmware-Headers statt.

Für den alternativen OTA-Pfad (`l=true`) verzweigt `BleService.V()` dagegen direkt in `e1()` statt in diesen klassischen Header-Leseweg. Damit ist auch auf Geräteebene der Ablauf verschieden.

## 4. Warum bekam das untersuchte V9-Gerät keinen V8-Link?

Die bisher beobachteten Servertests passen exakt zur APK:

```text
reales/abgeleitetes ptype=bm2ch852
    -> NotUpgradeVersion
    -> data=null
    -> keine URL

manuell erzwungenes ptype=batterymonitor2
    -> Success
    -> V8-A
    -> URL vorhanden
```

Die App würde beim realen Gerät `batterymonitor2` nur verwenden, wenn dessen BLE-Objekt `l=false` ist (oder die GATT-Erkennung noch nicht in den alternativen Zustand gelangt ist). Erkennt sie FEE0 und setzt `l=true`, fragt sie bewusst `bm2ch852` an.

**Bestätigt:** Das erklärt, warum der manuelle Python-/curl-Test mit `batterymonitor2` V8 liefert, während die Original-App für das reale V9-Gerät keinen Downloadlink erhält.

**Nicht bewiesen:** Warum der Quicklynks-Server für `bm2ch852` keinen Datensatz zurückgibt. Mögliche Erklärungen sind u.a. „V9 ist bereits aktuell“, kein OTA-Datensatz für diese Kombination, ein anderer erforderlicher Parameter oder eine serverseitige Geräte-/Variantenregel. Ohne Serverdaten ist keine dieser Erklärungen bestätigt.

## 5. Was passiert mit der gelieferten URL?

Die URL aus `FirmUpResponse.DataBean.url` wird an `HasNewFragment` weitergereicht. Erst wenn der Nutzer das Update startet, führt `HasNewFragment.n(url)` einen HTTP GET auf genau diese URL aus. `FileCallback` speichert die Datei lokal; anschließend wird sie an

```text
DeviceBean.bleBluetooth.L(file, callbacks...)
```

übergeben.

`ble/a.L()` entscheidet erneut anhand desselben Flags `l`:

```text
l == true  -> z0.e
l == false -> y0.c
```

Damit sind Produkttyp und Flashtransport konsistent gekoppelt.

## 6. Die beiden Firmwareformate unterscheiden sich

### Klassischer Pfad (`l=false`, `y0.c`)

`y0.c.j(File)` liest die Firmwaredatei binär in einen Bytepuffer. Die ersten Bytes werden als Imageheader interpretiert. Dieser Pfad passt zu den bekannten V8-`.bin`-Images.

### Alternativer Pfad (`l=true`, `z0.e`)

`z0.e` verwendet `z0.d` zum Einlesen der Datei. `z0.d.d(File)` prüft ausdrücklich auf Dateinamen, die auf

```text
hex
```

oder

```text
HEX
```

enden, und implementiert einen Intel-HEX-artigen Parser: Zeilen müssen mit `:` beginnen; Adresse, Record-Typ, Länge und Daten werden als Hexwerte geparst. Es werden u.a. Extended-Segment-/Extended-Linear-Address-Records behandelt.

**Bestätigt:** Der alternative OTA-Updater erwartet HEX-Dateien. Das ist eine wesentliche neue Spur für die Suche nach der Firmware des V9-Geräts.

## 7. Was bedeutet `bm2ch852`?

**Bestätigt:** Es ist der von der App verwendete API-Produkttyp für Geräte, bei denen der alternative FEE0-OTA-Dienst erkannt wurde.

**Glaube ich:** Der Name weist auf eine andere Hardware-/Bootloaderfamilie hin.

**Unsicher:** Ob `ch852` tatsächlich die genaue MCU-Bezeichnung ist. Der String allein reicht nicht, um den verbauten Mikrocontroller sicher zu identifizieren. Auch ein GATT-Service ist letztlich Software und kein physischer Chipnachweis.

## 8. Konsequenz für weitere V9-Suche

Nicht nur nach

```text
BatteryMonitor2_*_V0009_0_A.bin
BatteryMonitor2_*_V0009_0_B.bin
```

suchen.

Zusätzlich relevant sind:

```text
bm2ch852
V0009
.hex
.HEX
queryFirmUpgrade
fileType=hex
```

Der konkrete Dateiname bleibt unbekannt, solange der Server keinen `data`-Datensatz für diese Firmwarefamilie liefert.

## 9. Flash-Sicherheit

**Nicht** die V8-A/B-Binärdatei auf das V9-Gerät schreiben, nur weil ein manuell gefälschter `ptype=batterymonitor2`-Request diese Datei liefert. Die Original-App hat gerade für das als `bm2ch852` erkannte Gerät einen anderen Parser und einen anderen Flashtransport vorgesehen. Das ist ein starker Hinweis, dass die Updatepakete nicht blind austauschbar sind.
