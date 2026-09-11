# Open BM2 - Kanonische technische Referenz

Stand: 2026-09-11, Dokumentversion 3.6. Kapitel 5/6 unterscheiden jetzt Live-Status, Aktivitaetsflag und Starttest-Bewertung und beschreiben die veraltbare Broadcast-Anzeige. Kapitel 14/15 enthalten den abgeschlossenen Schuettel-Wiederholungstest. Der neue Nachweis trennt Rohdatenbefunde von den spaeteren Nutzerbeobachtungen.

Diese Referenz konsolidiert V8-Firmware, V9-Mitschnitte, BM2-3.8.0-Android-App und gezielte Original-Maschinencode-Replays. Konfidenzsprache: **Bestaetigt**, **Glaube ich**, **Unsicher**, **Weiss ich nicht**. Code-Replay ist kein Hardwaretest und kein vollstaendiger V9-Nachweis.

## Kapitel

1. [Grundlage, Hardware, BLE und AES](00_04.md)
2. [Advertising, Startwert-Aktualitaet und F5-Livestatus 1/2/3/4](05_06.md)
3. [Befehle, Firmware, Crank, History, Batterietyp, SOC und Ladetest](07_13.md)
4. [MEMS, reale Zeitreihen, abgeschlossene Tischtests, Architektur und Datenmodell](14_19.md)
5. [OTA, Varianten und bisherige offene Fragen](20_25.md)
6. [Nachpruefung: E9-Dispatcher, MEMS, letzte zwei Kurven und Testbuild](26_E9_MEMS_CRANK_TESTS.md)

[Urspruenglicher Testplan fuer Open BM2 0.4.2-re](../TESTPLAN_RE_0.4.2.md). Durchgefuehrte Versuche und aktueller Abschlussstand stehen in Kapitel 15; nicht den gesamten alten Plan erneut als Pflichtprogramm behandeln.

## Aktuelle zentrale Befunde

- **Live-Status:** 1 = Batterie in Ordnung, 2 = Batterie niedrig, 3 = Batterie leer, 4 = Batterie wird geladen (App-Zuordnung). In den beiden Tisch-Exporten wurden 1/2/4, aber kein Live-Status 3 empfangen. Exakte V9-Umschaltregeln sind nicht vollstaendig rekonstruiert.
- **Status 4 bedeutet nicht "Ladespannung in Ordnung":** In einem Rohtelegramm steht Status 4 auch bei 15,70 V. Eine Spannungswarnung ist getrennt vom OEM-Ladestatus zu entwerfen.
- Advertising Byte 13 ist **Starttest-Bewertung**, kein History-Event und nicht der Live-Status aus Byte 9. Bytes 11..12 enthalten den gespeicherten startbezogenen Kennwert im untersuchten Pfad.
- **RE-Anzeigegrenze:** Der Broadcast-Wert bleibt nach Scan-Stopp/GATT-Verbindung sichtbar. E6 aktualisiert ihn nicht. Broadcast mit Empfangszeit, E6-Kopfwert und Kurvenminimum getrennt darstellen. Der spaeter berichtete Original-App-Wert 9,46 V ist ohne seinen neuen Rohtransfer nicht abschliessend mit dem aelteren E6-Kopfwert vergleichbar.
- Advertising Byte 15 wird vom bekannten V8-Builder nicht beschrieben. Der vermeintliche Zugriff auf `0x18F6` bei FILE `0x7445` wurde als False Positive aufgeloest; kein direkter `MOV DPTR,#0x18F6` gefunden. **Glaube ich:** reserviert/normal `00`; allgemeine Pufferinitialisierung nicht vollstaendig nachgewiesen.
- F5 `activityFlag=1` ist **kein sicherer Motorlaufbeweis**. Hohe gemittelte Spannung kann in V8 ohne Bewegung das Flag setzen.
- **MEMS-Bewegung wird intern verarbeitet:** Ein positiver Befund kann den Inaktivitaetszaehler zuruecksetzen und damit Aktivitaets-/Stop-Uebergaenge verzoegern. Keine direkt uebertragenen Rohachsen, kein Motion-Bit und kein Bewegungszaehler nachgewiesen.
- **V9-Vergleich:** 11,029 s Nachlauf ohne Bewegungsmarker, 43,065 s im ersten markierten Versuch und 76,125 s im Wiederholungsversuch bei niedriger Spannung. Das stuetzt stark die indirekte Bewegungswirkung, nicht Motorlauf. Die 17,407 s nach dem letzten AUS-Marker sind keine feste Firmwarekonstante. Der zusaetzliche Bericht "zwei Minuten gehalten, danach etwa 15 s" liegt ohne neue Rohdatei vor.
- `timeC` war zunaechst 0, nach zwei simulierten Starts 181/1885; im Wiederholungsexport 467/1309. Gespeicherter Zeit-/Phasenanker, kein aktuelles Motorlaufbit.
- Neue E6-Kurven nach GATT-Verbindungsluecken und passende Zeitanker stuetzen autonome Aufzeichnung. Kurve 1: Minimum 7,43 V, Kopfwert 8,47 V; Kurve 2: Minimum 9,46 V, Kopfwert 10,47 V. Keine pauschale Gleichsetzung Kopfwert = Minimum.
- `E9 03` und `E9 E3` sind im untersuchten V8-Dispatcher nicht implementiert; dort 01/02, kein belegter Reset. V9 separat zu pruefen. Startkurven werden mit E6 gelesen, E9 ist die SOC-Tabelle.
- Die Original-App liest ihre letzten zwei angezeigten Startkurven aus der lokalen Tabelle `crank_test`, nach test_time absteigend, Limit 2. Kein Beweis fuer zwei Kurvenspeicher im BM2.
- V8-Historywriter: `K=1` konstant, `YYY=0x111` bei Normal/Stop, gespeicherter Startkennwert beim Start-Ereignis. Der F5-Builder uebergibt neun Nutzbytes; Behandlung der weiteren AES-Bytes bleibt offen.

## Audit und App-Grundlage

- [Statuszuordnung, Originalzeilen, Startwert-Aktualitaet und Schuettel-Nachtrag](../audits/2026-09-11-status-startwerte/README.md)
- [V8-B-Audit mit Serializer- und Aktivitaetsbefunden](../audits/2026-09-09-v8b/README.md)
- [Pfadauflösung zu Advertising Byte 15 / XDATA 0x18F6](../audits/2026-09-11-v8-byte15/RESOLUTION.md)
- [APK-3.8.0-Audit und OTA/PTYPE-Analyse](../audits/2026-09-10-bm2-apk-3.8.0/README.md)

Advertising zuerst fuer die Anzeige; GATT nur fuer zusaetzliche Messwerte/History/Tests. Ein Synchronisationstrigger ist keine Diagnosefreigabe. Kein bekanntes Einzelfeld ist ein sicherer physikalischer Motorlaufstatus. Firmwareaenderungen am BM2 bleiben ausgeschlossen.

Testbuild 0.4.2-re: Codecommit 709227b136f6613dce26888749bb1fb6df4c1e30, GitHub-Build 79. RE mit Scan/F5, Empfangszeiten, Markern, Export und E6-Abrufen wurde in den Tischtests benutzt. Der 45-s-Wiederholungstest ist abgeschlossen. Dieses Update aendert nur die Dokumentation, nicht App-Code oder APK.

Die Markdown-Dateien sind die aktuelle kanonische Quelle. Eine aeltere DOCX 3.0 enthaelt diese Nachpruefungen nicht.
