"""Kommen die Erinnerungen, und wie pünktlich? Die Uhr des Emulators wird vorgestellt. Nur erfundene Daten."""
import os
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'e2e.py')).read().split("only = sys.argv[3]")[0]
exec(compile(src, 'e2e.py', 'exec'))
OUT = 'out/erinnerung'; os.makedirs(OUT, exist_ok=True)
for s in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'): sh(f'settings put global {s} 0')
adb('root'); time.sleep(3); adb('wait-for-device'); sh('settings put global auto_time 0; settings put global auto_time_zone 0; cmd alarm set-timezone Europe/Zurich'); time.sleep(2)
adb('install', '-r', '-g', NEU, timeout=400); start(); time.sleep(6); stop(); login(); online(False)
now = lambda: sh('date "+%Y-%m-%d %H:%M:%S"')
def clock(hm): sh(f'date {sh("date +%m%d")}{hm}{sh("date +%Y")}.40'); sh('am broadcast -a android.intent.action.TIME_SET > /dev/null')
def notes():
    x = sh('dumpsys notification --noredact', timeout=60); return [(m.group(1), m.group(2)) for m in re.finditer(r'NotificationRecord\([^)]*pkg=' + re.escape(PKG) + r'.*?android\.title=String \(([^)]*)\).*?android\.text=String \(([^)]*)\)', x, re.S)]
local_sql(f"INSERT INTO diary_entries(foodItemId,foodName,amountGrams,mealType,dateStr,calories,protein,carbs,fat) VALUES(-999,'Testessen',100,'LUNCH','{sh('date +%F')}',650,40,60,20);INSERT INTO inventory_items(name,quantity,unit,notes,location,createdAt,updatedAt,expiresAt) VALUES('Joghurt',1,'Stk','','',{int(time.time()*1000)},{int(time.time()*1000)},{int(time.time()*1000)+86400000});" )
say('Vorrat:', q('SELECT name, expiresAt FROM inventory_items') or 'Tabelle anders aufgebaut'); start(); time.sleep(6); later(); say('Zeit:', now()); sh('input keyevent HOME')
say('Alarme:', [l.strip()[:200] for l in sh('dumpsys alarm').splitlines() if PKG in l and 'NotificationReceiver' in l][:8]); say('Fenster:', re.findall(r'window=\S+', '\n'.join(sh('dumpsys alarm').split(PKG)[1:6]))[:8])
for idle in (False, True):
    for hm, what in (('0758', 'Frühstück 08:00'), ('1228', 'Mittagessen 12:30, ist aber schon erfasst'), ('1743', 'Ablauf 17:45'), ('1828', 'Abendessen 18:30'), ('2058', 'Rückblick 21:00')):
        sh('cmd notification cancel-all 2>/dev/null; service call notification 1 > /dev/null'); before = notes(); clock(hm); start(); time.sleep(3); sh('input keyevent HOME')
        if idle: sh('input keyevent SLEEP; dumpsys battery unplug; dumpsys deviceidle force-idle')
        got = None
        for i in range(30):
            time.sleep(10); n = [x for x in notes() if x not in before]
            if n: got = n; break
        say(f'   {"Ruhezustand" if idle else "Bildschirm an"} · {what}:', got, 'um', now()[11:])
        if idle: sh('dumpsys deviceidle unforce; dumpsys battery reset; input keyevent WAKEUP; wm dismiss-keyguard')
sh('cmd statusbar expand-notifications'); time.sleep(2); shot('mitteilungen')
log = adb('logcat', '-d', '-v', 'time', timeout=90).decode(errors='replace').splitlines(); say('Abstürze:', [l[:200] for l in log if 'FATAL EXCEPTION' in l or 'ANR in' in l][:3])
