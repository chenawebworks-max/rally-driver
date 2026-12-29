# Rally Driver

Rally Driver is an Android phone app that speaks upcoming corners and mapped road hazards while you drive or ride. It is a regular phone app for sideloading, not an Android Auto app.

Package: `net.akadventure.bendcast`

## What it does

- Free-roam road mode and a slower trail mode
- OpenStreetMap road and trail data, cached on the phone
- Spoken corners, surface changes, speed bumps, speed cameras, waypoints, and GPS loss
- Music pause or duck while a callout plays
- Voice, rate, and volume controls, defaulting to Google text-to-speech with an American English voice
- GPX, KML, and KMZ import, including multi-track onX exports
- Ride recording, GPX export, and reuse of saved rides
- Glanceable turn arrows and hazard marks on the drive screen
- Update checks against https://akadventure.net/apps/bendcast/latest.json

Map data © OpenStreetMap contributors.

## Build

Release signing reads credentials from a gitignored `keystore.properties` file, or from environment variables if that file is absent. The keystore itself stays outside git.

`keystore.properties`:

```properties
storeFile=keystore/bendcast.jks
storePassword=your-store-password
keyAlias=your-key-alias
keyPassword=your-key-password
```

Environment variables, used when `keystore.properties` is missing:

- `BENDCAST_STORE_FILE`
- `BENDCAST_STORE_PASSWORD`
- `BENDCAST_KEY_ALIAS`
- `BENDCAST_KEY_PASSWORD`

```bash
./gradlew :app:assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/`.

Host `latest.json` and the APK over HTTPS. The manifest fields are `versionCode`, `versionName`, `apkUrl`, `sha256`, and `notes`.
