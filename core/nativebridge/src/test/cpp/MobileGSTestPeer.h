// Shared friend accessor for host tests (declared `friend struct MobileGSTestPeer` in MobileGS.h).
// One definition, included by every test translation unit, so the struct is ODR-identical.
#pragma once
#include <opencv2/core.hpp>
#include <algorithm>
#include <vector>
#include <cstring>
#include "MobileGS.h"

struct MobileGSTestPeer {
    static bool hasView(MobileGS& g) { return g.mHasDoodleView; }
    static bool hasPatch(MobileGS& g) { return !g.mWallPatch.empty(); }
    static const float* anchor(MobileGS& g) { return g.mDoodleAnchorMatrix; }
    static const float* intrinsics(MobileGS& g) { return g.mDoodleIntrinsics; }
    static const float* pnpIntrinsics(MobileGS& g) { return g.mPnpIntrinsics; }
    static bool hasDesignPlacement(MobileGS& g) { return g.mHasDesignPlacement; }
    static float designHalfW(MobileGS& g) { return g.mDesignHalfW; }
    static bool hasCapturePhoto(MobileGS& g) { return !g.mCaptureRgb.empty(); }
    static void setRelocReject(MobileGS& g, int v) { g.mLastRelocReject.store(v); }
    static void setCorrobGate(MobileGS& g, int v) { g.mCorrobGate.store(v); }
    static void setGrowOutcome(MobileGS& g, int v) { g.mGrowOutcome.store(v); }
    // Latch a published PnP result as the reloc worker would (counts + seq), for stale-result tests.
    static void setPnpResult(MobileGS& g, int inliers, int matches, long seq) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mPnpInlierCount.store(inliers);
        g.mPnpMatchCount.store(matches);
        g.mPnpResultSeq.store(seq);
    }
    static void setBeforeRelocPublishHook(MobileGS& g, std::function<void()> f) {
        g.mBeforeRelocPublishHook = std::move(f);
    }
    static uint64_t doodleGeneration(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mDoodleGeneration;
    }
    // Share of the registered clean-wall image that has real pixels behind it (-1 = none registered).
    static float cleanWallSupportedFraction(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        if (g.mCleanWallValid.empty()) return -1.0f;
        return (float)cv::countNonZero(g.mCleanWallValid) / (float)g.mCleanWallValid.total();
    }
    static size_t targetSetRows(MobileGS& g, int filter) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return (size_t)filter < g.mTargetSets.size() ? g.mTargetSets[(size_t)filter].pts.size() : 0;
    }
    static std::vector<uint8_t> targetCorrob(MobileGS& g, int filter) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return (size_t)filter < g.mTargetSets.size() ? g.mTargetSets[(size_t)filter].corrob : std::vector<uint8_t>{};
    }
    static std::vector<long> wallLastSeen(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mWallLastSeen;
    }
    static void setTargetCorrob(MobileGS& g, int filter, const std::vector<uint8_t>& c) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mTargetSets[(size_t)filter].corrob = c;
    }
    static void setCorroboratedOnly(MobileGS& g, const std::vector<uint8_t>& c, const std::vector<uint8_t>& p) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mArtworkCorroborated = c;
        g.mArtworkPromoted = p;
    }
    static long pnpSeq(MobileGS& g) { return g.mPnpResultSeq.load(); }
    // A lock of the current Doodle, published now: camera_from_doodle and the solve frame's view.
    static void setFreshLock(MobileGS& g, const float camFromFp16[16], const float solveView16[16]) {
        std::lock_guard<std::mutex> l(g.mMutex);
        std::memcpy(g.mPnpCamFromFpWorld, camFromFp16, 16 * sizeof(float));
        std::memcpy(g.mPnpSolveView, solveView16, 16 * sizeof(float));
        g.mPnpResultSeq.fetch_add(1);
        g.mPnpPublishTime = std::chrono::steady_clock::now();
        g.mHasTrackingPose.store(true);
    }
    static void setWallLastSeen(MobileGS& g, std::vector<long> seen) { std::lock_guard<std::mutex> l(g.mMutex); g.mWallLastSeen = std::move(seen); }
    static void evictGrown(MobileGS& g, size_t n) { std::lock_guard<std::mutex> l(g.mMutex); g.evictLeastSeenGrownLocked(n); }
    static std::vector<cv::Point3f> wallPoints(MobileGS& g) { std::lock_guard<std::mutex> l(g.mMutex); return g.mWallKeypoints3D; }
    static long long evalFrameCounter(MobileGS& g) { return g.mEvalSyncFrameCounter.load(); }
    static void setWallPoints(MobileGS& g, const std::vector<cv::Point3f>& p) { g.mWallKeypoints3D = p; }
    static void grow(MobileGS& g, const glm::mat4& camFromFp, const std::vector<cv::KeyPoint>& kps,
                     const cv::Mat& descs, double fx, double fy, double cx, double cy) {
        g.growMapFromReloc(camFromFp, kps, descs, fx, fy, cx, cy);
    }
    static std::vector<cv::Point3f> mapPoints(MobileGS& g) { return g.mMapPoints3D; }
    static void setWallRegions(MobileGS& g, const std::vector<uint8_t>& r) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mWallRegions = r;
    }
    static size_t wallPointCount(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mWallKeypoints3D.size();
    }
    static size_t wallRegionCount(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mWallRegions.size();
    }
    // What self-grow does to the stored set, without running the detector: append [pts] with [descs].
    static void appendGrown(MobileGS& g, const std::vector<cv::Point3f>& pts, const cv::Mat& descs, uint8_t region) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        for (int i = 0; i < (int)pts.size(); ++i) {
            g.mWallKeypoints3D.push_back(pts[(size_t)i]);
            g.mWallDescriptors.push_back(descs.row(i));
            if (!g.mWallRegions.empty()) g.mWallRegions.push_back(region);
        }
    }
    static void setMap(MobileGS& g, const std::vector<cv::Point3f>& p, const cv::Mat& d,
                       const std::vector<float>& conf, const std::vector<int>& obs) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mMapPoints3D = p; g.mMapDescriptors = d.clone(); g.mMapConfidence = conf; g.mMapObs = obs;
    }
    static std::vector<float> mapConfidence(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mMapConfidence;
    }
    static std::vector<int> mapObs(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mMapObs;
    }
    static void setSelfGrow(MobileGS& g, bool on) { g.mSelfGrowEnabled.store(on); }
    static void setPnpSpread(MobileGS& g, float v) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mPnpInlierSpread = v;
    }
    static void setCorroborated(MobileGS& g, const std::vector<uint8_t>& c) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mArtworkCorroborated = c;
        g.mArtworkPromoted.assign(c.size(), 1);
    }
    static void setArtworkPoints(MobileGS& g, const std::vector<cv::Point2f>& pts, int w, int h) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mArtworkKeypoints2D = pts;
        g.mArtworkImageW = w;
        g.mArtworkImageH = h;
    }
    static std::vector<uint8_t> corroborated(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mArtworkCorroborated;
    }
    static std::vector<uint8_t> promoted(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mArtworkPromoted;
    }
    // Area progress: every cell painted / how many are.
    static void paintAll(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        std::fill(g.mGrid.painted.begin(), g.mGrid.painted.end(), 1);
    }
    static int paintedCells(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return (int)std::count(g.mGrid.painted.begin(), g.mGrid.painted.end(), 1);
    }
    static void setImageTargetSettleMs(MobileGS& g, long long ms) { g.mTarget.settleMs = ms; }
    static void updateImageTarget(MobileGS& g, const cv::Mat& frame, const float* camFromFp, const float* K,
                                  int inliers, int matches, float spread) {
        g.updateImageTarget(frame, camFromFp, K, inliers, matches, spread);
    }
    // The paint grid's verdict on one design cell, as updatePaintGrid leaves it.
    static int gridCells(MobileGS& g) { std::lock_guard<std::mutex> l(g.mMutex); return g.mGrid.cols * g.mGrid.rows; }
    static void markCells(MobileGS& g, bool painted, bool seen) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        const size_t n = (size_t)(g.mGrid.cols * g.mGrid.rows);
        g.mGrid.painted.assign(n, painted ? 1 : 0);
        g.mGrid.seenNow.assign(n, seen ? 1 : 0);
    }
    static void setFeatureProgress(MobileGS& g, float v) { g.mFeatureProgress.store(v); }
    static std::vector<cv::Point2f> targetPoints(MobileGS& g, int filter) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return (size_t)filter < g.mTargetSets.size() ? g.mTargetSets[(size_t)filter].pts : std::vector<cv::Point2f>{};
    }
    // Stand a detector in for ORB (the bundled SuperPoint model does not load in host OpenCV 4).
    static void setFeatureDetector(MobileGS& g, cv::Ptr<cv::Feature2D> d) { g.mFeatureDetector = std::move(d); }
    static int mapDescriptorType(MobileGS& g) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        return g.mMapDescriptors.type();
    }
    // An artwork registration with the given descriptors, bypassing detection.
    static void setArtwork(MobileGS& g, const cv::Mat& descs, const std::vector<cv::Point2f>& pts, int w, int h) {
        std::lock_guard<std::mutex> lock(g.mMutex);
        g.mArtworkDescriptors = descs.clone();
        g.mArtworkKeypoints2D = pts;
        g.mArtworkImageW = w;
        g.mArtworkImageH = h;
        g.mArtworkCorroborated.assign(pts.size(), 0);
        g.mArtworkPromoted.assign(pts.size(), 0);
    }
};
