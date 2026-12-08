# Abgleich der Synchronisation alpha76 mit Protokoll und Messdaten

Stand: 2026-12-08. Gepruefter App-Code: `c74f8a3225329b53e1ebac71d14f12ae906e13ed` (0.5.0-alpha76, versionCode 95). [Android CI #355](https://github.com/joker-mik/Open-BM2/actions/runs/48104119021): Unit-Tests, Debug-Build und Signaturpruefung erfolgreich. Nutzer meldet funktionierenden Dev-Stand. Kein neuer Hardware-/HCI-Test in diesem Abgleich; App-Code wurde fuer den Main-Transfer nicht geaendert.

**Nachtrag alpha77:** Die hier beschriebene App-Policy ist der historische Stand alpha76. Die Mess- und Protokollbefunde gelten unveraendert. Seit alpha77 sperrt „Nie“ auch automatisches E6, „Immer“ verwendet Kontakt/15-min-Intervall/Ladeende mit History und E6, und die alte Ladebeginn-/Ladeende-Strategie gilt nur fuer „Bei Motorstart“ mit optionalem Speicherschutz. Der GATT-Ringpuffer ist entfernt. Siehe [aktuelle Abrufregeln](../../features/history-auto-update.md).

## 1. Gepruefte Grundlagen und Integritaet

- [Kanonische Referenz, 5/6](../../BM2_REFERENCE/05_06.md): Live-Status, Advertising-Startregister, F5 Byte 8.
- [Kapitel 9/10](../../BM2_REFERENCE/07_13.md), [OEM-History-Audit](../2026-09-12-oem-history-sync/README.md): E6, E7/E3, OEM-Sync, History-Raster.
- [Kapitel 14/15](../../BM2_REFERENCE/14_19.md), [Kapitel 26](../../BM2_REFERENCE/26_E9_MEMS_CRANK_TESTS.md) und [Status-/Startwert-Audit](../2026-09-11-status-startwerte/README.md): V8-Aktivitaetspfad, V9-Tisch- und Schuetteltests.
- [E6-Auswahl/Abruf](../2026-09-11-e6-startwert-auswahl/README.md) und [History-Eventslot-Audit](../2026-09-12-history-event-slot/README.md).
- [Archiv 2026-09-08](../../captures/2026-09-08/README.md): die sechs Base64-Teile wurden bei diesem Abgleich neu zusammengefuehrt und dekodiert. **Bestaetigt:** 44.832 Byte, SHA-256 `d8e8c484da0e449fbb8010c389dff0c8353d278e97354b166231f363dc1588a6` stimmt mit dem Manifest ueberein. Die XZ-Datei wurde hier nicht entpackt und der HCI-Strom nicht neu entschluesselt. Die referenzierten September-11-ZIP-Rohlogs sind im Git-Baum nicht enthalten; ausgewertet wurden die dort dokumentierten Originalzeilen und vorherigen Audits. Fuer lokale Vollpruefung: `python3 docs/captures/2026-09-08/restore_captures.py` (auch innere Dateihashes).

## 2. Ladebeginn, Ladeende, Aktivitaet

| Dokumentierte Messung 2026-09-11 (V9) | Beginn Status 1 / Flag 1 | erstes Flag 0 | neu nachgerechneter Abstand |
|---|---|---|---:|
| Ohne Bewegungsmarker | 10:26:27.092 | 10:26:38.121 | 11,029 s |
| Bewegung, Versuch 1 | 10:28:02.242 | 10:28:45.307 | 43,065 s |
| Bewegung, Wiederholung | 11:29:51.209 | 11:31:07.334 | 76,125 s |

Im Wiederholungsversuch Flag 1 noch bei 12,47 V, Status 1, 45,074 s nach erstem Status-1-Paket. Nach AUS-Marker bis Flag 0: 17,407 s; im ersten markierten Versuch 6,328 s. Dies sind Empfangs-/Markerabstaende, keine festen Firmwarezeiten. Der Fahrzeugtest vom 08.09. meldet Flag 1 ab 12:00:46,99 bei Status 1, Flag 0 um ca. 12:00:58. Die Doku gibt fuer V8 den per Replay untersuchten Niedrigspannungs-Abschaltzweig mit 12 passenden Auswertungen an; MEMS setzt den Inaktivitaetszaehler zurueck. Ein hochspannungs- oder startsequenzbedingter Setzpfad benoetigt keinen positiven Bewegungsbefund. Bewegung allein setzt das bereits geloeschte Flag im untersuchten Pfad nicht wieder. Kein vollstaendiger V9-Firmwaredump.

**Bestaetigt im App-Code:** [ChargingLossPreferences.kt](../../../app/src/main/java/de/batterymonitor/app/background/ChargingLossPreferences.kt) beobachtet 4 -> 1/2/3 und wartet mindestens 30.000 ms ab der empfangenen Flanke. Ein erneuter Status 4 verwirft die offene Pruefung. [BackgroundAlertEvaluator.kt](../../../app/src/main/java/de/batterymonitor/app/background/BackgroundAlertEvaluator.kt) wertet nur bei aktivierter Warnung, offener faelliger Pruefung und frischem F5 mit weiterhin 1/2/3 und Flag 1 als Ladewarnung. Flag 0 beendet die Pruefung ohne Meldung. Ein regulaer bereits verbundenes GATT kann das erledigen; ansonsten einmalig dedizierter GATT-Versuch auf frisches Signal. Keine periodische Pruefung allein wegen niedriger Spannung. [ChargingProbe.kt](../../../app/src/main/java/de/batterymonitor/app/background/ChargingProbe.kt) wartet nach dem Verbindungsaufbau bis zu 10 s auf das passende F5; es startet kein zweites 30-s-Fenster.

**Glaube ich, durch die dokumentierten Verlaeufe gestuetzt:** Die 30-s-Regel trennt den normalen Nachlauf vom verlaengerten Flag in den geprueften Versuchen plausibel. Das ist keine validierte Sensitivitaet/Spezifitaet, keine garantierte Bewegungsmessung und kein sicherer Motorlauf-/Reglerdefektnachweis. Status 4 ist elektrisches Laden (auch extern); sogar 15,70 V mit Status 4 dokumentiert. Die Meldung „Ladespannung ungenügend“ ist ein Hinweis auf den beobachteten elektrischen Zustand plus nachlaufendes Aktivitaetsflag, keine Bestaetigung eines Lichtmaschinendefekts. Ohne zuvor beobachtete Ladephase keine Warnung nach dieser Regel. Bei fehlendem Signal oder laufender anderer Operation kann die Pruefung spaeter erfolgen. Ein fehlgeschlagener dedizierter Versuch wird nicht zyklisch wiederholt.

## 3. E6 und History: Vergleich mit Implementierung

| Messung/Audit | Aktueller Code | Einordnung |
|---|---|---|
| E6 01 fordert gespeicherten Start ab; Nutzerbeobachtung einmalige Auslieferung | [CrankAutoReadPreferences](../../../app/src/main/java/de/batterymonitor/app/background/CrankAutoReadPreferences.kt) legt je beobachteter Ladephase eine Vormerkung an. Vollstaendig gespeicherter oder regulaer leerer Abruf quittiert sie, Ladeende beendet sie. | Frueher Abruf ist sinnvoll, keine Garantie der Einmal-Auslieferung fuer jede Firmware. |
| Zwei V9-Tischkurven mit je 356 Punkten (Kopf 8,47/10,47 V, Minimum 7,43/9,46 V); auch 356 Punkte im Fahrzeugtest-CSV | [Bm2Protocol](../../../app/src/main/java/de/batterymonitor/app/protocol/Bm2Protocol.kt) dekodiert Kopfwert und 3-Nibble-Punkte getrennt; [CrankStore](../../../app/src/main/java/de/batterymonitor/app/CrankStore.kt) speichert Block, Kopf, Bewertung, Minimum, Kurve und Roh-Hex pro Modul. | Keine +1-V-Korrektur, kein pauschales Ersetzen des Kopfwerts durch das Minimum. |
| OEM laedt nach GATT-Initialisierung, Ladeende und bei History-Ansicht; danach E6 | [HistorySyncFlow](../../../app/src/main/java/de/batterymonitor/app/HistorySyncFlow.kt): automatisch bei Ladebeginn E6 vor E8/E9/E7/E3 auf einer Verbindung; bei Ladeende E8/E9/E7/E3 ohne neuen E6. Manuell wie erprobter Vollabruf E5/Info, History, optional E6. | Bewusste App-Policy mit kurzer GATT-Nutzung, nicht exakte Kopie des OEM-Timings. |
| Reale History 720 Slots, 2 Minuten, neueste zuerst, 9 neue Slots und 711 ueberlappende | E7-Anzahl und E3-Transfer der aktuellen Geraetehistory; [HistorySyncLogic](../../../app/src/main/java/de/batterymonitor/app/HistorySyncLogic.kt) und [HistoryStore](../../../app/src/main/java/de/batterymonitor/app/HistoryStore.kt) fuehren Rohslots mit bestaetigter Ueberlappung lokal zusammen. | Inkrementelle lokale Persistenz, nicht zwingend inkrementeller Funktransfer. |
| History E=2/E=3 sind Slotmarker, nicht genaue Start-/Stopzeit | Parser erhaelt VVV/K/YYY/E; HistoryStore nutzt YYY als Startwert nur bei E=2. History-SOC aus E9 und Spannung geschaetzt. | Slotzeit bleibt grob; keine exakte Ereigniszeit und kein historischer Live-SOC. |
| Hersteller bis 35 Tage, kein V9-Wrap-Test | [HistorySyncPolicy](../../../app/src/main/java/de/batterymonitor/app/HistorySyncPolicy.kt) schaetzt 25.200 Slots und 80 % = 20.160 Slots / 28 Tage. | Rechnerisch, nicht gemessener Fuellstand. |

Die in den Referenzen abgedruckten Rohwerte wurden erneut entsprechend den Parserfeldern berechnet:

| Rohwert | VVV | K | YYY | E |
|---|---:|---:|---:|---:|
| 50e11113 | 12,94 V | 1 | 0x111 | 3 |
| 5a111111 | 14,41 V | 1 | 0x111 | 1 |
| 5a613802 | 14,46 V | 1 | 0x380 = 8,96 V | 2 |
| 4ef11111 | 12,63 V | 1 | 0x111 | 1 |

Das F5-Replay-Beispiel `F5 5A 64 64 06 0D 06 09 01` ergibt analog 14,46 V, Status 4, SOC 100, timeB 1549, timeC 1545 und activityFlag 1. Dies verifiziert die Rechnung aus den dokumentierten Bytes, keine neue Messung.

## 4. App-Policy und Tests

- Beide Sync-Buttons verwenden [HistorySyncControl](../../../app/src/main/java/de/batterymonitor/app/HistorySyncControl.kt) mit derselben Aktion `syncAllHistoryNow`. Manueller Vollabruf in allen Modi, keine 60-s-Sperre; aktuelle Reichweite/Verbindung und konfliktfreier GATT-Zugriff erforderlich. Optionaler E6-Fehler verwirft den zuvor bestaetigten History-Erfolg nicht.
- „Laden erkannt“ und „Immer“ priorisieren frische Ladeflanken; die 60-s-Sperre bleibt fuer Wiederholungen derselben History-Flanke und andere automatische Abrufe. „Nie“ deaktiviert nur automatische History. F5 und Advertising merken Ladeflanken geordnet vor. E7-Anfragezeit begrenzt, welche Flanken ein nachfolgender History-Commit quittiert.
- [HistorySyncFlowTest](../../../app/src/test/java/de/batterymonitor/app/HistorySyncFlowTest.kt) sichert Reihenfolge, leeres E6, reinen History-Reader, Verbindungsabbruch und frische Resultatrevisionen. [HistorySyncPolicyTest](../../../app/src/test/java/de/batterymonitor/app/HistorySyncPolicyTest.kt) prueft Ladeflanken, 60-s-Retry und 80-%-Rechnung. [BackgroundChargingProbeTest](../../../app/src/test/java/de/batterymonitor/app/background/BackgroundChargingProbeTest.kt) prueft kalten Ruhezustand, 30-s-Frist und erneute Ladung. [CrankTransferTest](../../../app/src/test/java/de/batterymonitor/app/ble/CrankTransferTest.kt) benutzt u.a. rekonstruierte 356-Punkt-Transfers, Fragmentierung und F5-Interleaving; kein vollstaendiger Replay der archivierten HCI-Rohdaten. [CrankAutoReadPreferencesTest](../../../app/src/test/java/de/batterymonitor/app/background/CrankAutoReadPreferencesTest.kt) sichert eine Vormerkung je Ladephase und Retry nur mit frischem Signal.

## 5. Offene Punkte und bewusst unveraenderter App-Code

1. **E6-Verfuegbarkeit bei erster Ladeflanke:** Die Aufzeichnung vor GATT ist fuer V9 durch vorhandene Versuche stark gestuetzt, nicht der genaue Zeitpunkt der Abrufbereitschaft nach jeder Ladeflanke. Eine sechs Sekunden lang leere verbundene E6-Anfrage wird als normal abgeschlossen. Ein spaeter verfuegbarer Datensatz koennte dadurch bis zum manuellen Sync oder naechsten Ladebeginn fehlen. E6-Abruf ohne erkannten Ladestart bleibt manuell moeglich.
2. **E6-Vollstaendigkeit:** [CrankTransfer](../../../app/src/main/java/de/batterymonitor/app/ble/CrankTransfer.kt) akzeptiert Endmarker mit plausibler Kurve, oder markerlose Legacy-Kurven nach 5 s ohne Fortschritt (mindestens zwei plausible Punkte, 4..18 V). Ein plausibles Praefix kann nicht sicher von einem vollstaendigen markerlosen Transfer unterschieden werden. 356 Punkte sind beobachtet, keine universelle Laengenpflicht. Voller Markertransfer und flexible Roh-Hex-Darstellung koennen sich durch Marker/Filter unterscheiden; dedupliziert werden identische gespeicherte Roh-Hex-Werte innerhalb der letzten fuenf Kurven pro Geraet. Keine allgemeine Garantie fuer semantische Duplikate oder Rohtransportarchivierung aller Frames.
3. **History nach Ladeende:** Der reale Stopslot kann erst nach dem elektrischen Statuswechsel im 2-Minuten-Raster entstehen. Ein sofortiger Abruf ist sinnvoll, aber nicht der Beweis, dass der letzte Stopslot schon vorhanden ist. Der naechste Sync kann ihn nachholen; kein kuenstliches Offenhalten von GATT.
4. **Uebersicht:** „Letzter Motorstart“ zeigt das letzte Advertising-Startregister, nicht automatisch die zuletzt gelesene E6-Kurve. Der separate Broadcast-Zeitstempel wurde auf Nutzerwunsch entfernt. Die neueste allgemeine Messung kann F5 sein; das Alter des Startregisters ist nicht separat sichtbar. Keine Behauptung, dass ein Motorstart physikalisch nachgewiesen wurde.
5. **GATT-Log:** 3 Minuten im RAM, max. 256 Eintraege, nur erfolgreiche Verbindungsaufbauten und ihr Anlass. Ein kombinierter Grund belegt die beabsichtigte Arbeit, nicht den tatsaechlichen E6/E3-Erfolg. Kein Rohdaten- oder Ergebnislog; das Protokoll der App bleibt separat.
6. **Hardwarevarianten:** Kein neuer V9-Firmwaredump, kein Vollpuffer-Wrap-Test, kein erneuter Hardwarelauf in diesem Audit. GATT-Ausfuehrung im Hintergrund und Reichweitenverlust koennen Zeitpunkte verschieben. Nicht alle Motorstarts haben einen beobachteten Status-4-Uebergang. Keine erfundenen neuen Messwerte.

Ergebnis: Keine der geprueften dokumentierten Messungen widerspricht der nun eingesetzten Abruf-/Warnstrategie. Die historischen Empfehlungen „E6 nach Ladeende“, unterschiedliche manuelle Buttons und zyklische Ladepruefung sind abgeloest. Die verbleibenden Grenzen sind dokumentiert, keine ungetestete Aenderung am funktionierenden alpha76-App-Code. Protokollbefunde gelten nur fuer ihren jeweils dokumentierten Geltungsbereich.
