# Compliance report (28 December 2026)

**Not complete and not legally certified.** No lawyer has reviewed anything. MTCC has not authorised the app.

## What was built
| Area | Where |
|---|---|
| Ten draft policies, version 2026-12-28.2, in the app and `docs/` | `app/src/main/assets/legal/`, `docs/*.html`, `tools/build_docs.py` |
| Unticked consent at sign-up, server-side record with time and version | `AccountScreens.kt`, `001_accounts.sql` |
| Export, in-app deletion, web deletion, deletion record | `Auth.kt`, `docs/delete-account.html`, both migrations |
| One-shot location, never uploaded | `LocationProvider.kt` |
| Text messaging, block, report, rate limits, restricted accounts | `Community*.kt`, `002_community_admin.sql` |
| Opt-in anonymous usage counts and crash flag, off by default | `data/Extras.kt` |
| Stop alert notifications, permission asked only when switched on | `data/Extras.kt` |
| Admin page: users, reports, moderation, action log, deletions, consents, error counts, source switches | `docs/admin.html` |

## Files (since version 1.2)
- New: `supabase/002_community_admin.sql`, `supabase/tests/{stub,access_test}.sql`, `supabase/tests/run.sh`,
  `core/Community.kt`, `data/Extras.kt`, `ui/CommunityViewModel.kt`, `ui/CommunityScreens.kt`, `docs/admin.html`, `tools/build_docs.py`.
- Changed: `Auth.kt`, `TransitViewModel.kt`, `AccountViewModel.kt`, `AccountScreens.kt`, `AppRoot.kt`, `AndroidManifest.xml`,
  `app/build.gradle.kts`, `CoreTest.kt`, the policies and their web copies, `README.md`, this file.

## Database migrations
1. `001_accounts.sql`: consent records, account deletion.
2. `002_community_admin.sql`: profiles, admins, blocks, messages, reports, consent choices, usage counts,
   source switches, admin log, deletion log, and the functions that guard them.

## Security controls
Row-level security on every table; writes only through functions that check the caller; admin role checked on the server
and actions logged; message limits (10 a minute, 200 a day), 20 reports a day; emails masked in the admin page;
session encrypted with Android Keystore; password hashing and sign-in rate limits by Supabase Auth; only the
publishable key is meant to be in the app; admin page inserts data as text only.
Encryption at rest, backups and security monitoring depend on the Supabase project and plan; check them.

## Tested
- 30 database access and deletion checks, on local Postgres with a stand-in for Supabase's auth schema.
- 18 unit tests of app logic.
- Admin page in headless Chrome with a fake server.

**Not tested:** a real Supabase project (none exists yet), or the app screens on a device.

## Permissions and approvals still needed
- Written MTCC permission for RTL data (template in `DATA_SOURCES.md`).
- Supabase project URL and publishable key, custom SMTP, hosting for `docs/`.
- A private contact address (the only contact now is the public GitHub issues page).

## For a Maldivian lawyer
Data Protection Act (ratified 23 December 2026): commencement and duties. Children and minimum age. Transfers abroad.
Breach notice deadlines. User-content duties and appeals. Retention periods. Liability wording.
Land Transport Act relevance. OpenStreetMap/ODbL attribution.

## Google Play: not ready
Developer account; own release key and app bundle (the APK is debug-signed); current target API level; hosted privacy
and deletion URLs; Data safety form (email, user ID, messages, app activity and crash counts if opted in, location
handled on device); content rating that declares user messaging; user-content policy acceptance; unofficial store listing.

## Known weaknesses
- No independent security test.
- Messages are not end-to-end encrypted.
- A banned person can register a new account.
- Anyone holding the publishable key can inflate usage counts.
- Old messages and reports are purged only when someone next sends or a moderator opens reports.
- Admin sign-in has no app-level multi-factor step.
- No push notifications: alerts work only while the app is open.
- Attachments are not supported, so no attachment checking exists.
- RTL endpoints are undocumented.
