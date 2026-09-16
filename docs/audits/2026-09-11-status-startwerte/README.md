# Live-Status, Startwert-Anzeige und Schuetteltest: Abgleich 2026-09-11

Dokumentationsnachtrag zu Referenz 3.6. Nur Dokumentation geaendert; kein neuer APK-Build, keine neue Firmware und kein weiterer Hardwareversuch in diesem Arbeitsschritt.

## 1. Quellen und Methode

Erneut gelesen: Open-BM2-Appcode auf Basis des Commits `117ed34b745fd7b04b9be28e69cfd8cf13a63b04` und die zwei bereitgestellten RE-ZIP-Exporte. Der Code des ausgelieferten RE-Testbuilds stammt aus `709227b136f6613dce26888749bb1fb6df4c1e30`.

| Datei | SHA-256 |
|---|---|
| `batterymonitor-re-1789115563930.zip` | `d08ef832cee6159d162e87a58676656eade869ad67da6974507d87f1fb12a146` |
| `batterymonitor-re-1789119086041.zip` | `277e270f85d59981224d8f9f1531125987be7102bc9285759c0b1d7518ec9cc4` |

Fuer die neuen Statuszaehlungen wurden nur JSONL-Ereignisse `GATT_RX` vom 11.09.2026 ausgewertet. Ciphertexte erneut mit AES-128-CBC, BM2-Key und Null-IV je 16-Byte-Block entschluesselt; kein Unterschied zum gespeicherten Klartext. Nur 16-Byte-Frames mit Fuehrungsbyte F5 in die Statuszaehlung aufgenommen. Status = `b[2]&15`; Spannung = `((b[1]<<4)|(b[2]>>4))/100`; Flag = `b[8]`.

Zeiten unten sind `callbackEpochMillis` fuer Empfaenge, `epochMillis` fuer Marker, umgerechnet nach Europe/Berlin (UTC+02:00). `localTime` des JSONL-Schreibvorgangs kann wenige Millisekunden spaeter liegen. Abstaende zwischen Empfangszeitstempeln sind nicht gleich der Genauigkeit eines internen Ereigniszeitpunkts. Alle Spannungen stammen vom BM2, nicht aus unabhaengiger Netzteilmessung.

**Datenschutz:** Soweit Advertising-Klartext mit den sechs MAC-Bytes wiedergegeben wird, sind diese Bytes in dieser Repository-Dokumentation durch die neutrale Beispieladresse `11:22:33:44:55:66` ersetzt. Die Mess-/Statusbytes dahinter bleiben unveraendert.

## 2. Bezeichnungen aus dem Appcode

[MainActivity.kt](../../../app/src/main/java/de/batterymonitor/app/MainActivity.kt), Funktion `statusName`:

```text
1 -> Batterie in Ordnung
2 -> Batterie niedrig
3 -> Batterie leer
4 -> Batterie wird geladen
sonst -> Status unbekannt
```

Dies ist der Live-Status, nicht der E6-Ergebnisstatus oder ein Motorlaufzustand. Die Codebezeichnung "Batterie in Ordnung" ist kein bestandener Kapazitaets-/Gesundheitstest.

## 3. Tatsaechlich empfangene Live-Statuswerte

| Export | Status 1 | Status 2 | Status 3 | Status 4 | F5 gesamt |
|---|---:|---:|---:|---:|---:|
| `...5563930.zip`, nur 11.09. | 937 | 95 | 0 | 512 | 1544 |
| `...9086041.zip` | 126 | 0 | 0 | 56 | 182 |

Status 3 ist hier eine App-Zuordnung ohne Beispiel aus diesen Messreihen. Weder sein Fehlen noch die Zuordnung beweisen eine bestimmte Restkapazitaet. Fuer andere Firmwarestaende unbekannte Werte erhalten.

### Nachvollziehbare Einzelbeispiele

Alle folgenden Zeilen aus `batterymonitor-re-1789115563930.zip`, Mitglied `re-1789113102265-03d8cbfc-9674-4cdc-8a13-bf6d6281a16a.jsonl`:

| Zeile | Empfangszeit | Spannung | Status | Flag | Klartext |
|---:|---|---:|---:|---:|---|
| 566 | 10:02:06,462 | 12,34 V | 2 | 1 | `f54d2238004600000102037014000000` |
| 580 | 10:02:20,487 | 12,91 V | 1 | 0 | `f550b16401a400000002037014000000` |
| 581 | 10:02:21,492 | 13,36 V | 4 | 0 | `f553846401bd00000002037014000000` |
| 367 | 09:58:47,153 | 15,70 V | 4 | 1 | `f5622464043f0000010203700c000000` |

Der Verlauf zeigt 2 -> 1 -> 4. Status 1 ist ein regulärer Normalzustand, keine besondere Startphase. Die Kombinationen Status 2/Flag 1 und Status 4/Flag 0 belegen erneut, dass Flag und Status nicht dasselbe Feld sind.

Das 15,70-V-Beispiel belegt, dass Status 4 keine Aussage "Ladespannung in Ordnung" ist. Hieraus wird kein allgemeiner Ueberspannungs-Grenzwert abgeleitet. Eine Warnfunktion muss separat spezifiziert und validiert werden.

Keine starre Statustabelle mit universellen Spannungsbereichen aus den beobachteten Extrema erzeugen. Im zweiten Export, Zeile 152, wurde um 11:29:50,204 noch Status 4 bei 12,86 V empfangen; erst Zeile 153 meldet Status 1. Die vollstaendigen internen V9-Umschaltregeln sind damit nicht rekonstruiert.

## 4. Gleiche Ziffern, verschiedene Bedeutung

- Live-Status 2: Batterie niedrig laut App-Zuordnung.
- E6-Status bzw. Advertising Byte 13 = 2: niedrige Bewertung des gespeicherten Starttests im untersuchten Pfad.
- History-Ereignis 2: geraeteinterne Start-Markierung.
- E1/E2-Ergebnisstatus: eigene Bewertung der zwei Ladetestwerte.
- F5 Byte 8: activityFlag, beobachtet 0 oder 1, keine direkte Bewegung oder RPM.

Startdaten werden mit `E6 01`, nicht E9 gelesen. `E9 01` liest die SOC-Tabelle.

## 5. Nachtrag zum abgeschlossenen Schuettelversuch

Grundlage ist der vorhandene Bericht `BM2_Schuetteltest_Auswertung_2026-09-11.md`, fuer F5 in diesem Schritt gegen das Originalarchiv erneut geprueft. Mitglied des zweiten Exports: `re-1789118832656-4631898b-ce98-4270-957c-495b6b0a0b07.jsonl`.

| Zeile | Zeitpunkt | Befund |
|---:|---|---|
| 149 | 11:29:47,969 | Marker Bewegung AN |
| 153 | 11:29:51,209 | 12,47 V, Status 1, Flag 1 |
| 198 | 11:30:36,283 | 12,47 V, Status 1, Flag 1; 45,074 s nach Zeile 153 |
| 212 | 11:30:49,927 | Marker Bewegung AUS |
| 230 | 11:31:07,334 | 12,47 V, Status 1, Flag 0 |

**Bestaetigt:** 76,125 s zwischen erstem Status-1- und erstem Flag-0-Frame; 17,407 s ab AUS-Marker. Die vorherigen Vergleichsphasen lagen bei 11,029 s ohne Bewegungsmarker bzw. 43,065 s mit Bewegungsmarkern.

**Glaube ich, wiederholt stark gestuetzt:** Bewegung erhaelt den zuvor gesetzten Zustand bei niedriger Spannung. Keine direkte Aufzeichnung der Achsen/des Zaehlers und kein Beweis eines laufenden Motors. Die Nachlaufzeit ab manuellem Marker ist keine feste interne Konstante.

**Separater Nutzerbericht, keine neue Datei:** Auch nach zwei Minuten weiteren Schuettelns blieb das Flag gesetzt und fiel etwa 15 s nach dem Aufhoeren. Nicht als dritte rohdatengestuetzte Messdauer ausgeben.

## 6. Startwert-Abweichung und Datenalter

Grundlage: vorhandene Pruefnotiz `BM2_Startwert_Abgleich_2026-09-11.md`, die dort benannten Rohpakete und der RE-Code.

`ReTestActivity.receiveScan` befuellt die Zeile "Gespeicherte Startspannung" aus `ReAdvertising.parse`; `connect()` stoppt den Scan. Spaetere F5-/E6-Empfaenge aktualisieren diese Broadcast-Zeile nicht. Daher kann der alte Wert neben einer neueren E6-Kurve stehen. Diese Darstellungsproblematik ist dokumentiert, aber in diesem Commit nicht im Code behoben.

Im ersten Export, Datei `re-1789114868300-c56ff940-237c-44ac-827a-265e3449b774.jsonl`, Zeile 7, steht um 10:21:52,899 im Advertising. Die ersten sechs Bytes sind anonymisiert, die restlichen Nutzbytes entsprechen dem ausgewerteten Capture:

```text
66 55 44 33 22 11 04 df 4e 01 01 04 de 01 09 00
aktuelle Spannung 04 df -> 12,47 V
startbezogenes Feld 04 de -> 12,46 V
```

Das war vor den E6-Abrufen um 10:30/10:31. Der zweite Export enthaelt vor dem neuen Aktivierungsuebergang 12,41 V in diesem Feld, keinen anschliessenden E6-Abruf.

Vorhandene E6-Dateien:

| Datei | Kopfbytes | Kopfwert | Kurvenminimum |
|---|---|---:|---:|
| `e6-1789115449791-b9920d4e-76b1-46ca-a410-bf517319218e.bin` | `f4 ff 00 00 34 f2` | 8,47 V | 7,43 V |
| `e6-1789115489599-cd8e70ba-d748-4098-8976-1b62ec8e4548.bin` | `f4 ff 00 00 41 71` | 10,47 V | 9,46 V |

Die vorhandene APK-Nachpruefung nennt `Lg1/j;->v(String)` (code_item 0x518BF8) fuer den Kopfwert-Parser und `CrankFragment.u(...)` (0x408A60) fuer die Ergebnisanzeige dieses Werts. Keine pauschale Ersetzung durch `min(voltageList)` in diesem Pfad belegt. Dies sind uebernommene vorhandene APK-Nachweise, keine erneute APK-Disassembly in diesem Dokumentationsschritt.

Der Nutzer meldete bei einem spaeteren Original-App-Abruf 9,46 V. Dessen neue Empfangsbytes liegen nicht vor. Der Zahlenvergleich allein entscheidet weder ueber Datenalter noch ueber Kopfwert/Kurvenminimum dieses neuen Abrufs. Diese Restfrage bleibt offen.

## 7. App-Konsequenzen

Live-Status, Aktivitaetsflag, Starttest-Bewertung und History-Ereignis getrennt benennen. Broadcast-Alter direkt an der Zahl anzeigen; alte Werte nicht als aktuellen Test ausgeben. E6-Kopfwert und Kurvenminimum getrennt erhalten. Keine automatische Motorlauf-/Reglerdiagnose aus Status 4 oder Flag 1; keine Firmwareaenderung am BM2. Der 45-s-Wiederholungstest ist erledigt, kein weiterer Pflichtversuch daraus abzuleiten.

Quellenhinweis: Kann Richtigkeit nicht garantieren - bitte verifizieren. App-Bezeichnungen, Telegrammwerte, Nutzerberichte und daraus abgeleitete Erklaerungen sind oben getrennt ausgewiesen.
