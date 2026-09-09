# Open BM2 - Kanonische technische Referenz

Stand: 2026-09-09, Dokumentversion 3.1.

Diese Kapitel bilden zusammen die kanonische, diff-freundliche Entwicklerdokumentation fuer Open BM2. Sie konsolidieren die frueher getrennten Reverse-Engineering-Dokumente und enthalten Erkenntnisse aus V8-Firmware, V9-HCI-Snoop, BM2-3.8.0-Android-App und reproduzierten V8-Maschinencode-Replays.

Konfidenzsprache: **Bestaetigt**, **Glaube ich**, **Unsicher**, **Weiss ich nicht**.

## Kapitel

1. [Grundlage, Hardware, BLE und AES](00_04.md)
2. [Advertising und F5-Livedaten](05_06.md)
3. [Befehle, Firmware, Crank, History, Batterietyp, SOC und Ladetest](07_13.md)
4. [MEMS, reale Zeitreihe, Original-App, Advertising-first-Architektur und Datenmodell](14_19.md)
5. [OTA, Varianten, offene Felder und naechste Schritte](20_25.md)

## Firmware-Audit 2026-09-09

Der technische Nachweis fuer die wichtigsten Korrekturen ist separat abgelegt:

- [V8-B Firmware-Audit: Serializer, Advertising, F5, History und Aktivitaetslogik](../audits/2026-09-09-v8b/README.md)

Wichtigste Korrekturen gegenueber v3.0:

- Advertising Byte 13 ist die **Bewertung des gespeicherten Starttests**, kein History-Eventtyp.
- Advertising Bytes 11..12 enthalten die **gespeicherte Startspannung**.
- F5 `activityFlag=1` ist **kein sicherer Motorlaufbeweis**; ein V8-Pfad kann das Flag durch hohe gemittelte Spannung auch ohne Bewegung setzen.
- Im geprueften V8-Historywriter ist `K=1` konstant; `YYY=0x111` wird bei Normal-/Stop-Zweigen fest aufgebaut, beim Start steht dort die gespeicherte Startspannung.
- Der V8-F5-Builder uebergibt genau **9 Nutzbytes**; die Semantik der nachfolgenden Bytes 9..15 bleibt bis zur vollstaendigen Sende-/AES-Analyse offen.

## Leitentscheidung fuer Open BM2

Advertising wird zuerst passiv entschluesselt und sofort angezeigt. Eine aktive GATT-Verbindung wird nur bei Bedarf aufgebaut, insbesondere fuer F5-Rohwerte, History-Synchronisation oder Start-/Ladetests.

**Kein einzelnes derzeit bekanntes Advertising- oder F5-Feld darf als sicherer physikalischer Motorlaufstatus behandelt werden.** Motorlaufabhaengige Diagnosen bleiben gesperrt, bis eine unabhaengige Validierung bzw. ausreichend belastbare Mehrsignal-Heuristik dokumentiert ist.

Eine zusammengefuehrte DOCX kann aus dieser Referenz erzeugt werden. Die Markdown-Kapitel im Repository sind die kanonische, diff-freundliche Quelle.
