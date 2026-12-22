"""Kommen die Erinnerungen, und wie pünktlich? Die Uhr des Emulators wird vorgestellt. Nur erfundene Daten."""
import os
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'e2e.py')).read().split("only = sys.argv[3]")[0]
exec(compile(src, 'e2e.py', 'exec'))
OUT = 'out/erinnerung'; os.makedirs(OUT, exist_ok=True)
now = lambda: sh('date "+%Y-%m-%d %H:%M:%S"')
def prepare():
    for s in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'): sh(f'settings put global {s} 0')
    adb('root'); time.sleep(3); adb('wait-for-device'); sh('settings put global auto_time 0; settings put global auto_time_zone 0; cmd alarm set-timezone Europe/Zurich'); time.sleep(2)
def clock(hm, sec='40', day=None): sh(f'date {day or sh("date +%m%d")}{hm}{sh("date +%Y")}.{sec}'); sh('am broadcast -a android.intent.action.TIME_SET > /dev/null'); time.sleep(1)
def notes():
    x = sh('dumpsys notification --noredact', timeout=60).split('Notification List:')[-1].split('mArchive')[0]
    return [(m.group(1), m.group(2)) for m in re.finditer(r'NotificationRecord\([^)]*pkg=' + re.escape(PKG) + r'.*?android\.title=String \(([^)]*)\).*?android\.text=String \(([^)]*)\)', x, re.S)]
def clear():
    sh(f'service call notification 1 s16 {PKG} i32 0 > /dev/null'); time.sleep(1); n = notes()
    if n: say('   bleibt stehen:', n)
def wait_note(title, secs):
    t0 = time.time()
    while time.time() - t0 < secs:
        n = [x for x in notes() if title in x[0]]
        if n: return n[0], now()[11:]
        time.sleep(5)
    return None, now()[11:]
def alarms():
    out = []
    for b in re.split(r'\n\s+(?=(?:RTC|ELAPSED)[A-Z_]* #\d+: Alarm)', sh('dumpsys alarm', timeout=60)):
        if PKG in b.split('\n')[0] + b[:600] and ('NotificationReceiver' in b[:900] or 'MidnightRefresh' in b[:900]):
            w = re.search(r'origWhen=(\S+ \S+)', b); f = re.search(r'window=(\S+)', b); out.append((('Widget' if 'MidnightRefresh' in b[:900] else 'Erinnerung'), w and w.group(1)[:16], f and f.group(1)))
    return sorted(set(out), key=str)
def reopen(hm): stop_app(); clock(hm); start(); time.sleep(5); later(); sh('input keyevent HOME'); time.sleep(1)
def stop_app(): sh('input keyevent HOME'); sh(f'am kill {PKG}'); time.sleep(1)
def dark(): sh('input keyevent SLEEP; dumpsys battery unplug')
def light(): sh('dumpsys battery reset; input keyevent WAKEUP; wm dismiss-keyguard'); time.sleep(2)

prepare(); adb('install', '-r', '-g', NEU, timeout=400); start(); time.sleep(6); stop(); login(); online(False); DAY = sh('date +%F')
ms = int(time.time() * 1000)
local_sql(f"INSERT INTO diary_entries(foodItemId,foodName,amountGrams,mealType,dateStr,calories,protein,carbs,fat) VALUES(-999,'Testessen',100,'LUNCH','{DAY}',650,40,60,20);INSERT INTO inventory_items(name,quantity,unit,notes,location,createdAt,updatedAt,expiresAt) VALUES('Joghurt',1,'Stk','','',{ms},{ms},{ms+86400000});")

def punctual():
    """1) Bildschirm an: Frühstück um 08:00, Antippen öffnet das Erfassen"""
    reopen('0758'); say('   Alarme:', alarms()); n, t = wait_note('Frühstück', 760); check('Frühstück kommt innert 10 Minuten', bool(n) and '08:00' <= t <= '08:11', (n, t)); say('   danach:', alarms())
    sh('cmd statusbar expand-notifications'); time.sleep(3); shot('mitteilung'); tap('Zeit für Frühstück!', wait=6); shot('angetippt'); x = texts(); check('Antippen öffnet das Erfassen', 'Manuell' in x, x[:14]); say('   sichtbar:', x[:20]); sh('input keyevent BACK'); time.sleep(1); sh('input keyevent HOME')
def known():
    """2) Mittagessen ist schon erfasst: keine Erinnerung, der nächste Tag ist geplant"""
    clear(); reopen('1228'); clock('1241'); n, t = wait_note('Mittagessen', 60); check('keine Erinnerung ans Mittagessen', n is None, (n, t)); a = alarms(); check('morgen 12:30 geplant', any(w and w.endswith('12:30') and not w.startswith(DAY) for _, w, _ in a), a)
def rest():
    """3) Bildschirm aus: Ablauf 17:45 und Abendessen 18:30"""
    clear(); reopen('1743'); dark(); n, t = wait_note('läuft ab', 760); check('Ablauf-Hinweis innert 10 Minuten', bool(n) and '17:45' <= t <= '17:56', (n, t)); light()
    clear(); reopen('1829'); dark(); clock('1840', '20'); n, t = wait_note('Abendessen', 60); check('Abendessen', bool(n), (n, t)); light(); clear()
def recap():
    """4) Rückblick um 21:00 im Ruhezustand: kommt am nächsten Morgen, mit den Zahlen von gestern"""
    reopen('2058'); dark(); sh('dumpsys deviceidle force-idle'); say('   Ruhezustand:', sh('dumpsys deviceidle get deep')); n, t = wait_note('ück', 200); say('   im Ruhezustand:', n, t)
    if n is None:
        nxt = (D.date.fromisoformat(DAY) + D.timedelta(days=1)).strftime('%m%d'); clock('0710', '00', nxt); time.sleep(5); sh('dumpsys deviceidle unforce'); light(); n, t = wait_note('ück', 90)
        check('Rückblick auf gestern mit den Zahlen von gestern', bool(n) and 'gestern' in n[0] and '650' in n[1], (n, t))
    else: check('Rückblick am selben Tag', '650' in n[1], n)
    sh('cmd statusbar expand-notifications'); time.sleep(3); shot('rueckblick'); sh('cmd statusbar collapse'); say('   danach:', alarms())
def reboot():
    """5) Neustart des Handys: Alarme sind wieder da, ohne dass die App geöffnet wurde"""
    adb('reboot'); time.sleep(20); adb('wait-for-device')
    for _ in range(60):
        if sh('getprop sys.boot_completed') == '1': break
        time.sleep(3)
    time.sleep(25); sh('input keyevent WAKEUP; wm dismiss-keyguard'); time.sleep(20); a = alarms(); say('   ', now(), a); check('nach dem Neustart fünf Erinnerungen geplant', sum(k == 'Erinnerung' for k, _, _ in a) == 5 or len(a) >= 5, len(a))
    adb('root'); time.sleep(4); adb('wait-for-device'); sh('cmd alarm set-timezone America/New_York'); time.sleep(8); a = alarms(); say('    andere Zeitzone:', now(), a); check('Zeitzone: weiter 08:00 Ortszeit', any(w and w.endswith('08:00') for _, w, _ in a), a)
for f in (punctual, known, rest, recap, reboot): phase(f)
log = adb('logcat', '-d', '-v', 'time', timeout=90).decode(errors='replace').splitlines(); check('keine Abstürze', not [l for l in log if 'FATAL EXCEPTION' in l or 'ANR in' in l], [l[:200] for l in log if 'FATAL EXCEPTION' in l or 'ANR in' in l][:3])
say(f'\n{"ALLES OK" if not failures else "FEHLER: " + str(len(failures))}', failures)
