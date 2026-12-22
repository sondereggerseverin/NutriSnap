"""Abgleich der echten App (Emulator) mit einer echten Datenbank hinter PostgREST. Nur erfundene Daten."""
import datetime as D, json, os, random, re, subprocess, sys, time, traceback, urllib.request
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gateway import UID, session as new_session

ALT, NEU = sys.argv[1:3]
PKG = 'ch.nutrisnap.app'; OUT = 'out/sync'; os.makedirs(OUT, exist_ok=True)
OTHER = '22222222-2222-2222-2222-222222222222'
DB = f'/data/data/{PKG}/databases/nutrisnap.db'
report, failures = [], []

def run(*a, timeout=180, inp=None):
    try: r = subprocess.run(a, capture_output=True, timeout=timeout, input=inp)
    except subprocess.TimeoutExpired: return b'TIMEOUT'
    return r.stdout + (r.stderr if r.returncode else b'')
def adb(*a, **k): return run('adb', *a, **k)
def sh(c, **k): return adb('shell', c, **k).decode(errors='replace').strip()
def say(*a):
    t = ' '.join(str(x) for x in a); print(t, flush=True); report.append(t); open(f'{OUT}/bericht.txt', 'w').write('\n'.join(report) + '\n')
def check(name, ok, info=''):
    say(f"   {'ok    ' if ok else 'FEHLER'} {name} {info}"); ok or failures.append(name)
def shot(n): open(f'{OUT}/{n}.png', 'wb').write(run('adb', 'exec-out', 'screencap', '-p'))

# ── Cloud ──
def pg(sql, inp=None):
    return run('psql', '-h', '127.0.0.1', '-U', 'postgres', '-d', 'postgres', '-qAt', '-v', 'ON_ERROR_STOP=1', *(['-c', sql] if sql else []), inp=inp).decode().strip()
def gw(path): return json.loads(urllib.request.urlopen('http://127.0.0.1:8000' + path, timeout=30).read())
def gset(**k): gw('/__set?' + '&'.join(f'{a}={b if isinstance(b, str) else json.dumps(b)}' for a, b in k.items()))
def settle(least=1, quiet=7, timeout=300):
    """Wartet, bis die App nichts mehr anfragt."""
    t0 = time.time()
    while time.time() - t0 < timeout:
        g = gw('/__log')
        if len(g['log']) >= least and g['idle'] > quiet: return round(time.time() - t0 - g['idle'], 1)
        if time.time() - t0 > 60 and not g['log']: break
        time.sleep(1)
    return None
def stats(reset=True):
    log = gw('/__log' + ('?reset' if reset else ''))['log']
    bad = [f"{r['m']} {r['p']} {r['s']} {r.get('err', '')[:120]}" for r in log if r['s'] >= 400 or r['s'] == 0]
    return len(log), sum(r['in'] + r['out'] for r in log), bad, log
def traffic(label):
    n, b, bad, log = stats(); say(f'   {label}: {n} Anfragen, {b/1024:.0f} KB, davon hochgeladen {sum(r["in"] for r in log)/1024:.0f} KB'); 
    if bad: say('   abgelehnt:', len(bad), bad[:3])
    return n, b, bad, log

# ── Gerät ──
def q(sql):
    out = sh(f'sqlite3 -readonly -separator "|" {DB} "{sql}"', timeout=120)
    return out
def own():
    u = sh(f'stat -c %u:%g /data/data/{PKG}').split()[0]
    sh(f'chown -R {u} /data/data/{PKG}/databases /data/data/{PKG}/shared_prefs; restorecon -R /data/data/{PKG}/databases /data/data/{PKG}/shared_prefs')
def local_sql(sql):
    open('l.sql', 'w').write(sql); adb('push', 'l.sql', '/data/local/tmp/l.sql'); r = sh(f'sqlite3 {DB} < /data/local/tmp/l.sql', timeout=300); own(); return r
def prefs(name, body):
    d = f'/data/data/{PKG}/shared_prefs'; open('p.xml', 'w').write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + body + "\n</map>\n")
    adb('push', 'p.xml', '/data/local/tmp/p.xml'); sh(f'mkdir -p {d} && cp /data/local/tmp/p.xml {d}/{name}.xml && chmod 771 {d} && chmod 660 {d}/{name}.xml'); own()
def login(ttl=3600):
    s = new_session(ttl); del s['expires_at']; s['expiresAt'] = (D.datetime.now(D.timezone.utc) + D.timedelta(seconds=ttl)).strftime('%Y-%m-%dT%H:%M:%SZ'); s['type'] = ''
    prefs(f'{PKG}_preferences', '<string name="session">' + json.dumps(s).replace('&', '&amp;').replace('"', '&quot;') + '</string>')
def force_full(): prefs('cloud_sync', f'<long name="full_sync_at_{UID}" value="-1700000000000" />')
def stop(): sh(f'am force-stop {PKG}'); time.sleep(2)
def start():
    r = sh(f'am start -W -n {PKG}/.MainActivity'); m = re.search(r'TotalTime: (\d+)', r); return int(m.group(1)) if m else None
def restart(): stop(); return start()
def online(on):
    sh('cmd connectivity airplane-mode ' + ('disable' if on else 'enable')); time.sleep(3)
    if not on: return
    for _ in range(40):
        if 'NOT_CONNECTED' not in sh('dumpsys connectivity | grep -m1 "Active default network"') and sh('dumpsys connectivity | grep -m1 "Active default network"')[-4:] != 'none': return
        time.sleep(1)

# ── Bedienung ──
def ui():
    for _ in range(5):
        sh('uiautomator dump /sdcard/ui.xml'); x = sh('cat /sdcard/ui.xml')
        if x.startswith('<?xml'):
            try: return [(n.get('text') or n.get('content-desc') or '', list(map(int, re.findall(r'\d+', n.get('bounds'))))) for n in ET.fromstring(x).iter('node')]
            except ET.ParseError: pass
        time.sleep(1.5)
    return []
def texts(): return [t for t, _ in ui() if t]
def find(label, exact=True): return next((b for t, b in ui() if (t == label if exact else label in t)), None)
def tap(label, exact=True, tries=4, wait=1.5):
    for _ in range(tries):
        b = find(label, exact)
        if b: sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(wait); return True
        time.sleep(1.5)
    say('   nicht gefunden:', label, '· sichtbar:', texts()[:25]); return False
def tab(i): sh(f'input tap {[100, 320, 540, 760, 975][i]} 2215'); time.sleep(2)
def later(): 
    if find('Später'): tap('Später')
def scroll(n=1):
    for _ in range(n): sh('input swipe 540 1700 540 600 300'); time.sleep(1)
def seek(label, n=6):
    for _ in range(n):
        if find(label): return True
        scroll()
    return bool(find(label))

# ── Daten: gleiche Mengen und gleicher Aufbau wie im echten Konto, Inhalt erfunden ──
random.seed(7); TODAY = D.date.today(); MEALS = ['BREAKFAST', 'LUNCH', 'DINNER', 'SNACK']
FOODS = ['Haferflocken', 'Magerquark', 'Poulet mit Reis', 'Apfel', 'Vollkornbrot', 'Pasta Bolognese', "Rösti «Berner Art»", 'Kaffee', 'Müesli, hausgemacht', 'Käse 45% & Brot']
def row(date, meal, name, g, kcal, **k):
    r = dict(date=str(date), meal=meal, name=name, g=g, kcal=kcal, p=round(kcal * 0.05, 2), c=round(kcal * 0.11, 2), f=round(kcal * 0.03, 2), fiber=round(g * 0.02, 2), sugar=round(g * 0.05, 2), sat=round(g * 0.01, 2),
             salt=round(g * 0.004, 3), sodium=round(g * 0.0016, 4), item=-999, rec=None, rg=None, sort=0); r.update(k); return r
def build():
    first, last = D.date(2024, 1, 1), D.date(2026, 7, 7); span = (last - first).days + 1
    def many(n, total, make):
        g = {}
        while len(g) < n:
            r = make(); g.setdefault((r['date'], r['meal'], r['name'], r['g'], r['kcal']), r)
        g = list(g.values()); return g + [dict(random.choice(g)) for _ in range(total - n)]
    day = lambda: first + D.timedelta(days=random.randrange(span))
    real = many(5394, 17199, lambda: row(day(), random.choice(MEALS), random.choice(FOODS), random.randrange(10, 600), round(random.uniform(20, 900), 1), rec=random.choice([None, None, None, random.randrange(1, 746)])))
    empty = many(2391, 5113, lambda: row(day(), random.choice(MEALS), random.choice(['product', 'recipe']), random.randrange(1, 900), 0))
    if not any(r['date'] == str(last) for r in empty): empty[0]['date'] = str(last)
    new = []
    while len(new) < 1644:
        r = row(TODAY - D.timedelta(days=len(new) // 10), random.choice(MEALS), random.choice(FOODS), random.randrange(10, 600), round(random.uniform(20, 900), 1), sort=random.randrange(5))
        new += [r, dict(r)] if len(new) % 50 == 0 and len(new) < 1640 else [r]   # auch echte Doppel: zweimal derselbe Kaffee
    rows = real + empty + new; random.shuffle(rows)
    for i, r in enumerate(rows): r['id'] = i + 1
    return rows
esc = lambda v: 'NULL' if v is None else "'" + v.replace("'", "''") + "'" if isinstance(v, str) else str(v)
COLS = ['name', 'g', 'meal', 'date', 'kcal', 'p', 'c', 'f', 'fiber', 'sugar', 'sat', 'salt', 'sodium', 'item', 'rec', 'rg', 'sort']
CLOUD = 'food_name,amount_grams,meal_type,date_str,calories,protein,carbs,fat,fiber,sugar,saturated_fat,salt,sodium,food_item_id,matched_recipe_id,recipe_grams,sort_order'
LOCAL = 'foodName,amountGrams,mealType,dateStr,calories,protein,carbs,fat,fiber,sugar,saturatedFat,salt,sodium,foodItemId,matchedRecipeId,recipeGrams,sortOrder'
def to_cloud(rows, uid=UID, link=True):
    v = ',\n'.join(f"('{uid}',{r['id'] if link else 'NULL'}," + ','.join(esc(r[c]) for c in COLS) + ')' for r in rows)
    e = pg('', inp=f'INSERT INTO diary_entries(user_id,local_id,{CLOUD}) VALUES {v};'.encode()); assert 'ERROR' not in e, e[:400]
def to_local(rows): return ''.join(f"INSERT INTO diary_entries(id,{LOCAL}) VALUES({r['id']}," + ','.join(esc(r[c]) for c in COLS) + ');\n' for r in rows)

def near(a, b):
    if a == b: return True
    try: return abs(float(a or 0) - float(b or 0)) <= 1e-3 * max(1, abs(float(a or 0)))
    except ValueError: return False
def table(cloud_sql, local_sql_):
    c = {}; doubles = 0
    for l in pg(f"COPY ({cloud_sql}) TO STDOUT WITH (DELIMITER '|', NULL '')").splitlines():
        k, *v = l.split('|'); doubles += k in c; c[k] = v
    a = {l.split('|')[0]: l.split('|')[1:] for l in q(local_sql_).splitlines() if '|' in l}
    return a, c, doubles
def compare(label, expect=None):
    ok = True
    for name, cs, ls in (
        ('Tagebuch', f"SELECT local_id,{CLOUD} FROM diary_entries WHERE user_id='{UID}' ORDER BY id", f'SELECT id,{LOCAL} FROM diary_entries'),
        ('Rezepte', f"SELECT local_id,title,total_calories,protein_per_serving,servings,is_favorite::int FROM recipes WHERE user_id='{UID}'", 'SELECT id,title,totalCalories,proteinPerServing,servings,isFavorite FROM recipes'),
        ('Eigene Lebensmittel', f"SELECT local_id,name,calories,portion_size_g FROM custom_foods WHERE user_id='{UID}'", 'SELECT id,name,calories,portionSizeG FROM custom_foods'),
        ('Gewicht', f"SELECT date_str,weight_kg FROM weight_entries WHERE user_id='{UID}'", 'SELECT dateStr,weightKg FROM weight_entries'),
        ('Profil', f"SELECT 1,weight_kg,height_cm,daily_calorie_goal,protein_goal_g,fitness_goal,sex FROM user_profiles WHERE user_id='{UID}'", 'SELECT 1,weightKg,heightCm,dailyCalorieGoal,proteinGoalG,fitnessGoal,sex FROM user_profile')):
        a, c, doubles = table(cs, ls); only_a = [k for k in a if k not in c]; only_c = [k for k in c if k not in a]
        diff = [(k, a[k], c[k]) for k in a if k in c and not all(near(x, y) for x, y in zip(a[k], c[k]))]
        good = not only_a and not only_c and not diff and not doubles and (name != 'Tagebuch' or expect is None or len(a) == expect)
        check(f'{label}: {name} gleich', good, f'(Handy {len(a)}, Cloud {len(c)})' + ('' if good else f' erwartet {expect}, nur Handy {only_a[:5]} ({len(only_a)}), nur Cloud {only_c[:5]} ({len(only_c)}), verschieden {diff[:2]} ({len(diff)}), doppelt {doubles}'))
    x = pg(f"SELECT count(*), sum(calories)::int FROM diary_entries WHERE user_id='{OTHER}'"); check(f'{label}: fremdes Konto unberührt', x == other0, x)
    w = q('SELECT count(*) FROM sync_queue'); check(f'{label}: Warteschlange leer', w == '0', w)
def phase(f):
    say(f.__doc__)
    try: f()
    except Exception as e: failures.append(f.__name__); say('   ABBRUCH', repr(e)); traceback.print_exc(); shot('abbruch_' + f.__name__)

def setup():
    """0) Altes Handy mit alter App, 24 000 Einträgen und gleichem Stand in der Cloud"""
    global rows, other0
    for s in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'): sh(f'settings put global {s} 0')
    adb('root'); time.sleep(3); adb('wait-for-device')
    for i in sh('ime list -s').split(): sh(f'ime disable {i}')
    say('   alte App:', adb('install', '-r', '-g', ALT, timeout=400).decode().strip().splitlines()[-1:]); start(); time.sleep(12); stop()
    rows = build(); to_cloud(rows); to_cloud([dict(r, id=i + 1) for i, r in enumerate(rows[:300])], uid=OTHER)
    other0 = pg(f"SELECT count(*), sum(calories)::int FROM diary_entries WHERE user_id='{OTHER}'")
    l = ['BEGIN;', 'DELETE FROM diary_entries;', to_local(rows)]; c = []
    for i in range(1, 746):
        l.append(f"INSERT INTO recipes(id,title,description,ingredients,instructions,totalCalories,proteinPerServing,carbsPerServing,fatPerServing,servings,tags,mealCategory,isFavorite,showNutrition,savedAt,timesCooked,cookRating,nextTimeNote,isArchived) VALUES({i},'Testrezept {i}','Beschreibung','- 200 g Zutat {i}\n- 100 g Reis','1. Kochen',{800+i},30,60,15,2,'','LUNCH',{int(i%30==0)},1,{1700000000000+i},0,0,'',0);")
        c.append(f"INSERT INTO recipes(user_id,local_id,title,description,ingredients,instructions,total_calories,protein_per_serving,carbs_per_serving,fat_per_serving,servings,tags,is_favorite,saved_at) VALUES('{UID}',{i},'Testrezept {i}','Beschreibung',E'- 200 g Zutat {i}\\n- 100 g Reis','1. Kochen',{800+i},30,60,15,2,'',{str(i%30==0).lower()},{1700000000000+i});")
    for i in range(60):
        d = TODAY - D.timedelta(days=i); l.append(f"INSERT OR REPLACE INTO weight_entries(dateStr,weightKg) VALUES('{d}',{80+i*0.05:.2f});"); c.append(f"INSERT INTO weight_entries(user_id,date_str,weight_kg) VALUES('{UID}','{d}',{80+i*0.05:.2f});")
    for i in range(1, 41):
        l.append(f"INSERT INTO custom_foods(id,userId,name,calories,protein,carbs,fat,fiber,portionSizeG,createdAt) VALUES({i},'','Eigenes {i}',{100+i},5,10,3,1,{50+i},1700000000000);"); c.append(f"INSERT INTO custom_foods(user_id,local_id,name,calories,protein,carbs,fat,fiber,portion_size_g,created_at) VALUES('{UID}',{i},'Eigenes {i}',{100+i},5,10,3,1,{50+i},1700000000000);")
    l.append("INSERT OR REPLACE INTO user_profile(id,weightKg,heightCm,ageYears,dailyCalorieGoal,proteinGoalG,carbsGoalG,fatGoalG,activityFactor,sex,fitnessGoal) VALUES(1,80,180,35,2400,150,280,70,1.55,'MALE','LOSE_WEIGHT');")
    c.append(f"INSERT INTO user_profiles(user_id,weight_kg,height_cm,age_years,daily_calorie_goal,protein_goal_g,carbs_goal_g,fat_goal_g,activity_factor,sex,fitness_goal,updated_at) VALUES('{UID}',80,180,35,2400,150,280,70,1.55,'MALE','LOSE_WEIGHT',1);")
    e = pg('', inp='\n'.join(c).encode()); assert 'ERROR' not in e, e[:400]
    l.append('COMMIT;'); say('   lokal:', local_sql('\n'.join(l)) or 'ok', q('SELECT count(*) FROM diary_entries'), 'Einträge'); login(); stats()
    compare('Ausgangslage', len(rows))

def old_app():
    """1) Alte App: was ein Start an Daten braucht"""
    say('   Start:', start(), 'ms'); time.sleep(8); later()
    if 'Tagebuch' not in texts(): say('   nicht angemeldet, Abbruch:', texts()[:8]); shot('1_abbruch'); say('FEHLER'); sys.exit(0)
    say('   ruhig nach', settle(5), 's'); traffic('erster Start')
    say('   Start:', restart(), 'ms'); say('   ruhig nach', settle(5), 's'); traffic('zweiter Start'); shot('1_alt'); stop()
    w = q('SELECT count(*) FROM sync_queue'); say('   Warteschlange alt:', w, '· Handy', q('SELECT count(*) FROM diary_entries'), '· Cloud', pg(f"SELECT count(*) FROM diary_entries WHERE user_id='{UID}'"))

def update():
    """2) Update auf die neue App, dazwischen gingen 37 Einträge hier und 5 dort verloren, 1 Eintrag kommt aus dem Web"""
    global n0
    base = q('SELECT max(id) FROM diary_entries'); n0 = int(q('SELECT count(*) FROM diary_entries'))
    local_sql('BEGIN;' + to_local([row(TODAY, 'LUNCH', 'Nur auf dem Handy', 100 + i, 50 + i, id=30000 + i) for i in range(37)]) + 'COMMIT;')
    to_cloud([row(TODAY, 'DINNER', 'Nur in der Cloud', 100 + i, 60 + i, id=40000 + i) for i in range(5)]); to_cloud([row(TODAY, 'SNACK', 'Web Birne', 120, 70, id=0)], link=False)
    n0 += 43
    r = adb('install', '-r', '-g', NEU, timeout=400).decode().strip(); say('   Installation über die alte App:', r[-200:]); stats(); login()
    if 'Success' not in r: say('FEHLER Abbruch'); sys.exit(0)
    say('   Start:', start(), 'ms'); time.sleep(4); later(); say('   ruhig nach', settle(5), 's'); traffic('erster Start nach dem Update'); compare('Update', n0); shot('2_update')
    say('   Start:', restart(), 'ms'); settle(1); n, b, bad, _ = traffic('zweiter Start'); check('zweiter Start: wenige Anfragen', 1 <= n <= 8, n); compare('Zweiter Start', n0)

def web():
    """3) Web-App: drei neue Einträge (zwei gleiche Kaffees, einer gleich wie ein vorhandener), Ziel und Gewicht geändert, neues Rezept"""
    global n0
    twin = next(r for r in rows if r['date'] == str(TODAY)); k = row(TODAY, 'BREAKFAST', 'Web Kaffee', 200, 5, id=0)
    to_cloud([k, k, dict(twin)], link=False); n0 += 3
    pg(f"UPDATE user_profiles SET daily_calorie_goal=2250 WHERE user_id='{UID}'"); pg(f"UPDATE weight_entries SET weight_kg=79.4 WHERE user_id='{UID}' AND date_str='{TODAY - D.timedelta(days=1)}'")
    pg(f"INSERT INTO recipes(user_id,title,ingredients,instructions,total_calories,protein_per_serving,servings,saved_at) VALUES('{UID}','Web Rezept','- 1 Ei','1. Kochen',500,20,1,1700000000000)")
    restart(); settle(3); traffic('Start'); compare('Web', n0); check('Ziel aus dem Web übernommen', q('SELECT dailyCalorieGoal FROM user_profile') == '2250'); check('Gewicht aus dem Web übernommen', q(f"SELECT round(weightKg,1) FROM weight_entries WHERE dateStr='{TODAY - D.timedelta(days=1)}'") == '79.4')
    check('keine Zeile ohne Verknüpfung', pg(f"SELECT count(*) FROM diary_entries WHERE user_id='{UID}' AND local_id IS NULL") == '0')
    restart(); settle(1); traffic('nochmals Start'); compare('Web, nochmals', n0)

def add(name, kcal, pic):
    tab(1); tap('Eintrag hinzufügen'); tap('Manuell'); tap('Name (z.B. Müesli mit Früchten)'); sh(f'input text {name}'); tap('kcal *'); sh(f'input text {kcal}'); time.sleep(1); shot(pic)
    if not find('Manuell hinzufügen'): sh('input swipe 540 1700 540 900 300'); time.sleep(1)
    return tap('Manuell hinzufügen', wait=2)
def remove(name):
    for _ in range(3): sh('input swipe 540 600 540 2000 150')
    time.sleep(1)
    for _ in range(30):
        b = find(name)
        if b and b[3] < 2050: break
        sh('input swipe 540 1700 540 800 300'); time.sleep(0.8)
    if not b: say('   nicht im Tagebuch:', name); return False
    y = (b[1] + b[3]) // 2; sh(f'input swipe 900 {y} 120 {y} 250'); time.sleep(1.5); return tap('Löschen', wait=2)
def cloud_has(name, n, secs=20):
    for _ in range(secs):
        if pg(f"SELECT count(*) FROM diary_entries WHERE user_id='{UID}' AND food_name='{name}'") == str(n): return True
        time.sleep(1)
    return False

def everyday():
    """4) Eintrag von Hand erfassen und wieder löschen"""
    stats(); add('Testkaffee', 123, '4_manuell'); check('Eintrag auf dem Handy', q("SELECT count(*) FROM diary_entries WHERE foodName='Testkaffee'") == '1'); check('Eintrag in der Cloud', cloud_has('Testkaffee', 1)); traffic('Eintrag')
    shot('4_tagebuch'); check('gelöscht', remove('Testkaffee')); check('auch in der Cloud gelöscht', cloud_has('Testkaffee', 0)); traffic('Löschen'); compare('Alltag', n0)

def offline():
    """5) Ohne Netz erfassen und löschen, App beenden, dann wieder verbinden"""
    global n0
    online(False); time.sleep(2); add('Offlinebrot', 222, '5_manuell'); add('Offlinetee', 11, '5_manuell2'); remove('Offlinetee'); remove('Nur in der Cloud'); shot('5_offline')
    say('   wartet:', q('SELECT entity,operation,attempts FROM sync_queue').replace('\n', ' · ')); stop(); start(); time.sleep(6); n0 += 1 - 1
    check('nichts verloren', q("SELECT count(*) FROM diary_entries WHERE foodName IN ('Offlinebrot','Offlinetee')") == '1'); stats(); online(True); time.sleep(3); say('   ruhig nach', settle(1, quiet=10), 's'); traffic('nach dem Verbinden')
    if q('SELECT count(*) FROM sync_queue') != '0': say('   noch offen, 70 s warten'); time.sleep(70); restart(); settle(1); traffic('Start danach')
    compare('Offline', n0)

def cut():
    """6) Verbindung bricht mitten im vollen Abgleich ab, 3 000 Einträge fehlen auf dem Handy"""
    stop(); before = pg(f"SELECT count(*) FROM diary_entries WHERE user_id='{UID}'"); local_sql('DELETE FROM diary_entries WHERE id IN (SELECT id FROM diary_entries ORDER BY id LIMIT 3000 OFFSET 5000);'); force_full()
    for left in (4, 20, 33):
        stats(); gset(left=left, mode='cut'); restart(); settle(left, quiet=12, timeout=120); n = stats()[0]; say(f'   Abbruch nach {left} Anfragen: {n} versucht, Handy', q('SELECT count(*) FROM diary_entries'), '· Cloud', pg(f"SELECT count(*) FROM diary_entries WHERE user_id='{UID}'"))
        check('Cloud vollständig', pg(f"SELECT count(*) FROM diary_entries WHERE user_id='{UID}'") == before)
    gset(mode='ok'); restart(); say('   ruhig nach', settle(5), 's'); traffic('danach'); compare('Abbruch', n0)

def token():
    """7) Anmeldung abgelaufen: wird erneuert, die App bleibt offen"""
    stop(); login(-86400); stats(); start(); time.sleep(5); later(); t = texts(); check('App statt Anmeldung', 'Tagebuch' in t and 'Anmelden' not in t); settle(1); _, _, _, log = traffic('Start'); check('Token erneuert', any('token' in r['p'] for r in log)); compare('Token', n0)

def cleanup():
    """8) Daten aufräumen: Doppelte und Namenlose verschwinden auf dem Handy und in der Cloud und kommen nicht zurück"""
    global n0
    w = "SELECT count(*) FROM diary_entries WHERE dateStr<='2026-07-07' AND ((foodName IN ('product','recipe') AND calories<=0) OR id NOT IN (SELECT min(id) FROM diary_entries WHERE dateStr<='2026-07-07' GROUP BY dateStr,mealType,foodName,amountGrams,calories))"
    gone = int(q(w)); say('   zu entfernen:', gone); tab(4); sh('input swipe 540 700 540 1800 200'); time.sleep(1); seek('Daten & Sicherheit'); tap('Daten & Sicherheit'); seek('Prüfen'); tap('Prüfen', wait=4); seek('Tagebuch aufräumen'); shot('8_geprueft'); stats()
    tap('Tagebuch aufräumen'); shot('8_frage'); t = ' '.join(texts()); check('Dialog nennt die richtige Zahl', f'{gone} Einträge' in t, t[:120]); tap('Löschen', wait=6)
    say('   ruhig nach', settle(5, quiet=10, timeout=400), 's'); shot('8_danach'); check('Rückmeldung bleibt stehen', any(f'{gone} Einträge entfernt' in x for x in texts())); traffic('Aufräumen'); n0 -= gone
    compare('Aufräumen', n0); force_full(); restart(); settle(5); traffic('voller Abgleich'); compare('Aufräumen, danach', n0)

def fresh():
    """9) Neues Handy: App-Daten gelöscht, alles kommt aus der Cloud"""
    stop(); sh(f'pm clear {PKG}'); sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS'); start(); time.sleep(8); stop(); login(); stats(); say('   Start:', start(), 'ms'); say('   ruhig nach', settle(5), 's'); later(); traffic('Neuinstallation'); compare('Neuinstallation', n0); tab(1); time.sleep(2); shot('9_tagebuch')

def big():
    """10) Neues Handy mit dem vollen, nicht aufgeräumten Konto"""
    stop(); pg(f"DELETE FROM diary_entries WHERE user_id='{UID}'"); to_cloud(rows); sh(f'pm clear {PKG}'); sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS'); start(); time.sleep(8); stop(); login(); stats(); start(); say('   ruhig nach', settle(5), 's'); later(); traffic('Neuinstallation, volles Konto'); compare('Volles Konto', len(rows))

def pictures():
    """11) Bilder der geänderten Bildschirme"""
    tab(0); later(); scroll(2); shot('b_start'); tab(4); shot('b_mehr'); scroll(3); shot('b_mehr_unten'); say('   Fusszeile:', [t for t in texts() if 'Build' in t])
    sh('input swipe 540 600 540 2000 200'); sh('input swipe 540 600 540 2000 200'); time.sleep(1)
    for i, l in enumerate(('Profil & Ziele', 'Darstellung', 'Daten & Sicherheit')):
        tab(4); sh('input swipe 540 600 540 2000 200'); time.sleep(1); seek(l); tap(l, wait=3); shot(f'b_{i}a'); scroll(2); shot(f'b_{i}b'); scroll(3); shot(f'b_{i}c'); sh('input keyevent BACK'); time.sleep(1.5)
    tab(1); tap('Eintrag hinzufügen'); tap('Suchen…'); sh('input text hafer'); time.sleep(5); shot('b_suche'); say('   Suche:', ' · '.join(texts())[:300]); sh('input keyevent BACK'); time.sleep(1); sh('input keyevent BACK'); time.sleep(1)
    sh('settings put system font_scale 1.3'); time.sleep(5); start(); later(); tab(0); scroll(2); shot('b_gross_start'); tab(2); time.sleep(4); shot('b_gross_rezepte'); tab(4); shot('b_gross_mehr'); sh('settings put system font_scale 1.0'); time.sleep(4)

def wipe():
    """12) Tagebuch leeren: auch in der Cloud, und es bleibt leer"""
    start(); time.sleep(3); later(); tab(4); sh('input swipe 540 600 540 2000 200'); time.sleep(1); seek('Daten & Sicherheit'); tap('Daten & Sicherheit'); seek('Yazio-Daten importieren'); tap('Yazio-Daten importieren', wait=3); seek('Tagebuch zuerst leeren'); stats(); tap('Tagebuch zuerst leeren'); shot('12_frage'); tap('Loeschen', wait=5)
    say('   ruhig nach', settle(5, quiet=10, timeout=500), 's'); traffic('Leeren'); compare('Geleert', 0); restart(); settle(3); traffic('Start danach'); compare('Geleert, danach', 0)

def yazio():
    """13) Mitgelieferte Yazio-Historie: zweimal importiert, nur einmal vorhanden (nur Zahlen, keine Inhalte)"""
    n = []; start(); time.sleep(3); later()
    for i in range(2):
        tab(4); sh('input swipe 540 600 540 2000 200'); time.sleep(1); seek('Daten & Sicherheit'); tap('Daten & Sicherheit'); seek('Yazio-Daten importieren'); tap('Yazio-Daten importieren', wait=3); stats(); tap('Mitgelieferte Diary-Historie importieren', wait=5)
        t0 = time.time()
        while time.time() - t0 < 420 and not find('Import abgeschlossen'): time.sleep(4)
        say(f'   Import {i+1}: nach {time.time()-t0:.0f} s', [t for t in texts() if ':' in t][:5]); settle(3, quiet=12, timeout=400); traffic('Import'); n.append(int(q('SELECT count(*) FROM diary_entries'))); sh('input keyevent BACK'); time.sleep(1); sh('input keyevent BACK'); time.sleep(1)
    check('zweiter Import legt nichts doppelt an', n[0] == n[1] and n[0] > 0, n); compare('Yazio-Import', n[0])

def rejected():
    """14) Server zieht die Anmeldung zurück: Anmeldebildschirm, Daten bleiben auf dem Handy"""
    n = q('SELECT count(*) FROM diary_entries'); stop(); gset(refresh_ok=False); login(-100); stats(); start(); settle(1); time.sleep(4); t = texts(); shot('14_abgemeldet'); check('Anmeldung erscheint', any('nmelden' in x for x in t), t[:10]); check('Daten noch da', q('SELECT count(*) FROM diary_entries') == n); gset(refresh_ok=True)

only = sys.argv[3].split(',') if len(sys.argv) > 3 else None
for f in (setup, old_app, update, web, everyday, offline, cut, token, cleanup, fresh, big, pictures, wipe, yazio, rejected):
    if not only or f.__name__ in only or f is setup: phase(f)
log = adb('logcat', '-d', '-v', 'time', timeout=90).decode(errors='replace').splitlines()
open(f'{OUT}/logcat.txt', 'w').write('\n'.join(l for l in log if re.search(r'FATAL|ANR in|NutriSync|AndroidRuntime', l) and 'foodName' not in l)[-300000:])
c = [l for l in log if 'FATAL EXCEPTION' in l or 'ANR in' in l]; check('keine Abstürze', not c, c[:4])
say(f'\n{"ALLES OK" if not failures else "FEHLER: " + str(len(failures))}', failures)
