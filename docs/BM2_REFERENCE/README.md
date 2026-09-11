# Open BM2 - Kanonische technische Referenz

Stand: 2026-09-11, Dokumentversion 3.5. Kapitel 14/15 wurden um die vollstaendigere MEMS-Wirkungskette, die ausgewertete V9-Schreibtischmessreihe, timeC-Befunde und die zwei autonom aufgezeichneten E6-Startkurven ergaenzt.

Diese Referenz konsolidiert die Erkenntnisse aus V8-Firmware, V9-HCI-Snoop, BM2-3.8.0-Android-App und gezielten Original-Maschinencode-Replays. Konfidenzsprache: **Bestaetigt**, **Glaube ich**, **Unsicher**, **Weiss ich nicht**. Code-Replay ist kein Hardwaretest und kein vollstaendiger V9-Nachweis.

## Kapitel

1. [Grundlage, Hardware, BLE und AES](00_04.md)
2. [Advertising und F5-Livedaten](05_06.md)
3. [Befehle, Firmware, Crank, History, Batterietyp, SOC und Ladetest](07_13.md)
4. [MEMS, reale Zeitreihe, Original-App, Architektur und Datenmodell](14_19.md)
5. [OTA, Varianten und bisherige offene Fragen](20_25.md)
6. [Neue Nachpruefung: E9-Dispatcher, MEMS, letzte zwei Kurven und Testbuild](26_E9_MEMS_CRANK_TESTS.md)

[Testplan fuer Open BM2 0.4.2-re](../TESTPLAN_RE_0.4.2.md)

## Aktuelle zentrale Befunde

- Advertising Byte 13 ist **Starttest-Bewertung**, kein History-Event. Bytes 11..12 sind die gespeicherte Startspannung.
- Advertising Byte 15 wird vom bekannten V8-Builder nicht beschrieben. Ein zunaechst auffaelliger vermeintlicher XDATA-Zugriff auf `0x18F6` bei FILE `0x7445` wurde als False Positive aufgeloest; im gesamten untersuchten V8-B-Image wurde kein direkter `MOV DPTR,#0x18F6` gefunden. **Glaube ich mit hoher Sicherheit:** Byte 15 ist reserviert und normal `0x00`; die allgemeine Pufferinitialisierung ist nicht vollstaendig nachgewiesen.
- F5 `activityFlag=1` ist **kein sicherer Motorlaufbeweis**. Hohe gemittelte Spannung kann in V8 ohne Bewegung das Flag setzen.
- **MEMS-Bewegung wird in V8 intern verarbeitet:** der Bewegungspruefer liefert einen booleschen Befund; bei positivem Befund wird der Inaktivitaetszaehler zurueckgesetzt. Dadurch kann die Abschaltung des internen Aktivzustands und damit `activityFlag`/Stop-History verzoegert werden.
- **Die Bewegung selbst ist in den bisher rekonstruierten regulaeren Telegrammen nicht direkt sichtbar:** keine X/Y/Z-Werte, kein `motion`-Bit und kein uebertragener Bewegungszaehler. Nur indirekte Folgewirkungen koennen in `activityFlag` bzw. spaeterer History erscheinen.
- **V9-Schreibtischtest 2026-09-11:** ohne markierte Bewegung blieb `activityFlag` nach Wechsel auf niedrige Spannung etwa 11,0 s gesetzt. In der markierten Bewegungsphase blieb es bei vergleichbar niedriger Spannung etwa 43,1 s gesetzt. Das stuetzt stark die indirekte MEMS-Wirkung auf den Abschaltpfad, bleibt aber kein direkter Bewegungs- oder Motorlaufwert.
- `timeC` war in der Messreihe meistens 0, nahm nach zwei simulierten Starts aber die Werte 181 bzw. 1885 an und war bereits vor dem jeweiligen E6-Abruf gesetzt. **Arbeitsinterpretation:** interner Zeit-/Phasenanker, keine sichere Motorlaufkennung.
- Zwei simulierte Starts wurden bei getrenntem GATT autonom aufgezeichnet und spaeter ueber E6 abgeholt. Kurve 1: Minimum 7,43 V, BM2-Startwert 8,47 V; Kurve 2: Minimum 9,46 V, BM2-Startwert 10,47 V. Open BM2 sollte BM2-Startwert und Kurvenminimum getrennt speichern/anzeigen.
- `E9 03` und das woertliche `E9 E3` sind im untersuchten **V8-Dispatcher nicht implementiert**. Der dortige Handler behandelt 01 und 02; kein belegter Reset. V9 bleibt gesondert zu pruefen.
- Die letzten zwei angezeigten Startkurven werden in der Original-APK aus der lokalen Tabelle `crank_test`, sortiert nach test_time absteigend und begrenzt auf zwei, geladen. Kein Beweis fuer zwei Kurvenspeicher im BM2.
- Im V8-Historywriter ist `K=1` konstant und `YYY=0x111` bei Normal/Stop fest aufgebaut; beim Start steht dort die gespeicherte Startspannung.
- Der F5-Builder uebergibt **9 Nutzbytes**. Die weitere Sende-/AES-Behandlung bleibt fuer Bytes 9..15 offen.

## Audit und App-Grundlage

- [V8-B-Audit mit Serializer- und Aktivitaetsbefunden](../audits/2026-09-09-v8b/README.md)
- [Pfadauflösung zu Advertising Byte 15 / XDATA 0x18F6](../audits/2026-09-11-v8-byte15/RESOLUTION.md)
- [APK-3.8.0-Audit und OTA/PTYPE-Analyse](../audits/2026-09-10-bm2-apk-3.8.0/README.md)

Advertising zuerst fuer die Anzeige; GATT nur fuer zusaetzliche Messwerte/History/Tests. Ein Synchronisationstrigger ist keine Diagnosefreigabe. Kein einzelnes bekanntes Advertising-/F5-Feld ist ein sicherer physikalischer Motorlaufstatus. Motorlaufabhaengige Diagnosen brauchen eine unabhaengige Referenz oder eine gesondert validierte Methode.

Testbuild 0.4.2-re ist im selben Projekt gebaut (Codecommit 709227b136f6613dce26888749bb1fb6df4c1e30, GitHub-Build 79). RE ist direkt erreichbar, mit Scan/F5, Empfangszeiten, Markern, Rohdatenexport und gespeicherten E6-Abrufen. Die reale V9-Messreihe bestaetigt inzwischen zentrale RE-Funktionen des Testbuilds.

Die Markdown-Dateien sind die aktuelle kanonische Quelle. Eine aeltere DOCX 3.0 enthaelt diese Nachpruefungen nicht.
