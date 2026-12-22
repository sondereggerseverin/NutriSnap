"""Startet die APK im Emulator, geht durch die Hauptbildschirme und sucht Abstürze."""
import datetime, json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

APK, NAME = sys.argv[1:3]; ONLY = len(sys.argv) > 3
PKG = 'ch.nutrisnap.app'; OUT = f'out/{NAME}'; os.makedirs(OUT, exist_ok=True)
report = []

def run(*a, timeout=120, binary=False):
    try:
        r = subprocess.run(a, capture_output=True, timeout=timeout)
        return r.stdout if binary else (r.stdout + r.stderr).decode(errors='replace').strip()
    except subprocess.TimeoutExpired:
        return b'' if binary else 'TIMEOUT'
def adb(*a, **k): return run('adb', *a, **k)
def sh(c, **k): return adb('shell', c, **k)
def say(*a):
    t = ' '.join(str(x) for x in a); print(t, flush=True); report.append(t)
    open(f'{OUT}/bericht.txt', 'w').write('\n'.join(report))
def shot(n):
    open(f'{OUT}/{n}.png', 'wb').write(adb('exec-out', 'screencap', '-p', binary=True))
def ui():
    for _ in range(4):
        r = sh('uiautomator dump /sdcard/ui.xml')
        x = sh('cat /sdcard/ui.xml')
        if x.startswith('<?xml'):
            try: return [(n.get('text') or n.get('content-desc') or '', n.get('bounds')) for n in ET.fromstring(x).iter('node')]
            except ET.ParseError: pass
        time.sleep(1.5)
    return []
def texts(): return [t for t, _ in ui() if t]
def tap(label, exact=True):
    for t, b in ui():
        if (t == label) if exact else (label in t):
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', b)); sh(f'input tap {(x1+x2)//2} {(y1+y2)//2}'); return True
    return False
def pid(): return sh(f'pidof {PKG}')
def crashes():
    log = adb('logcat', '-d', '-v', 'brief', timeout=60)
    open(f'{OUT}/logcat.txt', 'w').write('\n'.join(l for l in log.splitlines() if re.search(r'AndroidRuntime|FATAL|ANR in|NutriSync|nutrisnap|HealthConnect', l))[-400000:])
    return [l for l in log.splitlines() if ('FATAL EXCEPTION' in l or 'ANR in' in l)]
def start(): return sh(f'am start -W -n {PKG}/.MainActivity')
def ms(r): m = re.search(r'TotalTime: (\d+)', r); return int(m.group(1)) if m else None

def session(expires_in_s):
    """Erfundene Session: reicht der App als «angemeldet», gegen den Server wäre sie wertlos."""
    exp = datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(seconds=expires_in_s)
    s = json.dumps({"access_token": "test", "refresh_token": "test", "expires_in": 3600, "token_type": "bearer", "type": "",
                    "user": {"id": "00000000-0000-0000-0000-000000000000", "aud": "authenticated"},
                    "expiresAt": exp.strftime('%Y-%m-%dT%H:%M:%SZ')})
    xml = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n<string name=\"session\">" + s.replace('&', '&amp;').replace('"', '&quot;') + "</string>\n</map>\n"
    open('p.xml', 'w').write(xml)
    d = f'/data/data/{PKG}/shared_prefs'; f = f'{d}/{PKG}_preferences.xml'
    adb('push', 'p.xml', '/data/local/tmp/p.xml'); sh(f'mkdir -p {d}; cp /data/local/tmp/p.xml {f}')
    own = sh(f'stat -c %u:%g /data/data/{PKG}').split()[0]; sh(f'chown -R {own} {d}; chmod 771 {d}; chmod 660 {f}; restorecon -R {d}')

def seed():
    """Mengen wie im echten Konto: 24 000 Tagebuchzeilen, 745 Rezepte, 60 Wägungen."""
    today = datetime.date.today(); q = ['BEGIN;']
    meals = ['BREAKFAST', 'LUNCH', 'DINNER', 'SNACK']; foods = ['Haferflocken', 'Magerquark', 'Poulet mit Reis', 'Apfel', 'Vollkornbrot', 'Pasta Bolognese']
    for i in range(24000):
        d = today - datetime.timedelta(days=i // 20); k = i % 6
        q.append(f"INSERT INTO diary_entries(foodItemId,foodName,amountGrams,mealType,dateStr,calories,protein,carbs,fat) VALUES(-999,'{foods[k]}',150,'{meals[i%4]}','{d}',{100+k*12},{6+k},{14+k},4);")
    for i in range(745):
        q.append(f"INSERT INTO recipes(title,description,ingredients,instructions,totalCalories,proteinPerServing,carbsPerServing,fatPerServing,servings,tags,mealCategory,isFavorite,showNutrition,savedAt,timesCooked,cookRating,nextTimeNote,isArchived) VALUES('Testrezept {i}','Beschreibung','- 200 g Zutat {i}\n- 100 g Reis','1. Kochen',{800+i},30,60,15,2,'','{['LUNCH','DINNER','DESSERT','BREAKFAST'][i%4]}',0,1,{1700000000000+i},0,0,'',0);")
    for i in range(60):
        q.append(f"INSERT OR REPLACE INTO weight_entries(dateStr,weightKg) VALUES('{today-datetime.timedelta(days=i)}',{80+i*0.05:.2f});")
    q.append("INSERT OR REPLACE INTO user_profile(id,weightKg,heightCm,ageYears,dailyCalorieGoal,proteinGoalG,carbsGoalG,fatGoalG,activityFactor,sex,fitnessGoal) VALUES(1,80,180,35,2400,150,280,70,1.55,'MALE','LOSE_WEIGHT');")
    q.append('COMMIT;'); open('seed.sql', 'w').write('\n'.join(q))
    adb('push', 'seed.sql', '/data/local/tmp/seed.sql')
    db = f'/data/data/{PKG}/databases/nutrisnap.db'
    say('Testdaten:', sh(f'sqlite3 {db} < /data/local/tmp/seed.sql && sqlite3 {db} "select count(*) from diary_entries; select count(*) from recipes; select count(*) from user_profile;"').replace('\n', ' '))
    own = sh(f'stat -c %u:%g /data/data/{PKG}').split()[0]; sh(f'chown -R {own} /data/data/{PKG}/databases')

def measure(label, n=6):
    v = []
    for _ in range(n):
        sh(f'am force-stop {PKG}'); time.sleep(3); v.append(ms(start())); time.sleep(6)
    say(f'{label}: Kaltstart bis erstes Bild {sorted(x for x in v if x)} ms')

sh('settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0')
say('Android', sh('getprop ro.build.version.release'), sh('getprop ro.product.cpu.abilist'))
say('Installation:', adb('install', '-r', '-g', APK, timeout=400).splitlines()[-1])
adb('root'); time.sleep(3); adb('wait-for-device')
adb('logcat', '-c')
say('1) Erster Start:', ms(start()), 'ms'); time.sleep(15); shot('1_start')
t = texts(); say('   sichtbar:', t[:12]); say('   Anmeldung erscheint:', any('Anmelden' in x for x in t))

sh('cmd connectivity airplane-mode enable'); sh('svc wifi disable; svc data disable'); time.sleep(3)
for label, secs in (('2) Ohne Netz, Token vor 3 Tagen abgelaufen', -3 * 86400), ('3) Ohne Netz, Token zu 85 % verbraucht', 540)):
    sh(f'am force-stop {PKG}'); session(secs); say(label + ':', ms(start()), 'ms'); time.sleep(12); shot(label[0] + '_offline')
    t = texts(); say('   sichtbar:', t[:14]); say('   App statt Anmeldung:', 'Tagebuch' in t and not any(x == 'Anmelden' for x in t))

sh(f'am force-stop {PKG}'); time.sleep(2); seed(); session(3600)
measure('4) Mit 24 000 Einträgen')
sh(f'am force-stop {PKG}'); time.sleep(2); start(); time.sleep(12); p0 = pid(); shot('5a_home')
steps = [] if ONLY else [('Tagebuch', '5b_tagebuch', 6), ('Rezepte', '5c_rezepte', 8), ('Coach', '5d_coach', 5), ('Mehr', '5e_mehr', 4), ('Auswertung', '5f_auswertung_woche', 7),
         ('Monat', '5g_auswertung_monat', 5), ('Tag', '5h_auswertung_tag', 4), ('Nährstoffe', '5i_naehrstoffe', 5), ('Zusammenhänge', '5j_zusammenhaenge', 4)]
for label, name, wait in steps:
    ok = tap(label); time.sleep(wait); shot(name); say(f'5) {label}: getippt={ok}, läuft={pid() == p0}', '| ' + ' · '.join(texts())[:260])
if not ONLY: tap('Verlauf'); time.sleep(2); ok = tap('Wochen- & Tagesübersicht'); time.sleep(5); shot('5k_uebersicht'); say('5) Übersicht: getippt=', ok)
sh('input keyevent BACK'); time.sleep(1); sh('input keyevent BACK'); time.sleep(2)
tap('Rezepte'); time.sleep(5); sh(f'dumpsys gfxinfo {PKG} reset')
for _ in range(8): sh('input swipe 540 1700 540 500 180'); time.sleep(0.5)
g = sh(f'dumpsys gfxinfo {PKG}'); say('6) Rezeptliste scrollen:', ' | '.join(l.strip() for l in g.splitlines() if re.search(r'Total frames|Janky frames:|50th|90th|99th', l))[:300]); shot('6_rezepte_gescrollt')
c = crashes(); say('Abstürze/ANR:', len(c), c[:6]); say('Prozess unverändert:', pid() == p0)
sh('cmd connectivity airplane-mode disable')
