"""Lebensmittelsuche mit dem mitgelieferten Katalog, mit und ohne Netz. Nur erfundene Kontodaten."""
import os
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'e2e.py')).read().split("only = sys.argv[3]")[0]
exec(compile(src, 'e2e.py', 'exec'))
OUT = 'out/suche'; os.makedirs(OUT, exist_ok=True)
for host in ('de', 'world'):
    for w in ('hafer', 'milch'):
        p = {'de': '&countries=Germany,Switzerland,Austria', 'world': ''}[host]
        u = f'https://{host}.openfoodfacts.org/cgi/search.pl?search_terms={w}&search_simple=1&action=process&json=1&page_size=25&sort_by=unique_scans_n{p}&fields=product_name,brands,nutriments,code,unique_scans_n'
        r = run('curl', '-s', '-A', 'NutriSnap/1.0 (Android)', '-m', '30', '-o', 'off.json', '-w', '%{http_code} %{time_total} s %{size_download} B', u).decode(); k = open('off.json', errors='replace').read() if os.path.exists('off.json') else ''
        try: k = f"{len(json.loads(k)['products'])} Produkte, erstes: {json.loads(k)['products'][0].get('product_name')}"
        except Exception as e: k = 'keine JSON-Antwort: ' + re.sub(r'\s+', ' ', k)[:120]
        say(f'OFF {host} «{w}»:', r, k); time.sleep(7)
r = run('curl', '-s', '-A', 'NutriSnap/1.0 (Android)', '-m', '30', '-o', 'off.json', '-w', '%{http_code} %{time_total} s', 'https://world.openfoodfacts.org/api/v2/product/7610200337450?fields=product_name,brands,code').decode(); say('OFF Barcode:', r, open('off.json', errors='replace').read()[:160])
for s in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'): sh(f'settings put global {s} 0')
adb('root'); time.sleep(3); adb('wait-for-device')
for i in sh('ime list -s').split(): sh(f'ime disable {i}')
adb('install', '-r', '-g', NEU, timeout=400); t0 = time.time(); start(); time.sleep(6); stop(); login(); start(); time.sleep(5); later()
last = -1
while time.time() - t0 < 1200:
    n = int(q('SELECT count(*) FROM food_items') or 0)
    if n == last and 'imported_version' in sh(f'cat /data/data/{PKG}/shared_prefs/off_catalog.xml'): break
    last = n; time.sleep(10)
say(f'Katalog: {n} Produkte nach {time.time()-t0:.0f} s, Datenbank', sh(f'du -sh {DB}').split()[0])
WORDS = ['hafer', 'milch', 'joghurt%snature', 'rivella', 'kalbsplaetzli', 'zweifel%schips', 'banane', 'poulet']
def search(tag):
    for i, w in enumerate(WORDS):
        stop(); start(); time.sleep(4); later(); tab(1); tap('Eintrag hinzufügen'); tap('Suchen…'); adb('logcat', '-c'); sh(f'input text {w}'); t = time.time(); time.sleep(0.9); shot(f'{tag}_{i}_{w[:7].replace("%", "")}_1s'); time.sleep(5); shot(f'{tag}_{i}_{w[:7].replace("%", "")}_6s'); x = texts(); k = x.index('Foto / Etikett') + 1 if 'Foto / Etikett' in x else 0
        say(f'   {tag} «{w.replace("%s", " ")}»:', ' · '.join(x[k:k + 12])[:260]); l = [z for z in adb('logcat', '-d', '-v', 'brief').decode(errors='replace').splitlines() if 'OpenFoodFacts' in z and ('fehlgeschlagen' in z or 'HTTP' in z)]
        if l: say('      ', l[0][:200])
search('mit Netz'); online(False); search('ohne Netz'); online(True)
stop(); start(); time.sleep(4); later(); tab(1); tap('Eintrag hinzufügen'); tap('Suchen…'); sh('input text milch'); time.sleep(6); x = ui(); b = next((b for t, b in x if 'kcal' in t and b[1] > 900), None); say('   erster Treffer:', b)
if b: sh(f'input tap 400 {(b[1]+b[3])//2}'); time.sleep(2.5); shot('auswahl'); say('   Auswahl:', texts()[:40])
log = adb('logcat', '-d', '-v', 'time', timeout=90).decode(errors='replace').splitlines(); say('Abstürze:', [l[:200] for l in log if 'FATAL EXCEPTION' in l or 'ANR in' in l][:3])
