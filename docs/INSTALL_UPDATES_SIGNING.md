# Battery Monitor: Updates ohne Deinstallation

## Ziel

Alle zur Installation verteilten Battery-Monitor-APKs müssen mit demselben,
dauerhaft gesicherten privaten Schlüssel signiert werden. `applicationId`
bleibt `de.batterymonitor.app` und `versionCode` muss bei jeder neuen
verteilten Version steigen. Dann akzeptiert Android eine neue APK gewöhnlich
als Update, und die lokalen App-Daten bleiben erhalten.

**Wichtig zur bestehenden Installation:** Das funktioniert sofort nur, wenn
der private Signaturschlüssel zur *bereits installierten* App noch vorhanden
ist. Ein Zertifikat oder eine APK allein enthält nicht den privaten Schlüssel.
Die bisherigen GitHub-Actions-Debug-APKs wurden auf neuen Runnern mit
wechselnden Debug-Schlüsseln signiert. Ist der zu einer bestehenden
Installation gehörende Schlüssel nicht mehr verfügbar, kann dieselbe
Paketkennung nicht mit einem anderen Schlüssel darüber installiert werden.
Dann ist beim Wechsel auf den neuen dauerhaft gesicherten Schlüssel einmalig
eine Neuinstallation erforderlich. Vorher vorhandene Messwerte exportieren.
CSV-Export ist nicht gleichbedeutend mit einer vollständigen Rücksicherung
der lokalen App-Datenbank; eine solche Wiederherstellung ist nicht zugesichert.

## Signaturschlüssel erzeugen und sicher behalten

Nur auf einem vertrauenswürdigen lokalen Rechner arbeiten. Einen Schlüssel
*einmal* erzeugen und dauerhaft sichern, nicht bei jedem Build neu erstellen.
Voraussetzung: JDK mit `keytool`.

```sh
keytool -genkeypair -keystore batterymonitor.p12 -storetype PKCS12 -alias batterymonitor -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Battery Monitor"
```

Ein langes, einzigartiges Passwort wählen und sicher aufbewahren. Den
`batterymonitor.p12`-Schlüssel außerhalb des Repositorys und zusätzlich
verschlüsselt an einem zweiten, sicheren Ort sichern. Keystore und Passwort
niemals committen, in Issues posten oder hier in den Chat hochladen.

Fingerprint des Zertifikats bestimmen:

```sh
keytool -list -v -keystore batterymonitor.p12 -storetype PKCS12 -alias batterymonitor
```

Den Wert `SHA256` aus dem Abschnitt *Certificate fingerprints* notieren,
ohne Doppelpunkte; Ergebnis muss 64 Hex-Zeichen lang sein.

## GitHub Actions einmalig einrichten

Repository **Settings → Secrets and variables → Actions** öffnen.
Folgende Werte anlegen:

| Bereich | Name | Inhalt |
|---|---|---|
| Repository secret | `BATTERYMONITOR_SIGNING_KEYSTORE_B64` | Base64-Inhalt der **gesamten Binärdatei** `batterymonitor.p12` (ohne Zeilenumbrüche) |
| Repository secret | `BATTERYMONITOR_SIGNING_PASSWORD` | Passwort der PKCS12-Datei (gleiches Passwort für Schlüssel) |
| Repository variable | `BATTERYMONITOR_SIGNING_CERT_SHA256` | 64-stelliger SHA-256-Fingerprint des Zertifikats ohne Doppelpunkte |

Base64 erzeugen (Windows PowerShell, direkt in die Zwischenablage):

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path .\batterymonitor.p12))) | Set-Clipboard
```

Base64 erzeugen (Linux):

```sh
base64 -w 0 batterymonitor.p12
```

macOS:

```sh
base64 < batterymonitor.p12 | tr -d '\n'
```

Die Ausgabe ausschließlich in das GitHub-Secret-Feld einfügen. Nicht in
GitHub Actions-Logs oder Chat kopieren.

Der Workflow `.github/workflows/signed-apk.yml` läuft nur für
`main` (Push oder manueller Start auf `main`), niemals für ungetestete
Pull-Request-Zweige. Ohne alle drei Eingaben schlägt er *sichtbar fehl*,
statt eine irreführend „aktualisierbare“ APK mit wechselndem Schlüssel zu
erzeugen.

Er baut eine **Release-APK** ohne integriertes Debug-Signing, richtet sie
mit `zipalign` aus, signiert sie mit `apksigner` und verifiziert sowohl
APK-Signatur als auch den erwarteten Zertifikat-Fingerprint. Erst danach
lädt er das Artifact `BatteryMonitor-stable-update` hoch.
Der bisherige CI-Debug-Build bleibt für Tests bestehen. Für Geräteinstallationen
künftig **nur** `BatteryMonitor-stable-update` verwenden, nicht
`BatteryMonitor-debug`.

## Falls der alte Signaturschlüssel noch vorhanden ist

Wenn die installierte APK mit einer lokal erzeugten `debug.keystore` oder
einem anderen verfügbaren Keystore signiert wurde, ist womöglich sogar die
**erste** Deinstallation vermeidbar. Prüfen, ob das Zertifikat exakt der
bestehenden installierten APK entspricht; nur gleicher Name oder gleicher
Schlüsselalias genügt nicht.

Zum Überführen eines vorhandenen Debug-Schlüssels in das benötigte
PKCS12-Format (sofern man den alten privaten Schlüssel besitzt):

```sh
keytool -importkeystore -srckeystore debug.keystore -srcalias androiddebugkey -destkeystore batterymonitor.p12 -deststoretype PKCS12 -destalias batterymonitor
```

Die Befehlszeile fragt vorhandenes und neues Passwort interaktiv ab.
Danach den **Zertifikat-Fingerprint** vergleichen. Die Überführung ändert
den privaten Schlüssel und das zugehörige Zertifikat nicht; die bisherige
Debug-Identität wird dann allerdings zur dauerhaften Release-Identität.
Nur verwenden, wenn die alte Signatur zweifelsfrei zur installierten
App gehört. Vorzugsweise langfristig einen sicher generierten dedizierten
Schlüssel verwenden; ein Wechsel zwischen unterschiedlichen Zertifikaten
würde jedoch wieder einen Migrationsschritt benötigen.

## Installation und Verifikation

1. Die bereits installierte Version und aktuelle Daten sichern.
2. Nach Einrichtung und Merge des Workflows: die APK aus dem erfolgreichen
   Artifact `BatteryMonitor-stable-update` installieren.
3. Nachfolgende Versionen ausschließlich aus demselben Signierungsworkflow
   installieren. Jede muss eine höhere `versionCode` tragen.
4. Prüfen, ob vorhandene History, gespeicherte Startkurven und
   Batterieeinstellungen weiter verfügbar sind.

Zur Prüfung der Signatur einer APK:

```sh
apksigner verify --verbose --print-certs BatteryMonitor-update.apk
```

Der gemeldete SHA-256-Zertifikat-Fingerprint muss bei allen ausgelieferten
Update-APKs identisch sein und zur erstmalig mit dieser Identität
installierten APK passen.

Stand: 22. Oktober 2026. Dieser Workflow ersetzt keine Endgeräteprüfung.
