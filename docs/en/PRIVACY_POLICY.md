# Privacy Policy for GraffitiXR

**Last Updated:** 2026-12-25

HereLiesAZ built the GraffitiXR app as a source-available app (see the repository's LICENSE and docs/LICENSING.md for terms). This SERVICE is provided by HereLiesAZ at no cost and is intended for use as is.

This page is used to inform visitors regarding our policies with the collection, use, and disclosure of Personal Information if anyone decided to use our Service.

If you choose to use our Service, then you agree to the collection and use of information in relation to this policy. The Personal Information that we collect is used for providing and improving the Service. We will not use or share your information with anyone except as described in this Privacy Policy.

## Information Collection and Use

For a better experience, while using our Service, we may require you to provide us with certain personally identifiable information, including but not limited to:

*   **Camera Data:** The app requires access to your device's camera to display the Augmented Reality (AR) view, Overlay mode, and to capture images for project targets. Camera data is processed locally on your device and is not transmitted to our servers unless you explicitly choose to share a project file. In AR mode two things involve Google: ARCore processes camera data to track the device, and Cloud Anchors send visual feature data of your wall to Google (see “Cloud Anchors” below).
*   **Storage / Photos:** The app requests no storage permission. Images you add come through Android's system photo picker or file picker, which give the app access only to the file you pick. Projects are saved in the app's private storage, and exported images are saved to your device's photo gallery.
*   **Location Data (Optional):** The app asks for location permission only when you start capturing an AR target. If you grant it, that target's capture record stores where it was taken (latitude, longitude, altitude and accuracy). It is saved locally in the project file on your device. A copy of the project that leaves the device — through Tools > Project > Share project, or over Link to a second device — has every location removed.

## Crash Reports

The released app never uploads a crash report. If it crashes or recovers from an internal error, a report is written to a temporary file on your device, and the next time you open the app a dialog offers **Share report**. Nothing is sent unless you use it, and you choose where it goes (mail, chat and so on).

The report contains:

*   whether the crash was fatal (the app was killed) or recovered (caught and the app kept running);
*   the date and time of the crash;
*   your device's manufacturer and model, and your Android version;
*   the app's version name;
*   the exception's stack trace; and
*   up to the last 1,000 lines of the app's own logcat output (limited to this app's process — not system-wide logs).

Developer (debug) builds only have an extra, opt-in upload under **Settings > Crash reports** (off by default, and it needs a GitHub token you enter yourself). When turned on, the report is filed as a **public issue** at github.com/HereLiesAz/GraffitiXR, visible to anyone.

## Service Providers

We may employ third-party companies and individuals due to the following reasons:

*   To facilitate our Service;
*   To provide the Service on our behalf;
*   To perform Service-related services; or
*   To assist us in analyzing how our Service is used.

Subject isolation (background removal) runs **U²-Net**, a model bundled in the app, entirely on your device. Nothing is downloaded for it and no image leaves the device.

Drawn **Lines** use two more models (Informative Drawings, about 34 MB together) that are not in the app. The first time you turn Lines on, or open Learning while painting, the app asks; if you agree they are downloaded from huggingface.co. The requests carry nothing about you or your projects; as with any web request, the server sees your IP address. After that they run entirely on your device, offline.

On devices that support it, AR mode runs on **Google Play Services for AR (ARCore)**, provided by Google LLC and governed by the [Google Privacy Policy](https://policies.google.com/privacy). ARCore processes camera frames and motion-sensor data to track the device; see Google's [ARCore privacy requirements](https://developers.google.com/ar/develop/privacy-requirements) for what it collects. On devices without ARCore the app uses its own tracking and ARCore is never involved.

## Cloud Anchors

On devices with ARCore Cloud Anchor support, once you have marked your wall's edges (**Edges**) and AR has a trusted anchor, the app hosts an ARCore **Cloud Anchor** so that a later visit can put the edges back where they were. Hosting sends visual feature data of that wall, taken from the camera view, to Google. When you reopen a project that has a hosted anchor, the app asks ARCore to resolve it, which again sends visual data from the camera to Google.

None of this happens until you allow it. The app asks the first time you mark wall edges, and **Settings → Privacy → Cloud Anchors** turns it off again at any time. The app asks for the anchor to be kept for 1 day, or for 365 days in builds that carry an ARCore API key, and stores the anchor's ID in the project file. See Google's [ARCore privacy requirements](https://developers.google.com/ar/develop/privacy-requirements) and [Privacy Policy](https://policies.google.com/privacy).

## Updates

The app checks for a newer version when it starts, and no setting turns this off. An install from Google Play asks Google Play through its in-app update API. Any other install requests this project's public release list from GitHub (api.github.com). The request carries nothing about your projects; as with any web request, the server sees your IP address. If a newer version exists the app shows a dialog, and nothing is downloaded or installed unless you choose to go there.

The Settings screen also has an **Open releases page** entry, which opens github.com/HereLiesAz/GraffitiXR/releases in your browser.

## Security

We value your trust in providing us your Personal Information, thus we are striving to use commercially acceptable means of protecting it. But remember that no method of transmission over the internet, or method of electronic storage is 100% secure and reliable, and we cannot guarantee its absolute security.

## Links to Other Sites

This Service may contain links to other sites. If you click on a third-party link, you will be directed to that site. Note that these external sites are not operated by us. Therefore, we strongly advise you to review the Privacy Policy of these websites. We have no control over and assume no responsibility for the content, privacy policies, or practices of any third-party sites or services.

## Children’s Privacy

These Services do not address anyone under the age of 13. We do not knowingly collect personally identifiable information from children under 13. In the case we discover that a child under 13 has provided us with personal information, we immediately delete this from our servers. If you are a parent or guardian and you are aware that your child has provided us with personal information, please contact us so that we will be able to do necessary actions.

## Changes to This Privacy Policy

We may update our Privacy Policy from time to time. Thus, you are advised to review this page periodically for any changes. We will notify you of any changes by posting the new Privacy Policy on this page.

This policy is effective as of 2024-01-01

## Contact Us

If you have any questions or suggestions about our Privacy Policy, do not hesitate to contact us at https://github.com/HereLiesAz/GraffitiXR/issues.


---
*Documentation updated on 2026-10-19: disclosed Google Play Services for AR (ARCore); subject isolation now runs a model bundled in the app (U²-Net) instead of Google ML Kit; Link sends no location. Earlier: 2026-09-04: corrected the Log Data section, which described crash data as collected automatically and without consent — the app actually requires an explicit opt-in (Settings > Crash reports, off by default) before any crash report leaves the device, and the report is filed as a public GitHub issue, not sent to "our servers." Gave the existing GitHub-API update-check disclosure its own section and clarified it is user-initiated (the Settings "Check for updates" button), not automatic. Prior update: 2026-03-17, during website redesign and Stencil generation integration phase.*

*Documentation updated on 2026-12-25: disclosed ARCore Cloud Anchor hosting and resolving; corrected the Updates section (the app does check at launch) and the Crash Reports section (release builds never upload).*

*Updated 2026-12-29: Cloud Anchors are now off until you allow them.*

*Updated 2026-12-30: the optional line-drawing model download.*
