# Open BM2 - Kanonische technische Referenz

Stand: 2026-09-10, Dokumentversion 3.2. Kapitel 1 bis 25 behalten ihren bisherigen Aufbau; Kapitel 26 praezisiert und ersetzt die dort noch offenen Aussagen zu E9 03, MEMS-Referenzaktualisierung und den letzten zwei Startkurven.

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
- F5 `activityFlag=1` ist **kein sicherer Motorlaufbeweis**. Hohe gemittelte Spannung kann in V8 ohne Bewegung das Flag setzen.
- MEMS-Bewegung liefert im geprueften Pfad einen booleschen Rueckgabewert und setzt den Inaktivitaetszaehler zurueck. Grenzen +/-13 interner Einheiten sind durch gezielte Replays geprueft; keine RPM-Messung.
- `E9 03` und das woertliche `E9 E3` sind im untersuchten **V8-Dispatcher nicht implementiert**. Der dortige Handler behandelt 01 und 02; kein belegter Reset. V9 bleibt gesondert zu pruefen.
- Die letzten zwei angezeigten Startkurven werden in der Original-APK aus der lokalen Tabelle `crank_test`, sortiert nach test_time absteigend und begrenzt auf zwei, geladen. Kein Beweis fuer zwei Kurvenspeicher im BM2.
- Im V8-Historywriter ist `K=1` konstant und `YYY=0x111` bei Normal/Stop fest aufgebaut; beim Start steht dort die gespeicherte Startspannung.
- Der F5-Builder uebergibt **9 Nutzbytes**. Die weitere Sende-/AES-Behandlung bleibt fuer Bytes 9..15 offen.

## Audit und App-Grundlage

[Voriger V8-B-Audit mit Serializer- und Aktivitaetsbefunden](../audits/2026-09-09-v8b/README.md).

Advertising zuerst fuer die Anzeige; GATT nur fuer zusaetzliche Messwerte/History/Tests. Ein Synchronisationstrigger ist keine Diagnosefreigabe. Kein einzelnes bekanntes Advertising-/F5-Feld ist ein sicherer physikalischer Motorlaufstatus. Motorlaufabhaengige Diagnosen brauchen eine unabhaengige Referenz oder eine gesondert validierte Methode.

Testbuild 0.4.2-re ist im selben Projekt gebaut (Codecommit 709227b136f6613dce26888749bb1fb6df4c1e30, GitHub-Build 79). RE ist direkt erreichbar, mit Scan/F5, Empfangszeiten, Markern, Rohdatenexport und gespeicherten E6-Abrufen. Noch kein Hardware-Abnahmetest, keine automatische Reglerdiagnose.

Die Markdown-Dateien sind die aktuelle kanonische Quelle. Eine aeltere DOCX 3.0 enthaelt diese Nachpruefung nicht.
