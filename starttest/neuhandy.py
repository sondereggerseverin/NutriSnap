"""Neues Handy: Sicherung einlesen und Einträge erfassen, bevor der erste Abgleich mit der Cloud durch ist. Nur erfundene Daten."""
import os
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'sicherung.py')).read().split("keep = {}")[0]
exec(compile(src, 'sicherung.py', 'exec'))
OUT = 'out/neuhandy'; os.makedirs(OUT, exist_ok=True); keep = {}
def wipe_app(): stop(); sh(f'pm clear {PKG}'); sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS'); start(); time.sleep(8); stop(); login(); stats()
def do_import(limit=300):
    seek('Datei wählen', 10); tap('Datei wählen', wait=4)
    if not find('nutrisnap_backup.json'):
        tap('Show roots') or tap('Wurzelverzeichnisse anzeigen'); time.sleep(1); tap('Downloads'); time.sleep(2)
    t0 = time.time(); tap('nutrisnap_backup.json', wait=0.5); msg = None
    while time.time() - t0 < limit and not msg: msg = next((x for x in texts() if x.startswith('Import')), None)
    say(f'   Rückmeldung nach {time.time()-t0:.0f} s:', msg); return msg or ''

def prepare():
    """1) Vollbackup mit der neuen App sichern"""
    r = adb('install', '-r', '-g', NEU, timeout=400).decode().strip()
    if 'Success' not in r: say('FEHLER: nicht installiert, Abbruch', r[-200:]); sys.exit(0)
    save('neu', 'neu_', ['Vollbackup (JSON)']); keep['n'] = int(q('SELECT count(*) FROM diary_entries')); compare('Vor der Neuinstallation', keep['n'])
    keep['row1'] = pg(f"SELECT food_name,date_str,calories,amount_grams FROM diary_entries WHERE user_id='{UID}' AND local_id=1")

def early():
    """2) Neues Handy ohne Netz: Import wartet auf den Abgleich, ein von Hand erfasster Kaffee überschreibt nichts"""
    wipe_app(); online(False); open_export(); m = do_import(60); shot('ohne_netz'); check('Import ohne ersten Abgleich abgelehnt', 'Internet verbinden' in m and q('SELECT count(*) FROM diary_entries') == '0', (m, q('SELECT count(*) FROM diary_entries')))
    stop(); start(); time.sleep(5); later(); add('Fruehkaffee', 7, 'erfasst'); i = q("SELECT id FROM diary_entries WHERE foodName='Fruehkaffee'"); check('Nummer über allen bisherigen', i.isdigit() and int(i) > 10**11, i)
    online(True); time.sleep(3); say('   ruhig nach', settle(5, quiet=12, timeout=400), 's'); traffic('erster Abgleich'); keep['n'] += 1; compare('Früh erfasst', keep['n'])
    now1 = pg(f"SELECT food_name,date_str,calories,amount_grams FROM diary_entries WHERE user_id='{UID}' AND local_id=1"); check('ältester Eintrag in der Cloud unverändert', now1 == keep['row1'], (keep['row1'], now1))

def during():
    """3) Neues Handy mit langsamem Netz: Import mitten im ersten Abgleich"""
    wipe_app(); gset(delay=1.5); open_export(); say('   beim Antippen erst', q('SELECT count(*) FROM diary_entries'), 'Einträge da'); m = do_import(); gset(delay=0.05); check('nichts doppelt angelegt', m.startswith('Import: 0 Tagebuch, 0 Gewicht, 0 Inventar, 0 Rezepte'), m); settle(1, quiet=12); compare('Import während des Abgleichs', keep['n'])

def other():
    """4) Leeres Konto: Sicherung einlesen, alles geht gebündelt in die Cloud"""
    stop()
    for t in ('diary_entries', 'recipes', 'custom_foods', 'weight_entries', 'user_profiles'): pg(f"DELETE FROM {t} WHERE user_id='{UID}'")
    wipe_app(); open_export(); m = do_import(); shot('leeres_konto'); check('alles eingelesen', m.startswith(f"Import: {keep['n'] - 1} Tagebuch, 60 Gewicht, 0 Inventar, 745 Rezepte, Profil"), m); say('   ruhig nach', settle(5, quiet=15, timeout=500), 's'); traffic('Hochladen'); compare('Leeres Konto', keep['n'] - 1); check('Angaben erhalten', details() == keep['x'], (details(), keep['x']))
    restart(); settle(1); traffic('nochmals Start'); compare('Leeres Konto, nochmals', keep['n'] - 1)

def details(): return [q('SELECT count(*), round(sum(%s)) FROM diary_entries WHERE %s' % x) for x in (('recipeGrams', 'recipeGrams IS NOT NULL'), ('sortOrder', 'sortOrder<>0'), ('matchedRecipeId', 'matchedRecipeId IS NOT NULL'), ('originalCalories', 'isGloballyOverridden=1'), ('snapshotCaloriesPer100g', 'snapshotSource IS NOT NULL'))]
phase(setup); stop()
local_sql("UPDATE diary_entries SET recipeGrams=180 WHERE id%50=0; UPDATE diary_entries SET isGloballyOverridden=1, originalCalories=calories+10 WHERE id%70=0; UPDATE diary_entries SET snapshotSource='OFF', snapshotCaloriesPer100g=250 WHERE id%30=0;"); pg('UPDATE diary_entries SET recipe_grams=180 WHERE local_id%50=0')
start(); time.sleep(8); later(); settle(5); stats(); keep['x'] = details()
for f in (prepare, early, during, other): phase(f)
c = [l for l in crashes() if 'FATAL' in l or 'ANR' in l]; check('keine Abstürze', not c, c[:3]); say(f'\n{"ALLES OK" if not failures else "FEHLER: " + str(len(failures))}', failures)
