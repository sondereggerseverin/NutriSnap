"""Zufallstest: tausende zufällige Berührungen, danach müssen Handy und Cloud gleich sein. Nur erfundene Daten."""
import os
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'e2e.py')).read().split("only = sys.argv[3]")[0]
exec(compile(src, 'e2e.py', 'exec'))
OUT = 'out/affe'; os.makedirs(OUT, exist_ok=True); ALT = NEU
phase(setup)
def blocks(log):
    """Jede Absturzmeldung mit den ersten Zeilen ihres Stapels"""
    out = []; cur = None
    for l in log:
        if 'FATAL EXCEPTION' in l or 'ANR in' in l: cur = [l]; out.append(cur)
        elif cur is not None and ('AndroidRuntime' in l or 'ActivityManager' in l) and len(cur) < 30: cur.append(l)
    return out
seen = set(); stats()
def deep(*way):
    """Klickt sich zu einem Unterbildschirm durch."""
    for w in way:
        if isinstance(w, int): tab(w); sh('input swipe 540 600 540 2000 200'); time.sleep(1.5)
        else: seek(w, 5); tap(w, wait=2.5)
WAYS = [(1,), (2, 'Testrezept 744'), (2, 'Inventar'), (2, 'Gefrierer'), (2, 'KI-Koch'), (4, 'Auswertung'), (4, 'Profil & Ziele'), (4, 'Darstellung'), (4, 'Daten & Sicherheit', 'Lebensmittel'), (4, 'Daten & Sicherheit', 'Vorlagen'), (4, 'Daten & Sicherheit', 'Supplements'),
        (4, 'Daten & Sicherheit', 'Zutaten-Standards (Barcode)'), (4, 'Daten & Sicherheit', 'Backup & Export'), (0, 'Was koche ich?'), (3,), (1, 'Eintrag hinzufügen'), (4, 'KI & Import'), (4, 'Erinnerungen'), (4, 'Einkauf')]
for n, way in enumerate(WAYS):
    stop(); login(); adb('logcat', '-c'); start(); time.sleep(7); later()
    try: deep(*way)
    except Exception as e: say('   Weg nicht gefunden', way, repr(e)[:100])
    shot(f'{n:02d}a'); offline_part = n % 5 == 3
    if offline_part: online(False)
    r = sh(f'monkey -p {PKG} -s {100 + n} --pct-syskeys 0 --pct-appswitch 1 --pct-anyevent 0 --pct-majornav 2 --throttle 40 --ignore-crashes --ignore-timeouts --ignore-security-exceptions -v 2500 2>&1 | tail -3', timeout=900)
    log = adb('logcat', '-d', '-v', 'brief', timeout=120).decode(errors='replace').splitlines(); b = [x for x in blocks(log) if any(PKG in l for l in x[:4])]; shot(f'{n:02d}b')
    say(f'{n} {way}{" (ohne Netz)" if offline_part else ""}: {len(b)} Abstürze ·', r.splitlines()[-1][:60] if r else '')
    for x in b:
        key = re.sub(r'[\d@]+', '#', ' '.join(re.sub(r'^\S+\([ \d]+\): ?', '', l) for l in x[2:5]))[:200]
        if key in seen: continue
        seen.add(key); say('\n'.join('      ' + l[:220] for l in x[:26]))
    sh('settings put system user_rotation 0; cmd statusbar collapse'); sh('input keyevent HOME')
    if offline_part: online(True)
failures.extend(['Abstürze'] if seen else [])
for i in range(6):
    stop(); login(); force_full(); start(); time.sleep(5); later(); settle(3, quiet=12, timeout=300); w = q('SELECT entity,operation,attempts,lastError FROM sync_queue LIMIT 5')
    if not w: break
    say('   wartet noch:', w.replace('\n', ' · ')[:300]); time.sleep(65)
traffic('gesamt'); compare('Nach dem Zufallstest')
say(f'\n{"ALLES OK" if not failures else "FEHLER"}', failures)
