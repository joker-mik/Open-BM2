# Automatische History-Aktualisierung (0.5.0-alpha19)

## Einstellungen im Hamburger-Menue

**Aktualisierung History** (englisch: History updates) hat drei Modi:

- **Immer:** Bei Sichtung des ausgewaehlten Geraetes in Reichweite automatisch synchronisieren. Bei anhaltender Reichweite nur noch hoechstens einmal innerhalb von 24 Stunden; nach einem gerade abgeschlossenen erfolgreichen Abruf gilt eine 15-Minuten-Schonfrist, selbst wenn die Reichweite kurz unterbrochen wird. Jede Synchronisation schliesst GATT am Ende.
- **Nie (Voreinstellung):** Keine automatisch ausgeloesten GATT-History-Verbindungen. Die passive Live-Uebersicht per BLE-Advertising bleibt unveraendert; explizit gestartete Tests und manuelle Lesevorgaenge sind weiter moeglich.
- **Laden erkannt:** Bei Geraetestatus 4 (elektrische Ladeaktivitaet) eine Synchronisation ausloesen. Beim Uebergang von Status 4 auf einen anderen Status nochmals synchronisieren, damit die letzten Messpunkte abgeholt werden. GATT wird nach dem Lesen wieder geschlossen.

**Wichtig:** Status 4 belegt *Laden erkannt*, nicht notwendig Motorlauf (z. B. externe Ladegeraete).

Bei **Laden erkannt** kann **Oder bei 80 % unbekannten Daten** aktiviert werden. Auch ohne Ladeerkennung wird bei Reichweite synchronisiert, sobald die seit der letzten erfolgreichen History-Synchronisation verstrichene Zeit rechnerisch mindestens 20.160 noch unbekannten 2-Minuten-Slots entspricht.

## Herkunft der Schwelle und Unsicherheit

Das BM2-Handbuch nennt eine Aufbewahrungsdauer von *bis zu 35 Tagen* und die History wurde mit 2-Minuten-Raster bestaetigt:

```text
35 Tage * 24 Stunden * 30 Slots/Stunde = 25.200 theoretische Slots
80 % von 25.200 = 20.160 Slots = 28 Tage
```

Die exakte Hardware-Ringkapazitaet und moegliche reservierte Verwaltungsbereiche wurden noch nicht per Ueberlauftest bestaetigt. Die 80-%-Schwelle ist **eine konservative zeitliche Abschaetzung anhand der Herstellerangabe**, **kein Auslesen eines Speicherfuellstands**. Nach dem ersten erfolgreichen Sync wird das Datum im lokalen History-SQLite-Speicher nachgefuehrt. Solange keine erfolgreiche Synchronisation nachgewiesen ist, loest die aktivierte 80-%-Sicherung bei Reichweite vorsorglich einen ersten Abruf aus.

Bei fehlender Reichweite kann die App keinen Datenverlust verhindern.

## Verbindung und Hintergrund

Das bestehende gefilterte passive BLE-Advertising bleibt fuer die Live-Uebersicht, Reichweitenerkennung und Alarme aktiv. Nur fuer das Lesen benoetigter GATT-Daten wird eine temporaere Verbindung aufgebaut. Der Autoabruf verwendet die vorhandenen E8/E9-, E7/E3- und (falls noetig) E6-Protokollpfade, anschliessend wird GATT wieder geschlossen.

- Bei sichtbarer App steuert das ViewModel die automatische Verbindung; laufende manuelle Operationen, Einstellungen und Tests haben Vorrang.
- Bei geschlossener App kann der bestehende PendingIntent-Scan einen kurzzeitigen Android-Foreground-Service vom Typ `connectedDevice` mit sichtbarer Benachrichtigung ausloesen.
- Es wird nur das **aktuell ausgewaehlte Geraet** automatisch synchronisiert; bekannte weitere Geraete werden weiterhin passiv beobachtet.
- Vorherige sync-bezogene Zustandswechsel bleiben bis zum naechsten erfolgreichen Abruf vorgemerkt. Neue Versuche sind mindestens 60 Sekunden auseinander; eine aktive Sitzung ist per Lease geschuetzt und endet spaetestens nach einem Timeout.
- Fehlgeschlagene GATT-/History-Abrufe gelten nicht als erfolgreich. Bereits gespeicherte Daten bleiben erhalten.
- Ein erfolgreicher manueller History-Abruf aktualisiert ebenfalls die Referenzzeit fuer die 80-%-Abschaetzung.
- Das App-Start-/Menueverhalten allein oeffnet keine GATT-Verbindung.

**Android-Einschraenkungen:** Automatische Hintergrund-BLE-Erkennung benoetigt auf modernen Android-Versionen passende Bluetooth- und Hintergrundstandortberechtigungen. Android kann Foreground-Service-Starts aus dem Hintergrund trotz erteilter Berechtigungen sperren bzw. verzögern. Es gibt deshalb keine Garantie einer punktgenauen Ausfuehrung, insbesondere nicht bei gekillter App, Stromsparbeschraenkungen und fehlendem Funksignal. Abgewiesene Startversuche werden nicht als erfolgreicher Download gezaehlt.

## Tests und offene Hardwarefragen

Unit-Tests sichern die Auswahl (Nie/Immer/Laden erkannt), Ladebeginn/-ende, Retry-Sperre und die 28-Tage-Rechnung ab.

Noch auf einem echten Batteriemonitor zu testen:

1. Ladebeginn (Advertising-Status 4), kurzer GATT-Abruf, Rueckkehr zu Advertising.
2. Ende der Ladung (4 -> !=4), zweiter History-Abruf und erhaltene letzte Slots.
3. Ausfall von GATT oder Android-Berechtigungen: vorhandene History wird nicht verworfen.
4. App im Hintergrund und neu gestarteter Prozess, OS-Foreground-Service-Beschraenkungen.
5. 80-%-Fallback nach Zeitversatz/Simulation und tatsaechliche History-Speicherkapazitaet.

## Kompakte Einstellungen und manueller Vollabruf (0.5.0-alpha20)

Die Texte zu **Immer**, **Nie**, **Laden erkannt**, dem optionalen **80-%-Schutz** sowie zur Hintergrundberechtigung und zur Schätzung werden über **Info-Symbole (ⓘ)** geöffnet. Im Hamburger-Menü bleiben so nur die Auswahlzeilen und das Wesentliche sichtbar.

Unten zeigt **Noch nicht synchronisiert** die *geschätzte* Zahl der seit der letzten erfolgreichen Synchronisation neu geschriebenen 2-Minuten-Slots. Der Wert wird ohne GATT aus der verstrichenen Zeit berechnet; er ist **kein aus dem Gerät gelesener E7-Zähler und keine exakte Angabe**. Vor der ersten Synchronisation steht „Unbekannt“. Die Anzeige wird nach höchstens 25.200 potenziell noch im Gerät vorhandenen Slots begrenzt und warnt bei möglichem Überschreiben.

Der Button **Jetzt vollständig synchronisieren** steht in **allen Modi, ausdrücklich auch „Nie“** zur Verfügung. Er verwendet den bestehenden kurzzeitigen GATT-Ablauf: bei Bedarf verbinden → E8/E9 lesen → über E7 die tatsächliche verfügbare Anzahl erfragen → mit E3 **alle zu diesem Zeitpunkt im Gerät verfügbaren** Messpunkte abholen → lokal zusammenführen → GATT trennen, sofern die App es dafür selbst geöffnet hatte. Die Zahl der angeforderten Datensätze wird **nicht** auf die Offline-Schätzung beschränkt. Bei Fehlern bleiben zuvor gespeicherte History-Punkte bestehen.

Der Button ist während eines eigenen laufenden Vollabrufs gesperrt und zeigt eine Verbindungs-/Ladeanzeige mit Erfolg bzw. Fehler. Ein bereits laufender Hintergrund-GATT-Abruf darf durch den manuellen Abruf nicht parallel geöffnet werden.

## Stromsparende Aktualisierung (0.5.0-alpha21)

**Grundprinzip:** Die Uebersichtsseite nutzt passive Advertising-Daten und benoetigt keine aktive GATT-Verbindung. Die gewaehlte Automatik steuert ausschliesslich das kurzzeitige Lesen von History- und zugehoerigen Konfigurationsdaten. `Nie` bleibt Voreinstellung; auch bei `Nie` funktioniert der explizite vollstaendige History-Abruf.

- **Immer**: Bei erneuter Reichweite abrufen, sofern nicht erst vor weniger als 15 Minuten ein History-Abruf erfolgreich war. Bleibt das Geraet dauerhaft erreichbar, hoechstens noch ein Catch-up-Abruf pro 24 Stunden statt alle 15 Minuten.
- **Laden erkannt**: Nur bei relevantem Ladezustandswechsel (Status 4 erkannt / endet) sowie bei eingeschalteter 80-%-Sicherung abrufen. Das vom Nutzer geforderte Nachladen nach Ladeende bleibt erhalten.
- **Fehlversuche**: Automatisch fehlgeschlagene Verbindungsversuche erhalten eine 15-Minuten-Rueckstellzeit (vorher 60 Sekunden), um weder Smartphone noch Geraet durch wiederholte Verbindungsversuche zu belasten. Erfolgreiche Ladebeginn-Synchronisationen blockieren nicht unnoetig den Abruf nach Ladeende.
- **Manuell**: Durch einen Nutzer ausgeloeste Vollsynchronisierung darf unabhaengig von der Auto-Rueckstellzeit gestartet werden, solange keine GATT-Sitzung aktiv ist.

Diese Optimierungen aendern weder den BLE-Broadcast-Empfang noch die benoetigten History-Datenformate.
