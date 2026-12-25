#!/usr/bin/env python3
"""Static invariants for GraffitiXR's dual ARCore/SphereSLAM architecture.

This is intentionally a narrow source-level guard, not a Kotlin parser. It protects three product
invariants that are easy to accidentally regress during UI/renderer refactors:

1. AR mode stays reachable even when ARCore is unavailable.
2. The standalone CameraX + SphereSLAM branch never constructs or imports an ARCore Session.
3. Hybrid SphereSLAM may correct the artwork only through the explicit metric/timestamp/PoseFusion
   seam; it must never replace the primary ARCore view/projection matrices.
4. MobileGS tracking validity is backend-neutral, and standalone self-grow/map points remain in the
   centred SphereSLAM fingerprint frame rather than passing through an ARCore-world conversion.
5. The standalone runtime never reaches ARCore-only hit-test/depth/anchor/perception APIs and exposes
   an explicit canonical-wall hit-test seam instead.
6. Co-op never installs peer geometry without a protocol-v3 backend/scale/wall-frame contract.
7. Standalone analysis drops stale frames rather than queueing them: the shared CameraX controller
   pins STRATEGY_KEEP_ONLY_LATEST and the standalone analyzer does no asynchronous per-frame work.

If a future, legitimate architecture change trips this check, update the check together with the
new explicit seam. Do not simply weaken/remove it.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FAILURES: list[str] = []


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def fail(message: str) -> None:
    FAILURES.append(message)


main_activity = read("app/src/main/java/com/hereliesaz/graffitixr/MainActivity.kt")
main_screen = read("app/src/main/java/com/hereliesaz/graffitixr/MainScreen.kt")
ar_renderer = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/rendering/ArRenderer.kt"
)
standalone_analyzer = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/SphereSlamStandaloneTrackingAnalyzer.kt"
)
mobile_gs_cpp = read("core/nativebridge/src/main/cpp/MobileGS.cpp")
mobile_gs_h = read("core/nativebridge/src/main/cpp/include/MobileGS.h")
graffiti_jni = read("core/nativebridge/src/main/cpp/GraffitiJNI.cpp")
slam_manager = read(
    "core/nativebridge/src/main/java/com/hereliesaz/graffitixr/nativebridge/SlamManager.kt"
)
ar_view_model = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/ArViewModel.kt"
)
standalone_wall_hit = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/StandaloneWallHitTest.kt"
)
coop_peer_analyzer = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/CoopPeerDoodleAnalyzer.kt"
)
coop_spatial_frame = read(
    "core/common/src/main/java/com/hereliesaz/graffitixr/common/model/CoopSpatialFrame.kt"
)
coop_protocol = read(
    "collab/src/main/java/com/hereliesaz/graffitixr/core/collaboration/wire/ProtocolVersion.kt"
)
coop_handshake = read(
    "collab/src/main/java/com/hereliesaz/graffitixr/core/collaboration/wire/HandshakePayloads.kt"
)

# 1. AR reachability must not be gated by ARCore availability.
mode_assignment = re.search(r"val\s+showArModeEntry\s*=\s*([^\n]+)", main_activity)
if not mode_assignment:
    fail("MainActivity no longer declares showArModeEntry; review AR-mode reachability.")
else:
    expression = mode_assignment.group(1).strip()
    if expression != "true":
        fail(
            "AR mode must stay reachable on non-ARCore devices; "
            f"showArModeEntry is currently: {expression}"
        )

# 2. Standalone classes and the non-ARCore MainScreen branch may not touch ARCore Session.
# SphereSlamStandaloneSession now lives in the published SphereSLAM artifact, so its
# ARCore-independence is enforced in that library's own CI rather than from a source path here.
standalone_paths = [
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/SphereSlamStandaloneOverlay.kt",
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/SphereSlamStandaloneTrackingAnalyzer.kt",
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/CoopPeerDoodleAnalyzer.kt",
]
for path in standalone_paths:
    text = read(path)
    if "com.google.ar.core" in text:
        fail(f"{path} imports/references ARCore; standalone must remain ARCore-independent.")
    if re.search(r"\bSession\s*\(", text):
        fail(f"{path} constructs Session(...); standalone must not construct an ARCore Session.")

branch_start = main_screen.find("} else if (!arUiState.isArCoreAvailable) {")
branch_end_marker = "\n                    } else {\n                        var glView"
branch_end = main_screen.find(branch_end_marker, branch_start + 1) if branch_start >= 0 else -1
if branch_start < 0 or branch_end < 0:
    fail("Could not locate MainScreen's non-ARCore standalone branch.")
else:
    # Do not search for the first nested "} else {" inside the branch: Compose callbacks contain
    # their own conditionals. Anchor the end at the outer ARCore branch's distinctive glView setup.
    standalone_branch = main_screen[branch_start:branch_end]
    forbidden = {
        "Session(": "constructs an ARCore Session",
        "ArRenderer(": "constructs the ARCore renderer",
        "setArMode(true": "enables the ARCore-backed runtime",
    }
    for token, reason in forbidden.items():
        if token in standalone_branch:
            fail(f"MainScreen standalone branch {reason}: found {token!r}.")
    if "SphereSlamStandaloneOverlay(" not in standalone_branch:
        fail("MainScreen non-ARCore branch no longer mounts SphereSlamStandaloneOverlay.")

# 3. Hybrid ArRenderer keeps ARCore primary and admits KPM only through the explicit fusion seam.
if "ArCorePoseSource()" not in ar_renderer:
    fail("ArRenderer no longer declares ArCorePoseSource as the hybrid primary pose source.")
if "poseSource.sample(viewMatrix, projMatrix" not in ar_renderer:
    fail("ArRenderer primary view/projection matrices no longer flow through poseSource.sample().")

allowed_tracker_calls = {
    "reset",
    "clearReference",
    "setReference",
    "submitFrame",
    "latestObservation",
    "currentReferenceGeometry",
    "close",
    # Anticipation: what KPM learns and searches (the half-sphere views); no pose path.
    "addAnticipatedViews",
    "setSearchableAnticipatedViews",
}
tracker_calls = set(re.findall(r"sphereSlamTracker\.(\w+)\s*\(", ar_renderer))
unexpected = sorted(tracker_calls - allowed_tracker_calls)
if unexpected:
    fail(
        "ArRenderer added an unreviewed SphereSLAM tracker call "
        f"({', '.join(unexpected)}); preserve the explicit hybrid fusion seam."
    )

# The sidecar math (metric page rectification, timestamp pairing, gates/solve, page frames,
# agreement-gated anchor-local fusion) is SphereSLAM's com.hereliesaz.sphereslam.sidecar package;
# ArRenderer stays the only place it is wired to ARCore, and the correction still lands only in
# PoseFusion (which delegates its hybrid path to sidecar.HybridAnchorFusion).
required_hybrid_literals = (
    "sidecar.MetricPageRectification",
    "hybridPoseHistory.add(frame.timestamp, mappingViewMatrix, backbone)",
    "sidecar.HybridKpmCorrection.solve(",
    "poseFusion.currentAnchorFromHybridObservation(",
)
for token in required_hybrid_literals:
    if token not in ar_renderer:
        fail(f"Hybrid KPM correction seam is incomplete: missing {token!r} in ArRenderer.")

# Qualified Kotlin calls are routinely wrapped after the class/object name. Match semantic token
# order while tolerating whitespace/newlines instead of making source formatting a CI invariant.
if not re.search(r"HybridPageFrame\s*\.\s*worldFromPage\s*\(", ar_renderer):
    fail("Hybrid KPM correction seam is incomplete: missing HybridPageFrame.worldFromPage call.")

pose_fusion = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/anchor/PoseFusion.kt"
)
if "HybridAnchorFusion()" not in pose_fusion or "hybrid.currentAnchor(" not in pose_fusion:
    fail(
        "PoseFusion's hybrid path no longer delegates to SphereSLAM sidecar.HybridAnchorFusion; "
        "the repeated-observation agreement gate before a large KPM correction must stay."
    )

for raw_kpm_pose_name in ("cameraFromPage3x4", "pageToCamera3x4"):
    if raw_kpm_pose_name in ar_renderer:
        fail(
            "ArRenderer directly consumes raw KPM "
            + raw_kpm_pose_name
            + "; raw observations must be converted inside HybridKpmCorrection before "
            + "PoseFusion sees them."
        )

# The primary renderer view/projection still come only from PoseSource. KPM is permitted to alter
# anchorMatrix through PoseFusion, never viewMatrix/projMatrix themselves.
for forbidden in (
    "System.arraycopy(hybrid",
    "viewMatrix = sphereSlam",
    "projMatrix = sphereSlam",
):
    if forbidden in ar_renderer:
        fail(f"Hybrid KPM appears to write primary renderer camera state: found {forbidden!r}.")

# 4. MobileGS frame/tracking state must be backend-neutral and preserve standalone object space.
for path, text in {
    "MobileGS.cpp": mobile_gs_cpp,
    "MobileGS.h": mobile_gs_h,
    "GraffitiJNI.cpp": graffiti_jni,
    "SlamManager.kt": slam_manager,
    "ArRenderer.kt": ar_renderer,
    "SphereSlamStandaloneTrackingAnalyzer.kt": standalone_analyzer,
}.items():
    for legacy in ("setArCoreTrackingState", "mIsArCoreTracking", "nativeSetArCoreTrackingState"):
        if legacy in text:
            fail(f"{path} still contains legacy backend-specific tracking symbol {legacy}.")

if "setTrackingPoseValid(acceptedView != null)" not in standalone_analyzer:
    fail(
        "Standalone analyzer no longer marks MobileGS pose validity from the accepted KPM pose "
        "for the same frame."
    )
if "mWallKeypoints3D.push_back(newPts[i]);" not in mobile_gs_cpp:
    fail(
        "MobileGS self-grow no longer appends back-projected points directly in doodle space; "
        "review standalone centred-page frame preservation."
    )
if "mMapPoints3D.push_back(cv::Point3f(P.x, P.y, P.z));" not in mobile_gs_cpp:
    fail(
        "MobileGS feature-map growth no longer stores the doodle-frame intersection directly; "
        "review standalone centred-page frame preservation."
    )

# 5. Standalone equivalents must fail closed instead of reaching ARCore-only APIs.
standalone_forbidden = {
    "frame.hitTest": "ARCore Frame.hitTest",
    "acquireDepthImage": "ARCore Depth API",
    "createAnchor(": "ARCore Anchor creation",
    "PlaneRenderer": "ARCore plane renderer",
    "PointCloudRenderer": "ARCore point-cloud renderer",
    "ArDebugRenderer": "ARCore perception debug renderer",
}
for path in standalone_paths:
    text = read(path)
    for token, meaning in standalone_forbidden.items():
        if token in text:
            fail(f"{path} reaches {meaning} through token {token!r}; standalone must use an explicit equivalent.")

if "object StandaloneWallHitTest" not in standalone_wall_hit:
    fail("Standalone canonical wall hit-test seam is missing.")
for required in ("wallLocked", "coveredRegions", "Vec3(x, y, 0f)"):
    if required not in standalone_wall_hit:
        fail(f"StandaloneWallHitTest lost required fail-closed/canonical-wall contract token {required!r}.")

if 'GlassesSessionState.Fallback("Standalone wall calibration for glasses is not implemented yet")' not in ar_view_model:
    fail("Standalone wearable calibration no longer fails closed before the ARCore hit-test path.")
if (
    "probe: skipped; ARCore-only depth probe requires positively resolved ARCore capability"
    not in ar_view_model
):
    fail("ARCore-only stereo/depth probe no longer requires positively resolved ARCore capability.")
if "(!capability.isArCoreAvailabilityResolved || !capability.isArCoreAvailable)" not in ar_view_model:
    fail("setArMode no longer fails closed while ARCore availability is unresolved/unavailable.")

# 6. Co-op peer geometry must be framed explicitly before either backend consumes it.
_coop_version = re.search(r"const val CURRENT: Int = (\d+)", coop_protocol)
if _coop_version is None or int(_coop_version.group(1)) < 3:
    fail("Co-op protocol must remain v3+ while spatial-frame metadata is required.")
for token in ("localBackend: CoopTrackingBackend", "spatialFrame: CoopSpatialFrame"):
    if token not in coop_handshake:
        fail(f"Co-op handshake/bulk payload lost required spatial token {token!r}.")
for token in ("doodleFromWall", "supportsGuest", "NORMALIZED_PAGE"):
    if token not in coop_spatial_frame:
        fail(f"CoopSpatialFrame lost required frame/scale contract token {token!r}.")
if "slam.alignToPeer(peerBytes)" not in coop_peer_analyzer:
    fail("Standalone peer-doodle tracker no longer installs the validated co-op doodle.")
if "CoopPeerWallPoseSolver" not in coop_peer_analyzer:
    fail("Standalone peer-doodle tracker no longer composes PnP into the host wall frame.")
if "localBackend = localBackend" not in ar_view_model or "spatialFrame.doodleFromWall" not in ar_view_model:
    fail("ArViewModel no longer routes validated co-op backend/frame metadata to peer alignment.")
for required in (
    "isDepthApiSupported = false",
    "isHardwareStereoActive = false",
    "currentCenterDepth = -1f",
):
    if required not in ar_view_model:
        fail(f"Standalone tracking no longer clears stale ARCore depth state: missing {required!r}.")

# 7. Latency over throughput for standalone analysis.
camera_preview = read("feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/CameraPreview.kt")
# Match the ASSIGNMENT, not a file-wide token: the constant surviving in a comment or import while
# the property is removed or set to something else must fail.
# Block comments go first, so a commented-out assignment inside /* */ cannot satisfy the match.
_code = re.sub(r"/\*.*?\*/", "", camera_preview, flags=re.S)
_code = "\n".join(line.split("//", 1)[0] for line in _code.splitlines())
if not re.search(
    r"imageAnalysisBackpressureStrategy\s*=\s*(?:androidx\.camera\.core\.)?ImageAnalysis\.STRATEGY_KEEP_ONLY_LATEST\b",
    _code,
):
    fail("Shared CameraX controller must assign imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST.")
standalone_analyzer = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/SphereSlamStandaloneTrackingAnalyzer.kt"
)
standalone_analyzer = re.sub(r"/\*.*?\*/", "", standalone_analyzer, flags=re.S)
# One reviewed exception: updatePrecisionLayer() (called from the UI, never per frame) runs a KPM rebuild on
# its own executor, latest request wins. Exactly these two statements are exempt, and only with that
# latest-wins slot in place; any other thread, executor submit or coroutine still fails below.
precision_thread = 'Thread(r, "graffitixr-precision-layer")'
precision_submit = "precisionExecutor.execute {"
if "pendingPrecisionLayer.getAndSet(null)" not in standalone_analyzer:
    fail("Standalone precision-layer swap is no longer latest-wins (pendingPrecisionLayer.getAndSet(null)).")
for allowed in (precision_thread, precision_submit):
    if standalone_analyzer.count(allowed) > 1:
        fail(f"Standalone analyzer repeats the reviewed precision-layer statement {allowed!r}.")
    standalone_analyzer = standalone_analyzer.replace(allowed, "", 1)
for token in ("launch(", "launch {", "async {", "async(", "runAsync", ".execute(", ".submit(", "Thread("):
    if token in standalone_analyzer:
        fail(
            f"Standalone analyzer starts asynchronous work ({token!r}); per-frame work must stay synchronous "
            "so backpressure bounds the queue."
        )
# The analyzer's one off-thread job (optional MiDaS depth) must stay drop-if-busy: at most one in
# flight, never a queue that could build a backlog behind the analysis thread.
standalone_depth = read(
    "feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/StandaloneDepthScheduling.kt"
)
if "busy.compareAndSet(false, true)" not in standalone_depth:
    fail("Standalone depth worker is no longer drop-if-busy; it must never queue depth jobs.")

if FAILURES:
    print("SphereSLAM architecture invariant check FAILED:", file=sys.stderr)
    for item in FAILURES:
        print(f"  - {item}", file=sys.stderr)
    raise SystemExit(1)

print(
    "SphereSLAM architecture invariant check OK: AR mode remains reachable, standalone is "
    "ARCore-independent, hybrid KPM corrects only through metric timestamped PoseFusion, ARCore-only perception APIs stay "
    "behind explicit backend boundaries, and co-op geometry is explicitly framed."
)
