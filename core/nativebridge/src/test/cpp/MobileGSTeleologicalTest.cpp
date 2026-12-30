// Host tests for the teleological-SLAM fixes: the partition fallback, growth surviving a
// repartition, the inlier spread riding with the pose, and a design move resetting corroboration.
#include <set>
#include <gtest/gtest.h>
#include <opencv2/opencv.hpp>
#include <cstring>
#include <jni.h>
#include "MobileGS.h"
#include "MobileGSTestPeer.h"
#include "ShapeMatch.h"
#include <algorithm>

extern JavaVM* gJvm;

namespace {

const float kAnchor[16] = {0,1,0,0, -1,0,0,0, 0,0,1,0, 0.5f,-0.25f,-2.0f,1};
const float kView[16]   = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,-1.5f,1};
const float kIntr[4]    = {500.f, 500.f, 320.f, 240.f};

void seedMetric(MobileGS& g, const std::vector<uint8_t>& regions) {
    cv::Mat descs(4, 32, CV_8U, cv::Scalar(7));
    std::vector<cv::Point3f> pts = {{0,0,0}, {0.1f,0,0}, {0,0.1f,0}, {0.1f,0.1f,0}};
    g.restoreWallDoodleMetric(descs, pts, kAnchor, kIntr, kView, regions);
    g.setWallPatch(cv::Mat(64, 64, CV_8UC1, cv::Scalar(200)));
}

// Deterministic, corner-rich "marks on a wall" (the same recipe MobileGSRelocTest uses).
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

void doodleFrontalWall(MobileGS& g, const cv::Mat& img, const float K[4]) {
    const int dw = img.cols / 4, dh = img.rows / 4;
    std::vector<uint16_t> depth((size_t)dw * dh, 1000);
    const float view[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    g.generateDoodle(img, cv::Mat(), reinterpret_cast<const uint8_t*>(depth.data()),
                          dw, dh, dw * (int)sizeof(uint16_t), K, view);
    ASSERT_GE(g.getWallKeypointCount(), 50) << "synthetic wall too featureless for the test";
}

} // namespace

// Marks the artist taps sit under the design they then place over them. With the partition tagging
// every one INSIDE there is no backbone, and relocalization used to stay at FEW_MATCHES for good (paint
// marks, which only appear after a lock, could never bootstrap). With almost no backbone the partition
// is now ignored for matching, so the stored marks localize until they are painted over.
TEST(MobileGSTeleological, AnAllInsidePartitionStillRelocalizes) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    doodleFrontalWall(g, wall, K);
    const int n = g.getWallKeypointCount();
    MobileGSTestPeer::setWallRegions(g, std::vector<uint8_t>((size_t)n, 0));   // all INSIDE
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(wall);
    EXPECT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    EXPECT_EQ(0, g.lastRelocBackboneMatches()) << "none of these are backbone, and must not be reported as such";
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// INSIDE marks are matched like any other until their cell reads painted and the locks have stopped
// seeing them; only then does the pass stand on the backbone alone.
TEST(MobileGSTeleological, InsideMarksAreMatchedUntilTheyArePaintedOver) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat wall = makeWall(800, 600);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    doodleFrontalWall(g, wall, K);
    const int n = g.getWallKeypointCount();
    std::vector<uint8_t> regions((size_t)n, 0);                                // all INSIDE ...
    for (int i = 0; i < n; i += 4) regions[(size_t)i] = 2;                    // ... but a quarter OUTSIDE
    MobileGSTestPeer::setWallRegions(g, regions);
    g.setArtworkDoodle(wall, nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();
    const float hw = (float)wall.cols / (2.0f * K[0]), hh = (float)wall.rows / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0,
                             (wall.cols * 0.5f - K[2]) / K[0], (wall.rows * 0.5f - K[3]) / K[1], 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(wall);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    EXPECT_GT(g.lastRelocBackboneMatches(), 0);
    EXPECT_GT(g.lastRelocMatches(), 2 * g.lastRelocBackboneMatches()) << "unpainted INSIDE marks were dropped";

    // Painted, and unseen for more locks than kCoveredStaleLocks.
    MobileGSTestPeer::paintAll(g);
    MobileGSTestPeer::setPnpResult(g, 0, 0, 1000);
    MobileGSTestPeer::setWallLastSeen(g, std::vector<long>((size_t)n, 0));
    g.scheduleRelocCheck(wall);
    EXPECT_EQ(g.lastRelocBackboneMatches(), g.lastRelocMatches()) << "painted-over marks were still matched";
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// A repartition re-pushes only the BASE points, but the native set can be the base plus marks
// self-grow appended. That used to be read as a different doodle: the grown marks and the
// distortion head's patch were thrown away by the first design move.
TEST(MobileGSTeleological, RepartitionAfterGrowthKeepsTheGrownMarksAndThePatch) {
    MobileGS g;
    seedMetric(g, {0, 1, 2, 0});
    cv::Mat grownDescs(2, 32, CV_8U, cv::Scalar(9));
    MobileGSTestPeer::appendGrown(g, {{0.3f, 0, 0}, {0.3f, 0.1f, 0}}, grownDescs, 2);
    ASSERT_EQ(6u, MobileGSTestPeer::wallPointCount(g));

    cv::Mat descs(4, 32, CV_8U, cv::Scalar(7));
    std::vector<cv::Point3f> base = {{0,0,0}, {0.1f,0,0}, {0,0.1f,0}, {0.1f,0.1f,0}};
    g.restoreWallDoodleMetric(descs, base, kAnchor, kIntr, kView, {2, 2, 0, 1});

    EXPECT_EQ(6u, MobileGSTestPeer::wallPointCount(g)) << "the grown marks were wiped by the repartition";
    EXPECT_EQ(6u, MobileGSTestPeer::wallRegionCount(g)) << "partition must stay 1:1 with the points";
    EXPECT_TRUE(MobileGSTestPeer::hasPatch(g)) << "the distortion head's patch was dropped";
}

TEST(MobileGSTeleological, AnActuallyDifferentDoodleStillReplacesEverything) {
    MobileGS g;
    seedMetric(g, {0, 1, 2, 0});
    MobileGSTestPeer::appendGrown(g, {{0.3f, 0, 0}}, cv::Mat(1, 32, CV_8U, cv::Scalar(9)), 2);
    cv::Mat descs(4, 32, CV_8U, cv::Scalar(8));            // different content
    std::vector<cv::Point3f> pts = {{0,0,1}, {0.2f,0,1}, {0,0.2f,1}, {0.2f,0.2f,1}};
    g.restoreWallDoodleMetric(descs, pts, kAnchor, kIntr, kView);
    EXPECT_EQ(4u, MobileGSTestPeer::wallPointCount(g));
    EXPECT_FALSE(MobileGSTestPeer::hasPatch(g));
}

// The solve's inlier spread is published with the pose, so fusion can refuse a clustered solve.
TEST(MobileGSTeleological, TheInlierSpreadRidesWithThePose) {
    MobileGS g;
    seedMetric(g, {});
    MobileGSTestPeer::setPnpSpread(g, 0.37f);
    float out[36];
    std::memset(out, 0, sizeof out);
    g.getRelocResult(out, true, true);
    EXPECT_FLOAT_EQ(0.37f, out[35]);
    // The legacy 35-float read must not touch slot 35.
    out[35] = -5.f;
    g.getRelocResult(out, true, false);
    EXPECT_FLOAT_EQ(-5.f, out[35]);
    g.clearWallDoodle();
    g.getRelocResult(out, true, true);
    EXPECT_LT(out[35], 0.f) << "a cleared doodle's spread must read as not measured";
}

// A nudge within the search scale keeps the confirmations that still land; a scale-up keeps only
// those near the design's centre, which barely move.
TEST(MobileGSTeleological, ADesignNudgeKeepsTheConfirmationsThatStillLand) {
    MobileGS g;
    float place[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,1,1};
    g.setDesignPlacement(place, 0.5f, 0.4f);
    // Centre, and the right edge of a 100x100 composite.
    MobileGSTestPeer::setArtworkPoints(g, {{50.f, 50.f}, {100.f, 50.f}}, 100, 100);
    MobileGSTestPeer::setCorroborated(g, {2, 2});
    place[12] += 0.01f;                                     // 1 cm: under kRho of the extent (~2.2 cm)
    g.setDesignPlacement(place, 0.5f, 0.4f);
    EXPECT_EQ((std::vector<uint8_t>{2, 2}), MobileGSTestPeer::corroborated(g));
    EXPECT_EQ((std::vector<uint8_t>{1, 1}), MobileGSTestPeer::promoted(g));
    g.setDesignPlacement(place, 0.55f, 0.44f);              // 10% larger: the edge moves 5 cm
    EXPECT_EQ((std::vector<uint8_t>{2, 0}), MobileGSTestPeer::corroborated(g));
    EXPECT_EQ((std::vector<uint8_t>{1, 0}), MobileGSTestPeer::promoted(g));
}

// Moving the design invalidates what was confirmed under the old placement; re-pushing the same
// placement (a load, a repartition) must not.
TEST(MobileGSTeleological, ADesignMoveResetsCorroborationButARepushDoesNot) {
    MobileGS g;
    float place[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,1,1};
    g.setDesignPlacement(place, 0.5f, 0.4f);
    MobileGSTestPeer::setCorroborated(g, {2, 2, 1, 0});
    g.setDesignPlacement(place, 0.5f, 0.4f);
    EXPECT_EQ((std::vector<uint8_t>{2, 2, 1, 0}), MobileGSTestPeer::corroborated(g));
    place[12] += 0.05f;                                     // nudged 5 cm
    g.setDesignPlacement(place, 0.5f, 0.4f);
    EXPECT_EQ((std::vector<uint8_t>{0, 0, 0, 0}), MobileGSTestPeer::corroborated(g));
    EXPECT_EQ((std::vector<uint8_t>{0, 0, 0, 0}), MobileGSTestPeer::promoted(g));
}

// ---- The persistent feature map ------------------------------------------------------------------

namespace {
// A map of [n] points on the z = 1 wall at distinct positions with distinct random descriptors.
void fillMap(MobileGS& g, int n, float conf, int obs, std::vector<cv::Point3f>& pts, cv::Mat& descs) {
    cv::RNG rng(0x5eed);
    descs = cv::Mat(n, 32, CV_8U);
    cv::randu(descs, 0, 256);
    pts.clear();
    for (int i = 0; i < n; ++i) pts.emplace_back(0.001f * (i % 100) - 0.05f, 0.001f * (i / 100) - 0.05f, 1.f);
    MobileGSTestPeer::setMap(g, pts, descs, std::vector<float>((size_t)n, conf), std::vector<int>((size_t)n, obs));
    (void)rng;
}
} // namespace

// A map point the camera predicts is in view but does not see again loses confidence. It used to
// only ever go up, so painted-over points stayed at their old confidence forever.
TEST(MobileGSTeleological, AMapPointInViewThatIsNotReSeenLosesConfidence) {
    MobileGS g;
    g.initialize(0, 0);   // creates the descriptor matchers the map association uses
    std::vector<cv::Point3f> wall;
    for (int i = 0; i <= 6; ++i) for (int j = 0; j <= 6; ++j) wall.emplace_back(-0.3f + 0.1f * i, -0.3f + 0.1f * j, 1.f);
    MobileGSTestPeer::setWallPoints(g, wall);
    std::vector<cv::Point3f> pts; cv::Mat descs;
    fillMap(g, 10, 0.8f, 3, pts, descs);
    // Features whose descriptors match nothing in the map.
    std::vector<cv::KeyPoint> kps{cv::KeyPoint(cv::Point2f(100.f, 100.f), 8.f), cv::KeyPoint(cv::Point2f(200.f, 120.f), 8.f)};
    cv::Mat live(2, 32, CV_8U);
    cv::randu(live, 0, 256);
    live.row(0).setTo(255); live.row(1).setTo(0);                  // far from the map's random rows
    MobileGSTestPeer::grow(g, glm::mat4(1.f), kps, live, 500, 500, 320, 240);
    const auto conf = MobileGSTestPeer::mapConfidence(g);
    ASSERT_GE(conf.size(), 10u);
    for (int i = 0; i < 10; ++i) EXPECT_LT(conf[(size_t)i], 0.8f) << "point " << i << " was in view and not re-seen";
    g.destroy();
}

// At the cap, fresh paint (a point seen once) must not be the first thing evicted, and points whose
// confidence has decayed to nothing must go first.
TEST(MobileGSTeleological, AtTheCapDeadPointsGoFirstAndFreshPaintIsKept) {
    MobileGS g;
    g.initialize(0, 0);
    MobileGSTestPeer::setWallPoints(g, std::vector<cv::Point3f>(20, cv::Point3f(0, 0, 1)));
    const int n = 5000;
    std::vector<cv::Point3f> pts; cv::Mat descs;
    fillMap(g, n, 0.9f, 4, pts, descs);                            // established points
    auto conf = MobileGSTestPeer::mapConfidence(g);
    auto obs = MobileGSTestPeer::mapObs(g);
    for (int i = 0; i < 100; ++i) { conf[(size_t)i] = 0.0f; }      // 100 dead
    for (int i = 100; i < 200; ++i) { conf[(size_t)i] = 0.1f; obs[(size_t)i] = 1; }   // 100 fresh
    MobileGSTestPeer::setMap(g, pts, descs, conf, obs);

    std::vector<cv::KeyPoint> kps{cv::KeyPoint(cv::Point2f(100.f, 100.f), 8.f), cv::KeyPoint(cv::Point2f(200.f, 120.f), 8.f)};
    cv::Mat live(2, 32, CV_8U);
    live.row(0).setTo(255); live.row(1).setTo(0);
    MobileGSTestPeer::grow(g, glm::mat4(1.f), kps, live, 500, 500, 320, 240);

    const auto after = MobileGSTestPeer::mapConfidence(g);
    const auto aobs = MobileGSTestPeer::mapObs(g);
    int fresh = 0, dead = 0;
    for (size_t i = 0; i < after.size(); ++i) {
        if (after[i] <= 0.02f) ++dead;
        if (aobs[i] == 1 && after[i] > 0.02f && after[i] < 0.2f) ++fresh;
    }
    EXPECT_EQ(0, dead) << "dead points should have been evicted";
    EXPECT_GE(fresh, 100) << "fresh paint was evicted ahead of established points";
    EXPECT_LE(after.size(), 5000u);
    g.destroy();
}

// ---- Paint-mark promotion --------------------------------------------------------------------------

namespace {
// Locks on the captured wall three times with the design placed exactly on it, which is enough
// for every design feature in view to be confirmed twice.
int paintMarksAfterThreeLocks(bool selfGrow) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat full = makeWall(800, 600, 0x51de);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    doodleFrontalWall(g, full, K);
    g.setArtworkDoodle(full, nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();   // the filters' targets are built on a worker
    const float hw = (float)full.cols / (2.0f * K[0]);
    const float hh = (float)full.rows / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0,
                             (full.cols * 0.5f - K[2]) / K[0], (full.rows * 0.5f - K[3]) / K[1], 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    g.setSelfGrowEnabled(selfGrow);
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    for (int i = 0; i < 3; ++i) g.scheduleRelocCheck(full);
    const int marks = g.getPaintMarkCount();
    g.setEvalSyncReloc(false, 1);
    g.destroy();
    return marks;
}
} // namespace

// Paint-mark promotion rewrites the reloc set, so it answers to the self-grow switch. It used to run
// ahead of the switch and of the trust gate.
TEST(MobileGSTeleological, PaintMarksAreNotPromotedWhileSelfGrowIsOff) {
    EXPECT_EQ(0, paintMarksAfterThreeLocks(false));
}

TEST(MobileGSTeleological, PaintMarksArePromotedFromAWellSpreadLockWhenSelfGrowIsOn) {
    EXPECT_GT(paintMarksAfterThreeLocks(true), 0);
}

// ---- Pass evidence ---------------------------------------------------------------------------------

// The cell is confirmed when ANY pass sees paint: the passes fail differently, so a dissenting pass
// must not veto another's evidence.
TEST(PassEvidence, AnyPresentVoteConfirmsAndNoDataOrAbsentDoesNot) {
    using namespace passes;
    const uint8_t none[2] = {kNoData, kNoData};
    const uint8_t absent[2] = {kAbsent, kAbsent};
    const uint8_t mixed[2] = {kAbsent, kPresent};
    const uint8_t one[2] = {kPresent, kNoData};
    EXPECT_FALSE(combineVotes(none, 2));
    EXPECT_FALSE(combineVotes(absent, 2));
    EXPECT_TRUE(combineVotes(mixed, 2)) << "a dissenting pass vetoed another's evidence";
    EXPECT_TRUE(combineVotes(one, 2));
    EXPECT_FALSE(combineVotes(none, 0));
}

TEST(PassEvidence, EveryPassHasAStableName) {
    EXPECT_STREQ("features", passes::passName(passes::kPassFeatures));
    EXPECT_STREQ("colour", passes::passName(passes::kPassColour));
    EXPECT_STREQ("unknown", passes::passName(99));
    for (int f = 0; f < designfilters::kCount; ++f)
        EXPECT_STREQ(designfilters::name(f), passes::passName(passes::kPassFilterBase + f));
}

// ---- Design filter bank ------------------------------------------------------------------------------

TEST(DesignFilters, EveryFilterReturnsAGreyPictureTheSizeOfTheDesign) {
    const cv::Mat wall = makeWall(640, 480, 0x77);
    cv::Mat design;
    if (wall.channels() == 1) design = wall; else cv::cvtColor(wall, design, wall.channels() == 4 ? cv::COLOR_RGBA2GRAY : cv::COLOR_RGB2GRAY);
    for (int ch : {1, 3, 4}) {
        cv::Mat d;
        if (ch == 1) d = design;
        else if (ch == 3) cv::cvtColor(design, d, cv::COLOR_GRAY2RGB);
        else cv::cvtColor(design, d, cv::COLOR_GRAY2RGBA);
        for (int f = 0; f < designfilters::kCount; ++f) {
            const cv::Mat out = designfilters::apply(f, d);
            ASSERT_FALSE(out.empty()) << designfilters::name(f) << " ch=" << ch;
            EXPECT_EQ(CV_8UC1, out.type()) << designfilters::name(f);
            EXPECT_EQ(d.size(), out.size()) << designfilters::name(f);
        }
    }
    EXPECT_TRUE(designfilters::apply(designfilters::kCount, design).empty());
    EXPECT_TRUE(designfilters::apply(-1, design).empty());
    EXPECT_TRUE(designfilters::apply(designfilters::kSketch, cv::Mat()).empty());
}

TEST(DesignFilters, PosterizeKeepsTwoAndFourTones) {
    const cv::Mat design = makeWall(320, 240, 0x31);
    for (auto [id, tones] : {std::pair{designfilters::kPosterize2, 2}, std::pair{designfilters::kPosterize4, 4}}) {
        const cv::Mat out = designfilters::apply(id, design);
        std::set<int> seen;
        for (int y = 0; y < out.rows; ++y) for (int x = 0; x < out.cols; ++x) seen.insert(out.at<uchar>(y, x));
        EXPECT_LE((int)seen.size(), tones) << designfilters::name(id);
        EXPECT_GE((int)seen.size(), 2) << designfilters::name(id);
    }
}

// Ids saved with a project index the target sets: the original filters must keep their numbers.
TEST(DesignFilters, OriginalFilterIdsAreStable) {
    EXPECT_EQ(0, designfilters::kSketch);
    EXPECT_EQ(8, designfilters::kStencil3);
    EXPECT_EQ(9, designfilters::kColor8);
    EXPECT_EQ(10, designfilters::kSaturation);
    EXPECT_EQ(11, designfilters::kContrast);
}

TEST(DesignFilters, Color8MergesNearColoursAndKeepsDistinctOnesApart) {
    cv::Mat d(64, 128, CV_8UC3, cv::Scalar(0, 0, 0));
    d(cv::Rect(0, 0, 32, 64)).setTo(cv::Scalar(100, 100, 100));    // a grey
    d(cv::Rect(32, 0, 32, 64)).setTo(cv::Scalar(103, 102, 101));   // the same grey, a hair off
    d(cv::Rect(64, 0, 32, 64)).setTo(cv::Scalar(30, 200, 40));     // a green
    d(cv::Rect(96, 0, 32, 64)).setTo(cv::Scalar(220, 60, 60));     // a blue
    const cv::Mat out = designfilters::apply(designfilters::kColor8, d);
    ASSERT_FALSE(out.empty());
    EXPECT_EQ(out.at<uchar>(10, 10), out.at<uchar>(10, 40)) << "near colours should land in the same bin";
    EXPECT_NE(out.at<uchar>(10, 10), out.at<uchar>(10, 80));
    EXPECT_NE(out.at<uchar>(10, 80), out.at<uchar>(10, 110));
    EXPECT_NE(out.at<uchar>(10, 10), out.at<uchar>(10, 110));
}

TEST(DesignFilters, SaturationSeparatesColourFromGreyAndIsBlindToBrightness) {
    cv::Mat d(64, 128, CV_8UC3, cv::Scalar(120, 120, 120));
    d(cv::Rect(64, 0, 64, 64)).setTo(cv::Scalar(30, 40, 200));     // red paint on a grey wall
    const cv::Mat out = designfilters::apply(designfilters::kSaturation, d);
    ASSERT_FALSE(out.empty());
    EXPECT_LT(out.at<uchar>(32, 20), 10);
    EXPECT_GT(out.at<uchar>(32, 100), 245);
    cv::Mat darker = d * 0.5;                                      // half the light, same colours
    const cv::Mat out2 = designfilters::apply(designfilters::kSaturation, darker);
    EXPECT_LT(out2.at<uchar>(32, 20), 10);
    EXPECT_GT(out2.at<uchar>(32, 100), 245);
}

TEST(DesignFilters, ContrastSpreadsAFaintTexture) {
    cv::RNG rng(7);
    cv::Mat g(192, 192, CV_8UC1);
    rng.fill(g, cv::RNG::UNIFORM, 112, 128);                      // a faint texture: 16 levels wide
    cv::Mat d;
    cv::cvtColor(g, d, cv::COLOR_GRAY2BGR);
    const cv::Mat out = designfilters::apply(designfilters::kContrast, d);
    ASSERT_FALSE(out.empty());
    cv::Scalar m0, s0, m1, s1;
    cv::meanStdDev(g, m0, s0);
    cv::meanStdDev(out, m1, s1);
    EXPECT_GT(s1[0], 2.0 * s0[0]) << "a faint texture should be spread out";
}

TEST(DesignFilters, StencilLayersHaveAtMostTheRequestedTonesAndAreRepeatable) {
    const cv::Mat design = makeWall(640, 480, 0x31);
    for (int tones = 2; tones <= 5; ++tones) {
        const cv::Mat a = designfilters::stencilLayers(design, tones);
        const cv::Mat b = designfilters::stencilLayers(design, tones);
        ASSERT_FALSE(a.empty());
        EXPECT_EQ(design.size(), a.size());
        EXPECT_EQ(0, cv::countNonZero(a != b)) << "same design, different layers (tones=" << tones << ")";
        std::set<int> seen;
        for (int y = 0; y < a.rows; ++y) for (int x = 0; x < a.cols; ++x) seen.insert(a.at<uchar>(y, x));
        EXPECT_LE((int)seen.size(), tones);
        EXPECT_GE((int)seen.size(), 2);
    }
    EXPECT_TRUE(designfilters::stencilLayers(design, 1).empty());
    EXPECT_TRUE(designfilters::stencilLayers(cv::Mat(), 3).empty());
}

TEST(DesignFilters, TheBuildOrderIsEveryFilterOnceAndTheCheapOnesFirst) {
    std::set<int> seen(std::begin(designfilters::kBuildOrder), std::end(designfilters::kBuildOrder));
    EXPECT_EQ((size_t)designfilters::kCount, seen.size());
    for (int f = 0; f < designfilters::kCount; ++f) EXPECT_EQ(1u, seen.count(f)) << designfilters::name(f);
    auto position = [](int id) {
        return (int)(std::find(std::begin(designfilters::kBuildOrder), std::end(designfilters::kBuildOrder), id) -
                     std::begin(designfilters::kBuildOrder));
    };
    EXPECT_LT(position(designfilters::kInvert), position(designfilters::kSketch));
    EXPECT_LT(position(designfilters::kPosterize2), position(designfilters::kCartoon));
    EXPECT_EQ(designfilters::kCount - 1, position(designfilters::kStencil3)) << "the stencil is the slowest, so it is last";
}

TEST(MobileGSTeleological, FilterTargetsAreBuiltOffTheCallingThreadAndSupersededBuildsStandDown) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat wall = makeWall(800, 600, 0x51de);
    doodleFrontalWall(g, wall, K);
    // Two designs in a row: the first build must stand down for the second, never install its places.
    g.setArtworkDoodle(makeWall(800, 600, 0x1111), nullptr, 0, 0, 0, nullptr, nullptr);
    g.setArtworkDoodle(makeWall(800, 600, 0x2222), nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();
    EXPECT_GE(g.readyFilterTargets(), 4);
    // What is installed is the second design's: the same places a fresh engine finds for it alone.
    MobileGS only;
    only.initialize(0, 0);
    doodleFrontalWall(only, wall, K);
    only.setArtworkDoodle(makeWall(800, 600, 0x2222), nullptr, 0, 0, 0, nullptr, nullptr);
    only.awaitFilterTargets();
    for (int f = 0; f < designfilters::kCount; ++f)
        EXPECT_EQ(MobileGSTestPeer::targetPoints(only, f), MobileGSTestPeer::targetPoints(g, f))
            << designfilters::name(f) << " holds another design's targets";
    only.destroy();
    // Clearing the wall drops the targets with the design.
    g.clearWallDoodle();
    g.awaitFilterTargets();
    EXPECT_EQ(0, g.readyFilterTargets());
    g.destroy();
}

TEST(DesignFilters, InvertIsTheNegative) {
    const cv::Mat design = makeWall(160, 120, 0x12);
    cv::Mat grey;
    if (design.channels() == 1) grey = design; else cv::cvtColor(design, grey, cv::COLOR_RGB2GRAY);
    const cv::Mat out = designfilters::apply(designfilters::kInvert, design);
    EXPECT_EQ(0, cv::countNonZero(out + grey - 255));
}

TEST(DesignFilters, LocationsStayInsideTheBorderAndWithinTheCap) {
    const cv::Mat design = makeWall(640, 480, 0x77);
    for (int f = 0; f < designfilters::kCount; ++f) {
        const cv::Mat out = designfilters::apply(f, design);
        const auto pts = designfilters::locations(out, 100, 32);
        EXPECT_LE(pts.size(), 100u) << designfilters::name(f);
        for (const auto& p : pts) {
            EXPECT_GE(p.x, 32.f); EXPECT_GE(p.y, 32.f);
            EXPECT_LT(p.x, 640.f - 32.f); EXPECT_LT(p.y, 480.f - 32.f);
        }
    }
    EXPECT_TRUE(designfilters::locations(cv::Mat(), 10).empty());
    EXPECT_TRUE(designfilters::locations(cv::Mat(40, 40, CV_8UC1, cv::Scalar(0)), 10, 32).empty());
}

// With the design laid exactly on the captured wall, the feature pass judges cells and sees paint in
// them, and the numbers show up in the per-pass stats. An unknown pass is refused.
TEST(MobileGSTeleological, ThePassStatsCountWhatEachPassJudged) {
    MobileGS g;
    g.initialize(0, 0);
    const cv::Mat full = makeWall(800, 600, 0x51de);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    doodleFrontalWall(g, full, K);
    g.setArtworkDoodle(full, nullptr, 0, 0, 0, nullptr, nullptr);
    const float hw = (float)full.cols / (2.0f * K[0]);
    const float hh = (float)full.rows / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0,
                             (full.cols * 0.5f - K[2]) / K[0], (full.rows * 0.5f - K[3]) / K[1], 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    for (int i = 0; i < 3; ++i) g.scheduleRelocCheck(full);

    long st[5];
    ASSERT_TRUE(g.getPassStats(passes::kPassFeatures, st));
    EXPECT_GT(st[0], 0) << "the feature pass never judged a tick";
    EXPECT_GT(st[1], 0) << "the feature pass never judged a cell";
    EXPECT_GT(st[2], 0) << "the feature pass never saw paint on a wall that matches the design";
    EXPECT_LE(st[2], st[1]);
    long colour[5];
    ASSERT_TRUE(g.getPassStats(passes::kPassColour, colour));
    // The filter passes run too, all the time, beside the first two.
    long filterJudged = 0, filterSeen = 0;
    int setsWithRows = 0;
    for (int f = 0; f < designfilters::kCount; ++f) {
        if (MobileGSTestPeer::targetSetRows(g, f) > 0) ++setsWithRows;
        long fs[5];
        ASSERT_TRUE(g.getPassStats(passes::kPassFilterBase + f, fs));
        filterJudged += fs[1]; filterSeen += fs[2];
        EXPECT_LE(fs[2], fs[1]);
    }
    EXPECT_GE(setsWithRows, 4) << "most design filters found nothing to look at on a textured design";
    EXPECT_GT(filterJudged, 0) << "no filter pass ever judged a cell";
    EXPECT_GT(filterSeen, 0) << "no filter pass saw paint on a wall that matches the design";
    EXPECT_FALSE(g.getPassStats(passes::kPassCount, st));
    EXPECT_FALSE(g.getPassStats(-1, st));
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// ---- Wall exclusion list and baseline margin ---------------------------------------------------------

namespace {
struct PaintedRig {
    MobileGS g;
    cv::Mat bare, design, live;
    float K[4] = {700.f, 700.f, 400.f, 300.f};
    // A bare wall captured, a different design registered over it, and a live frame that is the wall
    // with the design painted in the middle ([painted] false: the bare wall still).
    void build(bool painted) {
        g.initialize(0, 0);
        bare = makeWall(800, 600, 0x51de);
        design = makeWall(800, 600, 0xbeef);
        doodleFrontalWall(g, bare, K);
        g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
        const float hw = (float)bare.cols / (2.0f * K[0]);
        const float hh = (float)bare.rows / (2.0f * K[1]);
        const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0,
                                 (bare.cols * 0.5f - K[2]) / K[0], (bare.rows * 0.5f - K[3]) / K[1], 1.0f, 1};
        g.setDesignPlacement(place, hw, hh);
        live = bare.clone();
        if (painted) {
            const cv::Rect mid(150, 100, 500, 400);
            design(mid).copyTo(live(mid));
        }
        g.setLiveIntrinsics(K);
        g.setEvalSyncReloc(true, 1);
        g.scheduleRelocCheck(live);
    }
    ~PaintedRig() { g.setEvalSyncReloc(false, 1); g.destroy(); }
};
} // namespace

TEST(MobileGSTeleological, PaintedDesignCorroboratesAndTheBareWallDoesNot) {
    PaintedRig painted; painted.build(true);
    ASSERT_EQ(MobileGS::kRelocOk, painted.g.lastRelocReject());
    ASSERT_EQ(MobileGS::kCorrobGated, painted.g.corrobGateReason());
    PaintedRig bare; bare.build(false);
    ASSERT_EQ(MobileGS::kRelocOk, bare.g.lastRelocReject());
    ASSERT_EQ(MobileGS::kCorrobGated, bare.g.corrobGateReason());
    std::fprintf(stderr, "painted matched %d / %d, bare matched %d / %d\n",
                 painted.g.corrobMatched(), painted.g.corrobPredicted(),
                 bare.g.corrobMatched(), bare.g.corrobPredicted());
    EXPECT_GT(painted.g.corrobMatched(), 20) << "design painted on the wall did not corroborate";
    EXPECT_LE(bare.g.corrobMatched() * 4, painted.g.corrobMatched()) << "the bare wall corroborated like paint";
}

// Learning's stroke follower reads the wall at points on the design's box, through the grid's own pose.
TEST(MobileGSTeleological, StrokeProbesReadTheWallWhereTheDesignPutsThem) {
    PaintedRig rig; rig.build(false);
    ASSERT_EQ(MobileGS::kRelocOk, rig.g.lastRelocReject());
    EXPECT_TRUE(rig.g.strokeProbes().empty()) << "nothing was asked for yet";
    // The box is the whole frame: (0.5, 0.5) is its middle; (1.5, 0.5) is off the camera's picture.
    rig.g.setStrokeProbes({0.5f, 0.5f, 0.25f, 0.75f, 1.5f, 0.5f}, 7);
    EXPECT_TRUE(rig.g.strokeProbes().empty()) << "no frame has been read for this set";
    rig.g.scheduleRelocCheck(rig.live);
    ASSERT_EQ(MobileGS::kRelocOk, rig.g.lastRelocReject());
    const std::vector<float> got = rig.g.strokeProbes();
    ASSERT_EQ(5u, got.size());
    EXPECT_EQ(7.0f, got[1]);
    auto luma = [&](int x, int y) {
        const cv::Scalar m = cv::mean(rig.live(cv::Rect(x - 1, y - 1, 3, 3)));
        return 0.299 * m[0] + 0.587 * m[1] + 0.114 * m[2];
    };
    EXPECT_NEAR(luma(400, 300), got[2], 25.0);
    EXPECT_NEAR(luma(200, 450), got[3], 25.0);
    EXPECT_EQ(-1.0f, got[4]);
    rig.g.scheduleRelocCheck(rig.live);
    EXPECT_GT(rig.g.strokeProbes()[0], got[0]) << "a new frame must be told apart from the last";
    rig.g.setStrokeProbes({}, 8);
    rig.g.scheduleRelocCheck(rig.live);
    EXPECT_TRUE(rig.g.strokeProbes().empty());
}

// The Doodle is for reloc, never bare wall: a Doodle captured on a wall that already carries the
// painted design must not veto that paint. (Bare wall comes only from a clean-wall photo; none here.)
TEST(MobileGSTeleological, ADoodleOfPaintedWallDoesNotVetoThePaint) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat bare = makeWall(800, 600, 0x51de), design = makeWall(800, 600, 0xbeef);
    cv::Mat painted = bare.clone();
    const cv::Rect mid(150, 100, 500, 400);
    design(mid).copyTo(painted(mid));
    doodleFrontalWall(g, painted, K);   // captured with the paint already up
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    const float hw = 800.f / (2.0f * K[0]), hh = 600.f / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(painted);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    ASSERT_EQ(MobileGS::kCorrobGated, g.corrobGateReason());
    // As the Doodle's rows used to be the exclusion list, they vetoed about 70% of this paint (324 / 1500).
    EXPECT_GT(g.corrobMatched() * 3, g.corrobPredicted() * 2)
        << "the Doodle vetoed the paint it was captured with: " << g.corrobMatched() << " / " << g.corrobPredicted();
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// Once paint covers the doodles, the Doodle's rows are paint, already on the wall plane: Align fits
// the design to them with no capture photo. The paint is the design 30 px (= 30/700 m at 1 m) right
// of where it is placed.
TEST(MobileGSTeleological, AlignFitsTheDesignToAPaintedDoodleWithoutAPhoto) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat design = makeWall(400, 300, 0xbeef);
    cv::Mat wall(600, 800, CV_8UC3, cv::Scalar(150, 150, 150));
    design.copyTo(wall(cv::Rect(200 + 30, 150, 400, 300)));
    doodleFrontalWall(g, wall, K);
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
    g.setDesignPlacement(place, 200.f / K[0], 150.f / K[1]);
    float out5[5];
    ASSERT_TRUE(g.autoFitDesign(out5));
    EXPECT_NEAR(30.f / 700.f, out5[0], 0.005f);
    EXPECT_NEAR(0.0f, out5[1], 0.005f);
    EXPECT_NEAR(0.0f, out5[2], 0.02f);
    EXPECT_NEAR(1.0f, out5[3], 0.03f);
    g.destroy();
}

// A design that repeats itself at the baseline's displacement agrees with the wall just as well at the
// displaced placements as at the true one: that is chance-level agreement, not evidence, and the pass
// must not count it. (Tile 120x90 px = the baseline's shift of 30% of the design's half-extent.)
TEST(MobileGSTeleological, ARepeatingDesignFailsTheBaselineMargin) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat bare = makeWall(800, 600, 0x51de);
    const cv::Mat tile = makeWall(120, 90, 0x7157);
    cv::Mat design(600, 800, CV_8UC3);
    for (int y = 0; y < 600; y += 90) for (int x = 0; x < 800; x += 120) {
        const cv::Rect r(x, y, std::min(120, 800 - x), std::min(90, 600 - y));
        tile(cv::Rect(0, 0, r.width, r.height)).copyTo(design(r));
    }
    doodleFrontalWall(g, bare, K);
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    const float hw = 800.f / (2.0f * K[0]), hh = 600.f / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    cv::Mat live = bare.clone();
    const cv::Rect mid(150, 90, 480, 360);
    design(mid).copyTo(live(mid));
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    g.scheduleRelocCheck(live);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    ASSERT_EQ(MobileGS::kCorrobGated, g.corrobGateReason());
    ASSERT_GT(g.corrobPredicted(), 50);
    EXPECT_EQ(0, g.corrobMatched()) << "a design that matches itself at displaced placements counted as evidence";
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// ---- A soft, smoky design painted in hard black spray (device session 2026-12-07) --------------------
//
// The reported failure: a photographic, low-texture design (fog, gradients, a dark figure) was painted
// on the wall with opaque black spray, closely following the overlay, and progress stayed at ~4%.
// This reproduces that shape of input: the design is a blurred figure on a pale gradient, the wall is
// the textured one the Doodle was taken from, and the "paint" is that figure in near-black with soft
// spray edges, replacing the wall's texture where it lands.
namespace {
cv::Mat makeSmokyFigure(int w, int h) {
    cv::Mat gray(h, w, CV_32F);
    for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) gray.at<float>(y, x) = 225.f - 40.f * y / h;
    cv::Mat dark = cv::Mat::zeros(h, w, CV_32F);
    cv::ellipse(dark, cv::Point(w * 62 / 100, h * 22 / 100), cv::Size(w / 9, h / 11), 0, 0, 360, 1.0, cv::FILLED);   // head
    cv::line(dark, cv::Point(w * 60 / 100, h * 30 / 100), cv::Point(w * 66 / 100, h * 60 / 100), 1.0, w / 14);       // neck/torso
    cv::line(dark, cv::Point(w * 36 / 100, h * 95 / 100), cv::Point(w * 38 / 100, h * 58 / 100), 1.0, w / 16);       // forearm
    cv::ellipse(dark, cv::Point(w * 36 / 100, h * 52 / 100), cv::Size(w / 12, h / 12), 0, 0, 360, 1.0, cv::FILLED);  // palm
    for (int i = 0; i < 5; ++i)                                                                                       // fingers
        cv::line(dark, cv::Point(w * (30 + 3 * i) / 100, h * 48 / 100), cv::Point(w * (18 + 5 * i) / 100, h * (30 + 2 * i) / 100), 1.0, w / 40);
    cv::GaussianBlur(dark, dark, cv::Size(0, 0), w / 90.0);
    cv::Mat out(h, w, CV_8UC3);
    for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) {
        const float v = std::max(15.f, gray.at<float>(y, x) * (1.f - 0.92f * dark.at<float>(y, x)));
        out.at<cv::Vec3b>(y, x) = cv::Vec3b((uchar)v, (uchar)v, (uchar)v);
    }
    return out;
}
}

TEST(MobileGSTeleological, ASoftDesignPaintedInBlackSprayRegistersAsProgress) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat bare = makeWall(800, 600, 0x51de);
    const cv::Mat design = makeSmokyFigure(800, 600);
    doodleFrontalWall(g, bare, K);
    g.setCaptureImage(bare, K);   // the Doodle's photo: the bare wall the grid's colour baseline comes from
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    const float hw = 800.f / (2.0f * K[0]), hh = 600.f / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    // Live frame: the wall with the figure sprayed on. Where the design is dark the wall is covered.
    cv::Mat live = bare.clone();
    cv::Mat blur; cv::GaussianBlur(design, blur, cv::Size(0, 0), 1.5);
    for (int y = 0; y < live.rows; ++y) for (int x = 0; x < live.cols; ++x) {
        const float a = std::min(1.f, std::max(0.f, (150.f - blur.at<cv::Vec3b>(y, x)[0]) / 60.f));   // 1 = dark paint
        cv::Vec3b& px = live.at<cv::Vec3b>(y, x);
        for (int c = 0; c < 3; ++c) px[c] = (uchar)(px[c] * (1.f - a) + 20.f * a);
    }
    // What share of the design's area is actually paint (dark) -- the most a cell-by-cell measure can
    // honestly report, since the pale fog is the bare wall and never changes.
    int darkPx = 0;
    for (int y = 0; y < blur.rows; ++y) for (int x = 0; x < blur.cols; ++x) if (blur.at<cv::Vec3b>(y, x)[0] < 120) ++darkPx;
    const float paintShare = (float)darkPx / (float)(blur.rows * blur.cols);
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    for (int i = 0; i < 6; ++i) g.scheduleRelocCheck(live);
    ASSERT_EQ(MobileGS::kRelocOk, g.lastRelocReject());
    ASSERT_EQ(MobileGS::kCorrobGated, g.corrobGateReason());
    std::fprintf(stderr, "smoky: dark (paint) share of the design = %.3f\n", paintShare);
    long feat[5], colour[5], change[5];
    g.getPassStats(passes::kPassFeatures, feat);
    g.getPassStats(passes::kPassColour, colour);
    g.getPassStats(passes::kPassChange, change);
    std::fprintf(stderr, "smoky: matched %d / %d, progress %.3f, featureProgress %.3f | features judged %ld seen %ld | colour judged %ld seen %ld | change judged %ld seen %ld\n",
                 g.corrobMatched(), g.corrobPredicted(), g.getPaintingProgress(), g.getFeatureProgress(),
                 feat[1], feat[2], colour[1], colour[2], change[1], change[2]);
    for (int f = 0; f < designfilters::kCount; ++f) {
        long fs[5];
        g.getPassStats(passes::kPassFilterBase + f, fs);
        std::fprintf(stderr, "smoky: filter %-10s rows %zu judged %ld seen %ld\n", designfilters::name(f),
                     MobileGSTestPeer::targetSetRows(g, f), fs[1], fs[2]);
    }
    // Pale fog is paper (bare wall, nothing to paint) and is outside the measure, so the sprayed figure
    // reads as a real share of what there is to paint rather than as its share of the whole picture.
    EXPECT_GT(g.getPaintingProgress(), 1.5f * paintShare) << "paper cells still dilute the progress of a painted figure";
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// Progress is what the wall shows now: paint that is covered or gone stops counting (a shadow or a hand
// counts only while it is there), and a frame that cannot judge a cell leaves it as it was.
TEST(MobileGSTeleological, ProgressFollowsWhatTheWallShowsNowNotWhatItOnceShowed) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat bare = makeWall(800, 600, 0x51de);
    const cv::Mat design = makeSmokyFigure(800, 600);
    doodleFrontalWall(g, bare, K);
    g.setCaptureImage(bare, K);
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    const float hw = 800.f / (2.0f * K[0]), hh = 600.f / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    cv::Mat painted = bare.clone(), blur; cv::GaussianBlur(design, blur, cv::Size(0, 0), 1.5);
    for (int y = 0; y < painted.rows; ++y) for (int x = 0; x < painted.cols; ++x) {
        const float a = std::min(1.f, std::max(0.f, (150.f - blur.at<cv::Vec3b>(y, x)[0]) / 60.f));
        cv::Vec3b& px = painted.at<cv::Vec3b>(y, x);
        for (int c = 0; c < 3; ++c) px[c] = (uchar)(px[c] * (1.f - a) + 20.f * a);
    }
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    for (int i = 0; i < 6; ++i) g.scheduleRelocCheck(painted);
    const float withPaint = g.getPaintingProgress();
    ASSERT_GT(withPaint, 0.15f) << "the painted wall did not count";
    for (int i = 0; i < 6; ++i) g.scheduleRelocCheck(bare);   // the paint is gone (covered, or a hand moved off)
    std::fprintf(stderr, "live: with paint %.3f, after it went %.3f (reloc %d, gate %d)\n", withPaint, g.getPaintingProgress(),
                 (int)g.lastRelocReject(), (int)g.corrobGateReason());
    for (int pidx : {(int)passes::kPassFeatures, (int)passes::kPassColour, (int)passes::kPassFill}) {
        long ps[5]; g.getPassStats(pidx, ps);
        std::fprintf(stderr, "live: pass %d lastObserved %ld lastPresent %ld\n", pidx, ps[3], ps[4]);
    }
    EXPECT_LT(g.getPaintingProgress(), 0.5f * withPaint) << "paint that is no longer there still counted";
    g.setEvalSyncReloc(false, 1);
    g.destroy();
}

// ---- Pass B: change against the clean wall, judged by shape ------------------------------------------

namespace {
// An 8 x 4 grid whose left half is design patch 0 and right half patch 1; nothing is outside the design.
const int kCols = 8, kRows = 4;
std::vector<int> twoPatches() {
    std::vector<int> p((size_t)kCols * kRows);
    for (int i = 0; i < kCols * kRows; ++i) p[(size_t)i] = (i % kCols) < kCols / 2 ? 0 : 1;
    return p;
}
std::vector<uint8_t> allJudged() { return std::vector<uint8_t>((size_t)kCols * kRows, 1); }
std::vector<uint8_t> cellsWhere(bool (*pred)(int x, int y)) {
    std::vector<uint8_t> v((size_t)kCols * kRows, 0);
    for (int i = 0; i < kCols * kRows; ++i) v[(size_t)i] = pred(i % kCols, i / kCols) ? 1 : 0;
    return v;
}
int presentCount(const std::vector<uint8_t>& v) {
    return (int)std::count(v.begin(), v.end(), (uint8_t)passes::kPresent);
}
} // namespace

TEST(ShapeMatch, LabelsConnectedCellsOfTheSameKey) {
    // 0 0 1 1
    // 0 2 1 1   key 2 touches nothing of its own kind; -1 is outside
    // 0 0 -1 0
    const std::vector<int> key = {0, 0, 1, 1,  0, 2, 1, 1,  0, 0, -1, 0};
    const auto l = shapematch::label(key, 4, 3);
    EXPECT_EQ(l[0], l[1]);
    EXPECT_EQ(l[0], l[4]);
    EXPECT_EQ(l[0], l[8]);
    EXPECT_EQ(l[2], l[3]);
    EXPECT_NE(l[0], l[2]);
    EXPECT_NE(l[5], l[0]);
    EXPECT_EQ(-1, l[10]);
    EXPECT_NE(l[11], l[0]) << "a same-key cell cut off by an outside cell is its own patch";
}

TEST(ShapeMatch, ACompletePatchIsPaintAndTheUntouchedOneIsNot) {
    const auto v = shapematch::verdicts(cellsWhere([](int x, int) { return x < kCols / 2; }), allJudged(), twoPatches(), kCols, kRows);
    EXPECT_EQ(kRows * kCols / 2, presentCount(v));
    for (int i = 0; i < kCols * kRows; ++i)
        EXPECT_EQ((i % kCols) < kCols / 2 ? passes::kPresent : passes::kAbsent, v[(size_t)i]) << "cell " << i;
}

TEST(ShapeMatch, TheWholeDesignPaintedAtOnceIsPaint) {
    const auto v = shapematch::verdicts(cellsWhere([](int, int) { return true; }), allJudged(), twoPatches(), kCols, kRows);
    EXPECT_EQ(kCols * kRows, presentCount(v));
}

TEST(ShapeMatch, PaintInProgressIsPaint) {
    // The right patch complete, the left half done (one partial patch).
    const auto v = shapematch::verdicts(
        cellsWhere([](int x, int y) { return x >= kCols / 2 || y < kRows / 2; }), allJudged(), twoPatches(), kCols, kRows);
    EXPECT_EQ(kCols * kRows - kCols / 2 * (kRows / 2), presentCount(v));
}

TEST(ShapeMatch, ABandCuttingAcrossManyPatchesIsNotPaint) {
    // Four column patches; a band over the top half of every one is four partial patches: a shadow.
    std::vector<int> patch((size_t)kCols * kRows);
    for (int i = 0; i < kCols * kRows; ++i) patch[(size_t)i] = (i % kCols) / 2;
    const auto v = shapematch::verdicts(cellsWhere([](int, int y) { return y < kRows / 2; }), allJudged(), patch, kCols, kRows);
    EXPECT_EQ(0, presentCount(v));
}

TEST(ShapeMatch, AChangeOutsideTheDesignIsNotPaint) {
    // The right half is not design at all (patch -1); a hand over it, plus a sliver of the left patch.
    auto patch = twoPatches();
    for (int i = 0; i < kCols * kRows; ++i) if ((i % kCols) >= kCols / 2) patch[(size_t)i] = -1;
    const auto v = shapematch::verdicts(cellsWhere([](int x, int y) { return x >= kCols / 2 - 1 && y < kRows / 2; }),
                                        allJudged(), patch, kCols, kRows);
    EXPECT_EQ(0, presentCount(v));
}

TEST(ShapeMatch, ASingleChangedCellInABigPatchIsNoise) {
    const auto v = shapematch::verdicts(cellsWhere([](int x, int y) { return x == 0 && y == 0; }),
                                        allJudged(), twoPatches(), kCols, kRows);
    EXPECT_EQ(0, presentCount(v));
}

TEST(ShapeMatch, CellsThatCouldNotBeComparedHaveNoVerdict) {
    auto judged = allJudged();
    judged[0] = 0;
    const auto v = shapematch::verdicts(cellsWhere([](int, int) { return true; }), judged, twoPatches(), kCols, kRows);
    EXPECT_EQ(passes::kNoData, v[0]);
    EXPECT_EQ(passes::kPresent, v[1]);
}

// The pass reads the clean-wall photo, so it needs one registered, and the Settings switch on.
namespace {
struct ChangeRig {
    MobileGS g;
    cv::Mat bare, live;
    float K[4] = {700.f, 700.f, 400.f, 300.f};
    bool registered = false;
    long judged = 0, seen = 0;

    void build(bool enable, bool paintLeftHalf, bool giveCleanPhoto) {
        g.initialize(0, 0);
        bare = makeWall(800, 600, 0x51de);
        // Two colour fields, left red and right blue, each with a few small dark and light marks (a
        // design needs corners to register at all); the marks barely move a cell's mean colour.
        cv::Mat design(600, 800, CV_8UC3);
        design(cv::Rect(0, 0, 400, 600)).setTo(cv::Scalar(30, 30, 200));
        design(cv::Rect(400, 0, 400, 600)).setTo(cv::Scalar(200, 60, 30));
        cv::RNG rng(0x9e1);
        for (int i = 0; i < 90; ++i) {
            const int x = rng.uniform(10, 770), y = rng.uniform(10, 570);
            cv::rectangle(design, cv::Rect(x, y, 9, 9), (i % 2) ? cv::Scalar(20, 20, 20) : cv::Scalar(235, 235, 235), cv::FILLED);
        }
        doodleFrontalWall(g, bare, K);
        g.setCaptureImage(bare, K);
        g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
        g.awaitFilterTargets();
        const float hw = 800.f / (2.0f * K[0]), hh = 600.f / (2.0f * K[1]);
        const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
        g.setDesignPlacement(place, hw, hh);
        if (giveCleanPhoto) registered = g.setCleanWallImage(bare);
        g.setChangePassEnabled(enable);
        live = bare.clone();
        // Paint the left half in a colour the design does NOT use: the pass cares about shape only.
        if (paintLeftHalf) live(cv::Rect(0, 0, 400, 600)).setTo(cv::Scalar(40, 200, 40));
        g.setLiveIntrinsics(K);
        g.setEvalSyncReloc(true, 1);
        for (int i = 0; i < 4; ++i) g.scheduleRelocCheck(live);
        long st[5];
        g.getPassStats(passes::kPassChange, st);
        judged = st[1]; seen = st[2];
    }
    ~ChangeRig() { g.setEvalSyncReloc(false, 1); g.destroy(); }
};
} // namespace

TEST(MobileGSTeleological, TheChangePassIsOffUntilTheSwitchIsOn) {
    MobileGS g;
    EXPECT_FALSE(g.changePassEnabled());
    ChangeRig rig; rig.build(/*enable=*/false, /*paint=*/true, /*clean=*/true);
    EXPECT_TRUE(rig.registered);
    EXPECT_EQ(0, rig.judged) << "the pass ran with its switch off";
}

TEST(MobileGSTeleological, TheChangePassCannotRunWithoutTheCleanWallPhoto) {
    ChangeRig rig; rig.build(/*enable=*/true, /*paint=*/true, /*clean=*/false);
    EXPECT_EQ(MobileGS::kCleanNone, rig.g.cleanWallStatus());
    EXPECT_EQ(0, rig.judged) << "the pass ran with no clean-wall photo";
}

TEST(MobileGSTeleological, ThePassSeesAPatchPaintedInAColourTheDesignDoesNotUse) {
    ChangeRig rig; rig.build(true, true, true);
    ASSERT_EQ(MobileGS::kRelocOk, rig.g.lastRelocReject());
    ASSERT_TRUE(rig.registered);
    std::fprintf(stderr, "change pass: judged %ld seen %ld\n", rig.judged, rig.seen);
    EXPECT_GT(rig.judged, 0);
    EXPECT_GT(rig.seen, 0) << "a whole patch painted, in the wrong colour, was not seen";
}

TEST(MobileGSTeleological, ThePassSeesNothingOnTheBareWall) {
    ChangeRig rig; rig.build(true, false, true);
    ASSERT_EQ(MobileGS::kRelocOk, rig.g.lastRelocReject());
    EXPECT_GT(rig.judged, 0);
    EXPECT_EQ(0, rig.seen) << "the unpainted wall looked like paint";
}

TEST(MobileGSTeleological, AClutterOfNonsenseFailsRegistrationAndTheStatusSaysSo) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    g.setCaptureImage(makeWall(800, 600, 0x51de), K);
    EXPECT_FALSE(g.setCleanWallImage(cv::Mat(600, 800, CV_8UC3, cv::Scalar(90, 90, 90))));
    EXPECT_EQ(MobileGS::kCleanFailed, g.cleanWallStatus());
    g.clearCleanWallImage();
    EXPECT_EQ(MobileGS::kCleanNone, g.cleanWallStatus());
    g.destroy();
}

TEST(MobileGSTeleological, ACleanWallPhotoGivenBeforeTheCapturePhotoWaitsForIt) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat wall = makeWall(800, 600, 0x51de);
    EXPECT_FALSE(g.setCleanWallImage(wall));
    EXPECT_EQ(MobileGS::kCleanPending, g.cleanWallStatus());
    g.setCaptureImage(wall, K);
    EXPECT_EQ(MobileGS::kCleanRegistered, g.cleanWallStatus());
    g.destroy();
}

// ---- CV preview ----------------------------------------------------------------------------------------

TEST(PassEvidence, EachPassHasItsOwnColour) {
    std::set<uint32_t> seen;
    for (int p = 0; p < passes::kPassCount; ++p) {
        const uint32_t c = passes::passRgb(p);
        EXPECT_EQ(0u, c >> 24) << "colour is packed 0xRRGGBB";
        EXPECT_TRUE(seen.insert(c).second) << "pass " << p << " shares a colour";
    }
}

TEST(MobileGSTeleological, TheCvPreviewDrawsEveryPassesTargetsInTheDesignsOwnPixels) {
    MobileGS g;
    g.initialize(0, 0);
    cv::Mat none;
    EXPECT_FALSE(g.renderCvPreview(none, 512)) << "no design, no preview";

    const cv::Mat full = makeWall(800, 600, 0x51de);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    doodleFrontalWall(g, full, K);
    g.setArtworkDoodle(full, nullptr, 0, 0, 0, nullptr, nullptr);
    g.awaitFilterTargets();

    cv::Mat rgba;
    ASSERT_TRUE(g.renderCvPreview(rgba, 400));
    EXPECT_EQ(CV_8UC4, rgba.type());
    EXPECT_EQ(400, rgba.cols) << "scaled so the long side is the cap";
    EXPECT_EQ(300, rgba.rows) << "aspect kept";
    std::vector<cv::Mat> ch; cv::split(rgba, ch);
    EXPECT_GT(cv::countNonZero(ch[3]), 50) << "nothing was drawn";

    float legend[3 * passes::kPassCount];
    g.getPassLegend(legend);
    EXPECT_GT(legend[3 * passes::kPassFeatures + 1], 0.0f) << "the features pass has targets";
    int filtersWithTargets = 0;
    for (int f = 0; f < designfilters::kCount; ++f)
        if (legend[3 * (passes::kPassFilterBase + f) + 1] > 0.0f) ++filtersWithTargets;
    EXPECT_EQ(g.readyFilterTargets(), filtersWithTargets);
    for (int p = 0; p < passes::kPassCount; ++p) {
        EXPECT_EQ((float)passes::passRgb(p), legend[3 * p]);
        EXPECT_LE(legend[3 * p + 2], legend[3 * p + 1]) << "more confirmed than targets, pass " << p;
    }
    g.destroy();
}

// A clean-wall photo taken from a little to one side registers, but its warp does not reach the whole
// capture photo: the margin it cannot reach must be no-data, not the nearest edge colour repeated.
TEST(MobileGSTeleological, TheUnsupportedMarginOfAShiftedCleanWallPhotoIsNoData) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat wall = makeWall(800, 600, 0x51de);
    g.setCaptureImage(wall, K);

    ASSERT_TRUE(g.setCleanWallImage(wall));
    const float same = MobileGSTestPeer::cleanWallSupportedFraction(g);
    EXPECT_GT(same, 0.95f) << "an identical photo is supported nearly everywhere (only the eroded border is not)";

    // The same wall seen 120 px to the left: its right-hand 120 px have nothing behind them.
    cv::Mat shifted(wall.size(), wall.type(), cv::Scalar(128, 128, 128));
    wall(cv::Rect(120, 0, 680, 600)).copyTo(shifted(cv::Rect(0, 0, 680, 600)));
    ASSERT_TRUE(g.setCleanWallImage(shifted)) << "a shifted photo of the same wall should still register";
    const float partial = MobileGSTestPeer::cleanWallSupportedFraction(g);
    EXPECT_LT(partial, 0.9f) << "the margin the warp cannot reach counted as supported";
    EXPECT_GT(partial, 0.6f);
    g.destroy();
}

// ---- Surface outline: the progress area ---------------------------------------------------------------
//
// Cells whose centre is on the wall but outside the outline leave the progress measure, like paper.
namespace {
float smokyProgressWithOutline(const float* outline, int nVerts) {
    MobileGS g;
    g.initialize(0, 0);
    const float K[4] = {700.f, 700.f, 400.f, 300.f};
    const cv::Mat bare = makeWall(800, 600, 0x51de);
    const cv::Mat design = makeSmokyFigure(800, 600);
    doodleFrontalWall(g, bare, K);
    g.setCaptureImage(bare, K);
    g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
    const float hw = 800.f / (2.0f * K[0]), hh = 600.f / (2.0f * K[1]);
    const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
    g.setDesignPlacement(place, hw, hh);
    if (outline) EXPECT_TRUE(g.setSurfaceOutline(outline, nVerts));
    cv::Mat live = bare.clone(), blur; cv::GaussianBlur(design, blur, cv::Size(0, 0), 1.5);
    for (int y = 0; y < live.rows; ++y) for (int x = 0; x < live.cols; ++x) {
        const float a = std::min(1.f, std::max(0.f, (150.f - blur.at<cv::Vec3b>(y, x)[0]) / 60.f));
        cv::Vec3b& px = live.at<cv::Vec3b>(y, x);
        for (int c = 0; c < 3; ++c) px[c] = (uchar)(px[c] * (1.f - a) + 20.f * a);
    }
    g.setLiveIntrinsics(K);
    g.setEvalSyncReloc(true, 1);
    for (int i = 0; i < 6; ++i) g.scheduleRelocCheck(live);
    const float p = g.getPaintingProgress();
    g.setEvalSyncReloc(false, 1);
    g.destroy();
    return p;
}
}

TEST(MobileGSTeleological, AnOutlineAroundThePaintedPartRaisesProgressAndOneAroundBareWallZeroesIt) {
    const float base = smokyProgressWithOutline(nullptr, 0);
    ASSERT_GT(base, 0.15f) << "the painted wall did not count";
    // Design u in [0.15, 0.75] (the figure) -> doodle-frame x in [-0.4, 0.29] (hw = 0.571), full height.
    const float around[12] = {-0.4f, -0.5f, 1.f,  0.29f, -0.5f, 1.f,  0.29f, 0.5f, 1.f,  -0.4f, 0.5f, 1.f};
    // The right strip (u in [0.88, 1.0]) holds no paint at all.
    const float bareStrip[12] = {0.46f, -0.5f, 1.f,  0.58f, -0.5f, 1.f,  0.58f, 0.5f, 1.f,  0.46f, 0.5f, 1.f};
    const float tight = smokyProgressWithOutline(around, 4);
    const float empty = smokyProgressWithOutline(bareStrip, 4);
    std::fprintf(stderr, "outline progress: none %.3f, around the figure %.3f, bare strip %.3f\n", base, tight, empty);
    EXPECT_GT(tight, 1.15f * base) << "cells off the surface still sat in the denominator";
    EXPECT_LT(empty, 0.5f * base) << "an outline with no paint inside must not report the whole design's progress";
}

// ---- Link guest views (observeGuestFrame) --------------------------------------------------------------

namespace {
// A host that registered a wall and a design but whose own camera has not looked since: everything painted
// comes from the guest.
struct GuestRig {
    MobileGS g;
    cv::Mat bare = makeWall(800, 600, 0x51de), design = makeWall(800, 600, 0xbeef), painted;
    float K[4] = {700.f, 700.f, 400.f, 300.f};
    GuestRig() {
        g.initialize(0, 0);
        doodleFrontalWall(g, bare, K);
        g.setCaptureImage(bare, K);
        g.setArtworkDoodle(design, nullptr, 0, 0, 0, nullptr, nullptr);
        const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
        g.setDesignPlacement(place, 800.f / (2.0f * K[0]), 600.f / (2.0f * K[1]));
        painted = bare.clone();
        const cv::Rect mid(150, 100, 500, 400);
        design(mid).copyTo(painted(mid));
    }
    ~GuestRig() { g.destroy(); }
};
} // namespace

TEST(MobileGSGuestView, AVerifiedViewAddsPaintAndMarksWithoutMovingTheHostsLockOrCounts) {
    GuestRig r;
    MobileGSTestPeer::setSelfGrow(r.g, true);
    const size_t wallPoints = MobileGSTestPeer::wallPointCount(r.g);
    const long seq = MobileGSTestPeer::pnpSeq(r.g);
    const auto corrob = MobileGSTestPeer::corroborated(r.g);
    for (int i = 0; i < 4; ++i) ASSERT_TRUE(r.g.observeGuestFrame(r.painted, r.K));
    EXPECT_GT(MobileGSTestPeer::paintedCells(r.g), 0) << "paint the guest saw was not logged";
    EXPECT_GT(r.g.getPaintingProgress(), 0.0f);
    EXPECT_GT(r.g.getPaintMarkCount(), 0) << "no design feature was recognised from the close view";
    EXPECT_EQ(seq, MobileGSTestPeer::pnpSeq(r.g)) << "a guest view published a host pose";
    EXPECT_EQ(wallPoints, MobileGSTestPeer::wallPointCount(r.g)) << "a guest view wrote into the wall set";
    EXPECT_EQ(corrob, MobileGSTestPeer::corroborated(r.g)) << "a guest view moved the host's feature counts";
}

TEST(MobileGSGuestView, AnotherWallIsRefusedAndChangesNothing) {
    GuestRig r;
    MobileGSTestPeer::setSelfGrow(r.g, true);
    const cv::Mat other = makeWall(800, 600, 0x7777);
    for (int i = 0; i < 4; ++i) EXPECT_FALSE(r.g.observeGuestFrame(other, r.K));
    EXPECT_FALSE(r.g.observeGuestFrame(cv::Mat(600, 800, CV_8UC3, cv::Scalar(128, 128, 128)), r.K));
    const float bad[4] = {0.f, 0.f, 400.f, 300.f};
    EXPECT_FALSE(r.g.observeGuestFrame(r.painted, bad));
    EXPECT_EQ(0, MobileGSTestPeer::paintedCells(r.g));
    EXPECT_EQ(0, r.g.getPaintMarkCount());
}

TEST(MobileGSGuestView, TheBareWallIsNotPaintAndOneViewIsNotEnough) {
    GuestRig r;
    for (int i = 0; i < 4; ++i) r.g.observeGuestFrame(r.bare, r.K);
    const int onBare = MobileGSTestPeer::paintedCells(r.g);
    GuestRig once;
    ASSERT_TRUE(once.g.observeGuestFrame(once.painted, once.K));
    EXPECT_EQ(0, MobileGSTestPeer::paintedCells(once.g)) << "one view latched a cell";
    for (int i = 0; i < 3; ++i) once.g.observeGuestFrame(once.painted, once.K);
    EXPECT_LE(onBare * 4, MobileGSTestPeer::paintedCells(once.g)) << "the bare wall counted like paint";
}

// The host's own camera outranks the guest: what it sees unpainted comes off, and stays off.
TEST(MobileGSGuestView, TheHostsOwnViewOverrulesTheGuestOnce) {
    GuestRig r;
    for (int i = 0; i < 4; ++i) r.g.observeGuestFrame(r.painted, r.K);
    const int claimed = MobileGSTestPeer::paintedCells(r.g);
    ASSERT_GT(claimed, 0);
    r.g.setLiveIntrinsics(r.K);
    r.g.setEvalSyncReloc(true, 1);
    for (int i = 0; i < 6; ++i) r.g.scheduleRelocCheck(r.bare);
    const int left = MobileGSTestPeer::paintedCells(r.g);
    EXPECT_LT(left * 4, claimed) << "the host's view did not overrule the guest";
    for (int i = 0; i < 4; ++i) r.g.observeGuestFrame(r.painted, r.K);
    EXPECT_LT(MobileGSTestPeer::paintedCells(r.g) * 2, claimed) << "the guest put back what the host overruled";
    r.g.setEvalSyncReloc(false, 1);
}

// Learning's "looks covered" hint reads the grid cell by cell: nothing without a placement, and off the
// outlined surface a cell is not judged, painted or not.
TEST(MobileGSPaintCells, NothingWithoutAPlacementAndNoVerdictOffTheSurface) {
    GuestRig r;
    const int n = MobileGSTestPeer::gridCells(r.g);
    ASSERT_GT(n, 0);
    MobileGSTestPeer::markCells(r.g, false, false);
    std::vector<uint8_t> cells = r.g.paintCells();
    ASSERT_EQ((size_t)n + 2, cells.size());
    EXPECT_EQ(n, (int)cells[0] * (int)cells[1]);
    EXPECT_EQ(0, (int)std::count(cells.begin() + 2, cells.end(), 2));
    EXPECT_GT((int)std::count(cells.begin() + 2, cells.end(), 1), 0);
    MobileGSTestPeer::markCells(r.g, true, false);
    cells = r.g.paintCells();
    EXPECT_EQ(0, (int)std::count(cells.begin() + 2, cells.end(), 1));
    const int judged = (int)std::count(cells.begin() + 2, cells.end(), 2);
    EXPECT_GT(judged, 0);

    // An outline round the left half only: the right half's cells are left alone.
    const float halfW = 800.f / (2.0f * r.K[0]), halfH = 600.f / (2.0f * r.K[1]);
    const float left[12] = {-halfW, -halfH, 1.f, 0.f, -halfH, 1.f, 0.f, halfH, 1.f, -halfW, halfH, 1.f};
    ASSERT_TRUE(r.g.setSurfaceOutline(left, 4));
    cells = r.g.paintCells();
    EXPECT_LT((int)std::count(cells.begin() + 2, cells.end(), 2), judged);

    r.g.setDesignPlacement(nullptr, 0.f, 0.f);
    EXPECT_TRUE(r.g.paintCells().empty());
}
