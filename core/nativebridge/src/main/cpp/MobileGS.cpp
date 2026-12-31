#include "include/MobileGS.h"
#include "include/KeypointGrid.h"
#include "include/SearchRadius.h"
#include "include/DepthScaleFit.h"
#include "include/DesignFilters.h"
#include "include/ShapeMatch.h"
#include "include/GpuReloc.h"
#include <limits>
#include <jni.h>
#include <EGL/egl.h>
#include <algorithm>
#include <array>
#include <map>
#include <android/log.h>
#include <cfloat>
#include <cstring>
#include <vector>
#include <fstream>
#include <cmath>
#include <numeric>
#include <sys/resource.h>
#include <glm/glm.hpp>
#include <glm/gtc/matrix_transform.hpp>
#include <glm/gtc/type_ptr.hpp>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "MobileGS", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "MobileGS", __VA_ARGS__)

namespace {
// Doodle rows at bit-identical 3D points are one wall point seen several ways: the capture's own row
// and the rows its tilted views added there (CloseUpAppend.appendTilted). For each row, the first row
// of its point; empty when no point repeats.
std::vector<int> repeatedPointRows(const std::vector<cv::Point3f>& pts) {
    std::vector<int> first(pts.size());
    std::map<std::array<float, 3>, int> seen;
    bool repeats = false;
    for (size_t i = 0; i < pts.size(); ++i) {
        const auto r = seen.emplace(std::array<float, 3>{pts[i].x, pts[i].y, pts[i].z}, (int)i);
        first[i] = r.first->second;
        if (!r.second) repeats = true;
    }
    if (!repeats) first.clear();
    return first;
}
// The guided pass after a pose prior: how far (as a fraction of the frame's diagonal) a keypoint may sit
// from where the prior puts its point, and how many inliers the result needs.
constexpr float kPriorRadiusFraction = 0.1f;
constexpr size_t kPriorMinInliers = 12;
// Enough neighbours to reach past every row of one point (the capture's and six tilted views).
constexpr int kRepeatedPointNeighbours = 8;
inline int pointRow(const std::vector<int>& first, int row) { return first.empty() ? row : first[(size_t)row]; }
// Lowe's ratio against the nearest row of ANOTHER point: two views of one point are not rivals.
bool passesPointRatio(const std::vector<cv::DMatch>& m, const std::vector<int>& first, float ratio) {
    for (size_t j = 1; j < m.size(); ++j)
        if (pointRow(first, m[j].trainIdx) != pointRow(first, m[0].trainIdx))
            return m[0].distance < ratio * m[j].distance;
    return false;
}

// Normalize illumination so feature matching survives light/color changes: CLAHE on the luma. MUST be
// applied identically to BOTH doodle build and live reloc detection or descriptors stop matching.
// thread_local so the reloc/map/UI threads each keep their own reusable instance.
inline void normalizeForFeatures(cv::Mat& gray) {
    if (gray.empty() || gray.type() != CV_8UC1) return;
    static thread_local cv::Ptr<cv::CLAHE> clahe = cv::createCLAHE(2.0, cv::Size(8, 8));
    cv::Mat tmp;
    clahe->apply(gray, tmp);   // not in-place, and never aliases a caller's source bitmap
    gray = tmp;
}

// Most places a design filter may nominate. Each is one more descriptor to match per tick.
constexpr int kMaxFilterTargets = 300;

// ORB's orientation of a patch: the angle (degrees, [0,360)) of the intensity centroid within a
// radius-15 disc, so a place a filter chose is described rotated the way ORB would have described it.
inline float intensityCentroidAngle(const cv::Mat& gray, const cv::Point2f& p) {
    const int cx = (int)std::lround(p.x), cy = (int)std::lround(p.y), R = 15;
    double m01 = 0, m10 = 0;
    for (int dy = -R; dy <= R; ++dy) {
        const int y = cy + dy;
        if (y < 0 || y >= gray.rows) continue;
        const uchar* row = gray.ptr<uchar>(y);
        for (int dx = -R; dx <= R; ++dx) {
            const int x = cx + dx;
            if (x < 0 || x >= gray.cols || dx * dx + dy * dy > R * R) continue;
            m10 += dx * row[x]; m01 += dy * row[x];
        }
    }
    float a = (float)(std::atan2(m01, m10) * 180.0 / CV_PI);
    return a < 0 ? a + 360.0f : a;
}

// Lowe's ratio for registering the clean-wall photo to the capture photo (two photos of the same wall,
// so the ordinary 0.75). Named, so it is not mistaken for the reloc or corroboration ratios.
constexpr float kCleanWallMatchRatio = 0.75f;
// How far (capture-photo px) the clean-wall photo may sit off the capture photo once registered: the
// registration's own RANSAC tolerance. A bare-wall feature that close to a photo feature is the same place.
constexpr double kCleanWallRegistrationPx = 4.0;

// Result of matching one target set's features, each against the live keypoints near where the
// design says it should be.
struct GatedMatch {
    std::vector<char> hit;          // per target row: won the ratio test near its predicted position
    std::vector<char> observed;     // per target row: predicted visible AND had a real ratio test
    std::vector<int> hitQuery;      // per target row: the live keypoint that corroborated it, or -1
    int matched = 0;
    int predicted = 0;
    int loneSkips = 0;              // predicted, but only one candidate: no second-best to divide by
    float displacedMean = 0.0f;     // gatedMatchWithBaseline: matches at displaced placements, averaged
    bool marginFailed = false;      // gatedMatchWithBaseline: true alignment did not beat chance
};

// The wall exclusion list: features known to be bare wall (the clean-wall photo, the wall before any
// doodle or paint), projected into the live frame through the lock's pose.
struct WallExclusion {
    std::vector<cv::Point2f> uv;    // projected pixel of each bare-wall feature that lands in the frame
    std::vector<int> row;           // its row in [descs]
    cv::Mat descs;                  // the bare-wall descriptors (all rows; [row] indexes them)
};

// The IMPLEMENTATION.md 4.5 gated match, for any set of design features (the primary artwork's, or a
// filter's): each design feature is projected through the lock's pose into the live frame, and only
// live keypoints within [radiusPx] of that prediction may answer for it, by Lowe's ratio. See
// MobileGS::tryUpdateDoodle for why each skip and each count is what it is.
void gatedMatchSet(const cv::Mat& artDescs, const std::vector<cv::Point2f>& artPts2d,
                   int artImgW, int artImgH,
                   const std::vector<cv::KeyPoint>& kps, const cv::Mat& descs,
                   const KeypointGrid& grid, const glm::mat4& camFromDesign,
                   float designHalfW, float designHalfH,
                   float pnpFx, float pnpFy, float pnpCx, float pnpCy,
                   float radiusPx, float frameW, float frameH,
                   float kCorrobLoweRatio /* MobileGS::kCorrobLoweRatio, passed by every caller */,
                   GatedMatch& out, std::vector<int>* validQuery,
                   const WallExclusion* wall = nullptr) {
    out.hit.assign((size_t)artDescs.rows, 0);
    out.observed.assign((size_t)artDescs.rows, 0);
    out.hitQuery.assign((size_t)artDescs.rows, -1);
    out.matched = out.predicted = out.loneSkips = 0;
    auto& hit = out.hit; auto& observed = out.observed; auto& hitQuery = out.hitQuery;
    int& matched = out.matched; int& predicted = out.predicted;
    // Descriptor distance, computed directly rather than through a matcher: the query here is
    // "these few candidates", and building a per-feature cv::Mat to hand to knnMatch would cost
    // more than the comparison. L2 for SuperPoint (CV_32F), Hamming for ORB — the same pairing
    // mL2Matcher/mMatcher encode, and the type equality was checked above.
    const bool isFloat = descs.type() == CV_32F;
    const int dcols = descs.cols;
    auto descDistance = [&](int q, int a) -> float {
        if (isFloat) {
            const float* pq = descs.ptr<float>(q);
            const float* pa = artDescs.ptr<float>(a);
            float acc = 0.0f;
            for (int k = 0; k < dcols; ++k) { const float d = pq[k] - pa[k]; acc += d * d; }
            return std::sqrt(acc);
        }
        const uchar* pq = descs.ptr<uchar>(q);
        const uchar* pa = artDescs.ptr<uchar>(a);
        int acc = 0;
        for (int k = 0; k < dcols; ++k) acc += __builtin_popcount((unsigned)(pq[k] ^ pa[k]));
        return (float)acc;
    };

    std::vector<int> cand;
    int loneCandidateSkips = 0;
    for (int a = 0; a < artDescs.rows; ++a) {
        const cv::Point2f& ap = artPts2d[(size_t)a];
        // Composite pixel -> design-plane metres. The overlay quad spans [-halfW, halfW] x
        // [-halfH, halfH] with the texture stretched across it and V flipped (OverlayRenderer
        // writes `1 - v` alongside `y = -halfH + v * 2 * halfH`), so image row 0 is +halfH. The
        // mapping is parametric in the composite's size, which is why it needs no aspect
        // agreement between the bitmap and the quad.
        const float lx = designHalfW * (2.0f * ap.x / (float)artImgW - 1.0f);
        const float ly = designHalfH * (1.0f - 2.0f * ap.y / (float)artImgH);
        const glm::vec4 pc = camFromDesign * glm::vec4(lx, ly, 0.0f, 1.0f);
        if (!(pc.z > 1e-4f)) continue;                       // behind or on the camera plane
        const float u = pnpFx * pc.x / pc.z + pnpCx;
        const float v = pnpFy * pc.y / pc.z + pnpCy;
        if (!std::isfinite(u) || !std::isfinite(v)) continue;
        // Predicted OUTSIDE the frame is not visible, and must not count in the denominator —
        // that is the whole of 5b.1. The radius is allowed as slack on each edge because a
        // feature predicted just off-frame can still have its true detection just on it.
        if (u < -radiusPx || v < -radiusPx || u > frameW + radiusPx || v > frameH + radiusPx) continue;
        ++predicted;

        grid.candidatesWithin(u, v, radiusPx, cand);
        // The grid returns a SUPERSET (every keypoint in the swept cells: whole cells covering
        // the query's bounding box, not the r-disc). Its own contract leaves the exact test to
        // the caller, and without it a candidate in a swept corner cell -- up to ~2.8r away
        // with cell == r -- could win the ratio test, and a lone
        // in-radius candidate could be "rescued" into a ratio test by an out-of-radius
        // neighbour. Apply it before anything counts candidates.
        KeypointGrid::keepWithinRadius(kps, u, v, radiusPx, cand);
        if (cand.size() < 2) {
            // Lowe's ratio needs a second-best to divide by. With one candidate there is nothing
            // to compare against, and accepting it unconditionally would corroborate any
            // keypoint that happens to land near the prediction regardless of what it looks
            // like — a confidence signal that measures the wall's texture density instead of its
            // agreement with the design, feeding PoseFusion's correction strength.
            //
            // Skipping deflates `matched` without touching `predicted`, so the cost shows up
            // as lower confidence — but "lower confidence" is not free: it maps through
            // PoseFusion's alpha to LESS relocalization correction and therefore more
            // accumulated drift, which is the failure corroboration exists to prevent. So this
            // is conservative against false snapping and anti-conservative against drift, and
            // the only thing that tells you which side you are on is the rate.
            //
            // Published on its own diagnostic channel rather than logged, because at the MIN_PX
            // floor a sparse frame can skip most of what it predicted and the symptom — a wall
            // that has apparently stopped corroborating — looks identical to an unpainted one.
            // E6 sets rho against this number.
            if (cand.size() == 1) ++loneCandidateSkips;
            continue;
        }
        observed[a] = 1;
        float best = FLT_MAX, second = FLT_MAX;
        int bestQ = -1;
        for (int q : cand) {
            const float d = descDistance(q, a);
            if (d < best) { second = best; best = d; bestQ = q; }
            else if (d < second) { second = d; }
        }
        if (bestQ < 0) continue;
        if (best < kCorrobLoweRatio * second) {
            // Bare wall explains this live feature at least as well as the design does: it is the
            // wall's own texture, not paint. Observed (so the confirmation count resets), not a hit.
            if (wall && !wall->uv.empty()) {
                const cv::Point2f qp = kps[(size_t)bestQ].pt;
                const float r2 = radiusPx * radiusPx;
                bool isWall = false;
                for (size_t w = 0; w < wall->uv.size() && !isWall; ++w) {
                    const float ex = wall->uv[w].x - qp.x, ey = wall->uv[w].y - qp.y;
                    if (ex * ex + ey * ey > r2) continue;
                    const int wr = wall->row[w];
                    float d;
                    if (isFloat) {
                        const float* pq = descs.ptr<float>(bestQ);
                        const float* pw = wall->descs.ptr<float>(wr);
                        float acc = 0.0f;
                        for (int k = 0; k < dcols; ++k) { const float t = pq[k] - pw[k]; acc += t * t; }
                        d = std::sqrt(acc);
                    } else {
                        const uchar* pq = descs.ptr<uchar>(bestQ);
                        const uchar* pw = wall->descs.ptr<uchar>(wr);
                        int acc = 0;
                        for (int k = 0; k < dcols; ++k) acc += __builtin_popcount((unsigned)(pq[k] ^ pw[k]));
                        d = (float)acc;
                    }
                    if (d <= best) isWall = true;
                }
                if (isWall) continue;
            }
            hit[a] = 1;
            hitQuery[a] = bestQ;
            ++matched;
            if (validQuery) validQuery->push_back(bestQ);
        }
    }
    out.loneSkips = loneCandidateSkips;
}

// gatedMatchSet plus the baseline margin check: the same set is matched at four DISPLACED placements
// of the design (shifted well past the search radius, so a real feature cannot answer for both). A
// pass counts only when its true alignment beats chance: matched at the true placement must exceed
// twice the displaced average. Chance-level agreement means the pass is reading wall texture, and
// its hits are dropped. The tick is NO DATA for those rows, not a miss: on a repetitive design
// (patterns, lettering, fills) the displaced placements match too, and treating every such tick as a
// miss reset the confirmation counts every other frame, so real paint there could never confirm.
void gatedMatchWithBaseline(const cv::Mat& artDescs, const std::vector<cv::Point2f>& artPts2d,
                            int artImgW, int artImgH,
                            const std::vector<cv::KeyPoint>& kps, const cv::Mat& descs,
                            const KeypointGrid& grid, const glm::mat4& camFromDesign,
                            float designHalfW, float designHalfH,
                            float pnpFx, float pnpFy, float pnpCx, float pnpCy,
                            float radiusPx, float frameW, float frameH, float loweRatio,
                            float shiftXm, float shiftYm,
                            GatedMatch& out, std::vector<int>* validQuery, const WallExclusion* wall) {
    const size_t validBefore = validQuery ? validQuery->size() : 0;
    gatedMatchSet(artDescs, artPts2d, artImgW, artImgH, kps, descs, grid, camFromDesign, designHalfW,
                  designHalfH, pnpFx, pnpFy, pnpCx, pnpCy, radiusPx, frameW, frameH, loweRatio, out,
                  validQuery, wall);
    if (out.matched == 0) return;
    const float dx[4] = {shiftXm, -shiftXm, 0.0f, 0.0f};
    const float dy[4] = {0.0f, 0.0f, shiftYm, -shiftYm};
    int displaced = 0;
    for (int i = 0; i < 4; ++i) {
        GatedMatch d;
        const glm::mat4 shifted = camFromDesign * glm::translate(glm::mat4(1.0f), glm::vec3(dx[i], dy[i], 0.0f));
        gatedMatchSet(artDescs, artPts2d, artImgW, artImgH, kps, descs, grid, shifted, designHalfW,
                      designHalfH, pnpFx, pnpFy, pnpCx, pnpCy, radiusPx, frameW, frameH, loweRatio, d,
                      nullptr, wall);
        displaced += d.matched;
    }
    out.displacedMean = displaced / 4.0f;
    if (!((float)out.matched > 2.0f * out.displacedMean)) {
        std::fill(out.hit.begin(), out.hit.end(), (char)0);
        std::fill(out.observed.begin(), out.observed.end(), (char)0);
        std::fill(out.hitQuery.begin(), out.hitQuery.end(), -1);
        out.matched = 0;
        out.marginFailed = true;
        if (validQuery) validQuery->resize(validBefore);
    }
}

// C++17-compatible atomic double add via CAS loop.
inline void atomicAddDouble(std::atomic<double>* a, double v) {
    double old = a->load(std::memory_order_relaxed);
    while (!a->compare_exchange_weak(old, old + v, std::memory_order_relaxed, std::memory_order_relaxed)) {}
}

struct StageTimer {
    std::atomic<double>* accum;
    std::atomic<uint64_t>* count;
    std::chrono::steady_clock::time_point start;
    StageTimer(std::atomic<double>* a, std::atomic<uint64_t>* c)
        : accum(a), count(c), start(std::chrono::steady_clock::now()) {}
    ~StageTimer() {
        double ms = std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now() - start).count();
        atomicAddDouble(accum, ms);
        count->fetch_add(1, std::memory_order_relaxed);
    }
};
}

extern JavaVM* gJvm;

struct JniThreadAttacher {
    JNIEnv* env = nullptr;
    bool didAttach = false;
    JniThreadAttacher() {
        if (gJvm) {
            jint res = gJvm->GetEnv((void**)&env, JNI_VERSION_1_6);
            if (res == JNI_EDETACHED) {
                if (gJvm->AttachCurrentThread(&env, nullptr) == JNI_OK) didAttach = true;
            }
        }
    }
    ~JniThreadAttacher() {
        if (didAttach && gJvm) gJvm->DetachCurrentThread();
    }
};

MobileGS::~MobileGS() {
    destroy();
}

bool MobileGS::loadDistortionHead(const std::vector<uchar>& onnxBytes) {
    if (!mDistortionHead.load(onnxBytes)) return false;
    std::lock_guard<std::mutex> lock(mDistortionMutex);
    if (!mDistortionThread.joinable()) {
        mDistortionRunning = true;
        mDistortionThread = std::thread(&MobileGS::distortionThreadFunc, this);
    }
    return true;
}

void MobileGS::submitDistortionInference(cv::Mat livePatch, cv::Mat canonicalPatch) {
    if (!mDistortionHead.isLoaded() || livePatch.empty() || canonicalPatch.empty()) return;
    {
        std::lock_guard<std::mutex> lock(mDistortionMutex);
        if (!mDistortionRunning) return;
        // A slow inference never builds a backlog of stale camera frames. Keep only the newest pair.
        mDistortionPendingLive = std::move(livePatch);
        mDistortionPendingCanonical = std::move(canonicalPatch);
        mDistortionRequested = true;
    }
    mDistortionCv.notify_one();
}

void MobileGS::distortionThreadFunc() {
    for (;;) {
        cv::Mat live, canonical;
        {
            std::unique_lock<std::mutex> lock(mDistortionMutex);
            mDistortionCv.wait(lock, [this] { return mDistortionRequested || !mDistortionRunning; });
            if (!mDistortionRunning) return;
            live = std::move(mDistortionPendingLive);
            canonical = std::move(mDistortionPendingCanonical);
            mDistortionRequested = false;
        }
        std::array<float, 13> prediction{};
        if (mDistortionHead.run(live, canonical, prediction) &&
            std::isfinite(prediction[11]) && std::isfinite(prediction[12])) {
            mLastDistortionMatchability.store(std::clamp(prediction[11], 0.0f, 1.0f),
                                              std::memory_order_relaxed);
            mLastDistortionCoverage.store(std::clamp(prediction[12], 0.0f, 1.0f),
                                          std::memory_order_relaxed);
        }
    }
}

void MobileGS::initialize(int /*width*/, int /*height*/) {
    // width/height are unused: they used to seed mScreenWidth/mScreenHeight, which nothing in this
    // engine ever read (see setViewportSize's definition). Left in the signature so the JNI call
    // site (nativeInitialize) doesn't need to change.
    std::lock_guard<std::mutex> lock(mMutex);
    // 1500, not 500. This is the QUERY side: the live frame matched against a doodle built with
    // ORB(1500) (MetricDoodleBuilder) or ORB(1000) (generateDoodle). Detecting a third as
    // many features on the query as exist in the reference throws away matches before the ratio test
    // even runs — and PnP needs 8 survivors from a frame that may show the marks small, partial or
    // off-centre. ORB is cheap next to the SuperPoint path this falls back from, and it runs on the
    // background reloc thread, so the symmetric budget is the right default.
    mFeatureDetector = cv::ORB::create(1500);
    mMatcher = cv::DescriptorMatcher::create("BruteForce-Hamming");
    mL2Matcher = cv::DescriptorMatcher::create("BruteForce");

    memset(mViewMatrix, 0, sizeof(mViewMatrix));
    memset(mAnchorMatrix, 0, sizeof(mAnchorMatrix));
    mViewMatrix[0] = mViewMatrix[5] = mViewMatrix[10] = mViewMatrix[15] = 1.0f;
    mAnchorMatrix[0] = mAnchorMatrix[5] = mAnchorMatrix[10] = mAnchorMatrix[15] = 1.0f;

    if (!mRelocRunning) {
        mRelocRunning = true;
        mRelocThread = std::thread(&MobileGS::relocThreadFunc, this);
    }
}

void MobileGS::setLiveIntrinsics(const float* intr4) {
    std::lock_guard<std::mutex> lock(mMutex);
    memcpy(mLiveIntrinsics, intr4, 4 * sizeof(float));
}

void MobileGS::setCameraAttitude(const float* earthFromCam9) {
    std::lock_guard<std::mutex> lock(mMutex);
    mHasCameraAttitude = false;
    if (!earthFromCam9) return;
    for (int i = 0; i < 9; ++i) if (!std::isfinite(earthFromCam9[i])) return;
    memcpy(mCameraAttitude, earthFromCam9, 9 * sizeof(float));
    mHasCameraAttitude = true;
}

bool MobileGS::getWallNormalEnu(float out3[3]) const {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!mHasWallNormalEnu) return false;
    memcpy(out3, mWallNormalEnu, 3 * sizeof(float));
    return true;
}

bool MobileGS::getEarthFrame(float out12[12]) const {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!mHasSensorPrior) return false;
    memcpy(out12, mEarthFromDoodle, 9 * sizeof(float));
    memcpy(out12 + 9, mLockCamCentre, 3 * sizeof(float));
    return true;
}

void MobileGS::setEarthFrame(const float* v12) {
    std::lock_guard<std::mutex> lock(mMutex);
    mHasSensorPrior = false;
    if (!v12) return;
    for (int i = 0; i < 12; ++i) if (!std::isfinite(v12[i])) return;
    // earth <- doodle must be a rotation: reject a corrupt record rather than steer by it.
    const cv::Matx33d R((double)v12[0], v12[1], v12[2], v12[3], v12[4], v12[5], v12[6], v12[7], v12[8]);
    if (std::abs(cv::determinant(R) - 1.0) > 1e-2) return;
    const cv::Matx33d should = R * R.t();
    for (int i = 0; i < 9; ++i) if (std::abs(should.val[i] - (i % 4 == 0 ? 1.0 : 0.0)) > 1e-2) return;
    memcpy(mEarthFromDoodle, v12, 9 * sizeof(float));
    memcpy(mLockCamCentre, v12 + 9, 3 * sizeof(float));
    mHasSensorPrior = true;
}

void MobileGS::setWallNormalEnu(const float* n3) {
    std::lock_guard<std::mutex> lock(mMutex);
    mHasWallNormalEnu = false;
    mWallNormalDisagree = 0;
    if (!n3) return;
    const double len = std::sqrt((double)n3[0] * n3[0] + (double)n3[1] * n3[1] + (double)n3[2] * n3[2]);
    if (!(len > 1e-6) || !std::isfinite(len)) return;
    for (int i = 0; i < 3; ++i) mWallNormalEnu[i] = (float)(n3[i] / len);
    mHasWallNormalEnu = true;
}

bool MobileGS::sensorTurnHomography(const cv::Matx33d& earthFromCam, const cv::Vec3d& wallNormalEnu,
                                    const double K4[4], cv::Matx33d& virtFromCur,
                                    double& turnDeg, double& obliquityDeg) {
    turnDeg = 0.0; obliquityDeg = 0.0;
    if (!(K4[0] > 0.0) || !(K4[1] > 0.0)) return false;
    const double nLen = cv::norm(wallNormalEnu);
    if (!(nLen > 1e-9)) return false;
    const cv::Matx33d camFromEarth = earthFromCam.t();
    // The virtual camera looks INTO the wall: its optical axis is minus the normal, in the camera.
    cv::Vec3d z = -(camFromEarth * (wallNormalEnu / nLen));
    const double zLen = cv::norm(z);
    if (!(zLen > 1e-9)) return false;
    z /= zLen;
    obliquityDeg = std::acos(std::max(-1.0, std::min(1.0, z[2]))) * 180.0 / CV_PI;
    if (obliquityDeg > 75.0) return false; // the wall faces away, or is nearly edge-on
    // Upright: image down is the world's down, projected across the view; for a floor or ceiling
    // (normal along gravity) there is no world down across it, so keep the live frame's own.
    const cv::Vec3d upCam = camFromEarth * cv::Vec3d(0, 0, 1);
    cv::Vec3d y = -(upCam - upCam.dot(z) * z);
    if (cv::norm(y) < 0.2) {
        const cv::Vec3d down(0, 1, 0);
        y = down - down.dot(z) * z;
    }
    const double yLen = cv::norm(y);
    if (!(yLen > 1e-9)) return false;
    y /= yLen;
    const cv::Vec3d x = y.cross(z);
    // Rows are the virtual axes in live-camera coordinates: R maps live-camera rays to virtual ones.
    const cv::Matx33d R(x[0], x[1], x[2], y[0], y[1], y[2], z[0], z[1], z[2]);
    turnDeg = std::acos(std::max(-1.0, std::min(1.0, (cv::trace(R) - 1.0) / 2.0))) * 180.0 / CV_PI;
    if (turnDeg < 10.0) return false;
    // Square-on, the wall the frame saw spreads by 1/cos(obliquity): narrow the focal to match, and
    // put the principal point where the live frame's centre lands.
    const double c = std::max(0.26, std::cos(obliquityDeg * CV_PI / 180.0));
    const double fx = K4[0] * c, fy = K4[1] * c;
    const cv::Vec3d centreRay = R * cv::Vec3d(0, 0, 1);
    if (!(centreRay[2] > 1e-6)) return false;
    const double cx = K4[2] - fx * centreRay[0] / centreRay[2];
    const double cy = K4[3] - fy * centreRay[1] / centreRay[2];
    const cv::Matx33d Kv(fx, 0, cx, 0, fy, cy, 0, 0, 1);
    const cv::Matx33d K(K4[0], 0, K4[2], 0, K4[1], K4[3], 0, 0, 1);
    cv::Matx33d H = Kv * R * K.inv();
    if (!(std::abs(H(2, 2)) > 1e-12)) return false;
    virtFromCur = (1.0 / H(2, 2)) * H;
    return true;
}

bool MobileGS::wallNormalFromLock(const std::vector<cv::Point3f>& pts, const cv::Matx33d& camFromFpR,
                                  const cv::Vec3d& camFromFpT, const cv::Matx33d& earthFromCam,
                                  cv::Vec3d& outEnu) {
    if (pts.size() < 12) return false;
    cv::Mat data((int)pts.size(), 3, CV_64F);
    for (int i = 0; i < (int)pts.size(); ++i) {
        data.at<double>(i, 0) = pts[i].x; data.at<double>(i, 1) = pts[i].y; data.at<double>(i, 2) = pts[i].z;
    }
    cv::PCA pca(data, cv::noArray(), cv::PCA::DATA_AS_ROW);
    const double l1 = pca.eigenvalues.at<double>(1), l2 = pca.eigenvalues.at<double>(2);
    // A wall: spread in two directions, thin in the third.
    if (!(l1 > 1e-12) || l2 > 0.1 * l1) return false;
    cv::Vec3d n(pca.eigenvectors.at<double>(2, 0), pca.eigenvectors.at<double>(2, 1), pca.eigenvectors.at<double>(2, 2));
    const cv::Vec3d mean(pca.mean.at<double>(0), pca.mean.at<double>(1), pca.mean.at<double>(2));
    // Toward the camera: its centre in the doodle frame is -R^T t.
    const cv::Vec3d centre = -(camFromFpR.t() * camFromFpT);
    if (n.dot(centre - mean) < 0) n = -n;
    cv::Vec3d enu = earthFromCam * (camFromFpR * n);
    const double len = cv::norm(enu);
    if (!(len > 1e-9)) return false;
    outEnu = enu / len;
    return true;
}

void MobileGS::updateCamera(float* viewMat, float* projMat) {
    std::lock_guard<std::mutex> lock(mMutex);
    memcpy(mViewMatrix, viewMat, 16 * sizeof(float));
    // projMat is deliberately NOT stored: nothing in this engine reads a projection matrix (the
    // mProjMatrix field it used to feed, and the mCameraReady flag this used to set, were both
    // write-only). Logged once rather than every call -- this runs on the per-frame render path,
    // so a warning on every call would flood logcat for a caller who will never see it stop.
    static std::atomic<bool> sWarned{false};
    if (!sWarned.exchange(true, std::memory_order_relaxed)) {
        LOGE("updateCamera: the projection-matrix argument is a no-op -- nothing reads it. "
             "(This warning is logged once.)");
    }
}

void MobileGS::updateLightLevel(float level) {
    // Cross-thread scalar (written here on the caller's thread, read unlocked by the reloc worker
    // thread in runRelocPass / getSuperPointFeatures / getDoodleKeypoints / generateDoodle),
    // so this is atomic like every other piece of cross-thread scalar state in this class rather than
    // mMutex -- no invariant here ties mLightLevel to anything else the mutex protects.
    mLightLevel.store(level, std::memory_order_relaxed);
}

void MobileGS::updateAnchorTransform(float* transformMat) {
    std::lock_guard<std::mutex> lock(mMutex);
    memcpy(mAnchorMatrix, transformMat, 16 * sizeof(float));
}

void MobileGS::updateDeviceMotion(float* angularVel, float* linearVel) {
    // Deliberately a no-op: neither value is read anywhere in this engine -- there is no deblur or
    // motion-compensation consumer of angular/linear velocity in this file. The previous
    // implementation stored into mLastAngularVelocity/mLastLinearVelocity fields that nothing ever
    // read, so calling this silently did nothing while looking like it fed a consumer. Log it so a
    // caller relying on this finds out, matching setStageEnabled's pattern -- once, not every call,
    // since this is fed from IMU samples at sensor rate and a per-call warning would flood logcat.
    (void)angularVel;
    (void)linearVel;
    static std::atomic<bool> sWarned{false};
    if (!sWarned.exchange(true, std::memory_order_relaxed)) {
        LOGE("updateDeviceMotion is a no-op: no consumer in this engine reads angular/linear "
             "velocity. (This warning is logged once.)");
    }
}

void MobileGS::getAnchorTransform(float* outMat16) const {
    std::lock_guard<std::mutex> lock(mMutex);
    memcpy(outMat16, mAnchorMatrix, 16 * sizeof(float));
}

bool MobileGS::relocCameraIntrinsics(const float* live4, const float* fp4, int frameW, int frameH,
                                     double out4[4]) {
    if (live4 && live4[0] > 0.0f && live4[1] > 0.0f) {
        for (int i = 0; i < 4; ++i) out4[i] = live4[i];
        return true;
    }
    if (fp4 && fp4[0] > 0.0f && fp4[1] > 0.0f) {
        for (int i = 0; i < 4; ++i) out4[i] = fp4[i];
        return true;
    }
    // Coarse default: a ~60 degree horizontal FOV is not knowable here, so keep the historical
    // 1000 px focal, but put the principal point at THIS frame's centre. The old hard-coded
    // (960, 540) was the centre of a 1920x1080 frame and sat outside a 640x480 reloc frame.
    out4[0] = 1000.0; out4[1] = 1000.0;
    out4[2] = frameW > 0 ? frameW * 0.5 : 960.0;
    out4[3] = frameH > 0 ? frameH * 0.5 : 540.0;
    return false;
}

cv::Matx33d MobileGS::planeHomography(const cv::Matx33d& Kcur, const cv::Matx33d& Kfp,
                                      const cv::Matx33d& R, const cv::Vec3d& t,
                                      const cv::Vec3d& n, double d, bool* ok) {
    if (ok) *ok = false;
    if (!(std::abs(d) > 1e-9) || !(std::abs(cv::determinant(Kfp)) > 1e-12)) return cv::Matx33d::zeros();
    const cv::Matx33d M = R + (1.0 / d) * (cv::Matx31d(t[0], t[1], t[2]) * cv::Matx13d(n[0], n[1], n[2]));
    cv::Matx33d H = Kcur * M * Kfp.inv();
    if (!(std::abs(H(2, 2)) > 1e-9)) return cv::Matx33d::zeros();
    H = (1.0 / H(2, 2)) * H;
    if (ok) *ok = true;
    return H;
}

std::vector<MobileGS::RelocScalePass> MobileGS::relocScalePasses(int frameW, int frameH,
                                                                bool superPoint) {
    std::vector<RelocScalePass> out;
    if (frameW <= 0 || frameH <= 0) return out;
    const cv::Rect full(0, 0, frameW, frameH);
    if (!superPoint) {
        out.push_back({full, 0.5});
        out.push_back({full, 2.0});
        return out;
    }
    const double cap = (double)SuperPointDetector::kMaxInputSide;
    const double longest = (double)std::max(frameW, frameH);
    const double plain = std::min(1.0, cap / longest);   // what the plain pass effectively sees
    out.push_back({full, 0.5 * plain});
    const double up = 2.0 * plain;
    const double frac = std::min(1.0, cap / (up * longest));
    const int cw = std::max(8, std::min(frameW, (int)std::lround(frameW * frac)));
    const int ch = std::max(8, std::min(frameH, (int)std::lround(frameH * frac)));
    out.push_back({cv::Rect((frameW - cw) / 2, (frameH - ch) / 2, cw, ch), up});
    return out;
}

bool MobileGS::doodleFrameIsCaptureCamera(const std::vector<cv::Point3f>& pts) {
    if (pts.size() < 3) return false;
    cv::Mat data((int)pts.size(), 3, CV_32F);
    for (int i = 0; i < (int)pts.size(); ++i) {
        data.at<float>(i, 0) = pts[i].x; data.at<float>(i, 1) = pts[i].y; data.at<float>(i, 2) = pts[i].z;
    }
    cv::PCA pca(data, cv::Mat(), cv::PCA::DATA_AS_ROW);
    cv::Vec3d n(pca.eigenvectors.at<float>(2, 0), pca.eigenvectors.at<float>(2, 1), pca.eigenvectors.at<float>(2, 2));
    const cv::Vec3d c(pca.mean.at<float>(0, 0), pca.mean.at<float>(0, 1), pca.mean.at<float>(0, 2));
    const double nn = cv::norm(n);
    if (!(nn > 1e-9)) return false;
    n /= nn;
    // Scale-free: compare the origin's distance from the plane with the marks' own extent, so the
    // test reads the same in metres (ARCore) and in normalised photosphere units (standalone). A
    // camera a wall-distance away gives a ratio well above 1; the page frame gives ~0.
    double extent = 0.0;
    for (const auto& p : pts) extent = std::max(extent, cv::norm(cv::Vec3d(p.x, p.y, p.z) - c));
    if (!(extent > 0.0)) return false;
    return std::abs(n.dot(c)) > 0.05 * extent;
}

// Caller holds mMutex. True when an outline and one of the two edges-only inputs are set, which nothing
// does while a wall doodle is loaded (see setEdgesWorldFromFrame): the frame is worth feeding the pass.
bool MobileGS::edgesOnlyTargetLocked() const {
    return mOutline2D.size() >= 3 && (mHasEdgesWorldFrame || mHasSensorPrior);
}

void MobileGS::setEdgesWorldFromFrame(const float* worldFromE16) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!worldFromE16) { mHasEdgesWorldFrame = false; return; }
    for (int i = 0; i < 16; ++i) {
        if (!std::isfinite(worldFromE16[i])) { mHasEdgesWorldFrame = false; return; }
    }
    memcpy(mEdgesWorldFromFrame, worldFromE16, 16 * sizeof(float));
    mEdgesWorldFrameTime = std::chrono::steady_clock::now();
    mHasEdgesWorldFrame = true;
}

// The surface edges as the tracking target (no wall doodle). See setEdgesWorldFromFrame in the header.
// UNVERIFIED ON A DEVICE: written blind. The two branches are independent; if either misbehaves the other
// still stands, and with neither input set this returns false and the pass idles exactly as before.
bool MobileGS::runEdgesOnlyPass(const cv::Mat& frame, const float* relocView, const float* relocAttitude) {
    if (frame.empty() || !relocView) return false;
    bool external = false;
    float worldFromE[16];
    float live4[4];
    uint64_t generation = 0;
    bool havePrior = false;
    float priorPose[16];
    std::vector<cv::Point3f> corners;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (mOutline2D.size() < 3) return false;
        external = mHasEdgesWorldFrame &&
            (std::chrono::steady_clock::now() - mEdgesWorldFrameTime) < std::chrono::milliseconds(kEdgesWorldFrameMaxAgeMs);
        memcpy(worldFromE, mEdgesWorldFromFrame, 16 * sizeof(float));
        memcpy(live4, mLiveIntrinsics, 4 * sizeof(float));
        generation = mDoodleGeneration;
        if (!external && relocAttitude && mHasSensorPrior) {
            // The same sensor guess the feature pass makes (rotation from the attitude and the saved
            // earth <- E, position from where that record's camera stood), with E in place of the doodle.
            cv::Matx33d earthFromCam = cv::Matx33d::eye();
            for (int i = 0; i < 9; ++i) earthFromCam.val[i] = relocAttitude[i];
            const cv::Matx33d eD((double)mEarthFromDoodle[0], mEarthFromDoodle[1], mEarthFromDoodle[2],
                                 mEarthFromDoodle[3], mEarthFromDoodle[4], mEarthFromDoodle[5],
                                 mEarthFromDoodle[6], mEarthFromDoodle[7], mEarthFromDoodle[8]);
            const cv::Matx33d Rg = earthFromCam.t() * eD;                  // cam <- E
            const cv::Vec3d ctr(mLockCamCentre[0], mLockCamCentre[1], mLockCamCentre[2]);
            const cv::Vec3d tg = -(Rg * ctr);
            glm::mat4 P(1.0f);                                              // column-major
            for (int r = 0; r < 3; ++r) { for (int k = 0; k < 3; ++k) P[k][r] = (float)Rg(r, k); P[3][r] = (float)tg[r]; }
            memcpy(priorPose, glm::value_ptr(P), 16 * sizeof(float));
            for (const cv::Point2f& q : mOutline2D) {
                const glm::vec3 w = mOutlineO + mOutlineU * q.x + mOutlineV * q.y;
                corners.emplace_back(w.x, w.y, w.z);
            }
            havePrior = true;
        }
    }
    if (!external && !havePrior) return false;

    double K[4];
    const bool realK = relocCameraIntrinsics(live4, nullptr, frame.cols, frame.rows, K);

    if (external) {
        // The renderer vouches for E (its anchor is tracked): camFromE (OpenCV camera) for THIS frame is
        // diag(1,-1,-1) * view(frame) * worldFromE. The seq is deliberately not bumped: this is a
        // standing pose for the paint grid, not a relocalization fix for PoseFusion.
        const glm::mat4 Cf(1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0,0,0,1);
        const glm::mat4 pose = Cf * glm::make_mat4(relocView) * glm::make_mat4(worldFromE);
        {
            std::lock_guard<std::mutex> lock(mMutex);
            if (generation != mDoodleGeneration || !mHasEdgesWorldFrame) return true;
            memcpy(mPnpCamFromFpWorld, glm::value_ptr(pose), 16 * sizeof(float));
            memcpy(mPnpSolveView, relocView, 16 * sizeof(float));
            for (int i = 0; i < 4; ++i) mPnpIntrinsics[i] = realK ? (float)K[i] : 0.0f;
            mLastRelocReject.store(realK ? kRelocOk : kRelocNoDoodle, std::memory_order_relaxed);
        }
        if (realK) updatePaintGrid(frame);
        return true;
    }

    // Hunting: no trusted frame, so snap the sensor guess onto the corners in view.
    if (!realK) return true;
    cv::Mat gray;
    cv::cvtColor(frame, gray, cv::COLOR_RGB2GRAY);
    normalizeForFeatures(gray);
    int used = 0; double rms = 0.0;
    if (!refinePriorFromOutline(gray, K, corners, priorPose, used, rms) || used < kEdgeFixMinCorners) {
        mLastRelocReject.store(kRelocFewMatches, std::memory_order_relaxed);
        return true;
    }
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (generation != mDoodleGeneration) return true;
        memcpy(mPnpCamFromFpWorld, priorPose, 16 * sizeof(float));
        memcpy(mPnpSolveView, relocView, 16 * sizeof(float));
        for (int i = 0; i < 4; ++i) mPnpIntrinsics[i] = (float)K[i];
        // A corner is one vote that stands for kEdgeFixCornerWeight feature inliers: PoseFusion's
        // gates (20 inliers, ratio 0.7) were written for feature counts. Every corner counted fitted.
        const int votes = used * kEdgeFixCornerWeight;
        mPnpInlierCount.store(votes, std::memory_order_relaxed);
        mPnpMatchCount.store(votes, std::memory_order_relaxed);
        mPnpPaintInliers.store(0, std::memory_order_relaxed);
        mPnpInlierSpread = -1.0f;                                           // not measured
        mPnpResultSeq.fetch_add(1, std::memory_order_relaxed);
        for (long& seen : mWallLastSeen) ++seen;   // no mark was looked for: no mark ages
        mPnpPublishTime = std::chrono::steady_clock::now();
        mLastRelocReject.store(kRelocOk, std::memory_order_relaxed);
    }
    __android_log_print(ANDROID_LOG_INFO, "MobileGS", "edges-only fix: %d corners, rms %.3f m", used, rms);
    return true;
}

// ---- Edge fallback: a project with a wall doodle AND a surface outline --------------------------------
// UNVERIFIED ON A DEVICE (written blind). Kotlin (EdgeDoodleCoop / ArRenderer) arbitrates; native only
// measures. The fix goes in its OWN slot (mEdgeFix*), never in the doodle's mPnp* slots, so an edge fix can
// not displace or pull a doodle lock whatever happens here. Read with getEdgeFix.

void MobileGS::setEdgeFallback(const float* cornersXyz, int n, const float* record12) {
    std::lock_guard<std::mutex> lock(mMutex);
    mHasEdgeFallback = false;
    mHasEdgeFbPrior = false;
    mEdgeFbCorners.clear();
    mEdgeFixVotes = 0;   // a fix measured for other corners is not this one's; the seq only ever climbs
    if (!cornersXyz || n < 3) return;
    for (int i = 0; i < n * 3; ++i) if (!std::isfinite(cornersXyz[i])) return;
    for (int i = 0; i < n; ++i) mEdgeFbCorners.emplace_back(cornersXyz[3 * i], cornersXyz[3 * i + 1], cornersXyz[3 * i + 2]);
    mHasEdgeFallback = true;
    if (!record12) return;
    // Same acceptance as setEarthFrame: finite, and earth <- E a rotation.
    for (int i = 0; i < 12; ++i) if (!std::isfinite(record12[i])) return;
    const cv::Matx33d R((double)record12[0], record12[1], record12[2], record12[3], record12[4], record12[5],
                        record12[6], record12[7], record12[8]);
    if (std::abs(cv::determinant(R) - 1.0) > 1e-2) return;
    const cv::Matx33d should = R * R.t();
    for (int i = 0; i < 9; ++i) if (std::abs(should.val[i] - (i % 4 == 0 ? 1.0 : 0.0)) > 1e-2) return;
    memcpy(mEdgeFbEarthFromE, record12, 9 * sizeof(float));
    memcpy(mEdgeFbCentre, record12 + 9, 3 * sizeof(float));
    mHasEdgeFbPrior = true;
}

// Same layout as getRelocResult (36 floats): pose camFromE (OpenCV camera), votes, votes, seq, solve view, -1.
void MobileGS::getEdgeFix(float* out) const {
    std::lock_guard<std::mutex> lock(mMutex);
    memcpy(out, mEdgeFixPose, 16 * sizeof(float));
    const int votes = mEdgeFixVotes;
    out[16] = (float)votes;
    out[17] = (float)votes;
    out[18] = (float)mEdgeFixSeq.load(std::memory_order_relaxed);
    memcpy(out + 19, mEdgeFixView, 16 * sizeof(float));
    out[35] = -1.0f;
}

// One attempt, called from runRelocPass while a wall doodle is loaded. Hunting only (the compass guess snapped
// onto the corners in view). Rate limited: often while the doodle has not locked, rarely (a cross-check
// sample) while it has. Returns nothing: the result, if any, is in the edge slot.
void MobileGS::runEdgeFallbackPass(const cv::Mat& frame, const float* relocView, const float* relocAttitude) {
    if (frame.empty() || !relocView || !relocAttitude) return;
    const auto now = std::chrono::steady_clock::now();
    float live4[4];
    float priorPose[16];
    uint64_t generation = 0;
    std::vector<cv::Point3f> corners;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (!mHasEdgeFallback || !mHasEdgeFbPrior || mEdgeFbCorners.size() < 3) return;
        const bool doodleFresh = mPnpResultSeq.load(std::memory_order_relaxed) > 0 &&
            (now - mPnpPublishTime) < std::chrono::milliseconds(kEdgeFbDoodleFreshMs);
        const int interval = doodleFresh ? kEdgeFbCheckIntervalMs : kEdgeFbSearchIntervalMs;
        if (now - mEdgeFbLastRun < std::chrono::milliseconds(interval)) return;
        mEdgeFbLastRun = now;
        memcpy(live4, mLiveIntrinsics, 4 * sizeof(float));
        generation = mDoodleGeneration;
        cv::Matx33d earthFromCam = cv::Matx33d::eye();
        for (int i = 0; i < 9; ++i) earthFromCam.val[i] = relocAttitude[i];
        const cv::Matx33d eE((double)mEdgeFbEarthFromE[0], mEdgeFbEarthFromE[1], mEdgeFbEarthFromE[2],
                             mEdgeFbEarthFromE[3], mEdgeFbEarthFromE[4], mEdgeFbEarthFromE[5],
                             mEdgeFbEarthFromE[6], mEdgeFbEarthFromE[7], mEdgeFbEarthFromE[8]);
        const cv::Matx33d Rg = earthFromCam.t() * eE;                      // cam <- E
        const cv::Vec3d ctr(mEdgeFbCentre[0], mEdgeFbCentre[1], mEdgeFbCentre[2]);
        const cv::Vec3d tg = -(Rg * ctr);
        glm::mat4 P(1.0f);                                                  // column-major
        for (int r = 0; r < 3; ++r) { for (int k = 0; k < 3; ++k) P[k][r] = (float)Rg(r, k); P[3][r] = (float)tg[r]; }
        memcpy(priorPose, glm::value_ptr(P), 16 * sizeof(float));
        corners = mEdgeFbCorners;
    }
    double K[4];
    if (!relocCameraIntrinsics(live4, nullptr, frame.cols, frame.rows, K)) return;
    cv::Mat gray;
    cv::cvtColor(frame, gray, cv::COLOR_RGB2GRAY);
    normalizeForFeatures(gray);
    int used = 0; double rms = 0.0;
    if (!refinePriorFromOutline(gray, K, corners, priorPose, used, rms) || used < kEdgeFixMinCorners) return;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (generation != mDoodleGeneration || !mHasEdgeFallback) return;
        memcpy(mEdgeFixPose, priorPose, 16 * sizeof(float));
        memcpy(mEdgeFixView, relocView, 16 * sizeof(float));
        mEdgeFixVotes = used * kEdgeFixCornerWeight;
        mEdgeFixSeq.fetch_add(1, std::memory_order_relaxed);
    }
    __android_log_print(ANDROID_LOG_INFO, "MobileGS", "edge fallback fix: %d corners, rms %.3f m", used, rms);
}

/**
 * One relocalization attempt over one frame: snapshot the doodle, detect, match, solve, publish.
 *
 * EVALUATION.md 3.1 — split out of relocThreadFunc so an eval run can call it INLINE instead of
 * handing the frame to a background worker. Thread interleaving is one of the three named sources of
 * replay non-determinism: the worker's sleep is `locked ? 200 : 60` ms, so which frames it happens to
 * receive depends on scheduling, and two replays of the same recording sample the recording
 * differently. That turns a parameter A/B into a comparison of two different frame subsets, which is
 * the single most common way a tuning exercise produces confident nonsense.
 *
 * The extraction is deliberately mechanical — the body is unchanged except that the three
 * loop-level `continue`s became `return`s, since each meant "this attempt is over" and never
 * "skip to the next frame". Any other edit here would have been a relocalizer change smuggled in
 * behind an eval affordance.
 *
 * @param relocView the VIO view matrix snapshotted alongside the frame, for the rectifying warp.
 */
namespace {
// ARDIAG perf: how much of the wall clock the relocalization thread spends working, logged once a minute.
// Diagnostic only; touches no MobileGS member, so it needs no engine lock.
struct RelocPerf {
    std::atomic<long long> passUs{0};     // whole runRelocPass
    std::atomic<long long> matchUs{0};    // the progress matching inside it (tryUpdateDoodle + updatePaintGrid)
    std::atomic<int> passes{0};
    std::atomic<long long> windowStartMs{0};
    // The last pass's progress-matching verdict (MobileGS::CorrobGate ordinal, RelocDiagnostics.kt), how many
    // design features it predicted in view and matched, and why the last relocalization was or was not accepted
    // (MobileGS::RelocReject ordinal). Answers "why is there no painting progress".
    std::atomic<int> gate{-1}, predicted{0}, matched{0}, reject{-1};
};
RelocPerf gRelocPerf;

long long steadyMs() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

void relocPerfMaybeLog(bool locked, int backoffMs) {
    const long long now = steadyMs();
    long long start = gRelocPerf.windowStartMs.load(std::memory_order_relaxed);
    if (start == 0) { gRelocPerf.windowStartMs.store(now, std::memory_order_relaxed); return; }
    if (now - start < 60000) return;
    if (!gRelocPerf.windowStartMs.compare_exchange_strong(start, now)) return;
    const int n = gRelocPerf.passes.exchange(0);
    const long long passUs = gRelocPerf.passUs.exchange(0);
    const long long matchUs = gRelocPerf.matchUs.exchange(0);
    const double elapsedMs = (double)(now - start);
    // Tagged with the package name (not "MobileGS") so a logcat capture filtered on "graffitixr" includes it.
    __android_log_print(ANDROID_LOG_INFO, "graffitixr.MobileGS", "ARDIAG perf reloc: passes=%d avgPassMs=%.1f avgMatchMs=%.1f busy=%.0f%% locked=%d backoffMs=%d "
         "corrobGate=%d predicted=%d matched=%d relocReject=%d",
         n, n ? passUs / 1000.0 / n : 0.0, n ? matchUs / 1000.0 / n : 0.0,
         elapsedMs > 0 ? 100.0 * (passUs / 1000.0) / elapsedMs : 0.0, locked ? 1 : 0, backoffMs,
         gRelocPerf.gate.load(), gRelocPerf.predicted.load(), gRelocPerf.matched.load(), gRelocPerf.reject.load());
}
}  // namespace

bool MobileGS::poseAgreesWithCorrespondences(const float* camFromFp, const double K4[4],
                                              const std::vector<cv::Point3f>& objPts,
                                              const std::vector<cv::Point2f>& imgPts,
                                              double tolPx, int minAgree, double minFraction) {
    if (!camFromFp || objPts.size() != imgPts.size() || objPts.empty()) return false;
    const glm::mat4 P = glm::make_mat4(camFromFp);
    int inFront = 0, agree = 0;
    for (size_t i = 0; i < objPts.size(); ++i) {
        const glm::vec4 pc = P * glm::vec4(objPts[i].x, objPts[i].y, objPts[i].z, 1.0f);
        if (!(pc.z > 0.05f)) continue;
        ++inFront;
        const double u = K4[0] * pc.x / pc.z + K4[2];
        const double v = K4[1] * pc.y / pc.z + K4[3];
        if (std::hypot(u - imgPts[i].x, v - imgPts[i].y) <= tolPx) ++agree;
    }
    return inFront > 0 && agree >= minAgree && (double)agree >= minFraction * (double)inFront;
}

bool MobileGS::positionFromRays(const std::vector<cv::Vec3d>& pts, const std::vector<cv::Vec3d>& dirs,
                                cv::Vec3d& centre, double& rmsM) {
    const size_t n = pts.size();
    if (n < 2 || dirs.size() != n) return false;
    cv::Matx33d A = cv::Matx33d::zeros();
    cv::Vec3d b(0, 0, 0);
    for (size_t i = 0; i < n; ++i) {
        const cv::Vec3d& d = dirs[i];
        const double len = std::sqrt(d.dot(d));
        if (!std::isfinite(len) || std::abs(len - 1.0) > 1e-3) return false;
        for (int k = 0; k < 3; ++k) if (!std::isfinite(pts[i][k])) return false;
        const cv::Matx33d M = cv::Matx33d::eye() - cv::Matx33d(d[0]*d[0], d[0]*d[1], d[0]*d[2],
                                                               d[1]*d[0], d[1]*d[1], d[1]*d[2],
                                                               d[2]*d[0], d[2]*d[1], d[2]*d[2]);
        A += M;
        b += M * pts[i];
    }
    // Near-parallel rays leave the position along them undetermined: the smallest eigenvalue of A
    // is then ~0. Each ray contributes at most 1 to every direction across it.
    cv::Mat w, u, vt;
    cv::SVD::compute(cv::Mat(A), w, u, vt);
    if (!(w.at<double>(2) > 0.05)) return false;
    cv::Matx33d Ainv;
    cv::invert(A, Ainv, cv::DECOMP_SVD);
    centre = Ainv * b;
    double ss = 0.0;
    for (size_t i = 0; i < n; ++i) {
        const cv::Vec3d r = pts[i] - centre;
        const double along = r.dot(dirs[i]);
        if (!(along > 0.05)) return false;                 // the point is at or behind the camera
        const cv::Vec3d perp = r - along * dirs[i];
        ss += perp.dot(perp);
    }
    rmsM = std::sqrt(ss / (double)n);
    return std::isfinite(rmsM);
}

bool MobileGS::snapToCorner(const cv::Mat& gray, const cv::Point2f& predicted, float radiusPx,
                            cv::Point2f& found) {
    if (gray.empty() || gray.type() != CV_8UC1 || !(radiusPx >= 4.0f)) return false;
    const cv::Rect roi = cv::Rect((int)std::floor(predicted.x - radiusPx), (int)std::floor(predicted.y - radiusPx),
                                  (int)std::ceil(2 * radiusPx), (int)std::ceil(2 * radiusPx)) &
                         cv::Rect(0, 0, gray.cols, gray.rows);
    if (roi.width < 8 || roi.height < 8) return false;
    std::vector<cv::Point2f> cs;
    cv::goodFeaturesToTrack(gray(roi), cs, 12, 0.05, 4.0, cv::noArray(), 5);
    float best = std::numeric_limits<float>::max();
    bool any = false;
    for (const cv::Point2f& p : cs) {
        const cv::Point2f g(p.x + (float)roi.x, p.y + (float)roi.y);
        const float d = std::hypot(g.x - predicted.x, g.y - predicted.y);
        if (d <= radiusPx && d < best) { best = d; found = g; any = true; }
    }
    if (!any) return false;
    std::vector<cv::Point2f> refine{found};
    const cv::Rect whole(0, 0, gray.cols, gray.rows);
    if (whole.contains(cv::Point((int)found.x - 6, (int)found.y - 6)) &&
        whole.contains(cv::Point((int)found.x + 6, (int)found.y + 6))) {
        cv::cornerSubPix(gray, refine, cv::Size(5, 5), cv::Size(-1, -1),
                         cv::TermCriteria(cv::TermCriteria::EPS | cv::TermCriteria::COUNT, 20, 0.03));
        if (std::hypot(refine[0].x - found.x, refine[0].y - found.y) < 3.0f) found = refine[0];
    }
    return true;
}

bool MobileGS::refinePriorFromOutline(const cv::Mat& gray, const double K4[4],
                                      const std::vector<cv::Point3f>& cornersFp, float* camFromFp,
                                      int& used, double& rmsM) {
    used = 0;
    if (!camFromFp || cornersFp.size() < 3 || gray.empty() || !(K4[0] > 0) || !(K4[1] > 0)) return false;
    const glm::mat4 P = glm::make_mat4(camFromFp);
    cv::Matx33d R;
    for (int r = 0; r < 3; ++r) for (int k = 0; k < 3; ++k) R(r, k) = P[k][r];
    const cv::Vec3d t(P[3][0], P[3][1], P[3][2]);
    const cv::Matx33d Rt = R.t();
    const cv::Vec3d priorCentre = -(Rt * t);
    const float diag = std::sqrt((float)(gray.cols * gray.cols + gray.rows * gray.rows));
    const float radius = 0.10f * diag;                       // ~5 deg of attitude error at a phone's field of view

    std::vector<cv::Vec3d> pts, dirs;
    std::vector<cv::Point3f> objPts; std::vector<cv::Point2f> imgPts;
    for (const cv::Point3f& c : cornersFp) {
        const cv::Vec3d pc = R * cv::Vec3d(c.x, c.y, c.z) + t;
        if (!(pc[2] > 0.1)) continue;
        const cv::Point2f pred((float)(K4[0] * pc[0] / pc[2] + K4[2]), (float)(K4[1] * pc[1] / pc[2] + K4[3]));
        if (pred.x < -radius || pred.y < -radius || pred.x > gray.cols + radius || pred.y > gray.rows + radius) continue;
        cv::Point2f px;
        if (!snapToCorner(gray, pred, radius, px)) continue;
        cv::Vec3d ray(((double)px.x - K4[2]) / K4[0], ((double)px.y - K4[3]) / K4[1], 1.0);
        ray /= std::sqrt(ray.dot(ray));
        dirs.push_back(Rt * ray);                            // doodle-frame direction from the camera
        pts.emplace_back(c.x, c.y, c.z);
        objPts.push_back(c); imgPts.push_back(px);
    }
    used = (int)pts.size();
    if (used < 2) return false;
    cv::Vec3d centre;
    if (!positionFromRays(pts, dirs, centre, rmsM) || rmsM > kOutlineFixMaxRmsM) return false;
    const cv::Vec3d shift = centre - priorCentre;
    if (std::sqrt(shift.dot(shift)) > kOutlineFixMaxShiftM) return false;
    // Cross-check: with every corner of a quad (or more) in frame, an independent PnP must put the
    // camera where the rays did. Two agreeing methods are evidence; one is a guess.
    if (used >= 4 && used == (int)cornersFp.size()) {
        const cv::Mat K(cv::Matx33d(K4[0], 0, K4[2], 0, K4[1], K4[3], 0, 0, 1));
        cv::Mat rvec;
        cv::Rodrigues(cv::Mat(R), rvec);
        cv::Mat tvec = cv::Mat(-(R * centre));
        if (!cv::solvePnP(objPts, imgPts, K, cv::noArray(), rvec, tvec, true, cv::SOLVEPNP_ITERATIVE)) return false;
        cv::Mat Rm; cv::Rodrigues(rvec, Rm);
        const cv::Vec3d tp(tvec.at<double>(0), tvec.at<double>(1), tvec.at<double>(2));
        const cv::Vec3d pnpCentre = -(cv::Matx33d(Rm).t() * tp);
        const cv::Vec3d dd = pnpCentre - centre;
        if (std::sqrt(dd.dot(dd)) > kOutlineFixPnpAgreeM) return false;
    }
    const cv::Vec3d tn = -(R * centre);
    for (int r = 0; r < 3; ++r) camFromFp[12 + r] = (float)tn[r];
    return true;
}

bool MobileGS::wallFrontNormal(const std::vector<cv::Point3f>& doodlePts,
                               const std::vector<cv::Point3f>& corners,
                               cv::Vec3d& origin, cv::Vec3d& front) {
    if (corners.size() < 3 || doodlePts.empty()) return false;
    cv::Vec3d c(0, 0, 0);
    for (const cv::Point3f& p : corners) c += cv::Vec3d(p.x, p.y, p.z);
    c *= 1.0 / (double)corners.size();
    cv::Vec3d n(0, 0, 0);                                   // Newell's method, as setSurfaceOutline
    for (size_t i = 0; i < corners.size(); ++i) {
        const cv::Point3f& a = corners[i];
        const cv::Point3f& b = corners[(i + 1) % corners.size()];
        n[0] += (double)(a.y - b.y) * (a.z + b.z);
        n[1] += (double)(a.z - b.z) * (a.x + b.x);
        n[2] += (double)(a.x - b.x) * (a.y + b.y);
    }
    const double len = std::sqrt(n.dot(n));
    if (!(len > 1e-6)) return false;
    n *= 1.0 / len;
    std::vector<double> off; off.reserve(doodlePts.size());
    for (const cv::Point3f& p : doodlePts) off.push_back(std::fabs(n.dot(cv::Vec3d(p.x, p.y, p.z) - c)));
    std::nth_element(off.begin(), off.begin() + off.size() / 2, off.end());
    if (!(off[off.size() / 2] <= kWallPlaneAgreeM)) return false;
    const double captureSide = n.dot(-c);                   // the capture camera is the origin
    if (!(std::fabs(captureSide) >= kWallMinCaptureStandoffM)) return false;
    origin = c;
    front = captureSide > 0 ? n : cv::Vec3d(-n);
    return true;
}

MobileGS::WallVerdict MobileGS::wallPoseVerdict(const cv::Matx33d& R, const cv::Vec3d& t,
                                                const std::vector<cv::Point3f>& corners,
                                                const cv::Vec3d& origin, const cv::Vec3d& front,
                                                const double K4[4]) {
    const cv::Vec3d centre = -(R.t() * t);
    if (front.dot(centre - origin) < -kWallBehindM) return kWallBehind;
    std::vector<cv::Point2d> px; px.reserve(corners.size());
    for (const cv::Point3f& p : corners) {
        const cv::Vec3d pc = R * cv::Vec3d(p.x, p.y, p.z) + t;
        // Part of the wall beside or behind the camera: a close-up, which has no size to judge.
        if (!(pc[2] > 0.1)) return kWallOk;
        px.emplace_back(K4[0] * pc[0] / pc[2] + K4[2], K4[1] * pc[1] / pc[2] + K4[3]);
    }
    if (px.size() < 3) return kWallOk;
    double twice = 0.0;
    for (size_t i = 0; i < px.size(); ++i) {
        const cv::Point2d& a = px[i];
        const cv::Point2d& b = px[(i + 1) % px.size()];
        twice += a.x * b.y - b.x * a.y;
    }
    return std::fabs(twice) * 0.5 < kWallMinAreaPx2 ? kWallSliver : kWallOk;
}

bool MobileGS::seededScalePass(double k, const cv::Point2f& centre, int frameW, int frameH,
                               bool superPoint, RelocScalePass& out) {
    if (!std::isfinite(k) || !(k > 0.0) || frameW <= 0 || frameH <= 0 ||
        !std::isfinite(centre.x) || !std::isfinite(centre.y)) return false;
    k = std::min(4.0, std::max(0.25, k));
    const double longest = (double)std::max(frameW, frameH);
    const double cap = (double)SuperPointDetector::kMaxInputSide;
    const double plain = superPoint ? std::min(1.0, cap / longest) : 1.0;
    for (const double have : {0.5 * plain, plain, 2.0 * plain})
        if (k < have * 1.25 && k > have / 1.25) return false;
    const double maxOut = superPoint ? cap : 2.0 * longest;
    const double frac = std::min(1.0, maxOut / (k * longest));
    const int cw = std::max(8, std::min(frameW, (int)std::lround(frameW * frac)));
    const int ch = std::max(8, std::min(frameH, (int)std::lround(frameH * frac)));
    const int x = std::max(0, std::min(frameW - cw, (int)std::lround(centre.x - cw * 0.5)));
    const int y = std::max(0, std::min(frameH - ch, (int)std::lround(centre.y - ch * 0.5)));
    out = {cv::Rect(x, y, cw, ch), k};
    return true;
}

float MobileGS::outlineStandoffM() const {
    const float m = mOutlineStandoffM.load(std::memory_order_relaxed);
    if (!(m > 0.0f) || steadyMs() - mOutlineStandoffAtMs.load(std::memory_order_relaxed) > kOutlineStandoffMaxAgeMs)
        return -1.0f;
    return m;
}

void MobileGS::runRelocPass(const cv::Mat& frame, const float* relocView, const float* relocAttitude,
                            const float* posePrior) {
    cv::Mat wallDescs;
    std::vector<cv::Point3f> wallKps3d;
    // Phase 2: parallel to wallKps3d, or empty for a legacy doodle (= all backbone).
    std::vector<uint8_t> wallRegions;
    float fpIntrinsics[4];
    float liveIntrinsics[4] = {0,0,0,0};
    bool hasFpView = false;
    // Phase 2b snapshot: the persistent feature map + the last reloc pose, used (when the flag is on)
    // as the frustum-gate prior. The map is co-registered to the doodle anchor, so its points
    // share wallKps3d's frame and the prior pose (camera_from_fpWorld) projects them directly.
    cv::Mat mapDescs;
    std::vector<cv::Point3f> mapKps3d;
    float mapPriorPose[16];
    long mapPriorSeq = 0;
    bool priorFresh = false;
    bool sensorPrior = false;   // mapPriorPose is a sensor guess, not a measured pose
    bool priorTrusted = false;  // the standing pose came from a lock that may teach (growTrusted)
    std::vector<cv::Point3f> outlineCorners;   // the surface outline in the doodle frame (empty = none)
    bool grewFromLock = false;  // growMapFromReloc already ran for this frame (a lock)
    std::vector<float> mapConf;
    std::vector<int> mapObs;
    std::vector<uint8_t> wallCovered;   // 1 = a mark under the design whose cell is painted over
    cv::Mat paintDescs; std::vector<cv::Point3f> paintPts;
    cv::Mat wallPatch;
    // The sensor turn's inputs: the wall's normal (East-North-Up) and this frame's attitude.
    bool hasWallNormal = false;
    cv::Vec3d wallNormal;
    uint64_t solveDoodleGeneration = 0;
    bool publishedThisPass = false;   // for updateImageTarget: the latched pose is of THIS frame
    // Up in the doodle frame, for the two-point gravity solver; left zero (skipped) when unknown.
    cv::Vec3d upDoodle(0.0, 0.0, 0.0);
    bool hasUpDoodle = false;
    const bool hasAttitude = relocAttitude != nullptr;
    cv::Matx33d earthFromCam = cv::Matx33d::eye();
    if (hasAttitude) for (int i = 0; i < 9; ++i) earthFromCam.val[i] = relocAttitude[i];
    {
        std::lock_guard<std::mutex> lock(mMutex);
        wallDescs = mWallDescriptors.clone();
        wallPatch = mWallPatch.clone();
        wallKps3d = mWallKeypoints3D;
        wallRegions = mWallRegions;
        memcpy(fpIntrinsics, mDoodleIntrinsics, 4 * sizeof(float));
        hasFpView = mHasDoodleView && !mDoodleViewStale;
        // Gravity in the doodle frame: the capture attitude when the doodle frame is the capture
        // camera (a stale view still says where down was IN THAT CAMERA), else the earth-frame record.
        if (mHasDoodleView && doodleFrameIsCaptureCamera(wallKps3d)) {
            upDoodle = mCaptureUp;
            hasUpDoodle = true;
        } else if (mHasSensorPrior) {
            upDoodle = gravitypnp::upFromEarthRotation(mEarthFromDoodle);
            hasUpDoodle = true;
        }
        memcpy(liveIntrinsics, mLiveIntrinsics, 4 * sizeof(float));
        hasWallNormal = mHasWallNormalEnu;
        wallNormal = cv::Vec3d(mWallNormalEnu[0], mWallNormalEnu[1], mWallNormalEnu[2]);
        mapDescs = mMapDescriptors.clone();
        mapKps3d = mMapPoints3D;
        memcpy(mapPriorPose, mPnpCamFromFpWorld, 16 * sizeof(float));
        priorTrusted = mPnpTrusted;
        mapPriorSeq = mPnpResultSeq.load(std::memory_order_relaxed);
        // A prior is only a prior while it still describes where the camera is: published recently,
        // with tracking in between. Out of a pocket the last pose is from before the loss.
        priorFresh = mapPriorSeq > 0 && mHasTrackingPose.load(std::memory_order_relaxed) &&
            (std::chrono::steady_clock::now() - mPnpPublishTime) < std::chrono::milliseconds(kRelocPriorMaxAgeMs);
        // Out of a pocket the standing pose is stale, but the sensors still say which way the camera
        // faces. Rotation from the attitude and the last lock's earth <- doodle, position from where
        // that lock stood: a guess good enough to ask "which map points are roughly in view".
        if (!priorFresh && hasAttitude && mHasSensorPrior) {
            const cv::Matx33d eD((double)mEarthFromDoodle[0], mEarthFromDoodle[1], mEarthFromDoodle[2],
                                 mEarthFromDoodle[3], mEarthFromDoodle[4], mEarthFromDoodle[5],
                                 mEarthFromDoodle[6], mEarthFromDoodle[7], mEarthFromDoodle[8]);
            const cv::Matx33d Rg = earthFromCam.t() * eD;                  // cam <- doodle
            const cv::Vec3d ctr(mLockCamCentre[0], mLockCamCentre[1], mLockCamCentre[2]);
            const cv::Vec3d tg = -(Rg * ctr);
            glm::mat4 P(1.0f);                                              // column-major
            for (int r = 0; r < 3; ++r) { for (int k = 0; k < 3; ++k) P[k][r] = (float)Rg(r, k); P[3][r] = (float)tg[r]; }
            memcpy(mapPriorPose, glm::value_ptr(P), 16 * sizeof(float));
            sensorPrior = true;
        }
        for (const cv::Point2f& q : mOutline2D) {
            const glm::vec3 w = mOutlineO + mOutlineU * q.x + mOutlineV * q.y;
            outlineCorners.emplace_back(w.x, w.y, w.z);
        }
        mapConf = mMapConfidence;
        mapObs = mMapObs;
        // Marks under the design (INSIDE / BAND) stay in the global solve until the paint grid has
        // their cell painted: before that they are still the doodles the artist drew, and dropping
        // them on classification alone threw away the marks inside the work area before any paint.
        if (mWallRegions.size() == mWallKeypoints3D.size() && mHasDesignPlacement &&
            mDesignHalfW > 0.0f && mDesignHalfH > 0.0f && mGrid.cols > 0 && mGrid.rows > 0 &&
            mGrid.painted.size() == (size_t)mGrid.cols * mGrid.rows) {
            const glm::mat4 designFromFp = glm::inverse(glm::make_mat4(mDesignFpFromDesign));
            wallCovered.assign(mWallKeypoints3D.size(), 0);
            const long seqNow = mPnpResultSeq.load(std::memory_order_relaxed);
            const bool seenKnown = mWallLastSeen.size() == mWallKeypoints3D.size();
            for (size_t i = 0; i < mWallKeypoints3D.size(); ++i) {
                if (mWallRegions[i] == kRegionOutside) continue;
                // A feature the locks still see is still on the wall -- a Doodle captured over paint
                // is made of paint. Only a mark the locks have stopped seeing is painted OVER.
                if (seenKnown && seqNow - mWallLastSeen[i] <= kCoveredStaleLocks) continue;
                const cv::Point3f& P = mWallKeypoints3D[i];
                const glm::vec4 X = designFromFp * glm::vec4(P.x, P.y, P.z, 1.0f);
                const int c = (int)std::floor((X.x / mDesignHalfW + 1.0f) * 0.5f * mGrid.cols);
                const int r = (int)std::floor((1.0f - X.y / mDesignHalfH) * 0.5f * mGrid.rows);
                if (c < 0 || r < 0 || c >= mGrid.cols || r >= mGrid.rows) continue;
                if (mGrid.painted[(size_t)r * mGrid.cols + c]) wallCovered[i] = 1;
            }
        }
        paintDescs = mPaintDescriptors.clone();
        paintPts = mPaintPoints3D;
        // Which doodle every snapshot above belongs to. Checked again under the same mutex
        // before this pass publishes: a doodle replaced or cleared while the (hundreds of ms)
        // solve ran must not have its result latched as if it described the NEW wall.
        solveDoodleGeneration = mDoodleGeneration;
    }

    // 2.11: reset the backbone counters BEFORE the early-outs below, so an attempt that never
    // reaches the doodle publishes "not measured" instead of the previous attempt's numbers.
    mLastRelocBackboneFeatures.store(-1, std::memory_order_relaxed);
    mLastRelocBackboneMatches.store(-1, std::memory_order_relaxed);
    mLastRelocBackboneInliers.store(-1, std::memory_order_relaxed);
    // Sphere map Phase 4: reset the map-contribution counters so an attempt whose map path does not
    // run publishes "not measured" (-1) rather than the previous attempt's numbers.
    mLastRelocMapVisible.store(-1, std::memory_order_relaxed);
    mLastRelocMapCorr.store(-1, std::memory_order_relaxed);
    mLastRelocSensorPrior.store(sensorPrior ? 1 : (priorFresh ? 0 : -1), std::memory_order_relaxed);
    // Same rule for the reprojection residual (IMPLEMENTATION.md 4.3): it is only meaningful
    // for the attempt that produced it, and the search radius reads it as a drift measurement.
    // Leaving a previous lock's value in place would widen or narrow the corroboration search
    // on the strength of a pose that is no longer the one being predicted from.
    mLastRelocReprojPx.store(-1.0f, std::memory_order_relaxed);
    mLastRelocPixelScore.store(kPixelUnmeasured, std::memory_order_relaxed);
    // 3.2, same rule: the spread describes ONE attempt's inlier set. A stale value would let a
    // previous frame's well-spread lock authorise a promotion from this frame's clustered one,
    // which is the permanent-mutation version of the mistake the counters above guard against.
    mLastRelocInlierSpread.store(kPromotionNotMeasured, std::memory_order_relaxed);
    // ...and the same rule again for the corroboration counters (IMPLEMENTATION.md 4.6). These
    // are written only on a GATED attempt, so without a reset here one gated attempt's numbers
    // stayed live across every subsequent tick that fell back to the global search — a red
    // FEW_INLIERS row on the overlay sitting next to a healthy "Corrob 30/40", and, worse, the
    // same measurement copied into every eval CSV row until the next gated attempt, which turns
    // any rate E6 computes from these columns into a count of ticks rather than of attempts.
    // Reset alongside the backbone trio because they are the same kind of number and the
    // convention has to be one convention.
    mCorrobPredicted.store(-1, std::memory_order_relaxed);
    mCorrobMatched.store(-1, std::memory_order_relaxed);
    mCorrobLoneSkips.store(-1, std::memory_order_relaxed);
    mCorrobSearchRadiusPx.store(-1.0f, std::memory_order_relaxed);
    // Same rule again for the five diagnostics below (detected/obliquity/rectified-corr/matches/
    // inliers): they used to only be reset further down, past these early-outs, so a rejected
    // attempt (e.g. kRelocNoDoodle) would publish a previous successful attempt's stale
    // numbers next to its own fresh reject code. Reset to each field's declared "not measured"
    // default (see mLastRelocMatches/mLastRelocInliers/mLastRelocDetected/mLastRelocObliquityDeg/
    // mLastRelocRectifiedCorr initializers in MobileGS.h) before any early-out can return.
    mLastRelocDetected.store(0, std::memory_order_relaxed);
    mLastRelocObliquityDeg.store(-1, std::memory_order_relaxed);
    mLastRelocRectifiedCorr.store(0, std::memory_order_relaxed);
    mLastRelocTurnDeg.store(-1, std::memory_order_relaxed);
    mLastRelocTurnCorr.store(0, std::memory_order_relaxed);
    mLastRelocMatches.store(0, std::memory_order_relaxed);
    mLastDistortionMatchability.store(-1.0f, std::memory_order_relaxed);
    mLastDistortionCoverage.store(-1.0f, std::memory_order_relaxed);
    mLastRelocInliers.store(0, std::memory_order_relaxed);
    // ...and the two downstream outcome codes. They are written by tryUpdateDoodle, which the
    // early-outs below never reach, so without this a doodle-cleared or reloc-disabled tick
    // kept publishing the PREVIOUS attempt's gate/grow verdict (e.g. "gated" / "promoted" beside a
    // fresh kRelocNoDoodle). "Not run" is each enum's own name for exactly this state.
    mCorrobGate.store(kCorrobNotRun, std::memory_order_relaxed);
    mGrowOutcome.store(kGrowNotRun, std::memory_order_relaxed);

    if (!mRelocEnabled) {
        mLastRelocReject.store(kRelocDisabled, std::memory_order_relaxed);
        return;
    }
    // A doodle AND saved edges: measure the edges too, into their own slot (see runEdgeFallbackPass). Nothing
    // below reads it; with no setEdgeFallback call this returns at its first check and changes nothing.
    if (!wallDescs.empty() && !wallKps3d.empty()) runEdgeFallbackPass(frame, relocView, relocAttitude);
    if (wallDescs.empty() || wallKps3d.empty()) {
        // No doodle, or one carrying descriptors but no 3D points (the depth-path result when
        // the depth API is off). Either way PnP has nothing to solve against, so the whole thread
        // idles here — silently, before this reject code existed.
        //
        // Unless the project's tracking target is its surface edges: the outline plus the earth-frame
        // record (or the renderer's live frame) stand in for the doodle. Only ever reached with an
        // outline loaded AND one of those two inputs, which nothing sets while a doodle is loaded.
        if (wallDescs.empty() && wallKps3d.empty() && runEdgesOnlyPass(frame, relocView, relocAttitude)) return;
        mLastRelocReject.store(kRelocNoDoodle, std::memory_order_relaxed);
        return;
    }

    // IMPLEMENTATION.md 2.7 — honour the partition only when it indexes THIS point set. A
    // regions array of the wrong length is treated as absent (all backbone) rather than
    // subscripted, so a legacy or mismatched doodle relocalizes exactly as on main.
    // Hoisted out of buildCorr so the filter below and the count published here cannot drift
    // apart: they must agree about which doodle is partitioned or the diagnostics describe
    // a different point set from the one PnP saw.
    const bool usePartition = wallRegions.size() == wallKps3d.size();
    // Everything below that is about a wall POINT is indexed by its first row.
    const std::vector<int> pointRows = repeatedPointRows(wallKps3d);
    // The partition no longer decides what the global solve sees: a mark under the design stays in
    // it until the paint grid has its cell painted (wallCovered, from the snapshot above). That also
    // removes the old all-or-nothing switch, which flipped on once a dozen OUTSIDE rows existed --
    // and self-grow tags every grown row OUTSIDE, so a few promotions dropped every original inside.
    // 2.11: how many stored points PnP is allowed to draw on. An UNPARTITIONED doodle is
    // 2.7's legacy all-backbone case, so it reports its FULL point count — not zero, and not the
    // -1 sentinel. Zero here is a real measurement meaning F_out is empty (the artwork covers
    // the whole wall), which is the one state reloc cannot recover from; reporting a legacy
    // doodle as zero would raise that alarm on every project saved before Phase 2.
    int backbonePoints = 0;
    for (size_t i = 0; i < wallKps3d.size(); ++i)
        if (pointRow(pointRows, (int)i) == (int)i && (!usePartition || wallRegions[i] == kRegionOutside))
            ++backbonePoints;
    mLastRelocBackboneFeatures.store(backbonePoints, std::memory_order_relaxed);

    if (frame.empty()) return;

    // Optionally enhance the RGB frame under low light before grayscale conversion
    cv::Mat workFrame = frame;
    if (mEnhancer.isLoaded() && mLightLevel.load(std::memory_order_relaxed) < kLowLightThreshold) {
        cv::Mat enhanced;
        if (mEnhancer.enhance(frame, enhanced)) workFrame = enhanced;
    }
    cv::Mat gray;
    cv::cvtColor(workFrame, gray, cv::COLOR_RGB2GRAY);
    cv::Mat grayRaw = gray.clone(); // the learned head was trained on raw gray, not CLAHE
    normalizeForFeatures(gray); // illumination-normalize to match the (also-normalized) doodle

    // The camera of THIS frame. The PnP below solves with it, so every projection into this image
    // through the resulting (or the previous) pose -- the map frustum gate, corroboration, the
    // self-grow back-projection -- has to use it as well. The doodle's capture intrinsics
    // describe the doodle IMAGE only (the rectification homography's K_fp side).
    double liveK[4];
    const bool liveKReal = relocCameraIntrinsics(liveIntrinsics, fpIntrinsics, gray.cols, gray.rows, liveK);

    // The outlined wall as a constraint, only when its plane agrees with the Doodle's own points (see
    // wallFrontNormal). Without that, or without an outline, nothing below changes.
    cv::Vec3d wallOrigin, wallFront;
    const bool wallKnown = wallFrontNormal(wallKps3d, outlineCorners, wallOrigin, wallFront);
    // The scale the wall plane and a corner fix predict (seededScalePass); 0 = none.
    double seedScale = 0.0;
    cv::Point2f seedCentre(0.f, 0.f);

    // Out of a pocket the sensor prior's rotation is trustworthy but its position is only "where the
    // artist last stood". With the outline in view, the corners fix the position by calculation: each
    // is a world ray (attitude gives the rotation), and two or more rays intersect at the camera.
    // Anything that does not check out leaves the prior exactly as it was.
    if (sensorPrior && liveKReal && outlineCorners.size() >= 3) {
        int used = 0; double rms = 0.0;
        if (refinePriorFromOutline(gray, liveK, outlineCorners, mapPriorPose, used, rms)) {
            mLastRelocSensorPrior.store(2, std::memory_order_relaxed);
            __android_log_print(ANDROID_LOG_INFO, "MobileGS", "outline fix: %d corners, rms %.3f m", used, rms);
            if (wallKnown) {
                // Depth from the known plane and the position the corners gave: how far the camera
                // stands from the wall now, against where the Doodle was captured from.
                const glm::mat4 P = glm::make_mat4(mapPriorPose);
                cv::Matx33d R;
                for (int r = 0; r < 3; ++r) for (int k = 0; k < 3; ++k) R(r, k) = P[k][r];
                const cv::Vec3d t(P[3][0], P[3][1], P[3][2]);
                const double standLive = wallFront.dot(-(R.t() * t) - wallOrigin);
                const double standCapture = wallFront.dot(-wallOrigin);
                if (standLive > 0.05 && standCapture > 0.05) {
                    mOutlineStandoffM.store((float)standLive, std::memory_order_relaxed);
                    mOutlineStandoffAtMs.store(steadyMs(), std::memory_order_relaxed);
                    cv::Vec3d marks(0, 0, 0);
                    for (const cv::Point3f& p : wallKps3d) marks += cv::Vec3d(p.x, p.y, p.z);
                    marks *= 1.0 / (double)wallKps3d.size();
                    const cv::Vec3d pc = R * marks + t;
                    if (fpIntrinsics[0] > 0.0f && pc[2] > 0.1) {
                        seedScale = (standLive / standCapture) * ((double)fpIntrinsics[0] / liveK[0]);
                        seedCentre = cv::Point2f((float)(liveK[0] * pc[0] / pc[2] + liveK[2]),
                                                 (float)(liveK[1] * pc[1] / pc[2] + liveK[3]));
                    }
                }
            }
        }
    }

    // SuperPoint usable when loaded and the wall doodle is float-typed (or empty).
    const bool spOk = mSuperPoint.isLoaded() &&
        (wallDescs.empty() || wallDescs.type() == CV_32F);

    // Detect + Lowe-ratio match a gray image against the wall doodle. When Hback is non-empty
    // the matched keypoints are mapped through it (rectified frame -> current image) before being
    // stored, so the returned 2D points are ALWAYS in the current camera image — exactly what the
    // PnP below expects.
    // Every image of the pass is listed first (the frame, its scaled / rectified / turned versions), then
    // warped together, run through the network, and post-processed and matched in one batch.
    // baseKps / baseDescs (the plain frame's) are reused by the map match rather than detected twice.
    std::vector<cv::KeyPoint> baseKps; cv::Mat baseDescs;

    // One correspondence per doodle point across ALL passes (plain, 0.5x, 2x, rectified). The
    // passes see the same marks, so without this a single wall point matched at three scales counted
    // as three inliers, and PoseFusion's COLD_SNAP_MIN_INLIERS / ratio gates passed on a fraction of
    // the independent evidence they assume. First pass wins (the plain pass runs first).
    std::vector<uint8_t> corrSeen(wallKps3d.size(), 0);
    // Same rule for paint marks, and per correspondence: which wall row it came from (-1 for the map,
    // kCorrRowPaint for a paint mark), so a lock can say which rows it actually saw (mWallLastSeen,
    // the grown-row eviction) and how much of it stood on paint (mPnpPaintInliers).
    std::vector<uint8_t> paintSeen(paintPts.size(), 0);
    std::vector<int> corrRow;
    // Which base-frame keypoints the plain pass spent, so the map does not count them a second time.
    std::vector<uint8_t> baseUsed;
    const bool paintUsable = !paintDescs.empty() && (size_t)paintDescs.rows == paintPts.size() &&
        (wallDescs.empty() || (paintDescs.type() == wallDescs.type() && paintDescs.cols == wallDescs.cols));
    // Paint marks have no partition and no frustum gate of their own, so on repetitive mural texture
    // they bring outliers. With a fresh prior pose each one must land near where it is predicted.
    const glm::mat4 priorCamFromFp = glm::make_mat4(mapPriorPose);
    const float paintGatePx = 0.1f * std::sqrt((float)(gray.cols * gray.cols + gray.rows * gray.rows));

    // All detection, then all matching; the correspondences are assembled afterwards in the passes' order.
    // No pass reads another's matches before detecting, so the order of work does not change the result.
    struct PassInput {
        cv::Mat image;
        int warp = -1;                     // index into warps, when the image is still to be made
        std::vector<cv::KeyPoint> kps;
        cv::Mat descs, Hback;
        bool isBase = false;
        int wallJob = -1, paintJob = -1;
        std::function<void(size_t)> added;   // the pass's own count and log, given what it added
        int spImage = -1;                  // its network output, while its post-processing is pending
    };
    std::vector<PassInput> passes;
    std::vector<gpureloc::Warp> warps;
    std::vector<gpureloc::Job> jobs;
    std::vector<int> jobImage;             // per job: the pending image its query comes from, or -1
    auto queueJob = [&](const cv::Mat& query, int fromImage, const cv::Mat& train, int k) {
        gpureloc::Job job;
        job.query = query;
        job.train = train;
        job.k = k;
        jobs.push_back(std::move(job));
        jobImage.push_back(fromImage);
        return (int)jobs.size() - 1;
    };
    auto queuePass = [&](PassInput in, const cv::Mat& Hback, std::function<void(size_t)> added) {
        in.Hback = Hback;
        in.added = std::move(added);
        passes.push_back(std::move(in));
    };
    auto queueWarp = [&](gpureloc::Warp warp, const cv::Mat& Hback, std::function<void(size_t)> added) {
        PassInput in;
        in.warp = (int)warps.size();
        warps.push_back(std::move(warp));
        queuePass(std::move(in), Hback, std::move(added));
    };

    auto buildCorr = [&](const PassInput& in,
                         std::vector<cv::Point2f>& outImg, std::vector<cv::Point3f>& outObj,
                         std::vector<uint8_t>& outFromBackbone) {
        if (in.wallJob < 0) return;
        const std::vector<cv::KeyPoint>& kps = in.kps;
        const cv::Mat& descs = in.descs;
        const cv::Mat& Hback = in.Hback;
        const std::vector<std::vector<cv::DMatch>>& matches = jobs[(size_t)in.wallJob].matches;

        // A live keypoint answers for one stored point at most, across the wall and paint sets.
        std::vector<uint8_t> localUsed;
        if (!in.isBase) localUsed.assign(kps.size(), 0);
        std::vector<uint8_t>& usedQuery = in.isBase ? baseUsed : localUsed;
        for (const auto& match : matches) {
            if (match.size() < 2) continue;
            if (passesPointRatio(match, pointRows, relocLoweRatioFor(descs))) {
                const int row = pointRow(pointRows, match[0].trainIdx);
                // Points under the artwork (PAPER.md §5) are the work surface and decay as it is
                // painted. They are matched like any other until painted over: wallCovered marks
                // the INSIDE / BAND rows whose cell is painted and which the locks no longer see.
                if (!wallCovered.empty() && wallCovered[row]) continue;
                if (corrSeen[row]) continue;
                corrSeen[row] = 1;
                usedQuery[(size_t)match[0].queryIdx] = 1;
                corrRow.push_back(row);
                cv::Point2f p = kps[match[0].queryIdx].pt;
                if (!Hback.empty()) {
                    std::vector<cv::Point2f> in{p}, outp;
                    cv::perspectiveTransform(in, outp, Hback);
                    p = outp[0];
                }
                outImg.push_back(p);
                outObj.push_back(wallKps3d[row]);
                // Backbone (F_out) is the OUTSIDE rows under a usable partition, and without one
                // the whole doodle (2.7's zero-length rule). Recorded per correspondence rather
                // than counted, because the inlier attribution below indexes back through this.
                outFromBackbone.push_back(
                    (!usePartition || wallRegions[row] == kRegionOutside) ? 1 : 0);
            }
        }
        // Painted design features, in this pass too: SuperPoint is not scale-invariant, and the
        // scaled, rectified and turned passes are what reach paint seen from another distance or
        // angle. Never from a keypoint the wall already took.
        if (in.paintJob < 0) return;
        for (const auto& m : jobs[(size_t)in.paintJob].matches) {
            if (m.size() < 2 || !(m[0].distance < relocLoweRatioFor(descs) * m[1].distance)) continue;
            if (usedQuery[(size_t)m[0].queryIdx] || paintSeen[(size_t)m[0].trainIdx]) continue;
            cv::Point2f p = kps[m[0].queryIdx].pt;
            if (!Hback.empty()) {
                std::vector<cv::Point2f> in{p}, outp;
                cv::perspectiveTransform(in, outp, Hback);
                p = outp[0];
            }
            const cv::Point3f& P = paintPts[(size_t)m[0].trainIdx];
            if (priorFresh) {
                const glm::vec4 pc = priorCamFromFp * glm::vec4(P.x, P.y, P.z, 1.0f);
                if (!(pc.z > 1e-3f)) continue;
                const float u = (float)(liveK[0] * pc.x / pc.z + liveK[2]);
                const float v = (float)(liveK[1] * pc.y / pc.z + liveK[3]);
                if (std::hypot(u - p.x, v - p.y) > paintGatePx) continue;
            }
            paintSeen[(size_t)m[0].trainIdx] = 1;
            usedQuery[(size_t)m[0].queryIdx] = 1;
            outImg.push_back(p);
            outObj.push_back(P);
            outFromBackbone.push_back(0);
            corrRow.push_back(kCorrRowPaint);
        }
    };

    std::vector<cv::Point2f> imgPts;
    std::vector<cv::Point3f> objPts;
    // 2.11: parallel to imgPts/objPts — 1 where the correspondence came from a backbone point.
    std::vector<uint8_t> corrFromBackbone;
    {
        PassInput base;
        base.image = gray;
        base.isBase = true;
        queuePass(std::move(base), cv::Mat(), nullptr);
    }

    // Multi-scale matching (distance robustness). SuperPoint isn't scale-invariant, and the marks
    // shrink in the frame from far away and grow up close, so also match the frame DOWN- and
    // UP-scaled, mapping the matched points back to full-res with a scale homography (Hback). These
    // passes share the plain pass's camera geometry, so they only add consistent correspondences
    // across distance; PnP RANSAC discards any that don't fit. Covers both ORB and SuperPoint
    // doodles, beyond ORB's own pyramid range.
    //
    // SuperPoint caps its input at kMaxInputSide (longest side), so the scales have to be relative
    // to what the PLAIN pass effectively saw, or they collapse onto it: a full-frame 2x upsample of
    // a 640x480 frame was resized straight back to 640x480 inside detect() -- the plain pass again
    // at 4x the resize cost, adding only duplicate correspondences (deduplicated by corrSeen) -- and
    // on a frame larger than the cap the 0.5x pass collapsed the same way. With SuperPoint each
    // pass therefore targets half / double the plain pass's effective scale, and the magnifying
    // pass looks at a centred window small enough that the magnified crop still fits the cap: the
    // marks are typically centred when the artist aims at them. ORB has no input cap, so its
    // passes are the plain full-frame 0.5x / 2x they always were.
    auto matchScaled = [&](const RelocScalePass& pass, std::function<void(size_t)> added) {
        gpureloc::Warp resize = gpureloc::resizeWarp(pass.roi, pass.scale);
        if (resize.size.width < 8 || resize.size.height < 8) return;
        // scaled pixel -> full-frame pixel: undo the resize, then the crop offset.
        double hdata[] = {1.0 / pass.scale, 0.0, (double)pass.roi.x,
                          0.0, 1.0 / pass.scale, (double)pass.roi.y,
                          0.0, 0.0, 1.0};
        cv::Mat Hback = cv::Mat(3, 3, CV_64F, hdata).clone();
        queueWarp(std::move(resize), Hback, std::move(added));
    };
    for (const RelocScalePass& pass : relocScalePasses(gray.cols, gray.rows, spOk)) matchScaled(pass, nullptr);
    // And at the distance the outline's corners say the camera stands, when the passes above miss it.
    RelocScalePass seeded{cv::Rect(), 1.0};
    if (seededScalePass(seedScale, seedCentre, gray.cols, gray.rows, spOk, seeded)) {
        const double seededScale = seeded.scale;
        matchScaled(seeded, [seededScale](size_t added) {
            __android_log_print(ANDROID_LOG_INFO, "MobileGS", "outline scale seed %.2f added %zu corr",
                                seededScale, added);
        });
    }

    // Plane-guided rectification (perspective robustness for oblique views). The marks lie on a
    // known plane and the active tracking backend gives a pose, so the oblique-vs-frontal distortion
    // is a homography we can pre-cancel: warp the live frame into the doodle's frontal frame, match, and ADD the
    // correspondences mapped back to the current image (RANSAC filters any that don't fit).
    // Published so the diagnostics can show whether this pass is actually running. It was dead in
    // practice for a long time (nothing set mHasDoodleView on the live capture path), so
    // "did rectification fire, and did it help" is worth being able to read off the device rather
    // than infer. -1 = the pass was not eligible at all this attempt. (Already reset to this same
    // "not eligible" state above, before the early-outs; re-stated here right before the eligibility
    // check purely for local readability -- this attempt is known reachable at this point.)
    mLastRelocObliquityDeg.store(-1, std::memory_order_relaxed);
    mLastRelocRectifiedCorr.store(0, std::memory_order_relaxed);
    // Standalone fingerprints deliberately do not set hasFpView: their object points already live in
    // the durable centred page frame, so there is no ARCore capture-camera view to rectify against.
    // The backend-neutral validity flag only says relocView is current; hasFpView separately proves
    // the stored capture-view contract exists and is compatible.
    bool rectifiedRan = false;
    if (hasFpView && mHasTrackingPose.load(std::memory_order_relaxed) && wallKps3d.size() >= 12) {
        cv::Mat Hcur_fp, Hfp_cur; double obliqDeg = 0.0;
        const bool haveH = computeRectifyHomography(relocView, liveK, Hcur_fp, Hfp_cur, obliqDeg);
        if (haveH) mLastRelocObliquityDeg.store((int)(obliqDeg + 0.5), std::memory_order_relaxed);
        if (haveH && obliqDeg > 25.0) {
            rectifiedRan = true;
            queueWarp(gpureloc::perspectiveWarp(Hfp_cur, gray.size()), Hcur_fp, [this, &imgPts, obliqDeg](size_t added) {
                mLastRelocRectifiedCorr.store((int)added, std::memory_order_relaxed);
                if (added > 0)
                    LOGI("Reloc: rectified (obliquity %.0f deg) added %zu corr (total %zu)",
                         obliqDeg, added, imgPts.size());
            });
        }
    }

    // The sensor turn (the lost case). With no tracking pose there is nothing to rectify against,
    // but the phone's sensors still say which way the camera faces, and the wall's normal (learned at
    // an earlier lock, or saved with the project) says which way the wall does. Turning the frame
    // about its own centre to face the wall square-on and upright needs no position at all, and it
    // undoes what neither ORB nor SuperPoint survives: the steep tilt of an artist looking up or
    // sideways at the wall, and (for SuperPoint) the camera's roll. Matched like the rectified pass:
    // features found in the turned frame are mapped back to this image for the one PnP below.
    if (!rectifiedRan && hasAttitude && hasWallNormal && wallKps3d.size() >= 12) {
        cv::Matx33d virtFromCur; double turnDeg = 0.0, obliqDeg = 0.0;
        if (sensorTurnHomography(earthFromCam, wallNormal, liveK, virtFromCur, turnDeg, obliqDeg)) {
            mLastRelocTurnDeg.store((int)(turnDeg + 0.5), std::memory_order_relaxed);
            cv::Mat Hturn(virtFromCur), Hback(virtFromCur.inv());
            queueWarp(gpureloc::perspectiveWarp(Hturn, gray.size()), Hback, [this, &imgPts, turnDeg, obliqDeg](size_t added) {
                mLastRelocTurnCorr.store((int)added, std::memory_order_relaxed);
                if (added > 0)
                    LOGI("Reloc: sensor turn %.0f deg (obliquity %.0f deg) added %zu corr (total %zu)",
                         turnDeg, obliqDeg, added, imgPts.size());
            });
        }
    }

    // --- Persistent feature-map matching (Phase 2b; mMapRelocEnabled, on by default in the app) ---
    // When the overlay is larger than the marks, the marks leave frame; the map carries features
    // across the whole wall so reloc still locks. Hard constraint: NEVER brute-force the whole map —
    // frustum-gate to the subset the last reloc pose says is in view, then match only those and
    // APPEND the correspondences (same doodle object frame, matched in this live image) so PnP
    // solves over both.
    // Requires a prior pose (mapPriorSeq>0, i.e. the doodle has locked at least once) and a
    // matching descriptor type.
    // Only with a FRESH prior (see priorFresh): out of a pocket the last pose is from before the loss,
    // and gating with it matches a small, wrong subset whose ratio test is weak.
    // Without a fresh pose the map is NOT dropped: a sensor guess gates it with a wide margin, and with
    // no guess at all the eligible map is tried whole (capped). The surroundings the artist's marks
    // were grown into are exactly what is left to see when the marks are covered or out of frame.
    std::vector<int> visible;   // the map points gated into this frame
    cv::Mat mapTrain;           // their descriptors
    int mapJob = -1;
    if (mMapRelocEnabled.load(std::memory_order_relaxed) && !mapDescs.empty()
            && mapDescs.type() == wallDescs.type() && mapDescs.cols == wallDescs.cols
            && mapKps3d.size() == (size_t)mapDescs.rows) {
        const bool gateByPose = priorFresh || sensorPrior;
        glm::mat4 camFromFp = glm::make_mat4(mapPriorPose);
        // The gate asks "which map points land in THIS frame", so it projects with this frame's
        // camera -- the same K the prior pose was solved with -- not the doodle capture's.
        const double gfx = liveK[0], gfy = liveK[1], gcx = liveK[2], gcy = liveK[3];
        visible.reserve(mapKps3d.size());
        const bool haveConf = mapConf.size() == mapKps3d.size() && mapObs.size() == mapKps3d.size();
        for (int i = 0; i < (int)mapKps3d.size(); ++i) {
            // A point seen once and never again is as likely clutter as wall: wait for it to be
            // re-observed (or to carry real confidence) before it can steer a solve.
            if (haveConf && mapObs[(size_t)i] < kMapMinObsForReloc && mapConf[(size_t)i] < kMapMinConfForReloc) continue;
            if (!gateByPose) { visible.push_back(i); continue; }
            glm::vec4 pc = camFromFp * glm::vec4(mapKps3d[i].x, mapKps3d[i].y, mapKps3d[i].z, 1.0f);
            if (pc.z <= 0.05f) continue; // behind / too close to the camera
            float u = (float)(gfx * pc.x / pc.z + gcx);
            float v = (float)(gfy * pc.y / pc.z + gcy);
            // A guessed pose is only roughly right: a frame-sized margin all round.
            const float mx = priorFresh ? 0.f : (float)gray.cols, my = priorFresh ? 0.f : (float)gray.rows;
            if (u >= -mx && u < gray.cols + mx && v >= -my && v < gray.rows + my) visible.push_back(i);
        }
        if (!gateByPose && (int)visible.size() > kMapUngatedMax) {
            // Keep the best-vouched points: most-observed, then most confident.
            std::stable_sort(visible.begin(), visible.end(), [&](int a, int b) {
                const int oa = mapObs.size() == mapKps3d.size() ? mapObs[(size_t)a] : 0;
                const int ob = mapObs.size() == mapKps3d.size() ? mapObs[(size_t)b] : 0;
                return oa > ob;
            });
            visible.resize((size_t)kMapUngatedMax);
        }
        mLastRelocMapVisible.store((int)visible.size(), std::memory_order_relaxed);
        if (visible.size() >= 8) {
            // Preallocate the gated descriptor block with the right size+type and copy rows
            // (cv::Mat has no usable reserve() on an empty/typeless matrix). Reuse the base detection.
            cv::Mat gatedDescs((int)visible.size(), mapDescs.cols, mapDescs.type());
            for (size_t i = 0; i < visible.size(); ++i)
                mapDescs.row(visible[i]).copyTo(gatedDescs.row((int)i));
            mapTrain = gatedDescs;
        }
    }

    auto stageMs = [](std::chrono::steady_clock::time_point from) {
        return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - from).count();
    };

    // The derived images, from one upload of the frame. A lone set of resizes is cheaper on the CPU than
    // the trip there and back, so the GPU is used only when there is a perspective warp to carry them.
    if (!warps.empty()) {
        const auto start = std::chrono::steady_clock::now();
        const bool perspective = std::any_of(warps.begin(), warps.end(), [](const gpureloc::Warp& w) {
            return w.kind == gpureloc::kWarpPerspective;
        });
        const bool onGpu = perspective && gpureloc::warpBatch(gray, warps);
        if (!onGpu) for (gpureloc::Warp& w : warps) gpureloc::cpuWarp(gray, w);
        for (PassInput& in : passes) if (in.warp >= 0) in.image = warps[(size_t)in.warp].out;
        __android_log_print(ANDROID_LOG_INFO, "graffitixr.MobileGS", "ARDIAG warp: path=%s images=%zu ms=%.1f",
                            onGpu ? "gpu" : "cpu", warps.size(), stageMs(start));
    }

    // Features: the network now, its post-processing in the batch below. Otherwise ORB, here.
    auto orb = [&](PassInput& in) {
        mFeatureDetector->detectAndCompute(in.image, cv::noArray(), in.kps, in.descs);
    };
    std::vector<gpureloc::SpImage> spImages;
    std::vector<SuperPointDetector::RawOutput> raws;
    const auto inferStart = std::chrono::steady_clock::now();
    for (PassInput& in : passes) {
        SuperPointDetector::RawOutput raw;
        if (!spOk || !mSuperPoint.infer(in.image, raw)) {
            orb(in);
            continue;
        }
        gpureloc::SpImage sp;
        sp.semi = raw.semi;
        sp.desc = raw.desc;
        sp.validW = raw.geo.scaledW;
        sp.validH = raw.geo.scaledH;
        in.spImage = (int)spImages.size();
        spImages.push_back(std::move(sp));
        raws.push_back(std::move(raw));
    }
    __android_log_print(ANDROID_LOG_INFO, "graffitixr.MobileGS", "ARDIAG infer: images=%zu superpoint=%zu ms=%.1f",
                        passes.size(), spImages.size(), stageMs(inferStart));

    for (PassInput& in : passes) {
        const bool pending = in.spImage >= 0;
        const cv::Mat& descs = in.descs;
        const int type = pending ? CV_32F : descs.type();
        const int cols = pending ? gpureloc::kSpDim : descs.cols;
        // Width too: knnMatch throws on a column mismatch, and a doodle from a peer or a saved
        // project can be the right type at the wrong width. And trainIdx indexes wallDescs' ROWS but
        // is used to subscript wallKps3d, so the two must be the same length. Every in-tree producer
        // keeps them aligned; a truncated or hand-edited .gxr does not, and the result would be an
        // out-of-bounds vector read feeding garbage 3D points into solvePnPRansac. The map path
        // (above) already guards this. Refuse rather than relocalize against nonsense.
        if ((pending || !descs.empty()) && !wallDescs.empty() && type == wallDescs.type() &&
            cols == wallDescs.cols && wallKps3d.size() == (size_t)wallDescs.rows) {
            in.wallJob = queueJob(descs, in.spImage, wallDescs, pointRows.empty() ? 2 : kRepeatedPointNeighbours);
            if (paintUsable && type == paintDescs.type() && cols == paintDescs.cols)
                in.paintJob = queueJob(descs, in.spImage, paintDescs, 2);
        }
    }
    if (!mapTrain.empty()) {
        const PassInput& base = passes.front();
        const bool pending = base.spImage >= 0;
        if ((pending || !base.descs.empty()) && (pending ? CV_32F : base.descs.type()) == mapTrain.type() &&
            (pending ? gpureloc::kSpDim : base.descs.cols) == mapTrain.cols)
            mapJob = queueJob(base.descs, base.spImage, mapTrain, 2);
    }

    // One batch: post-processing and every match; the CPU takes what the GPU cannot.
    {
        const auto batchStart = std::chrono::steady_clock::now();
        const bool chained = !spImages.empty() &&
            gpureloc::postAndMatch(spImages, jobs, jobImage, SuperPointDetector::kDefaultScoreThresh, 500);
        for (PassInput& in : passes) {
            if (in.spImage < 0) continue;
            const size_t i = (size_t)in.spImage;
            if (chained) {
                in.kps = std::move(spImages[i].kps);
                in.descs = spImages[i].descs;
                for (cv::KeyPoint& kp : in.kps) { kp.pt.x *= raws[i].geo.scaleX; kp.pt.y *= raws[i].geo.scaleY; }
            } else {
                mSuperPoint.postprocess(raws[i], in.kps, in.descs);
            }
        }
        bool matchedOnGpu = chained;
        if (!chained && !jobs.empty()) {
            std::vector<gpureloc::Job> live;
            std::vector<size_t> from;
            for (size_t j = 0; j < jobs.size(); ++j) {
                if (jobImage[j] >= 0)
                    for (const PassInput& in : passes)
                        if (in.spImage == jobImage[j]) jobs[j].query = in.descs;
                jobs[j].matches.clear();
                if (jobs[j].query.empty()) continue;
                live.push_back(jobs[j]);
                from.push_back(j);
            }
            matchedOnGpu = gpureloc::matchBatch(live);
            if (!matchedOnGpu) {
                for (gpureloc::Job& job : live) {
                    cv::Ptr<cv::DescriptorMatcher>& matcher = (job.query.type() == CV_32F) ? mL2Matcher : mMatcher;
                    job.matches.clear();
                    matcher->knnMatch(job.query, job.train, job.matches, job.k);
                }
            }
            for (size_t l = 0; l < live.size(); ++l) jobs[from[l]].matches = std::move(live[l].matches);
        }
        // Where the network found nothing, ORB stands in, as SuperPointDetector::detect's callers do. Its
        // descriptors cannot match a SuperPoint doodle, so there is nothing more to match.
        for (PassInput& in : passes)
            if (in.spImage >= 0 && in.kps.empty()) orb(in);
        size_t queries = 0;
        for (const gpureloc::Job& job : jobs) queries += (size_t)job.query.rows;
        __android_log_print(ANDROID_LOG_INFO, "graffitixr.MobileGS",
                            "ARDIAG match: path=%s post=%s jobs=%zu queries=%zu ms=%.1f", matchedOnGpu ? "gpu" : "cpu",
                            spImages.empty() ? "none" : (chained ? "gpu" : "cpu"), jobs.size(), queries,
                            stageMs(batchStart));
    }
    baseKps = passes.front().kps;
    baseDescs = passes.front().descs;
    baseUsed.assign(baseKps.size(), 0);
    mLastRelocDetected.store((int)baseKps.size(), std::memory_order_relaxed);
    for (const PassInput& in : passes) {
        const size_t before = imgPts.size();
        buildCorr(in, imgPts, objPts, corrFromBackbone);
        if (in.added) in.added(imgPts.size() - before);
    }

    if (mapJob >= 0) {
        size_t before = imgPts.size();
        std::vector<uint8_t> mapTaken(visible.size(), 0);
        for (const auto& m : jobs[(size_t)mapJob].matches) {
            if (m.size() < 2) continue;
            if (m[0].distance < relocLoweRatioFor(baseDescs) * m[1].distance) {
                // The same rule as the wall and paint passes: one live feature and one stored
                // point each count once. The map is grown from these frames, so it holds the
                // same marks; without this they would be counted again as fresh evidence.
                if (baseUsed[(size_t)m[0].queryIdx] || mapTaken[(size_t)m[0].trainIdx]) continue;
                const cv::Point2f q = baseKps[m[0].queryIdx].pt;
                bool counted = false;   // the scaled / rectified passes, or a keypoint on top of it
                for (const cv::Point2f& have : imgPts)
                    if (std::abs(have.x - q.x) < kSameFeaturePx && std::abs(have.y - q.y) < kSameFeaturePx) {
                        counted = true;
                        break;
                    }
                if (counted) continue;
                mapTaken[(size_t)m[0].trainIdx] = 1;
                imgPts.push_back(q);
                objPts.push_back(mapKps3d[visible[m[0].trainIdx]]);
                corrRow.push_back(-1);
                // NOT backbone: the persistent map is a separate point set that Φ has
                // never classified, so counting it in F_out would report a backbone the
                // partition never vouched for — and mask an empty F_out on exactly the
                // configuration (large overlay, marks off-frame) the map exists for.
                corrFromBackbone.push_back(0);
            }
        }
        mLastRelocMapCorr.store((int)(imgPts.size() - before), std::memory_order_relaxed);
        if (imgPts.size() > before)
            LOGI("Reloc map: gated %zu/%zu pts, added %zu corr (total %zu)",
                 visible.size(), mapKps3d.size(), imgPts.size() - before, imgPts.size());
    }

    // Paint marks (the teleological reference set) were matched inside buildCorr, in every pass.

    // Published AFTER the paint-mark correspondences are appended, so this is the exact set
    // solvePnPRansac sees. It used to be published before them, which let a lock carried by paint
    // marks report more inliers than matches (an inlier ratio over 100%) and fed PoseFusion's ratio
    // gate a denominator that was not the solve's.
    //
    // Lowered floors so a close-up PARTIAL view (only a corner of the marks visible) can still
    // localize: PnP needs only a handful of correspondences. The inlier RATIO (published below) is
    // the quality gate PoseFusion actually trusts, so being permissive here is safe.
    mLastRelocMatches.store((int)imgPts.size(), std::memory_order_relaxed);

    // Run the learned two-view head on the matched target region. Its inputs are raw grayscale:
    // the training/export graph includes the frozen MIT SuperPoint backbone and expects [0,1]
    // 256x256 images. Centre the live crop on the geometric correspondences and size it to their
    // footprint plus surrounding wall. The current checkpoint only trained matchability/coverage;
    // keep those as independent diagnostics until real-wall validation justifies changing PnP.
    const long long distortionNow = steadyMs();
    long long previousDistortionRun = mLastDistortionInferenceMs.load(std::memory_order_relaxed);
    const bool distortionDue = distortionNow - previousDistortionRun >= 2000 &&
        mLastDistortionInferenceMs.compare_exchange_strong(previousDistortionRun, distortionNow,
                                                            std::memory_order_relaxed);
    if (distortionDue && mDistortionHead.isLoaded() && !wallPatch.empty() &&
        imgPts.size() >= 8 && !grayRaw.empty()) {
        const cv::Rect2f footprint = cv::boundingRect(imgPts);
        const cv::Point2f centre(footprint.x + footprint.width * 0.5f,
                                 footprint.y + footprint.height * 0.5f);
        const int maxSide = std::min(grayRaw.cols, grayRaw.rows);
        const int cropSide = std::clamp((int)std::ceil(std::max(footprint.width, footprint.height) * 1.4f),
                                        std::min(128, maxSide), maxSide);
        if (cropSide >= 32) {
            cv::Mat livePatch;
            cv::getRectSubPix(grayRaw, cv::Size(cropSide, cropSide), centre, livePatch);
            submitDistortionInference(std::move(livePatch), wallPatch);
        }
    }
    mLastRelocInliers.store(0, std::memory_order_relaxed);
    // A pose prior (DA3, see submitRelocPrior): the global matches are set aside, and each stored row is
    // matched only against keypoints near where the prior puts it. Everything below judges the result.
    if (posePrior != nullptr) {
        objPts.clear(); imgPts.clear(); corrFromBackbone.clear(); corrRow.clear();
        const glm::mat4 camFromFp = glm::make_mat4(posePrior);
        const float radius = kPriorRadiusFraction * std::hypot((float)gray.cols, (float)gray.rows);
        if (!baseDescs.empty() && baseDescs.type() == wallDescs.type() && baseDescs.cols == wallDescs.cols) {
            const int norm = baseDescs.depth() == CV_8U ? cv::NORM_HAMMING : cv::NORM_L2;
            std::vector<uint8_t> pointSeen(wallKps3d.size(), 0), keyUsed(baseKps.size(), 0);
            for (int r = 0; r < wallDescs.rows && (size_t)r < wallKps3d.size(); ++r) {
                const int row = pointRow(pointRows, r);
                if (pointSeen[row] || (!wallCovered.empty() && wallCovered[row])) continue;
                const cv::Point3f& P = wallKps3d[row];
                const glm::vec4 pc = camFromFp * glm::vec4(P.x, P.y, P.z, 1.0f);
                if (!(pc.z > 1e-3f)) continue;
                const float u = (float)(liveK[0] * pc.x / pc.z + liveK[2]);
                const float v = (float)(liveK[1] * pc.y / pc.z + liveK[3]);
                double best = 1e30, second = 1e30;
                int bestKey = -1;
                for (int k = 0; k < (int)baseKps.size(); ++k) {
                    if (keyUsed[k] || std::hypot(baseKps[k].pt.x - u, baseKps[k].pt.y - v) > radius) continue;
                    const double d = cv::norm(wallDescs.row(r), baseDescs.row(k), norm);
                    if (d < best) { second = best; best = d; bestKey = k; }
                    else if (d < second) second = d;
                }
                // With a single candidate there is no second to beat, so it proves nothing.
                if (bestKey < 0 || second >= 1e30 || !(best < relocLoweRatioFor(baseDescs) * second)) continue;
                pointSeen[row] = 1;
                keyUsed[bestKey] = 1;
                imgPts.push_back(baseKps[bestKey].pt);
                objPts.push_back(P);
                corrRow.push_back(row);
                corrFromBackbone.push_back(
                    (wallRegions.size() != wallKps3d.size() || wallRegions[row] == kRegionOutside) ? 1 : 0);
            }
        }
        mLastRelocMatches.store((int)imgPts.size(), std::memory_order_relaxed);
    }

    // corrFromBackbone is parallel to imgPts by construction, and the inlier attribution below
    // subscripts it with indices into imgPts. A future pass that appends to one and not the
    // other would make that read out of bounds, so a length disagreement publishes "not
    // measured" instead of a wrong number.
    const bool haveBackboneFlags = corrFromBackbone.size() == imgPts.size();
    // 2.11: counted SEPARATELY from mLastRelocMatches, never in place of it. The same shortfall
    // means different things — a low total is "the frame is not looking at the registered wall",
    // a low backbone under a healthy total is "everything it can see is under the artwork" — and
    // those call for opposite advice (aim differently vs. shrink the design / step back).
    mLastRelocBackboneMatches.store(
        haveBackboneFlags
            ? (int)std::count(corrFromBackbone.begin(), corrFromBackbone.end(), (uint8_t)1)
            : -1,
        std::memory_order_relaxed);
    if (imgPts.size() < 8) {
        // Distinguish "the detector found nothing", "the descriptors can't compare with the
        // doodle at all" (a SuperPoint doodle while SuperPoint is unavailable: nothing will ever
        // match until it is) and "features were found but too few agreed with the doodle" -- they
        // call for different fixes (light/focus/texture, a re-capture, aim at the registered area).
        const bool typeMismatch = !baseDescs.empty() && !wallDescs.empty() &&
            (baseDescs.type() != wallDescs.type() || baseDescs.cols != wallDescs.cols);
        mLastRelocReject.store(baseDescs.empty() ? kRelocNoFeatures
                               : (typeMismatch ? kRelocTypeMismatch : kRelocFewMatches),
                               std::memory_order_relaxed);
    }
    if (imgPts.size() >= 8) {
        cv::Mat rvec, tvec;
        std::vector<int> inliers;
        // Camera matrix of THIS frame (liveK, see relocCameraIntrinsics): the 3D points are
        // camera-independent object coordinates, so K must describe the image the 2D points were
        // detected in, whose orientation and resolution may differ from the capture's. Falls back to
        // the doodle's capture intrinsics only when the live ones were never pushed, and to a
        // frame-centred default when neither exists.
        const double fx = liveK[0], fy = liveK[1], cx = liveK[2], cy = liveK[3];
        double idata[] = {fx, 0.0, cx, 0.0, fy, cy, 0.0, 0.0, 1.0};
        cv::Mat intr = cv::Mat(3, 3, CV_64F, idata).clone();
        StageTimer _pnpTimer(&mStageAccumMs[4], &mStageSamples[4]);
        // EVALUATION.md 3.1: the eval seed (see setEvalRngSeed). solvePnPRansac does not read
        // cv::theRNG() -- it seeds its own generator identically on every call -- so this leaves
        // the solve unchanged. Negative (the default) = leave theRNG alone.
        const long long evalSeed = mEvalRngSeed.load(std::memory_order_relaxed);
        if (evalSeed >= 0) cv::theRNG().state = (uint64_t)evalSeed;
        // Several hypotheses, one winner: the default solver (5-point EPnP samples), AP3P (4-point
        // samples), and, when gravity is known in both frames, the two-point upright solver. The one
        // explaining the most correspondences wins (tie: lower error) and everything below is unchanged.
        // Gravity in the live camera: the sensors' attitude, else the tracking view (ARCore, +Y up).
        const bool hasTrackingView = relocView != nullptr && mHasTrackingPose.load(std::memory_order_relaxed);
        const bool wantUpright = hasUpDoodle && (hasAttitude || hasTrackingView);
        cv::Vec3d upObj = upDoodle, upLive(0.0, 0.0, 0.0);
        if (wantUpright)
            upLive = hasAttitude ? gravitypnp::upFromEarthRotation(relocAttitude)
                                 : gravitypnp::upFromGlView(relocView);
        cv::Vec3d upLiveUnit = upLive;
        auto msSince = [](std::chrono::steady_clock::time_point from) {
            return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - from).count();
        };
        // The upright hypotheses are queued on the GPU first, so it works while the CPU runs the two
        // OpenCV solvers below (which have no GPU path).
        std::vector<gpureloc::Pair> drawn;
        bool uprightQueued = false;
        double gravityMs = 0.0;
        auto t0 = std::chrono::steady_clock::now();
        if (wantUpright && gravitypnp::uprightInputsOk(objPts, imgPts, liveK, upObj, upLiveUnit)) {
            drawn = gpureloc::uprightPairs(objPts);
            uprightQueued = gpureloc::submitUpright(drawn, objPts, imgPts, liveK, upObj, upLiveUnit,
                                                    8.0 * gravitypnp::kLooseFactor);
            gravityMs = msSince(t0);
        }
        t0 = std::chrono::steady_clock::now();
        gravitypnp::Pose best;
        best.ok = cv::solvePnPRansac(objPts, imgPts, intr, cv::Mat(), best.rvec, best.tvec, false, kPnpRansacIterations, 8.0, kPnpRansacConfidence, best.inliers);
        gravitypnp::score(best, objPts, imgPts, liveK, 8.0);
        const double defaultMs = msSince(t0);
        const int defaultExplained = best.ok ? best.explained : -1;
        const char* solver = "default";
        t0 = std::chrono::steady_clock::now();
        gravitypnp::Pose ap3p;
        try {
            ap3p.ok = cv::solvePnPRansac(objPts, imgPts, intr, cv::Mat(), ap3p.rvec, ap3p.tvec, false, kPnpRansacIterations, 8.0, kPnpRansacConfidence, ap3p.inliers, cv::SOLVEPNP_AP3P);
        } catch (const cv::Exception&) { ap3p.ok = false; }
        gravitypnp::score(ap3p, objPts, imgPts, liveK, 8.0);
        const double ap3pMs = msSince(t0);
        const int ap3pExplained = ap3p.ok ? ap3p.explained : -1;
        if (gravitypnp::beats(ap3p, best)) { best = ap3p; solver = "ap3p"; }
        int gravityExplained = -1;
        const char* gravityPath = "none";
        if (wantUpright) {
            t0 = std::chrono::steady_clock::now();
            gravitypnp::Pose upright;
            std::vector<gpureloc::Score> scores;
            gravityPath = "gpu";
            if (!(uprightQueued && gpureloc::collectUpright(scores) &&
                  gpureloc::finishUpright(drawn, scores, objPts, imgPts, liveK, upObj, upLiveUnit, 8.0,
                                          upright))) {
                gravityPath = "cpu";
                upright = gravitypnp::solveUpright(objPts, imgPts, liveK, upDoodle, upLive, 8.0);
            }
            gravityMs += msSince(t0);
            if (upright.ok) gravityExplained = upright.explained;
            if (gravitypnp::beats(upright, best)) { best = upright; solver = "gravity"; }
        }
        rvec = best.rvec;
        tvec = best.tvec;
        inliers = best.inliers;
        __android_log_print(ANDROID_LOG_INFO, "graffitixr.MobileGS",
                            "ARDIAG pnp: winner=%s explained default=%d ap3p=%d gravity=%d of %zu"
                            " ms default=%.1f ap3p=%.1f gravity=%.1f path=%s",
                            best.ok ? solver : "none", defaultExplained, ap3pExplained, gravityExplained,
                            imgPts.size(), defaultMs, ap3pMs, gravityMs, gravityPath);
        if (!best.ok) {
            mLastRelocReject.store(kRelocPnpFailed, std::memory_order_relaxed);
        } else {
            mLastRelocInliers.store((int)inliers.size(), std::memory_order_relaxed);
            // 2.11: which of those inliers RANSAC drew from F_out. Left at -1 on the PnP-failed
            // branch above, because no inlier set exists there to attribute — that is "not
            // measured", not "no backbone agreed".
            if (haveBackboneFlags) {
                int backboneInliers = 0;
                for (int idx : inliers) {
                    if (idx >= 0 && idx < (int)corrFromBackbone.size() && corrFromBackbone[idx]) ++backboneInliers;
                }
                mLastRelocBackboneInliers.store(backboneInliers, std::memory_order_relaxed);
            }
            // A guided match flatters its own inlier ratio, so it has to bring more of them.
            const size_t minInliers = posePrior != nullptr ? kPriorMinInliers : 6;
            if (inliers.size() < minInliers) {
                mLastRelocReject.store(kRelocFewInliers, std::memory_order_relaxed);
            }
            if (inliers.size() >= minInliers) {
                // Whether a candidate pose can be a view of the outlined wall. Always kWallOk without one.
                auto wallVerdictOf = [&](const cv::Mat& rv, const cv::Mat& tv) {
                    if (!wallKnown) return kWallOk;
                    cv::Mat Rm;
                    cv::Rodrigues(rv, Rm);
                    return wallPoseVerdict((cv::Matx33d)Rm,
                                           cv::Vec3d(tv.at<double>(0), tv.at<double>(1), tv.at<double>(2)),
                                           outlineCorners, wallOrigin, wallFront, liveK);
                };
                // Refine on the RANSAC inliers. The marks lie on the wall plane, so resolve the
                // planar two-fold (flip) ambiguity with IPPE and keep whichever pose reprojects
                // best — but only adopt it if it strictly beats the RANSAC pose, so a non-coplanar
                // inlier set can never make relocalization worse.
                {
                    std::vector<cv::Point3f> inObj; std::vector<cv::Point2f> inImg;
                    inObj.reserve(inliers.size()); inImg.reserve(inliers.size());
                    for (int idx : inliers) { inObj.push_back(objPts[idx]); inImg.push_back(imgPts[idx]); }
                    // IMPLEMENTATION.md 3.2 — how much of the frame the inliers span, published
                    // here because this is the only scope that has them. The self-grow gate runs in
                    // tryUpdateDoodle, which sees the inlier COUNT through an atomic and never
                    // the points, so without this the spread term could not exist at all.
                    //
                    // Measured against the frame the correspondences were found in (`gray`), not the
                    // doodle's capture frame: the box is a statement about this view's geometry.
                    mLastRelocInlierSpread.store(
                        inlierSpreadOf(inImg, (float)gray.cols, (float)gray.rows),
                        std::memory_order_relaxed);
                    auto reproj = [&](const cv::Mat& rv, const cv::Mat& tv) {
                        std::vector<cv::Point2f> pr;
                        cv::projectPoints(inObj, rv, tv, intr, cv::Mat(), pr);
                        double e = 0; for (size_t k = 0; k < pr.size(); ++k) e += cv::norm(pr[k] - inImg[k]);
                        return e;
                    };
                    double bestErr = reproj(rvec, tvec);
                    const double ransacErr = bestErr;
                    bool bestFitsWall = wallVerdictOf(rvec, tvec) == kWallOk;
                    try {
                        std::vector<cv::Mat> rvecs, tvecs;
                        int n = cv::solvePnPGeneric(inObj, inImg, intr, cv::Mat(), rvecs, tvecs,
                                                    false, cv::SOLVEPNP_IPPE);
                        for (int s = 0; s < n; ++s) {
                            double e = reproj(rvecs[s], tvecs[s]);
                            const bool fits = wallVerdictOf(rvecs[s], tvecs[s]) == kWallOk;
                            // A pose the wall allows replaces one it does not, at a bounded cost in error;
                            // otherwise the smaller error wins, as without an outline.
                            const bool take = fits
                                ? (bestFitsWall ? e < bestErr : e <= ransacErr * kWallPenaltyErrFactor)
                                : (!bestFitsWall && e < bestErr);
                            if (take) {
                                bestErr = e; bestFitsWall = fits;
                                rvecs[s].copyTo(rvec); tvecs[s].copyTo(tvec);
                            }
                        }
                    } catch (const cv::Exception&) { /* keep RANSAC pose */ }
                    // IMPLEMENTATION.md 4.3 — publish the MEAN, not the sum `reproj` returns.
                    // The sum grows with the inlier count, so a better lock would report a worse
                    // error and the corroboration search would tighten exactly when it has the
                    // most to gain from staying put. Divided by the same set it was summed over.
                    if (!inObj.empty()) {
                        mLastRelocReprojPx.store((float)(bestErr / (double)inObj.size()),
                                                 std::memory_order_relaxed);
                    }
                }
                cv::Mat R;
                cv:: Rodrigues(rvec, R);

                // PnP gives T_camera_from_doodleWorld (a view matrix). DO NOT write it to
                // mAnchorMatrix (a world-space MODEL matrix) — that caused overlay teleport.
                // Publish the raw result together with the view of the frame it was solved on;
                // Kotlin composes inverse(V_solve)*pnp*captureAnchorCam (see PoseFusion). Composing
                // with the render frame's fresh view instead baked hand motion during the reloc
                // latency into the correction.
                glm::mat4 pnpMat = glm::mat4(1.0f);
                for(int i=0; i<3; ++i) {
                    for(int j=0; j<3; ++j) pnpMat[j][i] = (float)R.at<double>(i,j);
                    pnpMat[3][i] = (float)tvec.at<double>(i);
                }
                // The wall's extent: refuse a pose that cannot be a view of it, unless it has refused so many
                // in a row that the outline is more likely wrong than every solve.
                bool wallRefused = false;
                const WallVerdict verdict = wallVerdictOf(rvec, tvec);
                if (verdict == kWallOk) {
                    mWallRejectStreak.store(0, std::memory_order_relaxed);
                } else {
                    const int streak = mWallRejectStreak.fetch_add(1, std::memory_order_relaxed) + 1;
                    wallRefused = streak <= kWallRejectYieldAfter;
                    __android_log_print(ANDROID_LOG_INFO, "graffitixr.MobileGS",
                                        "ARDIAG outline wall: pose %s (%zu/%zu inliers, streak %d): %s",
                                        verdict == kWallBehind ? "behind the wall" : "sees the wall as a sliver",
                                        inliers.size(), imgPts.size(), streak,
                                        wallRefused ? "refused" : "yielding, outline presumed wrong");
                }
                if (mBeforeRelocPublishHook) mBeforeRelocPublishHook();
                // The pose against the pixels of the capture photo, which no descriptor match had a hand in.
                // It vetoes what a lock may keep, never the lock itself: after paint goes on unseen, a
                // right pose disagrees too until a lock has marked those cells painted.
                bool pixelsDisagree = false;
                if (liveKReal) {
                    const float K4f[4] = {(float)fx, (float)fy, (float)cx, (float)cy};
                    const float score = pixelScore(frame, glm::value_ptr(pnpMat), K4f, solveDoodleGeneration);
                    mLastRelocPixelScore.store(score, std::memory_order_relaxed);
                    pixelsDisagree = score > kPixelUnmeasured && score < kPixelAgreeScore;
                }
                bool published = false;
                // Whether this lock may be written into anything that outlives the frame.
                bool trustedLock = false;
                {
                    std::lock_guard<std::mutex> lock(mMutex);
                    // The doodle this solve ran against is no longer the stored one (restored,
                    // replaced by a re-capture, or cleared while the solve was in flight). Its pose is
                    // in the OLD wall's frame; latching it would cold-snap the new anchor onto the old
                    // wall. Dropped here, under the lock that publishes, so no ordering of the
                    // replacement and the publish can leak it.
                    if (solveDoodleGeneration == mDoodleGeneration && !wallRefused) {
                        memcpy(mPnpCamFromFpWorld, glm::value_ptr(pnpMat), 16 * sizeof(float));
                        memcpy(mPnpSolveView, relocView, 16 * sizeof(float));
                        // The camera this pose was solved with, published WITH it, so consumers never
                        // pair this pose with another camera. Zeroed for the coarse default, which they
                        // treat as "no intrinsics" (the old unset-doodle-K behaviour).
                        for (int i = 0; i < 4; ++i) mPnpIntrinsics[i] = liveKReal ? (float)liveK[i] : 0.0f;
                        // Counts and seq are published in the SAME critical section as the pose.
                        // getRelocResult and the grow/corroboration readers snapshot all of them under
                        // mMutex, so a reader can never pair this pose with the previous solve's
                        // inliers/matches, or see the new seq before the pose that earned it. (They stay
                        // atomics only because a few diagnostics read them without the lock.)
                        mPnpInlierCount.store((int)inliers.size(), std::memory_order_relaxed);
                        mPnpMatchCount.store((int)imgPts.size(), std::memory_order_relaxed);
                        mPnpInlierSpread = mLastRelocInlierSpread.load(std::memory_order_relaxed);
                        trustedLock = posePrior == nullptr && !pixelsDisagree &&
                            growTrusted((int)inliers.size(), (int)imgPts.size(), mPnpInlierSpread);
                        mPnpTrusted = trustedLock;
                        const long seqNow = mPnpResultSeq.fetch_add(1, std::memory_order_relaxed) + 1;
                        mPnpPublishTime = std::chrono::steady_clock::now();
                        // Which wall rows this lock actually saw: the grown-row eviction keeps those.
                        if (mWallLastSeen.size() != mWallKeypoints3D.size())
                            mWallLastSeen.resize(mWallKeypoints3D.size(), seqNow);
                        // And how many inliers stood on paint: paint marks, and grown rows (live paint
                        // that matched the design). The correction arbiter lets such a lock through
                        // a degrading hybrid page.
                        int paintInl = 0;
                        std::vector<uint8_t> sighted(mWallLastSeen.size(), 0);
                        if (corrRow.size() == imgPts.size()) {
                            for (int idx : inliers) {
                                if (idx < 0 || idx >= (int)corrRow.size()) continue;
                                const int row = corrRow[(size_t)idx];
                                if (row == kCorrRowPaint || (row >= 0 && (size_t)row >= mDoodleBaseCount)) ++paintInl;
                                if (row >= 0 && (size_t)row < mWallLastSeen.size()) {
                                    mWallLastSeen[(size_t)row] = seqNow;
                                    sighted[(size_t)row] = 1;
                                }
                            }
                        }
                        // A mark this lock could not have seen (behind the camera, or outside the
                        // frame) says nothing about whether it is still on the wall. Its age is held,
                        // so only locks that had it in view count towards kCoveredStaleLocks (and
                        // towards eviction).
                        for (size_t i = 0; i < mWallLastSeen.size() && i < mWallKeypoints3D.size(); ++i) {
                            if (sighted[i]) continue;
                            const cv::Point3f& P = mWallKeypoints3D[i];
                            const glm::vec4 pc = pnpMat * glm::vec4(P.x, P.y, P.z, 1.0f);
                            bool inView = pc.z > 1e-3f;
                            if (inView) {
                                const double u = liveK[0] * pc.x / pc.z + liveK[2];
                                const double v = liveK[1] * pc.y / pc.z + liveK[3];
                                inView = u >= 0.0 && v >= 0.0 && u < gray.cols && v < gray.rows;
                            }
                            if (!inView) mWallLastSeen[i] = std::min(seqNow, mWallLastSeen[i] + 1);
                        }
                        mPnpPaintInliers.store(paintInl, std::memory_order_relaxed);
                        // A capture view from another tracking world is re-derived from this lock:
                        // the doodle frame is the capture camera's CV frame, so its GL view in this
                        // world is C · inv(camFromFp) · C · V_solve.
                        if (mHasDoodleView && mDoodleViewStale) {
                            const glm::mat4 Cf(1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0,0,0,1);
                            const glm::mat4 v = Cf * glm::inverse(pnpMat) * Cf * glm::make_mat4(relocView);
                            memcpy(mDoodleViewMatrix, glm::value_ptr(v), 16 * sizeof(float));
                            mDoodleViewStale = false;
                            mDoodleViewDerived = true;
                        }
                        // Stored under the same lock: a replacement landing after it sets its own
                        // code, and must not be overwritten by this solve's.
                        mLastRelocReject.store(kRelocOk, std::memory_order_relaxed);
                        published = true;
                        publishedThisPass = true;
                    }
                }
                if (!published && wallRefused) {
                    mLastRelocReject.store(kRelocWallInconsistent, std::memory_order_relaxed);
                } else if (!published) {
                    LOGI("Relocalization: dropped a PnP solve made against a replaced doodle");
                    // Nothing was published, so the previous attempt's reject code must not stand:
                    // kRelocOk left over here would tell the corroboration gate that
                    // mPnpCamFromFpWorld describes THIS frame.
                    mLastRelocReject.store(kRelocPnpFailed, std::memory_order_relaxed);
                } else {
                    LOGI("Relocalization: PnP match published (%zu/%zu inliers)", inliers.size(), imgPts.size());
                    // A published but untrusted lock still steers the overlay (PoseFusion judges it), but
                    // nothing it says is kept: a 6-inlier wrong pose used to rewrite the compass record and
                    // fill the map with the wall at that pose, which then locked there with 180 inliers.
                    // Learn the wall's normal in the earth's frame from a well-supported lock, for the
                    // sensor turn the next time the camera is lost. Averaged in, so one lock's noise
                    // moves it little; three disagreeing locks in a row mean it was wrong, and replace it.
                    if (hasAttitude && trustedLock && inliers.size() >= 12) {
                        cv::Vec3d n;
                        const cv::Matx33d Rm = (cv::Matx33d)R;
                        const cv::Vec3d tv(tvec.at<double>(0), tvec.at<double>(1), tvec.at<double>(2));
                        {
                            // earth <- doodle = (earth <- cam)(cam <- doodle); camera centre = -R^T t.
                            const cv::Matx33d eD = earthFromCam * Rm;
                            const cv::Vec3d ctr = -(Rm.t() * tv);
                            std::lock_guard<std::mutex> lock(mMutex);
                            if (solveDoodleGeneration == mDoodleGeneration) {
                                for (int i = 0; i < 9; ++i) mEarthFromDoodle[i] = (float)eD.val[i];
                                for (int i = 0; i < 3; ++i) mLockCamCentre[i] = (float)ctr[i];
                                mHasSensorPrior = true;
                            }
                        }
                        if (wallNormalFromLock(wallKps3d, Rm, tv, earthFromCam, n)) {
                            std::lock_guard<std::mutex> lock(mMutex);
                            const bool sameWall = solveDoodleGeneration == mDoodleGeneration;
                            const cv::Vec3d prev(mWallNormalEnu[0], mWallNormalEnu[1], mWallNormalEnu[2]);
                            cv::Vec3d next = n;
                            if (sameWall && mHasWallNormalEnu) {
                                if (prev.dot(n) > 0.5) {
                                    mWallNormalDisagree = 0;
                                    next = 0.8 * prev + 0.2 * n;
                                } else if (++mWallNormalDisagree < 3) {
                                    next = prev;
                                } else {
                                    mWallNormalDisagree = 0;
                                }
                            }
                            const double len = cv::norm(next);
                            if (sameWall && len > 1e-9) {
                                for (int i = 0; i < 3; ++i) mWallNormalEnu[i] = (float)(next[i] / len);
                                mHasWallNormalEnu = true;
                            }
                        }
                    }
                    // Phase 3 passive build: grow the feature map from this locked frame (default OFF).
                    // A lock too weak on its own may still grow the map when it lands where a trusted
                    // standing pose already had the camera.
                    const bool mayTeach = posePrior == nullptr && !pixelsDisagree && (trustedLock ||
                        (priorFresh && priorTrusted && !sensorPrior &&
                         posesAgree(pnpMat, glm::make_mat4(mapPriorPose))));
                    if (mayTeach && mMapBuildEnabled.load(std::memory_order_relaxed)) {
                        growMapFromReloc(pnpMat, baseKps, baseDescs, fx, fy, cx, cy, &solveDoodleGeneration);
                        grewFromLock = true;
                    }
                }
            }
        }
    }

    // Map growth beyond the lock: a frame that did not lock can still extend the map into NEW wall when
    // the standing pose (fresh: tracking has held since the last lock) is vouched for by the known marks
    // in view -- the doodle's and the map's own. The pose places this frame's other features on the
    // wall plane; without this the map only ever grew where a lock happened, so looking along the wall
    // at fresh surroundings taught it nothing. Never from a sensor guess, never when too few known
    // marks vouch for the pose.
    if (!grewFromLock && priorFresh && priorTrusted && !sensorPrior && mMapBuildEnabled.load(std::memory_order_relaxed) &&
        !baseDescs.empty() && !baseKps.empty() &&
        poseAgreesWithCorrespondences(mapPriorPose, liveK, objPts, imgPts, kGrowAgreePx, kGrowAgreeMin, kGrowAgreeFraction)) {
        // The standing pose and the correspondences are the snapshot's: against a doodle replaced
        // since, they agree with each other and are still in the old wall's frame.
        if (growMapFromReloc(glm::make_mat4(mapPriorPose), baseKps, baseDescs, liveK[0], liveK[1], liveK[2], liveK[3],
                             &solveDoodleGeneration))
            mLastRelocMapGrewFromPose.fetch_add(1, std::memory_order_relaxed);
    }

    // Teleological gatekeeper: update painting-progress from how much of the artwork base the clean
    // frame now corroborates. No-op until an artwork is registered; read-only on the reloc set.
    // Hands over this frame's detection so it isn't recomputed (see tryUpdateDoodle).
    const auto matchStart = std::chrono::steady_clock::now();
    tryUpdateDoodle(gray, &baseKps, &baseDescs);
    updatePaintGrid(frame);
    if (publishedThisPass) {
        // The published solve's own pose, camera and evidence, read together.
        float pose[16], K[4], spread;
        int inliers, matches;
        uint64_t generation;
        {
            std::lock_guard<std::mutex> lock(mMutex);
            memcpy(pose, mPnpCamFromFpWorld, sizeof(pose));
            memcpy(K, mPnpIntrinsics, sizeof(K));
            spread = mPnpInlierSpread;
            inliers = mPnpInlierCount.load(std::memory_order_relaxed);
            matches = mPnpMatchCount.load(std::memory_order_relaxed);
            generation = mDoodleGeneration;
        }
        // A Doodle replaced since the publish leaves a pose that is not of the stored wall.
        if (generation == solveDoodleGeneration) updateImageTarget(frame, pose, K, inliers, matches, spread);
    }
    gRelocPerf.matchUs.fetch_add(std::chrono::duration_cast<std::chrono::microseconds>(
        std::chrono::steady_clock::now() - matchStart).count(), std::memory_order_relaxed);
    gRelocPerf.gate.store(mCorrobGate.load(std::memory_order_relaxed), std::memory_order_relaxed);
    gRelocPerf.predicted.store(mCorrobPredicted.load(std::memory_order_relaxed), std::memory_order_relaxed);
    gRelocPerf.matched.store(mCorrobMatched.load(std::memory_order_relaxed), std::memory_order_relaxed);
    gRelocPerf.reject.store(mLastRelocReject.load(std::memory_order_relaxed), std::memory_order_relaxed);
}

void MobileGS::submitRelocPrior(const cv::Mat& frame, const float* camFromFp, const float* view) {
    if (frame.empty() || !mRelocEnabled || mEvalSyncReloc.load(std::memory_order_relaxed)) return;
    {
        std::lock_guard<std::mutex> lock(mRelocMutex);
        frame.copyTo(mRelocColorFrame);
        memcpy(mRelocViewMatrix, view, 16 * sizeof(float));
        // The sensors' attitude belongs to now, not to this frame, which is seconds old.
        mRelocHasAttitude = false;
        memcpy(mRelocPrior, camFromFp, 16 * sizeof(float));
        mRelocHasPrior = true;
        mRelocRequested = true;
    }
    mRelocCv.notify_all();
}

void MobileGS::relocThreadFunc() {
    setpriority(PRIO_PROCESS, 0, 10); // Standard background priority
    JniThreadAttacher attacher;
    // Only this thread may use the GPU: a pass run inline (eval sync mode) stays on the CPU.
    gpureloc::attachThread();
    while (mRelocRunning) {
        cv::Mat frame;
        float relocView[16];
        float relocAttitude[9];
        bool relocHasAttitude = false;
        float relocPrior[16];
        bool relocHasPrior = false;
        {
            std::unique_lock<std::mutex> lock(mRelocMutex);
            mRelocCv.wait(lock, [this] { return mRelocRequested || !mRelocRunning; });
            if (!mRelocRunning) break;
            frame = mRelocColorFrame.clone();
            memcpy(relocView, mRelocViewMatrix, 16 * sizeof(float));
            memcpy(relocAttitude, mRelocAttitude, 9 * sizeof(float));
            relocHasAttitude = mRelocHasAttitude;
            relocHasPrior = mRelocHasPrior;
            memcpy(relocPrior, mRelocPrior, 16 * sizeof(float));
            mRelocHasPrior = false;
            mRelocRequested = false;
        }

        // The whole attempt. In EVAL SYNC MODE this worker never gets here: scheduleRelocCheck runs
        // the pass on the caller's thread and never sets mRelocRequested, so the wait above simply
        // parks. (Switching modes mid-run can let one already-queued request through; the flag is an
        // eval affordance set before a run starts, not a live toggle.)
        const auto passStart = std::chrono::steady_clock::now();
        try {
            runRelocPass(frame, relocView, relocHasAttitude ? relocAttitude : nullptr,
                         relocHasPrior ? relocPrior : nullptr);
        } catch (const std::exception& e) {
            // An exception leaving a std::thread terminates the process; losing one attempt does not.
            mLastRelocReject.store(kRelocPnpFailed, std::memory_order_relaxed);
            __android_log_print(ANDROID_LOG_ERROR, "MobileGS", "reloc pass failed: %s", e.what());
        }
        gRelocPerf.passUs.fetch_add(std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now() - passStart).count(), std::memory_order_relaxed);
        gRelocPerf.passes.fetch_add(1, std::memory_order_relaxed);

        // Back off only once locked. A flat 200 ms capped every state at 5 Hz, including the one that
        // matters most — hunting for the first lock, or re-acquiring after the artist looks away —
        // where the cost of an extra attempt is far smaller than the cost of the overlay staying
        // adrift. Locked and stable, 200 ms is plenty and keeps the thermal/battery profile.
        // Both are raised under thermal / power-save / low-battery pressure (setRelocBackoffMs). The
        // wait wakes early on destroy(), so a long back-off never delays shutdown.
        const bool locked = mLastRelocReject.load(std::memory_order_relaxed) == kRelocOk;
        const int backoffMs = locked ? mRelocLockedBackoffMs.load(std::memory_order_relaxed)
                                     : mRelocHuntBackoffMs.load(std::memory_order_relaxed);
        relocPerfMaybeLog(locked, backoffMs);
        std::unique_lock<std::mutex> lock(mRelocMutex);
        mRelocCv.wait_for(lock, std::chrono::milliseconds(backoffMs), [this] { return !mRelocRunning; });
    }
    gpureloc::releaseThread();
}
bool MobileGS::computeRectifyHomography(const float* viewCur16, const double* liveK4, cv::Mat& Hcur_fp,
                                        cv::Mat& Hfp_cur, double& obliquityDeg) {
    glm::mat4 viewCur = glm::make_mat4(viewCur16);
    glm::mat4 viewFp;
    double fx, fy, cx, cy;
    std::vector<cv::Point3f> pts;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (!mHasDoodleView) return false;
        viewFp = glm::make_mat4(mDoodleViewMatrix);
        fx = mDoodleIntrinsics[0]; fy = mDoodleIntrinsics[1];
        cx = mDoodleIntrinsics[2]; cy = mDoodleIntrinsics[3];
        pts = mWallKeypoints3D;
    }
    if (pts.size() < 12 || fx <= 0.0 || fy <= 0.0) return false;

    // Fit a plane to the doodle-frame 3D marks: centroid + normal (smallest-variance PCA axis).
    cv::Mat data((int)pts.size(), 3, CV_32F);
    for (int i = 0; i < (int)pts.size(); ++i) {
        data.at<float>(i,0) = pts[i].x; data.at<float>(i,1) = pts[i].y; data.at<float>(i,2) = pts[i].z;
    }
    cv::PCA pca(data, cv::Mat(), cv::PCA::DATA_AS_ROW);
    cv::Vec3d n(pca.eigenvectors.at<float>(2,0), pca.eigenvectors.at<float>(2,1), pca.eigenvectors.at<float>(2,2));
    cv::Vec3d c(pca.mean.at<float>(0,0), pca.mean.at<float>(0,1), pca.mean.at<float>(0,2));
    double nn = cv::norm(n); if (nn < 1e-6) return false; n /= nn;
    double d = n.dot(c);
    if (d < 0) { n = -n; d = -d; }              // plane n·X = d with d > 0 (in front of the fp camera)
    if (d < 1e-3) return false;

    // Relative pose fp-camera -> current-camera (both share the VIO world while tracking):
    //   X_cur = R X_fp + t,  T = view_cur * inverse(view_fp).  glm is column-major: T[col][row].
    glm::mat4 T = viewCur * glm::inverse(viewFp);
    cv::Matx33d Rgl(T[0][0], T[1][0], T[2][0],
                    T[0][1], T[1][1], T[2][1],
                    T[0][2], T[1][2], T[2][2]);
    cv::Vec3d tgl(T[3][0], T[3][1], T[3][2]);

    // ARCore view matrices are OpenGL convention (camera looks down -z, +y up); the doodle 3D
    // points are OpenCV convention (+z forward, +y down). Convert the pose with C = diag(1,-1,-1)
    // (its own inverse): R_cv = C R_gl C, t_cv = C t_gl. Without this the homography is meaningless.
    const cv::Matx33d C(1,0,0, 0,-1,0, 0,0,-1);
    cv::Matx33d R = C * Rgl * C;
    cv::Vec3d t = C * tgl;

    // Obliquity = angle between the plane normal in the CURRENT camera frame and the optical (+z) axis.
    cv::Vec3d nCur = R * n;
    double cosA = std::abs(nCur[2]) / (cv::norm(nCur) + 1e-9);
    obliquityDeg = std::acos(std::min(1.0, cosA)) * 180.0 / CV_PI;

    // Plane-induced homography current-image <- doodle-image:  H = K_cur (R + t nᵀ / d) K_fp⁻¹.
    // With n·X_fp = d:  X_cur = R X_fp + t = R X_fp + t (nᵀX_fp)/d = (R + t nᵀ/d) X_fp.
    // Two cameras: a doodle pixel is un-projected with the CAPTURE camera and re-projected
    // with the LIVE one. A single K (the capture's, as this used to use) is only right when both
    // frames come from the same camera at the same resolution and rotation.
    const cv::Matx33d Kfp(fx, 0, cx, 0, fy, cy, 0, 0, 1);
    const cv::Matx33d Kcur(liveK4[0], 0, liveK4[2], 0, liveK4[1], liveK4[3], 0, 0, 1);
    bool ok = false;
    const cv::Matx33d Hc = planeHomography(Kcur, Kfp, R, t, n, d, &ok);
    if (!ok) return false;
    Hcur_fp = cv::Mat(Hc);
    Hfp_cur = Hcur_fp.inv();
    return true;
}

std::vector<uint8_t> MobileGS::exportWallFeatureMap() const {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mMapPoints3D.empty() || mMapDescriptors.empty() ||
        mMapPoints3D.size() != (size_t)mMapDescriptors.rows) return {};  // never export an inconsistent map
    cv::Mat dm = mMapDescriptors.isContinuous() ? mMapDescriptors : mMapDescriptors.clone();
    const int32_t n = (int32_t)mMapPoints3D.size();
    const int32_t descRows = dm.rows, descCols = dm.cols, descType = dm.type();
    std::vector<float> conf = mMapConfidence; conf.resize(n, 1.0f);                 // defensive align
    std::vector<int32_t> obs(mMapObs.begin(), mMapObs.end()); obs.resize(n, 1);
    const size_t descBytes = dm.total() * dm.elemSize();
    const size_t total = 4 * sizeof(int32_t) + (size_t)n * 3 * sizeof(float)
                       + (size_t)n * sizeof(float) + (size_t)n * sizeof(int32_t)
                       + 16 * sizeof(float) + 4 * sizeof(float) + descBytes;
    std::vector<uint8_t> out(total);
    uint8_t* p = out.data();
    auto put = [&](const void* src, size_t len){ memcpy(p, src, len); p += len; };
    put(&n, sizeof(int32_t)); put(&descRows, sizeof(int32_t));
    put(&descCols, sizeof(int32_t)); put(&descType, sizeof(int32_t));
    put(mMapPoints3D.data(), (size_t)n * 3 * sizeof(float)); // cv::Point3f = 3 contiguous floats
    put(conf.data(), (size_t)n * sizeof(float));
    put(obs.data(), (size_t)n * sizeof(int32_t));
    put(mMapAnchorMatrix, 16 * sizeof(float));
    put(mMapIntrinsics, 4 * sizeof(float));
    if (descBytes) put(dm.data, descBytes);
    return out;
}

void MobileGS::setLatestDepthMap(const float* data, int w, int h, int frameW, int frameH) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!data || w <= 0 || h <= 0 || frameW <= 0 || frameH <= 0) {
        mDepth.clear();
        mDepthW = mDepthH = mDepthFrameW = mDepthFrameH = 0;
        return;
    }
    mDepth.assign(data, data + (size_t)w * h);
    mDepthW = w; mDepthH = h; mDepthFrameW = frameW; mDepthFrameH = frameH;
}

bool MobileGS::outlineRejectsLocked(const cv::Point3f& p) const {
    if (mOutline2D.empty()) return false;
    const glm::vec3 d(p.x - mOutlineO.x, p.y - mOutlineO.y, p.z - mOutlineO.z);
    if (std::fabs(glm::dot(d, mOutlineN)) > kOutlinePlaneSlackM) return false;   // off the wall: surroundings
    const float x = glm::dot(d, mOutlineU), y = glm::dot(d, mOutlineV);
    // Inside (even-odd), or within the margin of an edge.
    bool inside = false;
    const size_t n = mOutline2D.size();
    double nearest2 = 1e30;
    for (size_t i = 0, j = n - 1; i < n; j = i++) {
        const cv::Point2f& a = mOutline2D[i]; const cv::Point2f& b = mOutline2D[j];
        if (((a.y > y) != (b.y > y)) && (x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x)) inside = !inside;
        const double ex = b.x - a.x, ey = b.y - a.y, l2 = ex * ex + ey * ey;
        double t = l2 > 0 ? ((x - a.x) * ex + (y - a.y) * ey) / l2 : 0.0;
        t = std::min(1.0, std::max(0.0, t));
        const double qx = a.x + t * ex - x, qy = a.y + t * ey - y;
        nearest2 = std::min(nearest2, qx * qx + qy * qy);
    }
    return !inside && nearest2 > (double)kOutlineMarginM * kOutlineMarginM;
}

void MobileGS::setTransientMask(const uint8_t* mask, int size, int width) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!mask || size <= 0 || width <= 0 || size % width != 0) {
        mTransientMask.clear();
        return;
    }
    mTransientMask.assign(mask, mask + size);
    mTransientWidth = width;
    mTransientAt = std::chrono::steady_clock::now();
}

bool MobileGS::setSurfaceOutline(const float* xyz, int n) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (n == 0) {
        mOutline2D.clear();
        mWallRejectStreak.store(0, std::memory_order_relaxed);
        mOutlineStandoffM.store(-1.0f, std::memory_order_relaxed);
        return true;
    }
    if (!xyz || n < 3) return false;
    for (int i = 0; i < n * 3; ++i) if (!std::isfinite(xyz[i])) return false;
    glm::vec3 c(0.f);
    for (int i = 0; i < n; ++i) c += glm::vec3(xyz[3*i], xyz[3*i+1], xyz[3*i+2]);
    c /= (float)n;
    glm::vec3 nrm(0.f);                                   // Newell's method: robust to a non-convex shape
    for (int i = 0; i < n; ++i) {
        const glm::vec3 a(xyz[3*i], xyz[3*i+1], xyz[3*i+2]);
        const int k = (i + 1) % n;
        const glm::vec3 b(xyz[3*k], xyz[3*k+1], xyz[3*k+2]);
        nrm.x += (a.y - b.y) * (a.z + b.z);
        nrm.y += (a.z - b.z) * (a.x + b.x);
        nrm.z += (a.x - b.x) * (a.y + b.y);
    }
    const float len = glm::length(nrm);
    if (!(len > 1e-6f)) return false;                     // zero area
    nrm /= len;
    glm::vec3 u = glm::vec3(xyz[0], xyz[1], xyz[2]) - c;
    u -= nrm * glm::dot(u, nrm);
    if (!(glm::length(u) > 1e-6f)) return false;
    u = glm::normalize(u);
    const glm::vec3 v = glm::cross(nrm, u);
    std::vector<cv::Point2f> poly; poly.reserve((size_t)n);
    for (int i = 0; i < n; ++i) {
        const glm::vec3 d = glm::vec3(xyz[3*i], xyz[3*i+1], xyz[3*i+2]) - c;
        poly.emplace_back(glm::dot(d, u), glm::dot(d, v));
    }
    mOutlineO = c; mOutlineU = u; mOutlineV = v; mOutlineN = nrm;
    mOutline2D.swap(poly);

    // Drop what the map already holds outside the shape (compacting the four parallel arrays).
    const size_t m = mMapPoints3D.size();
    if (m == 0 || mMapDescriptors.rows != (int)m) return true;
    std::vector<size_t> kept; kept.reserve(m);
    for (size_t i = 0; i < m; ++i) if (!outlineRejectsLocked(mMapPoints3D[i])) kept.push_back(i);
    if (kept.size() == m) return true;
    std::vector<cv::Point3f> np; std::vector<float> nc; std::vector<int> no; cv::Mat nd;
    nd.create((int)kept.size(), mMapDescriptors.cols, mMapDescriptors.type());
    const bool haveConf = mMapConfidence.size() == m, haveObs = mMapObs.size() == m;
    for (size_t k = 0; k < kept.size(); ++k) {
        const size_t i = kept[k];
        np.push_back(mMapPoints3D[i]);
        nc.push_back(haveConf ? mMapConfidence[i] : 1.0f);
        no.push_back(haveObs ? mMapObs[i] : 1);
        mMapDescriptors.row((int)i).copyTo(nd.row((int)k));
    }
    mMapPoints3D.swap(np); mMapConfidence.swap(nc); mMapObs.swap(no); mMapDescriptors = nd;
    mMapRevision.fetch_add(1, std::memory_order_relaxed);
    return true;
}

bool MobileGS::growMapFromReloc(const glm::mat4& camFromFp, const std::vector<cv::KeyPoint>& kps,
                                const cv::Mat& descs, double fx, double fy, double cx, double cy,
                                const uint64_t* solveGeneration) {
    if (descs.empty() || kps.empty() || (int)kps.size() != descs.rows) return false;
    std::lock_guard<std::mutex> lock(mMutex);
    // [camFromFp] is in the frame of the doodle the solve ran against. Replaced since: not this wall's.
    if (solveGeneration && *solveGeneration != mDoodleGeneration) return false;
    if (mWallKeypoints3D.size() < 8) return false;                             // need the doodle plane
    if (!mMapDescriptors.empty() &&
        (mMapDescriptors.type() != descs.type() || mMapDescriptors.cols != descs.cols)) return false;
    if (mMapPoints3D.size() != (size_t)mMapDescriptors.rows) return false;  // corrupted map: bail rather than crash
    bool mapMutated = false;

    // Keep the parallel arrays aligned with the points: a restored map may have carried points +
    // descriptors but empty confidence/obs (both optional in WallFeatureMap). Without this, the add
    // path below would desync them from mMapPoints3D and corrupt per-point confidence.
    if (mMapConfidence.size() != mMapPoints3D.size()) {
        mMapConfidence.resize(mMapPoints3D.size(), 1.0f);
        mapMutated = true;
    }
    if (mMapObs.size() != mMapPoints3D.size()) {
        mMapObs.resize(mMapPoints3D.size(), 1);
        mapMutated = true;
    }

    // Prune when at capacity so the map keeps refreshing within the cap. Compacts all four parallel
    // arrays + the descriptor matrix.
    //
    // Points whose confidence has decayed to nothing (see the miss decay below: the camera predicted
    // them in view and the wall no longer showed them: paint over, or a ladder that was moved) go
    // first. If that is not enough, the lowest-scoring points go until a tenth of the cap is free.
    // A point seen only once is ranked above every established one, so fresh paint is not the first
    // thing evicted: this used to keep everything at >= 0.2, which discarded exactly the
    // never-yet-re-seen points (new paint) and kept stale bare-wall points forever, because
    // confidence only ever went up.
    constexpr size_t kMapCap = 5000;
    constexpr float kMapDeadConfidence = 0.02f;
    constexpr float kMapFreshProtect = 1.0f;
    constexpr float kMapMissDecay = 0.01f;
    if (mMapPoints3D.size() >= kMapCap) {
        const size_t n = mMapPoints3D.size();
        std::vector<char> drop(n, 0);
        size_t dropped = 0;
        for (size_t i = 0; i < n; ++i)
            if (mMapConfidence[i] <= kMapDeadConfidence) { drop[i] = 1; ++dropped; }
        const size_t target = kMapCap - kMapCap / 10;
        if (n - dropped > target) {
            auto score = [&](size_t i) {
                const float c = mMapConfidence[i];
                // Seen once: ranked above every established point (whose confidence is <= 1), and by
                // its own confidence among the other fresh ones, so it leaves only once it decays.
                return (mMapObs[i] <= 1) ? kMapFreshProtect + c : c;
            };
            std::vector<size_t> alive;
            alive.reserve(n - dropped);
            for (size_t i = 0; i < n; ++i) if (!drop[i]) alive.push_back(i);
            std::sort(alive.begin(), alive.end(),
                      [&](size_t x, size_t y) { return score(x) < score(y); });
            const size_t extra = (n - dropped) - target;
            for (size_t k = 0; k < extra; ++k) drop[alive[k]] = 1;
        }
        std::vector<size_t> kept;
        kept.reserve(n);
        for (size_t i = 0; i < n; ++i) if (!drop[i]) kept.push_back(i);
        std::vector<cv::Point3f> np; np.reserve(kept.size());
        std::vector<float> nc; nc.reserve(kept.size());
        std::vector<int> no; no.reserve(kept.size());
        cv::Mat nd;
        if (!kept.empty()) {
            nd.create((int)kept.size(), mMapDescriptors.cols, mMapDescriptors.type());
            for (size_t idx = 0; idx < kept.size(); ++idx) {
                size_t i = kept[idx];
                np.push_back(mMapPoints3D[i]); nc.push_back(mMapConfidence[i]); no.push_back(mMapObs[i]);
                mMapDescriptors.row((int)i).copyTo(nd.row((int)idx));
            }
        }
        if (kept.size() != n) mapMutated = true;
        mMapPoints3D.swap(np); mMapConfidence.swap(nc); mMapObs.swap(no); mMapDescriptors = nd;
    }

    // Fit the wall plane (centroid + normal) from the doodle's 3D points (in the doodle frame).
    cv::Point3f c(0.f, 0.f, 0.f);
    for (const auto& p : mWallKeypoints3D) c += p;
    c *= 1.0f / (float)mWallKeypoints3D.size();
    double cov[6] = {0,0,0,0,0,0}; // xx,xy,xz,yy,yz,zz
    for (const auto& p : mWallKeypoints3D) {
        double dx = p.x - c.x, dy = p.y - c.y, dz = p.z - c.z;
        cov[0]+=dx*dx; cov[1]+=dx*dy; cov[2]+=dx*dz; cov[3]+=dy*dy; cov[4]+=dy*dz; cov[5]+=dz*dz;
    }
    cv::Matx33d C(cov[0],cov[1],cov[2], cov[1],cov[3],cov[4], cov[2],cov[4],cov[5]);
    cv::Vec3d eval; cv::Matx33d evec;
    if (!cv::eigen(C, eval, evec)) return false;
    glm::vec3 n((float)evec(2,0), (float)evec(2,1), (float)evec(2,2));   // smallest-eigenvalue eigenvector
    glm::vec3 cc(c.x, c.y, c.z);

    // Associate detected features to the existing map by descriptor; bump confidence on re-observation.
    std::vector<char> matched(kps.size(), 0);
    std::vector<char> mapSeen(mMapPoints3D.size(), 0);
    std::vector<int> moveTo(kps.size(), -1);   // a misplaced point to re-place at this feature
    if (mMapDescriptors.rows >= 2) {   // knnMatch(k=2) needs >=2 candidates for the Lowe ratio
        cv::Ptr<cv::DescriptorMatcher>& matcher = (descs.type() == CV_32F) ? mL2Matcher : mMatcher;
        std::vector<std::vector<cv::DMatch>> matches;
        matcher->knnMatch(descs, mMapDescriptors, matches, 2);
        for (auto& m : matches) {
            if (m.size() < 2) continue;
            if (m[0].distance < relocLoweRatioFor(descs) * m[1].distance) {
                int ti = m[0].trainIdx, qi = m[0].queryIdx;
                if (ti >= 0 && ti < (int)mMapConfidence.size() && qi >= 0 && qi < (int)matched.size()) {
                    // A descriptor match alone is not a sighting: the stored point has to reproject
                    // onto the feature through this frame's pose.
                    const cv::Point3f& P = mMapPoints3D[(size_t)ti];
                    const glm::vec4 pc = camFromFp * glm::vec4(P.x, P.y, P.z, 1.0f);
                    if (!(pc.z > 0.1f)) continue;
                    const double off = std::hypot(fx * pc.x / pc.z + cx - kps[(size_t)qi].pt.x,
                                                  fy * pc.y / pc.z + cy - kps[(size_t)qi].pt.y);
                    if (off > kSightingAgreePx) {
                        // The same feature, near but not where the point says: it was placed wrongly,
                        // by a poor pose or as a foreground object put on the wall plane (which only
                        // shows once the camera moves). It stops counting and is placed afresh. A match
                        // far off is some other feature, and says nothing about the point.
                        // Demoted only when nothing else stands where the point says.
                        const float u = (float)(fx * pc.x / pc.z + cx), v = (float)(fy * pc.y / pc.z + cy);
                        if (off >= kMisplacedMaxPx ||
                            std::any_of(kps.begin(), kps.end(), [&](const cv::KeyPoint& k) {
                                return std::hypot(k.pt.x - u, k.pt.y - v) <= kSightingAgreePx; })) {
                            matched[qi] = 1;   // some other feature: neither a sighting nor a new point
                        } else {
                            mMapConfidence[ti] = 0.0f;
                            mMapObs[ti] = 1;
                            moveTo[(size_t)qi] = ti;
                            mapMutated = true;
                        }
                        continue;
                    }
                    const float oldConfidence = mMapConfidence[ti];
                    mMapConfidence[ti] = std::min(1.0f, oldConfidence + 0.1f);
                    mMapObs[ti] += 1;
                    mapMutated = true;
                    matched[qi] = 1;
                    mapSeen[(size_t)ti] = 1;
                }
            }
        }
    }

    // Miss decay. A map point the camera predicts is in view (projected through this lock's pose,
    // inside the frame) that was NOT re-observed loses a little confidence, so paint that has since
    // covered it, or a ladder that has moved, eventually falls out of the map instead of staying at
    // its old confidence forever. Small on purpose: a few missed frames must not cost a good point.
    {
        const double frameW = 2.0 * cx, frameH = 2.0 * cy;
        for (size_t i = 0; i < mMapPoints3D.size(); ++i) {
            if (mapSeen[i] || mMapConfidence[i] <= 0.0f) continue;
            const cv::Point3f& P = mMapPoints3D[i];
            const glm::vec4 pc = camFromFp * glm::vec4(P.x, P.y, P.z, 1.0f);
            if (!(pc.z > 0.1f)) continue;
            const double u = fx * pc.x / pc.z + cx, v = fy * pc.y / pc.z + cy;
            if (!std::isfinite(u) || !std::isfinite(v) || u < 0.0 || v < 0.0 || u > frameW || v > frameH) continue;
            mMapConfidence[i] = std::max(0.0f, mMapConfidence[i] - kMapMissDecay);
            mapMutated = true;
        }
    }

    // Back-project unmatched features onto the wall plane and add them, up to the cap.
    glm::mat4 fpFromCam = glm::inverse(camFromFp);
    glm::vec3 camCenter(fpFromCam[3][0], fpFromCam[3][1], fpFromCam[3][2]);
    glm::mat3 R = glm::mat3(fpFromCam);

    // Camera-axis depth of a feature whose plane intersection is at parameter t is exactly t: the
    // camera-frame ray is (u',v',1), so P_cam = t*(u',v',1) and its z (axial depth) is t. The wall
    // distance of this keyframe anchors the depth-sanity window below.
    const float wallZ = glm::length(cc - camCenter);

    // Sphere map Phase 2: calibrate MiDaS to this keyframe using the wall itself, then rescue the
    // off-wall features the plane path throws away. MiDaS is affine on INVERSE depth: invd = a*(1/Z)+b.
    // The wall features (plane intersection in front, t>0) give known (1/Z, invd) pairs; a robust line
    // fit (DepthScaleFit.h — SphereSLAM's DepthScaleFit, LMedS seed + trimmed LS) recovers (a,b), so
    // mismatches and depth-network artefacts on the wall can't drag the calibration. Nothing here
    // touches the wall-plane points placed below — it only adds points that today are discarded
    // (t<=0), so the classic planar map is unchanged. Entirely gated: no stashed depth or the flag
    // off ⇒ depthFit.ok stays false ⇒ original behavior.
    graffitixr::DepthFit depthFit;
    auto sampleInvDepth = [&](float px, float py) -> float {
        int dxi = (int)(px * mDepthW / mDepthFrameW);
        int dyi = (int)(py * mDepthH / mDepthFrameH);
        if (dxi < 0 || dyi < 0 || dxi >= mDepthW || dyi >= mDepthH) return NAN;
        return mDepth[(size_t)dyi * mDepthW + dxi];
    };
    if (mDepthPlacementEnabled.load(std::memory_order_relaxed) &&
        !mDepth.empty() && mDepthFrameW > 0 && mDepthFrameH > 0) {
        std::vector<float> oneOverZ, invDepth;
        oneOverZ.reserve(kps.size()); invDepth.reserve(kps.size());
        for (size_t i = 0; i < kps.size(); ++i) {
            glm::vec3 dir = R * glm::vec3((float)((kps[i].pt.x - cx) / fx),
                                          (float)((kps[i].pt.y - cy) / fy), 1.0f);
            float denom = glm::dot(n, dir);
            if (std::fabs(denom) < 1e-6f) continue;
            float t = glm::dot(n, cc - camCenter) / denom;
            if (t <= 1e-3f) continue;
            float invd = sampleInvDepth(kps[i].pt.x, kps[i].pt.y);
            if (!std::isfinite(invd)) continue;
            oneOverZ.push_back(1.0f / t);
            invDepth.push_back(invd);
        }
        depthFit = graffitixr::fitDepthScale(oneOverZ, invDepth);
    }

    // Where the map already has a point in this view. A feature there that the ratio test did not
    // associate is that point seen again (two near-identical copies defeat the ratio for each other),
    // so adding it fills the cap with one view. A point decayed to nothing no longer holds its place.
    std::unordered_map<int64_t, std::vector<cv::Point2f>> occupied;
    auto cellKey = [](int x, int y) { return ((int64_t)x << 32) ^ (int64_t)(uint32_t)y; };
    auto cellOf = [](double v) { return (int)std::floor(v / kSameFeaturePx); };
    auto occupy = [&](const cv::Point2f& p) { occupied[cellKey(cellOf(p.x), cellOf(p.y))].push_back(p); };
    auto isOccupied = [&](const cv::Point2f& p) {
        for (int dx = -1; dx <= 1; ++dx) for (int dy = -1; dy <= 1; ++dy) {
            const auto it = occupied.find(cellKey(cellOf(p.x) + dx, cellOf(p.y) + dy));
            if (it == occupied.end()) continue;
            for (const auto& q : it->second)
                if (std::abs(q.x - p.x) < kSameFeaturePx && std::abs(q.y - p.y) < kSameFeaturePx) return true;
        }
        return false;
    };
    for (size_t i = 0; i < mMapPoints3D.size(); ++i) {
        if (mMapConfidence[i] <= kMapDeadConfidence) continue;
        const cv::Point3f& P = mMapPoints3D[i];
        const glm::vec4 pc = camFromFp * glm::vec4(P.x, P.y, P.z, 1.0f);
        if (!(pc.z > 0.1f)) continue;
        const double u = fx * pc.x / pc.z + cx, v = fy * pc.y / pc.z + cy;
        if (!std::isfinite(u) || !std::isfinite(v) || std::abs(u) > 1e6 || std::abs(v) > 1e6) continue;
        occupy(cv::Point2f((float)u, (float)v));
    }

    int added = 0;
    for (size_t i = 0; i < kps.size(); ++i) {
        if (matched[i]) continue;
        if (moveTo[i] < 0 && mMapPoints3D.size() >= kMapCap) continue;
        if (isOccupied(kps[i].pt)) continue;
        glm::vec3 dir = R * glm::vec3((float)((kps[i].pt.x - cx) / fx),
                                      (float)((kps[i].pt.y - cy) / fy), 1.0f);
        float denom = glm::dot(n, dir);
        float t = (std::fabs(denom) < 1e-6f) ? -1.f : glm::dot(n, cc - camCenter) / denom;
        if (t <= 0.f) {
            // Off-wall feature: the plane path discards it. With a valid depth calibration, place it
            // radially at its MiDaS-derived camera-axis depth instead — the omnidirectional coverage
            // that makes the surrounding "sphere". Skip (as before) when depth is unavailable.
            if (!depthFit.ok) continue;
            t = depthFit.depthFor(sampleInvDepth(kps[i].pt.x, kps[i].pt.y));
            if (t <= 0.f) continue;                    // off-map, behind the camera, or at infinity
            // Reject MiDaS outliers: keep radii within a sane band around the wall distance so a
            // single bad depth pixel can't scatter a point to infinity.
            if (t < 0.1f * wallZ || t > 10.f * wallZ) continue;
        }
        glm::vec3 P = camCenter + t * dir;
        if (outlineRejectsLocked(cv::Point3f(P.x, P.y, P.z))) continue;   // on the wall, off the surface
        // P is already in the doodle object frame. For standalone that is the centred
        // SphereSLAM page frame; storing it verbatim is the frame-preservation contract.
        if (moveTo[i] >= 0) {   // in place: seen once again, at where this frame puts it
            mMapPoints3D[(size_t)moveTo[i]] = cv::Point3f(P.x, P.y, P.z);
            mMapConfidence[(size_t)moveTo[i]] = 0.1f;
            occupy(kps[i].pt);
            continue;
        }
        mMapPoints3D.push_back(cv::Point3f(P.x, P.y, P.z));
        mMapConfidence.push_back(0.1f);
        mMapObs.push_back(1);
        mMapDescriptors.push_back(descs.row((int)i));
        occupy(kps[i].pt);
        mapMutated = true;
        ++added;
    }

    // Co-register the map to the doodle anchor (same object frame as the points above) and
    // record the camera these points were back-projected with -- the live camera of this lock, the
    // one the PnP solved with, not the doodle's capture camera.
    memcpy(mMapAnchorMatrix, mDoodleAnchorMatrix, 16 * sizeof(float));
    mMapIntrinsics[0]=(float)fx; mMapIntrinsics[1]=(float)fy; mMapIntrinsics[2]=(float)cx; mMapIntrinsics[3]=(float)cy;
    if (mapMutated) mMapRevision.fetch_add(1, std::memory_order_relaxed);
    if (added > 0) LOGI("Map build: +%d pts (map now %zu)", added, mMapPoints3D.size());
    return true;
}

bool MobileGS::posesAgree(const glm::mat4& a, const glm::mat4& b) {
    const glm::mat4 ia = glm::inverse(a), ib = glm::inverse(b);
    const float dist = std::max(0.1f, glm::length(glm::vec3(b[3])));
    if (!(glm::length(glm::vec3(ia[3]) - glm::vec3(ib[3])) < kSamePoseShift * dist)) return false;
    const glm::mat3 d = glm::transpose(glm::mat3(a)) * glm::mat3(b);
    return (d[0][0] + d[1][1] + d[2][2] - 1.0f) * 0.5f > kSamePoseCos;
}

bool MobileGS::rayOnPlane(const glm::mat4& camFromFp, const glm::mat4& fpFromPlane, const cv::Point2f& px,
                          float fx, float fy, float cx, float cy, glm::vec3& out) {
    if (!(fx > 0.0f) || !(fy > 0.0f)) return false;
    const glm::mat4 fpFromCam = glm::inverse(camFromFp);
    const glm::vec3 c(fpFromCam[3]);
    const glm::vec3 dir = glm::mat3(fpFromCam) * glm::vec3((px.x - cx) / fx, (px.y - cy) / fy, 1.0f);
    const glm::vec3 n(fpFromPlane[2]), o(fpFromPlane[3]);
    const float denom = glm::dot(n, dir);
    if (!(std::fabs(denom) > 1e-6f)) return false;
    const float t = glm::dot(n, o - c) / denom;
    if (!(t > 0.0f)) return false;
    out = c + t * dir;
    return std::isfinite(out.x) && std::isfinite(out.y) && std::isfinite(out.z);
}

void MobileGS::tryUpdateDoodle(const cv::Mat& grayClean,
                                    const std::vector<cv::KeyPoint>* preKps,
                                    const cv::Mat* preDescs) {
    // Every early return below leaves a reason behind. "Not run" is the default and is distinct
    // from every real outcome, so a channel reading kCorrobNotRun means the attempt never reached
    // the decision — not that the decision was negative.
    mCorrobGate.store(kCorrobNotRun, std::memory_order_relaxed);
    // Same rule for the grow verdict: an attempt that returns before the promotion block (no
    // artwork, empty frame, descriptor mismatch) must not leave the previous attempt's verdict up.
    mGrowOutcome.store(kGrowNotRun, std::memory_order_relaxed);
    cv::Mat artDescs;
    std::vector<cv::Point2f> artPts2d;
    int artImgW = 0, artImgH = 0;
    cv::Mat bareDescs;                   // the clean-wall photo's features: the exclusion list's source
    std::vector<cv::Point3f> barePts;
    std::vector<TargetSet> targetSets;   // snapshot; matched below, folded back under the generation check
    long artGeneration = 0;
    bool havePlacement = false;
    float fpFromDesign[16];
    float designHalfW = 0.0f, designHalfH = 0.0f;
    float camFromFp[16];
    // The camera camFromFp was solved with (the live frame's), published with the pose. The gated
    // match projects design features into THIS live frame, so it needs that camera -- the
    // doodle's capture intrinsics describe a different image.
    float pnpFx = 0.0f, pnpFy = 0.0f, pnpCx = 0.0f, pnpCy = 0.0f;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (mArtworkDescriptors.empty()) {
            // No design registered at all — updatePaintingGuide has never fired for this project.
            mCorrobGate.store(kCorrobNoArtwork, std::memory_order_relaxed);
            return;
        }
        artDescs = mArtworkDescriptors;
        artPts2d = mArtworkKeypoints2D;
        targetSets = mTargetSets;
        // Bare wall is the clean-wall photo only. The Doodle (and its close-ups) is for reloc; with no
        // clean-wall photo there is no exclusion list.
        cleanWallExclusionLocked(bareDescs, barePts);
        artImgW = mArtworkImageW;
        artImgH = mArtworkImageH;
        artGeneration = mArtworkGeneration;
        havePlacement = mHasDesignPlacement;
        memcpy(fpFromDesign, mDesignFpFromDesign, 16 * sizeof(float));
        designHalfW = mDesignHalfW;
        designHalfH = mDesignHalfH;
        memcpy(camFromFp, mPnpCamFromFpWorld, 16 * sizeof(float));
        pnpFx = mPnpIntrinsics[0]; pnpFy = mPnpIntrinsics[1];
        pnpCx = mPnpIntrinsics[2]; pnpCy = mPnpIntrinsics[3];
    }
    if (grayClean.empty()) return;

    // Detect on the CLEAN frame (the real wall incl. any new paint — overlays are GL-only, never in
    // this CV frame) and match against the ARTWORK base: a clean feature corroborates the target only
    // if it matches what the artwork expects. This is the validator for the upcoming self-grow.
    //
    // Reuse the caller's detection when it is usable: the reloc thread has already run the detector
    // over this identical frame, and with SuperPoint that is a whole ONNX forward pass. A descriptor
    // type mismatch can't knnMatch against the artwork anyway, so that case re-detects.
    std::vector<cv::KeyPoint> localKps; cv::Mat localDescs;
    const bool reuse = preKps && preDescs && !preDescs->empty() && preDescs->type() == artDescs.type() &&
        preDescs->cols == artDescs.cols;
    if (!reuse) {
        bool sp = mSuperPoint.isLoaded() && (artDescs.type() == CV_32F);
        if (sp && !mSuperPoint.detect(grayClean, localKps, localDescs)) sp = false;
        if (!sp) mFeatureDetector->detectAndCompute(grayClean, cv::noArray(), localKps, localDescs);
    }
    const std::vector<cv::KeyPoint>& kps = reuse ? *preKps : localKps;
    const cv::Mat& descs = reuse ? *preDescs : localDescs;
    if (descs.empty() || descs.type() != artDescs.type() || descs.cols != artDescs.cols) return;

    // IMPLEMENTATION.md 4.5 — is the SPATIALLY-CONSTRAINED match available for this frame?
    //
    // Four things have to hold, and each missing one is a refusal rather than a guess:
    //  - the design's placement on the wall, pushed from Kotlin (setDesignPlacement);
    //  - a pose for THIS frame. mLastRelocReject is written by the attempt that just ran, a few
    //    lines above the call into here, so kRelocOk means mPnpCamFromFpWorld describes this frame
    //    and not some earlier lock. Predicting from a stale pose is precisely the failure the phase
    //    warns about, and it fails silently — the search looks in a confidently wrong place;
    //  - the artwork's 2D positions, one per descriptor row. A length mismatch means the two fell
    //    out of step and every prediction after that point would be another feature's;
    //  - the intrinsics the reloc PnP solved this pose with (the live frame's camera; zero when it
    //    fell back to the coarse default because no real intrinsics were known).
    //
    // When any of them is missing this falls back to the global knnMatch below, which is exactly
    // pre-Phase-4 behaviour.
    // Decomposed rather than written as one boolean, so the channel can say WHICH precondition
    // failed. All four produce an identical observable otherwise — the counters read -1 and the
    // overlay shows a dash — and they call for entirely different responses: "place the design",
    // "aim at the registered wall", "re-create the target", "this is a bug".
    const int gateReason =
        !havePlacement ? kCorrobNoPlacement
        : (mLastRelocReject.load(std::memory_order_relaxed) != kRelocOk) ? kCorrobNoPose
        : ((int)artPts2d.size() != artDescs.rows || artImgW <= 0 || artImgH <= 0) ? kCorrobBad2d
        : (!(pnpFx > 0.0f) || !(pnpFy > 0.0f)) ? kCorrobNoIntrinsics
        : kCorrobGated;
    mCorrobGate.store(gateReason, std::memory_order_relaxed);
    const bool gated = gateReason == kCorrobGated;

    std::vector<GatedMatch> setMatches;   // one per target set, empty unless gated
    std::vector<char> hit(artDescs.rows, 0);
    std::vector<char> observed(artDescs.rows, 0);   // predicted visible AND had a real ratio test
    std::vector<int> hitQuery(artDescs.rows, -1);   // the live keypoint that corroborated feature a
    std::vector<int> validQuery;   // clean keypoints that corroborate the artwork (self-grow candidates)
    int matched = 0;
    int predicted = -1;            // -1 = no gated attempt ran; 0 is a real reading
    int loneSkips = -1;            // likewise: 0 skips is a measurement, not an absence
    float radiusPx = -1.0f;

    if (gated) {
        // camera_from_design = camera_from_doodleWorld * doodleWorld_from_design. Both are
        // column-major, which is glm's layout, so make_mat4 is a reinterpretation and not a
        // transpose. The right-hand factor is the SAME composition Phi is classified with — see
        // setDesignPlacement — deliberately, so the two cannot disagree about where the design is.
        const glm::mat4 camFromDesign = glm::make_mat4(camFromFp) * glm::make_mat4(fpFromDesign);
        // Distance to the wall along the view axis: the design origin's depth in the camera frame.
        // OpenCV convention (+Z forward), because that matrix came out of solvePnP.
        const float wallDistM = camFromDesign[3][2];
        const float focalPx = 0.5f * (pnpFx + pnpFy);
        // poseErrMm is unconditionally "not measured" here and that is not an oversight: the only
        // producer is DriftCostProbe, which needs a ground-truth pose and returns its own -1 sentinel
        // without one. The reprojection residual below is the drift signal that exists on this path.
        radiusPx = searchradius::pixels(
            searchradius::kRho, designHalfW, designHalfH, wallDistM, focalPx,
            /*poseErrMm=*/searchradius::kNotMeasured,
            /*reprojErrPx=*/mLastRelocReprojPx.load(std::memory_order_relaxed));

        KeypointGrid grid;
        grid.build(kps, radiusPx);

        // The exclusion list: the clean-wall photo's features, projected through this lock's pose.
        WallExclusion wallList;
        const WallExclusion* wallPtr = nullptr;
        if (bareDescs.rows > 0 && bareDescs.type() == descs.type() && bareDescs.cols == descs.cols &&
            (int)barePts.size() == bareDescs.rows) {
            const glm::mat4 camFromFpM = glm::make_mat4(camFromFp);
            wallList.descs = bareDescs;
            for (int r = 0; r < bareDescs.rows; ++r) {
                const glm::vec4 pc = camFromFpM * glm::vec4(barePts[(size_t)r].x, barePts[(size_t)r].y, barePts[(size_t)r].z, 1.0f);
                if (!(pc.z > 1e-4f)) continue;
                const float u = pnpFx * pc.x / pc.z + pnpCx, v = pnpFy * pc.y / pc.z + pnpCy;
                if (!std::isfinite(u) || !std::isfinite(v)) continue;
                if (u < 0 || v < 0 || u > (float)grayClean.cols || v > (float)grayClean.rows) continue;
                wallList.uv.emplace_back(u, v);
                wallList.row.push_back(r);
            }
            wallPtr = &wallList;
        }

        // Shift for the baseline: 30% of the design's half-extent at least, and three search radii.
        const float radiusM = radiusPx * std::max(wallDistM, 0.05f) / focalPx;
        const float shiftXm = std::max(0.3f * designHalfW, 3.0f * radiusM);
        const float shiftYm = std::max(0.3f * designHalfH, 3.0f * radiusM);
        const float frameW = (float)grayClean.cols;
        const float frameH = (float)grayClean.rows;
        GatedMatch pm;
        gatedMatchWithBaseline(artDescs, artPts2d, artImgW, artImgH, kps, descs, grid, camFromDesign,
                               designHalfW, designHalfH, pnpFx, pnpFy, pnpCx, pnpCy,
                               radiusPx, frameW, frameH, kCorrobLoweRatio, shiftXm, shiftYm,
                               pm, &validQuery, wallPtr);
        hit = std::move(pm.hit); observed = std::move(pm.observed); hitQuery = std::move(pm.hitQuery);
        matched = pm.matched; predicted = pm.predicted; loneSkips = pm.loneSkips;
        const int loneCandidateSkips = pm.loneSkips;
        // The filters' targets look at the same live keypoints, through the same pose.
        setMatches.resize(targetSets.size());
        for (size_t si = 0; si < targetSets.size(); ++si) {
            const TargetSet& ts = targetSets[si];
            if (ts.descs.empty() || ts.descs.type() != descs.type() || ts.descs.cols != descs.cols ||
                (int)ts.pts.size() != ts.descs.rows) continue;
            gatedMatchWithBaseline(ts.descs, ts.pts, artImgW, artImgH, kps, descs, grid, camFromDesign,
                                   designHalfW, designHalfH, pnpFx, pnpFy, pnpCx, pnpCy,
                                   radiusPx, frameW, frameH, kCorrobLoweRatio, shiftXm, shiftYm,
                                   setMatches[si], nullptr, wallPtr);
        }
        if (loneCandidateSkips > 0) {
            LOGI("Corroboration (gated): r=%.1fpx predicted=%d matched=%d lone-candidate skips=%d",
                 radiusPx, predicted, matched, loneCandidateSkips);
        }
    } else {
        // Pre-Phase-4 global search: every frame descriptor against every artwork descriptor, no
        // prior, tight ratio. Note the direction is the opposite of the gated path's — here each
        // FRAME keypoint asks which design feature it is, because there is no predicted location to
        // ask the question the other way round.
        cv::Ptr<cv::DescriptorMatcher>& matcher = (descs.type() == CV_32F) ? mL2Matcher : mMatcher;
        std::vector<std::vector<cv::DMatch>> matches;
        matcher->knnMatch(descs, artDescs, matches, 2);
        for (auto& m : matches) {
            if (m.size() < 2) continue;
            if (m[0].distance < kRelocLoweRatio * m[1].distance) {
                int a = m[0].trainIdx;
                if (a >= 0 && a < (int)hit.size() && !hit[a]) { hit[a] = 1; matched++; }
                validQuery.push_back(m[0].queryIdx);
            }
        }
    }

    // IMPLEMENTATION.md 4.6 — publish what the match actually did. Only the gated path writes these:
    // the global path measures a different quantity (the whole design, framing included) and
    // reporting its numbers in the same channels would make the two look comparable.
    if (gated) {
        mCorrobPredicted.store(predicted, std::memory_order_relaxed);
        mCorrobMatched.store(matched, std::memory_order_relaxed);
        mCorrobLoneSkips.store(loneSkips, std::memory_order_relaxed);
        mCorrobSearchRadiusPx.store(radiusPx, std::memory_order_relaxed);
    }

    // Fold this attempt's hits into the running corroboration counts, under the generation check —
    // the artwork may have been replaced while the match ran.
    //
    // GATED ATTEMPTS ONLY. The fallback branch above is the pre-Phase-4 global search: an
    // unconstrained descriptor match with no geometric agreement behind it, and feeding a signal
    // that never decays from a match that was never localized is how a monotone counter saturates
    // on noise. A gated hit means the wall shows this design feature within a few pixels of where
    // the design says it should be AND wins the ratio test among its neighbours; that is a
    // materially stronger claim, and it is the only one allowed to move progress.
    int everCorroborated = -1;
    if (gated) {
        std::lock_guard<std::mutex> lock(mMutex);
        if (mArtworkGeneration == artGeneration &&
            mArtworkCorroborated.size() == (size_t)artDescs.rows) {
            everCorroborated = 0;
            for (size_t si = 0; si < setMatches.size() && si < mTargetSets.size(); ++si) {
                TargetSet& ts = mTargetSets[si];
                const GatedMatch& sm = setMatches[si];
                if (sm.hit.size() != ts.corrob.size()) continue;   // never matched (type mismatch) or replaced
                for (size_t r = 0; r < ts.corrob.size(); ++r) {
                    uint8_t& c = ts.corrob[r];
                    if (sm.hit[r]) { if (c < kCorrobConfirmations) ++c; }
                    else if (sm.observed[r]) c = (c >= kCorrobConfirmations) ? (uint8_t)(kCorrobConfirmations - 1) : 0;
                }
            }
            if (mArtworkPromoted.size() != (size_t)artDescs.rows) mArtworkPromoted.assign(artDescs.rows, 0);
            // Paint-mark promotion rewrites the reloc set just as self-grow does, so it answers to the
            // same switch AND the same trust gate (inlier ratio and spread of THIS pose). It used to
            // run ahead of both: switching self-grow off did not stop it, and a clustered, badly
            // rotated lock could confirm design features at wrong positions and have them saved
            // for good. Counting toward progress is unaffected; only the promotion is gated.
            const bool paintTrusted = mSelfGrowEnabled.load(std::memory_order_relaxed) &&
                growTrusted(mPnpInlierCount.load(std::memory_order_relaxed),
                            mPnpMatchCount.load(std::memory_order_relaxed), mPnpInlierSpread);
            const bool canPromote = paintTrusted && (mPaintDescriptors.empty() ||
                (mPaintDescriptors.type() == artDescs.type() && mPaintDescriptors.cols == artDescs.cols));
            const glm::mat4 fpFromDesignM = glm::make_mat4(fpFromDesign);
            for (int a = 0; a < artDescs.rows; ++a) {
                uint8_t& c = mArtworkCorroborated[(size_t)a];
                // CONSECUTIVE confirmations: a feature that was predicted in view, tested, and NOT
                // matched drops back to zero until confirmed. Counting hits ever let two chance
                // matches on bare wall, hundreds of attempts apart, mark a feature painted for good.
                // Once confirmed it stays (progress is cumulative); only unconfirmed ones reset.
                // Progress is what the wall shows NOW: a confirmed feature that is looked for in view and
                // not found stops counting (one level down), and is confirmed again by new hits. Unobserved
                // features (out of view, no pose) keep their count.
                if (hit[a]) { if (c < kCorrobConfirmations) ++c; }
                else if (observed[a]) c = (c >= kCorrobConfirmations) ? (uint8_t)(kCorrobConfirmations - 1) : 0;
                if (c >= kCorrobConfirmations) ++everCorroborated;
                // Teleological promotion: a confirmed design feature is paint on the wall, at the
                // place the design put it. It joins the reloc reference set (see kMaxPaintMarks).
                if (c >= kCorrobConfirmations && !mArtworkPromoted[(size_t)a] && canPromote &&
                    mPaintPoints3D.size() < kMaxPaintMarks) {
                    // Stored where the camera SAW the feature (its ray through this lock's pose, on the
                    // design's plane), with the descriptor seen there. The design only validates it: a
                    // mark stored where the design says, while the paint is 3 cm away, drags every later
                    // lock towards the drawing.
                    const int q = hitQuery[(size_t)a];
                    glm::vec3 X(0.0f);
                    if (q < 0 || q >= (int)kps.size() || q >= descs.rows || descs.cols != artDescs.cols ||
                        descs.type() != artDescs.type() ||
                        !rayOnPlane(glm::make_mat4(camFromFp), fpFromDesignM, kps[(size_t)q].pt,
                                    pnpFx, pnpFy, pnpCx, pnpCy, X)) continue;   // not promoted: try again
                    bool dup = false;   // re-registered artwork re-confirms the same paint
                    for (const auto& p : mPaintPoints3D)
                        if (std::abs(p.x - X.x) < 0.005f && std::abs(p.y - X.y) < 0.005f &&
                            std::abs(p.z - X.z) < 0.005f) { dup = true; break; }
                    if (!dup) {
                        mPaintPoints3D.emplace_back(X.x, X.y, X.z);
                        mPaintDescriptors.push_back(descs.row(q));
                    }
                    mArtworkPromoted[(size_t)a] = 1;
                }
            }
        }
    }

    // Progress and confidence both come from the descriptor corroboration.
    //
    // The two channels have DIFFERENT denominators now, which is the point of Phase 4/5b.
    //
    // PROGRESS is cumulative over the whole design: how much of the artwork the wall has ever
    // answered for. It has to be cumulative because the gated match only ever looks at the part of
    // the design in frame, so an instantaneous ratio would measure where the artist is standing. It
    // is also what getPaintingProgress() already promises — hours, roughly monotonic, never decayed.
    //
    // CONFIDENCE is instantaneous over the predicted-visible set: of the design features the current
    // pose says should be in view, how many does the wall back right now. A close-up of one corner
    // is no longer capped by framing rather than by agreement (5b.1).
    //
    // Both channels switch definition on `havePlacement`, NOT on `gated`. A design placement is
    // stable across frames while a lock is not, so keying on the lock would flip progress between
    // two different measurements every time the artist looked away and back — two definitions
    // alternating in one readout is worse than either alone.
    {
        // The feature count is always published on its own channel. It is also the headline
        // progress ONLY when there is no area grid to measure with (updatePaintGrid owns
        // mPaintingProgress whenever a placed design has a grid).
        bool gridActive;
        { std::lock_guard<std::mutex> lock(mMutex); gridActive = mGrid.cols > 0 && havePlacement; }
        float featureProgress = -1.0f;
        if (havePlacement) {
            // Phase 4 is active for this project. A tick with no lock publishes nothing and leaves
            // the last value standing, because the alternative is replacing a cumulative reading
            // with an instantaneous one from a different denominator.
            if (everCorroborated >= 0 && artDescs.rows > 0)
                featureProgress = (float)everCorroborated / (float)artDescs.rows;
        } else if (artDescs.rows > 0) {
            // No placement ever pushed: Phase 4 is off for this project and this is exactly the
            // pre-Phase-4 instantaneous whole-design ratio.
            featureProgress = (float)matched / (float)artDescs.rows;
        }
        if (featureProgress >= 0.0f) {
            mFeatureProgress.store(featureProgress, std::memory_order_relaxed);
            if (!gridActive) mPaintingProgress.store(featureProgress, std::memory_order_relaxed);
        }
    }
    const float pixels = mLastRelocPixelScore.load(std::memory_order_relaxed);
    if (pixels > kPixelUnmeasured) {
        // The alignment of the unpainted wall with the capture photo, where this attempt measured it.
        // Whichever of the two agrees more: a freshly painted patch not yet marked painted lowers the
        // pixel score of a right pose, and a bare wall lowers the design ratio.
        const float ratio = gated && predicted > 0 ? (float)matched / (float)predicted : 0.0f;
        mCorroborationConfidence.store(std::clamp(std::max(pixels, ratio), 0.0f, 1.0f), std::memory_order_relaxed);
    } else if (gated) {
        // 4.8: zero predicted-visible is "the artist is not looking at the design", NOT "the
        // wall does not corroborate it". Publishing 0.0 would be a measurement never taken.
        //
        // Note what this does and does not buy. PoseFusion cannot tell the two apart —
        // ArRenderer coerces the negative to 0f and CONF_FLOOR absorbs both, so `effConf` is
        // byte-identical either way. The value is entirely in the diagnostics and the eval CSV,
        // which is where E6 has to separate "looking away" from "looked, found nothing".
        mCorroborationConfidence.store(
            predicted > 0 ? (float)matched / (float)predicted : kCorroborationUnmeasured,
            std::memory_order_relaxed);
    } else if (!havePlacement && artDescs.rows > 0) {
        mCorroborationConfidence.store((float)matched / (float)artDescs.rows,
                                       std::memory_order_relaxed);
    } else {
        // Placement exists but this attempt had no pose to predict from. That is an attempt
        // that ran and produced no usable measurement, which is precisely what the decay is
        // for — the last reading is getting stale, and saying so beats repeating it.
        decayCorroboration();
    }

    // --- Teleological self-grow (opt-in) ---------------------------------------------------------
    // Promote validated NEW marks into the live reloc doodle so it self-grows from real painting
    // that matches the target — surviving the original marks being painted over. Depth-free: each new
    // feature is placed on the wall plane via the current relocalized pose. Guarded hard (fresh +
    // confident relock, gatekeeper-validated, capped, deduped) and RANSAC in the reloc PnP is the
    // backstop, but it still mutates the authoritative set, so it only runs when the app has enabled
    // it (its persisted setting, default on; see MobileGS.h).
    if (!mSelfGrowEnabled.load(std::memory_order_relaxed)) {
        mGrowOutcome.store(kGrowDisabled, std::memory_order_relaxed);
        return;
    }
    if (validQuery.empty()) {
        mGrowOutcome.store(kGrowNoCandidates, std::memory_order_relaxed);
        return;
    }

    // pnpMatches, not `matches`: that name used to be the knnMatch result vector in this scope, and
    // although Phase 4 moved it inside the global-fallback branch the reason to keep them apart
    // stands — one counts descriptor correspondences, the other counts the PnP's.
    cv::Matx33d R; cv::Vec3d t; double fx, fy, cx, cy; int inliers; int pnpMatches; long seq;
    float spread = kPromotionNotMeasured; bool trusted = false;
    std::vector<cv::Point3f> wall;
    uint64_t growDoodleGeneration = 0;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        growDoodleGeneration = mDoodleGeneration;
        seq = mPnpResultSeq.load(std::memory_order_relaxed);
        if (seq == mLastGrowSeq) {                // no fresh relock this tick — pose would be stale
            mGrowOutcome.store(kGrowStaleSeq, std::memory_order_relaxed);
            return;
        }
        inliers = mPnpInlierCount.load(std::memory_order_relaxed);
        pnpMatches = mPnpMatchCount.load(std::memory_order_relaxed);
        // camera_from_doodle-object, column-major (OpenCV camera frame). No backend/world
        // conversion happens here. For standalone SphereSLAM, the object frame is exactly the
        // centred KPM page frame, so every ray intersection below is written back in that frame.
        const float* M = mPnpCamFromFpWorld;
        R = cv::Matx33d(M[0], M[4], M[8], M[1], M[5], M[9], M[2], M[6], M[10]);
        t = cv::Vec3d(M[12], M[13], M[14]);
        // The validQuery keypoints are pixels of the LIVE frame and the pose is the one the PnP
        // solved with the live camera, so the back-projection ray uses that same camera.
        fx = mPnpIntrinsics[0]; fy = mPnpIntrinsics[1];
        cx = mPnpIntrinsics[2]; cy = mPnpIntrinsics[3];
        wall = mWallKeypoints3D;
        // 3.2 — read ONCE and reuse, rather than evaluating the same predicate on both sides of the
        // lock as this did before. With a third input that moves per attempt, the reloc thread can
        // rewrite it between the two calls, which opens a window where the seq is claimed and the
        // promotion then refused — or, worse, the reverse.
        spread = mLastRelocInlierSpread.load(std::memory_order_relaxed);
        trusted = growTrusted(inliers, pnpMatches, spread);
        if (trusted) mLastGrowSeq = seq;          // claim it (yield or not)
    }
    if (!trusted || fx <= 0 || fy <= 0 || wall.size() < 12) {
        // Split so "the gate refused this pose" is distinguishable from "there is nothing to grow
        // onto". The first is tuning (E5 sets MIN_INLIER_SPREAD), the second a capture problem.
        // There is no "full" any more: at the grown-row cap the least recently seen rows give way.
        mGrowOutcome.store(!trusted ? kGrowUntrusted : kGrowNoGeometry, std::memory_order_relaxed);
        return;
    }

    // Wall plane (n·X = pdist) in the doodle frame, fit to the existing marks.
    //
    // Do NOT require pdist>0. The legacy ARCore doodle lives in capture-camera coordinates and
    // naturally puts a wall in front of the origin, but the standalone SphereSLAM fingerprint is a
    // CENTERED WALL frame by design: all canonical page points lie on z=0, so its valid wall plane
    // passes exactly through the object-frame origin. Ray/plane intersection below only requires
    // that the CAMERA centre not lie on the wall and that the ray not be parallel to it.
    cv::Mat data((int)wall.size(), 3, CV_32F);
    for (int i = 0; i < (int)wall.size(); ++i) {
        data.at<float>(i,0) = wall[i].x; data.at<float>(i,1) = wall[i].y; data.at<float>(i,2) = wall[i].z;
    }
    cv::PCA pca(data, cv::Mat(), cv::PCA::DATA_AS_ROW);
    cv::Vec3d n(pca.eigenvectors.at<float>(2,0), pca.eigenvectors.at<float>(2,1), pca.eigenvectors.at<float>(2,2));
    cv::Vec3d cen(pca.mean.at<float>(0,0), pca.mean.at<float>(0,1), pca.mean.at<float>(0,2));
    // A degenerate plane fit is the same class of refusal as degenerate intrinsics: there is
    // nothing to project promotions onto.
    double nn = cv::norm(n);
    if (nn < 1e-6) { mGrowOutcome.store(kGrowNoGeometry, std::memory_order_relaxed); return; }
    n /= nn;
    double pdist = n.dot(cen); if (pdist < 0) { n = -n; pdist = -pdist; }
    if (!std::isfinite(pdist)) {
        mGrowOutcome.store(kGrowNoGeometry, std::memory_order_relaxed);
        return;
    }

    // fp_from_cam = [R^T | -R^T t]: camera centre and per-pixel ray in the doodle frame.
    cv::Matx33d Rt = R.t();
    cv::Vec3d C = -(Rt * t);
    double nDotC = n.dot(C);

    std::vector<cv::Point3f> newPts; cv::Mat newDescs;
    for (int q : validQuery) {
        if (q < 0 || q >= (int)kps.size()) continue;
        cv::Point2f p = kps[q].pt;
        cv::Vec3d dir = Rt * cv::Vec3d((p.x - cx) / fx, (p.y - cy) / fy, 1.0);
        double denom = n.dot(dir);
        if (std::abs(denom) < 1e-6) continue;
        double lambda = (pdist - nDotC) / denom;
        if (lambda <= 0) continue;                // intersection behind the camera
        cv::Vec3d X = C + lambda * dir;
        cv::Point3f Xp((float)X[0], (float)X[1], (float)X[2]);
        bool dup = false;
        for (const auto& w : wall)
            if (std::abs(w.x-Xp.x) < 0.01f && std::abs(w.y-Xp.y) < 0.01f && std::abs(w.z-Xp.z) < 0.01f) { dup = true; break; }
        // Several design features can be won by the same live keypoint, so dedupe within this batch
        // as well as against the stored wall.
        if (!dup)
            for (const auto& w : newPts)
                if (std::abs(w.x-Xp.x) < 0.01f && std::abs(w.y-Xp.y) < 0.01f && std::abs(w.z-Xp.z) < 0.01f) { dup = true; break; }
        if (dup) continue;
        newPts.push_back(Xp);
        newDescs.push_back(descs.row(q));
        if (newPts.size() >= 30) break;           // cap per relock
    }
    if (newPts.empty()) {
        // Candidates existed and every one of them was dropped: back-projected behind the camera,
        // or deduplicated against a mark already stored.
        mGrowOutcome.store(kGrowNoNewPoints, std::memory_order_relaxed);
        return;
    }

    size_t promoted = 0, wallNow = 0;
    int outsideN = 0, insideN = 0, bandN = 0;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        // The points above were solved against the doodle of growDoodleGeneration; if it was
        // replaced or cleared while this ran they are in the OLD wall's frame and must not be
        // appended to the new one.
        if (growDoodleGeneration != mDoodleGeneration) {
            mGrowOutcome.store(kGrowStaleSeq, std::memory_order_relaxed);
            return;
        }
        if (mWallDescriptors.type() != newDescs.type() || mWallDescriptors.cols != newDescs.cols) {
            // The artwork was described in another type than the wall doodle (it was registered
            // against an earlier doodle): nothing it corroborates can join this one. Reported as
            // itself, not as "no geometry"; the host re-registers the design when it sees it.
            mGrowOutcome.store(kGrowTypeMismatch, std::memory_order_relaxed);
            return;
        }
        // The grown rows are capped (a memory guard), but growth never stops: past the cap, the grown
        // rows the locks have gone longest without seeing -- paint since covered, clutter, a mark
        // from an angle never revisited -- make room. The captured Doodle is never evicted.
        const size_t base = std::min(mDoodleBaseCount, mWallKeypoints3D.size());
        const size_t grownNow = mWallKeypoints3D.size() - base;
        const size_t take = std::min(newPts.size(), kMaxGrownRows);
        if (grownNow + take > kMaxGrownRows) evictLeastSeenGrownLocked(grownNow + take - kMaxGrownRows);
        const long seqNow = mPnpResultSeq.load(std::memory_order_relaxed);
        if (mWallLastSeen.size() != mWallKeypoints3D.size()) mWallLastSeen.resize(mWallKeypoints3D.size(), seqNow);
        // IMPLEMENTATION.md 3.4 — classify each promotion candidate with Φ, HERE, at promotion time.
        //
        // Until this landed every promoted mark was tagged BAND: correct as a refusal (an
        // unclassified feature must never join the backbone) but it meant self-grow could not
        // enlarge F_out at all, which is most of what self-grow is for. The placement Phase 4
        // pushed for the corroboration search is the same matrix Φ needs, so the classification is
        // now available at exactly the moment a point is being written into the authoritative map.
        //
        // No placement means no answer, and no answer still means BAND. That is not a fallback to
        // the old behaviour by accident — it is the same refusal, for the same reason.
        const bool canClassify = mHasDesignPlacement && mDesignHalfW > 0.0f && mDesignHalfH > 0.0f;
        int promotedOutside = 0, promotedInside = 0, promotedBand = 0;
        for (size_t i = 0; i < take; ++i) {
            mWallKeypoints3D.push_back(newPts[i]);
            mWallDescriptors.push_back(newDescs.row((int)i));
            mWallLastSeen.push_back(seqNow);
            // Keep the partition 1:1 with the points it indexes, or the reloc filter silently
            // switches itself off (its length check fails) and the whole map goes back to being
            // undifferentiated.
            if (!mWallRegions.empty()) {
                const uint8_t region = canClassify
                    ? classifyInDoodleFrame(mDesignFpFromDesign, mDesignHalfW, mDesignHalfH,
                                                 newPts[i])
                    : kRegionBand;
                // 3.5 — an INSIDE promotion is wet paint: it sits under the artwork and is going to
                // change again as the artist works over it. Whether those should EXPIRE is 3.5's
                // open half, and IMPLEMENTATION.md is explicit that it be decided from E5's result
                // rather than in advance — so nothing here invents a lifetime.
                if (region == kRegionOutside) ++promotedOutside;
                else if (region == kRegionInside) ++promotedInside;
                else ++promotedBand;
                // Tagged OUTSIDE whatever Φ said (the counts above still report it). These are LIVE
                // features the wall has just corroborated against the design, placed where they were
                // SEEN: the very paint the teleological loop wants relocalization to use. Tagged
                // INSIDE/BAND, as their position under the artwork would have it, the covered-mark
                // rule would drop them once their cell reads painted -- which it already does.
                mWallRegions.push_back(kRegionOutside);
            }
        }
        // Snapshot inside the lock: these feed a log line below, and reading the containers after
        // the guard released races a concurrent restoreWallDoodleMetric on the JNI thread.
        promoted = take;
        wallNow = mWallKeypoints3D.size();
        outsideN = promotedOutside; insideN = promotedInside; bandN = promotedBand;
    }
    mGrowOutcome.store(kGrowPromoted, std::memory_order_relaxed);
    LOGI("Teleological self-grow: promoted %zu marks (wall now %zu; F_out +%d, F_in +%d, band +%d)",
         promoted, wallNow, outsideN, insideN, bandN);
}
void MobileGS::setTrackingPoseValid(bool valid) { mHasTrackingPose.store(valid, std::memory_order_relaxed); }

void MobileGS::destroy() {
    mRelocRunning = false;
    {
        std::lock_guard<std::mutex> lock(mRelocMutex);
        mRelocCv.notify_all();
    }
    if (mRelocThread.joinable()) mRelocThread.join();
    {
        std::lock_guard<std::mutex> lock(mDistortionMutex);
        mDistortionRunning = false;
        mDistortionRequested = false;
        mDistortionPendingLive.release();
        mDistortionPendingCanonical.release();
    }
    mDistortionCv.notify_all();
    if (mDistortionThread.joinable()) mDistortionThread.join();
    mFilterCancel.store(true, std::memory_order_relaxed);
    joinFilterBuild();
}

void MobileGS::setViewportSize(int w, int h) {
    // No stored screen size is read by anything in this engine (see the declaration's comment).
    // Called infrequently (surface/config changes), so an every-call log is fine here, unlike the
    // per-frame updateCamera/updateDeviceMotion no-ops.
    (void)w;
    (void)h;
    LOGE("setViewportSize(%d, %d) is a no-op: no viewport-dependent state in this engine reads it.",
         w, h);
}
void MobileGS::setRelocEnabled(bool e) { mRelocEnabled = e; }

void MobileGS::setMappingPaused(bool paused) {
    // No-op: there is no gaussian-splat mapper in this engine for this to pause, so no work is
    // actually gated by this flag. Called infrequently (UI pause/resume), so an every-call log is
    // fine here, matching setStageEnabled's pattern.
    LOGE("setMappingPaused(%d) is a no-op: this engine has no mapper for it to pause.",
         paused ? 1 : 0);
}

void MobileGS::setEvalRngSeed(long long seed) { mEvalRngSeed.store(seed, std::memory_order_relaxed); }

void MobileGS::setEvalSyncReloc(bool enabled, int everyN) {
    // Floored at 1. Zero would divide by zero in the cadence test; negative would make `n % everyN`
    // never zero, so the mode would be "on" and silently never relocalize -- which on a replay looks
    // exactly like relocalization being broken, and would be blamed on whatever parameter the run
    // was varying.
    mEvalSyncEveryN.store(std::max(1, everyN), std::memory_order_relaxed);
    // Reset on the transition, not only on enable: two runs in one process must start their cadence
    // from the same phase, or "every 5th frame" means a different five frames per run and the
    // determinism this exists to provide is not there.
    mEvalSyncFrameCounter.store(0, std::memory_order_relaxed);
    mEvalSyncReloc.store(enabled, std::memory_order_relaxed);
    LOGI("Eval sync-reloc %s (every %d frames)", enabled ? "ON" : "off", std::max(1, everyN));
}
// Called with mMutex held by every path that REPLACES or CLEARS the stored wall doodle.
//
// 1. The doodle generation advances, so a solve already in flight against the previous
//    doodle (runRelocPass snapshots it at the start and re-checks under this same mutex before
//    publishing) is dropped instead of latched as if it described the new wall.
// 2. The last PnP result was solved against the OLD doodle. Left behind, a re-capture would hand
//    Kotlin the old wall's pose with a seq it may not have consumed yet (PoseFusion cold-snapping the
//    new anchor onto the old fix). Back to "no relock": identity pose, zero counts. The seq is
//    deliberately NOT rewound -- it stays monotonic so a consumer holding the old value can never
//    mistake a later, genuine result for one it has already seen. Zero inliers/matches also make any
//    consumer that does treat the stale seq as new reject it (ratio 0 < MIN_INLIER_RATIO).
// 3. The reject code returns to "no relock against the current doodle": a leftover kRelocOk
//    would tell the corroboration pass that the (now identity) pose describes the current frame.
void MobileGS::invalidateRelocResultLocked() {
    static const float kIdentity16[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    ++mDoodleGeneration;
    memcpy(mPnpCamFromFpWorld, kIdentity16, 16 * sizeof(float));
    memcpy(mPnpSolveView, kIdentity16, 16 * sizeof(float));
    memset(mPnpIntrinsics, 0, 4 * sizeof(float));
    mPnpInlierCount.store(0, std::memory_order_relaxed);
    mPnpMatchCount.store(0, std::memory_order_relaxed);
    mPnpPaintInliers.store(0, std::memory_order_relaxed);
    mPnpInlierSpread = -1.0f;
    mPnpPublishTime = {};   // the latched result is gone: nothing about it is "fresh"
    mLastRelocReject.store(kRelocNoDoodle, std::memory_order_relaxed);
    mHasEdgesWorldFrame = false;   // edges-only input; a doodle (re)load or clear ends it
    mEdgeFixVotes = 0;   // a fix measured beside the old doodle is stale (the seq only ever climbs)
}

void MobileGS::restoreWallDoodle(const cv::Mat& d, const std::vector<cv::Point3f>& p) {
    std::lock_guard<std::mutex> lock(mMutex);
    invalidateRelocResultLocked();
    mWallDescriptors = d.clone();
    mDoodleBaseCount = (size_t)mWallDescriptors.rows;
    mWallKeypoints3D = p;
    mWallLastSeen.assign(mWallKeypoints3D.size(), mPnpResultSeq.load(std::memory_order_relaxed));
    // This path carries no partition, and the previous doodle's must not survive onto it: the
    // bytes would index a different point set entirely. Empty = all backbone, as before Phase 2.
    mWallRegions.clear();
    // This path also carries no capture-view/anchor/canonical-patch co-registration -- unlike its
    // metric sibling below, which resets mHasDoodleView to false when passed a null
    // viewMatrix16 for exactly this reason. Without the same reset here, restoring a
    // descriptors-only doodle after a metric one left mHasDoodleView/
    // mDoodleAnchorMatrix/mWallPatch behind: runRelocPass would then rectify THIS wall's
    // live frames against the PREVIOUS wall's capture view, and getDoodleAnchor would hand
    // Kotlin the previous wall's anchor. Match clearWallDoodle's reset.
    static const float kIdentity16[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    memcpy(mDoodleAnchorMatrix, kIdentity16, 16 * sizeof(float));
    memset(mDoodleIntrinsics, 0, 4 * sizeof(float));
    mHasDoodleView = false;
    mWallPatch.release();
}
void MobileGS::restoreWallDoodleMetric(const cv::Mat& d, const std::vector<cv::Point3f>& p,
                                            const float* anchorMatrix16, const float* intrinsics4,
                                            const float* viewMatrix16,
                                            const std::vector<uint8_t>& regions) {
    std::lock_guard<std::mutex> lock(mMutex);
    // The canonical patch is a picture of THE wall this doodle describes. A different
    // doodle must not inherit the previous one's -- the distortion head would compare this
    // wall's live frames against another wall's marks and publish its matchability as confidence
    // -- so it is dropped exactly as restoreWallDoodle drops it, and the caller re-supplies
    // the new one (setWallPatch) after the restore. A RE-PUSH of the identical point set (the
    // Phase-2 repartition path, a standalone session re-seeding the same page) is the same wall,
    // and dropping its patch there would silently switch the head off for the rest of the
    // session; only the content decides, not the call.
    //
    // The stored set may also be that same doodle PLUS marks self-grow has appended since. The
    // Kotlin copy a repartition re-pushes is only the base, so it never equals the grown native set;
    // treat "the base is an exact prefix of what is stored" as the same doodle, keep the grown
    // tail (and the patch), and re-partition only the base. Without this the first design move
    // after any growth wiped the grown marks and silently switched the distortion head off.
    const size_t baseN = p.size();
    const bool growthOfSame = baseN > 0 && mWallKeypoints3D.size() > baseN &&
        d.rows == (int)baseN && d.cols == mWallDescriptors.cols && d.type() == mWallDescriptors.type() &&
        std::equal(p.begin(), p.end(), mWallKeypoints3D.begin()) &&
        cv::norm(d, mWallDescriptors.rowRange(0, (int)baseN), cv::NORM_INF) == 0.0;
    // The Doodle build installs in stages (the photo's own features, then the quick close-ups, then
    // all of them), each re-push the previous stage PLUS more rows. That is the same capture
    // growing, not a new wall: keep the self-grown tail behind it, and the partition already pushed
    // for the rows it shares (new rows read BAND until the next partition push).
    const size_t oldBase = std::min(mDoodleBaseCount, mWallKeypoints3D.size());
    const bool extensionOfSame = !growthOfSame && oldBase > 0 && (size_t)d.rows == p.size() &&
        p.size() > oldBase && d.cols == mWallDescriptors.cols && d.type() == mWallDescriptors.type() &&
        (size_t)mWallDescriptors.rows == mWallKeypoints3D.size() &&
        std::equal(p.begin(), p.begin() + (long)oldBase, mWallKeypoints3D.begin()) &&
        cv::norm(d.rowRange(0, (int)oldBase), mWallDescriptors.rowRange(0, (int)oldBase), cv::NORM_INF) == 0.0;
    cv::Mat useD = d;
    std::vector<cv::Point3f> useP = p;
    std::vector<uint8_t> useRegions = regions;
    if (extensionOfSame) {
        const size_t total = mWallKeypoints3D.size();
        if (total > oldBase) {
            cv::Mat merged = d.clone();
            merged.push_back(mWallDescriptors.rowRange((int)oldBase, (int)total).clone());
            useD = merged;
            useP.insert(useP.end(), mWallKeypoints3D.begin() + (long)oldBase, mWallKeypoints3D.end());
        }
        const bool oldRegions = mWallRegions.size() == total;
        if (regions.size() == p.size()) {
            if (oldRegions) useRegions.insert(useRegions.end(), mWallRegions.begin() + (long)oldBase, mWallRegions.end());
            else useRegions.insert(useRegions.end(), total - oldBase, kRegionOutside);
        } else if (oldRegions) {
            useRegions.assign(mWallRegions.begin(), mWallRegions.begin() + (long)oldBase);
            useRegions.insert(useRegions.end(), p.size() - oldBase, kRegionBand);
            useRegions.insert(useRegions.end(), mWallRegions.begin() + (long)oldBase, mWallRegions.end());
        } else {
            useRegions.clear();
        }
    }
    if (growthOfSame) {
        const size_t total = mWallKeypoints3D.size();
        cv::Mat merged = d.clone();
        merged.push_back(mWallDescriptors.rowRange((int)baseN, (int)total).clone());
        useD = merged;
        useP.insert(useP.end(), mWallKeypoints3D.begin() + baseN, mWallKeypoints3D.end());
        if (regions.size() == baseN) {
            useRegions = regions;
            if (mWallRegions.size() == total) useRegions.insert(useRegions.end(), mWallRegions.begin() + baseN, mWallRegions.end());
            else useRegions.insert(useRegions.end(), total - baseN, kRegionOutside);
        } else {
            useRegions.clear();
        }
    }
    const bool sameDoodle = growthOfSame || extensionOfSame || (p == mWallKeypoints3D && d.rows == mWallDescriptors.rows &&
        d.cols == mWallDescriptors.cols && d.type() == mWallDescriptors.type() &&
        (d.empty() || cv::norm(d, mWallDescriptors, cv::NORM_INF) == 0.0));
    if (!sameDoodle) mWallPatch.release();
    if (!sameDoodle && mGrid.cols > 0) mGridPredatesDoodle = true;
    // A re-push of the identical point set (repartition) keeps the standing result: the pose is still
    // in this doodle's frame. Any other content is a different wall -- or a different anchor and
    // view over the same points -- and the result and any in-flight solve belong to the old one.
    const bool sameFrame = sameDoodle &&
        (!anchorMatrix16 || memcmp(anchorMatrix16, mDoodleAnchorMatrix, 16 * sizeof(float)) == 0) &&
        (!intrinsics4 || memcmp(intrinsics4, mDoodleIntrinsics, 4 * sizeof(float)) == 0);
    if (!sameFrame) invalidateRelocResultLocked();
    // The captured part of the stored set: the base alone when grown rows ride behind it, the standing
    // count when the identical set is re-pushed, otherwise everything.
    mDoodleBaseCount = (growthOfSame || extensionOfSame) ? baseN
        : (sameDoodle && mDoodleBaseCount > 0 ? std::min(mDoodleBaseCount, (size_t)useD.rows) : (size_t)useD.rows);
    mWallDescriptors = useD.clone();
    // A staged extension puts the new rows ahead of the grown tail: their sightings move with them, or
    // eviction would judge the new rows by the grown rows' history and the grown rows as just seen.
    if (extensionOfSame && mWallLastSeen.size() == mWallKeypoints3D.size() && useP.size() > mWallKeypoints3D.size()) {
        mWallLastSeen.insert(mWallLastSeen.begin() + (long)oldBase, p.size() - oldBase,
                             (long)mPnpResultSeq.load(std::memory_order_relaxed));
    }
    if (!sameDoodle) mWallLastSeen.assign(useP.size(), mPnpResultSeq.load(std::memory_order_relaxed));
    else if (mWallLastSeen.size() != useP.size()) mWallLastSeen.resize(useP.size(), mPnpResultSeq.load(std::memory_order_relaxed));
    mWallKeypoints3D = useP;
    // Belt and braces over the JNI-side length check: a partition that does not index the points it
    // is stored beside is worse than no partition, and this is the last place it can be refused
    // before the reloc thread subscripts it. Empty = all backbone = pre-Phase-2 behaviour.
    mWallRegions = (useRegions.size() == useP.size()) ? useRegions : std::vector<uint8_t>();
    if (anchorMatrix16) memcpy(mDoodleAnchorMatrix, anchorMatrix16, 16 * sizeof(float));
    if (mMapAnchorPending && anchorMatrix16) {   // a map carried into this doodle's frame (carryDoodleFrameState)
        memcpy(mMapAnchorMatrix, anchorMatrix16, 16 * sizeof(float));
        mMapAnchorPending = false;
    }
    if (intrinsics4)    memcpy(mDoodleIntrinsics, intrinsics4, 4 * sizeof(float));
    if (viewMatrix16 && sameDoodle && mDoodleViewDerived) {
        // A re-push of the same doodle (a repartition) carries the view as captured; the one a lock
        // re-derived in the current world stays.
        mHasDoodleView = true;
    } else if (viewMatrix16) {
        memcpy(mDoodleViewMatrix, viewMatrix16, 16 * sizeof(float));
        mCaptureUp = gravitypnp::upFromGlView(viewMatrix16);
        mHasDoodleView = true; // enables plane-guided rectification at reloc time
        // A new doodle's view is taken as current; the loader marks one from another world stale.
        // A re-push of the same doodle leaves that mark alone.
        if (!sameDoodle) { mDoodleViewStale = false; mDoodleViewDerived = false; }
    } else {
        // A doodle without a capture view must not inherit the previous one's — the rectifying
        // warp would be computed against the wrong frontal frame and inject bad correspondences.
        mHasDoodleView = false;
    }
}

void MobileGS::clearWallDoodle() {
    std::lock_guard<std::mutex> lock(mMutex);
    mWallDescriptors.release();
    mWallKeypoints3D.clear();
    mDoodleBaseCount = 0;
    mWallLastSeen.clear();
    mWallRegions.clear();
    // Back to the constructed defaults, so a later project can't inherit this one's co-registration.
    static const float kIdentity16[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    memcpy(mDoodleAnchorMatrix, kIdentity16, 16 * sizeof(float));
    memset(mDoodleIntrinsics, 0, 4 * sizeof(float));
    mHasDoodleView = false;
    // The wall's normal belongs to this wall; the next project may be another.
    mHasWallNormalEnu = false;
    mWallNormalDisagree = 0;
    mHasSensorPrior = false; // the compass guess is this wall's too
    // The last PnP result was solved against THIS doodle; see invalidateRelocResultLocked.
    invalidateRelocResultLocked();

    // The ARTWORK side has to go too. It used to survive, and there is no other path that clears it:
    // an un-doodled project would then be validated against the PREVIOUS project's artwork by
    // tryUpdateDoodle, publishing a meaningless painting progress that reaches the user's
    // progress readout AND PoseFusion's correction strength — and, with self-grow enabled, promoting
    // this project's features into its map on the strength of a different project's target.
    mArtworkDescriptors.release();
    mArtworkKeypoints2D.clear();
    mArtworkCorroborated.clear();
    mArtworkPromoted.clear();
    mTargetSets.clear();
    mPaintDescriptors.release();
    mPaintPoints3D.clear();
    mGrid = PaintGrid();
    mGridPredatesDoodle = false;
    for (auto& st : mPassStats) st = passes::Stats();
    mPendingGridRestore.clear();
    mPendingCorrob = PendingCorrob();
    mCaptureRgb.release();
    // The registration was to that photo. The clean-wall photo itself stays (it is registered afresh
    // when the next capture photo arrives); clearCleanWallImage drops it.
    mCleanWallRgb.release(); mCleanWallValid.release();
    mCleanWallStatus.store(mCleanWallRaw.empty() ? kCleanNone : kCleanPending, std::memory_order_relaxed);
    ++mArtworkGeneration;
    mArtworkImageW = 0;
    mArtworkGray.release();
    mArtworkImageH = 0;
    // The design's placement belongs to the project that placed it. Left behind, the corroboration
    // match would predict the next project's design features at the previous design's location on
    // the wall — a gated search that is confidently, precisely looking in the wrong place, which
    // reads downstream as "the wall does not corroborate" rather than as a stale-state bug.
    mHasDesignPlacement = false;
    mDesignHalfW = 0.0f;
    mDesignHalfH = 0.0f;
    mWallPatch.release();
    mPaintingProgress.store(0.0f, std::memory_order_relaxed);
    mFeatureProgress.store(-1.0f, std::memory_order_relaxed);   // -1 = not measured
    // Back to "never measured", not to zero — the next project has not been looked at yet, and
    // reporting a confident 0 would be a measurement it never made.
    mCorroborationConfidence.store(kCorroborationUnmeasured, std::memory_order_relaxed);
    mCorrobPredicted.store(-1, std::memory_order_relaxed);
    mCorrobMatched.store(-1, std::memory_order_relaxed);
    mCorrobLoneSkips.store(-1, std::memory_order_relaxed);
    mCorrobSearchRadiusPx.store(-1.0f, std::memory_order_relaxed);
    // The outcome codes describe the cleared project's last attempt. With no doodle the reloc
    // pass returns before tryUpdateDoodle, so nothing else would ever overwrite them.
    mCorrobGate.store(kCorrobNotRun, std::memory_order_relaxed);
    mGrowOutcome.store(kGrowNotRun, std::memory_order_relaxed);
    memset(mCaptureIntr, 0, 4 * sizeof(float));
    memcpy(mDesignFpFromDesign, kIdentity16, 16 * sizeof(float));
    mLastGrowSeq = 0;
}

// IMPLEMENTATION.md 4.5. Takes the composition Kotlin already built for the Phi partition rather
// than the two factors, deliberately: recomposing it here would be a second derivation of the same
// quantity in a file that cannot see whether the anchor it was relative to is still the live one.
void MobileGS::setDesignPlacement(const float* fpFromDesign16, float halfW, float halfH) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!fpFromDesign16 || !(halfW > 0.0f) || !(halfH > 0.0f) ||
        !std::isfinite(halfW) || !std::isfinite(halfH)) {
        // A refusal, not a guess. Without a usable placement the corroboration match falls back to
        // the global search — Phase 4 off, which is a state the code already handles correctly.
        mHasDesignPlacement = false;
        mDesignHalfW = 0.0f;
        mDesignHalfH = 0.0f;
        return;
    }
    for (int i = 0; i < 16; ++i) {
        if (!std::isfinite(fpFromDesign16[i])) { mHasDesignPlacement = false; return; }
    }
    // A move re-projects what was confirmed: each confirmed feature's wall spot under the old
    // placement is compared with its spot under the new one. Within the search scale (kRho of the
    // design's extent) the confirmation still describes paint where the feature now lands and is
    // kept; further, it is evidence about some other spot and is dropped (promoted flags with it,
    // so the feature can be promoted again where the design now is). A nudge costs nothing; a real
    // move starts those features over. (A re-push of the same placement changes nothing.) The paint
    // marks already on the wall are kept: they are real paint at real wall positions.
    const bool hadPlacement = mHasDesignPlacement;
    const glm::mat4 oldFp = glm::make_mat4(mDesignFpFromDesign);
    const float oldHalfW = mDesignHalfW, oldHalfH = mDesignHalfH;
    bool moved = !mHasDesignPlacement || mDesignHalfW != halfW || mDesignHalfH != halfH;
    for (int i = 0; i < 16 && !moved; ++i)
        if (std::abs(mDesignFpFromDesign[i] - fpFromDesign16[i]) > 1e-3f) moved = true;
    memcpy(mDesignFpFromDesign, fpFromDesign16, 16 * sizeof(float));
    mDesignHalfW = halfW;
    mDesignHalfH = halfH;
    mHasDesignPlacement = true;
    if (!moved) return;
    const glm::mat4 newFp = glm::make_mat4(fpFromDesign16);
    const float tolM = searchradius::kRho * searchradius::designExtentScalar(halfW, halfH);
    const int imgW = mArtworkImageW, imgH = mArtworkImageH;
    auto stillLands = [&](const cv::Point2f& p) {
        if (!hadPlacement || imgW <= 0 || imgH <= 0) return false;
        const float nx = 2.0f * p.x / (float)imgW - 1.0f, ny = 1.0f - 2.0f * p.y / (float)imgH;
        const glm::vec4 a = oldFp * glm::vec4(oldHalfW * nx, oldHalfH * ny, 0.0f, 1.0f);
        const glm::vec4 b = newFp * glm::vec4(halfW * nx, halfH * ny, 0.0f, 1.0f);
        return glm::length(glm::vec3(a) - glm::vec3(b)) <= tolM;
    };
    for (size_t a = 0; a < mArtworkCorroborated.size(); ++a) {
        const bool keep = a < mArtworkKeypoints2D.size() && stillLands(mArtworkKeypoints2D[a]);
        if (keep) continue;
        mArtworkCorroborated[a] = 0;
        if (a < mArtworkPromoted.size()) mArtworkPromoted[a] = 0;
    }
    for (auto& ts : mTargetSets)
        for (size_t r = 0; r < ts.corrob.size(); ++r)
            if (ts.corrob[r] && !(r < ts.pts.size() && stillLands(ts.pts[r]))) ts.corrob[r] = 0;
}

void MobileGS::restoreWallFeatureMap(const cv::Mat& d, const std::vector<cv::Point3f>& p,
                                     const std::vector<float>& conf, const std::vector<int>& obs,
                                     const float* anchorMatrix16, const float* intrinsics4) {
    std::lock_guard<std::mutex> lock(mMutex);
    mMapDescriptors = d.clone();
    mMapPoints3D = p;
    mMapConfidence = conf;
    mMapObs = obs;
    // Reset (not leave stale) when a map omits co-registration, so it can't inherit a previous
    // project's anchor/intrinsics.
    static const float kIdentity16[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    memcpy(mMapAnchorMatrix, anchorMatrix16 ? anchorMatrix16 : kIdentity16, 16 * sizeof(float));
    if (intrinsics4) memcpy(mMapIntrinsics, intrinsics4, 4 * sizeof(float));
    else             memset(mMapIntrinsics, 0, 4 * sizeof(float));
    mMapRevision.fetch_add(1, std::memory_order_relaxed);
}

void MobileGS::clearWallFeatureMap() {
    std::lock_guard<std::mutex> lock(mMutex);
    mMapDescriptors.release();
    mMapPoints3D.clear();
    mMapConfidence.clear();
    mMapObs.clear();
    // Also drop stale co-registration so a later project can't inherit it.
    static const float kIdentity16[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    memcpy(mMapAnchorMatrix, kIdentity16, 16 * sizeof(float));
    memset(mMapIntrinsics, 0, 4 * sizeof(float));
    mMapRevision.fetch_add(1, std::memory_order_relaxed);
}

std::vector<uint8_t> MobileGS::exportDoodle() {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mWallDescriptors.empty() || mWallKeypoints3D.empty()) return {};

    // NOTE: the co-op wire format carries no Phase-2 partition, deliberately. It is a fixed,
    // unversioned layout shared with peers that may be running an older build, so appending
    // mWallRegions here would be read as descriptor bytes on the other end. The receiving side
    // (alignToDoodle) clears mWallRegions for the same reason, so a shared doodle is
    // all-backbone on arrival — degraded, but correct, and the peer partitions its own once it
    // places its own artwork. Adding a version field is what would let this change.
    uint32_t numPoints = static_cast<uint32_t>(mWallKeypoints3D.size());
    uint32_t descRows = static_cast<uint32_t>(mWallDescriptors.rows);
    uint32_t descCols = static_cast<uint32_t>(mWallDescriptors.cols);
    uint32_t descType = static_cast<uint32_t>(mWallDescriptors.type());
    size_t descDataSize = mWallDescriptors.total() * mWallDescriptors.elemSize();

    size_t totalSize = sizeof(uint32_t) * 4 +
                       numPoints * sizeof(cv::Point3f) +
                       descDataSize;

    std::vector<uint8_t> buffer(totalSize);
    uint8_t* ptr = buffer.data();

    memcpy(ptr, &numPoints, sizeof(uint32_t)); ptr += sizeof(uint32_t);
    memcpy(ptr, mWallKeypoints3D.data(), numPoints * sizeof(cv::Point3f)); ptr += numPoints * sizeof(cv::Point3f);
    memcpy(ptr, &descRows, sizeof(uint32_t)); ptr += sizeof(uint32_t);
    memcpy(ptr, &descCols, sizeof(uint32_t)); ptr += sizeof(uint32_t);
    memcpy(ptr, &descType, sizeof(uint32_t)); ptr += sizeof(uint32_t);
    memcpy(ptr, mWallDescriptors.data, descDataSize);

    return buffer;
}

void MobileGS::alignToDoodle(const uint8_t* data, size_t size) {
    // Untrusted peer bytes. Validate every length in 64-bit arithmetic (Android ships 32-bit ABIs
    // where numPoints * sizeof(Point3f) would wrap size_t) and BEFORE allocating any cv::Mat from
    // peer-controlled dimensions. Bail on anything inconsistent rather than crash the co-op session.
    if (!data || size < sizeof(uint32_t) * 4) return;

    const uint8_t* ptr = data;
    const uint8_t* end = data + size;

    uint32_t numPoints;
    memcpy(&numPoints, ptr, sizeof(uint32_t)); ptr += sizeof(uint32_t);

    // Cap up front: even though the bounds check below rejects a numPoints larger than the buffer,
    // an explicit ceiling documents the intent and refuses an absurd count before std::vector tries
    // to reserve it. A real wall doodle is a few thousand points.
    if (numPoints > 100000) return;

    // The points block plus the 3 trailing header ints (descRows/descCols/descType) must fit.
    uint64_t ptsBytes = static_cast<uint64_t>(numPoints) * sizeof(cv::Point3f);
    if (static_cast<uint64_t>(end - ptr) < ptsBytes + sizeof(uint32_t) * 3) return;

    std::vector<cv::Point3f> points3d(numPoints);
    if (numPoints > 0) memcpy(points3d.data(), ptr, static_cast<size_t>(ptsBytes));
    ptr += ptsBytes;

    uint32_t descRows, descCols, descType;
    memcpy(&descRows, ptr, sizeof(uint32_t)); ptr += sizeof(uint32_t);
    memcpy(&descCols, ptr, sizeof(uint32_t)); ptr += sizeof(uint32_t);
    memcpy(&descType, ptr, sizeof(uint32_t)); ptr += sizeof(uint32_t);

    // Sanity-check the descriptor header before it reaches cv::Mat: a bogus type or absurd dims from a
    // hostile peer would otherwise throw inside cv::Mat or attempt a multi-GB allocation.
    int depth = CV_MAT_DEPTH(descType);
    int channels = CV_MAT_CN(descType);
    if (depth < 0 || depth > CV_64F || channels < 1 || channels > 4) return;
    if (descRows == 0 || descCols == 0 || descRows > 100000 || descCols > 100000) return;
    // Only the two formats this engine produces. Any other width or type cannot be matched against a
    // live frame, and installing it would replace a working doodle with a dead one.
    if (!isDoodleDescriptorFormat(static_cast<int>(descType), static_cast<int>(descCols))) return;

    // Row i of the descriptors IS point i's descriptor; every other restore path refuses a set whose
    // point and descriptor counts differ (the reloc thread indexes one by the other). A peer that
    // sends a mismatched pair would otherwise install a doodle whose matches subscript past
    // the points.
    if (numPoints != descRows) {
        LOGE("alignToDoodle: rejecting peer doodle: %u points vs %u descriptor rows",
             numPoints, descRows);
        return;
    }

    uint64_t descDataSize = static_cast<uint64_t>(descRows) * descCols * CV_ELEM_SIZE(descType);
    if (static_cast<uint64_t>(end - ptr) < descDataSize) return;

    cv::Mat descs(static_cast<int>(descRows), static_cast<int>(descCols), static_cast<int>(descType));
    memcpy(descs.data, ptr, static_cast<size_t>(descDataSize));

    {
        std::lock_guard<std::mutex> lock(mMutex);
        invalidateRelocResultLocked();
        mWallKeypoints3D = std::move(points3d);
        // A peer's doodle is a different frame; local paint marks do not transfer.
        mPaintDescriptors.release();
        mPaintPoints3D.clear();
        // Nor does this device's last wall's normal: the host's wall is learned from the first locks.
        mHasWallNormalEnu = false;
        mWallNormalDisagree = 0;
        mHasSensorPrior = false;
        mWallDescriptors = descs.clone();
        // A peer's blob has no boundary between captured and grown rows: all of it counts as captured.
        mDoodleBaseCount = (size_t)mWallDescriptors.rows;
        mWallLastSeen.assign((size_t)mWallDescriptors.rows, mPnpResultSeq.load(std::memory_order_relaxed));
        // A peer's doodle carries no partition, and the local one indexes a different point
        // set. Empty = all backbone, i.e. pre-Phase-2 behaviour, which is the right default for a
        // map whose design footprint this device never saw.
        mWallRegions.clear();
        // This install carries no accompanying capture view or matching camera intrinsics -- it is a
        // foreign (peer) point set. Solving PnP against it with this device's stale intrinsics, or
        // rectifying against a capture view that belongs to unrelated local geometry, injects bad
        // correspondences. Reset to the same "no real intrinsics yet" default restoreWallDoodleMetric
        // uses when it isn't given a capture view, so PnP falls back to the safe default path.
        memset(mDoodleIntrinsics, 0, 4 * sizeof(float));
        mHasDoodleView = false;
        // mDoodleAnchorMatrix must reset too, matching the two resets above -- it wasn't,
        // which let a peer's install inherit THIS device's previous local doodle anchor.
        // getDoodleAnchor() would then hand Kotlin that stale anchor to compose against the
        // peer's PnP pose, landing the overlay at an arbitrary transform. Same identity default
        // clearWallDoodle uses.
        static const float kIdentity16[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
        memcpy(mDoodleAnchorMatrix, kIdentity16, 16 * sizeof(float));
        // Everything else that is co-registered to the LOCAL doodle frame goes too, matching
        // clearWallDoodle. Each would otherwise be read against the peer's frame:
        //  - the canonical patch is a picture of the local wall (distortion-head confidence);
        //  - the design placement is doodle-frame-relative (the gated corroboration would
        //    predict the design at the local frame's coordinates in the peer's -- confidently,
        //    precisely in the wrong place -- and self-grow would classify promotions with it);
        //  - the persistent wall feature map is co-registered to the local anchor, and with a
        //    prior pose from the peer frame its frustum gate would append wrong-frame
        //    correspondences to the PnP;
        //  - the capture photo shot the local doodle frame (paint grid / auto-fit).
        mWallPatch.release();
        mHasDesignPlacement = false;
        memcpy(mDesignFpFromDesign, kIdentity16, 16 * sizeof(float));
        mDesignHalfW = 0.0f;
        mDesignHalfH = 0.0f;
        mMapDescriptors.release();
        mMapPoints3D.clear();
        mMapConfidence.clear();
        mMapObs.clear();
        memcpy(mMapAnchorMatrix, kIdentity16, 16 * sizeof(float));
        memset(mMapIntrinsics, 0, 4 * sizeof(float));
        mMapRevision.fetch_add(1, std::memory_order_relaxed);
        mCaptureRgb.release();
        mCleanWallRgb.release(); mCleanWallValid.release();
        mCleanWallStatus.store(mCleanWallRaw.empty() ? kCleanNone : kCleanPending, std::memory_order_relaxed);
        memset(mCaptureIntr, 0, 4 * sizeof(float));
    }
    {
        // Trigger the relocalization worker to start searching. mRelocRequested/mRelocCv are paired
        // under mRelocMutex (see scheduleRelocCheck) -- mMutex does not guard them, so setting the
        // flag there and never notifying leaves the worker parked in mRelocCv.wait(...) forever.
        std::lock_guard<std::mutex> lock(mRelocMutex);
        mRelocRequested = true;
    }
    mRelocCv.notify_one();
    LOGI("Co-op: Received doodle with %u points. Relocalization triggered.", numPoints);
}
bool MobileGS::relocWantsFrame() {
    if (!mRelocEnabled) return false;
    // EVAL SYNC MODE deliberately does NOT filter by cadence here, and the cost of that is real:
    // mRelocRequested is never set in sync mode, so the throttle below always answers "yes" and the
    // caller pays a full-frame YUV->RGB conversion plus a rotate for every frame the every-N test is
    // about to discard.
    //
    // The obvious fix -- peek `(counter + 1) % everyN` here -- DEADLOCKS, and the way it does is
    // worth writing down because it looks correct. The counter advances only inside
    // scheduleRelocCheck, which the caller invokes only when this returns true. At everyN=5 the peek
    // sees 1, refuses, the counter never moves, and the peek sees 1 forever: sync mode is "on" and
    // never relocalizes. Moving the increment here instead would make scheduleRelocCheck's cadence
    // depend on this function having been called first -- a coupling across two files that the next
    // call site to appear would break silently.
    //
    // So the waste is accepted, and it is bounded: this is an eval affordance whose own comment
    // already says the inline cadence is not one a real device would choose. Correct cadence beats a
    // saved conversion on a path that exists to make measurements comparable.
    if (mRelocRequested) return false; // worker still holds the previous frame
    std::lock_guard<std::mutex> lock(mMutex);
    return !mWallDescriptors.empty() || edgesOnlyTargetLocked();
}

void MobileGS::scheduleRelocCheck(const cv::Mat& f) {
    // Feed the latest camera frame to the background relocalization thread. Previously a no-op, which
    // meant mRelocColorFrame was never populated and the reloc thread always saw an empty frame —
    // live-camera PnP relocalization never ran. Throttles to the reloc thread's consume rate: while a
    // request is still pending we skip, so we only copy a frame when the worker is ready for the next.
    if (f.empty() || !mRelocEnabled) return;
    {
        // mWallDescriptors is reassigned under mMutex (generateDoodle / restore paths /
        // self-grow); an unlocked empty() probe races those cv::Mat header writes. Scoped so it
        // never nests with mRelocMutex below.
        std::lock_guard<std::mutex> lock(mMutex);
        if (mWallDescriptors.empty() && !edgesOnlyTargetLocked()) return; // nothing to match against yet
    }
    // EVALUATION.md 3.1 — inline mode. Run the pass on THIS thread, one frame in N, and never set
    // mRelocRequested, so the background worker stays parked on its condition variable rather than
    // racing us for the same frame.
    //
    // The frame is NOT copied into mRelocColorFrame here. Copying it would publish it to a worker
    // that is not going to read it, and the pass takes the frame by reference anyway; the only thing
    // that shared buffer buys is the hand-off this mode exists to remove.
    if (mEvalSyncReloc.load(std::memory_order_relaxed)) {
        const int everyN = std::max(1, mEvalSyncEveryN.load(std::memory_order_relaxed));
        const long long n = mEvalSyncFrameCounter.fetch_add(1, std::memory_order_relaxed) + 1;
        if (n % everyN != 0) return;
        float view[16];
        float attitude[9];
        bool hasAttitude = false;
        {
            // Same snapshot the async path takes, under the same lock, so the rectifying warp sees
            // the view that goes with this frame in both modes. Running inline does not make an
            // unsynchronized read of mViewMatrix safe -- updateCamera is still another thread.
            std::lock_guard<std::mutex> lock(mMutex);
            memcpy(view, mViewMatrix, 16 * sizeof(float));
            memcpy(attitude, mCameraAttitude, 9 * sizeof(float));
            hasAttitude = mHasCameraAttitude;
        }
        runRelocPass(f, view, hasAttitude ? attitude : nullptr);
        return;
    }
    float viewSnapshot[16];
    float attitudeSnapshot[9];
    bool hasAttitudeSnapshot = false;
    {
        // Snapshot the latest VIO view under mMutex -- the same lock updateCamera writes it
        // under -- rather than reading it here unlocked. This used to rely on gEngineMutex's
        // incidental global exclusivity (every JNI entry point serialized against updateCamera)
        // to avoid a torn read; now that gEngineMutex is a shared_mutex and most JNI entries
        // (including this one's caller, nativeFeedColorFrame) only take a shared lock, that
        // incidental protection is gone and this needs its own correct lock. Scoped so it never
        // nests with mRelocMutex below, matching the pattern above.
        std::lock_guard<std::mutex> lock(mMutex);
        memcpy(viewSnapshot, mViewMatrix, 16 * sizeof(float));
        memcpy(attitudeSnapshot, mCameraAttitude, 9 * sizeof(float));
        hasAttitudeSnapshot = mHasCameraAttitude;
    }
    {
        std::lock_guard<std::mutex> lock(mRelocMutex);
        if (mRelocRequested) return;
        f.copyTo(mRelocColorFrame);
        memcpy(mRelocViewMatrix, viewSnapshot, 16 * sizeof(float));
        memcpy(mRelocAttitude, attitudeSnapshot, 9 * sizeof(float));
        mRelocHasAttitude = hasAttitudeSnapshot;
        mRelocRequested = true;
    }
    mRelocCv.notify_one();
}

bool MobileGS::loadSuperPoint(const std::vector<uchar>& onnxBytes) { return mSuperPoint.load(onnxBytes); }
bool MobileGS::loadLowLightEnhancer(const std::vector<uchar>& onnxBytes) { return mEnhancer.load(onnxBytes); }
// Teleological SLAM, stage 1: store the TARGET artwork as the validator reference. Its features +
// metric 3D describe "what the wall should become"; tryUpdateDoodle (stage 2) uses them to decide
// which new real paint-marks to promote into the live doodle as the original marks get covered.
// Mirrors generateDoodle's detect + depth back-projection, stored into mArtwork* (no mask: the
// whole target is the reference).
bool MobileGS::renderCvPreview(cv::Mat& rgba, int maxSide) const {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mArtworkImageW <= 0 || mArtworkImageH <= 0 || maxSide < 16) return false;
    const double s = std::min(1.0, (double)maxSide / (double)std::max(mArtworkImageW, mArtworkImageH));
    const int w = std::max(1, (int)std::lround(mArtworkImageW * s));
    const int h = std::max(1, (int)std::lround(mArtworkImageH * s));
    rgba = cv::Mat(h, w, CV_8UC4, cv::Scalar(0, 0, 0, 0));
    auto colour = [](int pass, int alpha) {
        const uint32_t c = passes::passRgb(pass);
        return cv::Scalar((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF, alpha);
    };

    // The area progress: design cells already judged painted are tinted, the rest outlined.
    const PaintGrid& g = mGrid;
    if (g.cols > 0 && g.rows > 0 && g.painted.size() == (size_t)g.cols * g.rows) {
        for (int r = 0; r < g.rows; ++r) for (int c = 0; c < g.cols; ++c) {
            const int i = r * g.cols + c;
            if (g.weight[(size_t)i] <= 0) continue;
            const cv::Rect cell(c * w / g.cols, r * h / g.rows, (c + 1) * w / g.cols - c * w / g.cols,
                                (r + 1) * h / g.rows - r * h / g.rows);
            if (g.painted[(size_t)i]) cv::rectangle(rgba, cell, cv::Scalar(60, 220, 90, 70), cv::FILLED);
            cv::rectangle(rgba, cell, cv::Scalar(255, 255, 255, 40), 1);
        }
    }

    const int radius = std::max(3, std::min(w, h) / 120);
    auto dots = [&](const std::vector<cv::Point2f>& pts, const std::vector<uint8_t>& corrob, int pass) {
        for (size_t i = 0; i < pts.size(); ++i) {
            const cv::Point centre((int)std::lround(pts[i].x * s), (int)std::lround(pts[i].y * s));
            const bool confirmed = i < corrob.size() && corrob[i] >= kCorrobConfirmations;
            if (confirmed) {
                cv::circle(rgba, centre, radius + 1, cv::Scalar(255, 255, 255, 230), cv::FILLED);
                cv::circle(rgba, centre, radius, colour(pass, 255), cv::FILLED);
            } else {
                cv::circle(rgba, centre, radius, colour(pass, 200), 1);
            }
        }
    };
    // Slowest layers first, so the cheap, plentiful ones are not hidden under them.
    for (int f = designfilters::kCount - 1; f >= 0; --f) {
        if ((size_t)f < mTargetSets.size()) dots(mTargetSets[(size_t)f].pts, mTargetSets[(size_t)f].corrob, passes::kPassFilterBase + f);
    }
    dots(mArtworkKeypoints2D, mArtworkCorroborated, passes::kPassFeatures);
    // An Android Bitmap holds premultiplied alpha; drawn here straight, a translucent pixel would show
    // brighter than it should.
    for (int y = 0; y < rgba.rows; ++y) {
        cv::Vec4b* row = rgba.ptr<cv::Vec4b>(y);
        for (int x = 0; x < rgba.cols; ++x) {
            const int a = row[x][3];
            if (a == 0 || a == 255) continue;
            for (int c = 0; c < 3; ++c) row[x][c] = (uchar)((row[x][c] * a + 127) / 255);
        }
    }
    return true;
}

void MobileGS::getPassLegend(float* out) const {
    std::lock_guard<std::mutex> lock(mMutex);
    for (int p = 0; p < passes::kPassCount; ++p) {
        float total = 0, confirmed = 0;
        if (p == passes::kPassFeatures) {
            total = (float)mArtworkKeypoints2D.size();
            for (uint8_t c : mArtworkCorroborated) if (c >= kCorrobConfirmations) confirmed += 1;
        } else if (p == passes::kPassColour) {
            for (size_t i = 0; i < mGrid.weight.size(); ++i) {
                if (mGrid.weight[i] <= 0) continue;
                total += 1;
                if (i < mGrid.painted.size() && mGrid.painted[i]) confirmed += 1;
            }
        } else if (p == passes::kPassFill) {
            for (size_t i = 0; i < mGrid.weight.size(); ++i) {
                if (mGrid.weight[i] <= 0 || (i < mGrid.paper.size() && mGrid.paper[i])) continue;
                total += 1;
                if (i < mGrid.painted.size() && mGrid.painted[i]) confirmed += 1;
            }
        } else if (p >= passes::kPassFilterBase && p < passes::kPassChange) {
            const size_t f = (size_t)(p - passes::kPassFilterBase);
            if (f < mTargetSets.size()) {
                total = (float)mTargetSets[f].pts.size();
                for (uint8_t c : mTargetSets[f].corrob) if (c >= kCorrobConfirmations) confirmed += 1;
            }
        }
        out[3 * p] = (float)passes::passRgb(p);
        out[3 * p + 1] = total;
        out[3 * p + 2] = confirmed;
    }
}

int MobileGS::readyFilterTargets() const {
    std::lock_guard<std::mutex> lock(mMutex);
    int ready = 0;
    for (const auto& ts : mTargetSets) if (!ts.descs.empty()) ++ready;
    return ready;
}

void MobileGS::joinFilterBuild() {
    std::lock_guard<std::mutex> lock(mFilterThreadMutex);
    if (mFilterThread.joinable()) mFilterThread.join();
}

// The design filter bank: each filter picks places on the design worth looking at; the descriptors are
// the UNFILTERED design's there (same normalised grey, same descriptor type as the artwork). Built on a
// worker, cheapest filter first, each installed the moment it is ready. A newer design (or a clear)
// makes a running build stand down: it checks the artwork generation before installing anything.
void MobileGS::startFilterBuild(cv::Mat composite, cv::Mat gray, int descType, long generation) {
    // Held across stopping the old worker and starting the new one. The worker never takes this mutex
    // (it uses mMutex), so joining under it cannot deadlock.
    std::lock_guard<std::mutex> threadLock(mFilterThreadMutex);
    mFilterCancel.store(true, std::memory_order_relaxed);
    if (mFilterThread.joinable()) mFilterThread.join();
    mFilterCancel.store(false, std::memory_order_relaxed);
    mFilterThread = std::thread([this, composite, gray, descType, generation]() {
        try {
            // Filters work on a copy no larger than 800 px on its long side: place picking does not need
            // more, and the slow filters scale with the pixel count. Places are scaled back up.
            const double s = std::min(1.0, 800.0 / (double)std::max(composite.cols, composite.rows));
            cv::Mat work = composite;
            if (s < 1.0) cv::resize(composite, work, cv::Size(), s, s, cv::INTER_AREA);

            // One SuperPoint forward pass serves every filter; sampling it is cheap.
            SuperPointDetector::DescriptorField field;
            if (descType == CV_32F && (!mSuperPoint.isLoaded() || !mSuperPoint.describeField(gray, field))) return;

            for (int f : designfilters::kBuildOrder) {
                if (mFilterCancel.load(std::memory_order_relaxed)) return;
                const cv::Mat filtered = designfilters::apply(f, work);
                std::vector<cv::Point2f> workPts = designfilters::locations(filtered, kMaxFilterTargets);
                if (workPts.empty()) continue;
                std::vector<cv::Point2f> pts = workPts;
                for (auto& p : pts) { p.x = (float)(p.x / s); p.y = (float)(p.y / s); }
                // Describes [places] on [img] (pixel coords of img); rows dropped by ORB drop their
                // place too. Returns the places in composite pixels, 1:1 with [out].
                auto describe = [&](const cv::Mat& img, const SuperPointDetector::DescriptorField* fld,
                                    std::vector<cv::Point2f> places, double toComposite, cv::Mat& out) {
                    if (descType == CV_32F) {
                        if (fld) mSuperPoint.sampleField(*fld, places, out);
                    } else {
                        std::vector<cv::KeyPoint> ks;
                        for (const auto& p : places) {
                            // ORB uses the angle it is given. Orient each place as ORB itself would.
                            ks.emplace_back(p, 31.0f, intensityCentroidAngle(img, p), 0.0f, 0);
                        }
                        cv::ORB::create(kMaxFilterTargets)->compute(img, ks, out);   // drops border keypoints
                        places.clear();
                        for (const auto& k : ks) places.push_back(k.pt);
                    }
                    for (auto& p : places) { p.x = (float)(p.x / toComposite); p.y = (float)(p.y / toComposite); }
                    return places;
                };
                // Two rows per place: the unfiltered design there (raw paint that matches the design)
                // and the filtered picture there (stylised paint: a stencil, a posterised fill, a
                // sketch). Either row confirming is the wall answering at that place.
                cv::Mat d;
                pts = describe(gray, &field, pts, 1.0, d);
                if (d.empty() || d.rows != (int)pts.size()) continue;
                cv::Mat fGray = filtered.clone();
                normalizeForFeatures(fGray);
                SuperPointDetector::DescriptorField fField;
                const bool haveFField = descType != CV_32F || mSuperPoint.describeField(fGray, fField);
                if (mFilterCancel.load(std::memory_order_relaxed)) return;
                cv::Mat fd;
                std::vector<cv::Point2f> fPts;
                if (haveFField) fPts = describe(fGray, &fField, workPts, s, fd);
                if (!fd.empty() && fd.rows == (int)fPts.size() && fd.type() == d.type() && fd.cols == d.cols) {
                    cv::vconcat(d, fd, d);
                    pts.insert(pts.end(), fPts.begin(), fPts.end());
                }

                TargetSet ts;
                ts.descs = d;
                ts.pts = std::move(pts);
                ts.corrob.assign((size_t)d.rows, 0);
                std::lock_guard<std::mutex> lock(mMutex);
                if (mArtworkGeneration != generation || (size_t)f >= mTargetSets.size()) return;   // superseded
                ts.cellRows.assign((size_t)mGrid.cols * mGrid.rows, {});
                if (mGrid.cols > 0 && mGrid.rows > 0) {
                    for (int r = 0; r < (int)ts.pts.size(); ++r) {
                        const int c = std::min(mGrid.cols - 1, std::max(0, (int)(ts.pts[(size_t)r].x * mGrid.cols / composite.cols)));
                        const int w = std::min(mGrid.rows - 1, std::max(0, (int)(ts.pts[(size_t)r].y * mGrid.rows / composite.rows)));
                        ts.cellRows[(size_t)w * mGrid.cols + c].push_back(r);
                    }
                }
                mTargetSets[(size_t)f] = std::move(ts);
                applyPendingCorrobLocked(false);
            }
        } catch (const std::exception& e) {
            LOGE("filter build: exception: %s", e.what());
        } catch (...) {
            LOGE("filter build: unknown exception");
        }
    });
}

void MobileGS::setArtworkDoodle(const cv::Mat& composite, const uint8_t* depthData,
                                     int depthW, int depthH, int depthStride,
                                     const float* intr, const float* /*viewMat*/) {
    if (composite.empty()) {
        LOGE("setArtworkDoodle: empty composite");
        return;
    }

    cv::Mat gray;
    if (composite.channels() == 4)      cv::cvtColor(composite, gray, cv::COLOR_RGBA2GRAY);
    else if (composite.channels() == 3) cv::cvtColor(composite, gray, cv::COLOR_RGB2GRAY);
    else                                gray = composite;
    normalizeForFeatures(gray); // match the live frame's illumination normalization

    // Detect with the SAME descriptor type as the wall doodle so the gatekeeper match (clean-vs-
    // artwork) and self-grow promotion are type-compatible: if the wall is ORB (CV_8U, the depth-off
    // path) use ORB here too; otherwise SuperPoint. Without this, an ORB wall + SuperPoint artwork can't
    // match and painting-progress/self-grow silently do nothing in the depth-off config.
    bool wallIsOrb;
    { std::lock_guard<std::mutex> lock(mMutex); wallIsOrb = !mWallDescriptors.empty() && mWallDescriptors.type() == CV_8U; }

    std::vector<cv::KeyPoint> kps;
    cv::Mat descs;
    bool useSuperPoint = mSuperPoint.isLoaded() && !wallIsOrb;
    if (useSuperPoint && !mSuperPoint.detect(gray, kps, descs)) useSuperPoint = false;
    if (!useSuperPoint || kps.empty()) {
        auto orb = cv::ORB::create(1500);
        orb->detectAndCompute(gray, cv::noArray(), kps, descs);
    }
    if (kps.empty() || descs.empty()) {
        LOGE("setArtworkDoodle: no keypoints detected on target");
        // The previous design's features stay for progress, but Align must not fit them to this one:
        // without its grey, autoFitDesign reports not-ready, and the generation voids a fit in flight.
        std::lock_guard<std::mutex> lock(mMutex);
        mArtworkGray.release();
        ++mArtworkGeneration;
        return;
    }

    // 3D from the capture depth when available (enables the staged self-grow promotion). With the ML
    // depth API off — the option-A path registers the design composite, which has NO depth — store
    // descriptors-only; that is enough to drive painting-progress. Previously this required depth and
    // bailed on the option-A path, so painting-progress never registered.
    std::vector<cv::Point3f> pts3d;
    cv::Mat keepDescs = descs;
    // IMPLEMENTATION.md 4.5 — kept in lockstep with keepDescs, INCLUDING through the depth filter
    // below. The filter rebuilds the descriptor matrix from a subset of rows; a 2D list built before
    // it and stored afterwards would be indexed by descriptor row and silently return a different
    // feature's pixel, which projects to a plausible place and corroborates the wrong thing.
    std::vector<cv::Point2f> keepPts2d;
    keepPts2d.reserve(kps.size());
    for (const auto& kp : kps) keepPts2d.push_back(kp.pt);
    if (depthData && depthW > 0 && depthH > 0 && depthStride > 0 && intr) {
        const float fx = intr[0], fy = intr[1], cx = intr[2], cy = intr[3];
        const float scaleX = (float)depthW / (float)composite.cols;
        const float scaleY = (float)depthH / (float)composite.rows;
        std::vector<int> validIdx;
        for (int idx = 0; idx < (int)kps.size(); ++idx) {
            const auto& kp = kps[idx];
            int dx = std::max(0, std::min((int)std::round(kp.pt.x * scaleX), depthW - 1));
            int dy = std::max(0, std::min((int)std::round(kp.pt.y * scaleY), depthH - 1));
            const auto* row = reinterpret_cast<const uint16_t*>(depthData + (size_t)dy * depthStride);
            float depthMm = (float)(row[dx] & 0x1FFF);
            if (depthMm < 100.0f) continue; // missing / too close
            float Z = depthMm / 1000.0f;
            pts3d.emplace_back((kp.pt.x - cx) / fx * Z, (kp.pt.y - cy) / fy * Z, Z);
            validIdx.push_back(idx);
        }
        if (!validIdx.empty()) {
            cv::Mat validDescs((int)validIdx.size(), descs.cols, descs.type());
            std::vector<cv::Point2f> validPts2d;
            validPts2d.reserve(validIdx.size());
            for (int k = 0; k < (int)validIdx.size(); ++k) {
                descs.row(validIdx[k]).copyTo(validDescs.row(k));
                validPts2d.push_back(kps[(size_t)validIdx[k]].pt);
            }
            keepDescs = validDescs;   // keep descriptors aligned 1:1 with pts3d
            keepPts2d = std::move(validPts2d);
        }
    }

    const int artworkType = keepDescs.type();

    int storedRows = 0;
    const size_t with3d = pts3d.size();
    {
        std::lock_guard<std::mutex> lock(mMutex);
        mArtworkDescriptors = keepDescs.clone();
        // Paint marks carry the descriptor of the live keypoint that confirmed them, in the type the
        // artwork had then. Of another type they can never match a live frame again: drop them.
        if (!mPaintDescriptors.empty() &&
            (mPaintDescriptors.type() != keepDescs.type() || mPaintDescriptors.cols != keepDescs.cols)) {
            mPaintDescriptors.release();
            mPaintPoints3D.clear();
        }
        mArtworkKeypoints2D = std::move(keepPts2d);
        mArtworkImageW = gray.cols;
        mArtworkGray = gray.clone();
        mArtworkImageH = gray.rows;
        // A new design means nothing corroborated so far corroborates THIS one.
        mArtworkCorroborated.assign((size_t)mArtworkDescriptors.rows, 0);
        mArtworkPromoted.assign((size_t)mArtworkDescriptors.rows, 0);
        buildPaintGridLocked(composite, mArtworkKeypoints2D);
        // Empty until the worker installs each filter's targets (startFilterBuild below).
        mTargetSets.assign((size_t)designfilters::kCount, TargetSet());
        applyPendingCorrobLocked(true);
        ++mArtworkGeneration;
        mCorrobPredicted.store(-1, std::memory_order_relaxed);
        mCorrobMatched.store(-1, std::memory_order_relaxed);
        mCorrobLoneSkips.store(-1, std::memory_order_relaxed);
        mCorrobSearchRadiusPx.store(-1.0f, std::memory_order_relaxed);
        mPaintingProgress.store(0.0f, std::memory_order_relaxed);
        // A new design means every prior corroboration reading was against a different target.
        mCorroborationConfidence.store(kCorroborationUnmeasured, std::memory_order_relaxed);
        // Snapshot under the lock — the reloc thread reads this, so logging it after the guard
        // releases is a race on a cv::Mat header.
        storedRows = mArtworkDescriptors.rows;
    }
    long generation;
    { std::lock_guard<std::mutex> lock(mMutex); generation = mArtworkGeneration; }
    startFilterBuild(composite.clone(), gray.clone(), artworkType, generation);
    LOGI("setArtworkDoodle: stored %d validator features (%zu with 3D)", storedRows, with3d);
}

void MobileGS::setWallPatch(const cv::Mat& img) {
    if (img.empty()) return;
    cv::Mat gray;
    if (img.channels() == 4)      cv::cvtColor(img, gray, cv::COLOR_RGBA2GRAY);
    else if (img.channels() == 3) cv::cvtColor(img, gray, cv::COLOR_RGB2GRAY);
    else                          gray = img;
    cv::Mat patch;
    cv::resize(gray, patch, cv::Size(DistortionHead::kPatch, DistortionHead::kPatch));
    std::lock_guard<std::mutex> lock(mMutex);
    mWallPatch = patch.clone(); // raw gray, no CLAHE (the head's SuperPoint was trained on raw gray)
}

bool MobileGS::enhanceIfDark(const cv::Mat& image, cv::Mat& out) {
    if (image.empty() || !mEnhancer.isLoaded() ||
        !(mLightLevel.load(std::memory_order_relaxed) < kLowLightThreshold)) return false;
    return mEnhancer.enhance(image, out) && !out.empty();
}

bool MobileGS::getSuperPointFeatures(const cv::Mat& image, std::vector<cv::KeyPoint>& kps, cv::Mat& descs) {
    if (!mSuperPoint.isLoaded() || image.empty()) return false;
    // Same low-light enhance-before-detect step runRelocPass / getDoodleKeypoints /
    // generateDoodle all take: without it, a target captured in low light (this is the
    // nativeDetectSuperPoint path MetricDoodleBuilder uses to build the shipping depth-off
    // doodle) gets descriptors computed on non-enhanced, CLAHE-only pixels while live reloc
    // frames in the same low light get the full enhance-then-CLAHE treatment -- making the two
    // incomparable.
    cv::Mat workFrame = image;
    if (mEnhancer.isLoaded() && mLightLevel.load(std::memory_order_relaxed) < kLowLightThreshold) {
        cv::Mat enhanced; if (mEnhancer.enhance(image, enhanced)) workFrame = enhanced;
    }
    cv::Mat gray;
    if (workFrame.channels() == 4)      cv::cvtColor(workFrame, gray, cv::COLOR_RGBA2GRAY);
    else if (workFrame.channels() == 3) cv::cvtColor(workFrame, gray, cv::COLOR_RGB2GRAY);
    else                                gray = workFrame;
    normalizeForFeatures(gray); // CLAHE, identical to the reloc path so descriptors stay comparable
    if (!mSuperPoint.detect(gray, kps, descs)) return false;
    return !kps.empty() && !descs.empty();
}

void MobileGS::getDoodleKeypoints(const cv::Mat& image, const cv::Mat& mask,
                                       std::vector<cv::Point2f>& out) {
    out.clear();
    if (image.empty()) return;

    // Mirror generateDoodle's detection so the overlay shows the REAL doodle features (not a
    // different ORB config): low-light enhance, grayscale, the marks mask, SuperPoint then ORB-1000.
    cv::Mat workFrame = image;
    if (mEnhancer.isLoaded() && mLightLevel.load(std::memory_order_relaxed) < kLowLightThreshold) {
        cv::Mat enhanced; if (mEnhancer.enhance(image, enhanced)) workFrame = enhanced;
    }
    cv::Mat gray;
    if (workFrame.channels() == 4)      cv::cvtColor(workFrame, gray, cv::COLOR_RGBA2GRAY);
    else if (workFrame.channels() == 3) cv::cvtColor(workFrame, gray, cv::COLOR_RGB2GRAY);
    else                                gray = workFrame;
    normalizeForFeatures(gray); // same normalization as generateDoodle, so the overlay is truthful

    cv::Mat orbMask;
    if (!mask.empty()) {
        if (mask.channels() == 4) {
            std::vector<cv::Mat> ch; cv::split(mask, ch); orbMask = ch[3];
        } else {
            cv::Mat s; if (mask.channels() == 3) cv::cvtColor(mask, s, cv::COLOR_RGB2GRAY); else s = mask;
            cv::threshold(s, orbMask, 1, 255, cv::THRESH_BINARY);
        }
    }

    std::vector<cv::KeyPoint> kps; cv::Mat descs;
    bool sp = mSuperPoint.isLoaded();
    if (sp && !mSuperPoint.detect(gray, kps, descs, orbMask)) sp = false;
    if (!sp || kps.empty()) { cv::ORB::create(1000)->detect(gray, kps, orbMask); }

    out.reserve(kps.size());
    for (const auto& k : kps) out.push_back(k.pt);
}

MobileGS::DoodleData MobileGS::generateDoodle(
        const cv::Mat& image, const cv::Mat& mask,
        const uint8_t* depthData, int depthW, int depthH, int depthStride,
        const float* intr, const float* viewMat)
{
    if (image.empty()) return {};

    // Optionally enhance the RGB frame under low light before grayscale conversion
    cv::Mat workFrame = image;
    if (mEnhancer.isLoaded() && mLightLevel.load(std::memory_order_relaxed) < kLowLightThreshold) {
        cv::Mat enhanced;
        if (mEnhancer.enhance(image, enhanced)) workFrame = enhanced;
    }

    cv::Mat gray;
    if (workFrame.channels() == 4)
        cv::cvtColor(workFrame, gray, cv::COLOR_RGBA2GRAY);
    else if (workFrame.channels() == 3)
        cv::cvtColor(workFrame, gray, cv::COLOR_RGB2GRAY);
    else
        gray = workFrame;
    normalizeForFeatures(gray); // illumination-normalize to match the live reloc frame

    cv::Mat orbMask;
    if (!mask.empty()) {
        if (mask.channels() == 4) {
            // isolateMarkings() produces a bitmap where markings are OPAQUE (alpha 255)
            // and background is TRANSPARENT (alpha 0).
            std::vector<cv::Mat> channels;
            cv::split(mask, channels);
            orbMask = channels[3];
        } else {
            cv::Mat singleCh;
            if (mask.channels() == 3)
                cv::cvtColor(mask, singleCh, cv::COLOR_RGB2GRAY);
            else
                singleCh = mask;
            cv::threshold(singleCh, orbMask, 1, 255, cv::THRESH_BINARY);
        }
    }

    std::vector<cv::KeyPoint> kps;
    cv::Mat descs;

    // SuperPoint detection with fallback to ORB
    bool useSuperPoint = mSuperPoint.isLoaded();
    if (useSuperPoint && !mSuperPoint.detect(gray, kps, descs, orbMask)) {
        useSuperPoint = false;
    }

    if (!useSuperPoint || kps.empty()) {
        auto orb = cv::ORB::create(1000);
        orb->detectAndCompute(gray, orbMask, kps, descs);
    }

    if (kps.empty() || descs.empty()) {
        LOGE("generateDoodle: no keypoints detected");
        return {};
    }

    if (!depthData || depthW <= 0 || depthH <= 0 || depthStride <= 0) {
        DoodleData fd;
        fd.keypoints = kps;
        fd.descriptors = descs.clone();
        return fd;
    }

    float fx = intr[0], fy = intr[1], cx = intr[2], cy = intr[3];
    float scaleX = (float)depthW  / (float)image.cols;
    float scaleY = (float)depthH  / (float)image.rows;

    std::vector<cv::KeyPoint>  validKps;
    std::vector<cv::Point3f>   pts3d;
    std::vector<int>           validIdx;

    // No far-plane rejection here: any depthMm >= 100 is accepted regardless of how large it is.
    // Not implemented -- a "too far" bucket isn't measured by this loop, so it's deliberately left
    // out of the counts/log below rather than declared and always logged as 0 (which would read as
    // a measured zero rather than "not checked").
    int tooClose = 0, missing = 0;

    for (int i = 0; i < (int)kps.size(); ++i) {
        const auto& kp = kps[i];
        int dx = std::max(0, std::min((int)std::round(kp.pt.x * scaleX), depthW - 1));
        int dy = std::max(0, std::min((int)std::round(kp.pt.y * scaleY), depthH - 1));

        const auto* row = reinterpret_cast<const uint16_t*>(depthData + (size_t)dy * depthStride);
        uint16_t val = row[dx];
        float depthMm = (float)(val & 0x1FFF);

        if (depthMm == 0) { missing++; continue; }
        if (depthMm < 100.0f) { tooClose++; continue; }

        float Z = depthMm / 1000.0f;
        float X = (kp.pt.x - cx) / fx * Z;
        float Y = (kp.pt.y - cy) / fy * Z;

        validKps.push_back(kp);
        pts3d.emplace_back(X, Y, Z);
        validIdx.push_back(i);
    }

    LOGI("generateDoodle: %zu/%zu keypoints have valid depth (scaleX=%.4f, scaleY=%.4f, depthW=%d, depthH=%d)",
         validKps.size(), kps.size(), scaleX, scaleY, depthW, depthH);
    if (validKps.empty()) {
        LOGE("generateDoodle: no valid depth. Counts: tooClose=%d, missing=%d (no far-plane check). Total kps=%zu",
             tooClose, missing, kps.size());
        return {};
    }

    // Build aligned descriptor matrix (rows matching validKps only)
    cv::Mat validDescs((int)validIdx.size(), descs.cols, descs.type());
    for (int i = 0; i < (int)validIdx.size(); ++i)
        descs.row(validIdx[i]).copyTo(validDescs.row(i));

    std::vector<float> pts3dFlat;
    pts3dFlat.reserve(pts3d.size() * 3);
    for (const auto& p : pts3d) {
        pts3dFlat.push_back(p.x);
        pts3dFlat.push_back(p.y);
        pts3dFlat.push_back(p.z);
    }

    DoodleData fd;
    fd.keypoints   = validKps;
    fd.points3d    = std::move(pts3dFlat);
    fd.descriptors = validDescs.clone();

    {
        std::lock_guard<std::mutex> lock(mMutex);
        invalidateRelocResultLocked();
        mWallDescriptors  = fd.descriptors.clone();
        // New capture = new doodle frame; paint placed in the old one is meaningless here.
        mPaintDescriptors.release();
        mPaintPoints3D.clear();
        mWallKeypoints3D  = std::move(pts3d);
        mDoodleBaseCount = (size_t)mWallDescriptors.rows;
        mWallLastSeen.assign(mWallKeypoints3D.size(), mPnpResultSeq.load(std::memory_order_relaxed));
        // The depth path supplies no partition. Clearing rather than leaving the previous
        // doodle's is not optional: those bytes index a point set that no longer exists.
        mWallRegions.clear();
        memcpy(mDoodleAnchorMatrix, mAnchorMatrix, 16 * sizeof(float));
        memcpy(mDoodleIntrinsics, intr, 4 * sizeof(float));
        if (viewMat) {
            memcpy(mDoodleViewMatrix, viewMat, 16 * sizeof(float));
            mCaptureUp = gravitypnp::upFromGlView(viewMat);
            mHasDoodleView = true; // enables plane-guided rectification at reloc time
            mDoodleViewStale = false;
            mDoodleViewDerived = false;
        }
    }

    return fd;
}
void MobileGS::getStageTimingsAndReset(float* out) {
    // Indices 0-3 (voxelUpdate/voxelKeyframe/surfaceMesh/draw) name stages of a splat-rendering
    // pipeline this engine does not implement -- there is no corresponding block of work in this
    // file to time, so reporting a number for them would be fabricated. Only index 4 (pnpReloc, see
    // the StageTimer in runRelocPass) is ever actually sampled. Report -1.0f for the unmeasured
    // slots, the same "not measured" sentinel used throughout this header, instead of a silent 0.0
    // that would read downstream as "this stage genuinely costs nothing."
    for (int i = 0; i < kStageCount; ++i) {
        if (i != 4) {
            out[i] = -1.0f;
            continue;
        }
        uint64_t n = mStageSamples[i].exchange(0, std::memory_order_relaxed);
        double acc = mStageAccumMs[i].exchange(0.0, std::memory_order_relaxed);
        // n==0 means no reloc pass ran between this poll and the last one (the worker only samples
        // a frame with >=8 correspondences, and the eval consumer polls at ~15Hz) -- that is
        // "not measured this interval", not "measured and cost nothing". -1.0f, same as every other
        // slot's sentinel, not a fabricated 0.0 that reads downstream as a genuinely free stage.
        out[i] = (n > 0) ? static_cast<float>(acc / static_cast<double>(n)) : -1.0f;
    }
}

void MobileGS::setStageEnabled(int stage, bool enabled) {
    // No stage's work is actually gated by this flag: only stage 4 (pnpReloc) is ever timed in this
    // file (see getStageTimingsAndReset), and it is not optional -- relocalization must run. The
    // previous implementation stored into an mStageEnabled array that nothing ever read, so toggling
    // it silently did nothing while looking like it skipped work. Rather than keep that dishonest
    // no-op quiet, log it so a caller relying on this to change cost finds out immediately.
    LOGE("setStageEnabled(stage=%d, enabled=%d) is a no-op: no stage's work is gated by this flag.",
         stage, enabled ? 1 : 0);
}

// ---- Area progress (PaintGrid) --------------------------------------------------------------------
namespace {
// Mean RGB (0..255) of a small window, or false when it falls outside the image.
bool sampleRgb(const cv::Mat& img, float u, float v, int half, cv::Vec3f& out) {
    const int x = (int)std::lround(u), y = (int)std::lround(v);
    if (x - half < 0 || y - half < 0 || x + half >= img.cols || y + half >= img.rows) return false;
    const cv::Scalar m = cv::mean(img(cv::Rect(x - half, y - half, 2 * half + 1, 2 * half + 1)));
    out = cv::Vec3f((float)m[0], (float)m[1], (float)m[2]);
    return true;
}
// RGB 0..255 -> Lab (L 0..100). Batched so one cvtColor serves a whole frame's samples.
void toLab(std::vector<cv::Vec3f>& rgb) {
    if (rgb.empty()) return;
    cv::Mat m((int)rgb.size(), 1, CV_32FC3, rgb.data());
    m /= 255.0f;
    cv::cvtColor(m, m, cv::COLOR_RGB2Lab);
}
// Lighting normalisation: subtract the median L of the set, so a global brightness change (sun,
// shade, exposure) moves nothing. Chroma is kept as is.
void normaliseL(std::vector<cv::Vec3f>& lab) {
    if (lab.empty()) return;
    std::vector<float> L; L.reserve(lab.size());
    for (auto& c : lab) L.push_back(c[0]);
    std::nth_element(L.begin(), L.begin() + L.size() / 2, L.end());
    const float med = L[L.size() / 2];
    for (auto& c : lab) c[0] -= med;
}
// L is weighted down: shading varies luminance far more than chroma across one wall.
float colourDist(const cv::Vec3f& a, const cv::Vec3f& b) {
    const float dL = 0.5f * (a[0] - b[0]), da = a[1] - b[1], db = a[2] - b[2];
    return std::sqrt(dL * dL + da * da + db * db);
}
constexpr float kGridChange = 14.0f;   // a cell left its bare-wall peers
constexpr float kGridMatch  = 12.0f;   // two colours are "the same paint"
constexpr int   kGridConfirm = 2;      // consecutive agreeing ticks before a cell latches painted
}

bool MobileGS::sameDesign(const PaintGrid& a, const PaintGrid& b) {
    const size_t n = b.weight.size();
    if (a.weight.size() != n || a.designRgb.size() != n || b.designRgb.size() != n) return false;
    auto luma = [](const cv::Vec3f& c) { return 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]; };
    int either = 0, reshaped = 0, both = 0;
    double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0, rgbDiff = 0;
    for (size_t i = 0; i < n; ++i) {
        const bool inA = a.weight[i] > 0, inB = b.weight[i] > 0;
        if (!inA && !inB) continue;
        ++either;
        if (inA != inB || std::abs(a.weight[i] - b.weight[i]) > 0.25f) ++reshaped;
        if (!inA || !inB) continue;
        ++both;
        const double x = luma(a.designRgb[i]), y = luma(b.designRgb[i]);
        sx += x; sy += y; sxx += x * x; syy += y * y; sxy += x * y;
        rgbDiff += cv::norm(a.designRgb[i] - b.designRgb[i]);
    }
    // The opaque outline must be the same (within 5% of its cells) ...
    if (both == 0 || reshaped * 20 > either) return false;
    const double vx = sxx / both - (sx / both) * (sx / both), vy = syy / both - (sy / both) * (sy / both);
    constexpr double kFlatVar = 25.0;   // 5 grey levels of spread
    // ... and so must the picture: the pattern of light and dark, which a tone edit keeps. A flat
    // design has no pattern, so its colour has to do.
    if (vx < kFlatVar && vy < kFlatVar) return rgbDiff / both < 40.0;
    if (vx < kFlatVar || vy < kFlatVar) return false;
    return (sxy / both - (sx / both) * (sy / both)) / std::sqrt(vx * vy) >= 0.8;
}

void MobileGS::buildPaintGridLocked(const cv::Mat& composite, const std::vector<cv::Point2f>& featurePts) {
    PaintGrid g;
    const int W = composite.cols, Hh = composite.rows;
    if (W <= 0 || Hh <= 0) { mGrid = g; return; }
    g.cols = 24;
    g.rows = std::max(4, std::min(48, (int)std::lround(24.0 * Hh / (double)W)));
    const int n = g.cols * g.rows;
    g.weight.assign(n, 0.0f); g.cluster.assign(n, -1); g.features.assign(n, {});
    g.painted.assign(n, 0); g.pending.assign(n, 0); g.paper.assign(n, 0);
    g.expect.assign(n, 0.0f); g.gone.assign(n, 0);
    g.designRgb.assign(n, cv::Vec3f());

    cv::Mat rgba;
    if (composite.channels() == 4) rgba = composite;
    else if (composite.channels() == 3) cv::cvtColor(composite, rgba, cv::COLOR_RGB2RGBA);
    else cv::cvtColor(composite, rgba, cv::COLOR_GRAY2RGBA);

    std::vector<cv::Vec3f> cellRgb(n);
    std::vector<int> used;
    for (int r = 0; r < g.rows; ++r) for (int c = 0; c < g.cols; ++c) {
        const int x0 = c * W / g.cols, x1 = (c + 1) * W / g.cols;
        const int y0 = r * Hh / g.rows, y1 = (r + 1) * Hh / g.rows;
        if (x1 <= x0 || y1 <= y0) continue;
        const cv::Mat cell = rgba(cv::Rect(x0, y0, x1 - x0, y1 - y0));
        std::vector<cv::Mat> ch; cv::split(cell, ch);
        cv::Mat opaque = ch[3] > 32;
        const int on = cv::countNonZero(opaque);
        const int idx = r * g.cols + c;
        g.weight[idx] = (float)on / (float)cell.total();
        if (on == 0) continue;
        const cv::Scalar m = cv::mean(cell, opaque);
        cellRgb[idx] = cv::Vec3f((float)m[0], (float)m[1], (float)m[2]);
        g.designRgb[idx] = cellRgb[idx];
        used.push_back(idx);
    }
    // Paper: cells where the design is as light as the bare wall it goes on. They are not "unpainted",
    // there is nothing to paint (the pale fog around a figure), so counting them in the denominator
    // capped a fully painted figure at its own share of the design. The bar is the design's lightest
    // tones (within kPaperBand of its 90th-percentile cell, and light in absolute terms), and only on
    // a light wall: with no photo a light wall is assumed, with a dark one nothing is paper (light
    // paint on dark, where the light cells ARE the work).
    {
        std::vector<float> luma;
        for (int idx : used) luma.push_back(0.299f * cellRgb[idx][0] + 0.587f * cellRgb[idx][1] + 0.114f * cellRgb[idx][2]);
        bool lightWall = true;
        if (!mCaptureRgb.empty()) {
            cv::Mat gw; cv::cvtColor(mCaptureRgb, gw, cv::COLOR_RGB2GRAY);
            lightWall = cv::mean(gw)[0] >= kPaperMinWallLuma;
        }
        if (lightWall && luma.size() >= 8) {
            std::vector<float> sorted = luma; std::sort(sorted.begin(), sorted.end());
            const float p90 = sorted[(size_t)((sorted.size() - 1) * 0.9f)];
            const float bar = std::max(p90 - kPaperBand, kPaperMinDesignLuma);
            for (size_t j = 0; j < used.size(); ++j) if (luma[j] >= bar) g.paper[(size_t)used[j]] = 1;
            g.hasPaper = true;
        }
    }
    // The design's hard tone layers (four-tone posterize: flat fills, no gradients), per cell, against
    // the paper's own tone. The fill pass asks whether the wall has gone that far dark there.
    if (g.hasPaper) {
        const cv::Mat tone = designfilters::apply(designfilters::kPosterize4, composite);
        if (!tone.empty() && tone.size() == composite.size()) {
            std::vector<float> cellTone((size_t)n, -1.0f), paperTones;
            for (int idx : used) {
                const int r = idx / g.cols, c = idx % g.cols;
                const cv::Rect rc(c * W / g.cols, r * Hh / g.rows, (c + 1) * W / g.cols - c * W / g.cols,
                                  (r + 1) * Hh / g.rows - r * Hh / g.rows);
                if (rc.width <= 0 || rc.height <= 0) continue;
                cellTone[(size_t)idx] = (float)cv::mean(tone(rc))[0];
                if (g.paper[(size_t)idx]) paperTones.push_back(cellTone[(size_t)idx]);
            }
            if (!paperTones.empty()) {
                std::nth_element(paperTones.begin(), paperTones.begin() + paperTones.size() / 2, paperTones.end());
                const float paperTone = std::max(1.0f, paperTones[paperTones.size() / 2]);
                for (int idx : used) {
                    if (g.paper[(size_t)idx] || cellTone[(size_t)idx] < 0) continue;
                    const float ratio = cellTone[(size_t)idx] / paperTone;
                    if (1.0f - ratio >= kFillMinContrast) g.expect[(size_t)idx] = std::max(0.02f, ratio);
                }
            }
        }
    }
    for (int i = 0; i < (int)featurePts.size(); ++i) {
        const int c = std::min(g.cols - 1, std::max(0, (int)(featurePts[i].x * g.cols / W)));
        const int r = std::min(g.rows - 1, std::max(0, (int)(featurePts[i].y * g.rows / Hh)));
        g.features[r * g.cols + c].push_back(i);
    }
    if (!used.empty()) {
        std::vector<cv::Vec3f> lab; for (int i : used) lab.push_back(cellRgb[i]);
        toLab(lab);
        g.k = std::min<int>(8, (int)used.size());
        cv::Mat samples((int)lab.size(), 3, CV_32F);
        for (int i = 0; i < (int)lab.size(); ++i) {
            samples.at<float>(i, 0) = 0.5f * lab[i][0];
            samples.at<float>(i, 1) = lab[i][1];
            samples.at<float>(i, 2) = lab[i][2];
        }
        cv::Mat labels, centers;
        cv::theRNG().state = 0x6772616666ULL; // deterministic clustering for a given design
        cv::kmeans(samples, g.k, labels,
                   cv::TermCriteria(cv::TermCriteria::EPS + cv::TermCriteria::COUNT, 20, 0.5),
                   3, cv::KMEANS_PP_CENTERS, centers);
        for (int i = 0; i < (int)used.size(); ++i) g.cluster[used[i]] = labels.at<int>(i);
    }
    {
        std::vector<int> patchKey((size_t)n, -1);
        for (int i = 0; i < n; ++i) if (g.weight[i] > 0) patchKey[(size_t)i] = g.cluster[i];
        g.patch = shapematch::label(patchKey, g.cols, g.rows);
    }
    g.paintSum.assign(g.k, cv::Vec3f()); g.paintN.assign(g.k, 0);

    // Re-registration of the same design (a tone edit, a reload) keeps what has been painted: the
    // wall didn't change because the composite did. A different design of the same shape does not:
    // its cells are different work.
    if (mGrid.cols == g.cols && mGrid.rows == g.rows && sameDesign(mGrid, g)) {
        g.painted = mGrid.painted;
        // k-means labels are arbitrary from one run to the next: each new cluster takes the paint of
        // the old cluster most of its cells were in.
        for (int k = 0; k < g.k; ++k) {
            std::vector<int> votes((size_t)mGrid.k, 0);
            for (int i = 0; i < n; ++i)
                if (g.cluster[i] == k && mGrid.cluster[i] >= 0 && mGrid.cluster[i] < mGrid.k) ++votes[(size_t)mGrid.cluster[i]];
            const auto best = std::max_element(votes.begin(), votes.end());
            if (best == votes.end() || *best == 0) continue;
            const size_t old = (size_t)(best - votes.begin());
            g.paintSum[k] = mGrid.paintSum[old];
            g.paintN[k] = mGrid.paintN[old];
        }
        // Every bare-wall array together: updatePaintGrid sizes them all off base alone.
        g.base = mGrid.base; g.hasBase = mGrid.hasBase; g.baseGroup = mGrid.baseGroup;
        g.baseClean = mGrid.baseClean; g.hasBaseClean = mGrid.hasBaseClean; g.baseLuma = mGrid.baseLuma;
        g.baseGroupsBuilt = mGrid.baseGroupsBuilt;
        mPendingGridRestore.clear();
    } else if (!mPendingGridRestore.empty()) {
        // A saved state for this same grid shape (restorePaintGrid ran before the design registered).
        const uint8_t* p = mPendingGridRestore.data();
        int32_t hdr[3]; memcpy(hdr, p, sizeof(hdr));
        const size_t need = sizeof(hdr) + (size_t)hdr[0] * hdr[1] + (size_t)hdr[2] * 4 * sizeof(float);
        if (hdr[0] == g.cols && hdr[1] == g.rows && hdr[2] == g.k && mPendingGridRestore.size() >= need) {
            memcpy(g.painted.data(), p + sizeof(hdr), (size_t)n);
            const float* f = reinterpret_cast<const float*>(p + sizeof(hdr) + n);
            for (int k = 0; k < g.k; ++k) {
                g.paintSum[k] = cv::Vec3f(f[4*k], f[4*k+1], f[4*k+2]);
                g.paintN[k] = (int)f[4*k+3];
            }
            mPendingGridRestore.clear();   // used once: a later design must not receive it too
        }
    }
    mGridPredatesDoodle = false;
    mGrid = std::move(g);
}

bool MobileGS::autoFitDesign(float* out5, bool minimumEvidence) {
    // Fewest agreeing matches for a fit to be possible at all: two fix any similarity, a third tests it.
    constexpr int kPossible = 3;
    cv::Mat photoRgb, designGray, cleanDescs, wallDescs; float K[4] = {0, 0, 0, 0}; float fpFromDesign[16]; float halfW, halfH;
    std::vector<cv::Point2f> cleanPx;   // the bare wall (clean-wall photo) in the capture photo's pixels
    std::vector<cv::Point3f> wall;
    // The Doodle builder's design features: the artwork's own, then each filter's target set (places
    // a filter chose, described on the unfiltered design and on the filtered one). Paint that only resembles a filtered
    // version of the design (a stencil, a posterized fill, a sketch) is found by that filter's set.
    struct FitSet { std::vector<cv::Point2f> pts; cv::Mat descs; };
    std::vector<FitSet> sets;
    // What the fit was computed from, to check nothing was replaced while matching. photoRef shares
    // the capture photo's buffer, so that buffer cannot be freed and reused under the same address.
    cv::Mat photoRef; long artworkGen = 0;
    // A design registered just now is still having its filter sets built; the slow filters (sketch,
    // stencil) finish last and may be the only ones that find the paint. Wait for that build.
    joinFilterBuild();
    {
        std::lock_guard<std::mutex> lock(mMutex);
        // The paint is looked for in two places: the capture photo, and the Doodle itself. The Doodle
        // starts as marks drawn for reloc, but once paint covers them (a Doodle grown from live frames
        // that matched the design, or one captured over paint) its rows are paint, on the wall plane.
        // Either one is enough.
        const bool havePhoto = !mCaptureRgb.empty() && mCaptureIntr[0] > 0 && mCaptureIntr[1] > 0;
        const bool haveDoodle = !mWallDescriptors.empty() && (size_t)mWallDescriptors.rows == mWallKeypoints3D.size();
        if (mArtworkGray.empty() || !mHasDesignPlacement || !(mDesignHalfW > 0) || !(mDesignHalfH > 0) ||
            mWallKeypoints3D.size() < 12 || !(havePhoto || haveDoodle)) {
            mLastAutoFitResult.store(kAutoFitNotReady, std::memory_order_relaxed);
            return false;
        }
        if (havePhoto) {
            photoRgb = mCaptureRgb.clone(); photoRef = mCaptureRgb;
            memcpy(K, mCaptureIntr, sizeof(K));
            // The bare wall, when a clean-wall photo is registered to this capture photo.
            if (!mCleanWallRgb.empty() && mCleanFeatSrc.data == mCleanWallRgb.data && mCleanWallRgb.size() == mCaptureRgb.size()) {
                cleanPx = mCleanFeatPx; cleanDescs = mCleanFeatDescs.clone();
            }
        }
        if (haveDoodle) wallDescs = mWallDescriptors.clone();
        designGray = mArtworkGray.clone(); artworkGen = mArtworkGeneration;
        memcpy(fpFromDesign, mDesignFpFromDesign, sizeof(fpFromDesign));
        halfW = mDesignHalfW; halfH = mDesignHalfH; wall = mWallKeypoints3D;
        if (!mArtworkDescriptors.empty() && mArtworkKeypoints2D.size() == (size_t)mArtworkDescriptors.rows)
            sets.push_back({mArtworkKeypoints2D, mArtworkDescriptors.clone()});
        for (const auto& ts : mTargetSets)
            if (!ts.descs.empty() && ts.pts.size() == (size_t)ts.descs.rows) sets.push_back({ts.pts, ts.descs.clone()});
    }
    // Everything below assumes the doodle frame is the capture camera's (photo rays leave its origin,
    // and the design placement is in it). That holds for ARCore metric/depth doodles and is false for
    // a standalone SphereSLAM fingerprint (the centred page frame: the wall plane passes through the
    // origin, so every ray/plane intersection is at lambda = 0). Refuse up front with a reason.
    if (!doodleFrameIsCaptureCamera(wall)) {
        mLastAutoFitResult.store(kAutoFitPageFrame, std::memory_order_relaxed);
        LOGI("autoFitDesign: doodle frame is a centred page frame (standalone), not a capture "
             "camera -- auto-fit needs a capture-camera doodle; skipped");
        return false;
    }
    mLastAutoFitResult.store(kAutoFitNoFit, std::memory_order_relaxed);
    const glm::mat4 designFromFp = glm::inverse(glm::make_mat4(fpFromDesign));
    auto toDesign = [&](double x, double y, double z) {
        const glm::vec4 X = designFromFp * glm::vec4((float)x, (float)y, (float)z, 1.0f);
        return cv::Point2f(X.x, X.y);
    };
    const cv::Point2f kNoPoint(std::numeric_limits<float>::quiet_NaN(), std::numeric_limits<float>::quiet_NaN());

    // The photo is described in the design features' type (ORB when the Doodle is ORB), so every set
    // can be matched against it.
    const int descType = !wallDescs.empty() ? wallDescs.type() : (!sets.empty() ? sets.front().descs.type() : CV_32F);
    const bool wantOrb = descType == CV_8U;
    auto detect = [&](const cv::Mat& g, std::vector<cv::KeyPoint>& k, cv::Mat& d) {
        if (wantOrb || !(mSuperPoint.isLoaded() && mSuperPoint.detect(g, k, d)) || k.empty())
            cv::ORB::create(2000)->detectAndCompute(g, cv::noArray(), k, d);
    };
    // The capture photo: each feature's ray from the capture camera, onto the wall plane fitted to the
    // Doodle's points (in design-local metres; NaN where a ray misses the plane).
    std::vector<cv::KeyPoint> pk; cv::Mat photoDescs; std::vector<cv::Point2f> photoLocal;
    if (!photoRgb.empty()) {
        cv::Mat data((int)wall.size(), 3, CV_32F);
        for (int i = 0; i < (int)wall.size(); ++i) {
            data.at<float>(i, 0) = wall[i].x; data.at<float>(i, 1) = wall[i].y; data.at<float>(i, 2) = wall[i].z;
        }
        cv::PCA pca(data, cv::Mat(), cv::PCA::DATA_AS_ROW);
        cv::Vec3d nrm(pca.eigenvectors.at<float>(2, 0), pca.eigenvectors.at<float>(2, 1), pca.eigenvectors.at<float>(2, 2));
        const cv::Vec3d cen(pca.mean.at<float>(0, 0), pca.mean.at<float>(0, 1), pca.mean.at<float>(0, 2));
        cv::Mat photoGray; cv::cvtColor(photoRgb, photoGray, cv::COLOR_RGB2GRAY);
        normalizeForFeatures(photoGray);
        detect(photoGray, pk, photoDescs);
        if (cv::norm(nrm) > 1e-6 && (int)pk.size() >= (minimumEvidence ? kPossible : 20)) {
            nrm /= cv::norm(nrm);
            const double pd = nrm.dot(cen);
            for (const auto& kp : pk) {
                const cv::Vec3d dir((kp.pt.x - K[2]) / K[0], (kp.pt.y - K[3]) / K[1], 1.0);
                const double den = nrm.dot(dir);
                const double lam = std::abs(den) < 1e-6 ? -1.0 : pd / den;
                photoLocal.push_back(lam > 0 ? toDesign(lam * dir[0], lam * dir[1], lam * dir[2]) : kNoPoint);
            }
        } else {
            pk.clear(); photoDescs.release();
        }
    }
    // Drop the photo's unchanged bare wall before matching: a photo feature the clean-wall photo has
    // too, at the same place and uniquely (Lowe's ratio), is the wall's own texture -- there from start
    // to finish, never paint. Dropped up front, it can neither answer for the design nor make a real
    // paint match look ambiguous in the ratio test below.
    if (!cleanDescs.empty() && cleanDescs.type() == photoDescs.type() && cleanDescs.cols == photoDescs.cols &&
        cleanDescs.rows >= 2) {
        cv::Ptr<cv::DescriptorMatcher> cm = photoDescs.type() == CV_32F
            ? cv::DescriptorMatcher::create(cv::DescriptorMatcher::BRUTEFORCE)
            : cv::DescriptorMatcher::create(cv::DescriptorMatcher::BRUTEFORCE_HAMMING);
        std::vector<std::vector<cv::DMatch>> ck; cm->knnMatch(photoDescs, cleanDescs, ck, 2);
        const double r2 = kCleanWallRegistrationPx * kCleanWallRegistrationPx;
        std::vector<cv::KeyPoint> keepK; cv::Mat keepD; std::vector<cv::Point2f> keepL;
        for (size_t q = 0; q < pk.size(); ++q) {
            bool bare = false;
            if (q < ck.size() && ck[q].size() == 2 && ck[q][0].distance < kCleanWallMatchRatio * ck[q][1].distance) {
                const cv::Point2f& c = cleanPx[(size_t)ck[q][0].trainIdx];
                const double ex = c.x - pk[q].pt.x, ey = c.y - pk[q].pt.y;
                bare = ex * ex + ey * ey <= r2;
            }
            if (bare) continue;
            keepK.push_back(pk[q]); keepD.push_back(photoDescs.row((int)q)); keepL.push_back(photoLocal[q]);
        }
        pk.swap(keepK); photoDescs = keepD; photoLocal.swap(keepL);
    }

    // What the design is matched against, each row with its place on the wall in the CURRENT
    // design-local frame: the photo (above), and the Doodle (its rows are on the wall plane already).
    struct Target { const cv::Mat* descs; const std::vector<cv::Point2f>* local; };
    std::vector<cv::Point2f> wallLocal;
    for (const auto& p : wall) wallLocal.push_back(toDesign(p.x, p.y, p.z));
    std::vector<Target> targets;
    if (!photoDescs.empty()) targets.push_back({&photoDescs, &photoLocal});
    if (!wallDescs.empty()) targets.push_back({&wallDescs, &wallLocal});

    // Paint in the opposite tone of the design (light on dark): the inverted design, described as is.
    {
        std::vector<cv::KeyPoint> dk; FitSet fs; detect(255 - designGray, dk, fs.descs);
        for (const auto& kp : dk) fs.pts.push_back(kp.pt);
        sets.push_back(std::move(fs));
    }

    const std::vector<int> wallPointRows = repeatedPointRows(wall);
    const std::vector<int> noRepeats;
    const float W = (float)designGray.cols, Hh = (float)designGray.rows;
    int bestInl = 0; cv::Mat bestM;
    for (const Target& t : targets) {
        const cv::Mat& td = *t.descs;
        for (const FitSet& fs : sets) {
            const cv::Mat& dd = fs.descs;
            if ((int)fs.pts.size() < (minimumEvidence ? kPossible : 20) || dd.type() != td.type() || dd.cols != td.cols) continue;
            cv::Ptr<cv::DescriptorMatcher> m = dd.type() == CV_32F
                ? cv::DescriptorMatcher::create(cv::DescriptorMatcher::BRUTEFORCE)
                : cv::DescriptorMatcher::create(cv::DescriptorMatcher::BRUTEFORCE_HAMMING);
            const std::vector<int>& pointRows = t.descs == &wallDescs && wall.size() == (size_t)td.rows
                ? wallPointRows : noRepeats;
            std::vector<std::vector<cv::DMatch>> km;
            m->knnMatch(dd, td, km, pointRows.empty() ? 2 : kRepeatedPointNeighbours);
            std::vector<cv::Point2f> src, dst;
            for (auto& mm : km) {
                if (mm.size() < 2 || !passesPointRatio(mm, pointRows, 0.8f)) continue;
                const cv::Point2f& to = (*t.local)[(size_t)mm[0].trainIdx];
                if (!std::isfinite(to.x) || !std::isfinite(to.y)) continue;
                // Design pixel -> design-local metres at the CURRENT extents.
                const cv::Point2f dp = fs.pts[mm[0].queryIdx];
                src.emplace_back(halfW * (2.0f * dp.x / W - 1.0f), halfH * (1.0f - 2.0f * dp.y / Hh));
                dst.push_back(to);
            }
            if ((int)src.size() < (minimumEvidence ? kPossible : 12)) continue;
            std::vector<uchar> inl;
            cv::Mat M = cv::estimateAffinePartial2D(src, dst, inl, cv::RANSAC, 0.03, 2000, 0.995);
            const int n = M.empty() ? 0 : cv::countNonZero(inl);
            // Confidence: enough agreeing matches, and a fair share of those that survived the ratio test.
            const bool confident = minimumEvidence ? n >= kPossible : (n >= 15 && n * 4 >= (int)src.size());
            if (confident && n > bestInl) { bestInl = n; bestM = M; }
        }
    }
    if (bestM.empty()) return false;
    // The fit is relative to the placement, design, Doodle and photo snapshotted above. Any of them
    // replaced while matching would have it applied to the wrong thing. The Doodle may only have GROWN
    // meanwhile (self-grow appends): the rows matched against are still there, unchanged.
    {
        std::lock_guard<std::mutex> lock(mMutex);
        const bool wallKept = mWallKeypoints3D.size() >= wall.size() &&
            std::equal(wall.begin(), wall.end(), mWallKeypoints3D.begin()) &&
            (wallDescs.empty() || (mWallDescriptors.rows >= wallDescs.rows && mWallDescriptors.type() == wallDescs.type() &&
                                   mWallDescriptors.cols == wallDescs.cols &&
                                   cv::norm(mWallDescriptors.rowRange(0, wallDescs.rows), wallDescs, cv::NORM_INF) == 0.0));
        if (!mHasDesignPlacement || mDesignHalfW != halfW || mDesignHalfH != halfH ||
            memcmp(mDesignFpFromDesign, fpFromDesign, sizeof(fpFromDesign)) != 0 ||
            mArtworkGeneration != artworkGen || mCaptureRgb.data != photoRef.data ||
            (!photoRef.empty() && memcmp(mCaptureIntr, K, sizeof(K)) != 0) || !wallKept) {
            LOGI("autoFitDesign: placement, design, Doodle or photo changed while matching; fit dropped");
            return false;
        }
    }
    const double a = bestM.at<double>(0, 0), b = bestM.at<double>(1, 0);
    const double k = std::sqrt(a * a + b * b);
    if (!(k > 0) || !std::isfinite(k)) return false;   // degenerate only; no scale bounds
    out5[0] = (float)bestM.at<double>(0, 2);
    out5[1] = (float)bestM.at<double>(1, 2);
    out5[2] = (float)std::atan2(b, a);
    out5[3] = (float)k;
    out5[4] = (float)bestInl;
    mLastAutoFitResult.store(kAutoFitOk, std::memory_order_relaxed);
    LOGI("autoFitDesign: %d inliers, t=(%.3f,%.3f) m, rot=%.1f deg, scale x%.3f",
         bestInl, out5[0], out5[1], out5[2] * 57.2958f, out5[3]);
    return true;
}

void MobileGS::setCaptureImage(const cv::Mat& img, const float* intr4) {
    if (img.empty() || !(intr4[0] > 0) || !(intr4[1] > 0)) return;
    cv::Mat rgb;
    if (img.channels() == 4) cv::cvtColor(img, rgb, cv::COLOR_RGBA2RGB);
    else if (img.channels() == 1) cv::cvtColor(img, rgb, cv::COLOR_GRAY2RGB);
    else rgb = img.clone();
    float k[4] = {intr4[0], intr4[1], intr4[2], intr4[3]};
    // The saved target photo may not be at the intrinsics' resolution; the principal point sits near
    // the centre, so rescale when the two disagree by more than a quarter.
    const float sx = rgb.cols / (2.0f * k[2]), sy = rgb.rows / (2.0f * k[3]);
    if (std::abs(sx - 1.0f) > 0.25f || std::abs(sy - 1.0f) > 0.25f) { k[0] *= sx; k[2] *= sx; k[1] *= sy; k[3] *= sy; }
    // Colour sampling needs nothing finer than this.
    const float down = 640.0f / (float)std::max(rgb.cols, rgb.rows);
    if (down < 1.0f) {
        cv::resize(rgb, rgb, cv::Size(), down, down, cv::INTER_AREA);
        for (float& v : k) v *= down;
    }
    std::lock_guard<std::mutex> lock(mMutex);
    mCaptureRgb = rgb;
    memcpy(mCaptureIntr, k, 4 * sizeof(float));
    ++mCaptureSeq;
    mCaptureDoodleHead.assign(mWallKeypoints3D.begin(),
                              mWallKeypoints3D.begin() + (long)std::min<size_t>(8, mWallKeypoints3D.size()));
    registerCleanWallLocked();   // a clean-wall photo given first was waiting for this
    // Bare-wall colours already latched stay: they are design-relative, and a photo taken later in
    // the job (a re-capture mid-mural) shows paint where the earlier one showed bare wall. The new
    // photo only fills the cells that have no bare-wall colour yet (and never a painted cell).
    std::fill(mGrid.baseGroup.begin(), mGrid.baseGroup.end(), -1);
    mGrid.baseGroupsBuilt = false;
    std::fill(mGrid.hasBaseClean.begin(), mGrid.hasBaseClean.end(), 0);
}

void MobileGS::registerCleanWallLocked() {
    mCleanWallRgb.release(); mCleanWallValid.release();
    if (mCleanWallRaw.empty()) { mCleanWallStatus.store(kCleanNone, std::memory_order_relaxed); return; }
    if (mCaptureRgb.empty()) { mCleanWallStatus.store(kCleanPending, std::memory_order_relaxed); return; }
    auto features = [&](const cv::Mat& rgb, std::vector<cv::KeyPoint>& kps, cv::Mat& descs) {
        cv::Mat gray; cv::cvtColor(rgb, gray, cv::COLOR_RGB2GRAY);
        normalizeForFeatures(gray);
        cv::ORB::create(2000)->detectAndCompute(gray, cv::noArray(), kps, descs);
    };
    std::vector<cv::KeyPoint> ck, pk; cv::Mat cd, pd;
    features(mCleanWallRaw, ck, cd);
    features(mCaptureRgb, pk, pd);
    bool ok = false;
    cv::Mat H;
    if (cd.rows >= 30 && pd.rows >= 30) {
        std::vector<std::vector<cv::DMatch>> knn;
        cv::BFMatcher(cv::NORM_HAMMING).knnMatch(cd, pd, knn, 2);
        std::vector<cv::Point2f> src, dst;
        for (const auto& m : knn) {
            if (m.size() < 2 || !(m[0].distance < kCleanWallMatchRatio * m[1].distance)) continue;
            src.push_back(ck[(size_t)m[0].queryIdx].pt);
            dst.push_back(pk[(size_t)m[0].trainIdx].pt);
        }
        if (src.size() >= 30) {
            std::vector<uchar> inl;
            H = cv::findHomography(src, dst, cv::RANSAC, kCleanWallRegistrationPx, inl);
            const int n = H.empty() ? 0 : cv::countNonZero(inl);
            if (n >= 25 && n * 100 >= 35 * (int)src.size()) {
                // Reject a collapsed or wildly stretched mapping: both photos are of the same wall,
                // taken from about the same place.
                const double det = H.at<double>(0, 0) * H.at<double>(1, 1) - H.at<double>(0, 1) * H.at<double>(1, 0);
                ok = det > 0.25 && det < 4.0;
            }
        }
    }
    if (!ok) { mCleanWallStatus.store(kCleanFailed, std::memory_order_relaxed); return; }
    // Where the homography reaches beyond the clean photo there is nothing real to compare with. Warp
    // an all-valid mask beside the image (constant border, not replicated edge colour) and keep only
    // cells well inside its support, so a shifted or turned photo leaves its unsupported margin as
    // no-data instead of repeating the nearest edge colour.
    cv::warpPerspective(mCleanWallRaw, mCleanWallRgb, H, mCaptureRgb.size(), cv::INTER_LINEAR, cv::BORDER_CONSTANT);
    cv::Mat support(mCleanWallRaw.size(), CV_8UC1, cv::Scalar(255));
    cv::warpPerspective(support, mCleanWallValid, H, mCaptureRgb.size(), cv::INTER_NEAREST, cv::BORDER_CONSTANT);
    cv::erode(mCleanWallValid, mCleanWallValid, cv::getStructuringElement(cv::MORPH_RECT, cv::Size(9, 9)));
    mCleanWallStatus.store(kCleanRegistered, std::memory_order_relaxed);
    std::fill(mGrid.hasBaseClean.begin(), mGrid.hasBaseClean.end(), 0);

    detectCleanWallFeaturesLocked();
}

void MobileGS::detectCleanWallFeaturesLocked() {
    // The bare wall's features, in the wall doodle's descriptor type so live frames can be compared
    // with them, and only where the warp has real clean-wall pixels.
    mCleanFeatPx.clear(); mCleanFeatDescs.release(); mCleanFeatSrc.release();
    mCleanFeatTriedFor = mCleanWallRgb.data; mCleanFeatTriedType = mWallDescriptors.type();
    if (mCleanWallRgb.empty() || !mFeatureDetector) return;
    cv::Mat gray; cv::cvtColor(mCleanWallRgb, gray, cv::COLOR_RGB2GRAY);
    normalizeForFeatures(gray);
    std::vector<cv::KeyPoint> kps; cv::Mat descs;
    const bool sp = mWallDescriptors.type() == CV_32F && mSuperPoint.isLoaded() && mSuperPoint.detect(gray, kps, descs);
    if (!sp) { kps.clear(); descs.release(); mFeatureDetector->detectAndCompute(gray, mCleanWallValid, kps, descs); }
    for (int r = 0; r < descs.rows && r < (int)kps.size(); ++r) {
        const cv::Point2f& p = kps[(size_t)r].pt;
        const int x = (int)std::lround(p.x), y = (int)std::lround(p.y);
        if (x < 0 || y < 0 || x >= mCleanWallValid.cols || y >= mCleanWallValid.rows || !mCleanWallValid.at<uchar>(y, x)) continue;
        mCleanFeatPx.push_back(p);
        mCleanFeatDescs.push_back(descs.row(r));
    }
    mCleanFeatSrc = mCleanWallRgb;
    mCleanExclFor = nullptr;   // re-place on the wall
}

void MobileGS::cleanWallExclusionLocked(cv::Mat& descs, std::vector<cv::Point3f>& pts) {
    descs.release(); pts.clear();
    // Detected before the doodle existed (or under another descriptor type): detect again, once.
    if (!mCleanWallRgb.empty() && !mWallDescriptors.empty() &&
        (mCleanFeatTriedFor != mCleanWallRgb.data || mCleanFeatTriedType != mWallDescriptors.type()))
        detectCleanWallFeaturesLocked();
    // Current only for the registered clean-wall photo, and placeable only through a capture camera.
    if (mCleanWallRgb.empty() || mCleanFeatSrc.data != mCleanWallRgb.data || mCleanFeatDescs.empty() ||
        !(mCaptureIntr[0] > 0) || !(mCaptureIntr[1] > 0) || mWallKeypoints3D.size() < 12) return;
    if (mCleanExclFor != mCleanWallRgb.data || mCleanExclWallN != mWallKeypoints3D.size() ||
        mCleanExclDoodleGen != mDoodleGeneration) {
        mCleanExclFor = mCleanWallRgb.data; mCleanExclWallN = mWallKeypoints3D.size(); mCleanExclDoodleGen = mDoodleGeneration;
        mCleanExclDescs.release(); mCleanExclPts.clear();
        if (!doodleFrameIsCaptureCamera(mWallKeypoints3D)) return;
        // The wall plane in the doodle (= capture camera) frame; each clean-wall pixel's ray lands on it.
        cv::Mat data((int)mWallKeypoints3D.size(), 3, CV_32F);
        for (int i = 0; i < data.rows; ++i) {
            data.at<float>(i, 0) = mWallKeypoints3D[(size_t)i].x;
            data.at<float>(i, 1) = mWallKeypoints3D[(size_t)i].y;
            data.at<float>(i, 2) = mWallKeypoints3D[(size_t)i].z;
        }
        cv::PCA pca(data, cv::Mat(), cv::PCA::DATA_AS_ROW);
        cv::Vec3d n(pca.eigenvectors.at<float>(2, 0), pca.eigenvectors.at<float>(2, 1), pca.eigenvectors.at<float>(2, 2));
        if (cv::norm(n) < 1e-9) return;
        n /= cv::norm(n);
        const double pd = n.dot(cv::Vec3d(pca.mean.at<float>(0, 0), pca.mean.at<float>(0, 1), pca.mean.at<float>(0, 2)));
        for (int r = 0; r < mCleanFeatDescs.rows; ++r) {
            const cv::Point2f& p = mCleanFeatPx[(size_t)r];
            const cv::Vec3d dir((p.x - mCaptureIntr[2]) / mCaptureIntr[0], (p.y - mCaptureIntr[3]) / mCaptureIntr[1], 1.0);
            const double den = n.dot(dir);
            if (std::abs(den) < 1e-9) continue;
            const double lam = pd / den;
            if (!(lam > 0) || !std::isfinite(lam)) continue;
            mCleanExclPts.emplace_back((float)(lam * dir[0]), (float)(lam * dir[1]), (float)(lam * dir[2]));
            mCleanExclDescs.push_back(mCleanFeatDescs.row(r));
        }
    }
    descs = mCleanExclDescs.clone();
    pts = mCleanExclPts;
}

bool MobileGS::setCleanWallImage(const cv::Mat& img) {
    if (img.empty()) return false;
    cv::Mat rgb;
    if (img.channels() == 4) cv::cvtColor(img, rgb, cv::COLOR_RGBA2RGB);
    else if (img.channels() == 1) cv::cvtColor(img, rgb, cv::COLOR_GRAY2RGB);
    else rgb = img.clone();
    const float down = 640.0f / (float)std::max(rgb.cols, rgb.rows);
    if (down < 1.0f) cv::resize(rgb, rgb, cv::Size(), down, down, cv::INTER_AREA);
    std::lock_guard<std::mutex> lock(mMutex);
    mCleanWallRaw = rgb;
    registerCleanWallLocked();
    return mCleanWallStatus.load(std::memory_order_relaxed) == kCleanRegistered;
}

void MobileGS::clearCleanWallImage() {
    std::lock_guard<std::mutex> lock(mMutex);
    mCleanWallRaw.release();
    mCleanWallRgb.release(); mCleanWallValid.release();
    mCleanWallStatus.store(kCleanNone, std::memory_order_relaxed);
    std::fill(mGrid.hasBaseClean.begin(), mGrid.hasBaseClean.end(), 0);
}

namespace {
// A guest's pose is used only above these: more inliers than any other gate here asks for, a tighter
// reprojection than the live solve, and one more consecutive sighting than the live view needs.
constexpr int   kGuestMinInliers = 20;
constexpr float kGuestReprojPx = 4.0f;
constexpr int   kGuestConfirm = 3;
}

bool MobileGS::observeGuestFrame(const cv::Mat& frame, const float* intr4) {
    if (frame.empty() || !intr4 || !(intr4[0] > 0) || !(intr4[1] > 0)) return false;
    cv::Mat wallDescs, paintDescs, artDescs, bareDescs;
    std::vector<cv::Point3f> wallPts, paintPts, barePts;
    std::vector<cv::Point2f> artPts2d;
    int artImgW = 0, artImgH = 0;
    bool havePlacement = false;
    float fpFromDesign[16], halfW = 0.0f, halfH = 0.0f;
    GuestView view;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (mWallDescriptors.empty() || mWallKeypoints3D.size() != (size_t)mWallDescriptors.rows) return false;
        wallDescs = mWallDescriptors.clone();
        wallPts = mWallKeypoints3D;
        paintDescs = mPaintDescriptors.clone();
        paintPts = mPaintPoints3D;
        artDescs = mArtworkDescriptors;
        artPts2d = mArtworkKeypoints2D;
        artImgW = mArtworkImageW;
        artImgH = mArtworkImageH;
        cleanWallExclusionLocked(bareDescs, barePts);
        havePlacement = mHasDesignPlacement;
        memcpy(fpFromDesign, mDesignFpFromDesign, 16 * sizeof(float));
        halfW = mDesignHalfW;
        halfH = mDesignHalfH;
        view.doodleGeneration = mDoodleGeneration;
        view.artworkGeneration = mArtworkGeneration;
    }
    // The paint marks are part of the reference set, as they are for the live relocalizer.
    if (!paintDescs.empty() && paintDescs.type() == wallDescs.type() && paintDescs.cols == wallDescs.cols &&
        paintPts.size() == (size_t)paintDescs.rows) {
        wallDescs.push_back(paintDescs);
        wallPts.insert(wallPts.end(), paintPts.begin(), paintPts.end());
    }

    cv::Mat rgb;
    if (frame.channels() == 4) cv::cvtColor(frame, rgb, cv::COLOR_RGBA2RGB);
    else if (frame.channels() == 3) rgb = frame;
    else return false;
    cv::Mat gray;
    cv::cvtColor(rgb, gray, cv::COLOR_RGB2GRAY);
    normalizeForFeatures(gray);
    std::vector<cv::KeyPoint> kps; cv::Mat descs;
    bool sp = mSuperPoint.isLoaded() && wallDescs.type() == CV_32F;
    if (sp && !mSuperPoint.detect(gray, kps, descs)) sp = false;
    // Its own detector: the reloc thread is using mFeatureDetector.
    if (!sp) cv::ORB::create(1500)->detectAndCompute(gray, cv::noArray(), kps, descs);
    if (descs.rows < kGuestMinInliers || descs.type() != wallDescs.type() || descs.cols != wallDescs.cols) return false;

    cv::BFMatcher matcher(descs.type() == CV_32F ? cv::NORM_L2 : cv::NORM_HAMMING);
    std::vector<std::vector<cv::DMatch>> knn;
    const std::vector<int> pointRows = repeatedPointRows(wallPts);
    matcher.knnMatch(descs, wallDescs, knn, pointRows.empty() ? 2 : kRepeatedPointNeighbours);
    std::vector<int> best(wallPts.size(), -1);
    std::vector<float> bestDist(wallPts.size(), 0.0f);
    const float ratio = relocLoweRatioFor(descs);
    for (const auto& m : knn) {
        if (m.size() < 2 || (size_t)m[0].trainIdx >= best.size() || !passesPointRatio(m, pointRows, ratio)) continue;
        const size_t w = (size_t)pointRow(pointRows, m[0].trainIdx);
        if (w >= best.size() || (best[w] >= 0 && bestDist[w] <= m[0].distance)) continue;
        best[w] = m[0].queryIdx; bestDist[w] = m[0].distance;
    }
    std::vector<cv::Point3f> obj; std::vector<cv::Point2f> img;
    for (size_t w = 0; w < best.size(); ++w)
        if (best[w] >= 0) { obj.push_back(wallPts[w]); img.push_back(kps[(size_t)best[w]].pt); }
    if ((int)obj.size() < kGuestMinInliers) return false;
    const double K[9] = {intr4[0], 0, intr4[2], 0, intr4[1], intr4[3], 0, 0, 1};
    const cv::Mat Km(3, 3, CV_64F, const_cast<double*>(K));
    cv::Mat rvec, tvec;
    std::vector<int> inliers;
    // The default 5-point sampling and AP3P's 4-point sampling: keep whichever explains more.
    gravitypnp::Pose guestPose, guestAp3p;
    guestPose.ok = cv::solvePnPRansac(obj, img, Km, cv::Mat(), guestPose.rvec, guestPose.tvec, false, kPnpRansacIterations, kGuestReprojPx,
                                 kPnpRansacConfidence, guestPose.inliers);
    try {
        guestAp3p.ok = cv::solvePnPRansac(obj, img, Km, cv::Mat(), guestAp3p.rvec, guestAp3p.tvec, false, kPnpRansacIterations, kGuestReprojPx,
                                     kPnpRansacConfidence, guestAp3p.inliers, cv::SOLVEPNP_AP3P);
    } catch (const cv::Exception&) { guestAp3p.ok = false; }
    const double guestK4[4] = {intr4[0], intr4[1], intr4[2], intr4[3]};
    gravitypnp::score(guestPose, obj, img, guestK4, kGuestReprojPx);
    gravitypnp::score(guestAp3p, obj, img, guestK4, kGuestReprojPx);
    if (gravitypnp::beats(guestAp3p, guestPose)) guestPose = guestAp3p;
    if (!guestPose.ok) return false;
    rvec = guestPose.rvec;
    tvec = guestPose.tvec;
    inliers = guestPose.inliers;
    if ((int)inliers.size() < kGuestMinInliers || inliers.size() * 2 < obj.size()) return false;
    cv::Mat R;
    cv::Rodrigues(rvec, R);
    std::vector<cv::Point2f> inImg, reproj;
    std::vector<cv::Point3f> inObj;
    for (int i : inliers) { inObj.push_back(obj[(size_t)i]); inImg.push_back(img[(size_t)i]); }
    for (const auto& p : inObj) {
        const double z = R.at<double>(2, 0) * p.x + R.at<double>(2, 1) * p.y + R.at<double>(2, 2) * p.z + tvec.at<double>(2);
        if (!(z > 1e-4)) return false;
    }
    if (!growTrusted((int)inliers.size(), (int)obj.size(),
                     inlierSpreadOf(inImg, (float)gray.cols, (float)gray.rows))) return false;
    cv::projectPoints(inObj, rvec, tvec, Km, cv::Mat(), reproj);
    float reprojPx = 0.0f;
    for (size_t i = 0; i < inImg.size(); ++i) reprojPx += (float)cv::norm(inImg[i] - reproj[i]);
    reprojPx /= (float)inImg.size();

    glm::mat4 pose(1.0f);   // column-major camera_from_doodle
    for (int i = 0; i < 3; ++i) {
        for (int j = 0; j < 3; ++j) pose[j][i] = (float)R.at<double>(i, j);
        pose[3][i] = (float)tvec.at<double>(i);
    }
    memcpy(view.camFromFp, glm::value_ptr(pose), 16 * sizeof(float));
    for (int i = 0; i < 4; ++i) view.K[i] = intr4[i];

    // Mark recognition: the design's features, looked for where this pose says they are (the same gated
    // match, baseline margin and bare-wall exclusion as the live view's).
    GatedMatch art;
    const bool canMatch = havePlacement && !artDescs.empty() && (int)artPts2d.size() == artDescs.rows &&
        artImgW > 0 && artImgH > 0 && artDescs.type() == descs.type() && artDescs.cols == descs.cols &&
        halfW > 0 && halfH > 0;
    if (canMatch) {
        const glm::mat4 camFromDesign = pose * glm::make_mat4(fpFromDesign);
        const float wallDist = camFromDesign[3][2];
        const float focal = 0.5f * (intr4[0] + intr4[1]);
        const float radiusPx = searchradius::pixels(searchradius::kRho, halfW, halfH, wallDist, focal,
                                                    searchradius::kNotMeasured, reprojPx);
        KeypointGrid grid;
        grid.build(kps, radiusPx);
        WallExclusion wallList;
        const bool haveBare = bareDescs.rows > 0 && bareDescs.type() == descs.type() &&
            bareDescs.cols == descs.cols && (int)barePts.size() == bareDescs.rows;
        if (haveBare) {
            wallList.descs = bareDescs;
            for (int r = 0; r < bareDescs.rows; ++r) {
                const glm::vec4 pc = pose * glm::vec4(barePts[(size_t)r].x, barePts[(size_t)r].y, barePts[(size_t)r].z, 1.0f);
                if (!(pc.z > 1e-4f)) continue;
                const float u = intr4[0] * pc.x / pc.z + intr4[2], v = intr4[1] * pc.y / pc.z + intr4[3];
                if (!std::isfinite(u) || !std::isfinite(v) || u < 0 || v < 0 || u > (float)gray.cols || v > (float)gray.rows) continue;
                wallList.uv.emplace_back(u, v);
                wallList.row.push_back(r);
            }
        }
        const float radiusM = radiusPx * std::max(wallDist, 0.05f) / focal;
        gatedMatchWithBaseline(artDescs, artPts2d, artImgW, artImgH, kps, descs, grid, camFromDesign,
                               halfW, halfH, intr4[0], intr4[1], intr4[2], intr4[3], radiusPx,
                               (float)gray.cols, (float)gray.rows, kCorrobLoweRatio,
                               std::max(0.3f * halfW, 3.0f * radiusM), std::max(0.3f * halfH, 3.0f * radiusM),
                               art, nullptr, haveBare ? &wallList : nullptr);
        view.featureHit = art.hit;
        std::lock_guard<std::mutex> lock(mMutex);
        if (mDoodleGeneration != view.doodleGeneration || mArtworkGeneration != view.artworkGeneration) return false;
        const size_t rows = (size_t)artDescs.rows;
        if (mGuestCorrobGeneration != mArtworkGeneration || mGuestCorrob.size() != rows) {
            mGuestCorrob.assign(rows, 0);
            mGuestCorrobGeneration = mArtworkGeneration;
        }
        if (mArtworkPromoted.size() != rows) mArtworkPromoted.assign(rows, 0);
        // Promotion answers to the self-grow switch, like the live view's (the trust gate passed above).
        const bool canPromote = mSelfGrowEnabled.load(std::memory_order_relaxed) && (mPaintDescriptors.empty() ||
            (mPaintDescriptors.type() == descs.type() && mPaintDescriptors.cols == descs.cols));
        const glm::mat4 fpFromDesignM = glm::make_mat4(fpFromDesign);
        for (size_t a = 0; a < rows; ++a) {
            uint8_t& c = mGuestCorrob[a];
            if (art.hit[a]) { if (c < kGuestConfirm) ++c; }
            else if (art.observed[a]) c = 0;
            if (c < kGuestConfirm || !art.hit[a] || mArtworkPromoted[a] || !canPromote ||
                mPaintPoints3D.size() >= kMaxPaintMarks) continue;
            const cv::Point2f& ap = artPts2d[a];
            const float lx = halfW * (2.0f * ap.x / (float)artImgW - 1.0f);
            const float ly = halfH * (1.0f - 2.0f * ap.y / (float)artImgH);
            const glm::vec4 X = fpFromDesignM * glm::vec4(lx, ly, 0.0f, 1.0f);
            const bool dup = std::any_of(mPaintPoints3D.begin(), mPaintPoints3D.end(), [&](const cv::Point3f& q) {
                return std::abs(q.x - X.x) < 0.005f && std::abs(q.y - X.y) < 0.005f && std::abs(q.z - X.z) < 0.005f;
            });
            const int q = art.hitQuery[a];
            if (!dup && q >= 0 && q < descs.rows && std::isfinite(X.x) && std::isfinite(X.y) && std::isfinite(X.z)) {
                mPaintPoints3D.emplace_back(X.x, X.y, X.z);
                mPaintDescriptors.push_back(descs.row(q));
            }
            mArtworkPromoted[a] = 1;
        }
    }
    {
        std::lock_guard<std::mutex> lock(mMutex);
        if (mDoodleGeneration != view.doodleGeneration) return false;
    }
    updatePaintGrid(rgb, &view);
    return true;
}

void MobileGS::updatePaintGrid(const cv::Mat& colorFrame, const GuestView* guest) {
    if (colorFrame.empty() || (!guest && mLastRelocReject.load(std::memory_order_relaxed) != kRelocOk)) return;
    std::lock_guard<std::mutex> lock(mMutex);
    if (guest && (guest->doodleGeneration != mDoodleGeneration || guest->artworkGeneration != mArtworkGeneration)) return;
    PaintGrid& g = mGrid;
    const int n = g.cols * g.rows;
    if (!guest) g.seenNow.assign((size_t)n, 0);
    if ((int)g.guestLatched.size() != n) {
        g.guestPending.assign((size_t)n, 0); g.guestLatched.assign((size_t)n, 0); g.guestDisputed.assign((size_t)n, 0);
    }
    if (!mHasDesignPlacement || !(mDesignHalfW > 0) || !(mDesignHalfH > 0)) return;
    // The camera the current PnP pose was solved with (the live frame's) -- the same pairing every
    // other consumer of mPnpCamFromFpWorld uses. Zero when that solve had no real intrinsics.
    float K[4];
    memcpy(K, guest ? guest->K : mPnpIntrinsics, sizeof(K));
    if (!(K[0] > 0) || !(K[1] > 0)) return;
    const glm::mat4 fpFromDesign = glm::make_mat4(mDesignFpFromDesign);
    const glm::mat4 camFromDesign = glm::make_mat4(guest ? guest->camFromFp : mPnpCamFromFpWorld) * fpFromDesign;
    // Pixels of this phone's frame with something in front of the wall are neither read nor judged.
    const bool masked = !guest && !mTransientMask.empty() &&
        std::chrono::steady_clock::now() - mTransientAt < std::chrono::seconds(1);
    auto transient = [&](float u, float v) {
        if (!masked || colorFrame.empty() || u < 0 || v < 0 || u >= colorFrame.cols || v >= colorFrame.rows) return false;
        const int rows = (int)mTransientMask.size() / mTransientWidth;
        const int x = (int)(u * mTransientWidth / colorFrame.cols), y = (int)(v * rows / colorFrame.rows);
        return mTransientMask[(size_t)(y * mTransientWidth + x)] != 0;
    };
    // The stroke follower reads this phone's own camera, through the same pose and lens as the grid.
    if (!guest && !mProbeUv.empty()) {
        mProbeValues.assign(mProbeUv.size() / 2, -1.0f);
        for (size_t i = 0; i < mProbeValues.size(); ++i) {
            const glm::vec4 X(mDesignHalfW * (2.0f * mProbeUv[2 * i] - 1.0f),
                              mDesignHalfH * (1.0f - 2.0f * mProbeUv[2 * i + 1]), 0.0f, 1.0f);
            const glm::vec4 pc = camFromDesign * X;
            if (!(pc.z > 1e-4f)) continue;
            const float u = K[0] * pc.x / pc.z + K[2], v = K[1] * pc.y / pc.z + K[3];
            cv::Vec3f rgb;
            if (!std::isfinite(u) || !std::isfinite(v) || transient(u, v) || !sampleRgb(colorFrame, u, v, 1, rgb)) continue;
            if (!mOutline2D.empty()) {
                const glm::vec4 f = fpFromDesign * X;
                if (outlineRejectsLocked(cv::Point3f(f.x, f.y, f.z))) continue;
            }
            mProbeValues[i] = 0.299f * rgb[0] + 0.587f * rgb[1] + 0.114f * rgb[2];
        }
        ++mProbeSeq;
    }
    if (n == 0) return;

    // Sample points live on an EXTENDED grid: the design's cells plus a one-cell ring around it.
    // Ring cells and transparent design cells are bare wall that is never painted — the steadiest
    // witnesses of what the bare wall looks like right now. Only opaque design cells are judged.
    const int ec = g.cols + 2, er = g.rows + 2, en = ec * er;
    if ((int)g.base.size() != en) {
        g.base.assign(en, cv::Vec3f()); g.hasBase.assign(en, 0); g.baseGroup.assign(en, -1);
        g.baseClean.assign(en, cv::Vec3f()); g.hasBaseClean.assign(en, 0); g.baseLuma.assign(en, -1.0f);
        g.baseGroupsBuilt = false;
    }
    auto designIdx = [&](int e) {            // -1 for ring cells
        const int c = e % ec - 1, r = e / ec - 1;
        return (c < 0 || r < 0 || c >= g.cols || r >= g.rows) ? -1 : r * g.cols + c;
    };
    auto centre = [&](int e) {
        const int c = e % ec - 1, r = e / ec - 1;
        const float lx = mDesignHalfW * (2.0f * (c + 0.5f) / g.cols - 1.0f);
        const float ly = mDesignHalfH * (1.0f - 2.0f * (r + 0.5f) / g.rows);
        return glm::vec4(lx, ly, 0.0f, 1.0f);
    };
    auto project = [](const glm::mat4& camFromX, const glm::vec4& X, const float* k, float& u, float& v) {
        const glm::vec4 pc = camFromX * X;
        if (!(pc.z > 1e-4f)) return false;
        u = k[0] * pc.x / pc.z + k[2]; v = k[1] * pc.y / pc.z + k[3];
        return std::isfinite(u) && std::isfinite(v);
    };
    auto isDesign = [&](int e) { const int d = designIdx(e); return d >= 0 && g.weight[d] > 0; };
    // Cells whose centre lies on the wall outside the surface outline (setSurfaceOutline): nothing of the
    // wall is there, so like paper they are neither judged nor counted. Empty with no outline.
    std::vector<uint8_t> outside;
    if (!mOutline2D.empty()) {
        outside.assign((size_t)n, 0);
        for (int e = 0; e < en; ++e) {
            const int d = designIdx(e);
            if (d < 0) continue;
            const glm::vec4 f = fpFromDesign * centre(e);
            outside[(size_t)d] = outlineRejectsLocked(cv::Point3f(f.x, f.y, f.z)) ? 1 : 0;
        }
    }
    auto excluded = [&](int i) {
        return (i < (int)g.paper.size() && g.paper[(size_t)i]) || (!outside.empty() && outside[(size_t)i]);
    };

    // 1. Bare-wall colours from the capture photo. For a capture-camera doodle (ARCore
    //    metric/depth) the doodle frame IS the capture camera's, so camFromFp at capture is the
    //    identity. A standalone fingerprint's frame is the centred PAGE frame instead: projecting
    //    through an identity "camera" there puts every sample at depth 0, so it could never
    //    contribute -- and a capture photo left loaded from an ARCore capture of the same project
    //    would be sampled through a camera that does not exist. Skipped for that frame; step 3's
    //    first-unpainted-sighting fallback supplies the bare-wall colours instead.
    //    (The frame test is a PCA over the wall points, so it runs last and only while some sample
    //    point still lacks a photo colour -- once every base is latched this block is skipped.)
    if (!mCaptureRgb.empty() && mCaptureIntr[0] > 0 &&
        std::any_of(g.hasBase.begin(), g.hasBase.end(), [](uint8_t b) { return b != 1; }) &&
        doodleFrameIsCaptureCamera(mWallKeypoints3D)) {
        std::vector<int> idxs; std::vector<cv::Vec3f> cols;
        for (int e = 0; e < en; ++e) {
            if (g.hasBase[e] == 1) continue;
            { const int d = designIdx(e); if (d >= 0 && g.painted[(size_t)d]) continue; }   // paint, not bare wall
            float u, v; cv::Vec3f rgb;
            if (project(fpFromDesign, centre(e), mCaptureIntr, u, v) && sampleRgb(mCaptureRgb, u, v, 3, rgb)) {
                idxs.push_back(e); cols.push_back(rgb);
            }
        }
        if (!idxs.empty()) {
            toLab(cols); normaliseL(cols);
            for (size_t j = 0; j < idxs.size(); ++j) { g.base[idxs[j]] = cols[j]; g.hasBase[idxs[j]] = 1; }
            g.baseGroupsBuilt = false;
        }
    }

    // 1a. The fill pass's baseline: the bare wall's raw luma at every sample point, from the capture photo,
    //     by the same five-point median the live frame is read with, so a dark crack or a flake of old
    //     paint in the wall is in the baseline and does not read as new paint.
    auto cellLuma = [&](const cv::Mat& img, const glm::mat4& camFromX, const float* k, int e) -> float {
        const float cw = 2.0f * mDesignHalfW / g.cols, ch = 2.0f * mDesignHalfH / g.rows;
        const float ox[5] = {0, -0.3f, 0.3f, -0.3f, 0.3f}, oy[5] = {0, -0.3f, -0.3f, 0.3f, 0.3f};
        std::vector<float> s5;
        for (int q = 0; q < 5; ++q) {
            glm::vec4 X = centre(e); X.x += ox[q] * cw; X.y += oy[q] * ch;
            float u, v; cv::Vec3f rgb;
            if (project(camFromX, X, k, u, v) && sampleRgb(img, u, v, 2, rgb))
                s5.push_back(0.299f * rgb[0] + 0.587f * rgb[1] + 0.114f * rgb[2]);
        }
        if (s5.size() < 3) return -1.0f;
        std::nth_element(s5.begin(), s5.begin() + s5.size() / 2, s5.end());
        return s5[s5.size() / 2];
    };
    if (g.hasPaper && !mCaptureRgb.empty() && mCaptureIntr[0] > 0 &&
        std::any_of(g.baseLuma.begin(), g.baseLuma.end(), [](float b) { return b < 0; }) &&
        doodleFrameIsCaptureCamera(mWallKeypoints3D)) {
        for (int e = 0; e < en; ++e) {
            if (g.baseLuma[e] >= 0) continue;
            const int d = designIdx(e);
            if (d >= 0 && g.painted[(size_t)d]) continue;   // paint, not bare wall
            g.baseLuma[e] = cellLuma(mCaptureRgb, fpFromDesign, mCaptureIntr, e);
        }
    }

    // 1b. Pass B: bare-wall colours from the clean-wall photo, once registered. Same sample points,
    //     same conditions as the capture photo above; only read while the user has the pass on.
    const bool changeOn = mChangePassEnabled.load(std::memory_order_relaxed) && !mCleanWallRgb.empty();
    auto cleanSupported = [&](float u, float v) {
        const int x = (int)std::lround(u), y = (int)std::lround(v);
        return !mCleanWallValid.empty() && x >= 0 && y >= 0 && x < mCleanWallValid.cols && y < mCleanWallValid.rows &&
               mCleanWallValid.at<uchar>(y, x) != 0;
    };
    if (changeOn && mCaptureIntr[0] > 0 &&
        std::any_of(g.hasBaseClean.begin(), g.hasBaseClean.end(), [](uint8_t b) { return b == 0; }) &&
        doodleFrameIsCaptureCamera(mWallKeypoints3D)) {
        std::vector<int> idxs; std::vector<cv::Vec3f> cols;
        for (int e = 0; e < en; ++e) {
            if (g.hasBaseClean[e]) continue;
            float u, v; cv::Vec3f rgb;
            if (project(fpFromDesign, centre(e), mCaptureIntr, u, v) && sampleRgb(mCleanWallRgb, u, v, 3, rgb) &&
                cleanSupported(u, v)) {
                idxs.push_back(e); cols.push_back(rgb);
            }
        }
        if (!idxs.empty()) {
            toLab(cols); normaliseL(cols);
            for (size_t j = 0; j < idxs.size(); ++j) { g.baseClean[idxs[j]] = cols[j]; g.hasBaseClean[idxs[j]] = 1; }
        }
    }

    // 2. This frame's colour at every visible sample point.
    cv::Mat rgbFrame = colorFrame;
    if (colorFrame.channels() == 4) cv::cvtColor(colorFrame, rgbFrame, cv::COLOR_RGBA2RGB);
    std::vector<int> vis; std::vector<cv::Vec3f> cur;
    for (int e = 0; e < en; ++e) {
        float u, v; cv::Vec3f rgb;
        if (project(camFromDesign, centre(e), K, u, v) && !transient(u, v) && sampleRgb(rgbFrame, u, v, 3, rgb)) {
            vis.push_back(e); cur.push_back(rgb);
        }
    }
    if (vis.empty()) return;
    toLab(cur); normaliseL(cur);

    // 3. AR fallback: a point the capture photo never covered takes its first unpainted sighting.
    for (size_t j = 0; j < vis.size(); ++j) {
        const int e = vis[j]; const int d = designIdx(e);
        // Never from a guest: another camera's colours must not become the bare-wall baseline.
        if (!guest && !g.hasBase[e] && !(d >= 0 && g.painted[d])) {
            g.base[e] = cur[j]; g.hasBase[e] = 2; g.baseGroupsBuilt = false;
        }
    }
    // Bare-wall peer groups: points whose bare-wall colours agreed. Greedy leader clustering.
    if (!g.baseGroupsBuilt) {
        std::vector<cv::Vec3f> leaders;
        for (int e = 0; e < en; ++e) {
            if (!g.hasBase[e]) { g.baseGroup[e] = -1; continue; }
            int best = -1; float bd = kGridMatch;
            for (int l = 0; l < (int)leaders.size(); ++l) {
                const float dd = colourDist(g.base[e], leaders[l]); if (dd < bd) { bd = dd; best = l; }
            }
            if (best < 0) { best = (int)leaders.size(); leaders.push_back(g.base[e]); }
            g.baseGroup[e] = best;
        }
        g.baseGroupsBuilt = true;
    }

    // 4. Has this point left the bare wall? Ask its peers — points that looked the same as it on the
    //    bare wall and are never painted (the ring and the transparent cells). If they moved to the
    //    same colour, that was the light, not paint. Unlatched design cells are NOT peers: a first
    //    coat covers most of them at once, their median becomes the paint colour, and every cell then
    //    read as "the light changed" and never latched. Only with no visible peer does a point fall
    //    back to its own bare-wall colour.
    std::vector<uint8_t> changed(vis.size(), 0);
    for (size_t j = 0; j < vis.size(); ++j) {
        const int e = vis[j];
        if (!isDesign(e) || !g.hasBase[e] || g.baseGroup[e] < 0) continue;
        std::vector<cv::Vec3f> peers;
        for (size_t q = 0; q < vis.size(); ++q) {
            const int p = vis[q];
            if (p != e && g.baseGroup[p] == g.baseGroup[e] && !isDesign(p)) peers.push_back(cur[q]);
        }
        cv::Vec3f ref = g.base[e];
        // A guest's camera renders colour its own way, so it is compared only with bare wall it can see now.
        if (guest && peers.empty()) continue;
        if (!peers.empty()) {
            for (int ch = 0; ch < 3; ++ch) {
                std::vector<float> v; for (auto& c : peers) v.push_back(c[ch]);
                std::nth_element(v.begin(), v.begin() + v.size() / 2, v.end());
                ref[ch] = v[v.size() / 2];
            }
        }
        changed[j] = colourDist(cur[j], ref) > kGridChange;
    }

    // 4b. Pass B: which cells differ from the CLEAN wall, and do the differing regions have the shape
    //     of a design patch? Colour plays no part in the second question.
    std::vector<uint8_t> changeVerdict;   // per DESIGN cell
    if (changeOn && (int)g.patch.size() == n) {
        // Over the extended grid, so a change that runs out of the design into the ring or the
        // transparent cells around it is seen as running out (those cells have no patch).
        std::vector<uint8_t> chB((size_t)en, 0), judgedB((size_t)en, 0);
        std::vector<int> patchExt((size_t)en, -1);
        for (int e = 0; e < en; ++e) {
            const int d = designIdx(e);
            if (d >= 0 && g.weight[(size_t)d] > 0) patchExt[(size_t)e] = g.patch[(size_t)d];
        }
        bool any = false;
        for (size_t j = 0; j < vis.size(); ++j) {
            const int e = vis[j];
            if (!g.hasBaseClean[e]) continue;
            judgedB[(size_t)e] = 1; any = true;
            chB[(size_t)e] = colourDist(cur[j], g.baseClean[e]) > kGridChange;
        }
        if (any) {
            const std::vector<uint8_t> ext = shapematch::verdicts(chB, judgedB, patchExt, ec, er);
            changeVerdict.assign((size_t)n, (uint8_t)passes::kNoData);
            for (int d = 0; d < n; ++d) {
                const int e = (d / g.cols + 1) * ec + (d % g.cols + 1);
                changeVerdict[(size_t)d] = ext[(size_t)e];
            }
        }
    }

    // 5. Verdicts per opaque design cell. Each pass votes (see PassEvidence.h); the cell is confirmed
    //    when any pass sees paint. A cell with nothing to judge it by gets no verdict from that pass.
    long judged[passes::kPassCount] = {};
    long seen[passes::kPassCount] = {};
    std::vector<cv::Vec3f> paintMean(g.k);
    for (int k = 0; k < g.k; ++k) if (g.paintN[k] > 0) paintMean[k] = g.paintSum[k] * (1.0f / g.paintN[k]);
    // Fill pass: raw (not lighting-normalised) luma over each visible cell, from five points across it, as a
    // ratio to the wall's own level in THIS frame (the median of the visible paper cells, which are bare
    // wall by construction). A shadow over the whole job moves wall and cell together and cancels; a
    // hand over one cell reads as paint there for as long as it stays, and stops counting when it goes.
    std::vector<float> lumaVis(vis.size(), -1.0f);
    float wallNow = -1.0f, gain = -1.0f;   // the wall's level now; now over the photo's, for lighting
    // No fill pass for a guest: it reads anything dark in front of the wall (a hand, a can) as paint,
    // and a close view is exactly where those are.
    if (g.hasPaper && !guest) {
        std::vector<float> paperLuma, ringLuma, paperBase;
        for (size_t j = 0; j < vis.size(); ++j) {
            const int e = vis[j];
            lumaVis[j] = cellLuma(rgbFrame, camFromDesign, K, e);
            if (lumaVis[j] < 0) continue;
            const int d = designIdx(e);
            if (d >= 0 && g.paper[(size_t)d]) { paperLuma.push_back(lumaVis[j]); if (g.baseLuma[e] > 0) paperBase.push_back(g.baseLuma[e]); }
            else if (d < 0 || g.weight[(size_t)d] <= 0) ringLuma.push_back(lumaVis[j]);
        }
        std::vector<float>& ref = paperLuma.size() >= 3 ? paperLuma : ringLuma;
        if (ref.size() >= 3) {
            std::nth_element(ref.begin(), ref.begin() + ref.size() / 2, ref.end());
            wallNow = ref[ref.size() / 2];
        }
        if (wallNow > 0 && paperBase.size() >= 3) {
            std::nth_element(paperBase.begin(), paperBase.begin() + paperBase.size() / 2, paperBase.end());
            gain = wallNow / std::max(1.0f, paperBase[paperBase.size() / 2]);
        }
    }
    for (size_t j = 0; j < vis.size(); ++j) {
        const int e = vis[j];
        if (!isDesign(e)) continue;
        const int i = designIdx(e);
        if (excluded(i)) continue;   // paper, or off the outlined surface: not judged, not counted
        const int k = g.cluster[i];
        // Feature evidence: at least half of the cell's design features confirmed on the wall.
        bool byFeatures = false;
        uint8_t featureVote = passes::kNoData;
        if (!g.features[i].empty() && (guest ? !guest->featureHit.empty()
                                             : mArtworkCorroborated.size() == (size_t)mArtworkDescriptors.rows)) {
            int ok = 0;
            for (int a : g.features[i])
                if (guest ? (a < (int)guest->featureHit.size() && guest->featureHit[(size_t)a])
                          : (a < (int)mArtworkCorroborated.size() && mArtworkCorroborated[a] >= kCorrobConfirmations)) ++ok;
            byFeatures = ok * 2 >= (int)g.features[i].size();
            featureVote = byFeatures ? passes::kPresent : passes::kAbsent;
        }
        // Colour relationship: left the bare wall, and matches the paint its design colour has been
        // painted with (hue-free: purple in the design may be yellow on the wall), and no other
        // design colour's paint better. Before any is learned, another changed cell of the same
        // design colour, painted alike, confirms both.
        bool byColour = false;
        const bool colourJudged = g.hasBase[e] && g.baseGroup[e] >= 0 && k >= 0;
        if (changed[j] && k >= 0) {
            if (g.paintN[k] > 0) {
                const float dk = colourDist(cur[j], paintMean[k]);
                byColour = dk < kGridMatch;
                for (int o = 0; o < g.k && byColour; ++o)
                    if (o != k && g.paintN[o] > 0 && colourDist(cur[j], paintMean[o]) < dk) byColour = false;
            } else if (!guest) {
                for (size_t q = 0; q < vis.size() && !byColour; ++q) {
                    const int qd = designIdx(vis[q]);
                    if (q != j && changed[q] && qd >= 0 && g.cluster[qd] == k && colourDist(cur[j], cur[q]) < kGridMatch)
                        byColour = true;
                }
            }
        }
        uint8_t votes[passes::kPassCount] = {};   // kNoData unless a pass below says otherwise
        votes[passes::kPassFeatures] = featureVote;
        // Filter passes: same rule as features -- at least half of the target's rows in this cell
        // confirmed on the wall. A cell with no row of a filter's gets no verdict from it.
        for (size_t si = 0; !guest && si < mTargetSets.size() && si < (size_t)designfilters::kCount; ++si) {
            const TargetSet& ts = mTargetSets[si];
            if (i >= (int)ts.cellRows.size() || ts.cellRows[i].empty() || ts.corrob.size() != ts.pts.size()) continue;
            int ok = 0;
            for (int r : ts.cellRows[i]) if (ts.corrob[(size_t)r] >= kCorrobConfirmations) ++ok;
            votes[passes::kPassFilterBase + (int)si] =
                ok * 2 >= (int)ts.cellRows[i].size() ? passes::kPresent : passes::kAbsent;
        }
        if (!changeVerdict.empty()) votes[passes::kPassChange] = changeVerdict[(size_t)i];
        votes[passes::kPassColour] = !colourJudged ? passes::kNoData : (byColour ? passes::kPresent : passes::kAbsent);
        if (wallNow > 0 && lumaVis[j] >= 0 && g.expect[(size_t)i] > 0) {
            // Filled when the wall here has gone at least kFillShare of the way from its own level to the
            // design's tone layer: ratio <= 1 - share * (1 - expected).
            // Against this cell's OWN bare wall (photo baseline scaled by the lighting now) when there is one,
            // else against the wall's general level.
            const float own = (gain > 0 && g.baseLuma[e] > 0) ? g.baseLuma[e] * gain : wallNow;
            const float observed = lumaVis[j] / std::max(1.0f, own);
            votes[passes::kPassFill] = observed <= 1.0f - kFillShare * (1.0f - g.expect[(size_t)i])
                ? passes::kPresent : passes::kAbsent;
        }
        for (int pidx = 0; pidx < passes::kPassCount; ++pidx) {
            if (votes[pidx] == passes::kNoData) continue;
            ++judged[pidx];
            if (votes[pidx] == passes::kPresent) ++seen[pidx];
        }
        // A cell counts while it is seen painted and stops counting when it is seen not to be: a verdict
        // takes kGridConfirm agreeing ticks either way, and a tick that judges nothing (out of view, no
        // reference) changes nothing. Progress is what the wall shows now, not what it once showed.
        bool anyVote = false;
        for (int pidx = 0; pidx < passes::kPassCount; ++pidx) if (votes[pidx] != passes::kNoData) { anyVote = true; break; }
        if (guest) {
            // Adds only. This device's own camera stays the judge of what is NOT painted.
            if (passes::combineVotes(votes, passes::kPassCount)) {
                if (g.guestPending[i] < kGuestConfirm) ++g.guestPending[i];
                // Only where this device holds a bare-wall colour: without one its own camera could never
                // judge the cell, and the guest's word could not be taken back.
                if (g.guestPending[i] >= kGuestConfirm && g.hasBase[e] && !g.painted[i] && !g.guestDisputed[i]) {
                    g.painted[i] = 1;
                    g.guestLatched[i] = 1;
                    g.gone[i] = 0;
                }
            } else if (anyVote) {
                g.guestPending[i] = 0;
            }
        } else if (passes::combineVotes(votes, passes::kPassCount)) {
            g.guestLatched[i] = 0;
            g.guestDisputed[i] = 0;
            g.seenNow[i] = 1;
            g.gone[i] = 0;
            if (++g.pending[i] >= kGridConfirm && !g.painted[i]) {
                g.painted[i] = 1;
                if (k >= 0) { g.paintSum[k] += cur[j]; g.paintN[k] += 1; }
            }
        } else if (anyVote) {
            g.pending[i] = 0;
            if (g.painted[i] && ++g.gone[i] >= kGridConfirm) {
                g.painted[i] = 0; g.gone[i] = 0;
                if (g.guestLatched[i]) { g.guestLatched[i] = 0; g.guestDisputed[i] = 1; g.guestPending[i] = 0; }
            }
        }
    }

    for (int pidx = 0; !guest && pidx < passes::kPassCount; ++pidx) {
        passes::Stats& st = mPassStats[pidx];
        if (judged[pidx] > 0) ++st.ticks;
        st.observed += judged[pidx];
        st.present += seen[pidx];
        st.lastObserved = judged[pidx];
        st.lastPresent = seen[pidx];
    }

    float total = 0, done = 0;
    for (int i = 0; i < n; ++i) {
        if (excluded(i)) continue;   // nothing to paint there (paper, or off the outlined surface)
        total += g.weight[i]; if (g.painted[i]) done += g.weight[i];
    }
    if (total > 0) mPaintingProgress.store(done / total, std::memory_order_relaxed);
}

void MobileGS::syncImageTargetLocked() {
    std::vector<float> key;
    std::vector<cv::Point3f> doodle, design;
    cv::Mat photo;
    float K[4];
    uint64_t generation = 0;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        generation = mDoodleGeneration;
        const size_t base = std::min(mDoodleBaseCount, mWallKeypoints3D.size());
        const bool samePhoto = !mCaptureRgb.empty() && !mCaptureDoodleHead.empty() &&
            mCaptureDoodleHead.size() <= base &&
            std::equal(mCaptureDoodleHead.begin(), mCaptureDoodleHead.end(), mWallKeypoints3D.begin());
        if (samePhoto) {
            doodle.assign(mWallKeypoints3D.begin(), mWallKeypoints3D.begin() + (long)base);
            photo = mCaptureRgb;   // replaced, never written in place
            memcpy(K, mCaptureIntr, sizeof(K));
            key = {(float)generation, (float)mCaptureSeq, (float)mGrid.cols, (float)mGrid.rows};
            if (mHasDesignPlacement && mDesignHalfW > 0 && mDesignHalfH > 0) {
                key.insert(key.end(), mDesignFpFromDesign, mDesignFpFromDesign + 16);
                key.push_back(mDesignHalfW); key.push_back(mDesignHalfH);
                const glm::mat4 fpFromDesign = glm::make_mat4(mDesignFpFromDesign);
                for (int i = 0; i < 4; ++i) {
                    const glm::vec4 p = fpFromDesign * glm::vec4((i & 1) ? mDesignHalfW : -mDesignHalfW,
                                                                 (i & 2) ? mDesignHalfH : -mDesignHalfH, 0.f, 1.f);
                    design.emplace_back(p.x, p.y, p.z);
                }
            }
        }
    }
    if (key == mTargetKey) return;
    // Same Doodle and same photo (key[0], key[1]): the wall did not change, only where the design lies.
    const bool samePicture = key.size() >= 2 && mTargetKey.size() >= 2 && key[0] == mTargetKey[0] && key[1] == mTargetKey[1];
    mTargetKey = key;
    if (!samePicture) mTarget.reset();
    mTargetDoodleGeneration = generation;
    ++mTargetRevision;
    // Capture-camera frame only: a centred page frame has no camera the photo was taken from.
    if (!key.empty() && doodleFrameIsCaptureCamera(doodle))
        mTarget.build(imagetarget::plan(doodle, design, photo.size(), K), photo, K, samePicture);
    else
        mTarget.reset();
}

bool MobileGS::targetCells(std::vector<imagetarget::Cell>& cells) {
    std::lock_guard<std::mutex> lock(mMutex);
    const PaintGrid& g = mGrid;
    const int n = g.cols * g.rows;
    if (mDoodleGeneration != mTargetDoodleGeneration || n == 0 || !mHasDesignPlacement ||
        (int)g.seenNow.size() != n || (int)g.painted.size() != n) return false;
    const glm::mat4 fpFromDesign = glm::make_mat4(mDesignFpFromDesign);
    cells.resize((size_t)n);
    for (int i = 0; i < n; ++i) {
        imagetarget::Cell& cell = cells[(size_t)i];
        cell.painted = g.painted[(size_t)i] != 0;
        cell.seen = g.seenNow[(size_t)i] != 0;
        const int c = i % g.cols, r = i / g.cols;
        const int order[4][2] = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        for (const auto& o : order) {
            const glm::vec4 p = fpFromDesign * glm::vec4(
                mDesignHalfW * (2.0f * (c + o[0]) / g.cols - 1.0f),
                mDesignHalfH * (1.0f - 2.0f * (r + o[1]) / g.rows), 0.f, 1.f);
            cell.quad.push_back(mTarget.geometry().pixelOf(cv::Vec3d(p.x, p.y, p.z)));
        }
    }
    return true;
}

float MobileGS::pixelScore(const cv::Mat& frame, const float* camFromFp, const float* K,
                           uint64_t solveGeneration) {
    std::lock_guard<std::mutex> targetLock(mTargetMutex);
    syncImageTargetLocked();
    if (!mTarget.ready() || mTargetDoodleGeneration != solveGeneration) return kPixelUnmeasured;
    std::vector<imagetarget::Cell> cells;
    targetCells(cells);   // none without a paint grid: every tile is then compared
    const pixelcheck::Result r =
        pixelcheck::compare(mTarget.geometry(), mTarget.original(), frame, camFromFp, K, cells);
    return r.measured() ? r.score : kPixelUnmeasured;
}

void MobileGS::updateImageTarget(const cv::Mat& colorFrame, const float* camFromFp, const float* K,
                                 int inliers, int matches, float spread) {
    if (!(K[0] > 0) || !(K[1] > 0) || !growTrusted(inliers, matches, spread)) return;
    std::lock_guard<std::mutex> targetLock(mTargetMutex);
    syncImageTargetLocked();
    if (!mTarget.ready()) return;
    std::vector<imagetarget::Cell> cells;
    if (!targetCells(cells)) return;
    const long long nowMs = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
    if (mTarget.update(colorFrame, camFromFp, K, cells, nowMs)) ++mTargetRevision;
}

int MobileGS::imageTargetRevision() {
    std::lock_guard<std::mutex> targetLock(mTargetMutex);
    syncImageTargetLocked();
    return mTarget.ready() ? mTargetRevision : 0;
}

std::vector<uint8_t> MobileGS::exportImageTarget() {
    std::lock_guard<std::mutex> targetLock(mTargetMutex);
    syncImageTargetLocked();
    std::vector<uint8_t> out;
    if (!mTarget.ready()) return out;
    const imagetarget::Geometry& g = mTarget.geometry();
    const int32_t head[4] = {mTargetRevision, g.width, g.height, mTarget.hasLatest() ? 1 : 0};
    const int64_t generation = (int64_t)mTargetDoodleGeneration;
    const float width = g.widthMeters();
    float fpFromImage[16];
    g.fpFromImage(fpFromImage);
    auto put = [&out](const void* p, size_t n) {
        const uint8_t* b = static_cast<const uint8_t*>(p);
        out.insert(out.end(), b, b + n);
    };
    auto putImage = [&](const cv::Mat& rgb) {
        cv::Mat rgba;
        cv::cvtColor(rgb, rgba, cv::COLOR_RGB2RGBA);
        put(rgba.data, rgba.total() * rgba.elemSize());
    };
    out.reserve(sizeof(head) + sizeof(generation) + sizeof(width) + sizeof(fpFromImage) +
                (size_t)g.width * g.height * 4 * (head[3] ? 2 : 1));
    put(head, sizeof(head));
    put(&generation, sizeof(generation));
    put(&width, sizeof(width));
    put(fpFromImage, sizeof(fpFromImage));
    putImage(mTarget.original());
    if (head[3]) putImage(mTarget.latest());
    return out;
}

bool MobileGS::getPassStats(int pass, long out5[5]) const {
    if (pass < 0 || pass >= passes::kPassCount) return false;
    std::lock_guard<std::mutex> lock(mMutex);
    const passes::Stats& st = mPassStats[pass];
    out5[0] = st.ticks; out5[1] = st.observed; out5[2] = st.present;
    out5[3] = st.lastObserved; out5[4] = st.lastPresent;
    return true;
}

void MobileGS::setStrokeProbes(const std::vector<float>& uv, int id) {
    std::lock_guard<std::mutex> lock(mMutex);
    mProbeUv = uv;
    mProbeValues.clear();
    mProbeId = id;
}

std::vector<float> MobileGS::strokeProbes() const {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mProbeValues.empty()) return {};
    std::vector<float> out{(float)mProbeSeq, (float)mProbeId};
    out.insert(out.end(), mProbeValues.begin(), mProbeValues.end());
    return out;
}

std::vector<uint8_t> MobileGS::paintCells() const {
    std::lock_guard<std::mutex> lock(mMutex);
    const PaintGrid& g = mGrid;
    const int n = g.cols * g.rows;
    if (n <= 0 || !mHasDesignPlacement || !(mDesignHalfW > 0) || !(mDesignHalfH > 0) ||
        mGridPredatesDoodle || g.weight.size() != (size_t)n || g.painted.size() != (size_t)n) return {};
    std::vector<uint8_t> out((size_t)n + 2, 0);
    out[0] = (uint8_t)g.cols; out[1] = (uint8_t)g.rows;
    const glm::mat4 fpFromDesign = glm::make_mat4(mDesignFpFromDesign);
    for (int i = 0; i < n; ++i) {
        if (g.weight[(size_t)i] <= 0 || (i < (int)g.paper.size() && g.paper[(size_t)i])) continue;
        if (!mOutline2D.empty()) {
            const float lx = mDesignHalfW * (2.0f * (i % g.cols + 0.5f) / g.cols - 1.0f);
            const float ly = mDesignHalfH * (1.0f - 2.0f * (i / g.cols + 0.5f) / g.rows);
            const glm::vec4 f = fpFromDesign * glm::vec4(lx, ly, 0.0f, 1.0f);
            if (outlineRejectsLocked(cv::Point3f(f.x, f.y, f.z))) continue;
        }
        out[(size_t)i + 2] = g.painted[(size_t)i] ? 2 : 1;
    }
    return out;
}

std::vector<uint8_t> MobileGS::exportPaintGrid() const {
    std::lock_guard<std::mutex> lock(mMutex);
    const int n = mGrid.cols * mGrid.rows;
    std::vector<uint8_t> out;
    if (n == 0) return out;
    const int32_t hdr[3] = {mGrid.cols, mGrid.rows, mGrid.k};
    out.resize(sizeof(hdr) + n + (size_t)mGrid.k * 4 * sizeof(float));
    memcpy(out.data(), hdr, sizeof(hdr));
    memcpy(out.data() + sizeof(hdr), mGrid.painted.data(), n);
    float* f = reinterpret_cast<float*>(out.data() + sizeof(hdr) + n);
    for (int k = 0; k < mGrid.k; ++k) {
        f[4*k] = mGrid.paintSum[k][0]; f[4*k+1] = mGrid.paintSum[k][1];
        f[4*k+2] = mGrid.paintSum[k][2]; f[4*k+3] = (float)mGrid.paintN[k];
    }
    // Tail: the confirmation counts, so a reload resumes progress instead of re-earning each feature.
    auto put32 = [&](int32_t v) { const auto* b = reinterpret_cast<const uint8_t*>(&v); out.insert(out.end(), b, b + 4); };
    auto putBytes = [&](const std::vector<uint8_t>& v) { put32((int32_t)v.size()); out.insert(out.end(), v.begin(), v.end()); };
    put32(kCorrobTailMagic);
    put32(mArtworkImageW); put32(mArtworkImageH);
    putBytes(mArtworkCorroborated);
    std::vector<uint8_t> promoted = mArtworkPromoted;
    promoted.resize(mArtworkCorroborated.size(), 0);
    out.insert(out.end(), promoted.begin(), promoted.end());
    put32((int32_t)mTargetSets.size());
    for (const auto& ts : mTargetSets) putBytes(ts.corrob);
    return out;
}

void MobileGS::restorePaintGrid(const std::vector<uint8_t>& blob) {
    std::lock_guard<std::mutex> lock(mMutex);
    mPendingGridRestore = blob;   // applied by the next buildPaintGridLocked with the same shape
    if (blob.size() < 12) return;
    int32_t hdr[3]; memcpy(hdr, blob.data(), sizeof(hdr));
    const int n = mGrid.cols * mGrid.rows;
    const size_t need = sizeof(hdr) + (size_t)n + (size_t)mGrid.k * 4 * sizeof(float);
    if (n > 0 && hdr[0] == mGrid.cols && hdr[1] == mGrid.rows && hdr[2] == mGrid.k && blob.size() >= need) {
        memcpy(mGrid.painted.data(), blob.data() + sizeof(hdr), (size_t)n);
        const float* f = reinterpret_cast<const float*>(blob.data() + sizeof(hdr) + n);
        for (int k = 0; k < mGrid.k; ++k) {
            mGrid.paintSum[k] = cv::Vec3f(f[4*k], f[4*k+1], f[4*k+2]);
            mGrid.paintN[k] = (int)f[4*k+3];
        }
        // Applied. It stays pending only when this grid was built beside a previous doodle, so the
        // design about to be registered may be another one that still needs it.
        if (!mGridPredatesDoodle) mPendingGridRestore.clear();
    }
    // The tail sits after the grid section of the SAVED shape. Absent in older saves.
    mPendingCorrob = PendingCorrob();
    if (hdr[0] < 0 || hdr[1] < 0 || hdr[2] < 0) return;
    size_t at = sizeof(hdr) + (size_t)hdr[0] * hdr[1] + (size_t)hdr[2] * 4 * sizeof(float);
    auto get32 = [&](int32_t& v) {
        if (at + 4 > blob.size()) return false;
        memcpy(&v, blob.data() + at, 4); at += 4; return true;
    };
    auto getBytes = [&](size_t n, std::vector<uint8_t>& v) {
        if (at + n > blob.size()) return false;
        v.assign(blob.begin() + (long)at, blob.begin() + (long)(at + n)); at += n; return true;
    };
    int32_t magic = 0, w = 0, h = 0, nArt = 0, nSets = 0;
    PendingCorrob pc;
    if (!get32(magic) || magic != kCorrobTailMagic || !get32(w) || !get32(h) || !get32(nArt) || nArt < 0 ||
        !getBytes((size_t)nArt, pc.art) || !getBytes((size_t)nArt, pc.promoted) || !get32(nSets) || nSets < 0)
        return;
    for (int32_t i = 0; i < nSets; ++i) {
        int32_t n = 0; std::vector<uint8_t> v;
        if (!get32(n) || n < 0 || !getBytes((size_t)n, v)) return;
        pc.sets.push_back(std::move(v));
    }
    pc.imgW = w; pc.imgH = h; pc.valid = true;
    mPendingCorrob = std::move(pc);
    applyPendingCorrobLocked(false);
}

void MobileGS::applyPendingCorrobLocked(bool artworkJustRegistered) {
    PendingCorrob& pc = mPendingCorrob;
    if (!pc.valid || mArtworkImageW <= 0) return;
    if (!pc.art.empty()) {
        if (pc.imgW == mArtworkImageW && pc.imgH == mArtworkImageH && pc.art.size() == mArtworkCorroborated.size()) {
            mArtworkCorroborated = pc.art;
            mArtworkPromoted = pc.promoted;
            pc.art.clear(); pc.promoted.clear();
        } else if (artworkJustRegistered) {
            pc = PendingCorrob();   // another design: none of it applies
            return;
        } else {
            return;                 // saved for a design that has not registered yet
        }
    } else if (artworkJustRegistered) {
        pc = PendingCorrob();       // applied to the previous registration; this one starts fresh
        return;
    }
    bool waiting = false;
    for (size_t i = 0; i < pc.sets.size() && i < mTargetSets.size(); ++i) {
        auto& saved = pc.sets[i];
        if (saved.empty()) continue;
        auto& ts = mTargetSets[i];
        if (ts.corrob.empty()) { waiting = true; continue; }   // not built yet
        if (saved.size() == ts.corrob.size()) ts.corrob = saved;
        saved.clear();
    }
    if (!waiting) pc = PendingCorrob();
}

std::vector<uint8_t> MobileGS::exportGrownWall() const {
    std::lock_guard<std::mutex> lock(mMutex);
    std::vector<uint8_t> out;
    const int total = mWallDescriptors.rows;
    const int base = (int)std::min(mDoodleBaseCount, (size_t)std::max(total, 0));
    const int rows = total - base;
    if (rows <= 0 || (size_t)total != mWallKeypoints3D.size() || !mWallDescriptors.isContinuous()) return out;
    const cv::Mat grown = mWallDescriptors.rowRange(base, total);
    const int32_t hdr[3] = {rows, grown.cols, grown.type()};
    const size_t descBytes = (size_t)rows * grown.cols * grown.elemSize();
    out.resize(sizeof(hdr) + (size_t)rows * 3 * sizeof(float) + descBytes);
    uint8_t* p = out.data();
    memcpy(p, hdr, sizeof(hdr)); p += sizeof(hdr);
    for (int i = base; i < total; ++i) {
        const auto& X = mWallKeypoints3D[(size_t)i];
        const float xyz[3] = {X.x, X.y, X.z};
        memcpy(p, xyz, sizeof(xyz)); p += sizeof(xyz);
    }
    memcpy(p, grown.data, descBytes);   // rowRange of a continuous Mat is contiguous
    return out;
}

void MobileGS::evictLeastSeenGrownLocked(size_t count) {
    const size_t total = mWallKeypoints3D.size();
    const size_t base = std::min(mDoodleBaseCount, total);
    if (count == 0 || total <= base || (size_t)mWallDescriptors.rows != total) return;
    if (mWallLastSeen.size() != total) mWallLastSeen.resize(total, 0);
    std::vector<size_t> grown;
    for (size_t i = base; i < total; ++i) grown.push_back(i);
    count = std::min(count, grown.size());
    // Oldest last sighting first; among equals, the earliest grown (lowest index).
    std::stable_sort(grown.begin(), grown.end(), [&](size_t a, size_t b) { return mWallLastSeen[a] < mWallLastSeen[b]; });
    std::vector<uint8_t> drop(total, 0);
    for (size_t k = 0; k < count; ++k) drop[grown[k]] = 1;
    const bool regionsTracked = mWallRegions.size() == total;
    cv::Mat keepD; std::vector<cv::Point3f> keepP; std::vector<uint8_t> keepR; std::vector<long> keepS;
    keepP.reserve(total - count); keepS.reserve(total - count);
    for (size_t i = 0; i < total; ++i) {
        if (drop[i]) continue;
        keepD.push_back(mWallDescriptors.row((int)i));
        keepP.push_back(mWallKeypoints3D[i]);
        keepS.push_back(mWallLastSeen[i]);
        if (regionsTracked) keepR.push_back(mWallRegions[i]);
    }
    mWallDescriptors = keepD;
    mWallKeypoints3D.swap(keepP);
    mWallLastSeen.swap(keepS);
    if (regionsTracked) mWallRegions.swap(keepR);
}

void MobileGS::restoreGrownWall(const cv::Mat& descs, const std::vector<cv::Point3f>& pts) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (descs.empty() || descs.rows != (int)pts.size() || mWallDescriptors.empty() ||
        descs.type() != mWallDescriptors.type() || descs.cols != mWallDescriptors.cols ||
        (size_t)mWallDescriptors.rows != mWallKeypoints3D.size()) return;
    // Only onto the captured Doodle: a set that already carries grown rows keeps them (this is a
    // restore, not a merge).
    if ((size_t)mWallDescriptors.rows != mDoodleBaseCount) return;
    const bool regionsTracked = mWallRegions.size() == mWallKeypoints3D.size();
    const int n = std::min(descs.rows, (int)kMaxGrownRows);
    const long seqNow = mPnpResultSeq.load(std::memory_order_relaxed);
    if (mWallLastSeen.size() != mWallKeypoints3D.size()) mWallLastSeen.resize(mWallKeypoints3D.size(), seqNow);
    for (int i = 0; i < n; ++i) {
        mWallDescriptors.push_back(descs.row(i));
        mWallKeypoints3D.push_back(pts[(size_t)i]);
        mWallLastSeen.push_back(seqNow);
        if (regionsTracked) mWallRegions.push_back(kRegionOutside);
    }
}

std::vector<uint8_t> MobileGS::exportPaintMarks() const {
    std::lock_guard<std::mutex> lock(mMutex);
    std::vector<uint8_t> out;
    const int rows = mPaintDescriptors.rows;
    if (rows <= 0 || (size_t)rows != mPaintPoints3D.size() || !mPaintDescriptors.isContinuous()) return out;
    const int32_t hdr[3] = {rows, mPaintDescriptors.cols, mPaintDescriptors.type()};
    const size_t descBytes = mPaintDescriptors.total() * mPaintDescriptors.elemSize();
    out.resize(sizeof(hdr) + (size_t)rows * 3 * sizeof(float) + descBytes);
    uint8_t* p = out.data();
    memcpy(p, hdr, sizeof(hdr)); p += sizeof(hdr);
    for (const auto& X : mPaintPoints3D) {
        const float xyz[3] = {X.x, X.y, X.z};
        memcpy(p, xyz, sizeof(xyz)); p += sizeof(xyz);
    }
    memcpy(p, mPaintDescriptors.data, descBytes);
    return out;
}

void MobileGS::restorePaintMarks(const cv::Mat& descs, const std::vector<cv::Point3f>& pts) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (descs.rows != (int)pts.size()) { mPaintDescriptors.release(); mPaintPoints3D.clear(); return; }
    mPaintDescriptors = descs.clone();
    mPaintPoints3D = pts;
    // Current artwork rows must be re-confirmed before being promoted again (dedup by generation).
    mArtworkPromoted.clear();
}

void MobileGS::carryDoodleFrameState(const float* newCaptureView16) {
    std::lock_guard<std::mutex> lock(mMutex);
    // A new capture is a new doodle frame. Paint marks and the map are in the OLD one. If this session
    // locked the old Doodle just now, that lock relates the two frames: carry them across rather than
    // throw away everything the wall has confirmed. Otherwise there is no relation, and they go.
    const bool fresh = newCaptureView16 != nullptr && mPnpResultSeq.load(std::memory_order_relaxed) > 0 &&
        mHasTrackingPose.load(std::memory_order_relaxed) &&
        (std::chrono::steady_clock::now() - mPnpPublishTime) < std::chrono::milliseconds(kCarryMaxAgeMs);
    if (fresh) {
        // X_newfp = C (V_capture inv(V_solve)) C X_solvecam, and X_solvecam = camFromFp X_oldfp. The view
        // matrices are ARCore's (GL convention, display-oriented like the reloc view); the doodle
        // frames are OpenCV's, hence C = diag(1,-1,-1) on both sides (see computeRectifyHomography).
        const glm::mat4 C(1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0,0,0,1);
        const glm::mat4 newFromOld = C * glm::make_mat4(newCaptureView16) * glm::inverse(glm::make_mat4(mPnpSolveView)) * C *
            glm::make_mat4(mPnpCamFromFpWorld);
        auto carry = [&](std::vector<cv::Point3f>& pts) {
            for (auto& P : pts) {
                const glm::vec4 X = newFromOld * glm::vec4(P.x, P.y, P.z, 1.0f);
                P = cv::Point3f(X.x, X.y, X.z);
            }
        };
        carry(mPaintPoints3D);
        carry(mMapPoints3D);
        if (!mMapPoints3D.empty()) mMapRevision.fetch_add(1, std::memory_order_relaxed);
        // The map is co-registered to its doodle's anchor: adopt the new one at the install that follows.
        mMapAnchorPending = !mMapPoints3D.empty();
        LOGI("New capture: carried %zu paint marks and %zu map points into the new doodle frame",
             mPaintPoints3D.size(), mMapPoints3D.size());
    } else {
        mPaintDescriptors.release();
        mPaintPoints3D.clear();
        // Dropped paint marks must be promotable again from the new capture's frame.
        std::fill(mArtworkPromoted.begin(), mArtworkPromoted.end(), (uint8_t)0);
        mMapDescriptors.release(); mMapPoints3D.clear(); mMapConfidence.clear(); mMapObs.clear();
        mMapRevision.fetch_add(1, std::memory_order_relaxed);
        mMapAnchorPending = false;
    }
    // Promotion flags index the artwork, not a frame: a feature already made a paint mark stays one.
    // The paint grid is design-relative and keeps everything it has confirmed.
}

void MobileGS::clearPaintMarks() {
    std::lock_guard<std::mutex> lock(mMutex);
    mPaintDescriptors.release();
    mPaintPoints3D.clear();
    mArtworkPromoted.clear();
    // Same frame change for area progress: a new capture re-baselines the bare wall.
    std::fill(mGrid.painted.begin(), mGrid.painted.end(), 0);
    std::fill(mGrid.pending.begin(), mGrid.pending.end(), 0);
    std::fill(mGrid.paintSum.begin(), mGrid.paintSum.end(), cv::Vec3f());
    std::fill(mGrid.paintN.begin(), mGrid.paintN.end(), 0);
    std::fill(mGrid.hasBase.begin(), mGrid.hasBase.end(), 0);
    mGrid.baseGroupsBuilt = false;
    mPendingGridRestore.clear();
    mPendingCorrob = PendingCorrob();
}

int MobileGS::getPaintMarkCount() const {
    std::lock_guard<std::mutex> lock(mMutex);
    return (int)mPaintPoints3D.size();
}

void MobileGS::getRelocResult(float* out, bool withSolveView, bool withSpread) const {
    std::lock_guard<std::mutex> lock(mMutex);
    memcpy(out, mPnpCamFromFpWorld, 16 * sizeof(float));
    out[16] = (float) mPnpInlierCount.load(std::memory_order_relaxed);
    out[17] = (float) mPnpMatchCount.load(std::memory_order_relaxed);
    out[18] = (float) mPnpResultSeq.load(std::memory_order_relaxed);
    if (withSolveView) memcpy(out + 19, mPnpSolveView, 16 * sizeof(float));
    // [35]: how far the inliers span the frame (a fraction of its area), or negative when it was not
    // measured. Written only when the caller's buffer has the slot (withSpread).
    if (withSpread) out[35] = mPnpInlierSpread;
}
void MobileGS::getDoodleAnchor(float* out16) const {
    std::lock_guard<std::mutex> lock(mMutex);
    memcpy(out16, mDoodleAnchorMatrix, 16 * sizeof(float));
}
