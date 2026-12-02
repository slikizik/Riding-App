# Switching on push notifications (Firebase, free)

Push notifications reach phones when the apps are closed: drivers hear ride requests,
riders hear "your driver is outside". The code is ready; it needs a free Firebase project.
About 15 minutes.

## 1. Create the Firebase project

1. Go to **console.firebase.google.com** and sign in with a Google account.
2. **Create a project** → name it e.g. `Riding App` → you can turn Google Analytics **off** → Create.

## 2. Add the two apps

1. On the project page, click the **Android** icon ("Add app").
2. **Android package name:** `bw.ridingapp.rider` → **Register app**.
3. Skip the download and SDK steps (click Next / Continue to console).
4. Add another Android app with package name `bw.ridingapp.driver`.
5. Now open **Project settings** (gear icon) → **General** → scroll to **Your apps** → download
   **google-services.json** (one file covers both apps).

Send `google-services.json` to Claude (it isn't secret: it's built into the apps). New APKs
built with it can receive notifications.

## 3. Give the server permission to send

1. **Project settings** → **Service accounts** → **Generate new private key** → Generate.
   A `.json` file downloads.
2. **This file is a password. Don't share it in chat or commit it to GitHub.**
3. In the codespace, drag the file into the **backend** folder in the file explorer on the left,
   then rename it to exactly `firebase-service-account.json` (right-click → Rename).
   It's excluded from git automatically.
4. In the terminal run `bash .devcontainer/start.sh`. It should print **Push notifications: on**.

## 4. Try it

1. Install the new APKs, sign in, and allow notifications when asked.
2. Driver app: go online, then press the phone's **Home** button (app in the background).
3. Rider app (another phone, or the same one): request a ride.
4. The driver phone should ring with "New ride request · P…". Riders get notifications when the
   driver accepts, arrives, and when the trip ends.

For the Oracle server, copy the key file to the server and add
`FCM_SERVICE_ACCOUNT=/etc/ride/firebase-service-account.json` to `/etc/ride/backend.env`, then
`sudo systemctl restart ride-api`.
