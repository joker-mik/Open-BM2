# Open BM2 – Protokoll- und Entwicklungsnotizen

Stand: 2026-09-09

Dieses Dokument sammelt die bisher bekannten technischen Details zum BM2 und trennt bewusst zwischen bestätigten Erkenntnissen, plausiblen Annahmen und offenen Punkten. Es soll beim Weiterentwickeln von Open-BM2 als technische Referenz dienen.

## Konfidenz

- **Bestätigt:** hohe Sicherheit; durch vorhandenen Open-BM2-Code, Tests, reale Captures oder reproduzierbares Verhalten gestützt.
- **Glaube ich:** mittlere Sicherheit; plausibel und teilweise gestützt, aber noch nicht ausreichend am realen Gerät validiert.
- **Unsicher:** Hypothese oder Heuristik.
- **Weiß ich nicht:** aktuell keine belastbare Aussage möglich.

---

# 1. Gerätefamilie und Erkennung

## 1.1 BM2 / kompatible Namen

**Bestätigt:** Die BM2-Familie kann unter mehreren BLE-Namen erscheinen. In Open-BM2 werden derzeit diese Namen akzeptiert:

- `Battery Monitor`
- `ZX-1689`
- `Li Battery Monitor`

**Bestätigt:** Der BLE-Name allein ist kein sicherer Modell-Identifier. Für die Protokollerkennung sind GATT-Service, Characteristic-Struktur und erfolgreiche Entschlüsselung aussagekräftiger.

**Empfehlung:** Ein bereits eingerichtetes Gerät sollte über seine gespeicherte BLE-Adresse wiederverbunden werden. Der frei vergebene Gerätename in Open-BM2 ist nur ein lokaler Anzeigename und verändert den Namen des BLE-Geräts nicht.

## 1.2 Keine klassische Kopplung erforderlich

**Glaube ich:** Für die von uns getestete BM2-Kommunikation ist kein Android-Bonding/PIN-Pairing notwendig. Die App verbindet sich direkt per BLE-GATT und aktiviert Notifications.

---

# 2. BLE / GATT

## 2.1 UUIDs

**Bestätigt:**

| Funktion | Kurz-UUID | Vollständige UUID |
|---|---|---|
| BM2 Service | `FFF0` | `0000FFF0-0000-1000-8000-00805F9B34FB` |
| Write | `FFF3` | `0000FFF3-0000-1000-8000-00805F9B34FB` |
| Notify | `FFF4` | `0000FFF4-0000-1000-8000-00805F9B34FB` |
| CCCD | `2902` | `00002902-0000-1000-8000-00805F9B34FB` |

Open-BM2 schreibt Befehle auf `FFF3` und empfängt Antworten/Live-Daten über Notifications auf `FFF4`.

## 2.2 Verbindungsablauf

**Bestätigt:** Der derzeit sinnvolle Ablauf ist:

1. BLE-Gerät finden oder gespeicherte Adresse verwenden.
2. `connectGatt(..., TRANSPORT_LE)`.
3. Services ermitteln.
4. `FFF0` suchen.
5. `FFF3` als Write-Characteristic und `FFF4` als Notify-Characteristic holen.
6. MTU 247 anfragen. Das ist eine Optimierung, keine Protokollvoraussetzung.
7. Notifications auf `FFF4` aktivieren.
8. CCCD `2902` mit `ENABLE_NOTIFICATION_VALUE` schreiben.
9. Erst nach erfolgreichem CCCD-Write Protokollbefehle senden.

**Bestätigt:** Open-BM2 verwendet für `FFF3` derzeit `WRITE_TYPE_NO_RESPONSE`.

**Empfehlung:** Bulk-Operationen wie History, Crank und Ladetest nicht parallel starten. Der BLE-Client sollte immer genau einen aktiven Protokollmodus haben.

---

# 3. Verschlüsselung BM2

## 3.1 Algorithmus

**Bestätigt:**

- AES-128
- CBC
- NoPadding
- IV = 16 Nullbytes
- Befehle werden vor dem Verschlüsseln auf ein Vielfaches von 16 Byte mit Nullbytes aufgefüllt.

BM2-Key als Hex:

```text
6C 65 61 67 65 6E 64 FF FE 31 38 38 32 34 36 36
```

Als gemischte ASCII-Darstellung entspricht das ungefähr:

```text
leagend FF FE 1882466
```

Die beiden Bytes `FF FE` sind Binärwerte, keine druckbaren ASCII-Zeichen.

## 3.2 Wichtige Besonderheit bei mehreren AES-Blöcken

**Bestätigt:** Unsere V9-History-Captures zeigen, dass eingehende Daten blockweise behandelt werden müssen: Jeder 16-Byte-Block wird so entschlüsselt, als beginne er erneut mit dem Null-IV.

Das bedeutet praktisch:

```text
Block 1 -> AES-CBC mit IV=0
Block 2 -> AES-CBC mit IV=0
Block 3 -> AES-CBC mit IV=0
...
```

Nicht:

```text
gesamter Mehrblock-Stream als klassisch durchverkettetes CBC
```

Für normale Einblock-Befehle macht das keinen Unterschied. Für History und andere längere Transfers ist es entscheidend.

---

# 4. Befehlsübersicht BM2

| Funktion | Klartext-Befehl | Status |
|---|---:|---|
| Firmware-Version | `E5 02` | Bestätigt |
| Letzter Startvorgang | `E6 01` | Bestätigt, Framing noch weiter prüfen |
| History-Anzahl | `E7 01` | Bestätigt |
| History-Daten | `E3 00 00 00 XX XX XX` | Bestätigt |
| Batterietyp | `E8 01` | Glaube ich / Parser vorhanden |
| SOC-Kennlinie | `E9 01` | Unsicher / heuristisch |
| Ladetest Stufe 1 | `E1` | Glaube ich / Parser vorhanden |
| Ladetest Stufe 2 | `E2` | Glaube ich / Parser vorhanden |

Alle Befehle werden vor dem Schreiben auf `FFF3` AES-verschlüsselt.

---

# 5. Live-Daten – F5

## 5.1 Beispiel

Testframe:

```text
F5 4F 41 4C 00 10 00 20 ...Padding...
```

wird aktuell dekodiert als:

- Spannung: `0x4F4 / 100 = 12,68 V`
- Status: `0x1`
- SOC: `0x4C = 76 %`
- timeB: `0x0010`
- timeC: `0x0020`

## 5.2 Bit-/Nibble-Struktur

**Bestätigt:** Für die ersten 8 Byte verwenden wir derzeit folgende Interpretation:

```text
Byte 0      = F5
Byte 1      = Voltage[11:4]
Byte 2 high = Voltage[3:0]
Byte 2 low  = Status-Nibble
Byte 3      = SOC
Byte 4..5   = timeB, big-endian
Byte 6..7   = timeC, big-endian
```

Spannung:

```text
voltageRaw = 12-Bit-Wert
voltageV   = voltageRaw / 100
```

## 5.3 Status-Nibble

Der aktuelle UI-Code verwendet:

- `1` = Batterie in Ordnung
- `2` = Batterie niedrig
- `3` = Batterie leer
- `4` = Batterie wird geladen

**Unsicher:** Diese Bedeutungen sind noch nicht für alle Statuswerte mit realen Captures bestätigt. Der numerische Raw-Wert sollte deshalb intern immer erhalten bleiben.

## 5.4 timeB / timeC

**Bestätigt:** Beide Werte sind 16-Bit big-endian.

**Glaube ich:** Sie laufen mit einer 25-Hz-Zeitbasis und können zur zeitlichen Einordnung eines Startvorgangs verwendet werden. Die aktuelle Altersformel ist:

```text
ageSeconds = block * 120 - timeC / 25 + timeB / 25
```

Diese Formel ist in Tests abgedeckt, sollte aber noch mit mehreren realen Startvorgängen gegengeprüft werden.

---

# 6. Firmware-Version – E5

## 6.1 Anfrage

```text
E5 02
```

## 6.2 Antwort

**Bestätigt:** Der Parser sucht im entschlüsselten Datenstrom nach:

```text
FE FE E5
```

Direkt danach werden vier Bytes als big-endian Versionswert gelesen:

```text
FE FE E5 VV VV VV VV
         ^^^^^^^^^^^
         32-Bit-Version
```

Open-BM2 speichert:

- numerischen 32-Bit-Wert
- die vier Versionsbytes als Hex
- kompletten Raw-Frame als Hex

**Unsicher:** Wie dieser 32-Bit-Wert für jede Firmwaregeneration menschenlesbar formatiert werden soll. Bis weitere reale Versionen vorliegen, Raw-Hex immer mit speichern.

## 6.3 Firmware-Update

**Bestätigt:** Für Open-BM2 ist aktuell nur das lokale Auslesen der installierten Version vorgesehen. Firmware-Download/OTA ist bewusst nicht Teil des Offline-MVP.

---

# 7. History

## 7.1 Anzahl der gespeicherten Slots – E7

Anfrage:

```text
E7 01
```

Antwortformat:

```text
E7 AA BB CC
```

`AA BB CC` ist ein 24-Bit big-endian Zähler:

```text
count = (AA << 16) | (BB << 8) | CC
```

Beispiel:

```text
E7 00 00 1A -> 26 Slots
```

## 7.2 History anfordern – E3

Klartextstruktur:

```text
E3 00 00 00 AA BB CC
```

`AA BB CC` = gewünschte Anzahl, 24-Bit big-endian.

Beispiel für `0x010203` Punkte:

```text
E3 00 00 00 01 02 03
```

## 7.3 Transfer-Framing

**Bestätigt aus V9-Capture:**

Startmarker:

```text
FF FF FE
```

Gesamter Header ab diesem Marker:

```text
16 Byte
```

Danach folgen 4-Byte-Samples.

Endmarker:

```text
FF FE FE
```

## 7.4 4-Byte-Sample

**Bestätigt:** Das derzeit bekannte Layout ist:

```text
Byte 0      Byte 1      Byte 2      Byte 3
VVVVVVVV    VVVV KKKK   YYYYYYYY    YYYY EEEE
\___________/            \___________/
  12 Bit V                 12 Bit Y
```

Kurzform:

```text
VVV / K / YYY / E
```

Felder:

- `VVV`: 12-Bit Spannung, geteilt durch 100 -> Volt
- `K`: unbekanntes 4-Bit-Feld
- `YYY`: 12-Bit Sekundärwert, geteilt durch 100
- `E`: 4-Bit Ereignistyp

Berechnung:

```text
voltageRaw   = (byte0 << 4) | (byte1 >> 4)
unknownK     = byte1 & 0x0F
secondaryRaw = (byte2 << 4) | (byte3 >> 4)
eventType    = byte3 & 0x0F
```

## 7.5 Ereignisse

**Bestätigt aus den bisher verwendeten Captures:**

- `E = 0` -> normaler Messpunkt
- `E = 2` -> Motorstart
- `E = 3` -> Motor aus

**Bestätigt:** Bei Start-Ereignissen (`E=2`) hat `YYY` in einem realen Capture zur gemessenen Startspannung gepasst.

**Unsicher:** Bedeutung von `K` und Bedeutung von `YYY` bei allen anderen Ereignistypen.

**Unsicher:** Ob die interne Erkennung von `E=2`/`E=3` ausschließlich aus dem Spannungsverlauf entsteht oder zusätzlich den im BM2 vorhandenen MEMS-Beschleunigungssensor verwendet. Der Sensor ist hardwareseitig belegt; eine direkte Zuordnung zur OEM-Ereignislogik ist bisher nicht nachgewiesen. Siehe Abschnitt 19.

## 7.6 Reihenfolge und Zeitbasis

**Bestätigt:** Die History wird newest-first interpretiert; `slotIndex=0` ist der jüngste Slot.

**Glaube ich:** Ein Slot entspricht ungefähr zwei Minuten. Open-BM2 verwendet derzeit:

```text
ageMinutes = slotIndex * 2
```

Auch externe Erfahrungsberichte zur BM2-Familie nennen ein 2-Minuten-Intervall. Für absolute Zeitstempel sollte Open-BM2 das aber selbst sauber verankern.

## 7.7 Wichtiger Architekturpunkt: History lokal speichern

**Bestätigt:** Es ist unnötig und UX-seitig schlecht, bei jedem App-Start oder jeder Filteränderung die gesamte History erneut vom BM2 zu lesen.

Empfohlene Strategie:

1. History explizit vom Gerät synchronisieren.
2. Rohtransfer unverändert lokal speichern.
3. Beim Speichern einen `syncedAt`-Zeitpunkt festhalten.
4. Samples lokal dekodieren.
5. Jedem Sample einen geschätzten absoluten Zeitpunkt zuweisen:

```text
estimatedTimestamp = syncedAt - slotIndex * 2 Minuten
```

6. UI-Filter ausschließlich lokal anwenden.
7. Neuer BLE-Transfer nur über bewusstes „Aktualisieren“ oder eine später definierte Stale-Policy.

**Wichtig:** Nur `slotIndex * 2` zu speichern reicht für einen persistenten Cache nicht. Wenn die App einen Tag später geöffnet wird, ist `slotIndex=0` nicht mehr „jetzt“, sondern „zum Zeitpunkt der letzten Synchronisation“. Deshalb muss `syncedAt` mitgespeichert werden.

## 7.8 Datenmodell-Vorschlag

Für eine robuste lokale Datenbank:

```text
Device
- id
- bleAddress
- bluetoothName
- displayName

HistorySync
- deviceId
- syncedAt
- requestedCount
- receivedBytes
- rawFile / rawBlob

HistorySample
- deviceId
- syncedAt
- slotIndex
- estimatedTimestamp
- voltage
- unknownNibble
- secondaryRaw
- secondaryVoltage
- eventType
- rawValue
```

**Empfehlung:** Raw-Daten immer behalten. Wenn später ein Feld besser verstanden wird, kann die bestehende History neu dekodiert werden, ohne sie erneut vom Gerät lesen zu müssen.

---

# 8. Startvorgang / Crank – E6

## 8.1 Anfrage

```text
E6 01
```

## 8.2 Bekanntes Antwortformat

**Bestätigt durch vorhandenen Testframe:** Startmarker:

```text
F4 FF
```

Danach derzeit:

```text
F4 FF BB BB VVV S [VVV VVV VVV ...] [FF FE FE]
```

- `BBBB`: 16-Bit Block-/Zeitindex
- `VVV`: 12-Bit Startspannung / 100
- `S`: 4-Bit Status
- folgende 3-Nibble-Werte: Spannungsverlauf / 100

Testframe:

```text
F4 FF 00 01 38 02 4F 63 80 FF FE FE
```

wird dekodiert als:

- Block = `1`
- Startspannung = `0x380 / 100 = 8,96 V`
- Status = `2`
- Kurve = `12,70 V`, `8,96 V`

**Glaube ich:** Ein Kurvenpunkt entspricht 10 ms. Die UI verwendet deshalb `curve.size * 0,01 s` für die Dauer.

## 8.3 Warum die erste Open-BM2-Version hängen konnte

**Bestätigt:** Der erste Client wartete bei einer aktiven Crank-Abfrage auf den Transfer-Endmarker `FF FE FE`. Wenn ein Gerät diesen Marker nicht sendet, anders segmentiert oder wir ein Framing-Detail falsch verstehen, blieb `crankLoading` aktiv.

Der neue Ansatz zeigt deshalb echten Fortschritt als:

- Anfrage gesendet
- empfangene Bytezahl
- Daten werden ausgewertet
- Ergebnis oder Timeout

**Bestätigt:** Ein prozentualer Fortschritt wäre derzeit unehrlich, weil wir die erwartete Gesamtlänge des Crank-Transfers nicht kennen. Bytezahl und Zustandsphase sind dagegen real.

**Unsicher:** Ob bestimmte BM2-Firmwarestände den Endmarker tatsächlich auslassen oder ob unser bisheriges Empfangs-Framing die Ursache ist. Das muss mit einem Raw-Capture aus der Original-App bzw. Logcat verifiziert werden.

---

# 9. Ladetest – E1 / E2

## 9.1 Ablauf

Der aktuelle Parser verwendet:

```text
E1 -> Stufe 1 / Leerlauf
E2 -> Stufe 2 / erhöhte Drehzahl
```

**Glaube ich:** Die Antwort auf Stufe 1 beginnt mit:

```text
FE FE FE
```

und wird als ACK interpretiert.

Ein Ergebnisframe wird derzeit sinngemäß so gelesen:

```text
FE SS VVV VVV ...
```

mit:

- Status = Byte nach `FE`
- Leerlaufspannung = 12-Bit / 100
- Hochdrehzahlspannung = 12-Bit / 100

Testframe:

```text
FE 01 59 95 A4 00 00 00
```

liefert im Parser:

- Status 1
- Leerlauf 14,33 V
- hohe Drehzahl 14,44 V

**Unsicher:** Der komplette Ladetest-Ablauf und alle Statuscodes sind noch nicht ausreichend mit realen Captures validiert.

---

# 10. Batterietyp – E8

Anfrage:

```text
E8 01
```

Aktueller Antwortparser erwartet:

```text
E8 01 TYPE CUSTOM ...
```

Derzeitige Zuordnung:

- `TYPE=1`: normale 12-V-Blei-Säure-Batterie
- `TYPE=2`: AGM
- `TYPE=3`: benutzerdefiniert
  - `CUSTOM=1`: intelligenter Batteriealgorithmus
  - `CUSTOM=2`: Spannung entspricht Leistung

Der Parser normalisiert `0` derzeit auf `1`.

**Glaube ich:** Grundstruktur und Typzuordnung sind korrekt.

**Unsicher:** Ob die `0 -> 1`-Normalisierung für alle Firmwarestände wirklich fachlich richtig ist.

---

# 11. SOC-Kennlinie – E9

Anfrage:

```text
E9 01
```

Bekannte Teilmarker:

```text
E9 01 00 01 ...   -> Teil 1
E9 01 00 02 ...   -> Teil 2
```

Open-BM2 kombiniert beide Teile und sucht derzeit heuristisch nach 11 aufeinanderfolgenden 12-Bit-/3-Nibble-Werten im plausiblen Spannungsbereich 10,00 V bis 16,00 V.

**Unsicher:** Das ist ausdrücklich eine Heuristik, keine vollständig reverse-engineerte Feldbeschreibung. E9-Rohframes immer speichern und nicht nur die interpretierten 11 Werte.

---

# 12. Fehler- und Timeout-Strategie

## 12.1 Keine endlosen Operationen

Jede aktive Geräteoperation braucht:

- Startzeit
- aktuellen Zustand
- reale Empfangsmenge
- Timeout
- verständlichen Fehlerzustand

Für Crank ist ein kurzer fester Timeout sinnvoll, solange die Antwort normalerweise unmittelbar kommt.

Für History ist ein längerer Timeout nötig; dort kann zusätzlich anhand `requestedCount * 4` eine ungefähre Nutzdatenmenge abgeschätzt werden.

## 12.2 Kein Fake-Fortschritt

Wenn die Gesamtgröße unbekannt ist:

```text
"Antwort empfangen – 48 Byte"
```

ist besser als ein erfundener Prozentwert.

Wenn die Gesamtgröße bekannt oder ausreichend sicher abschätzbar ist, kann eine determinate Progressbar verwendet werden.

## 12.3 Null History

**Bestätigt:** Vor `coerceIn(1, available)` muss `available <= 0` abgefangen werden. Andernfalls ist der Bereich `1..0` ungültig und kann eine Exception auslösen.

---

# 13. BM6 – wichtigste Unterschiede

Dieser Abschnitt basiert auf externen Reverse-Engineering-Projekten und ist noch nicht an unserem eigenen BM6 geprüft.

**Quellenhinweis: Kann Richtigkeit nicht garantieren – bitte verifizieren.**

## 13.1 Was gleich aussieht

**Bestätigt durch mehrere externe Implementierungen:** BM6 nutzt ebenfalls:

- Service `FFF0`
- Write `FFF3`
- Notify `FFF4`
- AES-128-CBC
- Null-IV

Das ist eine starke Familienähnlichkeit zum BM2.

## 13.2 Anderer AES-Key

Für BM6 wird öffentlich folgender Key verwendet:

```text
6C 65 61 67 65 6E 64 FF FE 30 31 30 30 30 30 39
```

also nicht der BM2-Key.

**Konsequenz:** Gleiche GATT-UUIDs bedeuten nicht, dass BM2- und BM6-Protokoll austauschbar sind.

## 13.3 BM6 Live-Startbefehl

Eine öffentliche BM6-Implementierung sendet verschlüsselt folgenden 16-Byte-Klartext auf `FFF3`:

```text
D1 55 07 00 00 00 00 00 00 00 00 00 00 00 00 00
```

Danach kommen Notifications über `FFF4`.

## 13.4 BM6 Live-Daten

Öffentlich dokumentiertes BM6-Klartextformat:

```text
Byte 0..2  = D1 55 07
Byte 3     = Temperatur-Vorzeichen
Byte 4     = Temperaturbetrag in °C
Byte 5     = Lade-/Statusbyte
Byte 6     = SOC 0..100
Byte 7..8  = Spannung big-endian / 100
Byte 9..10 = VRise-Zähler
Byte 11..12= VDrop-Zähler
Byte 13..15= Padding / nicht ausgewertet
```

Damit hat BM6 im Liveframe mindestens einen klaren Zusatz gegenüber unserem BM2-F5-Frame: **Temperatur**.

Externe Tests interpretieren BM6 `Byte 5` eher als Ladezustand als als Batteriezustand:

- `0x01` = nicht ladend
- `0x02` = Laden erkannt

**Unsicher für Open-BM2:** Diese Semantik darf nicht auf das BM2-F5-Status-Nibble übertragen werden, solange wir das nicht am BM2 selbst belegt haben.

## 13.5 BM6 Handshake

Es existieren zwei öffentlich sichtbare Implementierungsstufen:

1. Minimal: ein einzelner `D1 55 07 ...`-Write reicht, um Live-Daten zu erhalten.
2. Umfangreicher: andere Projekte implementieren einen 6- bzw. 7-Write-Handshake für Batterietyp und Parameter.

**Glaube ich:** Für reines Live-Monitoring kann der Minimalweg genügen; für vollständige Funktionsparität mit der Hersteller-App werden wahrscheinlich weitere Konfigurationswrites benötigt.

## 13.6 History / Start / Ladetest beim BM6

**Weiß ich nicht:** Die schnelle Recherche liefert belastbare öffentliche Details zu BM6-Livedaten, aber nicht genügend verifizierte Informationen, um unsere BM2-Kommandos `E3/E6/E7/E8/E9` einfach auf BM6 zu übertragen.

**Empfehlung:** BM6 als eigenes Protokollmodul behandeln und erst nach echten Captures History/Crank/Charge ergänzen.

---

# 14. BM200 / BT2020 / BT2000 und weitere Varianten

**Quellenhinweis: Kann Richtigkeit nicht garantieren – bitte verifizieren.**

## 14.1 BM200

Ein öffentliches ESP32-Projekt beschreibt `intAct Battery Guard`, BM6 und BM200 als kompatible bzw. verwandte Geräte und verwendet dafür dieselbe `FFF0/FFF3/FFF4`-Familie.

**Glaube ich:** BM200 liegt näher an der BM6-Familie als an unserem BM2-Protokoll.

## 14.2 Sealey BT2020

Eine öffentliche BM6-Reverse-Engineering-Implementierung nennt den `Sealey Vehicle Finder & Battery Monitor Sensor BT2020` ausdrücklich als umbenannten BM6.

**Glaube ich:** BT2020 kann deshalb mit einem BM6-Protokolladapter funktionieren.

## 14.3 BT2000

Es gibt Produktseiten, die `BM6 vs BM2 vs BT2000` vergleichen.

**Weiß ich nicht:** Daraus lässt sich nicht sicher ableiten, dass BT2000 auf Protokollebene BM6- oder BM2-kompatibel ist. Ohne BLE-Capture nicht automatisch freischalten.

---

# 15. Empfohlene Architektur für mehrere Gerätefamilien

Nicht alle Geräte, die `FFF0/FFF3/FFF4` benutzen, sollten durch `Bm2Protocol` laufen.

Empfohlene Trennung:

```text
BleTransport
  |
  +-- Bm2ProtocolAdapter
  |     - BM2 key
  |     - F5 live
  |     - E3/E5/E6/E7/E8/E9
  |
  +-- Bm6ProtocolAdapter
        - BM6 key
        - D1 55 07 handshake/live
        - Temperatur
        - später eigene History/Crank/Charge-Kommandos
```

Mögliche gemeinsame Schnittstelle:

```text
interface BatteryMonitorProtocol {
    fun matches(advertisedName: String?, services: Set<UUID>): Boolean
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(packet: ByteArray): ByteArray
    fun initialWrites(): List<ByteArray>
    fun parseNotification(data: ByteArray): ProtocolEvent?
}
```

`ProtocolEvent` könnte enthalten:

```text
LiveMeasurement
FirmwareVersion
HistoryCount
HistoryChunk
CrankResult
ChargeResult
DeviceInfo
UnknownFrame
```

**Empfehlung:** Unbekannte Frames nie einfach verwerfen. Im Debug-Build Raw-Hex mit Richtung, Zeitpunkt und aktivem Modus loggen.

---

# 16. Was beim nächsten Reverse-Engineering besonders wertvoll wäre

## BM2

1. Raw-Capture Original-App beim Öffnen der Startseite.
2. Raw-Capture beim Wechsel auf Startvorgang.
3. Vergleich: letzter Startvorgang in Original-App vs. `E6 01`-Antwort.
4. Mehrere Firmware-Versionen via `E5 02` sammeln.
5. History mit exakt bekannten realen Start-/Stop-Zeitpunkten erfassen.
6. Bedeutung des `K`-Nibbles in History ermitteln.
7. Ereignistypen außer `0`, `2`, `3` sammeln.
8. E8/E9 mit verschiedenen Batterietyp-Einstellungen vergleichen.
9. E1/E2 vollständig mit Hersteller-App mitschneiden.
10. Beschleunigungssensor gezielt testen: konstante Versorgung + Vibration sowie Spannungsprofil ohne Bewegung gegeneinander vergleichen.
11. Prüfen, ob MEMS-Bewegung `timeC`, F5-Status oder History-Events beeinflusst.
12. In V8/V9-Firmware nach I2C-Zugriffen auf Adresse `0x18` sowie P0.4/P0.5/P0.1 suchen.

## BM6/BM200/BT2020

1. Advertised Name und vollständige GATT-Tabelle sichern.
2. Prüfen, ob `FFF0/FFF3/FFF4` identisch sind.
3. BM6-Key gegen reales Gerät validieren.
4. `D1 55 07 ...` senden und Liveframe prüfen.
5. Hersteller-App bei History/Crank/Charge mitschneiden.
6. Erst danach gemeinsame UI-Funktionen freischalten.

---

# 17. Externe Referenzen

**Kann Richtigkeit nicht garantieren – bitte verifizieren.** Diese Quellen sind nützlich zum Gegenprüfen, aber unsere eigenen Captures und Tests haben Vorrang.

- haxrob: „BM2 – Reversing the BLE protocol of the BM2 Battery Monitor“
- KrystianD: `bm2-battery-monitor` auf GitHub
- FREESCALE009: `bm2-cc2541` auf GitHub – CC2541-/BM2-Hardware, ADC P0.7 und MEMS-I2C-Beispielcode
- JeffWDH: `bm6-battery-monitor` auf GitHub
- tarball.ca: „Reverse engineering the BM6 BLE battery monitor“
- Waldmensch1: `BatteryGuard` auf GitHub, BM6/BM200/intAct Battery Guard
- Gadgetbridge: Dokumentation zur BMx-Gerätefamilie

---

# 18. Kurzfassung für Entwickler

Wenn nur fünf Dinge hängen bleiben sollen:

1. **BM2:** `FFF0` Service, `FFF3` Write, `FFF4` Notify, AES-128-CBC/NoPadding, Null-IV.
2. **BM2-Key:** `6C656167656E64FFFE31383832343636`.
3. **History:** `E7 01` -> Count, `E3 ...count` -> Transfer, 16-Byte-Header, 4-Byte-Samples `VVV/K/YYY/E`, newest-first.
4. **Start:** `E6 01`, Antwort ab `F4 FF`; nie ohne Timeout auf einen Endmarker warten.
5. **BM6 ist nicht einfach BM2:** gleiche GATT-UUIDs, aber anderer AES-Key und anderes Live-Protokoll (`D1 55 07`, Temperatur im Frame).

---

# 19. Hardware: Beschleunigungssensor / MEMS

## 19.1 Hardware-Nachweis

**Bestätigt durch das öffentliche Projekt `FREESCALE009/bm2-cc2541`:** Mindestens eine BM2-Hardwarevariante enthält neben dem CC2541 und dem Spannungsteiler einen über I2C erreichbaren MEMS-Beschleunigungssensor. Das Projekt beschreibt ihn als Bosch-BMA250E-kompatibel und enthält auf realer BM2-Hardware getesteten I2C-Code.

Belegte Leitungen der untersuchten Hardware:

```text
CC2541 P0.4 -> MEMS SCL
CC2541 P0.5 -> MEMS SDA
CC2541 P0.1 -> MEMS INTA   (laut Hardwarebeschreibung des Projekts)
CC2541 P0.7 -> Batterie-Spannungsteiler / ADC
```

Der Beispielcode verwendet für den MEMS die 7-Bit-I2C-Adresse `0x18`. Auf dem Bus erscheinen deshalb die 8-Bit-Adressbytes:

```text
0x30 = write  (0x18 << 1)
0x31 = read   (0x18 << 1 | 1)
```

## 19.2 Identifikation und Register

**Bestätigt im öffentlichen BM2-I2C-Beispielcode:** Zuerst wird Register `0x00` gelesen. Bei Chip-ID `0xFA` wird der Sensor als BMA250E-kompatible Variante behandelt.

Konfiguration dieses Pfads:

```text
Register 0x0F = 0x05  -> Beschleunigungsbereich +/-4 g
Register 0x10 = 0x0D  -> Bandbreite 250 Hz
Register 0x11 = 0x00  -> Normal Mode
```

Regelmäßig gelesene Werte:

```text
0x02 / 0x03 -> X-Achse LSB/MSB
0x04 / 0x05 -> Y-Achse LSB/MSB
0x06 / 0x07 -> Z-Achse LSB/MSB
0x08        -> interne Sensortemperatur
```

Das öffentliche Beispiel liest diese Werte einmal pro Sekunde und legt X/Y/Z, Temperatur und Sensor-ID in den BLE-Advertising-Daten ab. Damit ist nachgewiesen, dass der Sensor auf der BM2-Platine elektrisch angebunden und vom CC2541 aus auslesbar ist.

**Wichtig:** Der Beispielcode enthält zusätzlich einen zweiten Registerpfad für eine andere/kompatible MEMS-Variante, falls die Chip-ID nicht `0xFA` ist. Deshalb sollte für Produktionsgeräte nicht blind angenommen werden, dass jede Hardwarecharge exakt denselben Bosch-Chip trägt.

## 19.3 Wird der Sensor von der originalen BM2-Firmware ausgewertet?

**Weiß ich nicht / derzeit nicht bewiesen.**

Der Hardware-Nachweis ist deutlich stärker als der Nachweis der OEM-Softwarefunktion. Der Autor des öffentlichen Projekts vermutet, dass der Beschleunigungssensor zur Erkennung von Motorvibrationen verwendet wird. Diese Aussage ist dort ausdrücklich eine Vermutung und kein Beleg für die originale Leagend/BM2-Firmware.

Unsere bisherige statische Untersuchung der heruntergeladenen V8-Images A/B hat keine lesbaren Strings wie `BMA`, `MEMS`, `accelerometer`, `motion`, `vibration` oder `I2C` ergeben. Das ist bei einem kompilierten/gestrippten CC2541-8051-Image allerdings **kein Gegenbeweis**. Die relevanten Zugriffe können vollständig als Maschinenkode ohne Symbole vorliegen.

Im bisher entschlüsselten OEM-BLE-Protokoll wurde ebenfalls noch kein direktes X/Y/Z-Feld gefunden:

```text
F5 -> Spannung, Status, SOC, timeB, timeC
E3/E7 -> History
E6 -> Start-/Crank-Daten
E1/E2 -> Ladetest
```

Falls die OEM-Firmware den MEMS nutzt, geschieht das nach heutigem Kenntnisstand wahrscheinlich **intern im Gerät** und nicht als direkt übertragener Beschleunigungswert.

## 19.4 Mögliche Funktionen des MEMS

Folgende Verwendungen sind technisch plausibel, aber nicht bestätigt:

1. **Wake/Sleep-Steuerung:** Bewegung weckt den BM2 oder verhindert Tiefschlaf.
2. **Motorlauf-/Fahrterkennung:** Vibrationen helfen, laufenden Motor bzw. Fahrzeugbewegung von einem externen Ladegerät zu unterscheiden.
3. **Plausibilisierung von Start/Stop:** Spannungseinbruch/-anstieg wird mit Bewegung kombiniert.
4. **Diebstahl-/Bewegungserkennung:** bei manchen Produktvarianten denkbar, im untersuchten App-Protokoll bisher nicht gefunden.

Gerade für `History Event 2 = Motorstart` und `Event 3 = Motor aus` ist eine Beteiligung des MEMS interessant. **Es gibt dafür bisher aber keinen Beweis.** Dass ein `Event 3` in einem 2-Minuten-Historyslot mit etwa 12,94 V gespeichert wurde, lässt allein keine Aussage über den Erkennungsmechanismus zu, weil Ereignis und regulärer Slot-Spannungswert nicht denselben exakten Zeitpunkt repräsentieren müssen.

## 19.5 Bedeutung für eine Ladereglerdiagnose

Für eine Diagnose wie „Ladespannung auffällig niedrig, obwohl der Motor läuft“ wäre ein belastbarer Motorlaufzustand sehr wertvoll. Eine reine Spannungsregel wie `>13 V = Motor läuft` ist ungeeignet, weil Smart-Charging-Systeme zeitweise bis in den Bereich der Batteriespannung abregeln können und ein externes Ladegerät umgekehrt hohe Spannung bei abgestelltem Motor erzeugen kann.

**Glaube ich:** Falls der BM2 den MEMS tatsächlich intern zur Motorlauf-/Bewegungserkennung auswertet, könnte diese Information indirekt in History-Events, `timeC` oder einem bislang nicht verstandenen Statusfeld stecken. Das ist eine wichtige offene Forschungsrichtung für Open-BM2.

## 19.6 Empfohlene Versuche zur Klärung

Ein sauberer A/B-Test kann die Sensorrolle weitgehend trennen:

### Test A – Vibration ohne Spannungsprofil

```text
Versorgung konstant etwa 12,6 V
BM2 zunächst absolut ruhig
anschließend BM2 mechanisch mit motorähnlicher Vibration anregen
F5/timeB/timeC und anschließend History vergleichen
```

Wenn dabei Start-/Stop-Ereignisse oder ein reproduzierbarer interner Zustandswechsel entstehen, wäre eine MEMS-Beteiligung stark gestützt.

### Test B – Spannungsprofil ohne Bewegung

BM2 auf dem Tisch vollständig ruhig lassen und mit Labornetzteil ein Motorprofil simulieren:

```text
12,6 V -> kurzer Einbruch -> 14,4 V -> 12,6 V
```

Wenn `Event 2/3` auch ohne jede mechanische Bewegung zuverlässig erzeugt werden, ist Spannung allein mindestens ausreichend. Wenn nicht, wird die MEMS-Hypothese deutlich stärker.

### Test C – Motor läuft bei niedriger Ladespannung

Bei einem realen Fahrzeug einen Zeitraum erfassen, in dem der Motor sicher läuft, die Lichtmaschine/Smart-Charging-Regelung aber nur etwa `12,8...13,3 V` liefert. Danach prüfen:

- bleibt ein geräteinterner Laufzustand erkennbar?
- wann entsteht `Event 3`?
- verändert sich `timeC`?
- gibt es Unterschiede im F5-Status trotz gleicher Spannung?

### Test D – Firmwareanalyse

Für die OEM-V8/V9-Firmware gezielt nach 8051-Maschinenkode suchen, der zu den belegten Hardwarezugriffen passt:

```text
I2C-Adresse 0x18 / Busbytes 0x30, 0x31
Port P0.4 / P0.5
mögliche Interruptleitung P0.1
Chip-ID-Register 0x00
Chip-ID 0xFA
BMA250E-Register 0x02..0x11
```

Ein belastbarer Nachweis wäre eine zusammenhängende Routine, die diese Register initialisiert/liest und deren Ergebnis anschließend in die Ereignis- oder Energiesparlogik einfließt.

## 19.7 Zwischenfazit

**Bestätigt:** Ein MEMS-Beschleunigungssensor ist auf untersuchter BM2-Hardware vorhanden und vom CC2541 über I2C auslesbar.

**Bestätigt:** Die öffentliche Ersatzfirmware kann X/Y/Z und Sensortemperatur lesen und über BLE ausgeben.

**Unsicher:** Ob und wie die originale BM2-Firmware diese Werte verwendet.

**Besonders interessant:** Die Sensorhardware bietet eine plausible Erklärung dafür, wie der BM2 Motorlauf oder Bewegung auch dann erkennen könnte, wenn die Bordspannung allein keine eindeutige Aussage erlaubt. Das muss mit gezielten Versuchen oder einer tieferen 8051-Firmwareanalyse bewiesen werden.
