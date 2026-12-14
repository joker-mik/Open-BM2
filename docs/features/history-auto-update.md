# Automatische History-Aktualisierung

## Aktueller Stand: manueller Abruf per Pull-to-Refresh

Die automatische Abrufpolitik entspricht weiterhin alpha77 (2026-12-08).

| Auslöser | Immer | Bei Motorstart | Nie |
|---|---|---|---|
| BM2 erstmals in Reichweite / erneuter Kontakt nach Empfangslücke > 90 s | History, danach E6 | Nur bei fälligem Speicherschutz bzw. erkanntem Ladebeginn | Kein Abruf |
| Dauerhafte Reichweite | History + E6 im 15-Minuten-Intervall | Kein zyklischer Abruf | Kein Abruf |
| Ladebeginn (Status 4) | Kein eigener zusätzlicher Abruf | E6, danach History gemeinsam über GATT | Kein Abruf |
| Ladeende (4 → 1/2/3) | History + E6 | Nur History | Kein Abruf |
| Über 80 % prognostizierte unbekannte History | Reguläre Abrufe | Falls Schutz aktiviert: bei Kontakt History + E6, auch ohne Laden | Kein Abruf |
| Manuell: Fahrten / History herunterziehen | History (E8/E9, E7/E3) | Gleich | Gleich |
| Manuell: Startvorgang herunterziehen | E6 | Gleich | Gleich |
| Manuell: Sync-Button in Einstellungen | Device-Info + History + E6 | Gleich | Gleich |

**Immer** orientiert sich am untersuchten OEM-Verhalten (Kontakt/Initialisierung, Ladeende und History vor E6), ohne dauerhaft GATT offenzuhalten. Ein OEM-Intervalltimer wurde nicht nachgewiesen. Die 15 Minuten sind eine eigene Open-BM2-Regel. Ein verpasster neuer Kontakt während einer anderen BLE-Aktion bleibt vorgemerkt; fehlgeschlagene History-Versuche sind durch die 60-s-Sperre begrenzt. F5 und erfolgreiche History belegen Kontakt während langer GATT-Transfers und vermeiden einen fälschlichen Wiederkehr-Trigger.

**Bei Motorstart** ist die frühere Auswahl „Laden erkannt“ (gespeicherter Modus `charging` bleibt erhalten). Nur dieser Modus erzeugt eine separate E6-Vormerkung pro Ladephase. Bei Ladeende wird sie verworfen; E6-Transportfehler können bei frischem Signal in derselben Phase wiederholt werden. Status 4 kann auch ein externes Ladegerät bedeuten. Neue relevante Ladeflanken umgehen die History-Retry-Sperre; während eines Downloads neu beobachtete Flanken bleiben vorgemerkt. Der 80-%-Schutz ist nur in diesem Modus aktivierbar: mehr als 20.160 geschätzte unbekannte Slots (mehr als rund 28 Tage), bei unbekannter Referenzzeit vorsorglicher Abruf. Bei reinem Schutzabruf folgt E6 der History; ist für die laufende Ladephase noch E6 vorgemerkt, wird es zuerst gelesen. Bei einem gleichzeitig anstehenden Ladeende gilt der History-only-Ladeende-Abruf; er deckt den Speicherschutz mit ab.

**Nie** schaltet automatische History, E6 und Speicherschutz vollständig ab. Alle manuellen Abrufe bleiben in allen Modi verfügbar. Ein Moduswechsel beendet alte automatische Lesevorgänge bzw. verwirft ihre Vormerkungen, nicht lokal gespeicherte Daten. Laufende Geräteaktionen bleiben gegen parallelen GATT-Zugriff geschützt.

Der Sync-Button in den Einstellungen ruft unverändert `syncAllHistoryNow()` auf: Device-Info, E8/E9, E7/E3, optional E6. Die Wischgeste nutzt dieselbe GATT-Sperre mit begrenztem Abrufumfang. Ein E6-only-Abruf setzt weder die History-Referenzzeit noch den automatischen History-Retry-Zeitpunkt zurück. Im History-Reiter entfällt der Sync-Button; bei Fahrten erklärt ein Fragezeichen die Zeitauflösung und die verzögerte Sichtbarkeit abgeschlossener Fahrten. Die Fahrtenermittlung selbst bleibt unverändert. E6 ohne neue Daten ist ein normaler Zustand; eine bereits gespeicherte Kurve bleibt erhalten. Der zuvor bestätigte History-Erfolg bleibt auch bei fehlender optionaler E6-Antwort gültig. Die App kehrt nach dem Abruf in den Broadcast-Modus zurück, sofern kein anderer Leser die Verbindung benötigt.

**Ladeprüfung unabhängig vom Abrufmodus:** Wenn aktiviert, erst ab 30 Sekunden nach beobachtetem Ladeende bei weiterhin fehlender Ladung frisches F5 prüfen. Flag 1 → Warnhinweis, Flag 0 → keine Meldung. Erneute Ladung verwirft die Prüfung. Keine zyklische Ladeprüfung im Ruhezustand; bestehende GATT-Verbindung kann sie erledigen. Keine Änderung der Warnlogik in alpha77.

Der temporäre Drei-Minuten-GATT-Ringpuffer samt Menüpunkt wurde entfernt. Bestehende technische BLE-Diagnose und Meldungen bleiben erhalten. Siehe [Messdatenabgleich alpha76](../audits/2026-12-08-alpha76-sync-check/README.md) für die weiterhin gültigen Protokollbefunde und Grenzen. Die folgenden älteren Abschnitte sind Entwicklungshistorie, bei Widersprüchen gilt dieser Abschnitt.

---

## Historische Implementationsnotizen (alpha19 bis alpha76)

## Einstellungen im Hamburger-Menue

**Aktualisierung History** (englisch: History updates) hat drei Modi:

- **Immer:** Bei Sichtung des ausgewaehlten Geraetes in Reichweite automatisch synchronisieren. Bei anhaltender Reichweite fruehestens alle 15 Minuten erneut. Jede Synchronisation schliesst GATT am Ende.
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

## Einheitlicher manueller Abruf (0.5.0-alpha62)

Der History-Reiter und **Aktualisierung History** verwenden dieselbe Sync-Komponente und dieselbe Verfügbarkeitsprüfung. Beide Buttons heißen **Synchronisieren**. Ohne ausgewähltes Gerät, Bluetooth-Berechtigung, eingeschaltetes Bluetooth oder aktuelle Reichweite sind sie gesperrt und zeigen denselben konkreten Hinweis. Laufende Synchronisierungen und andere Geräteaktionen sperren beide Eingänge ebenfalls. Eine bereits fertige oder im Aufbau befindliche GATT-Verbindung zum ausgewählten BM2 kann weiterverwendet werden; ansonsten genügt ein frisches Broadcast-Signal, um GATT automatisch aufzubauen.

Die Reichweitenanzeige wird auch dann aktualisiert, wenn kein weiteres Broadcast-Signal ankommt. Beim Antippen prüft das ViewModel die Voraussetzungen erneut. Beide Seiten zeigen denselben Verbindungsaufbau, Fortschritt, Erfolg oder Fehler, auch nach einem Wechsel zwischen den Seiten.

Nur der angeforderte Umfang unterscheidet sich:

| Einstieg | Datenabruf |
| --- | --- |
| **History** | Aktuelle SOC-Grundlage über E8/E9 und die gesamte verfügbare History über E7/E3, ohne zusätzlichen Startabruf. Der gewählte Diagrammzeitraum begrenzt den Abruf nicht. |
| **Aktualisierung History** | Geräteinformationen, SOC-Grundlage und gesamte verfügbare History sowie anschließend ausdrücklich der zuletzt verfügbare gespeicherte Startvorgang über E6. |

Der vollständige manuelle Abruf fragt die Startdaten auch dann an, wenn die History leer ist oder die letzte Startbewertung bereits lokal vorliegt. Geräteinformationen und bestätigter History-Abruf sind Pflichtschritte; E6 ist optional. Ein fehlender neuer E6-Datensatz nach einem bereits abgeholten Start ist normal und macht die erfolgreiche History-Synchronisierung nicht zum Fehler. Eine alte Kurve wird dadurch nicht als neuer Abruf gewertet.

E6 liefert im vorhandenen Protokoll den letzten gespeicherten Startvorgang. Frühere Startvorgänge sammelt die App lokal; sie werden nicht als zusätzliche alte Startkurven aus dem BM2 nachgefordert. Ein aktiver Ladetest wird durch keinen der beiden Sync-Buttons gestartet. Die automatischen Abrufe behalten ihren bisherigen optionalen Start-Nachlauf.

## Startkurven und Verbindungsende (0.5.0-alpha63)

Der E6-Empfänger wartet jetzt auf den vollständigen `F4 FF … FF FE FE`-Transfer. Der bisherige flexible Parser konnte schon einen Kopf oder eine Teilkurve nach 250 ms Ruhe als Erfolg übernehmen; die bisherige feste 3-Sekunden-Frist konnte spätere Antwortteile verwerfen. Ein angeforderter Transfer hat nun eine Gesamtfrist von 15 Sekunden und nach begonnenem Datenempfang eine Inaktivitätsfrist von 5 Sekunden. Nur ein vollständiges neues Ergebnis bestätigt den Abruf. Bei Fehler oder Abbruch bleiben bereits gespeicherte Ergebnisse und die zuletzt bestätigte Startanzeige erhalten.

Während E6 werden mögliche F5-Livepakete anhand ihrer bekannten Nutzfelder geprüft. Das verhindert den reproduzierten Fall, dass ein gepacktes Kurvenfragment mit führendem `F5` als Livewert in die Übersicht gelangt und gleichzeitig in der Kurve fehlt. Unbekannte Paddingbytes werden nicht als Nullbytes vorausgesetzt. Aus den bisher dokumentierten Bytes allein lässt sich eine universelle Unterscheidung sämtlicher denkbarer E6/F5-Kollisionen nicht beweisen; die Regressionstests verwenden rekonstruierte Protokollpakete, keine neue Aufzeichnung des Nutzergeräts.

Beide manuellen Sync-Einstiege geben ihren Sitzungsstatus und den Button erst nach dem Aufräumen frei. Nach dem Einmalabruf wird eine unbenötigte GATT-Verbindung geschlossen, statt noch eine Ladealarm-Prüfung anzuhängen. Ein laufender Ladetest, das Speichern von Batterieparametern oder ein tatsächlich laufender Einstellungsabruf behalten ihren Verbindungsschutz.

Der Startvorgang-Reiter verwendet ebenfalls einen begrenzten Einmalabruf mit eigener Verbindungs- und Lesefrist. Er zeigt Warten, Verbinden, Lesen oder einen Fehler mit erneutem Versuch. Beim Abschluss, Abbruch oder Verlassen des Reiters wird die nicht mehr benötigte Verbindung freigegeben. Liefert eine bereits laufende vollständige Synchronisierung inzwischen dieselben Startdaten neu, übernimmt der Reiter dieses Ergebnis ohne einen zweiten E6-Abruf. Das Öffnen des Reiters und spätere Änderungen des Verbindungsstatus lösen keine dauernde Abrufschleife aus.

## Einmalig verfügbare E6-Startkurven und Rückkehr zu Advertising

Nach Nutzerbeobachtung liefert das BM2 eine gespeicherte Startkurve nur einmal aus; weitere E6-Anfragen ohne neuen Start können ohne Antwort bleiben. Deshalb ist ein leerer E6-Abruf ein normaler Ausgang, kein Reichweitenfehler. Vorhandene lokale Kurven bleiben unverändert. Teiltransfers werden nicht als neue Kurve gespeichert. Nach erfolgreich gelesenen Geräteinformationen und lokal bestätigter History darf auch ein GATT-Verbindungsende während des optionalen E6-Nachlaufs den Sync nicht mehr fehlschlagen lassen. Ein vor dem History-Commit unterbrochener Pflichtabruf bleibt ein Fehler.

Der manuelle Leser entscheidet nach dem Start selbst über das Ergebnis, auch wenn Android den GATT-Abbruch vor dem Ergebnis-Collector meldet. E3/E7- und E6-Ergebnisse sind ihrer Verbindungsgeneration zugeordnet. Beim Wechsel von einer fertigen GATT-Verbindung zurück zu Advertising wartet die Sync-Steuerung bis zu 10 Sekunden auf ein frisches Signal des ausgewählten Gerätes. Währenddessen ist der Button gesperrt und zeigt einen neutralen Wartehinweis, statt fälschlich fehlende Reichweite zu melden. Danach greift wieder die normale Reichweitenprüfung. Die 10 Sekunden sind eine App-seitige Schonfrist, keine gemessene Firmwarekonstante. Ein Hardwaretest der Umschaltzeit steht noch aus.

## Startkurven: gezielte Abrufe und Wiederholung bei Transportfehlern

Die History-Modi bleiben unverändert: „Laden erkannt“ löst E7/E3 bei Beginn und Ende des gemeldeten Status 4 aus. E6 ist unabhängig davon. Ein Statuswechsel auf 4 allein wird nicht als Motorstart oder Anlass für eine separate E6-Verbindung gewertet. Die App merkt sich pro BM2 die zuletzt gültige Kombination aus gespeichertem Startspannungswert (Advertising-Bytes 11/12) und Startbewertung (Byte 13). Eine neue Kombination bzw. die erste gültige Beobachtung (einmaliger Nachholversuch) wird als Abrufhinweis vorgemerkt. Ein neu erkannter E3-Startslot aus der automatischen History ist ein weiterer Hinweis, auch bei gleicher Startspannung. Beide Hinweise werden für einen E6-Abruf zusammengeführt. Bei erstmalig entdeckten älteren History-Startslots kann noch ein leerer E6-Abruf stattfinden; das ist kein Fehler. Der manuelle Vollabruf fordert E6 weiterhin ausdrücklich an; der manuelle History-only-Abruf bleibt ohne E6. Weder der Reiterwechsel noch Status 4 allein löst einen erneuten separaten E6-Abruf aus.

Die Vormerkung bleibt bei abgelehntem Verbindungs-/Dienststart, Verbindungsabbruch, Teiltransfer oder Speicherfehler bestehen. Automatische E6-Einzelversuche haben keine feste 60-Sekunden-Wiederholsperre. Sobald nach Abschluss oder Abbruch des vorigen Versuchs ein neues, höchstens fünf Sekunden altes Advertising des ausgewählten BM2 vorliegt, kann ein noch offener Abruf erneut starten. Ein bereits verbrauchtes oder veraltetes Signal startet keinen weiteren Versuch. Eine aktive, freigebbare Reservierung (Ablauf nach 90 Sekunden als Schutz gegen Prozessabbruch) verhindert parallele Einzelabrufe. Die separate History-Automatik behält ihre eigene bisherige Retry-Regel. Die Vormerkung wird erst beim lokal gespeicherten E6-Ergebnis oder beim regulären Null-Byte-Abschluss einer noch verbundenen E6-Anfrage aufgehoben. Markerlose Legacy-Antworten werden aus Kompatibilitätsgründen nach fünf Sekunden ohne weiteren Kurvenempfang als plausibles Ergebnis gespeichert. Der fehlende Endmarker und die nur abgeleitete Vollständigkeit werden im GATT-Protokoll vermerkt; eine feste Punktzahl oder lückenlose Übertragung ist nicht bewiesen. Teilantworten, die nicht plausibel dekodiert werden können, bleiben offen. Timer und Notification-Pfad behandeln eine leere E6-Antwort identisch. Ein älterer Versuch darf einen neueren Hinweis nicht löschen. Die Kurve wird direkt im BLE-Empfänger vor Veröffentlichung des Ergebnisses gespeichert, nicht erst in einem späteren UI-Collector. Ein reiner Timeout ohne Antwort lässt sich auf Protokollebene nicht sicher von einem bereits abgeholten Datensatz unterscheiden; er wird bei fortbestehendem GATT als normaler leerer Abruf behandelt.

Grenzen: Änderungen des gespeicherten Kennwerts sind Hinweise, keine sichere physikalische Motorerkennung. Zwei Starts mit identischem gespeichertem Kennwert und identischer Bewertung sind im Advertising allein nicht unterscheidbar. Bei deaktivierter History kann ein solcher Start unbemerkt bleiben; bei automatischer History kann der neue Startslot einen Abruf auslösen, sofern der BM2 die Detailkurve noch bereithält. Android-Hintergrundbeschränkungen und fehlende Reichweite verhindern unter Umständen rechtzeitige Abrufe. Tests am realen BM2 stehen aus.

## GATT-Log (3-Minuten-Ringpuffer, historisch: in alpha77 entfernt)

Menü → GATT-Log zeigt ausschließlich den Zeitpunkt und den tatsächlichen Auslöser neu aufgebauter GATT-Verbindungen der normalen App (inklusive History-/E6-/Ladeprüfungen im Hintergrund). Der Eintrag entsteht einmalig beim erfolgreichen Android-Callback STATE_CONNECTED; fehlgeschlagene Versuche, wiederverwendete Verbindungen, Scanpakete, Messwerte, Datentransfers und Disconnects erzeugen keinen Eintrag. Der Auslöser wird vom jeweiligen Aufrufer explizit übergeben, nicht aus Spannung oder Status geraten. Automatische History unterscheidet Erreichbarkeit/Intervall, Ladebeginn, Ladeende und Speicherschutz; eine gleichzeitig angeforderte Ladeprüfung wird ergänzt. Der Log ist rein lokal im Arbeitsspeicher, auf die letzten 180 Sekunden und höchstens 256 Einträge begrenzt; nach Prozessende ist er leer. Die Anzeige aktualisiert sich sekündlich nur solange geöffnet und ermöglicht das Kopieren. Das Öffnen des Logs startet selbst keine Verbindung; BLE- und History-Entscheidungen bleiben unverändert. Separate RE-/Legacy-Clients gehören nicht zum normalen Monitoring-Log.

## Ladeprüfung nur nach Ladeende (alpha73)

Die vorherige zyklische GATT-Prüfung bei Status ungleich 4 entfällt. Pro ausgewähltem BM2 wird die letzte frische, geordnete Statusbeobachtung aus Advertising oder F5 gespeichert. Nur ein beobachteter Wechsel von Status 4 auf 1/2/3 startet eine 30-Sekunden-Frist. Status 0 ist unbekannt. Die Frist läuft ab Beobachtung, ohne eigens dafür GATT zu öffnen. Ein erneuter Status 4 oder Abschalten der Warnung löscht die offene Prüfung. Nach Ablauf kann ein frisches (höchstens 5 Sekunden altes) Signal einen einzigen dedizierten GATT-Versuch auslösen; bereits laufende History/Start-/Geräteaktionen haben Vorrang. Ein frischer F5-Wert nach Fristablauf entscheidet einmalig: Status 1/2/3 und activityFlag 1 -> Warnung; Flag 0 -> keine Warnung; Status 4 -> Ladephase wieder aktiv. Unbekannte Werte werden nicht als Bewegung gewertet. Bereits bestehende GATT-Verbindungen können diese Prüfung ohne zusätzlichen Aufbau erledigen. Nach dem einmaligen Verbindungsversuch wird bei Transportfehlern nicht zyklisch erneut verbunden; ein späterer regulärer F5-Empfang kann eine offene Prüfung noch abschließen. Erst eine neue Ladephase erzeugt eine neue Prüfberechtigung. Android-Hintergrundzustellung und Reichweite können die Prüfung verzögern. Der Aktivitätsflag wird entsprechend der Nutzerbeobachtung als nachlaufender Hinweis nach einer Ladephase genutzt, nicht als universeller Motorlauf- oder Bewegungsnachweis aller Firmwarestände. Die History-/E6-Automatik bleibt unabhängig.

## E6 nur bei Ladebeginn (alpha75)

Ersetzt die vorherige Auslösung anhand des gespeicherten Startregisters und neu auftauchender E3-Startslots. Ein beobachteter Wechsel auf Status 4 (auch erste gültige Beobachtung in Status 4) erzeugt genau eine E6-Vormerkung pro Ladephase. Wiederholte Status-4-Pakete und neue History-Slots legen keine weitere Vormerkung an. Vollständig gespeicherte oder regulär leere E6-Antworten schließen sie ab. Transportfehler können nur während derselben Ladephase mit einem neuen frischen Signal erneut versucht werden. Status 1/2/3 beendet die Vormerkung; ein bereits laufender Transfer darf noch gespeichert werden. F5 und Advertising beobachten denselben Ladezustand pro Gerät. Die alten signaturbasierten offenen Abrufe werden beim Update nicht übernommen.

Ist automatische History zugleich fällig, liest die App zunächst E6 und anschließend E8/E9/E7/E3 auf derselben GATT-Verbindung. Eine leere E6-Antwort verhindert den History-Abruf nicht. Wird GATT vorher getrennt, gelten weiterhin die normalen History-Wiederholregeln. Der GATT-Log unterscheidet Ladebeginn, E6-Wiederholversuch und kombinierte History/Startkurve. Reiner E6-Abruf liest keine History. Ladeende löst ausschließlich die dafür konfigurierte History-Automatik und unabhängig davon die Ladeprüfung nach 30 Sekunden aus. Der manuelle Vollabruf behält den ausdrücklich optionalen E6-Schritt; manuelle History-only bleibt ohne E6. Wenn eine im selben GATT gelesene E6-Bewertung zur neuesten E3-Startspannung passt, kann sie lokal zugeordnet werden, ohne erneut E6 anzufordern. Nicht jede Ladung ist ein Motorstart; eine Ladung durch externes Ladegerät kann einen leeren E6-Abruf auslösen. Keine Hardwareverifikation dieser Änderung.

## Einheitliche Synchronisierung und Ladewechsel (alpha76)

History-Reiter und Menü → Aktualisierung History rufen jetzt dieselbe parameterlose Sync-Aktion auf: Geräteinformationen (E5), Batterieparameter (E8/E9), gesamte History (E7/E3), optional zuletzt verfügbare E6-Startkurve. Der erprobte Ablauf aus dem Menü bleibt erhalten. Keine neue E6-Antwort ist normal und macht einen bereits erfolgreichen History-Abruf nicht zum Fehler. Ein vorhandener lokaler Datensatz bleibt erhalten. Die manuelle Aktion ist in allen History-Modi und bei jedem Ladestatus verfügbar, sobald ein frisches Signal oder eine nutzbare Verbindung vorliegt; laufende Geräteaktionen bleiben gegen Parallelzugriff geschützt. Eine kurze GATT-Advertising-Übergangsphase ist kein Reichweitenfehler.

Die History-Modi bleiben erhalten: „Nie“ deaktiviert die automatische History, nicht die manuelle oder die automatische E6-Abfrage bei Ladebeginn. „Laden erkannt“ und „Immer“ berücksichtigen neue Ladebeginn-/-ende-Ereignisse sofort, zusätzlich zu den bisherigen Intervall-/Speicherschutzregeln. Neue Ladewechsel umgehen die bisherige 60-s-Wiederholsperre, nur Versuche desselben Ereignisses bzw. sonstige automatische Abrufe bleiben begrenzt. Ein anstehender neuer Ladebeginn hat Vorrang vor einem separaten E6-Aufbau, damit zuerst E6 und dann History auf einer Verbindung gelesen werden können. F5 und Advertising merken Ladewechsel geordnet vor. Ein History-Commit bestätigt nur Ereignisse bis zum Zeitpunkt der zugehörigen E7-Anfrage; ein während des Downloads neu beobachteter Ladewechsel bleibt vorgemerkt. Unbekannte Statuswerte lösen keine Ladewechsel aus. Die separate Ladeprüfung nach 30 Sekunden und ihre Einstellung bleiben unverändert. Ein E6-Transportfehler kann während derselben Ladephase weiterhin einen zeitnahen separaten Wiederholversuch rechtfertigen, weil die Detailkurve nur einmal verfügbar sein kann. Keine Hardwareprüfung dieser Version.

## Standardkonfiguration (0.5.8)

Ohne gespeicherte Benutzereinstellung ist **Bei Motorstart** mit aktiviertem
Schutz bei ueber 80 % geschaetzter unbekannter History vorausgewaehlt.
Die taegliche Spannungsmeldung ist ebenfalls standardmaessig aktiviert;
das bestehende Intervall von 9 Stunden bleibt unveraendert. Gespeicherte
Einstellungen haben Vorrang. Die Abruflogik und der Schwellwert bleiben gleich.
