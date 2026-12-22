"""Export, Teilen, PDF-Bericht, Sicherung speichern und auf leerem Handy wiederherstellen. Nur erfundene Daten."""
import os, csv, io, hashlib
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'e2e.py')).read().split("only = sys.argv[3]")[0]
exec(compile(src, 'e2e.py', 'exec'))
OUT = 'out/sicherung'; os.makedirs(OUT, exist_ok=True)
CARDS = {'Ernährungstagebuch (CSV)': 'nutrisnap_tagebuch.csv', 'Ernährungstagebuch (JSON)': 'nutrisnap_tagebuch.json', 'Gewichtsverlauf': 'nutrisnap_gewicht.csv', 'Inventar (CSV)': 'nutrisnap_inventar.csv', 'Vollbackup (JSON)': 'nutrisnap_backup.json'}
top = lambda: (re.findall(r'topResumedActivity=.*? (\S+/\S+)', sh('dumpsys activity activities')) or ['?'])[0]
def crashes(): return [l[:220] for l in adb('logcat', '-d', '-v', 'time', timeout=90).decode(errors='replace').splitlines() if re.search(r'FATAL EXCEPTION|ANR in|TransactionTooLarge', l)]
def below(card, label):
    """Knopf, der zur Karte gehört: der erste unterhalb ihres Titels."""
    for _ in range(8):
        u = ui(); t = next((b for x, b in u if x == card), None)
        b = next((b for x, b in u if x == label and t and b[1] > t[1]), None)
        if b and b[3] < 2150: return b
        sh('input swipe 540 1500 540 1000 300'); time.sleep(1)
    return None
def press(b): sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}')
def open_export():
    stop(); start(); time.sleep(6); later(); tab(4); sh('input swipe 540 700 540 1800 200'); time.sleep(1); seek('Daten & Sicherheit'); tap('Daten & Sicherheit'); seek('Backup & Export'); tap('Backup & Export', wait=3)
def wait_top(want, secs=60):
    t0 = time.time()
    while time.time() - t0 < secs:
        x = top()
        if re.search(want, x): return round(time.time() - t0, 1), x
        time.sleep(0.4)
    return None, top()

def share(version, prefix):
    open_export(); shot(prefix + 'export')
    for card in CARDS:
        adb('logcat', '-c'); b = below(card, 'Teilen')
        if not b: check(f'{version}: Karte {card}', False, texts()[:12]); continue
        press(b); t, x = wait_top('hooser|esolver', 45); c = crashes(); ok = t is not None and not c
        say(f'   {"ok    " if ok else "GEHT NICHT"} {version}: Teilen {card}:', f'{t} s' if t is not None else x, c[:2], '' if ok else [i for i in texts() if 'fehl' in i])
        if ok: time.sleep(1.5); shot(prefix + 'teilen_' + CARDS[card].replace('.', '_')); sh('input keyevent BACK'); time.sleep(1.5)
        if PKG not in top(): open_export()
        if prefix == 'neu_' and not ok: failures.append('Teilen ' + card)
    for label in ('Wochenreport', 'Monatsbericht'):
        adb('logcat', '-c'); seek(label, 10); tap(label, wait=0.2); t, x = wait_top('hooser|esolver', 45); c = crashes(); msg = [i for i in texts() if 'fehl' in i]
        say(f'   {"ok    " if t is not None and not c else "GEHT NICHT"} {version}: {label}:', f'{t} s' if t is not None else x, c[:2], msg)
        if t is not None: shot(prefix + label); sh('input keyevent BACK'); time.sleep(1.5)
        elif prefix == 'neu_': failures.append(label)
        if PKG not in top(): open_export()
    say('   Dateien:', sh(f'ls -la /data/data/{PKG}/cache/exports /sdcard/Android/data/{PKG}/files 2>/dev/null').replace('\n', ' | ')[-900:])

def save(version, prefix, cards):
    sh('rm -f /sdcard/Download/*'); open_export()
    for card in cards:
        b = below(card, 'Speichern'); press(b); t, x = wait_top('documentsui', 45); time.sleep(2.5); shot(prefix + 'speichern_' + CARDS[card].replace('.', '_'))
        if t is None: say('   keine Dateiauswahl', x); failures.append('Speichern ' + card); continue
        if not (tap('SAVE') if find('SAVE') else tap('Save')): sh('input keyevent BACK'); failures.append('Speichern ' + card); continue
        t0 = time.time(); done = False
        while time.time() - t0 < 60 and not done: done = any('Datei gespeichert' in i for i in texts())
        say(f'   {version}: gespeichert {card}:', done, f'{time.time()-t0:.0f} s')
        if not done: failures.append('Speichern ' + card)
    say(f'   {version}: Ordner Download:', sh('ls -la /sdcard/Download').replace('\n', ' | '))

def before():
    """1) Bisherige App: Teilen, Berichte, Dateinamen"""
    share('bisher', 'alt_'); save('bisher', 'alt_', ['Vollbackup (JSON)', 'Gewichtsverlauf']); failures.clear()

def after():
    """2) Neue App"""
    r = adb('install', '-r', '-g', NEU, timeout=400).decode().strip(); say('   Installation:', r[-60:])
    if 'Success' not in r: say('FEHLER: nicht installiert, Abbruch'); sys.exit(0)
    share('neu', 'neu_'); save('neu', 'neu_', list(CARDS))
    names = sh('ls /sdcard/Download').split(); check('Dateinamen richtig', sorted(names) == sorted(CARDS.values()), names)
    sh(f'mkdir -p /sdcard/Download; cp /data/data/{PKG}/cache/exports/*.pdf /sdcard/')
    for f in names: adb('pull', f'/sdcard/Download/{f}', f)
    for f in sh('ls /sdcard/*.pdf').split('\n'): adb('pull', f.strip(), OUT + '/'); sh(f'rm "{f.strip()}"')
    n = int(q('SELECT count(*) FROM diary_entries')); s = float(q('SELECT sum(calories) FROM diary_entries'))
    try:
        b = json.load(open('nutrisnap_backup.json')); check('Vollbackup vollständig', len(b['diary']) == n and abs(sum(e['calories'] for e in b['diary']) - s) < 5 and len(b['recipes']) == 745 and len(b['weights']) == 60, (len(b['diary']), len(b['recipes']), len(b['weights']), n, round(s)))
        d = json.load(open('nutrisnap_tagebuch.json')); check('Tagebuch JSON gültig', len(d['entries']) == n and {e['name'] for e in d['entries']} == {e['name'] for e in b['diary']}, (len(d['entries']), n))
        c = list(csv.DictReader(io.StringIO(open('nutrisnap_tagebuch.csv', encoding='utf-8').read()))); check('Tagebuch CSV gültig', len(c) == n and {e['Lebensmittel'] for e in c} == {e['name'] for e in b['diary']}, (len(c), n))
    except Exception as e: check('Dateien lesbar', False, repr(e)[:200])
    # zweites Mal in dieselbe Datei, diesmal kürzer: kein alter Rest
    keep.update(n=n, s=s)

def restore():
    """3) Leeres Handy ohne Netz: Sicherung einlesen, zweites Mal bringt nichts doppelt"""
    stop(); sh(f'pm clear {PKG}'); sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS'); start(); time.sleep(8); stop(); login(); online(False); start(); time.sleep(8); later(); say('   vorher:', q('SELECT count(*) FROM diary_entries'), 'Einträge')
    for i in range(2):
        open_export(); seek('Datei wählen', 10); tap('Datei wählen', wait=4); shot(f'wahl{i}')
        if not find('nutrisnap_backup.json'):
            tap('Show roots') or tap('Wurzelverzeichnisse anzeigen'); time.sleep(1); tap('Downloads'); time.sleep(2)
        t0 = time.time(); tap('nutrisnap_backup.json', wait=0.5); msg = None
        while time.time() - t0 < 180 and not msg: msg = next((x for x in texts() if x.startswith('Import')), None)
        say(f'   Import {i+1}: nach {time.time()-t0:.0f} s ·', msg); shot(f'import{i}')
        n, s = int(q('SELECT count(*) FROM diary_entries')), float(q('SELECT coalesce(sum(calories),0) FROM diary_entries')); check('Tagebuch wiederhergestellt', n == keep['n'] and abs(s - keep['s']) < 5, (n, keep['n'], round(s), round(keep['s'])))
        check('Rezepte, Gewicht, Profil', (q('SELECT count(*) FROM recipes'), q('SELECT count(*) FROM weight_entries'), q('SELECT weightKg FROM user_profile')) == ('745', '60', '80.0'), (q('SELECT count(*) FROM recipes'), q('SELECT count(*) FROM weight_entries'), q('SELECT weightKg FROM user_profile')))
        if msg is None: break
    check('Mengen in Gramm, Reihenfolge, Rezeptbezug, Korrekturen erhalten', details() == keep['x'], (details(), keep['x']))

def merge():
    """4) Danach wieder mit dem Netz verbunden: Cloud und Handy haben dasselbe, nichts doppelt"""
    stats(); online(True); time.sleep(3); start(); say('   ruhig nach', settle(5, quiet=12, timeout=500), 's'); traffic('nach dem Einlesen'); compare('Eingelesen und verbunden', keep['n'])

def details(): return [q('SELECT count(*), round(sum(%s)) FROM diary_entries WHERE %s' % x) for x in (('recipeGrams', 'recipeGrams IS NOT NULL'), ('sortOrder', 'sortOrder<>0'), ('matchedRecipeId', 'matchedRecipeId IS NOT NULL'), ('originalCalories', 'isGloballyOverridden=1'), ('snapshotCaloriesPer100g', 'snapshotSource IS NOT NULL'))]
keep = {}
phase(setup); stop()
local_sql("UPDATE diary_entries SET recipeGrams=180 WHERE id%50=0; UPDATE diary_entries SET isGloballyOverridden=1, originalCalories=calories+10 WHERE id%70=0; UPDATE diary_entries SET snapshotSource='OFF', snapshotCaloriesPer100g=250 WHERE id%30=0;"); pg('UPDATE diary_entries SET recipe_grams=180 WHERE local_id%50=0')
start(); time.sleep(8); later(); say('   ruhig nach', settle(5), 's'); stats(); keep['x'] = details(); say('   Angaben:', keep['x'])
only = sys.argv[3].split(',') if len(sys.argv) > 3 else None
for f in (before, after, restore, merge):
    if not only or f.__name__ in only: phase(f)
say('Abstürze am Schluss:', [l for l in crashes() if 'FATAL' in l or 'ANR' in l][:3]); say(f'\n{"ALLES OK" if not failures else "FEHLER: " + str(len(failures))}', failures)
