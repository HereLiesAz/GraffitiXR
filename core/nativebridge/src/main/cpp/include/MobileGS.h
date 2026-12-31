#pragma once
#include <functional>
#include <algorithm>
#include <opencv2/opencv.hpp>
#include <opencv2/geometry.hpp>
#include <opencv2/calib3d.hpp>
#include "SuperPointDetector.h"
#include "DistortionHead.h"
#include "LowLightEnhancer.h"
#include "PassEvidence.h"
#include "TargetComposer.h"
#include "PixelCheck.h"
#include "GravityPnP.h"
#include <cmath>
#include <limits>
#include <mutex>
#include <vector>
#include <unordered_map>
#include <string>
#include <thread>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <GLES3/gl3.h>

// glm::mat4 is used directly below (growMapFromReloc); NativeUtil.h previously pulled this in as a
// side effect of its (now-removed, dead-code) camToWorld/compileShader helpers.
#include <glm/glm.hpp>

class MobileGS {
public:
    MobileGS() {}
    ~MobileGS();

    void initialize(int width, int height);
    // Only viewMat is actually stored (mViewMatrix, read by the rectification pass and the reloc
    // worker's frame snapshot). projMat has no reader anywhere in this engine; see updateCamera's
    // definition for why that half is a logged no-op rather than a real write.
    void updateCamera(float* viewMat, float* projMat);
    void updateLightLevel(float level);
    /**
     * The low-light enhancement every native detect path applies (Zero-DCE, when bundled, under
     * kLowLightThreshold), for detectors that run outside native (the ORB builds), so their
     * descriptors stay comparable with live reloc frames. False when nothing was done.
     */
    bool enhanceIfDark(const cv::Mat& image, cv::Mat& out);
    void updateAnchorTransform(float* transformMat);
    // Deliberately a no-op: neither the angular nor linear velocity this receives is read anywhere
    // in this engine (there is no deblur or motion-compensation consumer). Kept as a callable,
    // logged no-op (same pattern as setStageEnabled below) rather than deleted so existing
    // JNI/Kotlin call sites don't need to change.
    void updateDeviceMotion(float* angularVel, float* linearVel);

    // Backend-neutral validity for the pose most recently supplied through updateCamera().
    // True means the pose belongs to THIS camera frame and is safe for pose-dependent helpers;
    // false means updateCamera may still contain the last accepted pose and must not be treated live.
    void setTrackingPoseValid(bool isValid);
    void restoreWallDoodle(const cv::Mat& descriptors, const std::vector<cv::Point3f>& points3d);
    // Ingest a doodle built from triangulated metric marks (no depth source): also fixes the
    // doodle anchor pose and the intrinsics the reloc PnP should use.
    //
    // viewMatrix16 (optional, GL-convention world->camera at capture) enables the plane-guided
    // rectification pass in relocThreadFunc. Without it computeRectifyHomography bails and oblique
    // views get no correction — which was the case for EVERY doodle built this way, since only
    // generateDoodle (the depth path, disabled) ever set it.
    //
    // regions (optional, IMPLEMENTATION.md Phase 2) is one Footprint::Region ordinal per 3D point.
    // INSIDE and BAND points sit under or at the edge of the artwork. The reloc correspondence build
    // keeps them until the paint grid has their cell painted and the locks have stopped seeing them
    // (kCoveredStaleLocks); they are never counted as backbone.
    // EMPTY MEANS ALL BACKBONE, reproducing pre-Phase-2 behaviour exactly for legacy doodles.
    void restoreWallDoodleMetric(const cv::Mat& descriptors, const std::vector<cv::Point3f>& points3d,
                                      const float* anchorMatrix16, const float* intrinsics4,
                                      const float* viewMatrix16 = nullptr,
                                      const std::vector<uint8_t>& regions = {});
    // Drop the stored wall doodle (marks + co-registration). Needed because a doodle is
    // otherwise process-lifetime state: the restore calls above only ever REPLACE it, so a project
    // with no doodle of its own would keep relocalizing against whatever wall was doodled
    // earlier in the session. Reloc already treats an empty doodle as "nothing to match".
    void clearWallDoodle();
    // Persistent wall *feature* map (lean reloc backbone; docs/RELOC_MAP_DESIGN.md), co-registered to
    // the doodle anchor. Restore replaces the stored map (confidence/obs optional). Reloc matching
    // against it and growing it have their own switches, below.
    void restoreWallFeatureMap(const cv::Mat& descriptors, const std::vector<cv::Point3f>& points3d,
                               const std::vector<float>& confidence, const std::vector<int>& obs,
                               const float* anchorMatrix16, const float* intrinsics4);
    void clearWallFeatureMap();
    int getMapPointCount() const { std::lock_guard<std::mutex> lock(mMutex); return (int)mMapPoints3D.size(); }
    uint64_t getWallFeatureMapRevision() const { return mMapRevision.load(std::memory_order_relaxed); }
    // Phase 3b: pack the live feature map (points/descriptors/confidence/obs + co-registration) into a
    // self-describing little-endian blob for .gxr persistence; empty if there's no map. Race-free (one lock).
    std::vector<uint8_t> exportWallFeatureMap() const;
    // Phase 2b: gate live map-matching in relocThreadFunc. The engine starts with it off; the app
    // pushes the user's setting, which is on by default.
    void setMapRelocEnabled(bool e) { mMapRelocEnabled.store(e, std::memory_order_relaxed); }
    // Phase 3: passively grow the feature map from reloc-locked frames. Off in the engine until the
    // app pushes its setting, and independent of
    // the match flag (accumulate without matching, or match a persisted map without growing).
    void setMapBuildEnabled(bool e) { mMapBuildEnabled.store(e, std::memory_order_relaxed); }

    // Sphere map Phase 2 (docs/SPHERESLAM_SPHERE_MAP.md): MiDaS depth → radial map-point placement.
    //
    // Stash the latest per-keyframe monocular depth map (MiDaS inverse depth, larger = nearer),
    // downscaled to w*h and corresponding to a frameW*frameH camera frame. Thread-safe; a copy is
    // taken. Passing data==nullptr (or an empty map) clears it, restoring pure wall-plane placement.
    void setLatestDepthMap(const float* data, int w, int h, int frameW, int frameH);
    // Gate depth-calibrated radial placement in growMapFromReloc. Default OFF — with it off, or with no
    // stashed depth, the map builds exactly as before (wall-plane back-projection only), so the classic
    // planar path is byte-for-byte unchanged. Standalone + feature-map flag opts in.
    void setDepthPlacementEnabled(bool e) { mDepthPlacementEnabled.store(e, std::memory_order_relaxed); }
    // Surface outline: the user's outline of the wall or canvas, as [n] vertices (x,y,z each) in the
    // doodle frame, in order, coplanar on the wall. While set, the persistent map neither keeps nor
    // grows features that lie ON that wall plane but OUTSIDE the outline (a ladder, a neighbouring
    // mural, a parked car's reflection); features off the plane (the surroundings) are untouched. n == 0
    // clears it; the map is not restored (it relearns). Returns false, and clears nothing, for fewer
    // than 3 vertices, a non-finite value, or a degenerate (zero-area) shape. Thread-safe.
    bool setSurfaceOutline(const float* xyz, int n);
    // Something in front of the wall (non-zero), row-major, [width] to a row, over the whole upright frame.
    void setTransientMask(const uint8_t* mask, int size, int width);
    bool hasSurfaceOutline() const { std::lock_guard<std::mutex> lock(mMutex); return !mOutline2D.empty(); }
    // Edges-only tracking (a project with a surface outline and NO wall doodle). Native then treats the
    // OUTLINE'S OWN FRAME E (the overlay base frame the corners were drawn in; hand the corners to
    // setSurfaceOutline as (x, y, 0)) as the "doodle frame" and runs runEdgesOnlyPass in place of the
    // feature pass, which has nothing to match. Two inputs drive it:
    //  * setEarthFrame(record of E): lets a camera that has lost, or never had, tracking be guessed from the
    //    compass and snapped onto the corners seen in the image. The result is published exactly like a PnP
    //    solve (pose camFromE, seq, counts), with each corner standing for kEdgeFixCornerWeight inliers so
    //    PoseFusion's feature-count gates read it; a fix needs kEdgeFixMinCorners corners.
    //  * setEdgesWorldFromFrame(worldFromE): the renderer's live overlay base frame while its anchor is
    //    trusted. While it is fresh (kEdgesWorldFrameMaxAgeMs) native does not hunt: it derives the camera
    //    pose camFromE = diag(1,-1,-1) * relocView * worldFromE for the frame, stores it as the standing pose
    //    WITHOUT bumping the result seq (so fusion never sees it as a new fix), marks the reject code Ok and
    //    runs updatePaintGrid. That is the "paint-sampling pose that needs no Doodle PnP".
    // nullptr clears it. Never used while a wall doodle is loaded.
    void setEdgesWorldFromFrame(const float* worldFromE16);
    // Edge fallback (a project with a wall doodle AND a surface outline). [cornersXyz] are the corners as (x, y, 0)
    // in the overlay base frame E (NOT the doodle-frame outline of setSurfaceOutline); [record12] is E's
    // earth-frame record (the setEarthFrame format), or null. While a doodle is loaded, runRelocPass also runs
    // runEdgeFallbackPass: the compass guess from the record, snapped onto the corners in view, published into
    // a SEPARATE slot (never the doodle's mPnp* result). Often while the doodle has not locked, every
    // kEdgeFbCheckIntervalMs once it has (a cross-check sample). getEdgeFix: 36 floats, the getRelocResult layout
    // (pose camFromE, votes, votes, seq, solve view, -1). Votes 0 = no fix; the seq only ever climbs.
    // null / n < 3 clears the corners and the fix.
    void setEdgeFallback(const float* cornersXyz, int n, const float* record12);
    void getEdgeFix(float* out) const;
    // Pause between reloc passes, locked / hunting. Defaults 200 / 60 ms; the host raises them under
    // device stress (thermal, power-save, low battery). Clamped to [kRelocBackoffMinMs, kRelocBackoffMaxMs];
    // read before each pause, so a change applies from the next pass.
    static constexpr int kRelocLockedBackoffDefaultMs = 200;
    static constexpr int kRelocHuntBackoffDefaultMs = 60;
    static constexpr int kRelocBackoffMinMs = 10;
    static constexpr int kRelocBackoffMaxMs = 2000;
    void setRelocBackoffMs(int lockedMs, int huntMs) {
        mRelocLockedBackoffMs.store(std::clamp(lockedMs, kRelocBackoffMinMs, kRelocBackoffMaxMs), std::memory_order_relaxed);
        mRelocHuntBackoffMs.store(std::clamp(huntMs, kRelocBackoffMinMs, kRelocBackoffMaxMs), std::memory_order_relaxed);
    }
    int relocLockedBackoffMs() const { return mRelocLockedBackoffMs.load(std::memory_order_relaxed); }
    int relocHuntBackoffMs() const { return mRelocHuntBackoffMs.load(std::memory_order_relaxed); }
    /**
     * Why the last relocalization attempt failed to publish a pose. Ordered by how early the gate
     * sits in the pipeline, so the largest value reached is the furthest the attempt got.
     */
    enum RelocReject {
        kRelocOk = 0,            //!< published a pose
        kRelocNoDoodle = 1, //!< no wall doodle yet (or it carries no 3D points)
        kRelocDisabled = 2,      //!< relocalization switched off
        kRelocNoFeatures = 3,    //!< nothing detected in the live frame, or descriptor type mismatch
        kRelocFewMatches = 4,    //!< fewer than 8 correspondences survived the Lowe ratio test
        kRelocPnpFailed = 5,     //!< solvePnPRansac found no consistent pose
        kRelocFewInliers = 6,    //!< PnP solved but fewer than 6 inliers agreed
        kRelocTypeMismatch = 7,  //!< the live descriptors can't compare with the doodle's (e.g. a SuperPoint doodle, SuperPoint unavailable)
        kRelocWallInconsistent = 8, //!< a pose was solved but it cannot be of the outlined wall (wallPoseVerdict)
    };

    /**
     * Whether a relock is trusted enough to promote new marks into the authoritative doodle.
     *
     * This used to be a flat `inliers >= 20`, which could not bootstrap: self-grow is the mechanism
     * that keeps relocalization alive as the original marks get painted over, but a wall whose marks
     * are already half-covered rarely reaches 20 raw inliers, so the doodle could only grow when
     * it was already strong — exactly when it needed to least.
     *
     * The ratio is the quality signal (it is what PoseFusion trusts), so a strong ratio now qualifies
     * at a lower absolute count. A lock of kBigLockInliers or more qualifies at any ratio. RANSAC in
     * the reloc PnP remains the geometric backstop for anything this lets through.
     */
    static bool growTrusted(int inliers, int matches, float inlierSpread = kPromotionNotMeasured) {
        // IMPLEMENTATION.md 3.2 — the SPREAD gate, and it comes first because it is the one that
        // catches the state the match test actively endorses. Twenty inliers clustered in one
        // textured corner produce a confident-looking pose whose rotation is barely constrained: the
        // correspondences pin the camera along the viewing ray but let the wall rotate about the
        // cluster at almost no reprojection cost. Everything in a cluster agrees with everything
        // else, so the inlier RATIO is high in exactly that state.
        //
        // Not-measured FAILS here, which is the opposite of SearchRadius's convention, and the
        // asymmetry is deliberate: there a missing reading must not narrow a search; here a missing
        // reading must not authorise a permanent map mutation. Both fail toward the recoverable
        // outcome, which happens to lie in opposite directions.
        if (!(inlierSpread >= 0.0f) || !std::isfinite(inlierSpread)) return false;
        if (inlierSpread < kMinInlierSpread) return false;
        if (inliers >= kBigLockInliers) return true;     // unchanged: a big lock always qualifies
        if (inliers < kMinInliers || matches <= 0) return false;  // floor — PnP noise below this
        return (float)inliers / (float)matches >= kMinInlierRatio;  // above PoseFusion's 0.5 bar
    }

    /**
     * IMPLEMENTATION.md 3.2 — the inliers' bounding box as a fraction of frame area.
     *
     * Bounding box, not convex hull or covariance: the failure being caught is "all the inliers are
     * in one corner", and a box catches that at a fraction of the cost. It over-reports for two
     * distant clusters — which is correct rather than a false pass, since two clusters DO condition
     * the rotation well. The case it must not miss is the single compact cluster, and a box cannot.
     *
     * Returns kPromotionNotMeasured, NOT 0, when it cannot compute an answer. Zero is a real reading
     * meaning every inlier landed on one pixel — the worst-conditioned state this exists to reject —
     * so absence and worst-case must not share a value.
     */
    static float inlierSpreadOf(const std::vector<cv::Point2f>& pts, float frameW, float frameH) {
        if (pts.empty() || !(frameW > 0.0f) || !(frameH > 0.0f) ||
            !std::isfinite(frameW) || !std::isfinite(frameH)) {
            return kPromotionNotMeasured;
        }
        float minX = std::numeric_limits<float>::max(), minY = std::numeric_limits<float>::max();
        float maxX = -std::numeric_limits<float>::max(), maxY = -std::numeric_limits<float>::max();
        int seen = 0;
        for (const auto& p : pts) {
            // A non-finite point would blow the box out to the whole frame and turn the gate into a
            // rubber stamp on exactly the degenerate input it exists to catch.
            if (!std::isfinite(p.x) || !std::isfinite(p.y)) continue;
            if (p.x < minX) minX = p.x;
            if (p.x > maxX) maxX = p.x;
            if (p.y < minY) minY = p.y;
            if (p.y > maxY) maxY = p.y;
            ++seen;
        }
        if (seen == 0) return kPromotionNotMeasured;
        // Clamped: an inlier can sit fractionally outside the frame after undistortion, and a box
        // larger than the frame would report a spread above 1, which the threshold's units exclude.
        const float w = std::min(1.0f, std::max(0.0f, (maxX - minX) / frameW));
        const float h = std::min(1.0f, std::max(0.0f, (maxY - minY) / frameH));
        return w * h;
    }

    /**
     * PARAMETERS.md section 7. Mirrors `PromotionGate`'s constants; `CorroborationTranslitTest` pins
     * the two sides together, because a value edited here and not there is a silent divergence
     * between the tested reference and the code that actually mutates the map.
     */
    static constexpr int   kBigLockInliers = 20;
    static constexpr int   kMinInliers = 10;
    static constexpr float kMinInlierRatio = 0.6f;
    static constexpr float kMinInlierSpread = 0.04f;
    /** Negative, never 0 — a spread of 0 is a real and maximally bad reading. */
    static constexpr float kPromotionNotMeasured = -1.0f;

    /**
     * IMPLEMENTATION.md 3.4 — Φ, transliterated from `Footprint.of` + `Footprint.classify`.
     *
     * Classifies a point already expressed in the DOODLE frame against the design's placement.
     * Returns kRegionOutside / kRegionBand / kRegionInside, matching the wire ordinals exactly.
     *
     * @param fpFromDesign the design's RIGID model matrix in the doodle frame, column-major —
     *   `mDesignFpFromDesign`. Rigid, so the inverse is a transpose plus a rotated translation; the
     *   overlay's scale lives in the half-extents instead, which is `Footprint`'s "scale trap" and
     *   the reason there is no similarity-inverse branch here.
     *
     * Margins default to `DoodlePartition.DEFAULT_INNER_MARGIN` / `DEFAULT_OUTER_MARGIN`. Note
     * those are the values that SHIPPED, which are not the ones PARAMETERS.md pre-registered (0.05 /
     * 0.15) — the discrepancy is recorded in §4 there, and copying the shipped values here keeps
     * promotion classifying against the same footprint the capture partition used. Two Φs that
     * disagree about the edge would be worse than either margin being wrong.
     */
    static uint8_t classifyInDoodleFrame(const float* fpFromDesign, float halfW, float halfH,
                                              const cv::Point3f& p,
                                              float innerMargin = 0.04f,
                                              float outerMargin = 0.10f) {
        if (!(halfW > 1e-6f) || !(halfH > 1e-6f)) return kRegionBand;  // degenerate: trust neither set
        // Rigid inverse: R^T, then -R^T t. Written out rather than built as a matrix because only
        // the X and Y rows are needed — Z is the plane normal and Φ discards it by construction.
        const float* m = fpFromDesign;
        const float tx = m[12], ty = m[13], tz = m[14];
        // Row 0 of R^T is column 0 of R = (m[0], m[1], m[2]); likewise row 1.
        const float ix = -(m[0] * tx + m[1] * ty + m[2] * tz);
        const float iy = -(m[4] * tx + m[5] * ty + m[6] * tz);
        const float lx = m[0] * p.x + m[1] * p.y + m[2] * p.z + ix;
        const float ly = m[4] * p.x + m[5] * p.y + m[6] * p.z + iy;
        const float u = lx / halfW;
        const float v = ly / halfH;
        if (!std::isfinite(u) || !std::isfinite(v)) return kRegionBand;
        const float d = std::max(std::fabs(u), std::fabs(v));
        if (d <= 1.0f - innerMargin) return kRegionInside;
        if (d >= 1.0f + outerMargin) return kRegionOutside;
        return kRegionBand;
    }

    // solvePnPRansac budget. 100 iterations at 0.99 fails a solvable frame about 4% of the time at a
    // 50% inlier ratio and about a third of the time at 40%; the point sets here are small enough
    // that more iterations are cheap.
    static constexpr int kPnpRansacIterations = 300;
    static constexpr double kPnpRansacConfidence = 0.995;
    // Teleological reference set: design features the wall has confirmed (painted), placed in the
    // doodle frame through the design's placement. Matched by the reloc PnP alongside the
    // backbone, so the more of the mural exists, the more the wall has to lock onto — and snap-back
    // survives the original marks being painted over. Capped like the wall set.
    static constexpr size_t kMaxPaintMarks = 5000;

    /**
     * Why the SPATIALLY-CONSTRAINED corroboration match did or did not run this attempt.
     *
     * The gated path has four preconditions and, until this existed, failing any of them produced
     * exactly the same observable: the corroboration counters read "-1" and the overlay showed a
     * dash. "Phase 4 is off for this project" and "Phase 4 is on but this frame had no pose" are
     * completely different situations with completely different fixes.
     */
    enum CorrobGate {
        kCorrobGated = 0,          //!< ran the gated match
        kCorrobNoArtwork = 1,      //!< no design registered (updatePaintingGuide never fired)
        kCorrobNoPlacement = 2,    //!< no design placement pushed — Phase 4 inactive for this project
        kCorrobNoPose = 3,         //!< relocalization did not lock this frame
        kCorrobBad2d = 4,          //!< artwork 2D positions do not index the descriptors 1:1
        kCorrobNoIntrinsics = 5,   //!< the doodle carries no intrinsics to project through
        kCorrobNotRun = 6,         //!< no corroboration attempt reached the decision at all
    };

    /**
     * What the self-grow promotion did, or the reason it declined.
     *
     * Phase 3 is entirely invisible without this. Self-grow is default-OFF, hard-gated, and its
     * refusals are silent by construction — so "the map is not growing" has eight causes that look
     * identical from outside, one of which is simply the switch.
     */
    enum GrowOutcome {
        kGrowNotRun = 0,           //!< the promotion block was not reached this attempt
        kGrowDisabled = 1,         //!< setSelfGrowEnabled(false) — the default, not a fault
        kGrowNoCandidates = 2,     //!< nothing in the frame corroborated the design
        kGrowStaleSeq = 3,         //!< no fresh relock since the last promotion; pose would be stale
        kGrowUntrusted = 4,        //!< the promotion gate refused — inlier spread or match quality
        kGrowNoGeometry = 5,       //!< intrinsics, wall size or plane fit degenerate
        kGrowNoNewPoints = 6,      //!< every candidate back-projected behind the camera or deduped
        kGrowAtCap = 7,            //!< no longer reported: past kMaxGrownRows the least-seen grown rows give way
        kGrowPromoted = 8,         //!< marks were written into the map
        kGrowTypeMismatch = 9,     //!< the artwork's descriptors are not the wall doodle's type
    };

    /** Last [CorrobGate]; see the enum for why this is worth a channel of its own. */
    int corrobGateReason() const { return mCorrobGate.load(std::memory_order_relaxed); }
    /** Last [GrowOutcome]. */
    int growOutcome() const { return mGrowOutcome.load(std::memory_order_relaxed); }

    /** Sentinel for "no corroboration attempt has produced a measurement yet". */
    static constexpr float kCorroborationUnmeasured = -1.0f;

    /**
     * Per-attempt decay applied to the CORROBORATION channel when an attempt runs and yields no
     * usable measurement — the wall left the frame, the head refused, the patch is missing. It
     * expresses "my last reading is getting stale", which is a statement about confidence and never
     * was one about how much of the mural is painted.
     */
    static constexpr float kCorroborationDecay = 0.9f;

    /**
     * IMPLEMENTATION.md 4.7 — the two Lowe ratios, named apart so E7 can sweep them independently.
     *
     * They were the same literal `0.75f` written at four call sites, which made them look like one
     * decision. They are not. The reloc match is a GLOBAL search over the backbone with no prior — as
     * is the map reloc match, so ORB uses `kRelocLoweRatio` for both (and SuperPoint
     * [kRelocLoweRatioSuperPoint], below) — where a
     * loose ratio admits false correspondences that RANSAC then has to reject; the corroboration
     * match after Phase 4 searches a candidate set roughly 0.2% the size, where the false-positive
     * population has already collapsed and the same threshold throws away true matches for nothing.
     * Phase 4's entire justification is that the constraint lets this one be LOOSENED — so it has to
     * be a separate number, or the effect cannot be measured.
     *
     * Both are pre-registered priors (PARAMETERS.md section 5). `kRelocLoweRatio` is the value that
     * shipped; `kCorrobLoweRatio` is the paper's suggested 0.85, and E7 sets it for real.
     */
    static constexpr float kRelocLoweRatio = 0.75f;
    static constexpr float kCorrobLoweRatio = 0.85f;

    /**
     * The reloc ratio for SuperPoint descriptors (256-float, L2-normalised), which spread their
     * nearest-neighbour distances more narrowly than ORB's Hamming distances: the same 0.75 throws away
     * most of their true matches. Host measurement (synthetic wall, close-ups, 48 live frames per
     * scenario): localised 23 of 48 at 0.75, 33 at 0.80, 41 at 0.85, 47 at 0.90, with ORB at 0.75
     * on 48; accepted-but-wrong poses stayed at 0 for SuperPoint at 0.90, and a different wall was never
     * accepted. Used by the three global reloc matches (wall, paint, map) and by map growth's association,
     * through [relocLoweRatioFor];
     * ORB keeps [kRelocLoweRatio]. Not a replacement for a device measurement: see
     * `docs/research/PARAMETERS.md` section 5.
     */
    static constexpr float kRelocLoweRatioSuperPoint = 0.9f;

    /** The reloc ratio for descriptors of [descs]' kind: SuperPoint's are CV_32F, ORB's are not. */
    // The two descriptor formats this engine produces: ORB (32 bytes) and SuperPoint (256 floats).
    static bool isDoodleDescriptorFormat(int cvType, int cols) {
        return (cvType == CV_8UC1 && cols == 32) || (cvType == CV_32FC1 && cols == 256);
    }
    // Whether a saved doodle's arrays may replace the stored one: a known descriptor format, and three
    // floats per descriptor row -- or, when [allowNoPoints], none at all (a descriptors-only save).
    static bool isRestorableDoodle(int rows, int cols, int cvType, long long pointFloats, bool allowNoPoints) {
        if (rows <= 0 || !isDoodleDescriptorFormat(cvType, cols)) return false;
        return pointFloats == 3LL * rows || (allowNoPoints && pointFloats == 0);
    }
    static float relocLoweRatioFor(const cv::Mat& descs) {
        return descs.type() == CV_32F ? kRelocLoweRatioSuperPoint : kRelocLoweRatio;
    }

    /**
     * How many separate gated attempts must corroborate a design feature before it counts toward
     * painting progress.
     *
     * Progress accumulates and never decays, which is what the channel promises — but a
     * monotone counter with no false-positive bound saturates on noise given enough ticks. The
     * reloc loop runs at 5 Hz locked, so even one spurious match per attempt would walk a
     * 1500-feature design to "100% painted" in minutes on a bare wall.
     *
     * Two, not one, and not five. One is the unbounded case. Two costs a genuinely painted feature
     * nothing — it corroborates on every attempt it is in view for, so it confirms on the next tick
     * — while removing the entire class of TRANSIENT false positives, which is the class that
     * ratchets. It does not defend against a persistent false positive: a wall feature that really
     * does sit near a design feature's prediction and really does win the ratio test will confirm,
     * and no counter threshold changes that. That is a limit of descriptor corroboration, not of
     * this constant, and it is why E6 measures progress against ground truth rather than trusting
     * it.
     */
    // Paint grid "paper" cells (see buildPaintGridLocked): how far below the design's 90th-percentile
    // cell luma still counts as paper, the least luma (0-255) a design cell may have to be paper, and
    // the least capture-photo luma for the wall to count as light. All unmeasured.
    static constexpr float kPaperBand = 30.0f;
    static constexpr float kPaperMinDesignLuma = 150.0f;
    static constexpr float kPaperMinWallLuma = 110.0f;
    // Fill pass: how much of the way from the wall's own level to the design's tone a cell must have
    // gone to count as filled, and the least contrast (1 - design/paper) a cell needs to be judged.
    static constexpr float kFillShare = 0.5f;
    static constexpr float kFillMinContrast = 0.15f;
    static constexpr uint8_t kCorrobConfirmations = 2;

    /** PixelCheck.h's score for the last lock, -1..1, or kPixelUnmeasured (no capture photo, too little to compare). */
    float lastRelocPixelScore() const { return mLastRelocPixelScore.load(std::memory_order_relaxed); }
    static constexpr float kPixelUnmeasured = -2.0f;
    // Below this a lock teaches nothing. Set from synthetic scenes; unmeasured on a device.
    static constexpr float kPixelAgreeScore = 0.3f;

    /** Last [RelocReject]. */
    int lastRelocReject() const { return mLastRelocReject.load(std::memory_order_relaxed); }
    /** Correspondences built by the last attempt, successful or not. */
    int lastRelocMatches() const { return mLastRelocMatches.load(std::memory_order_relaxed); }
    /** RANSAC inliers from the last attempt, successful or not (0 if PnP never ran). */
    int lastRelocInliers() const { return mLastRelocInliers.load(std::memory_order_relaxed); }
    /**
     * Features detected in the last live frame, before any matching. Separates "this frame has no
     * texture to work with" from "plenty of texture, none of it the registered wall" — a low match
     * count means opposite things in those two cases.
     */
    int lastRelocDetected() const { return mLastRelocDetected.load(std::memory_order_relaxed); }
    /** Obliquity (deg) measured by the rectification pass, or -1 when it wasn't eligible. */
    int lastRelocObliquityDeg() const { return mLastRelocObliquityDeg.load(std::memory_order_relaxed); }
    /** Extra correspondences the rectification pass contributed to the last attempt. */
    int lastRelocRectifiedCorr() const { return mLastRelocRectifiedCorr.load(std::memory_order_relaxed); }
    /** How far the sensor turn turned the last frame (deg), or -1 when it did not run. */
    int lastRelocTurnDeg() const { return mLastRelocTurnDeg.load(std::memory_order_relaxed); }
    /** Extra correspondences the sensor turn contributed to the last attempt. */
    int lastRelocTurnCorr() const { return mLastRelocTurnCorr.load(std::memory_order_relaxed); }
    /**
     * Stored doodle points in F_out — the backbone the reloc PnP is allowed to use — or -1 when
     * no attempt has got far enough to look. An unpartitioned doodle reports its full point
     * count, not zero, per the zero-length-regions rule.
     */
    int lastRelocBackboneFeatures() const { return mLastRelocBackboneFeatures.load(std::memory_order_relaxed); }
    /** Correspondences built against F_out, counted apart from the total; -1 when not measured. */
    int lastRelocBackboneMatches() const { return mLastRelocBackboneMatches.load(std::memory_order_relaxed); }
    /** RANSAC inliers that came from F_out points; -1 when PnP never produced an inlier set. */
    int lastRelocBackboneInliers() const { return mLastRelocBackboneInliers.load(std::memory_order_relaxed); }

    // Sphere map Phase 4 (docs/SPHERESLAM_SPHERE_MAP.md): the persistent-map reloc contribution of
    // the last attempt, for the on-device tuning instrument. -1 = not measured (the map path did not
    // run this attempt: flag off, no map, or no prior pose). Lets the artist see the surrounding
    // sphere carrying the lock — above all when the doodle marks are off-frame.
    int lastRelocMapVisible() const { return mLastRelocMapVisible.load(std::memory_order_relaxed); }
    int lastRelocMapCorr() const { return mLastRelocMapCorr.load(std::memory_order_relaxed); }
    /// 1 = the last attempt gated the map by a sensor guess (no fresh pose), 0 = by a measured pose, -1 = no pose gate.
    /** Frames whose map growth came from the standing pose (vouched for by known marks), not a lock. */
    int mapGrowthsFromPose() const { return mLastRelocMapGrewFromPose.load(std::memory_order_relaxed); }
    int lastRelocSensorPrior() const { return mLastRelocSensorPrior.load(std::memory_order_relaxed); }

    /**
     * IMPLEMENTATION.md 4.6 — the corroboration match's own counts, so the effect Phase 4 claims can
     * be seen rather than argued about.
     *
     * `corrobPredicted` is how many design features the current pose puts inside the frame;
     * `corrobMatched` is how many of those the wall answered for. Both -1 until a GATED attempt has
     * run: the global fallback path measures a different thing (every descriptor of the design,
     * framing included) and reporting its numbers here would make the two look comparable.
     *
     * Zero predicted is a real reading — the artist is looking away from the design — and is the
     * state 4.8 exists to keep distinct from zero matched.
     */
    int corrobPredicted() const { return mCorrobPredicted.load(std::memory_order_relaxed); }
    int corrobMatched() const { return mCorrobMatched.load(std::memory_order_relaxed); }
    /**
     * Predicted-visible features the gated match REFUSED to test, because their neighbourhood held
     * a single candidate and Lowe's ratio has nothing to divide by. -1 when no gated attempt ran.
     *
     * Published rather than logged because it is the number that decides whether the phase works.
     * These skips deflate `corrobMatched` without touching `corrobPredicted`, so a radius that is
     * too tight does not announce itself as an error — it announces itself as a wall that has
     * stopped corroborating, which is indistinguishable from an unpainted one. At the `MIN_PX`
     * floor a sparse frame can skip most of what it predicted; with this on the channel that is a
     * reading E6 can act on instead of an unknown.
     */
    int corrobLoneSkips() const { return mCorrobLoneSkips.load(std::memory_order_relaxed); }
    /**
     * IMPLEMENTATION.md 3.3 — how much of the frame the last lock's inliers spanned, as a fraction
     * of frame area, or -1 when not measured.
     *
     * Published because the promotion it gates is irreversible and otherwise invisible: a refusal
     * here looks identical to self-grow simply not having fired, and E5 has to tell those apart to
     * say whether the term is too strict.
     */
    float lastRelocInlierSpread() const { return mLastRelocInlierSpread.load(std::memory_order_relaxed); }

    /** Search radius the last gated attempt used, in pixels, or -1 when no gated attempt has run. */
    float corrobSearchRadiusPx() const { return mCorrobSearchRadiusPx.load(std::memory_order_relaxed); }
    /**
     * Mean reprojection error over the last lock's PnP inliers, in pixels, or -1 when not measured.
     *
     * Feeds the search radius' drift term (SearchRadius.h) and is a diagnostic in its own right.
     * Bounded above by the RANSAC inlier threshold by construction, which is why the gain applied to
     * it is not 1.0 — see `SearchRadius.REPROJ_GAIN`.
     */
    float lastRelocReprojPx() const { return mLastRelocReprojPx.load(std::memory_order_relaxed); }

    /**
     * IMPLEMENTATION.md 4.5 — where the design sits, so the corroboration match can predict where
     * each of its features should appear.
     *
     * @param fpFromDesign16 the design's model matrix expressed in the WALL DOODLE frame,
     *   column-major. This is exactly `DoodlePartition.partition`'s `designInPointFrame`
     *   (`captureAnchorCam * rigidModelAnchorLocal`) — the same composition Phi is classified with,
     *   deliberately, because a second derivation of the same quantity is a second chance to get the
     *   frame wrong. RIGID: the overlay's scale is folded into the extents, not this matrix.
     * @param halfW,halfH the design's effective (scale-included) half-extents in metres.
     *
     * Pass a null pointer or a non-positive extent to clear the placement, which returns the
     * corroboration match to the global search it did before Phase 4.
     */
    void setDesignPlacement(const float* fpFromDesign16, float halfW, float halfH);

    /**
     * Try [frame] again with a guess at where the camera is ([camFromFp], column-major, OpenCV axes), from
     * Depth Anything 3. [view] is the tracking view matrix of that same frame. A lock from it teaches nothing.
     */
    void submitRelocPrior(const cv::Mat& frame, const float* camFromFp, const float* view);
    void scheduleRelocCheck(const cv::Mat& colorFrame);
    /**
     * Cheap pre-check for the three conditions under which scheduleRelocCheck() drops the frame:
     * relocalization disabled, no wall doodle to match against yet, or a request already queued
     * that the reloc worker has not picked up. The flag clears when a pass STARTS, so one more
     * frame can queue during a pass; it is that much older than a fresh one when solved.
     *
     * Callers convert a raw camera frame to RGB (and rotate it) before they can schedule it, which
     * is the single most expensive thing on the GL render thread. Ask this first so that work is
     * only paid for on frames the worker will actually take — during scanning there is no
     * doodle yet, so every one of those conversions used to be built and thrown away.
     */
    bool relocWantsFrame();
    void getAnchorTransform(float* outMat16) const;
    // [0..15]=pnpMat,16=inliers,17=matches,18=seq; with withSolveView, [19..34]=the GL view matrix
    // of the frame the PnP was solved on (published atomically with pnpMat under mMutex).
    // With withSpread, [35]=the inlier spread of that solve (fraction of the frame's area, or negative
    // when not measured), published with the pose under the same lock.
    void getRelocResult(float* out, bool withSolveView, bool withSpread = false) const;
    // Painted-design reference set (see kMaxPaintMarks). Blob: int32 rows, cols, type, then rows*3
    // floats (points), then the descriptor bytes. Empty vector when there are none.
    std::vector<uint8_t> exportPaintMarks() const;
    void restorePaintMarks(const cv::Mat& descs, const std::vector<cv::Point3f>& pts);
    /**
     * Call before installing a NEW capture's Doodle (instead of clearPaintMarks + clearWallFeatureMap).
     * With a lock of the old Doodle in the last kCarryMaxAgeMs, paint marks and the map are moved into
     * the new capture's frame through it; otherwise they are dropped. The paint grid (design-relative)
     * is kept either way. [newCaptureView16]: the new capture's view, as given to
     * restoreWallDoodleMetric; null when the capture has none.
     */
    void carryDoodleFrameState(const float* newCaptureView16);
    static constexpr int kCarryMaxAgeMs = 3000;
    /** A mark under the design whose cell is painted counts as painted OVER once this many locks pass without it. */
    static constexpr long kCoveredStaleLocks = 20;
    bool mMapAnchorPending = false;   // guarded by mMutex
    void clearPaintMarks();
    int getPaintMarkCount() const;
    void getDoodleAnchor(float* out16) const;
    void setArtworkDoodle(const cv::Mat& composite, const uint8_t* depthData, int depthW, int depthH, int depthStride, const float* intrinsics4, const float* viewMat16);
    // Detect the same features generateDoodle would (SuperPoint/ORB-1000, masked) and return their
    // 2D positions in image pixels — for a truthful "what anchors the doodle" curation overlay.
    void getDoodleKeypoints(const cv::Mat& image, const cv::Mat& mask, std::vector<cv::Point2f>& out);
    // Teleological self-grow (default OFF): promotes validated new marks into the live reloc
    // doodle so snap-back survives the original reference being painted over. Mutates the
    // authoritative set but is hard-guarded (fresh+confident relock, gatekeeper-validated, plane-fit,
    // re-projection dedup, per-relock + total caps, RANSAC backstop). Toggleable via the UI.
    void setSelfGrowEnabled(bool e) { mSelfGrowEnabled.store(e, std::memory_order_relaxed); }
    // Live wall-doodle size — diagnostic for relocalization health and watching self-grow.
    int getWallKeypointCount() const { std::lock_guard<std::mutex> lock(mMutex); return (int)mWallKeypoints3D.size(); }
    // SuperPoint detect+describe for one image (gray + CLAHE applied inside, matching the reloc path) so
    // the depth-off triangulated doodle can be built from SuperPoint (CV_32F) instead of ORB. False
    // if the model isn't loaded or nothing was found.
    bool getSuperPointFeatures(const cv::Mat& image, std::vector<cv::KeyPoint>& kps, cv::Mat& descs);

    struct DoodleData {
        std::vector<cv::KeyPoint> keypoints;
        std::vector<float> points3d;
        cv::Mat descriptors;
    };
    DoodleData generateDoodle(const cv::Mat& image, const cv::Mat& mask, const uint8_t* depthData, int depthW, int depthH, int depthStride, const float* intrinsics, const float* viewMat);

    bool loadSuperPoint(const std::vector<uchar>& onnxBytes);
    bool loadDistortionHead(const std::vector<uchar>& onnxBytes);
    // Canonical doodle patch (the marks) the distortion head compares the live crop against.
    // Stored as a raw 256x256 gray (NO CLAHE — the head's frozen SuperPoint was trained on raw gray).
    void setWallPatch(const cv::Mat& img);
    bool loadLowLightEnhancer(const std::vector<uchar>& onnxBytes);
    // Deliberately a no-op: mScreenWidth/mScreenHeight (the only state this used to write) are never
    // read anywhere in this engine -- there is no viewport-dependent computation here to size. Kept
    // as a callable, logged no-op (same pattern as setStageEnabled below) rather than deleted so
    // existing JNI/Kotlin call sites don't need to change; a caller relying on this to configure
    // rendering will see a warning in logcat instead of a silently-ignored request.
    void setViewportSize(int width, int height);
    // Eval: fill out[kStageCount] with average ms/stage since last reset, then reset accumulators.
    // Only index 4 (pnpReloc) is ever actually timed in this file today -- indices 0-3
    // (voxelUpdate/voxelKeyframe/surfaceMesh/draw) name stages of a splat-rendering pipeline that
    // does not exist in this engine, so there is no work here to instrument. Those four report -1.0f
    // ("not measured"), the same sentinel the rest of this header uses, rather than a fabricated 0.0.
    void getStageTimingsAndReset(float* out);
    // Deliberately a no-op: no stage's work is actually gated by this flag (see mStageEnabled's
    // removal below). Kept as a callable, logged no-op rather than deleted so existing JNI/Kotlin
    // call sites don't need to change; a caller that expects this to skip work will see a warning
    // in logcat instead of a silently-ignored request.
    void setStageEnabled(int stage, bool enabled);
    void setRelocEnabled(bool enabled);

    /**
     * EVALUATION.md 3.1 / IMPLEMENTATION.md 6a.4 — set OpenCV's global cv::theRNG() to [seed]
     * before each reloc PnP solve.
     *
     * It does NOT change the PnP result: cv::solvePnPRansac seeds its own generator the same way on
     * every call and never reads theRNG(), so the solve is already reproducible for the same input.
     * The seed only pins draws by code that does use theRNG() after that point on that thread.
     *
     * A NEGATIVE seed (the default) means "do not touch the RNG", which is the production path.
     */
    void setEvalRngSeed(long long seed);
    /**
     * EVALUATION.md 3.1 — enable inline relocalization at one pass per [everyN] frames.
     *
     * @param everyN clamped to at least 1. Pass 0 or negative and you would get either a divide by
     *   zero or a mode that never runs; both are worse than the honest floor, and a silent
     *   never-runs would look exactly like relocalization being broken.
     *
     * Disabling resets the frame counter, so two runs in one process start their cadence from the
     * same phase rather than wherever the previous run left off — otherwise "every 5th frame" would
     * mean a different five frames per run, which is the non-determinism this exists to remove.
     */
    void setEvalSyncReloc(bool enabled, int everyN);
    /** The cadence in force, or 0 when sync mode is off. Reported alongside the flag. */
    int evalSyncEveryN() const {
        return mEvalSyncReloc.load(std::memory_order_relaxed)
            ? mEvalSyncEveryN.load(std::memory_order_relaxed) : 0;
    }
    // Deliberately a no-op: there is no gaussian-splat mapper in this engine for this to pause (the
    // reloc/doodle pipeline is not "mapping" and is never gated by this flag). Kept as a
    // callable, logged no-op (same pattern as setStageEnabled below) rather than deleted so the
    // seven ArViewModel call sites don't need to change; a caller relying on this to actually pause
    // work will see a warning in logcat instead of a silently-ignored request.
    void setMappingPaused(bool paused);

    // Intrinsics [fx,fy,cx,cy] of the live CPU frame in the display orientation it is fed in. The
    // reloc PnP must use the live frame's camera matrix: reusing the capture-time intrinsics after
    // the device rotates swaps fx/fy and offsets the principal point, biasing every solve.
    void setLiveIntrinsics(const float* intr4);

    /**
     * The live frame's camera attitude from the phone's sensors: earth (East-North-Up) <- camera,
     * row-major 3x3, OpenCV camera axes of the frame as it is fed (display-upright). Snapshotted with
     * each reloc frame, like the view matrix. Null forgets it (no sensor, or one not north-referenced).
     */
    void setCameraAttitude(const float* earthFromCam9);
    /** The wall's normal (East-North-Up, pointing out of the wall), learned at trusted locks. */
    bool getWallNormalEnu(float out3[3]) const;
    /** Seed the wall normal (e.g. the project's saved one); null forgets it. */
    void setWallNormalEnu(const float* n3);
    /**
     * The last lock's earth<-doodle rotation (row-major 9) then camera centre (3) into out12; false
     * when none. Persisted with the project so a cold start still has a compass guess.
     */
    bool getEarthFrame(float out12[12]) const;
    /** Seed it (the project's saved one); null, non-finite or non-rotation input forgets it. */
    void setEarthFrame(const float* v12);

    /**
     * How much of the registered design the wall now answers for: a PROGRESS measurement, on the
     * timescale of hours, roughly monotonic. For the user's progress readout.
     *
     * Not decayed with time. It is what the wall shows now, so it does go down when something that was
     * confirmed is looked for in view and is no longer there.
     */
    float getPaintingProgress() const { return mPaintingProgress.load(std::memory_order_relaxed); }
    // Last successful distortion-head inference: [matchability, coverage], or -1 when not measured.
    std::array<float, 2> getDistortionDiagnostics() const {
        return {mLastDistortionMatchability.load(std::memory_order_relaxed),
                mLastDistortionCoverage.load(std::memory_order_relaxed)};
    }

    /**
     * Link: a camera frame from the guest phone (RGB or RGBA, display-upright) with its intrinsics
     * fx,fy,cx,cy. The pose is solved here against this device's own wall; the peer's pose is never
     * used, and nothing this does moves this device's latched pose, anchor, wall map or feature counts.
     * A frame that verifies may (a) mark design cells painted, never unpainted, and (b) add confirmed
     * design features to the paint marks, at the place the DESIGN puts them. Returns whether the frame
     * verified against the wall. Slow (feature detection + PnP): call off the UI and GL threads.
     */
    bool observeGuestFrame(const cv::Mat& frame, const float* intr4);

    /**
     * How much the wall corroborates the design RIGHT NOW: a per-attempt CONFIDENCE, on the
     * timescale of frames, moving in both directions. This is what PoseFusion should scale its
     * correction strength by.
     *
     * Split from painting progress because one scalar cannot mean both "the mural is 60% painted"
     * and "I trust this frame". They move on completely different timescales, and the decay that
     * belongs to the second was being applied to the first — so three bad frames read as the mural
     * being un-painted, and the 0.9-per-tick decay made that persist for seconds afterwards.
     *
     * Returns a negative value when no corroboration attempt has produced a measurement yet, which
     * is a different state from "attempted and found nothing" (0.0). Callers that need a plain
     * [0,1] should clamp; PoseFusion's CONF_FLOOR already treats 0 as the conservative floor.
     */
    float getCorroborationConfidence() const {
        return mCorroborationConfidence.load(std::memory_order_relaxed);
    }

    /**
     * The ARCore image target (TargetComposer.h, docs/TELEOLOGICAL_SLAM.md): the capture photo
     * flattened onto the wall plane, painted cells refreshed from trusted locks. Brings it up to date
     * with the current Doodle, photo and placement and returns its revision, which changes whenever
     * the pictures do; 0 when there is none (no capture photo of this Doodle, or a page-frame Doodle).
     * Off the GL thread.
     */
    int imageTargetRevision();
    /**
     * The target as a little-endian blob; empty when there is none. int32 revision, width, height,
     * hasLatest; int64 doodle generation; float physical width (m); float[16] column-major Doodle
     * frame <- ARCore image frame; width*height*4 bytes RGBA of the original; the same of the latest
     * when hasLatest is 1.
     */
    std::vector<uint8_t> exportImageTarget();

    // Collaboration methods
    std::vector<uint8_t> exportDoodle();
    /**
     * The Doodle's GROWN rows (everything self-grow appended after the captured ones), in the
     * exportPaintMarks blob layout, so a project can keep what the Doodle learned across sessions.
     * Empty when nothing has grown.
     */
    std::vector<uint8_t> exportGrownWall() const;
    /**
     * Paint inliers (paint marks and grown rows) of the current lock, or 0 when there is no lock
     * published within kRelocPriorMaxAgeMs. What lets a paint-backed correction past a degrading
     * hybrid page (CorrectionSourceArbiter).
     */
    int relocPaintInliers() const {
        std::lock_guard<std::mutex> lock(mMutex);
        if (mPnpResultSeq.load(std::memory_order_relaxed) <= 0 ||
            (std::chrono::steady_clock::now() - mPnpPublishTime) >= std::chrono::milliseconds(kRelocPriorMaxAgeMs))
            return 0;
        return mPnpPaintInliers.load(std::memory_order_relaxed);
    }
    /** Which Doodle native holds; advances whenever it is replaced or cleared. */
    uint64_t doodleGeneration() const { std::lock_guard<std::mutex> lock(mMutex); return mDoodleGeneration; }
    /**
     * Append saved grown rows behind the captured Doodle (call after restoring it). Refused when
     * there is no Doodle or the descriptor type differs; tagged OUTSIDE like every grown row.
     */
    void restoreGrownWall(const cv::Mat& descs, const std::vector<cv::Point3f>& pts);
    void alignToDoodle(const uint8_t* data, size_t size);

    void destroy();
    std::mutex& getMutex() { return mMutex; }

    // Host-side test access (core/nativebridge/src/test/cpp) to state no public getter exposes.
    // Declaration only: no production code defines it, so it has no effect on the shipped library.
    friend struct MobileGSTestPeer;

    /**
     * The camera matrix a relocalization attempt on a [frameW]x[frameH] live frame solves with:
     * the LIVE intrinsics when set (they describe the frame being solved), else the doodle's
     * capture intrinsics, else a coarse default centred on the frame. Returns true when out4 came
     * from real intrinsics (live or doodle), false for the default.
     *
     * One function so the PnP and every consumer of its pose agree on K by construction; they did
     * not, and the disagreement put every live-image projection off by the ratio between the two
     * cameras (a rotated or differently-sized capture made that ratio large).
     */
    static bool relocCameraIntrinsics(const float* live4, const float* fp4, int frameW, int frameH,
                                      double out4[4]);

    /**
     * Plane-induced homography current-image <- doodle-image for a plane n.X = d in the
     * doodle camera frame and a relative pose X_cur = R X_fp + t (both OpenCV convention):
     *   H = K_cur (R + t n^T / d) K_fp^-1
     * Two cameras, not one: the live frame and the capture can differ in resolution and rotation,
     * so mapping a doodle pixel needs K_fp's inverse and landing it in the live image needs
     * K_cur. Normalised so H(2,2) == 1; returns an empty matrix when degenerate. Pure, for tests.
     */
    static cv::Matx33d planeHomography(const cv::Matx33d& Kcur, const cv::Matx33d& Kfp,
                                       const cv::Matx33d& R, const cv::Vec3d& t,
                                       const cv::Vec3d& n, double d, bool* ok = nullptr);

    /**
     * True when the doodle's 3D points can be in a CAMERA frame, i.e. the wall plane they fit
     * does not pass through the frame's origin. A capture-camera frame (ARCore metric/depth
     * doodles) has its origin at the camera centre, a wall-distance away from the wall; the
     * standalone SphereSLAM fingerprint is the CENTRED PAGE frame, whose points all lie on z = 0,
     * so the plane passes through the origin. Anything that treats the doodle frame as the
     * capture camera's (autoFitDesign, the paint grid's capture-photo sampling) must refuse the
     * second kind rather than project through a camera that is not there. Pure, for tests.
     */
    static bool doodleFrameIsCaptureCamera(const std::vector<cv::Point3f>& pts);

    /** One extra multi-scale reloc matching pass: crop [roi] of the frame, resize by [scale]. */
    struct RelocScalePass { cv::Rect roi; double scale; };
    /**
     * The extra scale passes runRelocPass matches besides the plain one (see the comment there).
     * With SuperPoint ([superPoint] true) they are relative to the plain pass's EFFECTIVE scale
     * min(1, kMaxInputSide / longest side), and the magnifying pass is a centred crop sized so it
     * still fits the network's input cap after magnification. Pure, for tests.
     */
    static std::vector<RelocScalePass> relocScalePasses(int frameW, int frameH, bool superPoint);

    /**
     * The sensor turn: the homography (virtual <- current image) that turns the live frame, about its
     * own centre, into a camera square-on to the wall and upright, from the phone's attitude alone
     * ([earthFromCam], East-North-Up <- OpenCV camera) and the wall's normal ([wallNormalEnu], out of
     * the wall). No translation is needed: a pure turn is a homography whatever the camera's position.
     * The virtual focal is K's times cos(obliquity), and its principal point sits where the live
     * frame's centre lands, so what the frame saw stays in view. [turnDeg] is the turn's angle,
     * [obliquityDeg] the view's angle off the normal. False when the wall faces away (> 75 deg off),
     * the attitude or normal is degenerate, or the turn is under 10 deg (nothing to gain). Pure.
     */
    static bool sensorTurnHomography(const cv::Matx33d& earthFromCam, const cv::Vec3d& wallNormalEnu,
                                     const double K4[4], cv::Matx33d& virtFromCur,
                                     double& turnDeg, double& obliquityDeg);

    /**
     * The wall's normal in East-North-Up from a lock: the plane of the doodle's points [pts]
     * (doodle frame), turned into the camera by the PnP pose ([camFromFpR], [camFromFpT]) and
     * into the earth by the frame's attitude ([earthFromCam]), pointing toward the camera. False when
     * the points are too few or not planar enough to have one. Pure.
     */
    static bool wallNormalFromLock(const std::vector<cv::Point3f>& pts, const cv::Matx33d& camFromFpR,
                                   const cv::Vec3d& camFromFpT, const cv::Matx33d& earthFromCam,
                                   cv::Vec3d& outEnu);

    /**
     * Whether a standing pose ([camFromFp], column-major 4x4, the camera's pose from the doodle
     * frame) agrees with what this frame sees of the KNOWN wall: of the correspondences
     * ([objPts] in the doodle frame, [imgPts] where this frame found them), at least [minAgree] reproject
     * within [tolPx] of where the pose predicts and they are at least [minFraction] of all that lie
     * in front of the camera. It is what lets the persistent map grow into new wall from a frame that
     * did not lock: the pose is vouched for by the known marks in view, so features around them can be
     * placed on the wall by it. [K4] = fx, fy, cx, cy. Pure.
     */
    /**
     * Camera position by linear least squares from known world points and the world-space directions
     * from the camera toward them: C minimises the sum of squared perpendicular distances from each
     * point to its ray, C = (sum I - d d^T)^-1 (sum (I - d d^T) p). The rotation is not solved here, it
     * comes from the phone's attitude. [rmsM] is the RMS perpendicular distance of the points from
     * their rays at C. False for fewer than 2 rays, a non-unit or non-finite direction, rays that are
     * (near) parallel (the position along them is undetermined), or a point at or behind the camera.
     * Pure.
     */
    static bool positionFromRays(const std::vector<cv::Vec3d>& pts, const std::vector<cv::Vec3d>& dirs,
                                 cv::Vec3d& centre, double& rmsM);

    /**
     * The corner nearest [predicted] within [radiusPx] in [gray] (Shi-Tomasi, sub-pixel), or false when
     * the window holds none. A corner of the outline is a geometric landmark with no descriptor, so
     * this only proposes a pixel; the caller checks it (residual, quad PnP) before trusting it. Pure.
     */
    static bool snapToCorner(const cv::Mat& gray, const cv::Point2f& predicted, float radiusPx,
                             cv::Point2f& found);

    /**
     * Steers a sensor-only prior ([camFromFp], column-major 4x4, rotation from the attitude) with the
     * outline: each outline corner ([cornersFp], doodle frame) is projected by the prior, snapped to
     * the nearest image corner, turned into a doodle-frame ray, and the camera position is calculated
     * from the rays (positionFromRays) and written back into [camFromFp]'s translation (rotation kept).
     * Accepted only with >= 2 corners found, an RMS under kOutlineFixMaxRmsM, a centre within
     * kOutlineFixMaxShiftM of the prior's, and, when all of >= 4 corners were found, agreement with a
     * quad PnP centre to kOutlineFixPnpAgreeM. [used] is the corners that stood. False leaves
     * [camFromFp] untouched. Pure.
     */
    static bool refinePriorFromOutline(const cv::Mat& gray, const double K4[4],
                                       const std::vector<cv::Point3f>& cornersFp, float* camFromFp,
                                       int& used, double& rmsM);
    static constexpr double kOutlineFixMaxRmsM = 0.10;
    static constexpr double kOutlineFixMaxShiftM = 15.0;
    static constexpr double kOutlineFixPnpAgreeM = 0.5;

    // ---- The outline as a constraint on the solve (the wall's extent) --------------------------------
    // All pure. Conservative on purpose: a wrong refusal that stops a lock is worse than no constraint.

    enum WallVerdict { kWallOk = 0, kWallBehind = 1, kWallSliver = 2 };

    /**
     * The outline's plane, with [front] the normal toward the side the Doodle was captured from (the
     * capture camera is the doodle frame's origin) and [origin] the corners' centroid. False, and so no
     * constraint at all, when the corners give no plane, when the Doodle's points do not lie on it
     * (median over kWallPlaneAgreeM: an outline from another frame, or a stale one), or when the origin
     * is too close to the plane to say which side is the front (kWallMinCaptureStandoffM).
     */
    static bool wallFrontNormal(const std::vector<cv::Point3f>& doodlePts,
                                const std::vector<cv::Point3f>& corners,
                                cv::Vec3d& origin, cv::Vec3d& front);

    /**
     * Whether a camera_from_doodle pose can be a view of this wall. kWallBehind: the camera is more
     * than kWallBehindM behind it. kWallSliver: every corner is in front of the camera and the whole
     * wall projects into less than kWallMinAreaPx2 pixels (absurdly far, or edge-on).
     */
    static WallVerdict wallPoseVerdict(const cv::Matx33d& R, const cv::Vec3d& t,
                                       const std::vector<cv::Point3f>& corners,
                                       const cv::Vec3d& origin, const cv::Vec3d& front, const double K4[4]);

    static constexpr double kWallPlaneAgreeM = 0.25;
    static constexpr double kWallMinCaptureStandoffM = 0.30;
    static constexpr double kWallBehindM = 0.25;
    static constexpr double kWallMinAreaPx2 = 64.0;
    /** An IPPE solution that fits the wall may replace one that does not at up to this reprojection cost. */
    static constexpr double kWallPenaltyErrFactor = 1.5;
    /** After this many refusals in a row the constraint is presumed wrong and lets the pose through. */
    static constexpr int kWallRejectYieldAfter = 8;

    /**
     * One more matching pass at the scale the wall plane and the corner fix predict: the live frame
     * resized by [k] (output pixels per input pixel) so the marks appear the size they were captured,
     * cropped round [centre] when the whole frame would be too large. False when [k] is within 1.25x of
     * a scale the plain and scaled passes already cover, or is not a number.
     */
    static bool seededScalePass(double k, const cv::Point2f& centre, int frameW, int frameH,
                                bool superPoint, RelocScalePass& out);

    /**
     * The camera's distance (metres) from the outlined wall's plane as last calculated from its corners,
     * or -1 when there is no such calculation in the last kOutlineStandoffMaxAgeMs.
     */
    float outlineStandoffM() const;
    static constexpr int kOutlineStandoffMaxAgeMs = 3000;

    static bool poseAgreesWithCorrespondences(const float* camFromFp, const double K4[4],
                                              const std::vector<cv::Point3f>& objPts,
                                              const std::vector<cv::Point2f>& imgPts,
                                              double tolPx, int minAgree, double minFraction);

    /** Why the last autoFitDesign() returned false (or kAutoFitOk). Diagnostic only. */
    enum AutoFitResult {
        kAutoFitOk = 0,
        kAutoFitNotReady = 1,        //!< no capture photo / design / placement / enough wall points
        kAutoFitPageFrame = 2,       //!< doodle is a centred page frame, not a capture camera
        kAutoFitNoFit = 3,           //!< ran, but no confident similarity was found
    };
    int lastAutoFitResult() const { return mLastAutoFitResult.load(std::memory_order_relaxed); }

private:
    // Two camera_from_doodle poses that put the camera in nearly the same place facing the same way.
    static bool posesAgree(const glm::mat4& a, const glm::mat4& b);
    static constexpr float kSamePoseShift = 0.05f;    // of the distance to the doodle origin
    static constexpr float kSamePoseCos = 0.9962f;    // 5 degrees
    // Where the ray through pixel [px] meets [fpFromPlane]'s z = 0 plane, in the doodle frame.
    static bool rayOnPlane(const glm::mat4& camFromFp, const glm::mat4& fpFromPlane, const cv::Point2f& px,
                           float fx, float fy, float cx, float cy, glm::vec3& out);
    void relocThreadFunc();
    void distortionThreadFunc();
    void submitDistortionInference(cv::Mat livePatch, cv::Mat canonicalPatch);
    /**
     * EVALUATION.md 3.1 — one relocalization attempt over one frame, callable either from the
     * background worker or inline from the caller in eval sync mode.
     */
    void runRelocPass(const cv::Mat& frame, const float* relocView, const float* relocAttitude = nullptr,
                      const float* posePrior = nullptr);
    // The edges-only counterpart of the feature pass (see setEdgesWorldFromFrame). True when it handled the
    // attempt (the caller returns); false when there is nothing for it to do (no outline, or neither input).
    bool runEdgesOnlyPass(const cv::Mat& frame, const float* relocView, const float* relocAttitude);
    bool edgesOnlyTargetLocked() const;
    void runEdgeFallbackPass(const cv::Mat& frame, const float* relocView, const float* relocAttitude);
    static constexpr int kEdgeFbSearchIntervalMs = 400;    // doodle has not locked: look often
    static constexpr int kEdgeFbCheckIntervalMs = 5000;    // doodle locked: one cross-check sample now and then
    static constexpr int kEdgeFbDoodleFreshMs = 2000;      // a doodle result this recent counts as locked
    static constexpr int kEdgeFixMinCorners = 3;
    static constexpr int kEdgeFixCornerWeight = 10;
    static constexpr int kEdgesWorldFrameMaxAgeMs = 1500;
    // mMutex held. The stored wall doodle is being replaced or cleared: advance
    // mDoodleGeneration and drop the latched PnP result that belongs to the old one.
    void invalidateRelocResultLocked();
    // Teleological self-grow (gatekeeper stage): measure how much of the registered artwork base is now
    // corroborated by real wall content in the clean camera frame -> mPaintingProgress. Read-only on the
    // reloc doodle; the promotion step (adding validated new marks) is staged separately.
    /**
     * @param preKps,preDescs features already detected on [grayClean] by the caller. The reloc thread
     *        has just run the detector over this exact frame, and SuperPoint is an ONNX forward pass —
     *        detecting it a second time doubled the per-cycle cost for an identical result. Reused
     *        only when the descriptor type matches the artwork's (a mismatch can't knnMatch anyway,
     *        so it re-detects with the right detector). Pass nullptr to always detect.
     */
    void tryUpdateDoodle(const cv::Mat& grayClean,
                              const std::vector<cv::KeyPoint>* preKps = nullptr,
                              const cv::Mat* preDescs = nullptr);
    // Refreshes the image target's painted cells from [colorFrame], the frame [camFromFp] was just
    // solved on with intrinsics [K]. Does nothing unless THAT solve passes growTrusted: a wrong lock
    // that wrote its own picture into the target would go on confirming itself.
    void updateImageTarget(const cv::Mat& colorFrame, const float* camFromFp, const float* K,
                           int inliers, int matches, float spread);
    // The paint grid's cells in target pixels; false when there is no grid of this Doodle. mTargetMutex held.
    bool targetCells(std::vector<imagetarget::Cell>& cells);
    float pixelScore(const cv::Mat& frame, const float* camFromFp, const float* K, uint64_t solveGeneration);
    std::atomic<float> mLastRelocPixelScore{kPixelUnmeasured};
    // Rebuilds mTarget when its inputs changed. Takes mMutex inside; mTargetMutex held.
    void syncImageTargetLocked();
    // A Link guest's frame after observeGuestFrame has solved and verified its pose against THIS engine's
    // wall. Everything here was computed on this device; the peer supplied only pixels and intrinsics.
    struct GuestView {
        float camFromFp[16];
        float K[4];
        std::vector<char> featureHit;   // per artwork row: matched at its predicted place in this frame
        uint64_t doodleGeneration = 0;
        long artworkGeneration = 0;
    };
    // Area progress (see PaintGrid). Runs after tryUpdateDoodle on a frame whose reloc succeeded, or, with
    // [guest], for a Link guest's verified frame: then it can only ADD painted cells, and never touches
    // baselines, learned paint colours, seenNow or the pass statistics.
    void updatePaintGrid(const cv::Mat& colorFrame, const GuestView* guest = nullptr);
    // Builds the grid from the registered design composite; caller holds mMutex.
    void buildPaintGridLocked(const cv::Mat& composite, const std::vector<cv::Point2f>& featurePts);
    // Plane-guided rectification: homography (current-image <-> doodle-image) from the wall plane
    // and the VIO baseline between the current and doodle-capture views, plus the viewing
    // obliquity in degrees. False if no doodle view is stored or the geometry is degenerate.
    // liveK4 = fx,fy,cx,cy of the CURRENT frame; the doodle side uses mDoodleIntrinsics.
    bool computeRectifyHomography(const float* viewCur16, const double* liveK4, cv::Mat& Hcur_fp,
                                  cv::Mat& Hfp_cur, double& obliquityDeg);
    // Phase 3 passive builder: on a reloc lock, back-project the frame's features onto the wall plane
    // (fit from the doodle points) to get 3D points in the doodle frame, associate to the map
    // by descriptor (bump confidence) or add new (capped). Co-registers the map to the doodle anchor.
    // False, with the map untouched by this frame, when it could not be used; in particular when
    // [solveGeneration] (the doodle [camFromFp] was solved against) is no longer the stored one.
    bool growMapFromReloc(const glm::mat4& camFromFp, const std::vector<cv::KeyPoint>& kps,
                          const cv::Mat& descs, double fx, double fy, double cx, double cy,
                          const uint64_t* solveGeneration = nullptr);
    // Two features or map points closer than this (pixels, each axis) are the same spot in a view.
    static constexpr float kSameFeaturePx = 3.0f;
    // A map point is re-sighted only where it reprojects within kSightingAgreePx; matched further off
    // but within kMisplacedMaxPx it was placed wrongly. Both unmeasured on a device.
    static constexpr double kSightingAgreePx = 8.0;   // the reloc PnP's own inlier threshold
    static constexpr double kMisplacedMaxPx = 40.0;

    mutable std::mutex mMutex;
    // Deliberately backend-neutral. ARCore and standalone KPM both drive this through the same seam.
    std::atomic<bool> mHasTrackingPose{false};

    cv::Ptr<cv::Feature2D> mFeatureDetector;   // the ORB fallback; tests substitute float descriptors
    cv::Ptr<cv::DescriptorMatcher> mMatcher;    // BruteForce-Hamming for ORB (CV_8U)
    cv::Ptr<cv::DescriptorMatcher> mL2Matcher;  // BruteForce-L2 for SuperPoint (CV_32F)
    SuperPointDetector mSuperPoint;
    DistortionHead mDistortionHead;
    LowLightEnhancer mEnhancer;
    static constexpr float kLowLightThreshold = 0.35f;

    cv::Mat mWallDescriptors;
    std::vector<cv::Point3f> mWallKeypoints3D;
    // IMPLEMENTATION.md Phase 2 — the footprint partition, parallel to mWallKeypoints3D. One
    // Footprint::Region ordinal per point. EMPTY means "no partition" and is read as all-backbone,
    // so a pre-Phase-2 doodle relocalizes exactly as it does on main. Always either empty or
    // the same size as mWallKeypoints3D; the JNI layer drops a mismatched array rather than let a
    // short one be indexed by point index.
    std::vector<uint8_t> mWallRegions;
    // Ordinals must match Footprint.Region's declaration order (INSIDE, BAND, OUTSIDE). Kotlin
    // writes the byte and C++ reads it, so the two enums are a wire format with no compiler to
    // check them; FootprintRegionWireTest pins the Kotlin side against these values.
    static constexpr uint8_t kRegionInside = 0;
    static constexpr uint8_t kRegionBand = 1;
    static constexpr uint8_t kRegionOutside = 2;
    cv::Mat mArtworkDescriptors;
    // IMPLEMENTATION.md 4.5 — the artwork features' 2D positions in the composite the descriptors
    // were detected on, kept 1:1 with mArtworkDescriptors THROUGH the depth-path row filter in
    // setArtworkDoodle. Depth at these pixels would not do: the shipping path has none (the design
    // composite carries no depth) and, where depth does exist, it is in the artwork CAPTURE
    // camera's frame, which has no relation to the wall doodle frame the reloc pose is in. Predicting where a design feature should appear goes through the design's
    // placement instead, which is a frame the app actually knows.
    std::vector<cv::Point2f> mArtworkKeypoints2D;
    // Pixel size of that composite; the design-plane mapping is parametric in it, so a design
    // re-registered at a different resolution stays correct without rescaling the keypoints.
    int mArtworkImageW = 0;
    int mArtworkImageH = 0;
    // One count per artwork descriptor: consecutive confirmations by the wall, up to
    // kCorrobConfirmations. Painting progress is the number of features at that level, not the
    // current frame's match count.
    //
    // Before Phase 4 the instantaneous ratio was already the whole design's, so a frame that saw
    // everything reported everything. The gated match only ever looks at the part of the design in
    // view, so the instantaneous ratio would become a statement about where the artist is standing.
    // Accumulating is also closer to what getPaintingProgress() already promises. A confirmed feature
    // that is looked for in view and not found drops a level; one out of view keeps its count. Cleared
    // whenever a new artwork is registered, because every prior reading was against a different target.
    std::vector<uint8_t> mArtworkCorroborated;
    // See kMaxPaintMarks. Rows of mPaintDescriptors are 1:1 with mPaintPoints3D (doodle frame).
    // Independent of the artwork registration: once confirmed, paint stays a reference even if the
    // design composite is re-registered. Cleared only when the doodle FRAME changes (a new
    // capture, clearWallDoodle, a peer alignment) — never by a partition re-restore.
    cv::Mat mPaintDescriptors;
    std::vector<cv::Point3f> mPaintPoints3D;
    // Per artwork row, for the current generation: already promoted into the paint set.
    std::vector<uint8_t> mArtworkPromoted;
    // Consecutive Link guest views that matched each artwork row. Kept apart from mArtworkCorroborated so
    // a guest never moves this device's own feature counts. Guarded by mMutex.
    std::vector<uint8_t> mGuestCorrob;
    long mGuestCorrobGeneration = -1;
    /**
     * Pass targets (docs/PASSES.md): one per design filter. A filter chooses WHERE to look (corner
     * places on the filtered design); the descriptors are the UNFILTERED design's at those places,
     * so they match against the raw live frame like any other design feature. They corroborate
     * exactly as the primary artwork's do (consecutive confirmations, gated by the pose) and feed
     * the per-cell votes of pass kPassFilterBase + filter. They never become reloc marks.
     * Guarded by mMutex; replaced together with the artwork, so mArtworkGeneration covers them.
     */
    struct TargetSet {
        cv::Mat descs;                              // CV_32F (SuperPoint) or CV_8U (ORB), as the artwork's
        std::vector<cv::Point2f> pts;               // composite pixels, 1:1 with descs
        std::vector<uint8_t> corrob;                // consecutive gated confirmations, capped
        std::vector<std::vector<int>> cellRows;     // per paint-grid cell: rows inside it
    };
    std::vector<TargetSet> mTargetSets;
    // The filters' targets are made on a worker thread, cheapest first (designfilters::kBuildOrder), each
    // installed as soon as it is ready; a pass whose targets are not there yet simply has no data.
    std::thread mFilterThread;
    std::mutex mFilterThreadMutex;   // guards mFilterThread: two registrations must not start/join it at once
    std::atomic<bool> mFilterCancel{false};
    void startFilterBuild(cv::Mat composite, cv::Mat gray, int descType, long generation);
    void joinFilterBuild();
    // Bumped whenever the artwork is replaced or cleared. tryUpdateDoodle snapshots the
    // descriptors under the lock, spends milliseconds matching outside it, and then merges its
    // result back in; without this it would merge into whatever artwork is registered by then. The
    // sizes alone are not enough — a design swapped for one with the same feature count would pass a
    // length check and corrupt the accumulator with another target's hits.
    long mArtworkGeneration = 0;
    std::atomic<float> mPaintingProgress{0.0f};
    // Feature-count progress (fraction of design features ever confirmed), kept as its own channel
    // now that mPaintingProgress is the area measure whenever a PaintGrid exists. -1 = not measured.
    std::atomic<float> mFeatureProgress{-1.0f};

    /**
     * Area progress: the design split into a grid; each cell is painted when either
     *  - enough of its SuperPoint features are confirmed on the wall, or
     *  - its COLOUR RELATIONSHIPS say so. Design cells are clustered by colour; a cell is paint-
     *    candidate when it no longer looks like its bare-wall peers (cells that looked alike in the
     *    capture photo, or at first AR sighting when the photo doesn't cover it), and it looks like
     *    the paint already confirmed for its design cluster — or, before any is, like another
     *    changed cell of the same cluster. Hue never has to agree with the design: purple in the
     *    picture painted yellow is fine, as long as the design's same-colour areas share a paint.
     * Lighting shifts move a whole wall together, which a relational test ignores.
     */
    struct PaintGrid {
        int cols = 0, rows = 0, k = 0;
        std::vector<float> weight;                 // opaque fraction of the cell (0 = not design)
        std::vector<uint8_t> paper;                // 1 = the design is as light as bare wall here: needs no paint, outside the progress measure
        std::vector<float> expect;                 // the design's hard-tone-layer luma here over the paper's (0 = no contrast to judge by)
        std::vector<uint8_t> gone;                 // consecutive ticks a painted cell has been seen NOT to be
        std::vector<float> baseLuma;               // bare-wall luma per sample point, from the capture photo (-1 = none)
        bool hasPaper = false;
        std::vector<int> cluster;                  // design colour cluster, -1 when weight == 0
        std::vector<std::vector<int>> features;    // artwork descriptor rows inside the cell
        std::vector<cv::Vec3f> base;               // bare-wall colour (lighting-normalised Lab)
        std::vector<cv::Vec3f> baseClean;          // the same, from the clean-wall photo (pass B)
        std::vector<uint8_t> hasBaseClean;
        std::vector<int> patch;                    // design patch (connected, one colour cluster) per cell, -1 outside
        std::vector<uint8_t> hasBase;              // 1 = capture photo, 2 = first AR sighting
        std::vector<int> baseGroup;                // cluster of bare-wall colours, -1 = none yet
        std::vector<uint8_t> painted, pending;
        std::vector<uint8_t> seenNow;              // 1 = the last tick saw paint there
        std::vector<cv::Vec3f> paintSum;           // per design cluster: learned paint colour
        std::vector<int> paintN;
        bool baseGroupsBuilt = false;
        std::vector<cv::Vec3f> designRgb;          // mean design colour per cell, to recognise the same design
        // Link guest evidence (see updatePaintGrid), per design cell. Not persisted.
        std::vector<uint8_t> guestPending;         // consecutive guest views seeing paint
        std::vector<uint8_t> guestLatched;         // painted on the guest's word; this camera has not seen it
        std::vector<uint8_t> guestDisputed;        // this camera overruled the guest: it may not re-latch
    };
    PaintGrid mGrid;
    // Whether [a] and [b] (same shape) were built from the same picture, allowing for tone edits.
    static bool sameDesign(const PaintGrid& a, const PaintGrid& b);
    // mGrid was built beside a doodle since replaced: a restored paint state may be for the next design.
    bool mGridPredatesDoodle = false;
    // Per-pass diagnostics (see PassEvidence.h), guarded by mMutex.
    passes::Stats mPassStats[passes::kPassCount];
    cv::Mat mCaptureRgb;                           // capture photo (doodle frame = its camera)
    cv::Mat mCleanWallRaw;                         // clean-wall photo as given (<= 640 px)
    cv::Mat mCleanWallRgb;                         // ... warped into the capture photo's pixels
    cv::Mat mCleanWallValid;                       // 255 where the warp has real clean-wall pixels behind it
    std::atomic<int> mCleanWallStatus{kCleanNone};
    std::atomic<bool> mChangePassEnabled{false};
    void registerCleanWallLocked();                // needs mMutex; mCleanWallRaw -> mCleanWallRgb
    /**
     * The bare wall: features of the clean-wall photo (the wall before any doodle or paint), in the
     * capture photo's pixels, in the wall doodle's descriptor type. Detected when the photo registers;
     * [mCleanFeatSrc] shares the registered photo's buffer, so they are current only while it is the
     * registered one. The wall's own texture stays to the end, so these are the exclusion list for
     * the whole job (and are dropped from the photo before Align matches it). The Doodle is NOT bare
     * wall: it is for reloc. Guarded by mMutex.
     */
    std::vector<cv::Point2f> mCleanFeatPx;
    cv::Mat mCleanFeatDescs;
    cv::Mat mCleanFeatSrc;
    const uchar* mCleanFeatTriedFor = nullptr; int mCleanFeatTriedType = -1;   // last detection attempt
    /** mCleanFeat* on the wall plane (doodle frame), rows kept; rebuilt when the doodle changes. */
    cv::Mat mCleanExclDescs;
    std::vector<cv::Point3f> mCleanExclPts;
    const uchar* mCleanExclFor = nullptr; size_t mCleanExclWallN = 0; uint64_t mCleanExclDoodleGen = 0;
    /**
     * How many rows at the front of mWallDescriptors / mWallKeypoints3D are the Doodle as captured.
     * Self-grow only appends, so every row after it is grown -- what exportGrownWall saves. Guarded by
     * mMutex.
     */
    size_t mDoodleBaseCount = 0;
    /** Per wall row: the reloc seq of the last lock it was an inlier of (lazily sized). Guarded by mMutex. */
    std::vector<long> mWallLastSeen;
    /** corrRow tag for a correspondence that came from a paint mark (-1 is the persistent map). */
    static constexpr int kCorrRowPaint = -2;
    /** Inliers of the published lock that stood on paint (paint marks, grown rows). */
    std::atomic<int> mPnpPaintInliers{0};
    /** When the current reloc pose was published, for priorFresh. Guarded by mMutex. */
    std::chrono::steady_clock::time_point mPnpPublishTime{};
    // The last well-supported lock's orientation in the EARTH frame (earth <- doodle, row-major) and
    // where the camera stood in the doodle frame (centre). With the phone's attitude now they give a
    // sensor-only guess of camera_from_doodle for when the lock is long gone (out of a pocket):
    // rotation is read straight off the compass/gravity sensors, position is assumed to be near where
    // the artist last looked from. A guess, never a measurement: it only steers which map points are
    // tried, and every correspondence still has to survive the ratio test and PnP.
    float mEarthFromDoodle[9] = {1,0,0, 0,1,0, 0,0,1};
    float mLockCamCentre[3] = {0,0,0};
    bool mHasSensorPrior = false;
    /// Map points tried per solve when no usable prior pose exists (the whole map, capped).
    static constexpr int kMapUngatedMax = 4000;
    /// Growing the map from a frame that did not lock: the standing pose must agree with the known marks in view.
    static constexpr double kGrowAgreePx = 4.0;
    static constexpr int kGrowAgreeMin = 6;
    static constexpr double kGrowAgreeFraction = 0.6;
    /** A reloc pose older than this is not a prior for gating (the camera has moved, or was lost). */
    static constexpr int kRelocPriorMaxAgeMs = 1500;
    /** Map points must have been re-observed, or carry real confidence, to join a reloc solve. */
    static constexpr int kMapMinObsForReloc = 2;
    static constexpr float kMapMinConfForReloc = 0.2f;
    /** Grown rows behind the captured Doodle; at the cap the least recently seen give way. */
    static constexpr size_t kMaxGrownRows = 5000;
    void detectCleanWallFeaturesLocked();
    /** Drop [count] grown rows, least recently seen by a lock first. Needs mMutex. */
    void evictLeastSeenGrownLocked(size_t count);
    void cleanWallExclusionLocked(cv::Mat& descs, std::vector<cv::Point3f>& pts);
    float mCaptureIntr[4] = {0,0,0,0};
    // Which photo mCaptureRgb is, and the first wall points of the Doodle it was given beside: the
    // image target is built only while the stored Doodle still begins with them.
    uint64_t mCaptureSeq = 0;
    std::vector<cv::Point3f> mCaptureDoodleHead;
    // The image target. mTargetMutex guards these four and is always taken BEFORE mMutex.
    std::mutex mTargetMutex;
    imagetarget::Composer mTarget;
    std::vector<float> mTargetKey;
    uint64_t mTargetDoodleGeneration = 0;
    int mTargetRevision = 0;
    std::vector<uint8_t> mPendingGridRestore;      // applied when a grid of matching shape is built
    /**
     * Saved per-feature confirmation counts (the paint-grid blob's tail), waiting for the same design
     * to register (artwork rows) and for each filter's targets to be built (set rows). A design whose
     * composite size or feature count differs is another design, and drops them. Guarded by mMutex.
     */
    struct PendingCorrob {
        bool valid = false;
        int imgW = 0, imgH = 0;
        std::vector<uint8_t> art, promoted;
        std::vector<std::vector<uint8_t>> sets;
    };
    PendingCorrob mPendingCorrob;
    static constexpr int32_t kCorrobTailMagic = 0x42524F43;   // "CORB"
    /** Apply what of mPendingCorrob fits the registered design and its built target sets. Needs mMutex. */
    void applyPendingCorrobLocked(bool artworkJustRegistered);
    cv::Mat mArtworkGray;                          // normalised design composite, for autoFitDesign
public:
    /**
     * Fit the registered design to paint already on the wall (a project restarted in the app but not
     * on the wall). Matches the Doodle builder's design features -- the artwork's own, each design
     * filter's target set (mTargetSets), and the inverted design, since paint rarely keeps the
     * design's colours -- against the capture photo (back-projected onto the wall plane), less its
     * unchanged bare wall when a clean-wall photo is registered, and against the Doodle (on the wall
     * plane; once paint covers the doodles its rows are paint). Either alone is enough. Takes the
     * pairing with the most inliers of a RANSAC similarity in the CURRENT design's local frame. Waits for a
     * filter build in flight, and returns no fit when the placement, design, Doodle or capture photo
     * changed while matching (the Doodle may grow). out5 = {dx, dy (m), dTheta (rad, CCW in the
     * design plane), scale ratio, inliers}. Returns false when there is no fit.
     *
     * [minimumEvidence] (Align on request): any fit is taken unless one is impossible -- fewer than
     * three matches agreeing on one similarity (two define any similarity, so they prove nothing).
     * Without it (the automatic fit, which nobody asked for) a fit also needs a confident consensus.
     */
    bool autoFitDesign(float* out5, bool minimumEvidence = false);
    /** Waits for the filter targets of the registered design to finish building (tests; shutdown does it too). */
    void awaitFilterTargets() { joinFilterBuild(); }
    /** How many filters' targets are installed and usable right now. */
    int readyFilterTargets() const;

    /**
     * The CV preview: everything the passes are looking for, composited in the design's own pixel space
     * (so it lays over the design exactly). Transparent RGBA, no larger than [maxSide] on the long side:
     * each pass's targets as dots in that pass's colour ([passes::passRgb]), a ring while unconfirmed
     * and a filled dot once the wall has answered, and the design cells already judged painted tinted
     * green. False when no design is registered.
     */
    bool renderCvPreview(cv::Mat& rgba, int maxSide) const;

    /**
     * One row per pass, [kPassCount] rows of {colour (0xRRGGBB as a float), targets, confirmed}:
     * features and the filters count their target places; colour counts opaque design cells and the
     * ones painted. Passes with nothing to look for yet have 0 targets.
     */
    void getPassLegend(float* out) const;
    void setCaptureImage(const cv::Mat& rgb, const float* intr4);

    /** What became of the clean-wall photo. */
    enum CleanWallStatus {
        kCleanNone = 0,        //!< no clean-wall photo
        kCleanPending = 1,     //!< held, waiting for the capture photo to register against
        kCleanRegistered = 2,  //!< registered to the capture photo; pass B can use it
        kCleanFailed = 3,      //!< could not be registered (too different, too few features)
    };

    /**
     * The clean-wall photo (pass B): the bare wall BEFORE it was marked or painted. It is registered
     * to the capture photo by feature matching, and from then on supplies the bare-wall colours the
     * change pass compares the live wall with. Replaces any earlier one. Returns whether it is
     * registered now (false while it waits for the capture photo, or if registration failed; see
     * [cleanWallStatus]).
     */
    bool setCleanWallImage(const cv::Mat& rgb);
    int cleanWallStatus() const { return mCleanWallStatus.load(std::memory_order_relaxed); }
    void clearCleanWallImage();

    /**
     * Pass B on or off. Off by default and never turned on from here: only the user's Settings switch
     * does it. Even on, the pass judges nothing without a registered clean-wall photo.
     */
    void setChangePassEnabled(bool on) { mChangePassEnabled.store(on, std::memory_order_relaxed); }
    bool changePassEnabled() const { return mChangePassEnabled.load(std::memory_order_relaxed); }
    /**
     * The paint grid (painted cells, paint colours per group), followed by every design feature's
     * consecutive-confirmation count and promoted flag, artwork first, then each filter's target set.
     */
    std::vector<uint8_t> exportPaintGrid() const;
    void restorePaintGrid(const std::vector<uint8_t>& blob);
    /**
     * The area grid for Learning's "looks covered" hint: {cols, rows, one byte per cell, row 0 at the top}
     * where 0 = not judged (no design there, as light as the bare wall, or off the outlined surface),
     * 1 = not seen painted, 2 = painted. Empty without a grid or a design placement, or while the grid is
     * still the one from before the current Doodle.
     */
    std::vector<uint8_t> paintCells() const;
    /**
     * Learning's stroke follower: where to read the wall. [uv] is u,v pairs on the design's placed box
     * (0..1, v down), [id] names the set. Read from every frame the paint grid is, through the same pose;
     * an empty set stops.
     */
    void setStrokeProbes(const std::vector<float>& uv, int id);
    /**
     * The last reading: {frame sequence, id, one luminance (0..255) per probe, -1 where the camera does not
     * see it or it is off the outlined surface}. Empty until a frame has been read for this set.
     */
    std::vector<float> strokeProbes() const;
    float getFeatureProgress() const { return mFeatureProgress.load(std::memory_order_relaxed); }
    /** Running numbers for pass [pass]: {ticks, observed, present, lastObserved, lastPresent}. False for an unknown pass. */
    bool getPassStats(int pass, long out5[5]) const;
private:
    // -1 = never measured, which is NOT the same as 0.0 = measured and found nothing. Zero is a
    // legitimate reading here, so it cannot double as the "no data yet" sentinel.
    std::atomic<float> mCorroborationConfidence{kCorroborationUnmeasured};

    /**
     * Age the corroboration reading after an attempt that produced nothing usable.
     *
     * A never-measured channel stays never-measured: decaying the -1 sentinel would walk it toward
     * zero and quietly turn "no data" into "measured, found nothing" — the exact class of bug that
     * shipped in mLastRelocReject, where 0 doubled as both a valid code and the default.
     */
    void decayCorroboration() {
        const float c = mCorroborationConfidence.load(std::memory_order_relaxed);
        if (c < 0.0f) return;
        mCorroborationConfidence.store(c * kCorroborationDecay, std::memory_order_relaxed);
    }

    // Surface outline (see setSurfaceOutline). mOutline2D empty = none. Plane basis: origin, u, v, normal.
    std::vector<cv::Point2f> mOutline2D;
    // setTransientMask, and when it arrived; a stale one is ignored. Guarded by mMutex.
    std::vector<uint8_t> mTransientMask;
    int mTransientWidth = 0;
    std::chrono::steady_clock::time_point mTransientAt{};
    // Edges-only: the renderer's overlay base frame in the world (column-major), when it has one, and when it
    // arrived. Guarded by mMutex. See setEdgesWorldFromFrame.
    float mEdgesWorldFromFrame[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    bool mHasEdgesWorldFrame = false;
    // Edge fallback (see setEdgeFallback). Guarded by mMutex; the seq is atomic like the doodle's.
    std::vector<cv::Point3f> mEdgeFbCorners;
    float mEdgeFbEarthFromE[9] = {1,0,0, 0,1,0, 0,0,1};
    float mEdgeFbCentre[3] = {0.f, 0.f, 0.f};
    bool mHasEdgeFallback = false;
    bool mHasEdgeFbPrior = false;
    float mEdgeFixPose[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    float mEdgeFixView[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    int mEdgeFixVotes = 0;
    std::atomic<long> mEdgeFixSeq{0};
    std::chrono::steady_clock::time_point mEdgeFbLastRun{};
    std::chrono::steady_clock::time_point mEdgesWorldFrameTime{};
    std::atomic<int> mWallRejectStreak{0};              // poses refused by wallPoseVerdict in a row
    std::atomic<float> mOutlineStandoffM{-1.0f};        // see outlineStandoffM()
    std::atomic<long long> mOutlineStandoffAtMs{0};
    glm::vec3 mOutlineO{0.f}, mOutlineU{1.f, 0.f, 0.f}, mOutlineV{0.f, 1.f, 0.f}, mOutlineN{0.f, 0.f, 1.f};
    // True when [p] lies on the outline's plane (within kOutlinePlaneSlackM) but outside the shape
    // (beyond kOutlineMarginM). False with no outline. Caller holds mMutex.
    bool outlineRejectsLocked(const cv::Point3f& p) const;
    static constexpr float kOutlinePlaneSlackM = 0.15f;
    static constexpr float kOutlineMarginM = 0.05f;
    // --- Persistent wall feature map (lean reloc backbone; docs/RELOC_MAP_DESIGN.md) ---
    // Co-registered to the doodle anchor. Matched by reloc (mMapRelocEnabled) and grown from locked
    // frames (mMapBuildEnabled); the app turns both on by default.
    cv::Mat mMapDescriptors;
    std::vector<cv::Point3f> mMapPoints3D;
    std::vector<float> mMapConfidence;
    std::vector<int> mMapObs;
    float mMapAnchorMatrix[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    float mMapIntrinsics[4] = {0,0,0,0};
    // Increments on every map-content mutation, including confidence/observation-only updates.
    // Point count alone is not a valid dirty signal once the map reaches its fixed capacity.
    std::atomic<uint64_t> mMapRevision{0};
    // Phase 2b flag: when true, relocThreadFunc also matches the frustum-gated map and merges those
    // correspondences into PnP. Default OFF so the map has zero effect on reloc until device-validated.
    std::atomic<bool> mMapRelocEnabled{false};
    std::atomic<bool> mMapBuildEnabled{false};

    // Sphere map Phase 2: latest MiDaS depth (inverse depth, larger = nearer), guarded by mMutex.
    // mDepthFrame{W,H} are the camera-frame dims the map was downscaled from, so growMapFromReloc can
    // map a keypoint pixel into mDepth. Empty = no depth stashed (pure wall-plane placement).
    std::vector<float> mDepth;
    int mDepthW = 0, mDepthH = 0, mDepthFrameW = 0, mDepthFrameH = 0;
    std::atomic<bool> mDepthPlacementEnabled{false};
    std::atomic<int> mRelocLockedBackoffMs{kRelocLockedBackoffDefaultMs};
    std::atomic<int> mRelocHuntBackoffMs{kRelocHuntBackoffDefaultMs};

    float mAnchorMatrix[16];

    // --- Pose fusion (Sub-project B): reloc result published for Kotlin to compose correctly ---
    float mPnpCamFromFpWorld[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    // View matrix of the frame mPnpCamFromFpWorld was solved on. Reloc runs hundreds of ms behind
    // the render thread; composing the PnP with a later frame's view bakes camera motion into the
    // correction, so consumers compose with this instead.
    float mPnpSolveView[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    // fx,fy,cx,cy of the camera mPnpCamFromFpWorld was SOLVED with -- the live frame's intrinsics
    // (see relocCameraIntrinsics). Published with the pose under mMutex, because every consumer
    // that projects into or back-projects out of the live image through that pose (corroboration,
    // self-grow, map frustum gate) must use the camera the pose describes, not the doodle's
    // capture camera. {0,..} = the solve used the coarse default (no real intrinsics known), which
    // the consumers treat as "no intrinsics" exactly as they used to treat an unset doodle K.
    float mPnpIntrinsics[4] = {0,0,0,0};
    std::atomic<int> mPnpInlierCount{0};
    std::atomic<int> mPnpMatchCount{0};
    std::atomic<long> mPnpResultSeq{0};
    // Inlier spread of the published solve; written with the pose under mMutex. Negative = not measured.
    float mPnpInlierSpread = -1.0f;
    // The published solve passed growTrusted: its pose may place new map points. Guarded by mMutex.
    bool mPnpTrusted = false;
    // Identity of the stored wall doodle. Advanced (under mMutex) by every path that replaces or
    // clears it, via invalidateRelocResultLocked(). runRelocPass snapshots it with the doodle
    // and re-checks it under the same mutex before publishing, so a solve that was in flight when the
    // doodle changed never latches a pose in the old wall's frame. Guarded by mMutex.
    uint64_t mDoodleGeneration = 0;
    // Test seam, null in production: runs on the solving thread after the solve and before the
    // publish critical section, so a host test can replace the doodle at exactly the moment the
    // race window is open. Set only through MobileGSTestPeer.
    std::function<void()> mBeforeRelocPublishHook;
    float mDoodleAnchorMatrix[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    // fx,fy,cx,cy the wall doodle's 3D points were built with; {0,..} => unset (use a default).
    float mDoodleIntrinsics[4] = {0,0,0,0};
    float mLiveIntrinsics[4] = {0,0,0,0}; // see setLiveIntrinsics; guarded by mMutex
    // IMPLEMENTATION.md 4.5 — the design's rigid pose in the DOODLE frame plus its
    // scale-included half-extents. Guarded by mMutex like everything else here, and false until
    // Kotlin has pushed a placement: absent means the corroboration match falls back to the global
    // search, which is Phase 4 turned off rather than Phase 4 guessing.
    float mDesignFpFromDesign[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    float mDesignHalfW = 0.0f;
    float mDesignHalfH = 0.0f;
    bool mHasDesignPlacement = false;
    // Stroke follower probes (setStrokeProbes), guarded by mMutex.
    std::vector<float> mProbeUv, mProbeValues;
    int mProbeId = 0;
    int mProbeSeq = 0;
    // VIO view matrix at doodle-capture time + flag; used to rectify oblique live views to the
    // doodle's frontal frame before matching (perspective-robust matching). False for doodles
    // restored without a capture view (rectification is then skipped — plain matching still runs).
    float mDoodleViewMatrix[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    bool mHasDoodleView = false;
    // The capture view is in the tracking world it was recorded in. A project reopened, or a new
    // tracking session, is another world: rectifying then compared poses from two worlds. Stale
    // until a lock re-derives the capture view in the current world (C·inv(camFromFp)·C·V_solve);
    // a re-push of the same doodle keeps the derived view. Guarded by mMutex.
    bool mDoodleViewStale = false;
    bool mDoodleViewDerived = false;
    // Up (against gravity) in the capture camera's axes, taken from the view the doodle was installed
    // with and kept when a lock re-derives that view. Meaningful only while mHasDoodleView. Guarded by mMutex.
    cv::Vec3d mCaptureUp{0.0, 0.0, 0.0};
public:
    /** The capture view is from another tracking world (a reload, a new session): see mDoodleViewStale. */
    void markDoodleViewStale() { std::lock_guard<std::mutex> lock(mMutex); mDoodleViewStale = true; }
    bool doodleViewStale() const { std::lock_guard<std::mutex> lock(mMutex); return mDoodleViewStale; }
private:
    // Teleological self-grow: default OFF + the last reloc seq we grew from (only grow on a fresh,
    // confident relock so promoted marks are placed with a current pose, never a stale one).
    //
    // The ENGINE starts with it off: nothing is promoted until the app has restored the user's
    // persisted choice and pushed it (SlamManager.setSelfGrowEnabled). The APP's default for that
    // choice is ON (SettingsRepository.selfGrowEnabled): self-grow is what keeps relocalization
    // alive as the original marks are painted over, and each promotion is gated (growTrusted) and
    // reaches the reloc set. It can be switched off from the diagnostics overlay.
    std::atomic<bool> mSelfGrowEnabled{false};

    /**
     * EVALUATION.md 3.1 — run relocalization INLINE on the calling thread, one pass every Nth
     * frame, instead of handing frames to the background worker.
     *
     * The second of the three named sources of replay non-determinism. RANSAC is deterministic for
     * given input (see setEvalRngSeed) and the frame order is fixed by the recording, but the worker's
     * `locked ? 200 : 60` ms sleep means WHICH frames it receives is a scheduling outcome. Two
     * replays of one recording therefore sample it differently, and a parameter A/B silently
     * becomes a comparison of two different frame subsets.
     *
     * Off by default and gated at the JNI call site to debuggable builds, because this is an
     * evaluation affordance and not a behaviour change: run inline and the reloc cost lands on the
     * caller's thread at a cadence no real device would choose. EVALUATION.md is explicit that both
     * are reported — the async numbers are what users get, the sync numbers are what is comparable.
     */
    std::atomic<bool>     mEvalSyncReloc{false};
    std::atomic<int>      mEvalSyncEveryN{1};
    /**
     * Frames seen since sync mode was enabled, for the every-Nth decision. Not atomic-incremented
     * for correctness across threads — scheduleRelocCheck is called from the one render thread —
     * but atomic so enabling the mode from another thread cannot tear it.
     */
    std::atomic<long long> mEvalSyncFrameCounter{0};

    /** Seed for cv::theRNG() set before each PnP solve, or <0 (default) to leave it. See setEvalRngSeed. */
    std::atomic<long long> mEvalRngSeed{-1};
    long mLastGrowSeq = 0;
    cv::Mat mWallPatch; // raw 256x256 gray canonical patch for the distortion head (desc_fp source)
    // Last successful model output. Diagnostic only: the current checkpoint's AUC is not strong
    // enough to gate PnP or replace the geometric corroboration/progress measurements.
    std::atomic<float> mLastDistortionMatchability{-1.0f};
    std::atomic<float> mLastDistortionCoverage{-1.0f};
    std::atomic<long long> mLastDistortionInferenceMs{0};
    std::mutex mDistortionMutex;
    std::condition_variable mDistortionCv;
    std::thread mDistortionThread;
    bool mDistortionRunning = false; // guarded by mDistortionMutex
    bool mDistortionRequested = false; // guarded by mDistortionMutex
    cv::Mat mDistortionPendingLive;
    cv::Mat mDistortionPendingCanonical;
    // VIO view snapshot captured alongside the reloc frame, so the rectifying warp matches that frame.
    float mRelocViewMatrix[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    // Guarded by mRelocMutex: a camera-from-doodle guess that came with the queued frame.
    float mRelocPrior[16] = {};
    bool mRelocHasPrior = false;
    // Sensor attitude snapshotted with the reloc frame (mRelocMutex), and the latest one (mMutex).
    float mRelocAttitude[9] = {1,0,0, 0,1,0, 0,0,1};
    bool mRelocHasAttitude = false;
    float mCameraAttitude[9] = {1,0,0, 0,1,0, 0,0,1};
    bool mHasCameraAttitude = false;
    // The wall's normal in East-North-Up, learned at trusted locks or seeded from the project (mMutex).
    float mWallNormalEnu[3] = {0, 0, 0};
    bool mHasWallNormalEnu = false;
    int mWallNormalDisagree = 0; // (mMutex) consecutive locks that disagree with it
    // Written by updateLightLevel() on the caller's thread, read (unlocked) by the reloc worker
    // thread in runRelocPass / getSuperPointFeatures / getDoodleKeypoints / generateDoodle
    // to decide whether to run the low-light enhancer. Atomic, like every other piece of cross-thread
    // scalar state in this class, rather than mMutex: the reads are on a hot per-frame path and this
    // is a single float with no invariant linking it to anything else the mutex protects.
    std::atomic<float> mLightLevel{1.0f};

    float mViewMatrix[16]; // the only camera state anything reads; see updateCamera's definition.

    // --- Evaluation instrumentation (Sub-project A) ---
    // Accumulated wall-time per stage and a sample count, for averaging. Indexes match the Kotlin
    // stage contract: 0=voxelUpdate,1=voxelKeyframe,2=surfaceMesh,3=draw,4=pnpReloc. Only index 4 is
    // ever populated by a real StageTimer -- see getStageTimingsAndReset.
    static constexpr int kStageCount = 5;
    std::atomic<double> mStageAccumMs[kStageCount] = {};
    std::atomic<uint64_t> mStageSamples[kStageCount] = {};

    std::thread             mRelocThread;
    std::mutex              mRelocMutex;
    std::condition_variable mRelocCv;
    std::atomic<bool>       mRelocRunning{false};
    std::atomic<bool>       mRelocRequested{false};
    std::atomic<bool>       mRelocEnabled{true};

    /**
     * Why the most recent relocalization attempt did not publish a pose (a RelocReject value), and
     * the correspondence/inlier counts from that attempt whether or not it succeeded.
     *
     * mPnpMatchCount / mPnpInlierCount only update on SUCCESS, so before the first lock they read
     * zero and a failing pipeline is indistinguishable from an idle one. These always reflect the
     * last attempt, so the diagnostics can say which gate is being missed and by how much.
     */
    // NOT {0}: zero is kRelocOk, so a default-constructed engine would report a successful lock
    // before a single attempt had run and the overlay would read LOCKED on a wall it had never seen.
    // kRelocNoDoodle is the truthful starting state — there is no doodle until one is built.
    std::atomic<int>        mLastRelocReject{kRelocNoDoodle};
    std::atomic<int>        mLastRelocMatches{0};
    std::atomic<int>        mLastRelocInliers{0};
    std::atomic<int>        mLastRelocDetected{0};
    // Obliquity (degrees) the rectification pass measured, or -1 when it wasn't eligible; and how many
    // extra correspondences it contributed.
    std::atomic<int>        mLastRelocObliquityDeg{-1};
    std::atomic<int>        mLastRelocRectifiedCorr{0};
    std::atomic<int>        mLastRelocTurnDeg{-1};
    std::atomic<int>        mLastRelocTurnCorr{0};
    // IMPLEMENTATION.md 2.11 — the backbone (F_out) counts, all three -1 for "not measured".
    // They CANNOT default to 0 the way the totals above do. With the partition landed, a zero
    // backbone is a real reading with a specific meaning — the artwork covers the whole wall, so
    // reloc has nothing left to bootstrap from, which is the failure Phase 2's risk section names
    // and ArUiState.backboneTooSmall warns about. If zero also meant "never sampled", the one
    // condition these counters exist to expose would be indistinguishable from an idle thread.
    std::atomic<int>        mLastRelocBackboneFeatures{-1};
    std::atomic<int>        mLastRelocBackboneMatches{-1};
    std::atomic<int>        mLastRelocBackboneInliers{-1};
    // Sphere map Phase 4: last attempt's persistent-map reloc contribution (frustum-visible points,
    // correspondences appended to PnP). -1 = the map path did not run this attempt.
    std::atomic<int>        mLastRelocMapVisible{-1};
    std::atomic<int>        mLastRelocMapCorr{-1};
    std::atomic<int>        mLastRelocMapGrewFromPose{0}; // frames that grew the map from the standing pose, not a lock
    std::atomic<int>        mLastRelocSensorPrior{-1};
    // IMPLEMENTATION.md 4.6 — the corroboration match's counts and the radius it used. All -1 for
    // "no gated attempt has run", following the same rule as the trio above: zero predicted is a
    // real reading (the artist is not looking at the design) and cannot double as the default.
    std::atomic<int>        mCorrobPredicted{-1};
    std::atomic<int>        mCorrobMatched{-1};
    std::atomic<int>        mCorrobLoneSkips{-1};
    std::atomic<float>      mCorrobSearchRadiusPx{-1.0f};
    // Mean reprojection error over the last lock's PnP inliers, in pixels. -1 = not measured, and it
    // stays -1 on every path that does not reach a refined inlier set.
    std::atomic<float>      mLastRelocReprojPx{-1.0f};
    // IMPLEMENTATION.md 3.2 — the last attempt's inlier bounding box as a fraction of frame area,
    // or -1 for "not measured". Published from runRelocPass, which is the only scope holding the
    // inlier POINTS; the self-grow gate sees counts through atomics and would otherwise be blind to
    // the geometry that actually conditions the pose.
    std::atomic<float>      mLastRelocInlierSpread{kPromotionNotMeasured};
    // Why each stage did or did not run. Both default to "not run", which is distinct from every
    // real outcome — the same rule the -1 counters follow, in enum form.
    std::atomic<int>        mCorrobGate{kCorrobNotRun};
    std::atomic<int>        mGrowOutcome{kGrowNotRun};
    std::atomic<int>        mLastAutoFitResult{kAutoFitNotReady};
    cv::Mat                 mRelocColorFrame;
};
