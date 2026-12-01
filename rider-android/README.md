# Rider app (Android)

Kotlin + Jetpack Compose. Talks to the backend in `../backend` over HTTPS and Socket.IO.

## What riders can do

- Sign up with a Botswana mobile number and SMS code, then enter their name
- Set the pickup by moving the map (or searching, or from GPS), search for a destination
- See prices for Economy, Comfort and XL, request a ride, pay cash
- Watch the driver approach: name, rating, car, number plate, a call button and live position
- Cancel (with a confirmation), get told when no driver is available, rate the driver
- See past rides; sign out

The app keeps working through dropped connections: it reconnects by itself, refreshes expired
sign-ins, and reloads the current ride whenever it comes back.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

Settings (in `local.properties`, which is not committed, or `gradle.properties`):

| Setting | Purpose |
|---|---|
| `RIDER_API_URL` | Default server address. Testers can also change it on the sign-in screen (tap "Server" at the bottom). |
| `MAP_STYLE_URL` | Map style. Default: free OpenFreeMap tiles (OpenStreetMap data), no key or account needed. |

Address search uses the phone's built-in geocoder (no key, no cost), limited to Botswana.

Builds are signed with `keystore/testing.keystore` so new versions install over old ones on
testers' phones. For the Play Store, create a private upload key and use Play App Signing.

## Tests

```bash
./gradlew testDebugUnitTest
```

Unit tests always run. The backend tests (the app's real networking code, and the screens
driven with Robolectric through sign-up and a whole ride) need a running backend and are
skipped otherwise:

```bash
# in ../backend, with SMS_PROVIDER=console so codes appear in the log
npm run create-admin -- 71559999 Ops
PORT=3100 OTP_REQUESTS_PER_10_MIN=1000 OTP_VERIFY_PER_10_MIN=1000 node dist/src/server.js > /tmp/server.log &

RIDER_IT_BASE_URL=http://localhost:3100 RIDER_IT_SMS_LOG=/tmp/server.log \
RIDER_IT_ADMIN_PHONE=+26771559999 ./gradlew testDebugUnitTest
```

## Not done yet

- Car icon and route line on the map
- Push notifications when the app is closed (Firebase Cloud Messaging)
- Saved places (home, work), scheduled rides, mobile money payments
- Sharing a trip with family, SOS button
