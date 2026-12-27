# Compliance status (28 December 2026)

**Not complete and not legally certified.**

## Done
Ten draft policies (app and `docs/`), disclaimer, optional accounts with unticked consent, server-side consent record,
data export, in-app and web account deletion, one-shot location, no analytics, data-source switches, encrypted session.

## Not built (the features do not exist)
Messaging, blocking/reporting and moderation; push notifications; analytics; custom admin dashboard (use the Supabase
dashboard for users). Admin action logging, backups and security monitoring depend on the Supabase project settings.

## Still needed from outside
- Written MTCC permission for RTL data.
- Supabase project (see README), its backup/log retention, and custom email (SMTP) for real users.
- A private contact address.
- GitHub Pages (or other hosting) for `docs/`.

## Lawyer review
Data Protection Act (ratified 23 December 2026; confirm commencement and duties), children, cross-border transfer,
breach notification, liability wording, Land Transport Act relevance, OpenStreetMap/ODbL attribution.

## Google Play (not ready)
Developer account; own release signing key and app bundle (current APK is debug-signed); target API level current at
submission; hosted privacy and deletion URLs; Data safety form (declare email, and approximate/precise location as
processed on device as Google's definitions require); content rating; store listing marked unofficial.

## Known risks
No independent security test. Accounts and deletion have not been run against a live Supabase project.
RTL endpoints are undocumented. Flight coverage depends on volunteer receivers.
