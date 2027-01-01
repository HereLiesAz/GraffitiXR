# Lessons
- Push written code to GitHub at once (draft PR, say what is unchecked); never hold it for local checks, polish or agents. Anything pinned to a screen edge must clear the stage chrome.

~~~
- Convey scrub fields live in HereLiesAz/convey, not hereliesaz/conveyance. Conveyance is the ruleset; convey is the library.
- Before building on a dependency, check that its artifacts resolve. Sandbox Maven 429s are rate limits, not code errors; never remove the dependency for them.
- Derive state (stage) from existing state; do not store a second copy.
- Do not document an unlanded design as live behavior. Mark it in-progress until the phase merges.
- GitHub here: REST only. Open PRs as draft with `gh api --input file.json`; avoid `-f base=main` and `branch -f` (hook false-positive).
~~~

~~~
- A control that cannot be used right now is not shown (user rule). No greyed, locked or disabled controls: filter them out of lists, switches and chip rows.
- "Change the appearance of convey's components" means match the former UI: rectangles with outlines, and the old palette (hot pink, cyan, neon green on black, white text). I invented an orange palette and left convey pills; the user did not ask for either. Read what the app looked like before changing its look. convey 0.8.8 has `ConveyShapeSet.Rectangle` (0.8.7 did not), so chips use it plus an accent outline and scrub fields use Square.
- Adopt convey's elements as designed; never hide or work around a part of one (a slider's title, its value). Lay the screen out around it. If a lever is missing (the font), say so; the owner adds it to convey.
~~~
- A hold-to-confirm control replaces the confirmation popup; never both. Put the `ConveyHold` on the control itself (project card delete is an X you hold); a popup, where one is unavoidable, confirms with a plain button.
- A scripted edit must search for its end marker AFTER its start index (`s.index(end, start)`). A marker that also appears earlier in the file made the slice run backwards and copied about 250 lines of `MainActivity.kt` twice ("Conflicting declarations", main build red). After any scripted edit, diff against the last good version and check the diff is the size you expect.
- Emulator runs (any emulator-based CI job or test) are not approved: never run, trigger, read the logs of, debug or offer to fix them. Judge builds by compile, lint, unit-test and release workflows only.
- Camera ownership changes (ARCore shared camera, session start) do not go on a mergeable PR until run on a phone; unit tests and a release build prove nothing about them. PR 2208 broke AR and was reverted.

- 2026-12-28: When comparing another app's tracker with the teleological SLAM, say plainly whose limit is whose. The SLAM is built to survive paint over the Doodle; never imply otherwise by leaving the subject of "it will break" unclear.
- The suggested Doodle is meant to be a dense, overlapping jumble of many characters.
- 2026-12-29: Do not build or run tests here before merging; GitHub runs the tests (user rule). "Merge" means merge.

- Coaching animations show only the phone moving. No drawn wall or scenery.
- Link: by default both phones contribute to tracking and the hand phone swipes between views; a Settings mode makes the hand phone view-only. It is a design requirement, so missing code is a gap, not a new feature.
- 2026-12-29: Say "Doodle", not "marks", in anything the user reads. Instructions are terse.
- Type-check changed Kotlin (kotlinc, no Gradle) before pushing: #2226 put a `Stage?` into a `Stage` parameter and broke `main`.
- Async image/mask work must publish the full input key with its result. Source-bitmap identity alone does not prove a rendered mask matches the active step; consumers must gate on exact plan-key equality and test stale-result rejection.
- 2026-12-30: #2231 and a second session built the same two phases in parallel. Fetch main and check open PRs before starting a phase.
- 2026-12-30: A compile error in an untouched file is real until a build proves otherwise: `CoopHostQrOverlay.kt` was written off as a classpath mismatch and broke `main`. Check the release-aab commit status on `main` after every merge.

- 2026-12-30: Validate project IDs at every filesystem boundary, not only import/load. File cleanup must prove canonical parent and expected filename; artifact writes serialize against deletion and never recreate a missing project.
- 2026-12-30: Bound peer-delta queues by both operation count and encoded bytes. On overflow, resync from the authoritative snapshot rather than silently dropping deltas or retaining an unbounded backlog.

- 2026-12-30: Use android-actions/setup-android@v4 in new workflows. v3's default package set still requests the deprecated Android SDK `tools` package, which Google no longer serves; if v3 must be used, set `packages: platform-tools` explicitly.
- 2026-12-30: JNI strings from `GetStringUTFChars` are invalid after `ReleaseStringUTFChars`; log or copy the value before releasing it.
- 2026-12-30: Distortion-head training must load the exact MIT rpautrat SuperPoint source and checkpoint used by the shipped ONNX model. Never reuse `convert_superpoint.py` or a generic checkpoint override: that script still contains the incompatible Magic Leap architecture and non-commercial weights URL.
- 2026-12-30: When a new legitimate relocation path reuses a descriptor-specific helper, update source-pinned callsite counts and assert the new path explicitly. A stale source-count assertion is a test regression, not evidence that the runtime path is wrong.
- 2026-12-30: Centralized target workflows are inert trackers, not dispatch proxies. Preserve the registered trigger contract, use the `central-run-tracker` marker, and keep permissions empty; the repository webhook starts central execution. Never add `WORKFLOWS_GATEWAY_URL` or OIDC dispatch logic to a target tracker.
- 2026-12-30: Before committing a central workflow tracker, compare each `central-source-sha256` against the current registry manifest; a one-character mismatch breaks source recovery during the next repository sync.
- 2026-12-30: A central tracker must preserve the registered trigger structure exactly, including a null-valued `workflow_dispatch:`; do not normalize it to an empty mapping `{}` because the sync validator compares parsed trigger data.
- 2026-12-30: Android API 37's SDK package is `platforms;android-37.0`, not `platforms;android-37`. Use the exact published package ID in `sdkmanager` and assert the expected platform directory exists. Match the workflow JDK to the project's Java source level: GraffitiXR compiles source release 21, so Android Gradle builds must use JDK 21. Also respect the app's custom APK name (`GraffitiXR-${variant.name}-${version}.apk`) when uploading artifacts; do not assume AGP's default `app-debug.apk` filename.

- 2026-12-30: Project-specific model export/evaluation builds belong in target-local CI, not a one-off central workflow. Include the pinned `HereLiesAz/workflows/.github/actions/ci-report` composite action and grant `id-token: write`; this registers the workflow as `local`/`ci: true` without central secrets or a bespoke capability. Keep training in the owner's chosen training environment; GitHub CI should export/package/evaluate artifacts only.

- 2026-12-30: For DEX VerifyErrors, inspect the exact shipped AAB and matching mapping artifact, not just the source stack trace. Check the DEX method's register count and the actual failing instruction; a method over 256 registers can expose R8's 8-bit register-allocation/rematerialization bugs. The mapping header's R8 version is authoritative. Compare the method bytecode across adjacent releases before blaming source changes.


- 2026-12-31: When dependency verification metadata is missing, resolve the exact target configuration with Gradle `--write-verification-metadata sha256` on the required JDK, inspect every generated component/artifact, and commit only the missing entries. Never bypass verification or invent checksums. Compare same-version lineage where available and keep verification enabled in the final build.

- 2026-12-31: Keep workflow branch filters aligned with maintained branches. If a feature branch is deleted, retarget the smoke to a maintained branch or manual dispatch and update the central registry digest/profile alias with the target tracker header.

- 2026-12-31: When a centrally registered workflow source changes, update the target tracker digest only after the central manifest/profile is updated. For PyTorch CPU smoke jobs, verify the exact pinned wheel still exists on the CPU index for the configured Python version.

- 2026-12-31: Release trackers must not run on arbitrary `main` pushes or every path except the version file. Use positive app/build path filters so a smoke-workflow or documentation update cannot publish a new Android release.

- 2026-12-31: Keep the documented CPU smoke dependency pin aligned with both the registered workflow source and the effective central CI profile; the profile's `pre_command` can override the source YAML.

- 2026-12-31: The one-batch CPU smoke can have an undefined ROC AUC when its tiny validation set contains one class. Use the trainer's guaranteed `head_last.pth` for CI export; reserve `head_best.pth` for full training with a valid validation metric.

- 2027-01-01: A named part of the UI ("the stencil size UI") can exist in more than one of the user's apps. Find it in the app being discussed and confirm before changing a sibling repository.
- 2027-01-01: Before deleting an enum entry or string, grep every module for it. Removing `HelpTopic.TYPE` with one screen broke three others. After a merge, read the release result; no workflow compiles a PR.
