# Starlink Aim (Android)

Shows which way to point a Starlink dish, and how far to tilt it, for wherever you are.

* Uses your phone's GPS, or a town / address / coordinates you type in
* Downloads live positions of every Starlink satellite (CelesTrak, refreshed every 12 h, works offline after)
* Works out the best patch of sky for the next hour, avoiding the geostationary belt Starlink must stay clear of
* **Compass** screen: hold the phone flat and it tells you "Turn right 12°" until you are on target (true north, magnetic correction automatic)
* **Tilt** screen: lay the phone on the dish face and it tells you when the angle is right
* **Sky** screen: a map of the sky showing usable satellites and the area the dish needs clear of trees

This is an independent estimate. After installing the dish, confirm with the Obstructions check in the official Starlink app.

## Download

**Direct link to the latest app:** <https://github.com/snoge/StarlinkAim/releases/latest/download/StarlinkAim.apk>

Open it on your Android phone, allow installing from this source, and tap **Install**.

---

## Build it yourself — Option A: GitHub builds it for you (no software to install)

1. Create a free account at <https://github.com> and sign in.
2. Click **+** (top right) → **New repository**. Name it `StarlinkAim`, leave it **Public** or Private, click **Create repository**.
3. On the new page click **uploading an existing file**. Unzip `StarlinkAim.zip` on your computer, open the `StarlinkAim` folder, select **everything inside it** (including the hidden `.github` folder — on Windows enable *View → Hidden items*, on Mac press Cmd+Shift+.) and drag it onto the page. Click **Commit changes**.
   * If the `.github` folder won't upload, create it by hand: **Add file → Create new file**, type the name `.github/workflows/build-apk.yml`, and paste in the contents of that file.
4. Open the **Actions** tab. A run called *Build Android app* starts by itself (click **Run workflow** if not). Wait about 5 minutes for the green tick.
5. Open **Releases** on the right of the repository page and download `StarlinkAim.apk`.
6. Send `StarlinkAim.apk` to your phone (email, Google Drive, USB cable) and tap it. Android will ask you to allow installing from this source — allow it, then tap **Install**.

### Option B: Android Studio

1. Install Android Studio from <https://developer.android.com/studio>.
2. **File → Open** and choose the `StarlinkAim` folder. Wait for it to finish syncing.
3. Plug in your phone with USB debugging on and press **Run ▶**, or use **Build → Build APK(s)**.

---

## Using it

1. Open the app and allow location access (or type a place and tap **Find**).
2. Read the answer: e.g. **N 354°** and **28° tilt from flat**.
3. **Compass** tab: stand where the dish will go, hold the phone flat at waist height, turn until it says **✓ On target**. Step away from cars, metal roofs and railings — they upset the compass. If it asks, wave the phone in a figure-8.
4. **Tilt** tab: lay the phone on the dish face and adjust until **✓ Tilt is right**.
5. **Sky** tab: make sure the blue area is clear of trees and buildings.

## How it works

`app/src/main/assets/index.html` contains the calculation (using the open-source satellite.js SGP4 library).
`MainActivity.kt` supplies GPS, the compass (rotation-vector sensor plus the Earth's magnetic field model for true north), the tilt sensor, and downloads.

Data: CelesTrak (satellite orbits), OpenStreetMap Nominatim (place search).
