# Battery Monitor - Kanonische technische Referenz

Stand: 2026-09-12, Dokumentversion 3.9. Kapitel 5/6 unterscheiden Live-Status, Aktivitaetsflag und Starttest-Bewertung und beschreiben die veraltbare Broadcast-Anzeige. Kapitel 10 trennt nun explizit 2-Minuten-Historyslot, Eventmarker, regulaere Slotspannung und exakten physikalischen Ereigniszeitpunkt. Kapitel 14/15 enthalten den abgeschlossenen Schuettel-Wiederholungstest. Neu dokumentiert sind ausserdem die E6-Auswahllogik, die Widerlegung eines festen 1-V-Offsets und die Abrufregel, jeden neuen Start einmal per E6 abzuholen und lokal zu sichern.

**Nachtrag 2026-12-14 (SOC):** Kapitel 11/12 enthalten die drei
SOC-Tabellen mit allen elf Stuetzpunkten, die Trennung von E8-Typwahl,
aktiver Firmware-Kennlinie und per E9 lesbarer Custom-Kennlinie
sowie die Grenzen der History-SOC-Schaetzung.

Diese Referenz konsolidiert V8-Firmware, V9-Mitschnitte, BM2-3.8.0-Android-App und gezielte Original-Maschinencode-Replays. Konfidenzsprache: **Bestaetigt**, **Glaube ich**, **Unsicher**, **Weiss ich nicht**. Code-Replay ist kein Hardwaretest und kein vollstaendiger V9-Nachweis.

**Aktuelle App-Policy (0.5.0-alpha77):** „Immer“: Kontakt, 15-min-Intervall und Ladeende, jeweils History und anschliessend E6. „Bei Motorstart“: bei Ladebeginn E6 und History; bei Ladeende nur History; optional bei ueber 80 % geschaetzten unbekannten Daten bei Kontakt History und E6. „Nie“: beide Datenarten nur manuell. Optionale Ladepruefung ab 30 s unabhaengig; beide Sync-Buttons verwenden den Vollabruf. Details: [aktuelle Abrufregeln](../features/history-auto-update.md). Der [Messdatenabgleich alpha76](../audits/2026-12-08-alpha76-sync-check/README.md) dokumentiert unveraenderte Protokollbefunde und die damalige App-Policy.

## Kapitel

1. [Grundlage, Hardware, BLE und AES](00_04.md)
2. [Advertising, Startwert-Aktualitaet und F5-Livestatus 1/2/3/4](05_06.md)
3. [Befehle, Firmware, Crank, History, Batterietyp, SOC und Ladetest](07_13.md)
4. [MEMS, reale Zeitreihen, abgeschlossene Tischtests, Architektur und Datenmodell](14_19.md)
5. [OTA, Varianten und bisherige offene Fragen](20_25.md)
6. [Nachpruefung: E9-Dispatcher, MEMS, letzte zwei Kurven und Testbuild](26_E9_MEMS_CRANK_TESTS.md)

[Urspruenglicher Testplan fuer Battery Monitor 0.4.2-re](../TESTPLAN_RE_0.4.2.md). Durchgefuehrte Versuche und aktueller Abschlussstand stehen in Kapitel 15; nicht den gesamten alten Plan erneut als Pflichtprogramm behandeln.

## Aktuelle zentrale Befunde

- **Live-Status:** 1 = Batterie in Ordnung, 2 = Batterie niedrig, 3 = Batterie leer, 4 = Batterie wird geladen (App-Zuordnung). In den beiden Tisch-Exporten wurden 1/2/4, aber kein Live-Status 3 empfangen. Exakte V9-Umschaltregeln sind nicht vollstaendig rekonstruiert.
- **Status 4 bedeutet nicht "Ladespannung in Ordnung":** In einem Rohtelegramm steht Status 4 auch bei 15,70 V. Eine Spannungswarnung ist getrennt vom OEM-Ladestatus zu entwerfen.
- Advertising Byte 13 ist **Starttest-Bewertung**, kein History-Event und nicht der Live-Status aus Byte 9. Bytes 11..12 enthalten den gespeicherten startbezogenen Kennwert im untersuchten Pfad.
- **RE-Anzeigegrenze:** Der Broadcast-Wert bleibt nach Scan-Stopp/GATT-Verbindung sichtbar. E6 aktualisiert ihn nicht. Broadcast mit Empfangszeit, E6-Kopfwert und Kurvenminimum getrennt darstellen.
- Advertising Byte 15 wird vom bekannten V8-Builder nicht beschrieben. Der vermeintliche Zugriff auf `0x18F6` bei FILE `0x7445` wurde als False Positive aufgeloest; kein direkter `MOV DPTR,#0x18F6` gefunden. **Glaube ich:** reserviert/normal `00`; allgemeine Pufferinitialisierung nicht vollstaendig nachgewiesen.
- F5 `activityFlag=1` ist **kein sicherer Motorlaufbeweis**. Hohe gemittelte Spannung kann in V8 ohne Bewegung das Flag setzen.
- **MEMS-Bewegung wird intern verarbeitet:** Ein positiver Befund kann den Inaktivitaetszaehler zuruecksetzen und damit Aktivitaets-/Stop-Uebergaenge verzoegern. Keine direkt uebertragenen Rohachsen, kein Motion-Bit und kein Bewegungszaehler nachgewiesen.
- **V9-Vergleich:** 11,029 s Nachlauf ohne Bewegungsmarker, 43,065 s im ersten markierten Versuch und 76,125 s im Wiederholungsversuch bei niedriger Spannung. Das stuetzt stark die indirekte Bewegungswirkung, nicht Motorlauf. Die 17,407 s nach dem letzten AUS-Marker sind keine feste Firmwarekonstante.
- `timeC` ist ein gespeicherter Zeit-/Phasenanker, kein aktuelles Motorlaufbit.
- **History-Eventslot:** `E=2`/`E=3` markiert ein geraeteinternes Start-/Stop-Ereignis im 2-Minuten-Slot, aber weder Slotzeit noch `VVV` sind automatisch exakter Ereigniszeitpunkt bzw. Ereignisspannung. Reales V9-Beispiel: Stopslot `50e11113` traegt 12,94 V, obwohl der kontrollierte elektrische Abfall bereits rund 1,5 Minuten frueher im F5-Strom begann. Beim Startslot `5a613802` ist `VVV=14,46 V` der regulaere Slotwert und `YYY=0x380=8,96 V` der startbezogene Wert.
- **E6-Kopfwert ist nicht das Kurvenminimum.** Im untersuchten V8-Pfad wird der gespeicherte Startwert waehrend des Spannungsverlaufs phasenabhaengig ausgewaehlt und kann bei einem Wiederanstieg ueberschrieben werden. Die gefundene 0,10-V-Konstante ist eine Vergleichsschwelle, kein Ergebnisoffset.
- **Kein fester 1-V-Offset:** Die fruehere Naehe zu +1 V entstand in der Tischserie durch das grobe 1-V-Raster der Spannungsversorgung. Beim feineren Raster trat z. B. 9,91 V Kopfwert bei 9,70 V Kurvenminimum auf, also 0,21 V Differenz. Battery Monitor darf keinen festen Offset anwenden.
- Im V8-Bewertungszweig bezieht sich die 9,60-V-Grenze auf den gespeicherten E6-Kopf-/Startwert, nicht auf das Rohkurvenminimum.
- **E6 ist Abruf, nicht Start der Messung.** Die Original-App speichert gelesene Kurven lokal; ihre letzten zwei angezeigten Kurven stammen aus der lokalen Tabelle `crank_test`, nicht aus einem nachgewiesenen Zwei-Kurven-Speicher im BM2.
- **Abrufregel fuer Battery Monitor:** Einen neuen relevanten Start moeglichst vor dem naechsten Start einmal per `E6 01` abholen und lokal speichern. Nach Nutzerbeobachtung wird eine Startkurve am Gerät nur einmal ausgeliefert; eine weitere E6-Anfrage ohne neuen Start kann unbeantwortet bleiben und ist dann kein Fehler. Diese Beobachtung ist noch kein allgemeiner Nachweis für sämtliche Firmwarevarianten. Wiederholtes Lesen desselben E6-Rohdatensatzes darf lokal keinen neuen Start erzeugen. Rohtransfer/Fingerprint, MAC, Kopfwert, Bewertung und Kurveninhalt zur Duplikaterkennung erhalten.
- `E9 03` und `E9 E3` sind im untersuchten V8-Dispatcher nicht implementiert; dort 01/02, kein belegter Reset. Startkurven werden mit E6 gelesen, E9 ist die SOC-Tabelle.
- V8-Historywriter: `K=1` konstant, `YYY=0x111` bei Normal/Stop, gespeicherter Startkennwert beim Start-Ereignis. Der F5-Builder uebergibt neun Nutzbytes; Behandlung der weiteren AES-Bytes bleibt offen.

- **V8-A-SOC-Kennlinien:** E8 liefert den Batterietyp, E9 01 nur die gespeicherte Custom-Tabelle. Blei-Saeure (100 % bei 12,60 V) und AGM (100 % bei 12,96 V) sind im V8-A-Code fest hinterlegt; kein direkter Abruf dieser Standardtabellen nachgewiesen. Die Custom-Default-Kurve (100 % bei 12,90 V) kann durch eigene Stuetzpunkte ersetzt werden. [Alle elf Werte und Befehle in Kapitel 12](07_13.md#120-abrufbarkeit-und-fest-hinterlegte-kennlinien-v8-a).
- **V8-A-SOC-Berechnung:** 25-Werte-Vorfilter, stueckweise lineare Interpolation der aktiven typabhaengigen Tabelle und anschliessender zustandsbehafteter 360er SOC-Ring mit Update alle zehn SOC-Durchlaeufe. Im Normalpfad wird ueber den Ring gemittelt; Ladepfad und E8-CC-Sonderfall umgehen die Mittelung. **History enthaelt keinen SOC:** Schaetzwert aus Spannung und zur E8-Konfiguration passender Tabelle; E9 nur fuer Custom. OEM-Ring nicht aus groben Slots nachbilden. V9-Tabellengleichheit ist noch nicht nachgewiesen. [Details im V8-A-SOC-Audit](../audits/2026-10-23-v8a-soc/README.md).

## Audit und App-Grundlage

- [Abgleich alpha76: Messungen, damalige Abruflogik und Grenzen](../audits/2026-12-08-alpha76-sync-check/README.md)
- [History-Eventslot gegen F5 und OEM-Zeitanzeige](../audits/2026-09-12-history-event-slot/README.md)
- [Archivierte BM2-Captures vom Fahrzeugtest 2026-09-08](../captures/2026-09-08/README.md)
- [E6-Startwert-Auswahl, Widerlegung des 1-V-Offsets und Abrufstrategie](../audits/2026-09-11-e6-startwert-auswahl/README.md)
- [Statuszuordnung, Originalzeilen, Startwert-Aktualitaet und Schuettel-Nachtrag](../audits/2026-09-11-status-startwerte/README.md)
- [V8-B-Audit mit Serializer- und Aktivitaetsbefunden](../audits/2026-09-09-v8b/README.md)
- [Pfadauflösung zu Advertising Byte 15 / XDATA 0x18F6](../audits/2026-09-11-v8-byte15/RESOLUTION.md)
- [APK-3.8.0-Audit und OTA/PTYPE-Analyse](../audits/2026-09-10-bm2-apk-3.8.0/README.md)

Advertising zuerst fuer die Anzeige; GATT nur fuer zusaetzliche Messwerte/History/Tests. Ein Synchronisationstrigger ist keine Diagnosefreigabe. Kein bekanntes Einzelfeld ist ein sicherer physikalischer Motorlaufstatus. Firmwareaenderungen am BM2 bleiben ausgeschlossen.

Die Markdown-Dateien sind die aktuelle kanonische Quelle. Eine aeltere DOCX 3.0 enthaelt diese Nachpruefungen nicht.
