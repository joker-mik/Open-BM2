# OEM-History-Sync der BM2-App 3.8.0

Stand: 2026-09-12

Untersuchte APK: `BM2_3.8.0_APKPure.apk`, SHA-256 `7fcdf2a2e2416f3f0655c8c704f97e1b2e37c6d8951a5bf84c82c93da1bbc94d`.

**Bestaetigt aus der APK:** Die OEM-App baut nach dem Scan GATT mit `autoConnect=false` auf und haelt eine erfolgreiche Verbindung im normalen Betrieb offen. Ein fester Disconnect-Timer fuer eine funktionierende Verbindung wurde nicht gefunden. F5-Livedaten laufen ueber die bestehende Verbindung.

**Bestaetigt:** History wird ueber `E7 01` und anschliessend `E3` synchronisiert. Ein neuer History-Sync wird bei Verbindung/Initialisierung, beim F5-Statuswechsel von 4 auf einen anderen Status sowie beim Oeffnen der History-Ansicht ausgeloest. Ein eigenstaendiger periodischer History-Timer wurde in den untersuchten direkten E7-Aufrufpfaden nicht gefunden.

**Bestaetigt:** Die OEM-App speichert History lokal und synchronisiert inkrementell. Nach einem abgeschlossenen History-Abgleich folgt im untersuchten Pfad ein E6-Abruf des gespeicherten Startvorgangs.

**Bestaetigt durch die originale BM2-Bedienungsanleitung:** Das Geraet kann Historydaten bis zu 35 Tage speichern. Beim bestaetigten 2-Minuten-Raster entspricht das rechnerisch 720 Samples pro Tag bzw. 25.200 Samples in 35 Tagen. Bei 4 Byte pro Sample sind das rund 100.800 Byte reine History-Nutzdaten.

**Bestaetigt aus unseren eigenen Transfers:** Ein realer 720-Sample-Dump entspricht 24 Stunden und bestaetigt Format und Raster. Er war kein Vollpuffer-Ueberlauftest.

**Weiss ich nicht:** Der exakte Wrap-Punkt des untersuchten V9. Ein kontrollierter Vollpuffer-/Ueberlauftest bis zur exakten Grenze liegt nicht vor.

Die kanonischen Details stehen in `docs/BM2_REFERENCE/07_13.md`, Abschnitt 10.6 ff.
