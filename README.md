# LifeData

An Android app that records where you go and how you spend your time, automatically, and keeps the data yours.

- **Automatic timeline:** visits and trips from GPS, with walking, driving and cycling detected.
- **Where the time went:** a daily donut that rolls up into week, month and year totals, with the change against the previous period and a chart of each category over time.
- **Drill down and fix things:** Shopping › Supermarkets › each supermarket › each visit. Reclassify a visit or a whole place, rename, merge places, or mark a private zone.
- **Battery-friendly:** GPS runs only while you're moving. When you're still, a geofence and the phone's low-power motion sensor do the watching.
- **Honest about gaps:** time when recording was off shows as "Not recorded", with the likely answers a tap away. If recording stops, you get an alert.
- **Journeys, door to door:** walk, train, walk is one line with its legs inside, and the trips you repeat are compared the same way.
- **Trips away:** nights slept far from home are found by themselves, each with where you stayed, how you got around, photos and notes.
- **Recording health:** one page says what was recorded and what was missed, what Android allows, and whether your backup really opens.
- **Your data, open formats:** everything lives on the phone. Export CSV, GeoJSON or GPX. Import your old Google Timeline. Optional Dropbox sync copies the exports there, plus encrypted backups for each of the last 7 days and 6 months.

## Install a test build

Each push builds an APK in GitHub Actions. Open the latest run under **Actions**, download the `lifedata-apk` artifact, unzip it, and open the `.apk` on your phone. You'll need to allow installing from that source.

Until a release signing key is set up, each build is signed with a throwaway key, so you may need to uninstall the previous build first. That also deletes recorded data, so export first.

## Project layout

| Folder | What's in it |
| --- | --- |
| `core/` | Pure Kotlin logic: visit detection, rollups and drill-down totals, Google Timeline import, exporters. It builds and tests without Android (`./gradlew -p core test`). |
| `app/` | The Android app: Room database, recorder service, and Compose screens. |

## Release signing (optional)

Set these repository secrets, and CI will sign builds with your own key so updates install over each other:

- `LIFEDATA_KEYSTORE_BASE64`: your keystore file, base64-encoded
- `LIFEDATA_KEYSTORE_PASSWORD`, `LIFEDATA_KEY_ALIAS`, `LIFEDATA_KEY_PASSWORD`

Never commit a keystore. The `.gitignore` blocks them.
