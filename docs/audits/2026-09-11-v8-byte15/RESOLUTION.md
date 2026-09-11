# V8 Advertising Byte 15 / XDATA 0x18F6 - Pfadauflösung

Stand: 2026-09-11

Untersuchtes Image:

```text
20220420_1516608136880984064_BatteryMonitor2_20220401_V0008_0_B.bin
size   126976
sha256 28d67e656e7f55021376366d7f69b3a7ed642ca2e11df7003af27f173206ccfd
```

## Ergebnis

Der zunächst auffällige Code bei FILE `0x7445` ist **kein Zugriff auf XDATA 0x18F6**.

Die Sequenz lautet:

```text
FILE 0x7445: 7A F6    MOV R2,#0xF6
FILE 0x7447: 7B 18    MOV R3,#0x18
FILE 0x7449: 7C FD    MOV R4,#0xFD
FILE 0x744B: 02 B9 2F LJMP 0xB92F
```

Eine rohe Byte-Suche kann `R2=F6, R3=18` irrtuemlich als 16-Bit-Zeiger `0x18F6` interpretieren. Der Kontrollfluss zeigt jedoch, dass dies hier nicht der Fall ist.

Am Ziel `0xB92F` ist die erste Instruktion:

```text
FILE 0xB92F: FB       MOV R3,A
```

Damit wird der zuvor geladene Wert `R3=0x18` **sofort ueberschrieben**, noch bevor irgendeine Konstruktion von DPTR oder ein `MOVX`-Speicherzugriff stattfinden kann. Es gibt zwischen `0x7445` und dem Sprungziel keinen Zugriff auf XDATA.

Der gleiche Codebereich enthaelt zahlreiche gleichartige Konstanten-Sequenzen, z. B.:

```text
R2=0x8A, R3=0xC5, R4=0xFF -> LJMP 0xB92F
R2=0x78, R3=0x09, R4=0xFE -> LJMP 0xB92F
R2=0xF6, R3=0x18, R4=0xFD -> LJMP 0xB92F
R2=0xD2, R3=0x25, R4=0xFC -> LJMP 0xB92F
R2=0x81, R3=0x4D, R4=0xFB -> LJMP 0xB92F
...
```

Das Muster ist mit einer Konstanten-/Rechenroutine vereinbar, nicht mit einer Reihe von XDATA-Zeigern. Die genaue mathematische Funktion dieses Tabellenbereichs ist fuer die Byte-15-Frage nicht erforderlich.

## Globale XREF-Befunde fuer den Advertising-Puffer

Direkte `MOV DPTR,#addr`-Treffer im Bereich `0x18E7..0x18F6`:

```text
0x18ED -> 1 Treffer (FILE 0x4F28)
0x18F1 -> 1 Treffer (FILE 0x4F3B)
alle anderen, einschliesslich 0x18F6 -> 0 direkte Treffer
```

Der Advertising-Builder verwendet zusaetzlich inkrementelle Adressierung (`A3`) und uebergibt den Pufferanfang `0x18E7` indirekt als Registerpaar `R4=0xE7, R5=0x18` an eine Hilfsroutine. Das erklaert, warum nicht fuer jedes Byte ein eigener direkter DPTR-XREF existiert.

## Konsequenz fuer Byte 15

**Bestaetigt:**

- Der bekannte Advertising-Builder beschreibt die bekannten Felder bis Byte 14.
- Der scheinbare `0x18F6`-Treffer bei FILE `0x7445` ist kein XDATA-Zugriff.
- In diesem aufgeloesten Pfad wird Advertising-Byte 15 weder gelesen noch geschrieben.
- Es wurde kein direkter `MOV DPTR,#0x18F6` im gesamten untersuchten V8-B-Image gefunden.

**Noch nicht vollstaendig bewiesen:**

- Dass Byte 15 vor jedem Advertising-Aufbau explizit auf `0x00` gesetzt wird.
- Dass es keinen indirekten Schreibpfad ueber einen allgemeinen Speicher-/Initialisierungshelper gibt, dessen Zieladresse erst zur Laufzeit berechnet wird.

**Aktuelle Einstufung:** Byte 15 ist sehr wahrscheinlich reserviert bzw. im normalen Betrieb `0x00`. Diese Semantik soll erst dann als vollstaendig bestaetigt gelten, wenn die Initialisierung des Puffers bzw. des zugrunde liegenden XDATA-Bereichs nachgewiesen ist.

Der reale V9-Capture zeigte Byte 15 ebenfalls als `0x00`; dies stuetzt die Reserved/Zero-Hypothese, ersetzt aber keinen V8-Initialisierungsnachweis.
