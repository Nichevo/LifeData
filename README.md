# LifeData

An Android app that records where you go and how you spend your time, automatically, and keeps the data yours.

- **Automatic timeline:** visits and trips from GPS, with walking, driving and cycling detected.
- **Where the time went:** a daily donut that rolls up into week, month and year totals, with the change against the previous period, over the hours recorded in both, and a chart of each category over time.
- **Drill down and fix things:** Shopping › Supermarkets › each supermarket › each visit. Reclassify a visit or a whole place, rename, merge places, or mark a private zone.
- **Your own groups:** rename, recolour, add, move or delete them, and file any number of places at once.
- **Correct a trip once:** say you always cycle between home and the gym, and LifeData stops asking.
- **Battery-friendly:** GPS runs only while you're moving. When you're still, a geofence and the phone's low-power motion sensor do the watching.
- **Honest about gaps:** time when recording was off shows as "Not recorded", with the likely answers a tap away. If recording stops, you get an alert.
- **Pause:** a Quick Settings button stops recording for an hour, until tonight or until a time you pick, and starts it again by itself.
- **Journeys, door to door:** walk, train, walk is one line with its legs inside, and the trips you repeat are compared the same way.
- **Trips away:** nights slept far from home are found by themselves, each with where you stayed, how you got around, photos and notes.
- **Recording health:** one page says what was recorded and what was missed, what Android allows, and whether your backup really opens.
- **Your data, open formats:** everything lives on the phone. Export CSV, GeoJSON or GPX. Import your old Google Timeline. Optional Dropbox sync copies the exports there, plus encrypted backups for each of the last 7 days and 6 months.
- **Compare any two periods:** an average day in each, side by side: this month and the same time last year, before and after a date, or two trips away.
- **Sleep apart from Home:** with Health Connect connected, Today, Trends and the widgets show time asleep on its own.
- **Work from home:** LifeData asks on days you're at home in your work hours, and a yes counts them as Work, also on days split with the office. Past days can be ticked off in a list, or your hours can come from EARLY, the time tracker, with your own API key. Work is shown split into at work and from home, and by EARLY activity, such as meetings against the rest.
- **Monthly recap:** last month on one page, with a notification on the 1st and a PDF to keep.
- **Timesheet:** in, out, desk and away for each day at work, as a CSV or PDF.
- **Tags:** put a person, a project, a holiday or anything else on visits, trips, whole days and trips away, and see the time for each under Trends.
- **Recently changed:** corrections, merges and deletions from the last 30 days can be undone, under Your data.
- **Dark mode:** follows your phone, or always light or dark. Maps and widgets change too.
- **Feed your own apps:** see below. Both ways are off until you turn them on.

## Install a test build

Each push builds an APK in GitHub Actions. Open the latest run under **Actions**, download the `lifedata-apk` artifact, unzip it, and open the `.apk` on your phone. You'll need to allow installing from that source.

Until a release signing key is set up, each build is signed with a throwaway key, so you may need to uninstall the previous build first. That also deletes recorded data, so export first.

## Feeding your own apps

Turn these on under **Your data › Feed your own apps**.

**A file each day.** The nightly Dropbox sync writes `/feed/YYYY-MM-DD.json` in LifeData's app folder for each finished day, with any of `minutes` (by top-level group), `visits` and `trips`. Times are the clocks where you were, and `24:00` means it ran past midnight. Hours you worked from home are in `minutes` under Work, while the visit itself stays Home. Visits to private places are left out, and their time is under `Private`.

The nightly sync covers the last seven finished days. For everything before that, tap **Send all my older days** once: it writes the same file for every finished day with something recorded, newest first, and carries on in the background. Tap it again if you've since corrected older days or changed what goes in the files.

**A signal on the phone.** LifeData sends a broadcast to each app you choose when you arrive at or leave a place you choose. The action is `app.lifedata.ARRIVED` or `app.lifedata.LEFT`, with the extras `place`, `group` (such as `Social > Friends`), `time` (ISO 8601) and `test` (true for "Send a test"). In Tasker, use the event *Intent Received*. In your own app, declare an exported receiver for those actions.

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
