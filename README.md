# GraffitiXR

GraffitiXR is an android app for street artists. There are plenty of apps that overlay an image on your camera view so you can virtually trace it, but when I'm painting a mural based on a sketch that I have saved on my phone, using a tripod can really ebb the flow. We're all over the damn place. Me, I put my phone in my pocket. Even the apps that use AR to keep the image steady and in one place can't deal with the abysmal darkness of the pocket.

So I'm making something better by repurposing (what those in-the-know call) the grid method. I was always thinking, "Why can't these specific doodles be saved, like a persistent anchor, so the overlay is always just plain in the right spot?"

So, now, that's what those doodles do.

I had to invent a custom **doodled relocalizer** that works on Android without the help of the cloud—because graffiti is, you know, illegal. (Google Cloud Anchors can help on ARCore phones, but they stay off until you allow them.) When you lock onto a wall, it captures an OpenCV feature **doodle** of your marks—descriptors plus a handful of triangulated 3D points. Even after tracking loss or a screen-off event, the engine matches the live camera against that doodle and solves the pose (PnP) to **snap back** and realign your mural to the wall within moments—no cloud needed, and no pre-scan of the whole room.

And I followed it up with what I call a **Teleological SLAM**—since we know what the result is supposed to look like, I use OpenCV to look for your progress, meaning that the further along you are, the more tightly the overlay sticks to the wall. Without this, you'd cover those marks up with the painting itself, making the app less accurate as you go. That's exactly where other apps like this truly fail. Let the camera see the wall now and then as you cover your marks: it can only learn paint it has watched go on.

Both of those (snap-back and the self-extending doodle) are on by default, along with the persistent wall feature map. Each can be switched off from the AR diagnostics panel, and the choice is remembered. I'm still validating them on real hardware, so expect rough edges.

Just for shirts and goggles, when AR cannot track, the image is laid over the plain camera view instead, just like you get with those other apps. Or if you cray-cray, there's **Mockup mode**. Nab a picture of the wall, then I got some quick tools for a quick mockup. And if you've got nothing to prove, you just want something copied onto paper perfectly, **Trace mode** allows you to use your phone as a lightbox, keeping your screen on with the brightness turned up, locking your image into place and blocking all touches until you're finished.

And then, there's a decent suite of pertinent design tools for prepping the one image you're placing — tone, colour balance, outline extraction, subject isolation. Compositing several images into one is the companion design app's job, not this one's. I could go on, but I feel like I already have.

## Key Features
*   **Offline-First:** Tracking, rendering, and design work run on the device, with no account and no server of ours. What does leave it: on ARCore devices, if you allow it, Cloud Anchors send visual feature data of your marked wall to Google (off until you say yes; **Settings → Privacy** turns it off again); the app asks Google Play or GitHub for a newer version when it starts; Link sends the project to the device you pair; and a crash report goes only where you choose to share it. See [`docs/en/PRIVACY_POLICY.md`](docs/en/PRIVACY_POLICY.md).
*   **Doodle Relocalization:** a C++17 native OpenCV pipeline (ORB/SuperPoint descriptors + PnP/RANSAC) doodles the marks you draw on the wall and snaps the overlay back after tracking loss — fully offline, no room pre-scan.
*   **Pocket-Ready (experimental, on by default):** drift correction, a self-extending doodle (so snap-back can survive the original reference being painted over) and the persistent wall feature map are on from the first launch, and each can be switched off from the AR diagnostics panel (the choice is remembered). None has been validated on real hardware yet — see [Teleological SLAM](docs/TELEOLOGICAL_SLAM.md).
*   **Dual-Lens Aware:** auto-selects hardware stereo depth on devices that expose it; other devices track via ARCore's monocular pose with no separate depth estimate.
*   **Link:** (called co-op in the code and protocol) encrypted, QR-paired session sharing between two devices, yours or a collaborator's, so the second can watch the host's live canvas in AR and edit it too: guest edits go back to the host as acknowledged, undoable operations (protocol v11).
*   **Stage-bar UI:** Picture · Place · Paint and a Tools sheet at the bottom of the screen, in thumb reach for an artist holding a spray can.

## Modes
*   **AR Mural:** The core precision instrument for anchoring digital concepts to physical surfaces, tracked via the doodle relocalizer above. On the small number of devices without ARCore, the overlaid image tracks a shape you mark on the wall instead, using the same OpenCV pipeline (CameraX + SphereSLAM, planar-only).
*   **Mockup Mode:** Fast tools for previewing the design and its blend mode on top of a still wall photo.
*   **Trace (Lightbox):** Full-brightness surface for copying onto paper with a touch lock that lets nothing through, hidden system bars, and physical-volume-button exit (Up, Down, Up, Down).
*   **Overlay (fallback, not a mode you pick):** offered only when AR cannot track — the reference image over the live camera (CameraX) with adjustable opacity, fixed to the screen.
*   **Design:** Placement and legibility tools for the one design image being traced — opacity/brightness/contrast/saturation/colour-balance, invert, outline extraction, and subject isolation. There is exactly one design image; compositing several images into one is the companion design app's job, not this app's.

## Licensing
GraffitiXR is **source-available, not open source.** The app, the `core:*` modules, and the AR / SLAM / teleological engine are licensed under **PolyForm Noncommercial 1.0.0** ([`/LICENSE`](LICENSE)); the declared extension API surface and asset importers are **MIT** ([`docs/licenses/MIT.txt`](docs/licenses/MIT.txt)). The **compiled app is free for anyone to use, including paid commissions** — the noncommercial term binds re-use of the *source*, not muralists doing paid work. See [`docs/LICENSING.md`](docs/LICENSING.md) for the authoritative, path-by-path layout and precedence. Bundled third parties (OpenCV, U²-Net, …) keep their own upstream licenses.

## Architecture
Strictly decoupled multi-module Clean Architecture:
*   `:app` — Navigation, camera orchestration, and Hilt dependency injection.
*   `:feature:ar` — ARCore session management, `ArRenderer`, and SLAM data processing.
*   `:feature:editor` — Editing and adjusting the one design image.
*   `:feature:dashboard` — Project library, onboarding, and settings.
*   `:core:nativebridge` — Native C++ engine (`MobileGS`), JNI bridge, and relocalization threads. OpenCV itself is a Maven Central dependency (`org.opencv:opencv`), not a vendored module.
*   `:android_collaboration_module` — peer-to-peer networking for Link (host ↔ guest; see Key Features above).
*   `:core:data` / `:core:domain` / `:core:common` — Unified data layer and wearable abstraction.
*   `:core:design` — Shared Compose design system (reusable controls and overlays).

## Documentation
- [Architecture Overview](docs/ARCHITECTURE.md)
- [Native Engine Details](docs/NATIVE_ENGINE.md)
- [SLAM Setup & Relocalization](docs/SLAM_SETUP.md)
- [Teleological SLAM](docs/TELEOLOGICAL_SLAM.md)
- [Performance Guide](docs/performance.md)
- [Testing Strategy](docs/testing.md)
- [Data Formats](docs/data_formats.md)
- [Contributing](docs/contributing.md)
- [Release & Google Play Delivery](docs/RELEASE.md)
