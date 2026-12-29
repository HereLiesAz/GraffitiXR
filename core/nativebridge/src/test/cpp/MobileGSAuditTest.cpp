// Regressions for audited MobileGS defects, plus the CV_32F (SuperPoint-shaped) descriptor paths.
// Driven through the real reloc pass in EVAL SYNC mode, like MobileGSRelocTest.cpp.
#include <gtest/gtest.h>
#include <opencv2/opencv.hpp>
#include <cstring>
#include "MobileGS.h"
#include "MobileGSTestPeer.h"

namespace {

const float kK[4] = {700.f, 700.f, 400.f, 300.f};
const float kIdentity[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};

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

// A pale design: mostly near-white, so its grid has paper cells and judges tone against them.
cv::Mat paleDesign(uint64_t seed) {
    cv::RNG rng(seed);
    cv::Mat img(600, 800, CV_8UC3, cv::Scalar(235, 235, 235));
    for (int i = 0; i < 60; ++i)
        cv::rectangle(img, cv::Rect(rng.uniform(0, 700), rng.uniform(0, 500), rng.uniform(30, 100), rng.uniform(30, 100)),
                      cv::Scalar(rng.uniform(0, 90), rng.uniform(0, 90), rng.uniform(0, 90)), cv::FILLED);
    return img;
}

void doodleFrontalWall(MobileGS& g, const cv::Mat& img) {
    const int dw = img.cols / 4, dh = img.rows / 4;
    std::vector<uint16_t> depth((size_t)dw * dh, 1000);
    g.generateDoodle(img, cv::Mat(), reinterpret_cast<const uint8_t*>(depth.data()),
                     dw, dh, dw * (int)sizeof(uint16_t), kK, kIdentity);
    ASSERT_GE(g.getWallKeypointCount(), 50) << "synthetic wall too featureless for the test";
}

void placeDesign(MobileGS& g, int w, int h) {
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0,
                             (w * 0.5f - kK[2]) / kK[0], (h * 0.5f - kK[3]) / kK[1], 1.0f, 1};
    g.setDesignPlacement(place, (float)w / (2.0f * kK[0]), (float)h / (2.0f * kK[1]));
}

void registerDesign(MobileGS& g, const cv::Mat& design) {
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();
}

void startSync(MobileGS& g) {
    g.setLiveIntrinsics(kK);
    g.setEvalSyncReloc(true, 1);
}

void stop(MobileGS& g) {
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

const std::vector<cv::Point3f> kFourPoints = {{0,0,1}, {0.1f,0,1}, {0,0.1f,1}, {0.1f,0.1f,1}};

std::vector<cv::Point3f> pageOfPoints(int n) {
    std::vector<cv::Point3f> pts;
    for (int i = 0; i < n; ++i) pts.emplace_back(0.01f * (i % 5), 0.01f * (i / 5), 1.f);
    return pts;
}

// ORB's places with its 256 bits spread into a unit-length float vector: the shape, type and matcher
// of SuperPoint descriptors, without the model.
struct FloatFeatures : cv::Feature2D {
    cv::Ptr<cv::ORB> orb = cv::ORB::create(1500);
    void detectAndCompute(cv::InputArray image, cv::InputArray mask, std::vector<cv::KeyPoint>& kps,
                          cv::OutputArray descriptors, bool) override {
        cv::Mat bits;
        orb->detectAndCompute(image, mask, kps, bits);
        cv::Mat out(bits.rows, 256, CV_32F);
        for (int r = 0; r < bits.rows; ++r)
            for (int b = 0; b < 256; ++b)
                out.at<float>(r, b) = (bits.at<uchar>(r, b / 8) >> (b % 8)) & 1 ? 0.0625f : -0.0625f;
        out.copyTo(descriptors);
    }
};

// A CV_32F doodle of [wall] as a frontal plane at Z = 1.
void floatDoodle(MobileGS& g, const cv::Mat& wall) {
    MobileGSTestPeer::setFeatureDetector(g, cv::makePtr<FloatFeatures>());
    cv::Mat gray, descs;
    cv::cvtColor(wall, gray, cv::COLOR_RGB2GRAY);
    std::vector<cv::KeyPoint> kps;
    FloatFeatures().detectAndCompute(gray, cv::noArray(), kps, descs, false);
    std::vector<cv::Point3f> pts;
    for (const auto& k : kps) pts.emplace_back((k.pt.x - kK[2]) / kK[0], (k.pt.y - kK[3]) / kK[1], 1.f);
    g.restoreWallDoodleMetric(descs, pts, kIdentity, kK, kIdentity);
}

} // namespace

// ---- Area progress grid ----------------------------------------------------------------------------

// Re-registering a design used to carry only some of the bare-wall arrays, and the next locked frame
// read the missing ones through a null pointer.
TEST(MobileGSAudit, ADesignReRegisteredAfterALockKeepsRunning) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    doodleFrontalWall(g, wall);
    const cv::Mat design = paleDesign(1);
    registerDesign(g, design);
    placeDesign(g, design.cols, design.rows);
    startSync(g);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    registerDesign(g, design);
    g.scheduleRelocCheck(wall);
    EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    stop(g);
}

TEST(MobileGSAudit, OnlyTheSameDesignInheritsPaintedCells) {
    MobileGS g;
    const cv::Mat a = paleDesign(1);
    registerDesign(g, a);
    MobileGSTestPeer::paintAll(g);
    const int painted = MobileGSTestPeer::paintedCells(g);
    ASSERT_GT(painted, 0);
    cv::Mat toned;
    a.convertTo(toned, -1, 0.85, 10);
    registerDesign(g, toned);
    EXPECT_EQ(painted, MobileGSTestPeer::paintedCells(g)) << "a tone edit is the same design";
    registerDesign(g, paleDesign(2));
    EXPECT_EQ(0, MobileGSTestPeer::paintedCells(g)) << "another design took over the painted cells";
}

TEST(MobileGSAudit, ARestoredPaintStateIsUsedOnce) {
    MobileGS saved;
    const cv::Mat a = paleDesign(1);
    registerDesign(saved, a);
    MobileGSTestPeer::paintAll(saved);
    const std::vector<uint8_t> blob = saved.exportPaintGrid();

    MobileGS g;
    g.restorePaintGrid(blob);
    registerDesign(g, a);
    ASSERT_GT(MobileGSTestPeer::paintedCells(g), 0);
    registerDesign(g, paleDesign(2));
    EXPECT_EQ(0, MobileGSTestPeer::paintedCells(g)) << "the saved state was handed to a second design";
}

// ---- Malformed descriptors -------------------------------------------------------------------------

TEST(MobileGSAudit, APeerDoodleOfAnotherWidthIsRejected) {
    MobileGS host;
    host.restoreWallDoodle(cv::Mat(3, 64, CV_8U, cv::Scalar(3)), {{0,0,1}, {1,0,1}, {0,1,1}});
    const std::vector<uint8_t> wire = host.exportDoodle();
    ASSERT_FALSE(wire.empty());
    MobileGS guest;
    guest.restoreWallDoodle(cv::Mat(4, 32, CV_8U, cv::Scalar(7)), kFourPoints);
    guest.alignToDoodle(wire.data(), wire.size());
    EXPECT_EQ(4, guest.getWallKeypointCount()) << "an unmatchable peer doodle replaced the local one";
}

TEST(MobileGSAudit, ADoodleOrMapOfAnotherWidthDoesNotThrow) {
    const cv::Mat wall = makeWall(800, 600);
    MobileGS g;
    g.initialize(0, 0);
    g.restoreWallDoodleMetric(cv::Mat(20, 64, CV_8U, cv::Scalar(3)), pageOfPoints(20), kIdentity, kK);
    startSync(g);
    EXPECT_NO_THROW(g.scheduleRelocCheck(wall));
    EXPECT_NE(MobileGS::kRelocOk, g.lastRelocReject());

    doodleFrontalWall(g, wall);
    g.setMapRelocEnabled(true);
    g.setMapBuildEnabled(true);
    MobileGSTestPeer::setMap(g, pageOfPoints(20), cv::Mat(20, 64, CV_8U, cv::Scalar(3)),
                             std::vector<float>(20, 0.9f), std::vector<int>(20, 5));
    EXPECT_NO_THROW(g.scheduleRelocCheck(wall));
    EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    stop(g);
}

TEST(MobileGSAudit, OnlyWellFormedDoodlesAreRestorable) {
    EXPECT_TRUE(MobileGS::isRestorableDoodle(4, 32, CV_8U, 12, false));
    EXPECT_TRUE(MobileGS::isRestorableDoodle(4, 256, CV_32F, 12, false));
    EXPECT_TRUE(MobileGS::isRestorableDoodle(4, 32, CV_8U, 0, true)) << "a descriptors-only save";
    EXPECT_FALSE(MobileGS::isRestorableDoodle(4, 32, CV_8U, 0, false));
    EXPECT_FALSE(MobileGS::isRestorableDoodle(4, 32, CV_8U, 9, true));
    EXPECT_FALSE(MobileGS::isRestorableDoodle(4, 64, CV_8U, 12, true));
    EXPECT_FALSE(MobileGS::isRestorableDoodle(4, 128, CV_32F, 12, true));
    EXPECT_FALSE(MobileGS::isRestorableDoodle(0, 32, CV_8U, 0, true));
}

// ---- Stale state -----------------------------------------------------------------------------------

TEST(MobileGSAudit, ASolveDroppedForAReplacedDoodleGrowsNothing) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    doodleFrontalWall(g, wall);
    startSync(g);
    g.setTrackingPoseValid(true);
    g.scheduleRelocCheck(wall);                       // the standing pose
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    ASSERT_EQ(0, g.getMapPointCount());
    g.setMapBuildEnabled(true);
    MobileGSTestPeer::setBeforeRelocPublishHook(g, [&g] {
        g.restoreWallDoodleMetric(cv::Mat(20, 32, CV_8U, cv::Scalar(5)), pageOfPoints(20), kIdentity, kK);
    });
    g.scheduleRelocCheck(wall);
    MobileGSTestPeer::setBeforeRelocPublishHook(g, nullptr);
    EXPECT_EQ(0, g.getMapPointCount()) << "the old wall's features went into the new wall's map";
    stop(g);
}

TEST(MobileGSAudit, AnInvalidatedLockIsNotFresh) {
    MobileGS g;
    g.restoreWallDoodleMetric(cv::Mat(4, 32, CV_8U, cv::Scalar(7)), kFourPoints, kIdentity, kK, kIdentity);
    MobileGSTestPeer::setFreshLock(g, kIdentity, kIdentity);
    g.restoreWallDoodleMetric(cv::Mat(4, 32, CV_8U, cv::Scalar(8)), kFourPoints, kIdentity, kK, kIdentity);
    g.restorePaintMarks(cv::Mat(1, 32, CV_8U, cv::Scalar(3)), {{0, 0, 2}});
    g.carryDoodleFrameState(kIdentity);
    EXPECT_EQ(0, g.getPaintMarkCount()) << "marks were carried through a lock of the replaced doodle";
}

TEST(MobileGSAudit, ClearingTheDoodleForgetsFeatureProgress) {
    MobileGS g;
    MobileGSTestPeer::setFeatureProgress(g, 0.7f);
    g.clearWallDoodle();
    EXPECT_FLOAT_EQ(-1.0f, g.getFeatureProgress());
}

// A mark that is out of frame has not been "stopped being seen": it must still be there on return.
TEST(MobileGSAudit, MarksOutOfViewAreNotTakenForPaintedOver) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    doodleFrontalWall(g, wall);
    MobileGSTestPeer::setWallRegions(g, std::vector<uint8_t>((size_t)g.getWallKeypointCount(), 0));
    registerDesign(g, wall);
    placeDesign(g, wall.cols, wall.rows);
    startSync(g);
    MobileGSTestPeer::paintAll(g);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    const int whole = g.lastRelocMatches();

    cv::Mat half;                                     // the camera moved: only the right half is in view
    const cv::Mat shift = (cv::Mat_<double>(2, 3) << 1, 0, -400, 0, 1, 0);
    cv::warpAffine(wall, half, shift, wall.size(), cv::INTER_NEAREST, cv::BORDER_CONSTANT, cv::Scalar(150, 150, 150));
    for (long i = 0; i < 25; ++i) {
        MobileGSTestPeer::paintAll(g);
        g.scheduleRelocCheck(half);
        ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject()) << "pass " << i;
    }
    MobileGSTestPeer::paintAll(g);
    g.scheduleRelocCheck(wall);
    EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    EXPECT_GT(g.lastRelocMatches(), whole * 8 / 10) << "the unviewed half was dropped";
    stop(g);
}

// ---- Persistent map --------------------------------------------------------------------------------

TEST(MobileGSAudit, MapMatchesDoNotCountAFeatureTwice) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    doodleFrontalWall(g, wall);
    startSync(g);
    g.setTrackingPoseValid(true);
    g.setMapBuildEnabled(true);
    g.scheduleRelocCheck(wall);
    ASSERT_GT(g.getMapPointCount(), 100);
    g.scheduleRelocCheck(wall);                       // re-observed: eligible to steer a solve
    g.setMapBuildEnabled(false);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    const int withoutMap = g.lastRelocMatches();
    g.setMapRelocEnabled(true);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    ASSERT_GT(g.lastRelocMapVisible(), 100);
    // The map holds the marks the wall pass already matched; only places it did not reach may add.
    EXPECT_LT(g.lastRelocMatches(), withoutMap + withoutMap / 2) << "map matches repeated the doodle's";
    stop(g);
}

TEST(MobileGSAudit, TheSameViewDoesNotFillTheMapWithCopies) {
    MobileGS g;
    g.initialize(0, 0);
    MobileGSTestPeer::setWallPoints(g, pageOfPoints(20));
    std::vector<cv::KeyPoint> kps;
    for (int i = 0; i < 50; ++i) kps.emplace_back(cv::Point2f(50.f + 10.f * i, 100.f), 8.f);
    const glm::mat4 camFromFp(1.f);
    cv::Mat descs(50, 32, CV_8U);
    cv::randu(descs, 0, 256);
    MobileGSTestPeer::grow(g, camFromFp, kps, descs, 500, 500, 320, 240);
    ASSERT_EQ(50, g.getMapPointCount());
    cv::randu(descs, 0, 256);                          // the same places, described unrecognisably
    MobileGSTestPeer::grow(g, camFromFp, kps, descs, 500, 500, 320, 240);
    EXPECT_EQ(50, g.getMapPointCount());
    g.destroy();
}

// ---- CV_32F descriptors ----------------------------------------------------------------------------

TEST(MobileGSFloatDescriptors, RelocGrowsAndMatchesAFloatMap) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    floatDoodle(g, wall);
    startSync(g);
    g.setTrackingPoseValid(true);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    EXPECT_GE(g.lastRelocInliers(), 50);
    float out[35];
    g.getRelocResult(out, false);
    EXPECT_NEAR(0.f, out[12], 0.02f);
    EXPECT_NEAR(0.f, out[14], 0.02f);

    g.setMapBuildEnabled(true);
    g.scheduleRelocCheck(wall);
    const int built = g.getMapPointCount();
    ASSERT_GT(built, 100);
    EXPECT_EQ(CV_32F, MobileGSTestPeer::mapDescriptorType(g));
    g.scheduleRelocCheck(wall);                       // re-observed: now eligible to steer a solve
    g.setMapRelocEnabled(true);
    g.scheduleRelocCheck(wall);
    EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    EXPECT_GT(g.lastRelocMapVisible(), 100);
    EXPECT_EQ(built, g.getMapPointCount()) << "re-seeing the same float features added copies";
    stop(g);
}

TEST(MobileGSFloatDescriptors, CorroborationMatchesAFloatArtwork) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    floatDoodle(g, wall);
    cv::Mat gray, descs;
    cv::cvtColor(wall, gray, cv::COLOR_RGB2GRAY);
    std::vector<cv::KeyPoint> kps;
    FloatFeatures().detectAndCompute(gray, cv::noArray(), kps, descs, false);
    std::vector<cv::Point2f> pts;
    for (const auto& k : kps) pts.push_back(k.pt);
    MobileGSTestPeer::setArtwork(g, descs, pts, wall.cols, wall.rows);
    placeDesign(g, wall.cols, wall.rows);
    startSync(g);
    for (int i = 0; i < 3; ++i) g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    EXPECT_EQ(MobileGS::kCorrobGated, g.corrobGateReason());
    EXPECT_GT(g.corrobMatched(), 50);
    EXPECT_GT(g.getFeatureProgress(), 0.0f);
    stop(g);
}

// A map point only counts as seen where it reprojects. One matched nearby but elsewhere was placed
// wrongly (a poor pose, or a foreground object put on the wall plane): it is moved, not confirmed.
TEST(MobileGSAudit, AMisplacedMapPointIsMovedNotConfirmed) {
    MobileGS g;
    g.initialize(0, 0);
    MobileGSTestPeer::setWallPoints(g, pageOfPoints(20));
    std::vector<cv::KeyPoint> kps;
    for (int i = 0; i < 20; ++i) kps.emplace_back(cv::Point2f(60.f + 25.f * i, 100.f), 8.f);
    cv::Mat descs(20, 32, CV_8U);
    cv::randu(descs, 0, 256);
    const glm::mat4 camFromFp(1.f);
    MobileGSTestPeer::grow(g, camFromFp, kps, descs, 500, 500, 320, 240);
    ASSERT_EQ(20, g.getMapPointCount());
    for (auto& k : kps) k.pt.y += 20.f;   // the same features, 20 px from where the points say
    MobileGSTestPeer::grow(g, camFromFp, kps, descs, 500, 500, 320, 240);
    EXPECT_EQ(20, g.getMapPointCount());
    for (int obs : MobileGSTestPeer::mapObs(g)) EXPECT_EQ(1, obs);
    MobileGSTestPeer::grow(g, camFromFp, kps, descs, 500, 500, 320, 240);   // now where it was re-placed
    for (int obs : MobileGSTestPeer::mapObs(g)) EXPECT_EQ(2, obs);
    g.destroy();
}
