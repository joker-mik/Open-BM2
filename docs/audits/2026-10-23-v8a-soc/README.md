# V8-A SOC-Berechnung und Filterung

Stand: 2026-10-23; Nachpruefung der typabhaengigen Tabellen am 2026-12-14.

## 1. Quelle und Geltungsbereich

Untersuchte Firmware:

```text
1516608082334060544_BatteryMonitor2_20220401_V0008_0_A.bin
Groesse: 126976 Byte
SHA-256: 49cabebc6b485a507dac56e0f848fbbcd4d6815092f4a82b046a0e4120626ee2
```

**Bestaetigt:** Die folgenden FILE-Offsets und XDATA-Adressen gelten fuer genau dieses V8-A-Image. Die Analyse ist eine statische Maschinencodeanalyse, kein Hardwaretest und kein vollstaendiger Nachweis fuer V8-B oder V9.

## 2. Kurzfassung

Der BM2 bildet den uebertragenen SOC nicht direkt aus einem einzelnen Spannungswert. Der untersuchte V8-A-Pfad besteht aus mehreren Stufen:

```text
Spannungswerte
  -> Vorfilter ueber 25 Werte
  -> aktive, typabhaengige Kennlinie mit 11 Punkten (0,10,...100 %)
  -> stueckweise lineare Integer-Interpolation
  -> SOC-Rohwert
  -> zustandsbehafteter 360-Byte-SOC-Ring
  -> im Normalpfad Mittelwert / 360
  -> Statusableitung 1/2 bzw. Ladepfad Status 4
  -> Begrenzung auf 0...100
```

**Wichtig fuer History:** Die E3-History enthaelt nur den 2-Minuten-Spannungswert und Event-/Zusatzfelder, nicht den Zustand dieses SOC-Rings. Der damalige OEM-Live-SOC kann deshalb aus der History nicht bitgenau rekonstruiert werden.

## 3. Vorfilter vor der E9-Auswertung

Unmittelbar vor der E9-Auswertung liegt bei FILE `0x425E..0x429D` ein 25er-Pfad:

- XDATA `0x18FB` wird hochgezaehlt.
- Bei `0x19 = 25` wird der Zaehler zurueckgesetzt.
- Eine Schleife verarbeitet 25 Werte.
- Danach wird durch die Konstante 25 geteilt.
- Die Konstante liegt als 32-Bit-Wert bei XDATA `0x8338`; im Image steht an FILE `0x8B38` `19 00 00 00`.
- Direkt danach beginnt bei FILE `0x429E` die E9-Kennlinienauswertung.

**Bestaetigt:** Die E9-SOC-Auswertung arbeitet damit nicht direkt auf einem einzelnen ungefilterten Eingangswert.

**Weiss ich nicht:** Die exakte Zeitdauer dieser 25 Werte. Aus der Schleifenlaenge allein darf keine Sekundenangabe abgeleitet werden; dafuer muss der Scheduler-/Aufruftakt separat nachgewiesen werden.

## 4. Aktive Kennlinie und Interpolation

Die Firmware greift ab FILE `0x429E` auf die aktive Tabelle ab XDATA `0x1C78` zu. Diese ist von der per E9 ausgelesenen gespeicherten Custom-Tabelle ab `0x1C91` zu unterscheiden (Nachweis in Abschnitt 10). Die Tabelle repraesentiert die elf SOC-Stuetzpunkte 0, 10, ..., 100 %.

**Bestaetigt:** Zwischen zwei benachbarten Stuetzpunkten wird stueckweise linear mit Integerarithmetik interpoliert. Die zehn Zweige addieren nach der normierten Zwischenrechnung jeweils die Basiswerte:

```text
+90, +80, +70, +60, +50, +40, +30, +20, +10, +0
```

Der Codebereich liegt ungefaehr bei FILE `0x429E..0x45BF`.

Sinngemaess fuer einen Abschnitt `P .. P+10`:

```text
SOC_raw = P + 10 * (V - V_P) / (V_(P+10) - V_P)
```

Die Firmware verwendet Integerarithmetik; daher ist fuer eine bitgenaue Nachbildung die originale Reihenfolge der Operationen relevant.

**Bestaetigt:**

- oberhalb des 100-%-Stuetzpunkts wird `SOC_raw = 100`,
- unterhalb des 0-%-Stuetzpunkts wird `SOC_raw = 0`,
- der berechnete SOC liegt ab XDATA `0x1746`.

Im Image ist ausserdem die bekannte Sequenz 12,90 V, 12,80 V, ..., 11,90 V als 11-Punkt-Tabelle vorhanden. **Noch offen:** Unter welchen Initialisierungs-/Fallbackbedingungen genau diese Literalwerte gegenueber gespeicherten E9-Werten verwendet werden. Deshalb nicht als universelle fest verdrahtete Kennlinie behandeln.

## 5. SOC-Ring und Langzeitfilter

Der nachgeschaltete Block liegt bei FILE `0x45C0..0x46F4`.

### 5.1 Initialisierung

Der 360-Byte-Ring liegt bei:

```text
XDATA 0x1775 .. 0x18DC
```

Der Initialisierungspfad fuellt alle 360 Eintraege mit dem aktuellen SOC. Er wird mindestens dann betreten, wenn der Phasenzaehler bei XDATA `0x193D` Null ist oder XDATA `0x1C8E == 1` ist. Anschliessend wird `0x1C8E` geloescht.

**Weiss ich nicht:** Die vollstaendige fachliche Bedeutung aller Setzpfade fuer `0x1C8E`. Deshalb wird es hier nur als Reinitialisierungsflag des beobachteten Pfades bezeichnet.

### 5.2 Update-Takt innerhalb des SOC-Pfades

XDATA `0x193D` wird bei jedem Durchlauf erhoeht. Erst beim Erreichen von 11 wird ein neuer Ringwert geschrieben und der Phasenzaehler fuer den naechsten Zyklus wieder auf den Anfangswert gesetzt.

**Bestaetigt:** Im eingeschwungenen Pfad wird damit ein Ringwert nur bei jedem zehnten SOC-Durchlauf ersetzt.

Der Ringindex liegt bei XDATA `0x193B/0x193C`. Die Zieladresse wird als `0x1775 + ringIndex` gebildet.

Die Ringlaenge ist explizit 360:

```text
XDATA 0x8344 = 360
FILE  0x8B44 = 68 01 00 00
```

Beim Erreichen von 360 wird der Ringindex auf Null gesetzt.

### 5.3 Normalpfad

Wenn der Ladezustand aus XDATA `0x1515` nicht aktiv ist, wird der aktuelle `SOC_raw` als Byte in den Ring geschrieben.

Wenn ausserdem XDATA `0x1C77 != 2` ist, summiert die Firmware alle 360 Ringwerte und dividiert durch 360. Das Ergebnis wird wieder als aktueller SOC bei XDATA `0x1746` verwendet.

Sinngemaess:

```text
SOC_filtered = floor(sum(socRing[0..359]) / 360)
```

**Bestaetigt:** `0x1C77 == 2` ueberspringt diesen 360er-Mittelwert.

**Weiss ich nicht:** Die fachliche Bedeutung des zweiten E8-Konfigurationsbytes `CC` bei Wert 2. Die Doku soll daraus vorerst keinen Batterietyp oder Betriebsmodus ableiten.

### 5.4 Ladepfad

Ist XDATA `0x1515` aktiv:

- wird beim Ringupdate der Wert `100` statt `SOC_raw` geschrieben,
- der elektrische Status bei XDATA `0x1745` wird auf `4` gesetzt,
- die 360er-Mittelung des Normalpfades wird uebersprungen.

Der vorgelagerte Aktivitaets-/Ladepfad verwendet im untersuchten V8-A-Image die bekannten Konstanten:

```text
XDATA 0x833C = 1336  -> 13,36 V
XDATA 0x8340 = 1330  -> 13,30 V
```

Diese Werte gehoeren zur internen Zustandslogik und sind keine universellen Diagnosegrenzen fuer jedes Fahrzeug.

## 6. Status 1/2 und Begrenzung

Nach dem Normalpfad wird der SOC gegen die Konstante 67 verglichen:

```text
XDATA 0x8290 = 67
FILE  0x8A90 = 43 00 00 00
```

Der Kontrollfluss ist konsistent mit der bekannten App-Zuordnung:

```text
SOC >= 67 -> Status 1
SOC <  67 -> Status 2
Ladepfad  -> Status 4
```

Der Ladepfad umgeht die 1/2-Auswahl und setzt direkt Status 4.

Am Ende folgen Grenzen mit:

```text
XDATA 0x8348 = 101
XDATA 0x834C = 0
```

Damit wird ein Ergebnis ab 101 auf 100 begrenzt und ein negativer Wert auf 0.

**Bestaetigt:** Der ausgegebene SOC liegt damit im Bereich 0...100.

## 7. Konsequenz fuer die 2-Minuten-History

Die E3-History speichert je Slot den regulaeren Spannungswert, aber keinen SOC und keinen 360er-Ringzustand.

Deshalb gilt:

```text
History-Spannung + typabhaengige Kennlinie (E8, E9 nur bei Custom)
        -> rekonstruierbarer SOC-Schaetzwert

History-Spannung allein
        -> nicht der damalige OEM-Live-SOC
```

**Bestaetigt:** Eine bitgenaue Nachbildung des damals uebertragenen Live-SOC ist aus den 2-Minuten-Historyslots allein nicht moeglich. Es fehlen insbesondere die dichter aufeinanderfolgenden Zwischenwerte, Ringinhalt, Ringposition und der Lade-/Sonderzustand zwischen zwei Historyslots.

**Implementationsregel fuer Battery Monitor (praezisiert 2026-12-14):** Fuer History `estimatedSoc` aus dem History-Spannungswert und der zum E8-Batterietyp passenden Kennlinie berechnen: Blei-Saeure/AGM aus den nachgewiesenen V8-A-Literaltabellen, Custom aus E9. Die stueckweise lineare Interpolation entspricht dem Prinzip des Roh-SOC-Kerns, nicht zwingend dessen exakter Integer-Rundung. Den 360er OEM-Livefilter nicht aus 2-Minuten-Samples pseudo-genau nachbauen. E9 allein ist kein Nachweis der aktiven Tabelle. Die Auswahl beim Abruf beweist auch nicht den damals aktiven Batterietyp.

Live bleibt getrennt:

```text
Live SOC    -> vom BM2 uebertragenen SOC verwenden
History SOC -> aus History-Spannung + passender Typ-Kennlinie, als Schaetzung kennzeichnen
```

Eine optionale UI-Glaettung der History ist eine App-Funktion und darf nicht als Rekonstruktion des OEM-SOC bezeichnet werden.

## 8. Relevante Konstanten im untersuchten Image

| XDATA | FILE | Wert | Beobachtete Rolle |
|---|---:|---:|---|
| `0x8290` | `0x8A90` | 67 | SOC-Schwelle fuer Status 1/2 |
| `0x8338` | `0x8B38` | 25 | Vorfilter-Divisor |
| `0x833C` | `0x8B3C` | 1336 | 13,36-V-Zustandsschwelle |
| `0x8340` | `0x8B40` | 1330 | 13,30-V-Zustandsschwelle |
| `0x8344` | `0x8B44` | 360 | SOC-Ringlaenge / Mittelwertdivisor |
| `0x8348` | `0x8B48` | 101 | obere SOC-Grenzpruefung |
| `0x834C` | `0x8B4C` | 0 | untere SOC-Grenzpruefung |

## 9. Offene Punkte

- exakter zeitlicher Scheduler-/Aufruftakt des 25er- und 10er-Pfades,
- fachliche Semantik von E8-`CC == 2`,
- vollstaendige Herkunft/Setzlogik von XDATA `0x1C8E`,
- Nachweis, ob V8-B und V9 denselben SOC-Filter unveraendert verwenden,
- verbleibende Detailbedingungen der Literal-/Custom-Initialisierung, insbesondere unmittelbar nach Typwechsel (Typ-1/2-Tabellen und E9-Custom-Trennung in Abschnitt 10 geklaert).

Bis diese Punkte geklaert sind, keine Zeitdauer fuer das 360er Fenster behaupten und den History-SOC klar als abgeleiteten Schaetzwert behandeln.

## 10. Batterietyp und getrennte Kennlinien

Nachtrag 2026-12-14, identisches Image (SHA-256 siehe Abschnitt 1).
Die Literal-Schreibroutinen wurden mit einem kleinen 8051-Interpreter
erneut ausgefuehrt (MOV DPTR/#, MOV A/#, LCALL, MOVX @DPTR,A,
INC DPTR, INC/DEC A, CLR A, RET, plus der abschliessende gemeinsame
Store des Aufrufers; Bankabbildung CODE = FILE + 0x7800 fuer diese
Routinen). Die elf Little-Endian-Centivolt-Werte wurden aus XDATA
0x1C78..0x1C8D gelesen.

| SOC | Blei-Saeure (FILE 0x5CAC) | AGM (FILE 0x5C1D) | Custom-Default (FILE 0x5C51) |
|---:|---:|---:|---:|
| 100 | 12.60 | 12.96 | 12.90 |
| 90 | 12.54 | 12.86 | 12.80 |
| 80 | 12.48 | 12.73 | 12.70 |
| 70 | 12.42 | 12.59 | 12.60 |
| 60 | 12.36 | 12.45 | 12.50 |
| 50 | 12.30 | 12.31 | 12.40 |
| 40 | 12.24 | 12.16 | 12.30 |
| 30 | 12.18 | 12.00 | 12.20 |
| 20 | 12.12 | 11.84 | 12.10 |
| 10 | 12.06 | 11.65 | 12.00 |
| 0 | 12.00 | 11.39 | 11.90 |

- E8-Typwahl bei FILE 0x587A prueft XDATA 0x1C76: Typ 2 ruft
  die AGM-Routine auf, Typ 1 bzw. der nicht-Custom-Standardpfad
  die Blei-Saeure-Routine. Der Typ-3-Wechsel hat einen eigenen
  Default-Initialisierungspfad (0x5893). Startup-Auswahl bei
  FILE 0x3BEB..0x3C3B.
- E9-01-Lesehandler ab FILE 0x56C8 liest explizit XDATA
  0x1C91, 0x1C93, ..., 0x1CA5, also die gespeicherte Custom-Tabelle.
  Der SOC-Kern ab 0x429E greift dagegen auf XDATA 0x1C78 zu.
- E9-Schreibpfad ab FILE 0x59E0 schreibt im Custom-Modus sowohl
  aktive als auch gespeicherte Stuetzpunkte. Die exakte aktive
  Custom-Tabelle unmittelbar nach einem Typwechsel ist nicht
  in allen Pfaden nachgewiesen. Die gespeicherte E9-Tabelle ist
  die beste verfuegbare Custom-Schaetzgrundlage.
- Bei 12.77 V liefert die Blei-Saeure-Tabelle 100 %, die
  Custom-Default-Tabelle 87 %. Das erklaert die berichtete
  Abweichung, ohne den internen Langzeitfilter nachzubilden.

Open-BM2 0.5.8 verwendet die typabhaengige Kurve beim Speichern
neuer History-Slots und ihrer Kennlinien-Fingerprints. Bereits
persistierte SOC-Schaetzungen werden bewusst nicht migriert.
Ein lokaler Neuabruf baut die Werte neu auf. Keine Firmware-Writes,
keine Behauptung, dass V9 bitgenau dieselben Tabellen nutzt.
