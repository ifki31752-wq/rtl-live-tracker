# Dhoni Maldives (Android)

Independent Android app for RTL buses in Malé and Hulhumalé. Not made or endorsed by MTCC or RTL.
Kotlin, Jetpack Compose, Material 3, OpenStreetMap (MapLibre, OpenFreeMap dark style, 3D buildings), Retrofit, Room, MVVM.

**Status:** builds on GitHub Actions; core logic is unit tested.

**Features:** island guide from OpenStreetMap data with visit passport, island weather and waves,
live bus map (3D or 2D), follow a bus, share a position, trip planner with one change,
favourite routes and stops, approaching-bus alert and notification (only while the app is open), walking directions,
aircraft layer, optional accounts, text messaging with block and report, opt-in anonymous usage counts.

## Get the APK with GitHub (no computer setup)
1. Create a GitHub repository and upload this whole folder, including the hidden `.github` folder.
2. Open the repository's **Actions** tab. "Build APK" runs on upload (or press *Run workflow*).
3. When it is green, open the run and download **rtl-live-tracker-apk**. Unzip it to get `app-release.apk`.
4. Open the APK on your phone and allow "install unknown apps" when asked.

If the build is red, copy the error from the log and send it back to be fixed.

## Or build in Android Studio
1. Install a current Android Studio and open this folder.
2. Let Gradle sync (JDK 17 or newer; Android SDK 35).
3. Press Run, or `./gradlew assembleRelease`. Output: `app/build/outputs/apk/release/app-release.apk`.

No API key or account is needed for the map or the bus data.

## Layout
- `core/` pure logic: models, parsing, tracking, direction, arrivals
- `data/` Retrofit API, Room cache, repository, one-shot location
- `ui/` ViewModel and Compose screens, MapLibre map

## Behaviour
- Polls only while the app is visible: every 11 s for one route, 20 s for all 15.
- Location is read once when you press the button. No background permission.
- Routes, stops and road shapes are cached; bus positions never are. Map tiles are cached by MapLibre.
- There is no demo mode and no simulated bus. If RTL is unreachable the app says so.

## Check on first run
- Buses appear during service hours and match what rtl.mv shows.
- Port 4455 is blocked on some Wi-Fi networks; try mobile data.
- OpenFreeMap tiles need no key and are provided as is. 3D building heights depend on OpenStreetMap data.

See `DATA_SOURCES.md` for the data investigation and MTCC permission.

## Accounts, messaging and admin (optional)
1. Create a free project at supabase.com.
2. SQL Editor: run `supabase/001_accounts.sql`, then `supabase/002_community_admin.sql`.
3. Put the project URL and publishable key in `gradle.properties` and `docs/config.js`. Never use the secret key.
4. Authentication settings: confirm email on; minimum password length 8; review rate limits; add `{{ .Token }}` to the "Reset password" email template.
5. The built-in email sender is very limited; set up custom SMTP before others register.
6. Host `docs/` (for example GitHub Pages).
7. Make yourself admin: register in the app, then in the SQL Editor run
   `insert into public.admins select id from auth.users where email = 'YOUR_EMAIL';`
   and sign in at `docs/admin.html`. Turn on multi-factor sign-in for your Supabase and GitHub logins.

Database tests (local Postgres only, never against Supabase): `sh supabase/tests/run.sh`.

## Flights
Aircraft within 100 NM of Velana from adsb.lol (ODbL). Coverage depends on volunteer receivers. Not for navigation.

## Legal
See `COMPLIANCE.md`. Policies are in the app under More, and in `docs/` for web hosting.
