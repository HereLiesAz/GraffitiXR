// Host tests for the ARCore image target (TargetComposer.h): the pixel-to-doodle-frame transform, and
// the rules for what may overwrite the flattened capture photo.
#include <gtest/gtest.h>
#include <opencv2/opencv.hpp>
#include <cstring>
#include <jni.h>
#include "MobileGS.h"
#include "MobileGSTestPeer.h"
#include "TargetComposer.h"
#include "PixelCheck.h"

extern JavaVM* gJvm;

namespace {

const float kK[4] = {700.f, 700.f, 400.f, 300.f};
const float kIdentity[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};

cv::Mat texturedWall(int w, int h, uint64_t seed = 0x51de) {
    cv::RNG rng(seed);
    cv::Mat img(h, w, CV_8UC3, cv::Scalar(150, 150, 150));
    for (int i = 0; i < 400; ++i) {
        const int c = rng.uniform(0, 255);
        cv::rectangle(img, cv::Rect(rng.uniform(0, w - 30), rng.uniform(0, h - 30), rng.uniform(6, 30), rng.uniform(6, 30)),
                      cv::Scalar(c, 255 - c, (c * 7) % 255), cv::FILLED);
    }
    return img;
}

// Points on the plane n . X = d through the view's centre region.
std::vector<cv::Point3f> planePoints(const cv::Vec3d& n, double d) {
    std::vector<cv::Point3f> pts;
    for (int i = -3; i <= 3; ++i) for (int j = -3; j <= 3; ++j) {
        const cv::Vec3d ray(0.08 * i, 0.06 * j, 1.0);
        const cv::Vec3d p = ray * (d / n.dot(ray));
        pts.emplace_back((float)p[0], (float)p[1], (float)p[2]);
    }
    return pts;
}

cv::Vec3d transform(const float* m, const cv::Vec3d& p) {
    return cv::Vec3d(m[0] * p[0] + m[4] * p[1] + m[8] * p[2] + m[12],
                     m[1] * p[0] + m[5] * p[1] + m[9] * p[2] + m[13],
                     m[2] * p[0] + m[6] * p[1] + m[10] * p[2] + m[14]);
}

imagetarget::Cell cellAt(int x, int y, int side, bool painted, bool seen) {
    imagetarget::Cell c;
    c.quad = {{(double)x, (double)y}, {(double)x + side, (double)y}, {(double)x + side, (double)y + side},
              {(double)x, (double)y + side}};
    c.painted = painted;
    c.seen = seen;
    return c;
}

struct Frontal {
    cv::Mat wall = texturedWall(800, 600);
    imagetarget::Composer composer;
    Frontal() {
        composer.build(imagetarget::plan(planePoints({0, 0, 1}, 1.0), {}, wall.size(), kK), wall, kK);
    }
    cv::Point sourceOf(int x, int y) const {   // photo pixel behind target pixel (x, y)
        const cv::Vec3d p = composer.geometry().pointAt(x, y);
        return cv::Point((int)std::lround(kK[0] * p[0] / p[2] + kK[2]), (int)std::lround(kK[1] * p[1] / p[2] + kK[3]));
    }
    // The wall with a green patch over what target rect [r] shows.
    cv::Mat painted(const cv::Rect& r) const {
        cv::Mat live = wall.clone();
        cv::rectangle(live, sourceOf(r.x, r.y), sourceOf(r.x + r.width, r.y + r.height), cv::Scalar(30, 220, 30), cv::FILLED);
        return live;
    }
};

bool same(const cv::Mat& a, const cv::Mat& b) { return cv::norm(a, b, cv::NORM_INF) == 0; }

} // namespace

// An image-local point (ARCore's frame: origin at the centre, +X right, +Z down, +Y out of the picture)
// must land, through fpFromImage, on the wall point the photo shows at that pixel.
TEST(ImageTarget, ImagePoseFrameMapsOntoTheWallThePixelsShow) {
    cv::Vec3d n(0.45, -0.2, 0.87);
    n /= cv::norm(n);
    const double d = 1.2;
    const cv::Mat photo = texturedWall(800, 600);
    const imagetarget::Geometry g = imagetarget::plan(planePoints(n, d), {}, photo.size(), kK);
    ASSERT_TRUE(g.ok);
    EXPECT_GE(std::min(g.width, g.height), 299);
    imagetarget::Composer composer;
    ASSERT_TRUE(composer.build(g, photo, kK));
    float m[16];
    g.fpFromImage(m);
    const cv::Vec3d x(m[0], m[1], m[2]), y(m[4], m[5], m[6]), z(m[8], m[9], m[10]);
    EXPECT_NEAR(1.0, x.cross(y).dot(z), 1e-5) << "a proper rotation";
    EXPECT_GT(x[0], 0.5) << "+X runs right in the capture";
    EXPECT_GT(z[1], 0.5) << "+Z runs down the picture";
    EXPECT_LT(y.dot(n), -0.99) << "+Y comes out of the wall toward the viewer";
    for (const cv::Point px : {cv::Point(g.width / 4, g.height / 4), cv::Point(g.width / 2, g.height * 3 / 4),
                               cv::Point(g.width * 3 / 4, g.height / 2)}) {
        const cv::Vec3d local((px.x - (g.width - 1) / 2.0) * g.metresPerPixel, 0.0,
                              (px.y - (g.height - 1) / 2.0) * g.metresPerPixel);
        const cv::Vec3d p = transform(m, local);
        EXPECT_NEAR(d, n.dot(p), 1e-4) << "on the wall plane";
        cv::Mat at;
        cv::getRectSubPix(photo, cv::Size(1, 1),
                          cv::Point2f((float)(kK[0] * p[0] / p[2] + kK[2]), (float)(kK[1] * p[1] / p[2] + kK[3])), at);
        for (int c = 0; c < 3; ++c)
            EXPECT_NEAR(at.at<cv::Vec3b>(0, 0)[c], composer.original().at<cv::Vec3b>(px)[c], 8);
    }
}

TEST(ImageTarget, OnlyASeenPaintedCellThatHoldsStillTakesLivePixels) {
    Frontal f;
    ASSERT_TRUE(f.composer.ready());
    f.composer.settleMs = 1000;
    const cv::Rect r(80, 80, 60, 60);
    const cv::Mat live = f.painted(r);
    const auto cells = [&](bool painted, bool seen) { return std::vector<imagetarget::Cell>{cellAt(r.x, r.y, r.width, painted, seen)}; };
    // Unpainted, or painted but not seen on this frame: the photo stays.
    for (long long t : {0, 2000, 4000}) EXPECT_FALSE(f.composer.update(live, kIdentity, kK, cells(false, false), t));
    for (long long t : {0, 2000, 4000}) EXPECT_FALSE(f.composer.update(live, kIdentity, kK, cells(true, false), t));
    EXPECT_TRUE(same(f.composer.latest(), f.composer.original()));
    // Seen: not on the first sighting, nor before it has held still long enough.
    EXPECT_FALSE(f.composer.update(live, kIdentity, kK, cells(true, true), 10000));
    EXPECT_FALSE(f.composer.update(live, kIdentity, kK, cells(true, true), 10500));
    EXPECT_TRUE(f.composer.update(live, kIdentity, kK, cells(true, true), 11100));
    EXPECT_TRUE(f.composer.hasLatest());
    const cv::Vec3b mid = f.composer.latest().at<cv::Vec3b>(r.y + 30, r.x + 30);
    EXPECT_GT(mid[1], 180);
    EXPECT_LT(mid[0], 80);
    cv::Mat outside = f.composer.latest().clone();
    f.composer.original()(cv::Rect(r.x, r.y, r.width + 1, r.height + 1)).copyTo(outside(cv::Rect(r.x, r.y, r.width + 1, r.height + 1)));
    EXPECT_TRUE(same(outside, f.composer.original())) << "nothing outside the painted cell changed";
    // The same picture again changes nothing; the cell reading unpainted puts the photo back.
    EXPECT_FALSE(f.composer.update(live, kIdentity, kK, cells(true, true), 13000));
    EXPECT_TRUE(f.composer.update(f.wall, kIdentity, kK, cells(false, false), 14000));
    EXPECT_TRUE(same(f.composer.latest(), f.composer.original()));
    EXPECT_FALSE(f.composer.hasLatest());
}

TEST(ImageTarget, AHandMovingAcrossAPaintedCellIsNotTaken) {
    Frontal f;
    f.composer.settleMs = 1000;
    const cv::Rect r(80, 80, 60, 60);
    const std::vector<imagetarget::Cell> cells = {cellAt(r.x, r.y, r.width, true, true)};
    for (int i = 0; i < 6; ++i) {
        const cv::Rect hand(r.x - 20 + 15 * i, r.y, 30, 60);
        EXPECT_FALSE(f.composer.update(f.painted(hand), kIdentity, kK, cells, 1500LL * i));
    }
    EXPECT_TRUE(same(f.composer.latest(), f.composer.original()));
}

namespace {
// A Doodle of a frontal wall 1 m away with its capture photo and a registered design over it.
struct EngineRig {
    MobileGS g;
    cv::Mat bare = texturedWall(800, 600);
    EngineRig() {
        g.initialize(0, 0);
        std::vector<uint16_t> depth(200 * 150, 1000);
        g.generateDoodle(bare, cv::Mat(), reinterpret_cast<const uint8_t*>(depth.data()), 200, 150,
                         200 * (int)sizeof(uint16_t), kK, kIdentity);
    }
    void design() {
        g.setArtworkDoodle(texturedWall(800, 600, 0x7777), nullptr, 0, 0, 0, nullptr, nullptr);
        g.awaitFilterTargets();
        const float place[16] = {1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0.0f, 0.0f, 1.0f, 1};
        g.setDesignPlacement(place, 800.f / (2.0f * kK[0]), 600.f / (2.0f * kK[1]));
    }
    ~EngineRig() { g.destroy(); }
};

int32_t headerInt(const std::vector<uint8_t>& blob, int i) {
    int32_t v;
    std::memcpy(&v, blob.data() + 4 * i, 4);
    return v;
}
} // namespace

// The design moving re-plans the rectangle; wall already refreshed must survive where it now lies.
TEST(ImageTarget, ReplanningKeepsTheRefreshedPaint) {
    Frontal f;
    const cv::Rect r(120, 100, 40, 40);
    const cv::Mat live = f.painted(r);
    const std::vector<imagetarget::Cell> cells = {cellAt(r.x, r.y, r.width, true, true)};
    f.composer.update(live, kIdentity, kK, cells, 0);
    ASSERT_TRUE(f.composer.update(live, kIdentity, kK, cells, imagetarget::kSettleMs + 1));
    const cv::Vec3d spot = f.composer.geometry().pointAt(r.x + 20, r.y + 20);

    const std::vector<cv::Point3f> design = {{-0.9f, -0.2f, 1.f}, {0.2f, 0.2f, 1.f}};
    const imagetarget::Geometry moved = imagetarget::plan(planePoints({0, 0, 1}, 1.0), design, f.wall.size(), kK);
    ASSERT_TRUE(f.composer.build(moved, f.wall, kK, true));
    ASSERT_TRUE(f.composer.hasLatest());
    const cv::Vec3d off = spot - moved.origin;
    const cv::Point at((int)std::lround(off.dot(moved.u) / moved.metresPerPixel),
                       (int)std::lround(off.dot(moved.v) / moved.metresPerPixel));
    EXPECT_GT(f.composer.latest().at<cv::Vec3b>(at)[1], 190);   // the green paint, at the same wall point

    ASSERT_TRUE(f.composer.build(moved, f.wall, kK));
    EXPECT_FALSE(f.composer.hasLatest());
}

// Measures the pixel check: the right pose against wrong ones, other light, another wall, and paint.
TEST(PixelCheck, TellsARightPoseFromAWrongOne) {
    Frontal f;
    const auto& g = f.composer.geometry();
    auto run = [&](const cv::Mat& live, float dx, const std::vector<imagetarget::Cell>& cells = {}) {
        float pose[16];
        std::memcpy(pose, kIdentity, sizeof(pose));
        pose[12] = dx;   // metres the claimed pose is out by, at 1 m
        const pixelcheck::Result r = pixelcheck::compare(g, f.composer.original(), live, pose, kK, cells);
        std::printf("  dx=%.3f tiles=%d score=%.3f\n", dx, r.tiles, r.score);
        return r;
    };
    cv::RNG rng(7);
    cv::Mat noisy, noise(f.wall.size(), CV_16SC3);
    rng.fill(noise, cv::RNG::NORMAL, 0, 8);
    cv::add(f.wall, noise, noisy, cv::noArray(), CV_8U);
    cv::Mat dim;
    noisy.convertTo(dim, -1, 0.45, 20);
    cv::Mat shadowed = dim.clone();
    cv::Mat half = shadowed(cv::Rect(0, 0, shadowed.cols / 2, shadowed.rows));
    half *= 0.6;

    for (const cv::Mat& live : {f.wall, noisy, dim, shadowed}) {
        const auto right = run(live, 0.f);
        ASSERT_TRUE(right.measured());
        EXPECT_GT(right.score, 0.8f);
    }
    EXPECT_GT(run(f.wall, 0.003f).score, 0.6f);    // a good lock is a few millimetres out
    EXPECT_LT(run(f.wall, 0.05f).score, 0.3f);
    EXPECT_LT(run(f.wall, 0.2f).score, 0.3f);
    EXPECT_LT(run(texturedWall(800, 600, 99), 0.f).score, 0.3f);

    // Paint over the middle: ignored when the grid says so, and the verdict still stands.
    const cv::Rect r(g.width / 4, g.height / 4, g.width / 2, g.height / 2);
    imagetarget::Cell cell = cellAt(r.x, r.y, 0, true, true);
    cell.quad = {{(double)r.x, (double)r.y}, {(double)r.br().x, (double)r.y}, {(double)r.br().x, (double)r.br().y},
                 {(double)r.x, (double)r.br().y}};
    EXPECT_GT(run(f.painted(r), 0.f, {cell}).score, 0.8f);

    // Painted everywhere, or a bare flat wall now: no verdict, or a failing one, never a pass.
    imagetarget::Cell all = cell;
    all.quad = {{0, 0}, {(double)g.width, 0}, {(double)g.width, (double)g.height}, {0, (double)g.height}};
    EXPECT_FALSE(run(f.wall, 0.f, {all}).measured());
    EXPECT_LT(run(cv::Mat(f.wall.size(), CV_8UC3, cv::Scalar(150, 150, 150)), 0.f).score, 0.3f);
}

TEST(MobileGSImageTarget, ThereIsATargetOnlyWithTheCapturePhotoOfThisDoodle) {
    EngineRig rig;
    EXPECT_EQ(0, rig.g.imageTargetRevision());
    EXPECT_TRUE(rig.g.exportImageTarget().empty());
    rig.g.setCaptureImage(rig.bare, kK);
    const int revision = rig.g.imageTargetRevision();
    ASSERT_GT(revision, 0);
    EXPECT_EQ(revision, rig.g.imageTargetRevision()) << "unchanged inputs keep the revision";
    const std::vector<uint8_t> blob = rig.g.exportImageTarget();
    const int w = headerInt(blob, 1), h = headerInt(blob, 2);
    EXPECT_EQ(revision, headerInt(blob, 0));
    EXPECT_EQ(0, headerInt(blob, 3)) << "nothing painted: only the original";
    EXPECT_EQ((size_t)(16 + 8 + 4 + 64) + (size_t)w * h * 4, blob.size());
    // Another wall's Doodle must not be shown the old photo.
    std::vector<cv::Point3f> other = planePoints({0, 0, 1}, 2.0);
    rig.g.restoreWallDoodle(cv::Mat((int)other.size(), 32, CV_8U, cv::Scalar(3)), other);
    EXPECT_EQ(0, rig.g.imageTargetRevision());
}

TEST(MobileGSImageTarget, OnlyALockThatPassesTheGrowGateWritesTheTarget) {
    EngineRig rig;
    rig.g.setCaptureImage(rig.bare, kK);
    rig.design();
    MobileGSTestPeer::setImageTargetSettleMs(rig.g, 0);
    const int revision = rig.g.imageTargetRevision();
    ASSERT_GT(revision, 0);
    cv::Mat live = rig.bare.clone();
    live(cv::Rect(0, 0, 400, 600)).setTo(cv::Scalar(40, 200, 40));
    MobileGSTestPeer::markCells(rig.g, true, true);
    // Weak ratio, tiny lock, clustered inliers, unmeasured spread.
    for (int i = 0; i < 3; ++i) {
        MobileGSTestPeer::updateImageTarget(rig.g, live, kIdentity, kK, 15, 100, 0.5f);
        MobileGSTestPeer::updateImageTarget(rig.g, live, kIdentity, kK, 8, 8, 0.5f);
        MobileGSTestPeer::updateImageTarget(rig.g, live, kIdentity, kK, 100, 100, 0.01f);
        MobileGSTestPeer::updateImageTarget(rig.g, live, kIdentity, kK, 100, 100, -1.0f);
    }
    EXPECT_EQ(revision, rig.g.imageTargetRevision());
    for (int i = 0; i < 2; ++i) MobileGSTestPeer::updateImageTarget(rig.g, live, kIdentity, kK, 40, 50, 0.3f);
    EXPECT_GT(rig.g.imageTargetRevision(), revision);
    const std::vector<uint8_t> blob = rig.g.exportImageTarget();
    EXPECT_EQ(1, headerInt(blob, 3));
}

// The whole path: relocalization locks, the change pass latches the painted half, the target takes it.
TEST(MobileGSImageTarget, PaintSeenThroughRelocalizationReachesTheTarget) {
    EngineRig rig;
    rig.g.setCaptureImage(rig.bare, kK);
    rig.design();
    ASSERT_TRUE(rig.g.setCleanWallImage(rig.bare));
    rig.g.setChangePassEnabled(true);
    MobileGSTestPeer::setImageTargetSettleMs(rig.g, 0);
    const int revision = rig.g.imageTargetRevision();
    cv::Mat live = rig.bare.clone();
    live(cv::Rect(0, 0, 300, 600)).setTo(cv::Scalar(40, 200, 40));
    rig.g.setLiveIntrinsics(kK);
    rig.g.setEvalSyncReloc(true, 1);
    for (int i = 0; i < 8; ++i) rig.g.scheduleRelocCheck(live);
    rig.g.setEvalSyncReloc(false, 1);
    ASSERT_EQ(MobileGS::kRelocOk, rig.g.lastRelocReject());
    ASSERT_GT(MobileGSTestPeer::paintedCells(rig.g), 0);
    EXPECT_GT(rig.g.imageTargetRevision(), revision);
    EXPECT_EQ(1, headerInt(rig.g.exportImageTarget(), 3));
}
