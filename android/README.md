# Android apps

Two apps built from one Gradle project (Kotlin + Jetpack Compose):

| Module | App | Package |
|---|---|---|
| `rider` | **Riding App**, for passengers | `bw.ridingapp.rider` |
| `driver` | **Riding Driver**, for drivers | `bw.ridingapp.driver` |
| `core` | Shared: API client and live connection, sign-in screens, map, theme, formatting | `bw.ridingapp.core` |

Both talk to the backend in `../backend` over HTTPS and Socket.IO.

## Rider app

- Sign up with a Botswana mobile number and SMS code, then enter a name
- Pickup by moving the map, searching, or from GPS; search for a destination
- Prices for Economy, Comfort and XL; request; pay cash
- Watch the driver approach: name, rating, car, number plate, call button, live position
- Cancel, retry when no driver is available, rate the driver, ride history

## Driver app

- Sign up, then apply with licence and car details; see whether the application is
  pending, approved, rejected (with the reason, and a way to fix and resubmit) or suspended
- Go online / offline. While online, a background service shares the position every
  4 seconds, also while the driver uses a navigation app
- Ride requests pop up with sound and vibration (also in the background), showing the fare,
  distance to pickup, trip length, addresses and rider rating, with a 15-second countdown
- Trip steps: navigate to pickup (opens Google Maps or another maps app) → "I've arrived" →
  "Start trip" → navigate to drop-off → "Complete trip" → collect cash → rate the rider
- Call the rider, drop a trip ("I can't make it"), or report a no-show after waiting 5 minutes
- Today's earnings on the main screen; earnings for today and the last 7 days, with
  commission, and recent trips

Both apps reconnect by themselves, refresh expired sign-ins, and reload the current state
whenever they come back to the foreground.

## Map and notifications

- Map: free OpenStreetMap tiles (OpenFreeMap). The driver shows as a car that turns with the
  direction of travel; the road route is drawn as a line (from the server's `/v1/route`).
- Push notifications: when the apps are closed, drivers get ride requests and riders get trip
  updates. Needs a Firebase project: put `google-services.json` in `android/` (not committed) and
  build. Without it the apps work, just without push. See [docs/push-notifications.md](../docs/push-notifications.md).

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew assembleDebug
# rider/build/outputs/apk/debug/rider-debug.apk
# driver/build/outputs/apk/debug/driver-debug.apk
```

Settings (in `local.properties`, which is not committed, or `gradle.properties`):

| Setting | Purpose |
|---|---|
| `API_URL` | Default server address. Users can also change it on the sign-in screen (tap "Server" at the bottom). |
| `MAP_STYLE_URL` | Map style. Default: free OpenFreeMap tiles (OpenStreetMap data), no key or account needed. |

Builds are signed with `keystore/testing.keystore` so new versions install over old ones on
testers' phones. For the Play Store, create a private upload key and use Play App Signing.

## Tests

```bash
./gradlew testDebugUnitTest
```

Unit tests always run. The rest run the apps' real code against a running backend and are
skipped otherwise: networking tests, and the screens of both apps driven with Robolectric
(rider: sign-up and a whole ride; driver: sign-up, application, approval, going online,
a ride request, the whole trip, earnings, and a rider cancelling).

```bash
# in ../backend, with SMS_PROVIDER=console so codes appear in the log
npm run create-admin -- 71559999 Ops
PORT=3100 OTP_REQUESTS_PER_10_MIN=1000 OTP_VERIFY_PER_10_MIN=1000 node dist/src/server.js > /tmp/server.log &

RIDER_IT_BASE_URL=http://localhost:3100 RIDER_IT_SMS_LOG=/tmp/server.log \
RIDER_IT_ADMIN_PHONE=+26771559999 ./gradlew testDebugUnitTest
```

Shared test helpers (playing the other side: rider, driver or admin) are in `testing/`.

## Not done yet

- Driver document photos (licence, car) in the application
- Saved places, scheduled rides, mobile money payments, trip sharing, SOS button
