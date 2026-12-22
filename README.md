# NutriSnap 🥗

Eine Android-App die **Kalorientracking** mit **Rezept-Import per Link** (Instagram, TikTok, Webseiten) kombiniert.

## Features

| Feature | Details |
|---|---|
| 📊 Kalorientracker | Mahlzeiten nach Frühstück / Mittag / Abend / Snack erfassen |
| 🔍 Lebensmittelsuche | OpenFoodFacts-Datenbank (kostenlos, kein API-Key nötig) |
| 🍽 Makro-Übersicht | Kalorien, Protein, Kohlenhydrate, Fett – täglich mit Fortschrittsbalken |
| 📅 Tages-Navigation | Vor/zurück blättern |
| 🔗 Rezept-Import | URL aus Instagram, TikTok oder beliebigen Rezeptseiten einfügen |
| 📤 Share-Target | In Instagram auf "Teilen" → NutriSnap öffnet sich direkt |
| 🗃 Offline | Alle Daten lokal in Room-DB gespeichert, Abgleich mit Supabase sobald online |

## Aufbau

```
app/src/main/kotlin/ch/nutrisnap/app/
├── data/
│   ├── db/          Room DAOs & Database
│   ├── model/       Datenmodelle (FoodItem, DiaryEntry, Recipe)
│   └── repository/  Repos (Diary, Recipe, FoodSearch)
├── domain/
│   └── RecipeScraper.kt   Jsoup-basierter Scraper (Instagram og-tags + schema.org JSON-LD)
├── ui/
│   ├── screens/
│   │   ├── diary/   Tagebuch-Screen + ViewModel
│   │   └── recipes/ Rezepte-Screen + ViewModel
│   ├── components/  MacroBar, SectionHeader, EmptyState
│   └── theme/       Farben & MaterialTheme
└── MainActivity.kt  Navigation + Share-Intent-Handling
```

## APK bauen (lokal)

```bash
# Debug APK
./gradlew assembleDebug

# APK liegt dann unter:
# app/build/outputs/apk/debug/app-debug.apk
```

## APK per GitHub Actions

1. Dieses Repo auf GitHub pushen
2. Unter **Actions → Build APK** siehst du den Build-Status
3. Nach erfolgreichem Build auf `main`: **Releases → debug-latest** → `app-debug.apk` herunterladen
4. APK auf das Handy übertragen und installieren (`Unbekannte Quellen` erlauben)

## Rezepte importieren

**Option 1: Direkteingabe**  
Rezepte-Tab → FAB (Link-Symbol) → URL einfügen → Importieren

**Option 2: Share-Intent (bequemer)**  
In Instagram/Browser auf "Teilen" tippen → NutriSnap auswählen → App öffnet sich mit vorausgefüllter URL

## Weitere Funktionen (vorhanden)

- Barcode-Scanner, Etikett-Scan und Foto-Schätzung (Mehr → Features → Scan)
- Wochenstatistik und Analyse
- Wasser-Tracker mit einstellbarem Tagesziel
- Gewichtsverlauf, Health Connect, Einkaufsliste, Gefrierer/Inventar
- Cloud-Sync über Supabase mit dauerhafter Outbox für Offline-Änderungen
- Build-Nummer und Hinweis auf eine neuere Version unter «Mehr»

## Projektstruktur und CI

- `app/` ist das einzige Gradle-Modul (siehe `settings.gradle.kts`).
- `supabase/` enthält die Edge Functions, `scripts/` den Bau des OpenFoodFacts-Katalogs.
- `build_errors.txt` schreibt das CI selbst: nach einem roten Lauf auf `main` stehen dort die
  Fehlerzeilen, nach dem nächsten grünen Lauf nur noch «Build OK». Nicht löschen oder ignorieren.
- PRs werden gebaut und getestet, veröffentlichen aber kein APK.
