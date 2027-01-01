# Privacy Policy for GraffitiXR

**Last Updated:** 2027-01-01

**Effective:** 2027-01-01

HereLiesAZ built GraffitiXR. It is free and source-available. This page says what the app does with your information.

## In short

*   No account, no ads, no analytics of our own. Our only server hands out the code for the free second app, and only if you ask.
*   We receive none of your pictures, projects or location unless you send them to us yourself.
*   Some features send data to Google, GitHub, Hugging Face, another phone or an app you choose. They are all listed below.

## What stays on your phone

Your projects and settings are saved in the app's private storage. You add pictures with Android's photo or file picker, or by sharing them to the app; a picker gives the app only what you pick. A picture used as a design or background is saved as a new image, without the hidden details (such as GPS) of the original file. Background removal runs on your phone, with a model that is part of the app. A large design is also kept at its full size, to show detail while the phone is held steady; its hidden details are removed too.

## Permissions

*   **Camera:** for the AR and overlay views, capturing your wall and scanning a Link code.
*   **Location (optional):** see below.
*   **Storage:** only on Android 9 and older, asked when you save an image or timelapse to your gallery.
*   **Internet and network state:** for the features below that use a network.

## Location and direction

The app asks for location when you start capturing your Doodle in AR. It works without it. If you allow it, the project records where the capture was made (latitude, longitude, altitude and accuracy). Android gets this through Google Play services.

The project also records how the phone was held, including its compass direction.

**Share project** and Link remove every location from the copy they send. The compass direction and phone angles stay in it.

## Google Play Services for AR (ARCore)

This application runs on [Google Play Services for AR (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), which is provided by Google LLC and governed by the [Google Privacy Policy](https://policies.google.com/privacy).

AR mode uses ARCore on phones that support it. ARCore processes camera images and motion-sensor data to follow your phone. Google says it also collects:

*   your Google account identifier if you are signed in, or a device identifier if you are not;
*   performance and diagnostic data about the app, ARCore and your phone;
*   which ARCore functions the app uses.

Google says it uses these to measure use and performance and to improve AR, does not share them with third parties, and encrypts data in transit. See [what ARCore collects](https://developers.google.com/ar/develop/play-safety-label) and [how Google handles it](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (only if you allow it)

Cloud Anchors put your wall edges back on a later visit. The app asks the first time you mark wall edges. Until you allow it, nothing is sent for this.

To power this session, Google will process sensor data (e.g., camera and location). [Learn more](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **What is sent:** visual data of the wall from the camera, with the phone's position relative to it, when the anchor is made and again when the app looks for it.
*   **How long:** Google says the visual data uploaded to make an anchor is deleted within 24 hours. Google keeps the anchor it builds from it. The app asks for 1 day.
*   **The anchor's ID** is saved in the project, and goes with copies you share.
*   **Turning it off:** Settings → Privacy → Cloud Anchors. This stops further use. It does not delete anchors already made, and deleting a project does not either; the app has no button for that.
*   **Outdoors:** if you have also allowed precise location and the phone supports it, the app turns on ARCore's Geospatial service and building geometry. Google processes your precise location and what the camera sees, to work out where the wall stands on Earth, and says it may keep the location in anonymized form to improve its services. That position is saved in the project; copies you share or send over Link leave it out. Turning Cloud Anchors off turns this off too.

## Link (two phones)

Link connects two phones directly over the same Wi-Fi or hotspot. It is encrypted, and nothing goes through a server. The host shows a QR code; anyone who scans it can join, so show it only to people you trust.

*   The host sends the project (without location), its Doodle and changes, and pictures of its camera view if the other phone asks to see it.
*   The other phone sends its changes. It also sends camera frames so the host can track better; this is on by default. Turn it off on that phone in Settings (**Link: use this phone's camera too**).
*   The other phone may keep a copy of the project.

## Sharing and other apps

Nothing here happens unless you do it.

*   **Share project** makes a file with your pictures, Doodle, settings, compass direction and any anchor ID, without location. You choose where it goes.
*   Exported images and timelapse videos are saved to your gallery, where other apps you allow can see them.
*   The **Stencil** tool can send your design picture to the separate Stencil Artist app. Stencil Artist and Graffux can send pictures or projects back. Those apps have their own privacy terms.
*   Links (such as the releases page or a store page) open in your browser or store app.

## Free Stencil Artist (Google Play installs, only if you tap it)

**Settings → Get Stencil Artist free** checks with Google Play Integrity that your copy came from Google Play, then asks our server (run on Cloudflare) for a code. It sends a Play Integrity token and your phone's Android ID for this app. The server keeps a scrambled (SHA-256) form of the ID next to the code it gave you, so each phone gets one code. It keeps nothing else, and nothing about your projects is sent. Google and Cloudflare see your IP address.

## Crash reports

The released app never uploads a crash report. After a crash, it offers **Share report** the next time you open it. Nothing is sent unless you use it, and you choose where it goes. The report has the date, phone model, Android version, app version, the error and up to 1,000 lines of the app's own log, which can include file names and project details. The app does not write your location to its log.

Developer (debug) builds only can upload reports, if the developer turns it on and enters a GitHub token. These become **public** issues on GitHub.

## Diagnostics

If you turn on **Diagnostics & Auto-Screenshots**, the app saves screenshots (which can show your camera view) and tracking measurements on your phone. **Copy + share report** there copies the text report to the clipboard and lets you send it, with those files. It includes your phone model and Android version, and no location.

## Updates and downloads

*   **Update check:** each time the app starts, it looks for a newer version. No setting turns this off. A Google Play install asks Google Play; other installs ask GitHub. Nothing about your projects is sent. The server sees your IP address, as with any web request. Nothing is installed unless you choose to get it.
*   **Line drawing:** if you turn on Lines (in versions that have it), the app asks before downloading a model of about 34 MB from huggingface.co. The request carries nothing about you or your projects; the server sees your IP address. The drawing is then done on your phone.

## Backups and new phones

The app's data is left out of Google cloud backup. If you move to a new phone with Android's device-to-device transfer (Android 12 and later), your projects, including their locations, and settings are copied to it.

## Keeping and deleting

What is on your phone stays until you delete the project, clear the app's data or uninstall it. Exported files in your gallery, copies you shared and copies on a linked phone are not removed by this. We hold nothing to delete, apart from anything you send us, such as a report you post on GitHub.

## Security

No way of storing or sending data is completely secure, and we cannot guarantee it.

## Children

The app is not aimed at children under 13, and we do not knowingly collect personal information from them. If you are a parent or guardian and think your child has sent us personal information, contact us and we will delete what we hold.

## Changes

We may update this policy. Changes are posted on this page with a new date.

## Contact

Questions or suggestions: https://github.com/HereLiesAz/GraffitiXR/issues
