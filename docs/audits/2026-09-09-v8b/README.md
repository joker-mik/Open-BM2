# BM2 V8-B Firmware-Audit - 2026-09-09

Dieses Audit dokumentiert die maschinencodebasierten Nachweise, die am 2026-09-09 in die kanonische Open-BM2-Referenz 3.1 uebernommen wurden.

## 1. Untersuchtes Image

Datei:

```text
20220420_1516608136880984064_BatteryMonitor2_20220401_V0008_0_B.bin
```

Groesse:

```text
126976 Byte = 0x1F000
```

SHA-256:

```text
28d67e656e7f55021376366d7f69b3a7ed642ca2e11df7003af27f173206ccfd
```

**Geltungsbereich:** Alle FILE-Offsets und XDATA-Adressen in diesem Audit beziehen sich auf genau dieses Image. Aussagen ueber V9 werden nur dann gemacht, wenn ein separater V9-Capture die Feldzuordnung stuetzt. Es liegt kein V9-Firmwaredump vor.

## 2. Methode

Ausgewaehlte 8051-/CC2541-Routinen wurden disassembliert und anschliessend mit definierten Register-/XDATA-Eingaben in einem kleinen Testinterpreter ausgefuehrt. Ziel war nicht, den kompletten BM2 zu emulieren, sondern reproduzierbar zu pruefen:

- welche Variablen in welche Nachrichtenbytes geschrieben werden,
- welche Konstanten in den untersuchten Vergleichspfaden verwendet werden,
- welche Bytes bei History normal/start/stop entstehen,
- welche Werte F5 und Advertising tatsaechlich aus RAM uebernehmen.

Code-Replay ist **kein** Ersatz fuer einen realen Hardwaretest und bildet keine Interrupts, Peripherie oder unbekannten Alternativpfade ab.

## 3. F5-Builder

Builderbereich:

```text
FILE 0x04FAC..0x05028
```

Laengenuebergabe an den nachfolgenden Sende-Wrapper:

```text
FILE 0x0501F -> Laenge 9
Wrapperziel 0x721D
```

Belegtes Nutzlayout:

```text
Byte 0      = F5
Byte 1      = Voltage[11:4]
Byte 2 high = Voltage[3:0]
Byte 2 low  = electricalStatus
Byte 3      = SOC
Byte 4..5   = timeB  (XDATA 0x1771/0x1772)
Byte 6..7   = timeC  (XDATA 0x1773/0x1774)
Byte 8      = activityFlag (XDATA 0x18DF)
```

Replay-Eingabe:

```text
Spannung 14,46 V
Status   4
SOC      100
 timeB   1549
 timeC   1545
Flag     1
```

Builder-Ausgabe:

```text
F5 5A 64 64 06 0D 06 09 01
```

**Bestaetigt:** Der Builder baut 9 Nutzbytes. **Nicht bestaetigt:** Wie die nachgeschaltete Sende-/AES-Routine Bytes 9..15 vor der 16-Byte-Uebertragung befuellt. Deshalb keine Semantik fuer diese Tailbytes vergeben.

## 4. Manufacturer-Advertising

Klartextpuffer im untersuchten V8-Code:

```text
XDATA 0x18E7...
```

Dynamischer Builder:

```text
FILE 0x04EC9..0x04F51
```

Belegte Felder:

```text
0..5   MAC rueckwaerts
6..7   laufende Spannung /100
8      SOC
9      elektrischer Status
10     Batterietyp (XDATA 0x1C7F)
11..12 gespeicherte Startspannung (Quelle XDATA 0x174A/B)
13     Starttest-Bewertung (Quelle XDATA 0x174C)
14     Firmwareversion; dieser V8-Builder schreibt 0x08
15     in diesem Builderabschnitt nicht geschrieben
```

Der V9-HCI-Mitschnitt liefert passend dazu nach dem kontrollierten Start:

```text
47 E6 75 7B 54 50 05 A6 64 04 01 03 80 02 09 00
```

Damit sind `03 80` = 8,96 V gespeicherte Startspannung und `02` = Starttest-Bewertung. **Korrektur:** Byte 13 ist kein History-Eventtyp.

## 5. Starttest-Bewertung / E6

Bewertungszweig:

```text
FILE 0x05A33..0x05A48
```

Im untersuchten Pfad:

```text
savedCrankVoltageRaw < 0x03C0 (960) -> XDATA 0x174C = 2
savedCrankVoltageRaw >= 960          -> XDATA 0x174C = 1
```

Grenzwert-Replay:

```text
959 -> 2
960 -> 1
961 -> 1
```

E6-Builder uebernimmt dieselbe Variable:

```text
FILE 0x05A60..0x05A6D
```

Damit ist die Statuszahl im E6-Header dieselbe gespeicherte Starttest-Bewertung wie Advertising Byte 13. Die 9,60-V-Grenze ist fuer diesen gefundenen V8-Pfad bestaetigt, nicht automatisch fuer jede Batterieart oder jeden Firmwarestand.

## 6. iBeacon-aehnlicher Schlussblock

Builder:

```text
FILE 0x04EDC..0x04F0D
Ziel ab XDATA 0x1C5B
```

Rekonstruierter Aufbau der letzten fuenf Bytes:

```text
tail[0] = 0xF0 | (soc >> 4)
tail[1] = ((soc & 0x0F) << 4) | electricalStatus
tail[2] = savedCrankVoltageRaw >> 4
tail[3] = ((savedCrankVoltageRaw & 0x0F) << 4) | crankStatus
tail[4] = soc
```

Beispiel:

```text
F6 44 38 02 64
```

Interpretation:

```text
SOC=100, Status=4, Startspannung=0x380=8,96 V, Startbewertung=2, SOC=100
```

**Korrektur:** Auch hier ist die `2` kein Start-/Stop-History-Event.

## 7. History-Writer

Gepruefter Bereich:

```text
FILE 0x065ED..0x066DE
Helper um 0x067A9..0x06802
```

### 7.1 K-Nibble

Bei FILE `0x06601` wird der Spannungswert mit `ORL A,#01h` kombiniert. Damit ist `K=1` in diesem Writer konstruktiv gesetzt.

### 7.2 Normal / Start / Stop

Bei Replay-Eingaben

```text
laufende Spannung = 14,46 V -> VVV = 0x5A6
gespeicherte Startspannung = 8,96 V -> CCC = 0x380
```

entstehen:

```text
normal: 5A 61 11 11 -> VVV 1 111 1
start:  5A 61 38 02 -> VVV 1 380 2
stop:   5A 61 11 13 -> VVV 1 111 3
```

Damit ist fuer diese Zweige bestaetigt:

- `K=1` ist konstant,
- Event 1 = normaler Slot,
- Event 2 = geraeteinterne Startmarkierung,
- Event 3 = geraeteinterne Stopmarkierung,
- `YYY` enthaelt bei Start die gespeicherte Startspannung,
- `YYY=0x111` wird bei Normal/Stop fest erzeugt und ist dort keine 2,73-V-Messung.

Realer 720-Sample-V9-Dump: K war 720/720 mal 1; YYY war 719/720 mal `0x111`; der Startslot enthielt `0x380`.

## 8. activityFlag / Spannungs- und MEMS-Pfad

Beteiligter RAM-Wert:

```text
XDATA 0x18DF -> F5 Byte 8
```

Im untersuchten V8-Entscheidungspfad wurden folgende elektrische Schwellen gefunden:

```text
>= 13,36 V -> Aktivierungszaehler erhoehen
<  13,30 V -> Abschalt-/Inaktivitaetszweig
```

Nach zwei entsprechenden hohen Auswertungen wird der interne Aktivzustand gesetzt; bei als vorhanden erkanntem MEMS wird auch `0x18DF=1` gesetzt. **Ein positiver Bewegungsbefund ist zum Setzen in diesem Pfad nicht erforderlich.**

Im niedrigen Abschaltpfad kann erkannte Bewegung den Inaktivitaetszaehler zuruecksetzen. Ohne Bewegung wird nach 12 Auswertungszyklen geloescht. Ein Zyklus erfolgt alle 25 timeB-Ticks.

Replay:

```text
14,50 V, Auswertung 1 -> activityFlag 0
14,50 V, Auswertung 2 -> activityFlag 1
weitere hohe Auswertungen -> 1
anschliessend 12,50 V ohne Bewegung:
  niedrige Auswertungen 1..11 -> 1
  niedrige Auswertung 12    -> 0
```

**Konsequenz:** `activityFlag=1` bedeutet BM2-interner Aktivzustand, nicht sicher "Motor laeuft". Ein externes Ladegeraet oder Labornetzteil kann im nachgewiesenen V8-Pfad den Zustand ausloesen.

## 9. V9-Gegencheck

Der reale V9-Snoop zeigte im kontrollierten Fahrzeugversuch einen Verlauf, der mit dem V8-Pfad vereinbar ist:

```text
vor Start: activityFlag 0
Start-/Ladephase: activityFlag 1
nach Status 4 -> 1: Flag bleibt noch rund 11-12 s gesetzt
anschliessend: activityFlag 0
```

Das ist eine Korrelation, kein Beweis fuer identischen V9-Maschinencode. Fuer eine direkte Gleichheitspruefung wird ein V9-Firmwaredump benoetigt.

## 10. Offene Punkte

1. Vollstaendige Sende-/AES-Routine hinter F5-Laenge 9 und Semantik der Tailbytes 9..15.
2. Advertising Byte 15 und seine Initialisierung.
3. Alle Alternativpfade, die `0x18DF` setzen/loeschen koennen.
4. Zweite MEMS-Sensorvariante.
5. E6-Zeitformel und Zusammenspiel mit timeB/timeC.
6. V9-Firmwaredump und direkter V8/V9-Diff.
7. Unabhaengige Motorlaufdetektion fuer motorlaufabhaengige Diagnosen.

## 11. Dokumentationsregel

Firmware-Builder-Semantik hat Vorrang vor reiner Feldkorrelation. Reale Captures bleiben notwendig, um Firmwarepfade unter echter Hardware zu validieren. Bei jeder neuen Aussage angeben:

- Image/Version und Hash,
- FILE-/XDATA-Bezug,
- ob Disassembly, Replay, APK oder realer Capture die Aussage traegt,
- welche Teile weiterhin Interpretation sind.
