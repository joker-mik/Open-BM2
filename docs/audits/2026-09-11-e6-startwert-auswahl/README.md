# BM2 E6-Startwert-Auswahl und Abrufstrategie - 2026-09-11

Dieses Audit dokumentiert die am 11.09.2026 geklaerte Beziehung zwischen dem E6-Kopfwert und dem Minimum der gespeicherten Startkurve sowie die daraus folgende Abrufstrategie fuer Battery Monitor.

## 1. Geltungsbereich und Quellen

Untersuchtes Firmwareimage:

```text
20220420_1516608136880984064_BatteryMonitor2_20220401_V0008_0_B.bin
Groesse: 126976 Byte
SHA-256: 28d67e656e7f55021376366d7f69b3a7ed642ca2e11df7003af27f173206ccfd
```

Weitere Grundlage:

- bereits gespeicherte E6-Rohtransfers mit Kopfwert 8,47 V / Kurvenminimum 7,43 V und Kopfwert 10,47 V / Kurvenminimum 9,46 V,
- Maschinenkode-Replay des V8-Auswertepfads,
- kontrollierte Tischversuche am V9-Modul mit regelbarer Spannungsversorgung,
- Original-App 3.8.0 und deren lokale `crank_test`-Datenbanklogik.

**Geltungsgrenze:** Die Auswahlregel ist direkt im untersuchten V8-Image nachgewiesen. Die V9-Hardwaretests sind damit sehr gut vereinbar, aber es liegt weiterhin kein V9-Firmwaredump fuer einen bytegenauen V8/V9-Codevergleich vor.

## 2. E6-Kopfwert ist kein mathematisches Kurvenminimum

**Bestaetigt:** Der E6-Kopfwert und das Minimum der anschliessend uebertragenen Kurve sind zwei verschiedene Groessen. Der Kopfwert liegt im untersuchten V8-RAM in XDATA `0x174A/0x174B`; die Startbewertung liegt in `0x174C`.

Die Speicherfunktion bei FILE `0x063D1` uebernimmt den aktuell ausgewaehlten Spannungswert unveraendert nach `0x174A/0x174B`. Es existiert dort kein pauschales `+1,00 V`.

Der relevante Auswahlpfad liegt bei FILE `0x05B0E..0x05B66`. Er arbeitet phasenabhaengig. Die Phasenvariable liegt im untersuchten Pfad bei XDATA `0x198A`.

Vereinfacht:

```text
Phase 0:
  zunaechst kleinere Werte verfolgen
  steigt die aktuelle Spannung mehr als 0,10 V ueber den gespeicherten Wert,
  wird der aktuelle hoehere Wert gespeichert und Phase 1 betreten

Phase 1:
  ein weiterer hoeherer Wert kann erneut gespeichert werden
  danach Wechsel in Phase 2

Phase 2:
  von dort an wieder gleiche/niedrigere Werte verfolgen
  das fruehere, bereits ueberschriebene Minimum wird nicht wiederhergestellt
```

**Bestaetigt:** Die im Code gefundene Addition `+0x0A` gehoert zum Vergleich `gespeicherter Wert + 10` und entspricht bei der verwendeten Einheit 0,10 V. Sie ist eine Wiederanstiegsschwelle, kein auf das Ergebnis addierter Offset.

Ein benachbarter Abschlusszweig vergleicht ausserdem mit einer Differenz von 100 Rohzaehlern = 1,00 V. Auch dieser Vergleich addiert keine 1,00 V zum gespeicherten Startwert; er beeinflusst nur den Ablauf-/Abschlusszustand.

## 3. Replay mit realen E6-Kurven

Der V8-Auswertepfad wurde mit den bereits empfangenen Kurvenwerten als Eingabefolge nachgespielt.

| E6-Kurve | Kurvenminimum | vom V8-Pfad erzeugter Kopfwert | tatsaechlich empfangener Kopfwert |
|---|---:|---:|---:|
| tiefer Tischversuch | 7,43 V | 8,47 V | 8,47 V |
| zweiter Tischversuch | 9,46 V | 10,47 V | 10,47 V |

Beim ersten Verlauf wurde beispielsweise zunaechst 7,43 V als Minimum verfolgt. Beim Wiederanstieg wurde ein hoeherer Kurvenwert gespeichert und danach nochmals durch einen hoeheren Wert ersetzt; 8,47 V blieb als Ergebniswert erhalten, obwohl 7,43 V weiterhin Bestandteil der uebertragenen Rohkurve war.

**Bestaetigt fuer den V8-Replay:** Die beobachteten E6-Kopfwerte lassen sich durch die Auswahlregel ohne irgendeine pauschale Spannungsaddition reproduzieren.

## 4. Warum in den Tischversuchen haeufig ungefaehr 1 V Differenz entstand

**Nutzerbeobachtung am V9-Modul:** Die regelbare Spannungsversorgung wurde in einer Versuchsserie beim Wiederanstieg in etwa 1-V-Schritten erhoeht. In diesen Versuchen lagen E6-Kopfwert und Kurvenminimum deshalb wiederholt ungefaehr 1 V auseinander, beispielsweise:

```text
11,85 V / 10,84 V -> 1,01 V
8,84 V  / 7,81 V  -> 1,03 V
9,86 V  / 8,84 V  -> 1,02 V
8,83 V  / 7,83 V  -> 1,00 V
10,85 V / 9,84 V  -> 1,01 V
8,85 V  / 7,81 V  -> 1,04 V
9,85 V  / 8,84 V  -> 1,01 V
```

Diese Serie darf **nicht** als Firmware-Regel `Kopfwert = Minimum + 1 V` interpretiert werden.

**Bestaetigte Gegenbeobachtung im anschliessenden feineren Spannungsraster:**

```text
E6-Kopfwert: 9,91 V
Kurvenminimum: 9,70 V
Differenz: 0,21 V
Bewertung: 1
```

Damit ist die vermeintliche feste 1-V-Differenz praktisch widerlegt. Die Differenz folgt dem Spannungsverlauf und der Auswahl-/Phasenlogik; das grobe 1-V-Raster der Spannungsquelle hatte zuvor die auffaellige Naehe zu 1 V erzeugt.

**Implementationsregel:** In Battery Monitor niemals `+1 V` oder einen anderen festen Offset anwenden. E6-Kopfwert und Rohkurvenminimum getrennt speichern und anzeigen.

Empfohlene Bezeichnung:

```text
BM2-Startwert / E6-Ergebniswert
Tiefster Kurvenwert / Rohkurvenminimum
```

Erlaeuterung fuer die UI: `Der BM2 waehlt den Startwert waehrend des Spannungsverlaufs aus; er ist nicht zwingend dessen tiefster Punkt.`

## 5. Beziehung zur Startbewertung

Der bereits nachgewiesene V8-Bewertungszweig bei FILE `0x05A33..0x05A48` bewertet den gespeicherten Startwert aus `0x174A/B`:

```text
savedCrankVoltageRaw < 960  -> Bewertung 2
savedCrankVoltageRaw >= 960 -> Bewertung 1
```

**Bestaetigt fuer diesen V8-Pfad:** Die 9,60-V-Entscheidung bezieht sich damit auf den ausgewaehlten gespeicherten E6-Ergebniswert und nicht auf `min(curve)`.

Daraus folgt beispielsweise, dass ein Kopfwert ueber 9,60 V mit Bewertung 1 gleichzeitig mit einem niedrigeren Rohkurvenminimum unter 9,60 V auftreten kann, ohne dass Parser oder Anzeige widerspruechlich sind.

## 6. E6 ist Abruf, nicht Mess-Startbefehl

**Bestaetigt aus Firmware-/APK-Auswertung:** `E6 01` fordert die bereits im BM2 gespeicherten Startdaten an. Der Befehl startet nicht erst in diesem Moment die Aufzeichnung eines Anlassvorgangs.

Die Original-App speichert gelesene `CrankTestResultBean`-Objekte lokal in der SQLite-Tabelle `crank_test`, zusammen mit MAC und Testzeit. Die Anzeige der letzten zwei Kurven stammt aus dieser lokalen Datenbank (`ORDER BY test_time DESC LIMIT 2`). Daraus folgt **nicht**, dass der BM2 selbst zwei Detailkurven dauerhaft vorhaelt.

**Weiss ich nicht:** Wie viele vergangene E6-Detailkurven das BM2-Modul intern wirklich vorhaelt und wie lange sie einen weiteren Start oder Spannungsverlust ueberleben. Der bisher untersuchte Pfad und die App-Architektur sprechen dafuer, fuer die Anwendung nicht auf mehrere geraeteseitig abrufbare Detailkurven zu vertrauen.

## 7. Abrufstrategie: jeden neuen Start einmal abholen und lokal sichern

Fuer Battery Monitor gilt deshalb folgende Architekturregel:

```text
BM2 erkennt/zeichnet Start autonom auf
        |
        v
App erkennt spaeter, dass ein neuer Start vorliegen kann
        |
        v
GATT nur bei Bedarf aufbauen
        |
        v
E6 01 genau einmal fuer diesen neuen Start abrufen
        |
        v
vollstaendigen Rohtransfer + geparste Werte lokal speichern
        |
        v
weitere Anzeige/Filter aus lokaler Datenbank
```

**Empfehlung:** Einen relevanten neuen Start moeglichst **vor dem naechsten Start einmal abholen**. Nicht bei jedem Oeffnen der Startseite immer wieder denselben E6-Datensatz als neues Ereignis speichern.

Lokal pro abgeholtem Start mindestens sichern:

- Modul-MAC,
- lokale Abrufzeit,
- vollstaendigen E6-Rohtransfer,
- E6-Kopf-/Startwert,
- BM2-Bewertung,
- komplette Kurve,
- berechnetes Rohkurvenminimum,
- optional eine Rohdaten-Fingerprint/Hash zur Duplikaterkennung,
- soweit vorhanden den zugehoerigen History-/Zeitanker getrennt, ohne ihn als exakte physikalische Startzeit auszugeben.

**Duplikatregel:** Wiederholtes `E6 01`, solange sich der gespeicherte Datensatz nicht geaendert hat, ist nur ein erneuter Abruf desselben Starttests und darf nicht automatisch einen zweiten lokalen Start erzeugen.

**Synchronisationsregel fuer History:** History ebenfalls nur bei einer expliziten/geeigneten Synchronisation aus dem BM2 lesen und danach lokal filtern. UI-Filter duerfen keinen erneuten BLE-Download ausloesen.

## 8. Konsequenzen fuer Battery Monitor

1. Broadcast kann die Hauptseite ohne GATT mit Spannung, SOC, Batterietyp, elektrischem Status und gespeichertem Startkennwert fuellen.
2. Broadcast-Startkennwert, E6-Kopfwert und E6-Kurvenminimum bleiben getrennte Felder mit eigener Empfangs-/Abrufzeit.
3. Fuer Startdetails bei einem neuen Start E6 einmal abrufen und lokal persistieren.
4. Keine `+1 V`-Korrektur.
5. Die Startbewertung nicht aus dem Rohkurvenminimum neu berechnen; den BM2-Status roh erhalten und getrennt erklaeren.
6. Mehrere vergangene Startkurven in der App stammen aus lokaler Persistenz, nicht aus einer angenommenen Mehrfachspeicherung im BM2.
7. Ein neuer Start-Synchronisationstrigger ist keine Motorlauf-Diagnosefreigabe.
