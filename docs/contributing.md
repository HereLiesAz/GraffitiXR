# Contributing to GraffitiXR

We welcome pull requests, but this is a specialized tool with strict architectural constraints. Read this before writing code.

## ⛔ The Three Hard Rules

1.  **NO NEW CLOUD FEATURES.**
    * Do not add "Social Sharing" features that upload data.
    * This tool is designed for off-grid usage. PRs adding network dependencies will be closed immediately.
    * The network use that exists (ARCore Cloud Anchors, the launch update check, LAN co-op) is listed in
      [`en/PRIVACY_POLICY.md`](en/PRIVACY_POLICY.md); a change to it must update that text.

2.  **FOLLOW THE STAGE BAR UI.**
    * The navigation rail is retired. Modes, Projects and tools live in the chrome described in
      [`UI_UX.md`](UI_UX.md) (`StageChrome.kt`); add new controls there, not as a rail item.
    * A control that cannot be used is hidden, not disabled.

3.  **NATIVE SAFETY.**
    * The C++ layer manages its own memory.
    * If you touch the JNI bridge, you must verify that `delete` is called on the native side when the Kotlin `ViewModel` clears. Memory leaks here will crash the OS process.

## 🔬 Code Style

* **Kotlin:** Follow the official Android Kotlin Style Guide. Use trailing commas.
* **Linting:** We use **Detekt** for static analysis. Run `./gradlew detekt` before submitting.
* **C++:** Google C++ Style Guide.
    * Use `std::shared_ptr` where possible, but raw pointers are used in the hot render loop for performance.
    * **Comments:** Comment the *why*, not the *what*.

## 🧪 Testing

* **CI:** No workflow builds or tests a pull request. Run `./gradlew testDebugUnitTest detekt` and
  build the app yourself before submitting.
* **Unit Tests:** Required for all ViewModel logic (`src/test`). See [`testing.md`](testing.md) for
  the current test organization, how to list the current files, and mock patterns.
* **UI Tests:** There are no instrumented (`src/androidTest/`) tests in this repository yet — see
  `testing.md` §3. Verify UI changes by running the app.
* **Native changes:** Run the host-side GoogleTest suite, `tools/run_native_host_tests.sh` (see
  `testing.md` §2; no CI runs it). There is no on-device debug visualization to check against. Also verify with the "Wall Test" (`testing.md` §4) and, for JNI
  signature changes, `./gradlew :core:nativebridge:testDebugUnitTest` (`NativeMethodAritySignatureTest`
  catches a drifted parameter count, not a drifted type).

---
*Documentation updated on 2026-09-04: removed the Voxel Memory visualization and "Lens Mode" hardware-stereo verification steps (neither exists — see `NATIVE_ENGINE.md`), pointed at the real test tiers in `testing.md`. Prior update: 2026-04-24, Persistent Voxel Memory and Pocket-Ready recovery implementation — the subsystem that update described was later deleted.*
