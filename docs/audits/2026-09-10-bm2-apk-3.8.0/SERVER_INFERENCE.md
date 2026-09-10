# Schlussfolgerung aus `bm2ch852` + `vm=1`

Stand: 2026-09-10

## Beobachtung

Die Original-App BM2 3.8.0 wählt bei dem untersuchten Gerät aufgrund des erkannten alternativen OTA-GATT-Dienstes `0000fee0-0000-1000-8000-00805f9b34fb` den Produkttyp `ptype=bm2ch852`.

Die aus Logcat rekonstruierte OEM-Anfrage an `queryFirmUpgrade` enthält für dieses Gerät u. a. `ptype=bm2ch852`, die Geräte-MAC, `typeCode=c4dd4cd7dc0db51e`, `localZone=2` und die lokale Firmwareversion `vm`.

Bei einer manuellen Wiederholung mit derselben Geräteidentität und denselben relevanten Parametern, aber absichtlich extrem alter Versionsangabe `vm=1`, antwortet der Server weiterhin mit:

```text
msgcode=NotUpgradeVersion
data=null
```

Dagegen liefert dieselbe Servermethode bei manuell geändertem `ptype=batterymonitor2` einen V8-Datensatz samt Download-URL.

## Interpretation

**Bestätigt:** Für die getestete Geräte-/Produkttypkombination liefert `queryFirmUpgrade` aktuell keinen aktiven Firmwaredatensatz für `bm2ch852`, selbst wenn die gemeldete lokale Version auf `vm=1` abgesenkt wird.

**Glaube ich:** Die naheliegendste Erklärung ist, dass V9 für diese Gerätefamilie nicht als reguläres OTA-Upgrade über den von der App verwendeten `queryFirmUpgrade`-Katalog veröffentlicht ist. Das passt zu der Hypothese, dass V9 eine ab Werk installierte Firmware für eine andere Hardware-/Bootloaderplattform ist.

Die Aussage „es gibt keinen Serverpfad“ wäre jedoch zu stark. Die APK enthält einen vollständigen alternativen OTA-Pfad für `bm2ch852`, einschließlich Download einer vom Server gelieferten URL und HEX-Parser/Flashroutine. Sicher belegt ist daher nur: **Der beobachtete `queryFirmUpgrade`-Endpunkt exponiert für diese Kombination keinen aktiven Upgrade-Datensatz.**

## Warum `vm=1` ein starkes Indiz ist

Wenn der Backendkatalog für `bm2ch852` einen normal veröffentlichten V9-Datensatz enthielte und die Versionsauswahl ausschließlich oder überwiegend nach `vm` funktionierte, wäre bei `vm=1` ein Upgrade auf eine höhere Version zu erwarten. Dass trotzdem `NotUpgradeVersion` kommt, macht die Erklärung „V9 liegt einfach als normales Upgrade im gleichen Katalog, aber unser Gerät ist schon auf 9“ sehr unwahrscheinlich.

Nicht vollständig ausgeschlossen sind serverseitige Regeln, die aus dem Clientcode nicht sichtbar sind, z. B.:

- MAC-/Seriennummern-Whitelist oder Hardware-Revision,
- nicht mehr aktiver bzw. zurückgezogener OTA-Datensatz,
- regionale oder zeitliche Freigabe,
- zusätzlicher serverseitiger Gerätestatus,
- separater Hersteller-/Produktionsprozess,
- historische Firmwaredatei im Storage ohne Eintrag im aktuellen Upgradekatalog.

Für keine dieser Alternativen gibt es derzeit einen direkten Beleg.

## Konsequenz für die V8/V9-Hypothese

Die bisherigen Befunde sind gut mit folgendem Modell vereinbar:

```text
klassische BM2-Hardware
  OTA-Service FFC0
  -> ptype=batterymonitor2
  -> klassischer BIN-Updater
  -> öffentlich/aktiv angebotene V8

alternative BM2-Hardware
  OTA-Service FEE0
  -> ptype=bm2ch852
  -> alternativer HEX-Updater
  -> V9 ab Werk
  -> aktuell kein über queryFirmUpgrade exponiertes OTA-Upgrade
```

**Glaube ich:** V8 und V9 können dabei sehr ähnliche oder sogar weitgehend gleiche Anwendungsfunktionen implementieren, aber für unterschiedliche Hardware-/Bootloaderplattformen gebaut worden sein. Die unterschiedlichen OTA-Dienste und Dateiformate sprechen für eine Plattformtrennung, nicht automatisch für große funktionale Unterschiede im eigentlichen BM2-Messverhalten.

**Nicht bewiesen:** gleicher Quellstand, identische Algorithmen, identisches Builddatum oder gleichzeitige Veröffentlichung von V8 und V9.

## Nächster sinnvoller Beweis

Ein authentisches zweites Gerät derselben `bm2ch852`-Familie mit einer Firmware kleiner als V9 wäre der stärkste praktische Test: Wenn auch dieses Gerät mit dem OEM-Request keinen V9-Datensatz erhält, wäre die Factory-only-/kein-aktiver-OTA-Katalog-Hypothese nochmals deutlich gestärkt. Alternativ wäre ein historischer Netzwerk-Trace aus der Zeit einer tatsächlichen `bm2ch852`-Aktualisierung ausreichend.
