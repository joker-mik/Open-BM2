from pathlib import Path

path = Path('app/src/main/java/de/batterymonitor/app/DeviceSettingsScreens.kt')
text = path.read_text(encoding='utf-8')
old = 'import androidx.compose.foundation.layout.weight\n'
if old not in text:
    raise SystemExit('Explicit Compose weight import not found')
path.write_text(text.replace(old, '', 1), encoding='utf-8')
print('Removed invalid explicit Row/Column weight import.')
