// Host tests for the relocalization pass and the pure helpers around it. The pass is driven through
// the real public entry point (scheduleRelocCheck in EVAL SYNC mode, which runs it inline on the
// calling thread), against a synthetic textured wall, so these exercise production code rather than
// a restatement of it.
#include <gtest/gtest.h>
#include <opencv2/opencv.hpp>
#include <cmath>
#include <cstring>
#include "MobileGS.h"
#include "KeypointGrid.h"
#include "DesignFilters.h"
#include "MobileGSTestPeer.h"

namespace {

// Deterministic, corner-rich "marks on a wall": rectangles, lines and blobs on a mid-grey ground.
cv::Mat makeWall(int w, int h, uint64_t seed = 0x9a11) {
    cv::RNG rng(seed);
    cv::Mat img(h, w, CV_8UC3, cv::Scalar(150, 150, 150));
    for (int i = 0; i < 160; ++i) {
        const int x = rng.uniform(0, w - 30), y = rng.uniform(0, h - 30);
        const int c = rng.uniform(0, 255);
        cv::rectangle(img, cv::Rect(x, y, rng.uniform(6, 30), rng.uniform(6, 30)),
                      cv::Scalar(c, 255 - c, (c * 7) % 255), cv::FILLED);
    }
    for (int i = 0; i < 60; ++i) {
        cv::line(img, cv::Point(rng.uniform(0, w), rng.uniform(0, h)),
                 cv::Point(rng.uniform(0, w), rng.uniform(0, h)), cv::Scalar(20, 20, 20), 2);
    }
    for (int i = 0; i < 80; ++i) {
        cv::circle(img, cv::Point(rng.uniform(0, w), rng.uniform(0, h)), rng.uniform(3, 9),
                   cv::Scalar(rng.uniform(0, 80), rng.uniform(0, 80), rng.uniform(0, 80)), cv::FILLED);
    }
    return img;
}

// A metric doodle of [img] as a frontal wall at Z = 1 m in the capture camera's (OpenCV) frame,
// built by the production generateDoodle path from a constant 1000 mm depth map.
void doodleFrontalWall(MobileGS& g, const cv::Mat& img, const float K[4]) {
    const int dw = img.cols / 4, dh = img.rows / 4;
    std::vector<uint16_t> depth((size_t)dw * dh, 1000);
    const float view[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    auto fd = g.generateDoodle(img, cv::Mat(), reinterpret_cast<const uint8_t*>(depth.data()),
                                    dw, dh, dw * (int)sizeof(uint16_t), K, view);
    ASSERT_GE(g.getWallKeypointCount(), 50) << "synthetic wall too featureless for the test";
}

// doodle_from_design for a design composite that IS the captured image, laid on the Z = 1 wall:
// design-local (lx, ly) = image (u, v) mapped through the capture camera. OverlayRenderer's V flip
// means design +y is image -y, hence the -1 on Y (and Z, to keep it a proper rotation).
void placeDesignOnImage(MobileGS& g, int w, int h, const float K[4], float out[16], float& hw, float& hh) {
    hw = (float)w / (2.0f * K[0]);
    hh = (float)h / (2.0f * K[1]);
    const float m[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0,
                         (w * 0.5f - K[2]) / K[0], (h * 0.5f - K[3]) / K[1], 1.0f, 1};
    std::memcpy(out, m, sizeof m);
    g.setDesignPlacement(out, hw, hh);
}

} // namespace

// ---- Eval sync cadence (replaces JVM restatements of this arithmetic in EvalSyncRelocGuardTest) ----

TEST(MobileGSEvalSync, CadenceIsFlooredAtOneAndZeroMeansOff) {
    MobileGS g;
    EXPECT_EQ(0, g.evalSyncEveryN()) << "a fresh engine is not in sync mode";
    for (int n : {0, -1, INT32_MIN}) {
        g.setEvalSyncReloc(true, n);
        EXPECT_EQ(1, g.evalSyncEveryN()) << "N=" << n << " must floor to every frame, never to none";
    }
    g.setEvalSyncReloc(true, 5);
    EXPECT_EQ(5, g.evalSyncEveryN());
    g.setEvalSyncReloc(false, 5);
    EXPECT_EQ(0, g.evalSyncEveryN()) << "0 is the off marker, unreachable as a real cadence";
}

TEST(MobileGSEvalSync, RunsExactlyOnePassEveryNFramesAndResetsPhaseOnToggle) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(320, 240);
    const float K[4] = {300.f, 300.f, 160.f, 120.f};
    doodleFrontalWall(g, wall, K);

    // A pass always overwrites the reject code, so a sentinel tells which frames ran one.
    auto countPasses = [&](int frames) {
        int passes = 0;
        for (int i = 0; i < frames; ++i) {
            MobileGSTestPeer::setRelocReject(g, 99);
            g.scheduleRelocCheck(wall);
            if (g.lastRelocReject() != 99) ++passes;
        }
        return passes;
    };
    for (int everyN : {1, 3, 5}) {
        g.setEvalSyncReloc(true, everyN);
        EXPECT_EQ(30 / everyN, countPasses(30)) << "cadence " << everyN;
    }
    // Phase resets on the transition: frame 3 of a fresh every-3 run is the first pass.
    g.setEvalSyncReloc(true, 3);
    EXPECT_EQ(0, MobileGSTestPeer::evalFrameCounter(g));
    EXPECT_EQ(0, countPasses(2));
    EXPECT_EQ(1, countPasses(1));
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// ---- Reloc pass behaviour ------------------------------------------------------------------------

TEST(MobileGSReloc, LocksOnTheDoodledWallAndPublishesTheLiveCamera) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat full = makeWall(800, 600);
    const float Kfp[4] = {700.f, 700.f, 400.f, 300.f};
    doodleFrontalWall(g, full, Kfp);

    // The live frame is a CROP of the capture: same focal, shifted principal point. Correct
    // geometry is only recovered if the solve and every consumer use the LIVE camera.
    const cv::Rect crop(100, 80, 640, 480);
    const cv::Mat live = full(crop).clone();
    const float Klive[4] = {700.f, 700.f, 400.f - crop.x, 300.f - crop.y};
    g.setLiveIntrinsics(Klive);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(live);

    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    float out[35];
    g.getRelocResult(out, false);
    // camera_from_doodle: the live camera is the capture camera, so ~identity.
    EXPECT_NEAR(0.f, out[12], 0.02f);
    EXPECT_NEAR(0.f, out[13], 0.02f);
    EXPECT_NEAR(0.f, out[14], 0.02f);
    for (int i = 0; i < 4; ++i) EXPECT_FLOAT_EQ(Klive[i], MobileGSTestPeer::pnpIntrinsics(g)[i]);
    // Inliers can never exceed the correspondences the solve was given, and the published count
    // must BE that set (mPnpMatchCount is recorded at the solve).
    EXPECT_LE(g.lastRelocInliers(), g.lastRelocMatches());
    EXPECT_EQ((int)out[17], g.lastRelocMatches());
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// The doodle is expected but built upon: marks get painted over as the mural grows, and the lock must
// keep solving from whatever survives. Cover a growing share of the wall (flat dark paint, as a
// sprayed fill would) and require the lock to hold on the remaining marks, at the true pose.
TEST(MobileGSReloc, LockSurvivesPartOfTheDoodleBeingPaintedOver) {
    const cv::Mat full = makeWall(800, 600);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    for (float covered : {0.30f, 0.50f}) {
        MobileGS g;
        g.initialize(0, 0);
        doodleFrontalWall(g, full, K);
        cv::Mat live = full.clone();
        cv::rectangle(live, cv::Rect(0, 0, (int)(full.cols * covered), full.rows),
                      cv::Scalar(25, 25, 25), cv::FILLED);
        g.setLiveIntrinsics(K);
        g.setEvalSyncReloc(true, 1);
        g.scheduleRelocCheck(live);
        ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject()) << "covered " << covered;
        float out[35];
        g.getRelocResult(out, false);
        EXPECT_NEAR(0.f, out[12], 0.03f) << "covered " << covered;
        EXPECT_NEAR(0.f, out[13], 0.03f) << "covered " << covered;
        EXPECT_NEAR(0.f, out[14], 0.03f) << "covered " << covered;
        g.setEvalSyncReloc(false, 1);
        g.destroy();
    }
}

// Out of the pocket the frame is dark and noisy (auto-exposure has not settled), the phone
// is somewhere else, and part of the doodle is painted over. Every one of these must still lock.
TEST(MobileGSReloc, PocketReturnConditionsSweep) {
    const cv::Mat full = makeWall(800, 600);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    struct Case { const char* name; float gain; float noise; float scale; float rotDeg; float covered; };
    const Case cases[] = {
        {"same view", 1.0f, 0, 1.0f, 0, 0},
        {"dark 0.5", 0.5f, 4, 1.0f, 0, 0},
        {"dark 0.25 noisy", 0.25f, 8, 1.0f, 0, 0},
        {"scale 0.8", 1.0f, 0, 0.8f, 0, 0},
        {"scale 0.6", 1.0f, 0, 0.6f, 0, 0},
        {"rot 15", 1.0f, 0, 1.0f, 15, 0},
        {"rot 30", 1.0f, 0, 1.0f, 30, 0},
        {"dark.4+scale.8+rot10+cov.3", 0.4f, 6, 0.8f, 10, 0.3f},
        {"dark.3+scale.7+rot20+cov.4", 0.3f, 8, 0.7f, 20, 0.4f},
    };
    for (const auto& c : cases) {
        MobileGS g;
        g.initialize(0, 0);
        doodleFrontalWall(g, full, K);
        cv::Mat live = full.clone();
        if (c.covered > 0)
            cv::rectangle(live, cv::Rect(0, 0, (int)(full.cols * c.covered), full.rows),
                          cv::Scalar(25, 25, 25), cv::FILLED);
        cv::Mat M = cv::getRotationMatrix2D(cv::Point2f(400.f, 300.f), c.rotDeg, c.scale);
        cv::warpAffine(live, live, M, live.size(), cv::INTER_LINEAR, cv::BORDER_CONSTANT, cv::Scalar(20, 20, 20));
        live.convertTo(live, -1, c.gain, 0);
        if (c.noise > 0) {
            cv::Mat n(live.size(), CV_8SC3);
            cv::randn(n, 0, c.noise);
            cv::Mat l16; live.convertTo(l16, CV_16SC3); l16 += cv::Mat_<cv::Vec3s>(n);
            l16.convertTo(live, CV_8UC3);
        }
        g.setLiveIntrinsics(K);
        g.setEvalSyncReloc(true, 1);
        g.scheduleRelocCheck(live);
        printf("[pocket] %-28s reject=%d matches=%d inliers=%d\n", c.name,
               g.lastRelocReject(), g.lastRelocMatches(), g.lastRelocInliers());
        EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject()) << c.name;
        EXPECT_GE(g.lastRelocInliers(), 20) << c.name;
        g.setEvalSyncReloc(false, 1);
        g.destroy();
    }
}

// Out of the pocket the doodle's own marks may be covered or out of frame, and the standing pose is
// stale. What the artist's marks were grown into -- the persistent wall map -- must still carry the
// lock: tried whole when there is no pose at all, and gated by the sensors' guess when a lock once
// recorded the wall's orientation in the earth frame.
TEST(MobileGSReloc, MapCarriesTheLockWhenTheDoodleIsCoveredAndThePoseIsStale) {
    const cv::Mat full = makeWall(800, 600);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Rect patch(250, 200, 300, 200);
    cv::Mat doodleImg(full.size(), full.type(), cv::Scalar(150, 150, 150));
    full(patch).copyTo(doodleImg(patch));

    // The map: ORB over the whole wall, points on the Z = 1 wall plane of the capture camera.
    cv::Mat gray; cv::cvtColor(full, gray, cv::COLOR_BGR2GRAY);
    std::vector<cv::KeyPoint> kps; cv::Mat descs;
    cv::ORB::create(1500)->detectAndCompute(gray, cv::noArray(), kps, descs);
    std::vector<cv::Point3f> pts; for (auto& k : kps)
        pts.emplace_back((k.pt.x - K[2]) / K[0], (k.pt.y - K[3]) / K[1], 1.0f);

    cv::Mat live = full.clone();
    cv::rectangle(live, patch, cv::Scalar(25, 25, 25), cv::FILLED);   // the marks, painted over

    for (bool withEarlierLock : {false, true}) {
        MobileGS g;
        g.initialize(0, 0);
        doodleFrontalWall(g, doodleImg, K);
        g.setMapRelocEnabled(true);
        MobileGSTestPeer::setMap(g, pts, descs, std::vector<float>(pts.size(), 0.5f),
                                 std::vector<int>(pts.size(), 3));
        g.setLiveIntrinsics(K);
        g.setEvalSyncReloc(true, 1);
        const float att[9] = {1,0,0, 0,1,0, 0,0,1};
        if (withEarlierLock) {
            g.setCameraAttitude(att);
            g.setTrackingPoseValid(true);
            g.scheduleRelocCheck(doodleImg);               // a clean lock records earth <- doodle
            ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
        }
        g.setTrackingPoseValid(false);                       // the pocket: nothing fresh
        g.setCameraAttitude(withEarlierLock ? att : nullptr);
        g.scheduleRelocCheck(live);
        EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject()) << "earlier lock " << withEarlierLock;
        EXPECT_GE(g.lastRelocInliers(), 20) << "earlier lock " << withEarlierLock;
        g.setEvalSyncReloc(false, 1);
        g.destroy();
    }
}

// The standalone (SphereSLAM) doodle frame: points on the centred page plane z = 0, Y up, an
// identity doodle anchor — no capture camera. A live camera square-on to the page must lock
// and report camera_from_doodle in that frame: page x → image right, page y (up) → image down,
// so R = diag(1, −1, −1) and the page lies `distance` ahead.
TEST(MobileGSReloc, LocksOnAStandalonePageFrameFingerprint) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat page = makeWall(640, 480);
    cv::Mat gray;
    cv::cvtColor(page, gray, cv::COLOR_BGR2GRAY);
    std::vector<cv::KeyPoint> kps;
    cv::Mat descs;
    cv::ORB::create(1500)->detectAndCompute(gray, cv::noArray(), kps, descs);
    ASSERT_GE((int)kps.size(), 100) << "synthetic page too featureless for the test";

    // 1 mm per page pixel, centred on the image centre, Y up.
    const float unitsPerPx = 0.001f, distance = 0.5f;
    const float cx = (page.cols - 1) * 0.5f, cy = (page.rows - 1) * 0.5f;
    std::vector<cv::Point3f> points;
    for (const auto& k : kps) points.emplace_back((k.pt.x - cx) * unitsPerPx, -(k.pt.y - cy) * unitsPerPx, 0.f);
    const float identity[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    // A camera `distance` from the page with f = distance / unitsPerPx sees the page 1:1.
    const float K[4] = {distance / unitsPerPx, distance / unitsPerPx, cx, cy};
    g.restoreWallDoodleMetric(descs, points, identity, K);
    EXPECT_FALSE(MobileGSTestPeer::hasView(g)) << "a page frame has no capture-camera view";

    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(page);

    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    float out[35];
    g.getRelocResult(out, false);
    // Column-major camera_from_doodle.
    EXPECT_NEAR(1.f, out[0], 0.02f);
    EXPECT_NEAR(-1.f, out[5], 0.02f);
    EXPECT_NEAR(-1.f, out[10], 0.02f);
    EXPECT_NEAR(0.f, out[12], 0.005f);
    EXPECT_NEAR(0.f, out[13], 0.005f);
    EXPECT_NEAR(distance, out[14], 0.01f);
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

TEST(MobileGSReloc, PaintMarkCorrespondencesCountInThePublishedMatchTotal) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(640, 480);
    const float K[4] = {600.f, 600.f, 320.f, 240.f};
    doodleFrontalWall(g, wall, K);
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    const int wallOnly = g.lastRelocMatches();

    // Paint marks: the same wall features re-registered as painted design features. They are
    // matched AFTER the backbone and appended to the PnP set, so they must appear in the total.
    std::vector<cv::KeyPoint> kps; cv::Mat descs;
    cv::Mat gray; cv::cvtColor(wall, gray, cv::COLOR_RGB2GRAY);
    cv::createCLAHE(2.0, cv::Size(8, 8))->apply(gray, gray);
    cv::ORB::create(1000)->detectAndCompute(gray, cv::noArray(), kps, descs);
    std::vector<cv::Point3f> pts;
    for (const auto& k : kps) pts.emplace_back((k.pt.x - K[2]) / K[0], (k.pt.y - K[3]) / K[1], 1.0f);
    g.restorePaintMarks(descs, pts);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());

    float out[35];
    g.getRelocResult(out, false);
    EXPECT_GT(g.lastRelocMatches(), wallOnly) << "paint-mark correspondences missing from the total";
    EXPECT_EQ((int)out[17], g.lastRelocMatches()) << "published total is not the set PnP solved";
    EXPECT_LE(g.lastRelocInliers(), g.lastRelocMatches()) << "inlier ratio above 100%";
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

TEST(MobileGSReloc, GatedCorroborationProjectsWithTheLiveCamera) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat full = makeWall(800, 600, 0x51de);
    const float Kfp[4] = {700.f, 700.f, 400.f, 300.f};
    doodleFrontalWall(g, full, Kfp);
    // The design composite is the captured image itself, placed exactly where it was captured.
    g.setArtworkDoodle(full, nullptr, 0, 0, 0, nullptr, nullptr);
    float fpFromDesign[16]; float hw, hh;
    placeDesignOnImage(g, full.cols, full.rows, Kfp, fpFromDesign, hw, hh);

    const cv::Rect crop(120, 90, 640, 480);
    const cv::Mat live = full(crop).clone();
    const float Klive[4] = {700.f, 700.f, 400.f - crop.x, 300.f - crop.y};
    g.setLiveIntrinsics(Klive);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(live);

    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    ASSERT_EQ(MobileGS::kCorrobGated, g.corrobGateReason());
    ASSERT_GT(g.corrobPredicted(), 50);
    // Projected with the capture camera instead, every prediction lands (120, 90) px away -- far
    // outside a ~20 px search radius -- and almost nothing corroborates.
    // A modest floor: a correctly projected search matches well above it, a mis-projected one ~0.
    EXPECT_GT(g.corrobMatched(), g.corrobPredicted() / 8)
        << "matched " << g.corrobMatched() << " of " << g.corrobPredicted();
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

TEST(MobileGSReloc, EarlyOutAttemptsDoNotKeepThePreviousOutcomeCodes) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(320, 240);
    const float K[4] = {300.f, 300.f, 160.f, 120.f};
    doodleFrontalWall(g, wall, K);
    g.setEvalSyncReloc(true, 1);

    // No artwork registered: the pass reaches tryUpdateDoodle, which returns before the
    // promotion block -- and must not leave the previous attempt's grow verdict standing.
    MobileGSTestPeer::setCorrobGate(g, MobileGS::kCorrobGated);
    MobileGSTestPeer::setGrowOutcome(g, MobileGS::kGrowPromoted);
    g.scheduleRelocCheck(wall);
    EXPECT_EQ(MobileGS::kCorrobNoArtwork, g.corrobGateReason());
    EXPECT_EQ(MobileGS::kGrowNotRun, g.growOutcome());

    // Doodle replaced by one with no 3D points: the pass returns before tryUpdateDoodle.
    MobileGSTestPeer::setCorrobGate(g, MobileGS::kCorrobGated);
    MobileGSTestPeer::setGrowOutcome(g, MobileGS::kGrowPromoted);
    g.restoreWallDoodle(cv::Mat(3, 32, CV_8U, cv::Scalar(1)), {});
    g.scheduleRelocCheck(wall);
    EXPECT_EQ(MobileGS::kRelocNoDoodle, g.lastRelocReject());
    EXPECT_EQ(MobileGS::kCorrobNotRun, g.corrobGateReason());
    EXPECT_EQ(MobileGS::kGrowNotRun, g.growOutcome());
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

TEST(MobileGSReloc, ASolveInFlightWhenTheDoodleIsReplacedNeverPublishes) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(640, 480);
    const float K[4] = {600.f, 600.f, 320.f, 240.f};
    doodleFrontalWall(g, wall, K);
    g.setEvalSyncReloc(true, 1);

    // Control: with nothing replaced the same frame locks, so the assertions below are about the
    // generation check and not about a frame that never solves.
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    const long seqBefore = MobileGSTestPeer::pnpSeq(g);

    // Replace the doodle (a re-capture's restore) at the instant the solve is about to publish.
    MobileGSTestPeer::setBeforeRelocPublishHook(g, [&g] {
        g.restoreWallDoodle(cv::Mat(3, 32, CV_8U, cv::Scalar(5)), {{0,0,1}, {1,0,1}, {0,1,1}});
    });
    g.scheduleRelocCheck(wall);
    MobileGSTestPeer::setBeforeRelocPublishHook(g, nullptr);

    EXPECT_EQ(seqBefore, MobileGSTestPeer::pnpSeq(g)) << "a solve against the replaced doodle advanced the seq";
    float out[35];
    g.getRelocResult(out, true);
    EXPECT_FLOAT_EQ(0.f, out[16]) << "the old wall's inliers were latched onto the new doodle";
    EXPECT_FLOAT_EQ(0.f, out[17]);
    for (int i = 0; i < 16; ++i) EXPECT_FLOAT_EQ(i % 5 == 0 ? 1.f : 0.f, out[i]) << "pose[" << i << "]";
    EXPECT_NE(MobileGS::kRelocOk, g.lastRelocReject());
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

TEST(MobileGSReloc, ASolveInFlightWhenTheDoodleIsClearedNeverPublishes) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(640, 480);
    const float K[4] = {600.f, 600.f, 320.f, 240.f};
    doodleFrontalWall(g, wall, K);
    g.setEvalSyncReloc(true, 1);
    const long seqBefore = MobileGSTestPeer::pnpSeq(g);
    MobileGSTestPeer::setBeforeRelocPublishHook(g, [&g] { g.clearWallDoodle(); });
    g.scheduleRelocCheck(wall);
    MobileGSTestPeer::setBeforeRelocPublishHook(g, nullptr);
    EXPECT_EQ(seqBefore, MobileGSTestPeer::pnpSeq(g));
    EXPECT_NE(MobileGS::kRelocOk, g.lastRelocReject());
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// ---- Pure helpers --------------------------------------------------------------------------------

TEST(MobileGSIntrinsics, LiveWinsThenDoodleThenAFrameCentredDefault) {
    const float live[4] = {500, 510, 300, 200}, fp[4] = {900, 910, 960, 540}, none[4] = {0, 0, 0, 0};
    double k[4];
    EXPECT_TRUE(MobileGS::relocCameraIntrinsics(live, fp, 640, 480, k));
    EXPECT_DOUBLE_EQ(500, k[0]); EXPECT_DOUBLE_EQ(200, k[3]);
    EXPECT_TRUE(MobileGS::relocCameraIntrinsics(none, fp, 640, 480, k));
    EXPECT_DOUBLE_EQ(900, k[0]); EXPECT_DOUBLE_EQ(540, k[3]);
    EXPECT_FALSE(MobileGS::relocCameraIntrinsics(none, none, 640, 480, k));
    EXPECT_DOUBLE_EQ(320, k[2]) << "default principal point must be the frame's centre";
    EXPECT_DOUBLE_EQ(240, k[3]);
}

TEST(MobileGSIntrinsics, RectifyHomographyUsesBothCameras) {
    // Same pose, different cameras (the live frame is the capture at half resolution): a doodle
    // pixel must map to the live pixel of the same ray, i.e. H = K_cur * K_fp^-1.
    const cv::Matx33d Kfp(1000, 0, 960, 0, 1000, 540, 0, 0, 1);
    const cv::Matx33d Kcur(500, 0, 480, 0, 500, 270, 0, 0, 1);
    bool ok = false;
    const cv::Matx33d H = MobileGS::planeHomography(Kcur, Kfp, cv::Matx33d::eye(), cv::Vec3d(0, 0, 0),
                                                    cv::Vec3d(0, 0, 1), 2.0, &ok);
    ASSERT_TRUE(ok);
    const cv::Vec3d p = H * cv::Vec3d(1460, 790, 1);   // 500 px right / 250 px down of centre
    EXPECT_NEAR(730.0, p[0] / p[2], 1e-6);
    EXPECT_NEAR(395.0, p[1] / p[2], 1e-6);

    // A pure translation along x at distance d shifts every pixel by fx_cur * tx / d.
    const cv::Matx33d H2 = MobileGS::planeHomography(Kcur, Kfp, cv::Matx33d::eye(), cv::Vec3d(0.1, 0, 0),
                                                     cv::Vec3d(0, 0, 1), 2.0, &ok);
    ASSERT_TRUE(ok);
    const cv::Vec3d q = H2 * cv::Vec3d(960, 540, 1);
    EXPECT_NEAR(480.0 + 500 * 0.1 / 2.0, q[0] / q[2], 1e-6);
}

TEST(MobileGSFrames, PageFrameIsNotACaptureCamera) {
    std::vector<cv::Point3f> page, camera;
    cv::RNG rng(3);
    for (int i = 0; i < 40; ++i) {
        const float x = rng.uniform(-0.5f, 0.5f), y = rng.uniform(-0.4f, 0.4f);
        page.emplace_back(x, y, 0.0f);                 // centred SphereSLAM page frame
        camera.emplace_back(x, y, 2.0f + 0.001f * x);  // capture camera, wall 2 m ahead
    }
    EXPECT_FALSE(MobileGS::doodleFrameIsCaptureCamera(page));
    EXPECT_TRUE(MobileGS::doodleFrameIsCaptureCamera(camera));
    // Scale-free: normalised (non-metric) page units read the same.
    for (auto& p : page) p *= 0.01f;
    EXPECT_FALSE(MobileGS::doodleFrameIsCaptureCamera(page));
}

TEST(MobileGSFrames, AutoFitRefusesAPageFrameDoodleWithAReason) {
    MobileGS g;
    std::vector<cv::Point3f> page;
    for (int i = 0; i < 20; ++i) page.emplace_back(-0.5f + 0.05f * i, (i % 5) * 0.1f - 0.2f, 0.0f);
    const float anchor[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    const float K[4] = {500.f, 500.f, 160.f, 120.f};
    g.restoreWallDoodleMetric(cv::Mat(20, 32, CV_8U, cv::Scalar(4)), page, anchor, K);
    const cv::Mat wall = makeWall(320, 240);
    g.setArtworkDoodle(wall, nullptr, 0, 0, 0, nullptr, nullptr);
    g.setCaptureImage(wall, K);
    const float fpFromDesign[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    g.setDesignPlacement(fpFromDesign, 0.5f, 0.4f);
    float out5[5];
    EXPECT_FALSE(g.autoFitDesign(out5));
    EXPECT_EQ(MobileGS::kAutoFitPageFrame, g.lastAutoFitResult());
}

TEST(MobileGSFrames, AutoFitFindsPaintWithTheDoodleBuildersDesignFeatures) {
    // Capture-camera doodle: the wall 2 m ahead. The design is placed 1 m x 0.8 m, centred, upright;
    // the paint in the photo is the same design 6 cm to the right.
    MobileGS g;
    std::vector<cv::Point3f> wall;
    for (int i = 0; i < 40; ++i) wall.emplace_back(-0.6f + 0.03f * i, (i % 8) * 0.1f - 0.35f, 2.0f);
    const float anchor[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    const float K[4] = {500.f, 500.f, 320.f, 240.f};
    g.restoreWallDoodleMetric(cv::Mat(40, 32, CV_8U, cv::Scalar(4)), wall, anchor, K);   // ORB doodle
    const cv::Mat design = makeWall(320, 256);
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();
    ASSERT_GT(g.readyFilterTargets(), 0);
    const float fpFromDesign[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0,0,2,1};   // local y up, facing the camera
    g.setDesignPlacement(fpFromDesign, 0.5f, 0.4f);

    // 1 m at 2 m is 250 px; 6 cm is 15 px.
    cv::Mat photo(480, 640, CV_8UC3, cv::Scalar(150, 150, 150)), paint;
    cv::resize(design, paint, cv::Size(250, 200), 0, 0, cv::INTER_AREA);
    paint.copyTo(photo(cv::Rect(320 - 125 + 15, 240 - 100, 250, 200)));
    g.setCaptureImage(photo, K);

    float out5[5];
    ASSERT_TRUE(g.autoFitDesign(out5));
    EXPECT_EQ(MobileGS::kAutoFitOk, g.lastAutoFitResult());
    EXPECT_NEAR(0.06f, out5[0], 0.01f);
    EXPECT_NEAR(0.0f, out5[1], 0.01f);
    EXPECT_NEAR(0.0f, out5[2], 0.02f);
    EXPECT_NEAR(1.0f, out5[3], 0.03f);

    // Align on request takes the same fit.
    float req5[5];
    ASSERT_TRUE(g.autoFitDesign(req5, /*minimumEvidence=*/true));
    EXPECT_NEAR(0.06f, req5[0], 0.01f);
}

// The wall's own texture is there from start to finish. The design here is a crop of the bare wall
// at A (where it is placed); paint copies it at B. Every match at A is the wall itself, which
// the clean-wall photo explains as well as the design does, so Align goes to the paint at B.
TEST(MobileGSFrames, AlignIgnoresTheWallsOwnTextureWithACleanWallPhoto) {
    const float K[4] = {500.f, 500.f, 320.f, 240.f};   // wall 2 m ahead: 1 px = 4 mm
    const cv::Mat bare = makeWall(640, 480);
    const cv::Rect A(40, 40, 240, 180), B(360, 260, 240, 180);
    const cv::Mat design = bare(A).clone();
    cv::Mat photo = bare.clone();
    design.copyTo(photo(B));
    auto run = [&](bool clean, float out5[5]) {
        MobileGS g;
        g.initialize(0, 0);
        std::vector<cv::Point3f> wall;
        for (int i = 0; i < 40; ++i) wall.emplace_back(-1.2f + 0.06f * i, (i % 8) * 0.12f - 0.4f, 2.0f);
        const float anchor[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
        g.restoreWallDoodleMetric(cv::Mat(40, 32, CV_8U, cv::Scalar(4)), wall, anchor, K);   // ORB doodle
        g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
        g.awaitFilterTargets();
        // Placed over A: centre pixel (160, 130) -> (-0.64, -0.44, 2) m; local y up.
        const float fpFromDesign[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, -0.64f,-0.44f,2,1};
        g.setDesignPlacement(fpFromDesign, 0.48f, 0.36f);
        g.setCaptureImage(photo, K);
        if (clean) EXPECT_TRUE(g.setCleanWallImage(bare));
        const bool ok = g.autoFitDesign(out5);
        g.destroy();
        return ok;
    };
    float without[5], with[5];
    // Without a clean-wall photo the texture at A and the paint at B are ambiguous to the ratio test:
    // whatever comes out, it is not the paint.
    if (run(false, without)) EXPECT_GT(std::abs(without[0] - 1.28f), 0.1f);
    ASSERT_TRUE(run(true, with));
    // B is 320 px right and 220 px down of A: (+1.28, -0.88) m in design-local (y up).
    EXPECT_NEAR(1.28f, with[0], 0.02f);
    EXPECT_NEAR(-0.88f, with[1], 0.02f);
    EXPECT_NEAR(1.0f, with[3], 0.03f);
}

TEST(MobileGSFrames, AutoFitOnRequestStillRefusesAnImpossibleMatch) {
    // A blank photo has nothing to match: no fit even when any possible fit would be taken.
    MobileGS g;
    std::vector<cv::Point3f> wall;
    for (int i = 0; i < 40; ++i) wall.emplace_back(-0.6f + 0.03f * i, (i % 8) * 0.1f - 0.35f, 2.0f);
    const float anchor[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    const float K[4] = {500.f, 500.f, 320.f, 240.f};
    g.restoreWallDoodleMetric(cv::Mat(40, 32, CV_8U, cv::Scalar(4)), wall, anchor, K);
    g.setArtworkDoodle(makeWall(320, 256), nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();
    const float fpFromDesign[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0,0,2,1};
    g.setDesignPlacement(fpFromDesign, 0.5f, 0.4f);
    g.setCaptureImage(cv::Mat(480, 640, CV_8UC3, cv::Scalar(150, 150, 150)), K);
    float out5[5];
    EXPECT_FALSE(g.autoFitDesign(out5, /*minimumEvidence=*/true));
}

TEST(MobileGSRelocScales, SuperPointPassesAreRelativeToWhatThePlainPassSaw) {
    // 640x480 is exactly at the network cap: plain pass sees 1.0, so 0.5x full frame and a 2x
    // magnified centred half-size window (which fits the cap after magnification).
    auto p = MobileGS::relocScalePasses(640, 480, true);
    ASSERT_EQ(2u, p.size());
    EXPECT_EQ(cv::Rect(0, 0, 640, 480), p[0].roi); EXPECT_DOUBLE_EQ(0.5, p[0].scale);
    EXPECT_EQ(cv::Rect(160, 120, 320, 240), p[1].roi); EXPECT_DOUBLE_EQ(2.0, p[1].scale);
    // 1280x960: the plain pass is downscaled to 0.5 inside SuperPoint, so the passes are 0.25 and
    // 1.0 (native pixels of the centre) -- not 0.5 and 2.0, which both collapse onto the plain one.
    p = MobileGS::relocScalePasses(1280, 960, true);
    EXPECT_DOUBLE_EQ(0.25, p[0].scale);
    EXPECT_EQ(cv::Rect(320, 240, 640, 480), p[1].roi); EXPECT_DOUBLE_EQ(1.0, p[1].scale);
    // Small frame: the whole 2x frame fits the cap, so no crop.
    p = MobileGS::relocScalePasses(320, 240, true);
    EXPECT_EQ(cv::Rect(0, 0, 320, 240), p[1].roi); EXPECT_DOUBLE_EQ(2.0, p[1].scale);
    // ORB has no input cap: unchanged full-frame 0.5x / 2x.
    p = MobileGS::relocScalePasses(640, 480, false);
    EXPECT_EQ(cv::Rect(0, 0, 640, 480), p[1].roi); EXPECT_DOUBLE_EQ(2.0, p[1].scale);
    // Every magnified pass fits the network's input after scaling.
    for (auto wh : {cv::Size(640, 480), cv::Size(480, 640), cv::Size(1920, 1080), cv::Size(300, 200)}) {
        for (const auto& s : MobileGS::relocScalePasses(wh.width, wh.height, true)) {
            EXPECT_LE(std::max(s.roi.width, s.roi.height) * s.scale, 640.0 + 1.0);
            EXPECT_TRUE((cv::Rect(0, 0, wh.width, wh.height) & s.roi) == s.roi);
        }
    }
}

TEST(KeypointGridExact, SupersetIsCutToTheDisc) {
    std::vector<cv::KeyPoint> kps = {
        cv::KeyPoint(100.f, 100.f, 1.f),          // at the query
        cv::KeyPoint(109.f, 100.f, 1.f),          // inside r = 10
        cv::KeyPoint(108.f, 108.f, 1.f),          // diagonal, ~11.3 px: same/neighbouring cell, outside
        cv::KeyPoint(119.f, 119.f, 1.f),          // swept corner cell, ~26.9 px
    };
    KeypointGrid grid;
    grid.build(kps, 10.f);
    std::vector<int> cand;
    grid.candidatesWithin(100.f, 100.f, 10.f, cand);
    ASSERT_EQ(4u, cand.size()) << "the grid's superset should include the corner cells";
    KeypointGrid::keepWithinRadius(kps, 100.f, 100.f, 10.f, cand);
    std::sort(cand.begin(), cand.end());
    EXPECT_EQ((std::vector<int>{0, 1}), cand);
    // Inclusive boundary, and invalid indices never read.
    std::vector<int> edge = {1, 7, -1};
    KeypointGrid::keepWithinRadius(kps, 100.f, 100.f, 9.f, edge);
    EXPECT_EQ((std::vector<int>{1}), edge);
}

// ---- The sensor turn -----------------------------------------------------------------------------

namespace {

// earth (East-North-Up) <- OpenCV camera looking north, level and upright: image right = east,
// image down = earth down, forward = north.
cv::Matx33d lookingNorth() { return cv::Matx33d(1, 0, 0, 0, 0, 1, 0, -1, 0); }

// capture-camera <- live-camera for a camera pitched up by [deg] (about its own x axis), then rolled
// by [rollDeg] about its optical axis.
cv::Matx33d pitchedUp(double deg, double rollDeg = 0.0) {
    const double t = deg * CV_PI / 180.0, r = rollDeg * CV_PI / 180.0;
    const cv::Matx33d pitch(1, 0, 0, 0, std::cos(t), -std::sin(t), 0, std::sin(t), std::cos(t));
    const cv::Matx33d roll(std::cos(r), -std::sin(r), 0, std::sin(r), std::cos(r), 0, 0, 0, 1);
    return pitch * roll;
}

cv::Point2d apply(const cv::Matx33d& H, double x, double y) {
    const cv::Vec3d p = H * cv::Vec3d(x, y, 1);
    return {p[0] / p[2], p[1] / p[2]};
}

} // namespace

TEST(MobileGSSensorTurn, TurnsALookUpWithRollSquareOnAndUpright) {
    // A north-facing camera pitched 35 deg up and rolled 20 deg, looking at a wall that faces south.
    const double K[4] = {500, 500, 320, 240};
    const cv::Matx33d capFromLive = pitchedUp(35.0, 20.0);
    const cv::Matx33d earthFromLive = lookingNorth() * capFromLive;
    cv::Matx33d H; double turn = 0, obliq = 0;
    ASSERT_TRUE(MobileGS::sensorTurnHomography(earthFromLive, cv::Vec3d(0, -1, 0), K, H, turn, obliq));
    EXPECT_NEAR(35.0, obliq, 1e-6);
    // A square on the wall, seen by the live camera, comes out square and upright.
    const cv::Matx33d Kc(K[0], 0, K[2], 0, K[1], K[3], 0, 0, 1);
    auto seen = [&](double ex, double up) { // a wall point 2 m north, ex east and up metres
        const cv::Vec3d earth(ex, 2.0, up);
        const cv::Vec3d cam = earthFromLive.t() * earth;
        const cv::Vec3d px = Kc * cam;
        return apply(H, px[0] / px[2], px[1] / px[2]);
    };
    const cv::Point2d tl = seen(-0.5, 1.9), tr = seen(0.5, 1.9), bl = seen(-0.5, 0.9), br = seen(0.5, 0.9);
    EXPECT_NEAR(tl.y, tr.y, 1e-6) << "top edge level";
    EXPECT_NEAR(bl.y, br.y, 1e-6) << "bottom edge level";
    EXPECT_NEAR(tl.x, bl.x, 1e-6) << "left edge vertical";
    EXPECT_NEAR(tr.x, br.x, 1e-6) << "right edge vertical";
    EXPECT_NEAR(tr.x - tl.x, bl.y - tl.y, 1e-6) << "square stays square";
    EXPECT_LT(tl.y, bl.y) << "up is up";
    // The live frame's centre lands on the turned frame's centre.
    const cv::Point2d c = apply(H, K[2], K[3]);
    EXPECT_NEAR(K[2], c.x, 1e-6);
    EXPECT_NEAR(K[3], c.y, 1e-6);
}

TEST(MobileGSSensorTurn, NothingToTurnOrNothingToSee) {
    const double K[4] = {500, 500, 320, 240};
    cv::Matx33d H; double turn = 0, obliq = 0;
    // Already square-on and upright.
    EXPECT_FALSE(MobileGS::sensorTurnHomography(lookingNorth(), cv::Vec3d(0, -1, 0), K, H, turn, obliq));
    // Looking away from the wall.
    EXPECT_FALSE(MobileGS::sensorTurnHomography(lookingNorth(), cv::Vec3d(0, 1, 0), K, H, turn, obliq));
    // Edge-on: 80 deg off the normal.
    EXPECT_FALSE(MobileGS::sensorTurnHomography(lookingNorth() * pitchedUp(80.0), cv::Vec3d(0, -1, 0), K, H, turn, obliq));
    // No normal.
    EXPECT_FALSE(MobileGS::sensorTurnHomography(lookingNorth() * pitchedUp(30.0), cv::Vec3d(0, 0, 0), K, H, turn, obliq));
}

TEST(MobileGSSensorTurn, LearnsTheWallNormalInTheEarthFromALock) {
    // Doodle points on the plane z = 1 m of the capture camera; the live camera IS the capture
    // camera (identity pose), looking north: the wall faces south, toward it.
    std::vector<cv::Point3f> pts;
    for (int i = 0; i < 40; ++i) pts.emplace_back((float)(i % 8) * 0.1f - 0.35f, (float)(i / 8) * 0.1f - 0.2f, 1.0f);
    cv::Vec3d n;
    ASSERT_TRUE(MobileGS::wallNormalFromLock(pts, cv::Matx33d::eye(), cv::Vec3d(0, 0, 0), lookingNorth(), n));
    EXPECT_NEAR(0.0, n[0], 1e-9);
    EXPECT_NEAR(-1.0, n[1], 1e-9);
    EXPECT_NEAR(0.0, n[2], 1e-9);
    // Pitched up 30 deg, the pose and the attitude turn together: the same wall, the same normal.
    const cv::Matx33d capFromLive = pitchedUp(30.0);
    ASSERT_TRUE(MobileGS::wallNormalFromLock(pts, capFromLive.t(), cv::Vec3d(0, 0, 0), lookingNorth() * capFromLive, n));
    EXPECT_NEAR(-1.0, n[1], 1e-9);
    // A line is not a wall.
    std::vector<cv::Point3f> line;
    for (int i = 0; i < 20; ++i) line.emplace_back((float)i * 0.1f, 0.f, 1.f);
    EXPECT_FALSE(MobileGS::wallNormalFromLock(line, cv::Matx33d::eye(), cv::Vec3d(0, 0, 0), lookingNorth(), n));
}

TEST(MobileGSSensorTurn, ALostLookUpRelocksThroughTheTurnAndTheLockTeachesTheNormal) {
    MobileGS g;
    g.initialize(0, 0);
    // A wide lens (about +-40 deg vertically), so a steep look up still keeps the wall in view.
    const cv::Mat full = makeWall(800, 600);
    const float Kf[4] = {350.f, 350.f, 400.f, 300.f};
    doodleFrontalWall(g, full, Kf);
    g.setLiveIntrinsics(Kf);
    g.setEvalSyncReloc(true, 1);
    g.setTrackingPoseValid(false); // lost: no pose to rectify against

    // The capture view itself: locks, and (with the attitude) teaches the wall's normal.
    const cv::Matx33d north = lookingNorth();
    float att[9];
    for (int i = 0; i < 9; ++i) att[i] = (float)north.val[i];
    g.setCameraAttitude(att);
    g.scheduleRelocCheck(full);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    float n[3];
    ASSERT_TRUE(g.getWallNormalEnu(n));
    EXPECT_NEAR(-1.f, n[1], 0.02f);
    EXPECT_EQ(-1, g.lastRelocTurnDeg()) << "square-on: nothing to turn";

    // Now look up 35 deg and roll 25 deg from the same spot: the frame is the capture turned.
    const cv::Matx33d capFromLive = pitchedUp(35.0, 25.0);
    const cv::Matx33d K(Kf[0], 0, Kf[2], 0, Kf[1], Kf[3], 0, 0, 1);
    const cv::Matx33d liveFromCapPx = K * capFromLive.t() * K.inv();
    cv::Mat live;
    cv::warpPerspective(full, live, cv::Mat(liveFromCapPx), full.size(), cv::INTER_LINEAR,
                        cv::BORDER_CONSTANT, cv::Scalar(150, 150, 150));
    const cv::Matx33d earthFromLive = north * capFromLive;
    for (int i = 0; i < 9; ++i) att[i] = (float)earthFromLive.val[i];
    g.setCameraAttitude(att);
    g.scheduleRelocCheck(live);
    EXPECT_GE(g.lastRelocTurnDeg(), 35);
    EXPECT_GT(g.lastRelocTurnCorr(), 0) << "the turned frame matched";
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    // camera_from_doodle: the live camera at the capture's centre, turned.
    float out[35];
    g.getRelocResult(out, false);
    EXPECT_NEAR(0.f, out[12], 0.03f);
    EXPECT_NEAR(0.f, out[13], 0.03f);
    EXPECT_NEAR(0.f, out[14], 0.03f);

    // Forgetting the attitude turns nothing.
    g.setCameraAttitude(nullptr);
    g.scheduleRelocCheck(live);
    EXPECT_EQ(-1, g.lastRelocTurnDeg());
    // A cleared doodle forgets the wall's normal.
    g.clearWallDoodle();
    EXPECT_FALSE(g.getWallNormalEnu(n));
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// The earth-frame record (earth<-doodle + camera centre) is what lets a cold start still have a
// compass guess: it must round-trip exactly, forget on null, and refuse anything that is not a rotation.
TEST(MobileGSEarthFrame, RoundTripsAndRefusesCorruptRecords) {
    MobileGS g;
    g.initialize(1280, 720);
    float out[12];
    EXPECT_FALSE(g.getEarthFrame(out)) << "nothing learned yet";
    // A quarter turn about Z, camera centre (0.1, -0.2, 1.5).
    const float good[12] = {0, -1, 0, 1, 0, 0, 0, 0, 1, 0.1f, -0.2f, 1.5f};
    g.setEarthFrame(good);
    ASSERT_TRUE(g.getEarthFrame(out));
    for (int i = 0; i < 12; ++i) EXPECT_FLOAT_EQ(good[i], out[i]) << i;
    // A reflection (det -1) is not a rotation: refused, and the old record is forgotten, not kept.
    const float mirror[12] = {-1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0};
    g.setEarthFrame(mirror);
    EXPECT_FALSE(g.getEarthFrame(out));
    // Non-finite and scaled matrices are refused too.
    g.setEarthFrame(good);
    float nan12[12]; memcpy(nan12, good, sizeof(good)); nan12[4] = NAN;
    g.setEarthFrame(nan12);
    EXPECT_FALSE(g.getEarthFrame(out));
    float scaled[12]; memcpy(scaled, good, sizeof(good)); for (int i = 0; i < 9; ++i) scaled[i] *= 2.f;
    g.setEarthFrame(scaled);
    EXPECT_FALSE(g.getEarthFrame(out));
    // Null forgets a good one.
    g.setEarthFrame(good);
    g.setEarthFrame(nullptr);
    EXPECT_FALSE(g.getEarthFrame(out));
    // A cleared doodle forgets it: it belonged to that wall.
    g.setEarthFrame(good);
    g.clearWallDoodle();
    EXPECT_FALSE(g.getEarthFrame(out));
    g.destroy();
}

// Map growth beyond the lock: a standing pose may place a frame's other features on the wall only when
// the known marks in view agree with it.
TEST(MobileGSMapGrowth, APoseIsTrustedOnlyWhenKnownMarksInViewAgreeWithIt) {
    const double K[4] = {800, 800, 640, 360};
    // Camera 1 m in front of the wall: camFromFp = translation (0,0,1), column-major.
    float P[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,1,1};
    std::vector<cv::Point3f> obj;
    std::vector<cv::Point2f> img;
    for (int i = 0; i < 10; ++i) {
        const cv::Point3f X(-0.3f + 0.06f * i, 0.05f * (i % 4) - 0.1f, 0.f);
        obj.push_back(X);
        img.emplace_back((float)(K[0] * X.x / 1.0 + K[2]), (float)(K[1] * X.y / 1.0 + K[3]));
    }
    EXPECT_TRUE(MobileGS::poseAgreesWithCorrespondences(P, K, obj, img, 4.0, 6, 0.6));
    // A pose that is off by 3 cm (about 24 px here): the marks do not vouch for it.
    float off[16]; memcpy(off, P, sizeof(P)); off[12] = 0.03f;
    EXPECT_FALSE(MobileGS::poseAgreesWithCorrespondences(off, K, obj, img, 4.0, 6, 0.6));
    // Too few known marks in view: nothing vouches for it, however well they fit.
    std::vector<cv::Point3f> fewObj(obj.begin(), obj.begin() + 4);
    std::vector<cv::Point2f> fewImg(img.begin(), img.begin() + 4);
    EXPECT_FALSE(MobileGS::poseAgreesWithCorrespondences(P, K, fewObj, fewImg, 4.0, 6, 0.6));
    // Mostly wrong correspondences (clutter): agreement is a fraction, not a count.
    std::vector<cv::Point2f> noisy = img;
    for (int i = 0; i < 7; ++i) noisy[i].x += 60.f;
    EXPECT_FALSE(MobileGS::poseAgreesWithCorrespondences(P, K, obj, noisy, 4.0, 3, 0.6));
    // Empty or mismatched input never agrees.
    EXPECT_FALSE(MobileGS::poseAgreesWithCorrespondences(P, K, {}, {}, 4.0, 1, 0.1));
    EXPECT_FALSE(MobileGS::poseAgreesWithCorrespondences(nullptr, K, obj, img, 4.0, 1, 0.1));
}

// Map growth end to end: a frame whose marks are in view grows the map into the frame's other
// features; a frame with nothing known in view teaches it nothing (no marks vouch, so nothing is
// placed). The pose-agreement path itself -- a standing pose, too few marks to lock -- is pinned by
// the predicate test above: a synthetic wall cannot make marks that match yet fail to lock.
TEST(MobileGSMapGrowth, AFrameGrowsTheMapOnlyWhereKnownMarksAreInView) {
    const cv::Mat full = makeWall(800, 600);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    for (int side : {100, 60}) {
        const bool marksInView = side >= 100;
        const cv::Rect patch(330, 250, side, side);
        MobileGS g;
        g.initialize(0, 0);
        doodleFrontalWall(g, full, K);
        g.setMapRelocEnabled(true);
        g.setMapBuildEnabled(true);
        g.setLiveIntrinsics(K);
        g.setEvalSyncReloc(true, 1);
        g.setTrackingPoseValid(true);
        g.scheduleRelocCheck(full);                            // a clean lock: the standing pose
        ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
        const int before = g.getMapPointCount();
        cv::Mat live(full.size(), full.type(), cv::Scalar(150, 150, 150));
        full(patch).copyTo(live(patch));                       // some marks, the rest blank
        g.scheduleRelocCheck(live);
        if (marksInView) {
            EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
            EXPECT_GT(g.getMapPointCount(), before) << "marks in view must extend the map";
        } else {
            EXPECT_NE(MobileGS::kRelocOk, g.lastRelocReject());
            EXPECT_EQ(before, g.getMapPointCount()) << "nothing known in view must not extend the map";
            EXPECT_EQ(0, g.mapGrowthsFromPose());
        }
        g.setEvalSyncReloc(false, 1);
        g.destroy();
    }
}

// C10: the per-feature confirmation counts ride with the paint grid, applied to the same design on
// reload (artwork rows at once, each filter's rows once built) and dropped for another design.
TEST(MobileGSTeleological, ConfirmationCountsSurviveAReload) {
    const cv::Mat design = makeWall(320, 256);
    MobileGS g;
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();
    const size_t nArt = MobileGSTestPeer::corroborated(g).size();
    ASSERT_GT(nArt, 4u);
    int f = -1;
    for (int i = 0; i < designfilters::kCount && f < 0; ++i)
        if (MobileGSTestPeer::targetSetRows(g, i) > 2) f = i;
    ASSERT_GE(f, 0);
    std::vector<uint8_t> art(nArt, 0), prom(nArt, 0);
    art[0] = 3; art[2] = 1; prom[0] = 1;
    MobileGSTestPeer::setCorroboratedOnly(g, art, prom);
    std::vector<uint8_t> set(MobileGSTestPeer::targetCorrob(g, f).size(), 0);
    set[1] = 2;
    MobileGSTestPeer::setTargetCorrob(g, f, set);
    const std::vector<uint8_t> blob = g.exportPaintGrid();

    MobileGS h;                                     // restore before the design registers
    h.restorePaintGrid(blob);
    h.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    h.awaitFilterTargets();
    EXPECT_EQ(art, MobileGSTestPeer::corroborated(h));
    EXPECT_EQ(prom, MobileGSTestPeer::promoted(h));
    EXPECT_EQ(set, MobileGSTestPeer::targetCorrob(h, f));

    MobileGS k;                                     // another design: nothing carries over
    k.restorePaintGrid(blob);
    k.setArtworkDoodle(makeWall(320, 256, 0x77), nullptr, 0, 0, 0, nullptr, nullptr);
    k.awaitFilterTargets();
    for (uint8_t c : MobileGSTestPeer::corroborated(k)) EXPECT_EQ(0, c);
    g.destroy(); h.destroy(); k.destroy();
}

// ---- Surface outline mask ------------------------------------------------------------------------

namespace {
// The persistent map's points, read back through the production export (header: n, rows, cols, type).
std::vector<cv::Point3f> mapPointsOf(const MobileGS& g) {
    const std::vector<uint8_t> blob = g.exportWallFeatureMap();
    std::vector<cv::Point3f> pts;
    if (blob.size() < 16) return pts;
    int32_t n = 0;
    std::memcpy(&n, blob.data(), sizeof n);
    pts.resize((size_t)n);
    std::memcpy(pts.data(), blob.data() + 16, (size_t)n * sizeof(cv::Point3f));
    return pts;
}

// A map of three known points on the Z = 1 wall plane: inside the outline, outside it, and one
// 1 m in front of the plane (the surroundings).
void loadThreePointMap(MobileGS& g, const std::vector<cv::Point3f>& pts) {
    cv::Mat d(static_cast<int>(pts.size()), 32, CV_8U);
    cv::randu(d, 0, 255);
    g.restoreWallFeatureMap(d, pts, std::vector<float>(pts.size(), 0.5f), std::vector<int>(pts.size(), 3),
                            nullptr, nullptr);
}

// The left half of the Z = 1 wall, as 3D vertices in the doodle frame (x in [-0.7, 0], y in [-0.6, 0.6]).
const float kLeftHalf[12] = {-0.7f, -0.6f, 1.f,  0.f, -0.6f, 1.f,  0.f, 0.6f, 1.f,  -0.7f, 0.6f, 1.f};
} // namespace

TEST(MobileGSOutline, RefusesShapesItCannotUse) {
    MobileGS g;
    const float two[6] = {0, 0, 1, 1, 0, 1};
    const float line[9] = {0, 0, 1, 1, 0, 1, 2, 0, 1};
    float bad[9] = {0, 0, 1, 1, 0, 1, 0, 1, 1};
    bad[4] = std::nanf("");
    EXPECT_FALSE(g.setSurfaceOutline(two, 2));
    EXPECT_FALSE(g.setSurfaceOutline(line, 3)) << "collinear = zero area";
    EXPECT_FALSE(g.setSurfaceOutline(bad, 3));
    EXPECT_FALSE(g.setSurfaceOutline(nullptr, 3));
    EXPECT_FALSE(g.hasSurfaceOutline());
    EXPECT_TRUE(g.setSurfaceOutline(kLeftHalf, 4));
    EXPECT_TRUE(g.hasSurfaceOutline());
    EXPECT_FALSE(g.setSurfaceOutline(two, 2)) << "a refused shape leaves the standing one";
    EXPECT_TRUE(g.hasSurfaceOutline());
    EXPECT_TRUE(g.setSurfaceOutline(nullptr, 0));
    EXPECT_FALSE(g.hasSurfaceOutline());
}

TEST(MobileGSOutline, SettingItDropsMapPointsOnTheWallOutsideItAndKeepsTheRest) {
    MobileGS g;
    const std::vector<cv::Point3f> pts = {
        {-0.3f, 0.1f, 1.0f},    // on the wall, inside
        {0.4f, 0.1f, 1.0f},     // on the wall, outside
        {0.4f, 0.1f, 2.0f},     // 1 m off the wall: the surroundings
        {0.03f, 0.1f, 1.0f},    // just past the edge, inside the 5 cm margin
        {-0.3f, 0.1f, 1.1f},    // 10 cm off the wall plane, inside the slack, inside the shape
    };
    loadThreePointMap(g, pts);
    ASSERT_EQ(5, g.getMapPointCount());
    const uint64_t rev = g.getWallFeatureMapRevision();
    ASSERT_TRUE(g.setSurfaceOutline(kLeftHalf, 4));
    const auto kept = mapPointsOf(g);
    ASSERT_EQ(4u, kept.size()) << "only the on-wall point outside the shape goes";
    for (const auto& p : kept) EXPECT_FALSE(p.x == 0.4f && p.z == 1.0f);
    EXPECT_GT(g.getWallFeatureMapRevision(), rev) << "a changed map must be saved";
    // No outline = today's behaviour: nothing is removed.
    MobileGS h;
    loadThreePointMap(h, pts);
    EXPECT_EQ(5, h.getMapPointCount());
}

TEST(MobileGSOutline, ClearingKeepsWhatWasKeptAndStopsMasking) {
    MobileGS g;
    loadThreePointMap(g, {{-0.3f, 0.1f, 1.0f}, {0.4f, 0.1f, 1.0f}});
    ASSERT_TRUE(g.setSurfaceOutline(kLeftHalf, 4));
    ASSERT_EQ(1, g.getMapPointCount());
    ASSERT_TRUE(g.setSurfaceOutline(nullptr, 0));
    EXPECT_EQ(1, g.getMapPointCount()) << "clearing does not resurrect pruned points";
}

TEST(MobileGSOutline, MapGrowthStaysInsideTheOutline) {
    const cv::Mat full = makeWall(800, 600);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    auto grow = [&](bool withOutline) {
        MobileGS g;
        g.initialize(0, 0);
        doodleFrontalWall(g, full, K);
        if (withOutline) EXPECT_TRUE(g.setSurfaceOutline(kLeftHalf, 4));
        g.setMapRelocEnabled(true);
        g.setMapBuildEnabled(true);
        g.setLiveIntrinsics(K);
        g.setEvalSyncReloc(true, 1);
        g.setTrackingPoseValid(true);
        g.scheduleRelocCheck(full);
        g.scheduleRelocCheck(full);
        auto pts = mapPointsOf(g);
        g.setEvalSyncReloc(false, 1);
        g.destroy();
        return pts;
    };
    const auto open = grow(false);
    const auto masked = grow(true);
    int openRight = 0;
    for (const auto& p : open) if (std::fabs(p.z - 1.f) < 0.15f && p.x > 0.05f) ++openRight;
    ASSERT_GT(openRight, 0) << "the unmasked map must reach the right half, or this test proves nothing";
    ASSERT_GT(masked.size(), 0u) << "the masked map must still grow inside the shape";
    for (const auto& p : masked)
        if (std::fabs(p.z - 1.f) < 0.15f) EXPECT_LE(p.x, 0.05f + 1e-3f) << "an on-wall point outside the outline was kept";
}

// --- Position from the outline's corners (pocket reloc, step 8a) -------------------------------------

namespace {
struct OutlineFixScene {
    double K[4] = {700.0, 700.0, 400.0, 300.0};
    cv::Vec3d trueCentre{0.10, -0.05, -1.5};             // camera looks down +z, R = I
    std::vector<cv::Point3f> corners{{-0.5f, -0.35f, 0.f}, {0.5f, -0.35f, 0.f}, {0.5f, 0.35f, 0.f}, {-0.5f, 0.35f, 0.f}};
    cv::Mat gray;
    OutlineFixScene() {
        gray = cv::Mat(600, 800, CV_8UC1, cv::Scalar(40));
        std::vector<cv::Point> poly;
        for (const auto& c : corners) poly.push_back(project(c));
        cv::fillConvexPoly(gray, poly, cv::Scalar(220));
    }
    cv::Point project(const cv::Point3f& c) const {
        const double x = c.x - trueCentre[0], y = c.y - trueCentre[1], z = c.z - trueCentre[2];
        return cv::Point((int)std::lround(K[0] * x / z + K[2]), (int)std::lround(K[1] * y / z + K[3]));
    }
};
void setPriorCentre(float* camFromFp, const cv::Vec3d& c) {
    for (int i = 0; i < 16; ++i) camFromFp[i] = (i % 5 == 0) ? 1.f : 0.f;   // R = I
    camFromFp[12] = (float)-c[0]; camFromFp[13] = (float)-c[1]; camFromFp[14] = (float)-c[2];
}
}  // namespace

TEST(MobileGSOutlineFix, RaysIntersectAtTheCamera) {
    const cv::Vec3d C(0.2, -0.1, -2.0);
    std::vector<cv::Vec3d> pts{{-0.5, -0.3, 0}, {0.6, -0.3, 0}, {0.6, 0.4, 0}};
    std::vector<cv::Vec3d> dirs;
    for (auto& p : pts) { cv::Vec3d d = p - C; dirs.push_back(d / std::sqrt(d.dot(d))); }
    cv::Vec3d got; double rms = -1;
    ASSERT_TRUE(MobileGS::positionFromRays(pts, dirs, got, rms));
    EXPECT_NEAR(got[0], C[0], 1e-9); EXPECT_NEAR(got[1], C[1], 1e-9); EXPECT_NEAR(got[2], C[2], 1e-9);
    EXPECT_LT(rms, 1e-9);
}

TEST(MobileGSOutlineFix, ParallelRaysAndPointsBehindTheCameraAreRefused) {
    std::vector<cv::Vec3d> pts{{0, 0, 0}, {1, 0, 0}};
    std::vector<cv::Vec3d> par{{0, 0, 1}, {0, 0, 1}};
    cv::Vec3d c; double rms;
    EXPECT_FALSE(MobileGS::positionFromRays(pts, par, c, rms)) << "parallel rays leave the position along them free";
    std::vector<cv::Vec3d> one{{0, 0, 1}};
    EXPECT_FALSE(MobileGS::positionFromRays({pts[0]}, one, c, rms)) << "one ray is a line, not a point";
    // Both rays agree on a camera that is BEHIND the points (they point away from it).
    std::vector<cv::Vec3d> away{{0, 0, -1}, {-0.6, 0, -0.8}};
    EXPECT_FALSE(MobileGS::positionFromRays({cv::Vec3d(0, 0, 0), cv::Vec3d(0, 0, 0)}, away, c, rms));
}

TEST(MobileGSOutlineFix, SnapFindsTheNearbyCornerAndNothingOnAFlatWall) {
    OutlineFixScene s;
    const cv::Point corner = s.project(s.corners[0]);
    cv::Point2f got;
    ASSERT_TRUE(MobileGS::snapToCorner(s.gray, cv::Point2f(corner.x + 25.f, corner.y - 20.f), 80.f, got));
    EXPECT_NEAR(got.x, corner.x, 2.0f); EXPECT_NEAR(got.y, corner.y, 2.0f);
    cv::Mat flat(600, 800, CV_8UC1, cv::Scalar(90));
    EXPECT_FALSE(MobileGS::snapToCorner(flat, cv::Point2f(400.f, 300.f), 80.f, got));
}

TEST(MobileGSOutlineFix, FourCornersCorrectASensorPriorsPosition) {
    OutlineFixScene s;
    float pose[16];
    setPriorCentre(pose, cv::Vec3d(0.22, 0.04, -1.40));       // right attitude, wrong place (~0.16 m off)
    int used = 0; double rms = -1;
    ASSERT_TRUE(MobileGS::refinePriorFromOutline(s.gray, s.K, s.corners, pose, used, rms));
    EXPECT_EQ(used, 4);
    EXPECT_NEAR(-pose[12], s.trueCentre[0], 0.03);
    EXPECT_NEAR(-pose[13], s.trueCentre[1], 0.03);
    EXPECT_NEAR(-pose[14], s.trueCentre[2], 0.05);
    EXPECT_FLOAT_EQ(pose[0], 1.f);                              // rotation untouched
}

TEST(MobileGSOutlineFix, ABlankViewLeavesThePriorExactlyAsItWas) {
    OutlineFixScene s;
    cv::Mat flat(600, 800, CV_8UC1, cv::Scalar(90));
    float pose[16], before[16];
    setPriorCentre(pose, cv::Vec3d(0.22, 0.04, -1.40));
    std::memcpy(before, pose, sizeof(pose));
    int used = 0; double rms = 0;
    EXPECT_FALSE(MobileGS::refinePriorFromOutline(flat, s.K, s.corners, pose, used, rms));
    EXPECT_EQ(0, std::memcmp(pose, before, sizeof(pose)));
}

// --- The outline as a constraint on the solve, and the scale it seeds (step 8b, 8c) ------------------

TEST(MobileGSWall, FrontIsTheSideTheDoodleWasCapturedFrom) {
    // The wall at z = 1.5 in the capture camera's frame (the origin), marks on it.
    std::vector<cv::Point3f> corners{{-1.f, -1.f, 1.5f}, {1.f, -1.f, 1.5f}, {1.f, 1.f, 1.5f}, {-1.f, 1.f, 1.5f}};
    std::vector<cv::Point3f> marks{{0.f, 0.f, 1.5f}, {0.2f, 0.1f, 1.52f}, {-0.3f, 0.2f, 1.49f}};
    cv::Vec3d o, front;
    ASSERT_TRUE(MobileGS::wallFrontNormal(marks, corners, o, front));
    EXPECT_NEAR(front[2], -1.0, 1e-9);
    std::vector<cv::Point3f> reversed(corners.rbegin(), corners.rend());
    ASSERT_TRUE(MobileGS::wallFrontNormal(marks, reversed, o, front));
    EXPECT_NEAR(front[2], -1.0, 1e-9) << "the winding of the taps does not matter";
}

TEST(MobileGSWall, NoConstraintWhenTheOutlineDoesNotMatchTheDoodle) {
    std::vector<cv::Point3f> corners{{-1.f, -1.f, 1.5f}, {1.f, -1.f, 1.5f}, {1.f, 1.f, 1.5f}, {-1.f, 1.f, 1.5f}};
    cv::Vec3d o, front;
    EXPECT_FALSE(MobileGS::wallFrontNormal({{0.f, 0.f, 3.0f}}, corners, o, front)) << "marks on another plane";
    std::vector<cv::Point3f> page{{-1.f, -1.f, 0.f}, {1.f, -1.f, 0.f}, {1.f, 1.f, 0.f}, {-1.f, 1.f, 0.f}};
    EXPECT_FALSE(MobileGS::wallFrontNormal({{0.f, 0.f, 0.f}}, page, o, front)) << "no side to call the front";
    EXPECT_FALSE(MobileGS::wallFrontNormal({}, corners, o, front));
    EXPECT_FALSE(MobileGS::wallFrontNormal({{0.f, 0.f, 1.5f}}, {}, o, front));
}

TEST(MobileGSWall, RefusesOnlyPosesBehindTheWallOrSeeingItAsASliver) {
    const double K[4] = {700.0, 700.0, 400.0, 300.0};
    std::vector<cv::Point3f> corners{{-1.f, -1.f, 1.5f}, {1.f, -1.f, 1.5f}, {1.f, 1.f, 1.5f}, {-1.f, 1.f, 1.5f}};
    const cv::Vec3d o(0, 0, 1.5), front(0, 0, -1);
    const cv::Matx33d I = cv::Matx33d::eye();
    EXPECT_EQ(MobileGS::kWallOk, MobileGS::wallPoseVerdict(I, cv::Vec3d(0, 0, 0), corners, o, front, K));
    // Close up, most of the wall outside the frame.
    EXPECT_EQ(MobileGS::kWallOk, MobileGS::wallPoseVerdict(I, cv::Vec3d(0, 0, -1.3), corners, o, front, K));
    // Camera centre at z = 3: behind a wall at 1.5.
    EXPECT_EQ(MobileGS::kWallBehind, MobileGS::wallPoseVerdict(I, cv::Vec3d(0, 0, -3.0), corners, o, front, K));
    // 500 m away: the 2 m wall is under 3 px across.
    EXPECT_EQ(MobileGS::kWallSliver, MobileGS::wallPoseVerdict(I, cv::Vec3d(0, 0, 500.0), corners, o, front, K));
}

TEST(MobileGSWall, ScaleSeedAddsAPassOnlyWhereTheOthersDoNotReach) {
    MobileGS::RelocScalePass p{cv::Rect(), 1.0};
    const cv::Point2f mid(320.f, 240.f);
    EXPECT_FALSE(MobileGS::seededScalePass(0.0, mid, 640, 480, false, p));
    EXPECT_FALSE(MobileGS::seededScalePass(1.1, mid, 640, 480, false, p)) << "the plain pass covers it";
    EXPECT_FALSE(MobileGS::seededScalePass(2.1, mid, 640, 480, false, p)) << "the 2x pass covers it";
    ASSERT_TRUE(MobileGS::seededScalePass(3.0, mid, 640, 480, false, p));
    EXPECT_DOUBLE_EQ(p.scale, 3.0);
    EXPECT_LE(p.roi.width * p.scale, 2.0 * 640 + 3.0);
    EXPECT_TRUE((p.roi & cv::Rect(0, 0, 640, 480)) == p.roi);
    ASSERT_TRUE(MobileGS::seededScalePass(3.0, cv::Point2f(5000.f, -40.f), 640, 480, false, p));
    EXPECT_TRUE((p.roi & cv::Rect(0, 0, 640, 480)) == p.roi) << "a centre off the frame is clamped";
}
