# 26. Nachpruefung: E9, MEMS, letzte zwei Startkurven und Testbuild

Stand: 2026-09-10. Ergaenzung zur Referenz 3.1. Diese konkreten Befunde ersetzen die aelteren offenen Fragen zu E9 03, zur Referenzaktualisierung des Bewegungsvergleichs und zur Herkunft der letzten zwei angezeigten Startkurven.

## 26.1 Quellen und Geltungsbereich

- V8-B-Datei `20220420_1516608136880984064_BatteryMonitor2_20220401_V0008_0_B.bin`, 126976 Byte; SHA-256 `28d67e656e7f55021376366d7f69b3a7ed642ca2e11df7003af27f173206ccfd`.
- Original-APK `BM2_3.8.0_APKPure.apk`, 23118695 Byte; SHA-256 `7fcdf2a2e2416f3f0655c8c704f97e1b2e37c6d8951a5bf84c82c93da1bbc94d`.
- V9-HCI-Datei SHA-256 `96d88697df502703a8977edc7ace509519c0c4072b6860753892a4c56306b31d`.

Ausgewaehlte Originalbefehle wurden erneut mit definierten RAM-Eingaben nachgespielt. APK-Nachweise sind direkt aufgeloeste DEX-Referenzen; SQL unten ist eine sinngemaesse Rekonstruktion der Query-Parameter. Kein vollstaendiger Emulator, kein neuer Versuch am echten BM2 und kein V9-Firmwaredump.

## 26.2 E9 03 und das woertliche E9 E3

**Bestaetigt fuer den untersuchten V8-Dispatcher:** Beide Subkommandos werden ohne spezielle Nutzfunktion verworfen. Der Handler implementiert an dieser Stelle nur 01 und 02.

```text
FILE 05E89..05E9B:
  command == E9
  subcommand == 01 ? read_table : weiter

FILE 06156..0615D:
  subcommand == 02 ? write_point : exit_A35C
```

Original-Bytes des zweiten Tests:

```text
06156: 74 02       MOV A,#02h
06158: 68          XRL A,R0
06159: 60 03       JZ A15Eh
0615B: 02 A3 5C    LJMP A35Ch
```

Replay ab CODE 9E89, DPTR=1998, XDATA[1998..1999]=E9 03 bzw. E9 E3, Stopp am gemeinsamen Handlerende A35C: jeweils 14 Originalinstruktionen, 0 XDATA-Schreibzugriffe. Auch 00 und FF laufen in diesen Ausgang. Kein Tabellenreset und kein spezieller Antwortaufbau in diesem Pfad; allgemeine Stack-Epiloge sind keine Protokollfunktion.

Die bisherige Reset/Restore-Vermutung ist fuer diesen V8-Zweig verworfen. **Weiss ich nicht:** Ob V9 einen neuen Handler hinzufuegt. Ein reservierter oder in einer App vorbereiteter Befehl muss nicht in jedem Firmwarestand implementiert sein. Nicht blind senden. `E3` allein ist dagegen der bekannte History-Abruf.

## 26.3 Konkrete Nutzung der Beschleunigungswerte

**Bestaetigt:** FILE 049CA ruft ueber CODE 6263 den Bewegungspruefer auf. Das Trampolin enthaelt CODE 96D6, Bank 4; dies entspricht FILE 1D6D6 im untersuchten Image. Aktuelle Werte und Referenzen liegen paarweise bei:

```text
18E4/18E5 -> 0280/0281
18E0/18E1 -> 0282/0283
18E2/18E3 -> 0284/0285
```

Die Rechnung bei FILE 1D80A..1D815 bildet Referenz minus aktuellen Wert und addiert 13. Der anschliessende Vergleich gegen 27 erkennt Differenzen ausserhalb -13..+13. Eine ausreichend abweichende Achse liefert R1=1; sonst R1=0. Replay-Ergebnisse mit bereits initialisierten Referenzen: -14 -> 1, -13 -> 0, 0 -> 0, +13 -> 0, +14 -> 1. Der Replay setzt nach dem Sensorlesen ein; die I2C-Peripherie wird nicht emuliert.

**Praezisierung:** Die Referenzen werden auch bei kleineren Aenderungen aktualisiert, nicht nur nach einer als Bewegung gewerteten Abweichung. Bei fruehem Ruecksprung werden die nachfolgenden Achsen in diesem Durchlauf nicht mehr geprueft. Keine unkalibrierte Umrechnung der internen Einheiten in g.

FILE 049CD..049DA prueft das Ergebnis und das Sensorvorhandensein (18DD). Bei Bewegung wird der Inaktivitaetszaehler 18DE geloescht. Der niedrige-Spannung-Abschaltzweig benutzt diesen Zaehler. F5 Byte 8 stammt aus 18DF. Das ist eine Bewegungserkennung zur Verzoegerung einer Abschaltung, keine RPM-Messung und kein Motorfrequenz-Klassifikator.

Im bereits auditierten V8-Pfad kann gemittelte Spannung ab 13,36 V nach zwei passenden Auswertungen bei vorhandenem MEMS das Aktivitaetsflag setzen, ohne positiven Bewegungsbefund. Unter 13,30 V wird bei aktivem Zustand der Inaktivitaetszaehler erhoeht; bei 12 wird abgeschaltet. Der Bewegungsreset erfolgt im selben Durchlauf erst nach dieser Zaehlerpruefung. Daher die Grenze nicht als perfekte atomare 12-s-Stoppuhr behandeln. Die V9-Zeitbasis legt etwa eine Sekunde je Auswertungszyklus nahe.

Zusaetzlicher Setzpfad nach einer erkannten Startsequenz: FILE 05ACE..05AFE, insbesondere 05AE5..05AF0. Auch dort ist Sensorvorhandensein geprueft, nicht Bewegung als notwendige Einschaltbedingung.

**Weiss ich nicht:** Ob weitere, noch nicht rekonstruierte Pfade den Sensor zusaetzlich zum Energiesparen benutzen. Der nachgewiesene Pfad ist keine vollstaendige Negativaussage ueber das Image.

## 26.4 Trigger und Warnungsentwurf

**Bestaetigt:** activityFlag=1, elektrischer Status 4 und Advertising-Startbewertung sind jeweils kein unabhaengiger Motorlaufnachweis. Ein ruhendes, mit hoher Spannung versorgtes Modul ist im untersuchten V8-Pfad ein Gegenbeispiel. Auch die Kombination von Status 4 und Flag 1 loest dieses Problem nicht.

**Entwurf:** Frische Flanken, Spannungseinbruch mit Erholung oder Aenderungen von timeC/gespeicherten Startdaten koennen eine begrenzte GATT-/E6-/History-Synchronisation ausloesen. Das ist eine Leseentscheidung, keine Diagnosefreigabe. Gleiche Startspannungen, wiederholte Zeitphasen und Neustarts begrenzen die Zuverlaessigkeit solcher Trigger.

Spannungswarnung und Bauteildiagnose trennen. Eine frische, anhaltende Ueberschreitung einer passenden oberen Fahrzeug-/Batteriegrenze darf ohne Motorlaufbit gemeldet werden. Niedrige Spannung bei unbekanntem Motorzustand ist zunaechst eine Batterie-/Spannungswarnung. Erst mit unabhaengiger Referenz, etwa Nutzerbestaetigung im beaufsichtigten Versuch oder frischer externer Motordrehzahl, ist ein motorlaufabhaengiger Ladesystemhinweis sinnvoll.

Grenzen, Zeitfilter und Hysterese sind Fahrzeug-/Produktparameter, keine universellen Firmwarekonstanten. Niedrige Spannung beweist keine einzelne defekte Diode. Sollspannung, Ladestrom und Ripple gehoeren zur weitergehenden Diagnose. Die RE-APK implementiert keine automatische Reglerdiagnose.

Externe Gegenpruefung: HELLA Tech World, Servicearbeiten am Ladesystem; Pico Automotive, Alternator voltage and current (12 V system). Kann Richtigkeit nicht garantieren - bitte verifizieren. Diese Quellen belegen keine BM2-Firmwareadressen.

## 26.5 Die letzten zwei Startkurven kommen aus der App-Datenbank

**Bestaetigt in classes.dex:** `com.dc.battery.monitor2.db.d.d(String)` ruft SQLiteDatabase.query fuer `crank_test` auf: Spalte data, Auswahl `mac =?`, Reihenfolge `test_time DESC`, Limit `2`. Anschliessend ObjectInputStream.readObject und Cast auf CrankTestResultBean.

Sinngemaesse SQL-Rekonstruktion:

```sql
SELECT data FROM crank_test
WHERE mac = ?
ORDER BY test_time DESC
LIMIT 2;
```

| Methode | DEX code_item Offset | Beleg |
|---|---|---|
| db.d.d(String) | 0x40533C | Letzte zwei Ergebnisse je MAC lesen |
| db.d.g(String,long,CrankTestResultBean) | 0x4056F0 | Ergebnisobjekt serialisieren und speichern |
| g1.j.v(String) | 0x518BF8 | E6 parsen, voltageList aus 3-Nibble-Werten fuellen, db.d.g aufrufen |
| presenter.h.f(ObservableEmitter) | 0x40A9FC | Lokale Liste fuer die Anzeige laden |

Die App kann mehrere zuvor gelesene Ergebnisse aufbewahren und zeigt hier zwei. Das beweist keine zwei Kurvenspeicher im BM2. Ein 4-Byte-/2-Minuten-Historyslot kann die feine Kurve nicht rekonstruieren: E3 liefert Ereignis/Zusatzwert, E6 den gespeicherten Detailverlauf.

**Bestaetigt:** E6 ist ein Abruf gespeicherter Daten, kein Auftrag, erst jetzt einen Motorstart zu messen. **Glaube ich:** GATT muss deshalb waehrend des Starts nicht verbunden sein; der untersuchte Aufnahmeweg baut den Puffer im Geraet auf. Der alte V9-Mitschnitt alleine beweist den vollstaendig verbindungslosen Fall nicht, weil Battery Monitor damals beim Start verbunden war. Test E prueft genau das. Aufbewahrungsdauer ueber weitere Starts/Stromverlust bleibt offen. Jeden relevanten Start moeglichst vor dem naechsten abholen und lokal speichern.

## 26.6 Gebauter Testmodus

Battery Monitor 0.4.2-re, versionCode 12, Paket de.batterymonitor.app. Codecommit `709227b136f6613dce26888749bb1fb6df4c1e30`, GitHub-Actions-Build 79 / Run 34436573196. Unit-Tests, APK-Build und Signaturpruefung erfolgreich. Lokale Kontrolle von ZIP-Integritaet, Paket, Version, Berechtigungen und Launcher erfolgt. Keine Ausfuehrung auf Nutzerhandy/echtem BM2.

APK: 11733717 Byte; SHA-256 `059afa140e7fbb273f4239a2adf4d0210e9b5e61c72d5b80412fa7fcd5a58190`.

RE ist der direkte Einstieg, nicht der alte unverbundene Bildschirm. Scan-only, manuelles GATT/F5, Empfangszeit und Datenalter, Marker, Rohdaten-Logging, E6/History 60 Slots/E9 nur lesen, persistente E6-Abrufe und ZIP-Export sind enthalten. Keine Konfigurations-/OTA-Writes, keine Internetberechtigung.

Die letzten zwei RE-Kurven sind die letzten zwei Abrufe, nicht automatisch verschiedene Starts und in diesem Testbuild nicht nach MAC getrennt. Nur ein Zielgeraet fuer diese Versuchsserie verwenden; im Export steht die Zieladresse. Bei Appwechsel/Sperren stoppen Scan und GATT. LOW_LATENCY-Scan ist Testbetrieb, kein fertig optimierter Dauerscan. Standortberechtigung dient vollstaendigen Beacon-Records; es werden keine GPS-Koordinaten gelesen.

[Ausfuehrlicher Testplan und Exportanleitung](../TESTPLAN_RE_0.4.2.md)
