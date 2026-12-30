// Host tests for GravityPnP.h. The poses come from GL view matrices of an ARCore-like world (+Y up),
// and the up vectors from the same helpers production uses, so a flipped sign or a row/column swap in
// either helper makes the recovery tests fail.
#include <gtest/gtest.h>
#include <cmath>
#include <vector>
#include "GravityPnP.h"

namespace {

const double kK4[4] = {600.0, 600.0, 320.0, 240.0};

struct Camera {
    float view[16];        // column-major GL camera <- world
    cv::Matx33d R;         // OpenCV camera <- world
    cv::Vec3d t;
};

Camera lookAt(const cv::Vec3d& eye, const cv::Vec3d& target, double rollDeg) {
    cv::Vec3d f = target - eye;
    f *= 1.0 / cv::norm(f);
    cv::Vec3d r = f.cross(cv::Vec3d(0, 1, 0));
    r *= 1.0 / cv::norm(r);
    const cv::Vec3d u = r.cross(f);
    const double a = rollDeg * CV_PI / 180.0;
    const cv::Vec3d rr = r * std::cos(a) + u * std::sin(a);
    const cv::Vec3d ur = u * std::cos(a) - r * std::sin(a);
    const cv::Matx33d G(rr[0], rr[1], rr[2], ur[0], ur[1], ur[2], -f[0], -f[1], -f[2]);
    const cv::Vec3d tg = -(G * eye);
    Camera cam;
    for (int i = 0; i < 16; ++i) cam.view[i] = 0.0f;
    for (int row = 0; row < 3; ++row) {
        for (int c = 0; c < 3; ++c) cam.view[c * 4 + row] = (float)G(row, c);
        cam.view[12 + row] = (float)tg[row];
    }
    cam.view[15] = 1.0f;
    const cv::Matx33d flip(1, 0, 0, 0, -1, 0, 0, 0, -1);
    cam.R = flip * G;
    cam.t = flip * tg;
    return cam;
}

// Live camera <- doodle, where the doodle frame is the capture camera's.
struct Scene {
    Camera capture = lookAt(cv::Vec3d(0, 1.5, 0), cv::Vec3d(0.1, 1.3, -3), 0.0);
    Camera live;
    cv::Matx33d R;
    cv::Vec3d t;
    explicit Scene(const cv::Vec3d& eye = cv::Vec3d(0.9, 1.0, -0.4),
                   const cv::Vec3d& target = cv::Vec3d(-0.2, 1.7, -3), double rollDeg = 90.0)
        : live(lookAt(eye, target, rollDeg)) {
        R = live.R * capture.R.t();
        t = live.t - R * capture.t;
    }
    cv::Vec3d toDoodle(const cv::Vec3d& world) const { return capture.R * world + capture.t; }
    cv::Vec3d upDoodle() const { return gravitypnp::upFromGlView(capture.view); }
    cv::Vec3d upLive() const { return gravitypnp::upFromGlView(live.view); }
};

double angleDeg(const cv::Matx33d& a, const cv::Matx33d& b) {
    const double c = (cv::trace(a * b.t()) - 1.0) / 2.0;
    return std::acos(std::max(-1.0, std::min(1.0, c))) * 180.0 / CV_PI;
}

bool recovers(const Scene& s, const cv::Vec3d& upDoodle, const cv::Vec3d& upLive) {
    const cv::Vec3d X[2] = {s.toDoodle(cv::Vec3d(-0.7, 2.1, -3)), s.toDoodle(cv::Vec3d(0.8, 0.9, -2.9))};
    const cv::Vec3d f[2] = {s.R * X[0] + s.t, s.R * X[1] + s.t};
    cv::Matx33d R[2];
    cv::Vec3d t[2];
    const int n = gravitypnp::upright2p(X, f, upDoodle, upLive, R, t);
    for (int i = 0; i < n; ++i)
        if (angleDeg(R[i], s.R) < 0.05 && cv::norm(t[i] - s.t) < 1e-3) return true;
    return false;
}

}  // namespace

TEST(GravityPnP, UpFromAViewIsImageUpForALevelCameraAndTipsBackWhenItLooksDown) {
    const Camera level = lookAt(cv::Vec3d(0, 0, 0), cv::Vec3d(0, 0, -1), 0.0);
    const cv::Vec3d up = gravitypnp::upFromGlView(level.view);
    EXPECT_NEAR(up[0], 0.0, 1e-6);
    EXPECT_NEAR(up[1], -1.0, 1e-6);   // OpenCV's image y runs downward
    EXPECT_NEAR(up[2], 0.0, 1e-6);
    const Camera down = lookAt(cv::Vec3d(0, 0, 0), cv::Vec3d(0, -1, -1), 0.0);
    const cv::Vec3d upDown = gravitypnp::upFromGlView(down.view);
    EXPECT_LT(upDown[1], 0.0);
    EXPECT_LT(upDown[2], 0.0);        // up points back toward the viewer
}

TEST(GravityPnP, TheAttitudeAndTheViewGiveTheSameUp) {
    const Scene s;
    // East-North-Up <- ARCore world (x right, y up, z toward the viewer).
    const cv::Matx33d earthFromWorld(1, 0, 0, 0, 0, -1, 0, 1, 0);
    const cv::Matx33d earthFromCam = earthFromWorld * s.live.R.t();
    float r9[9];
    for (int i = 0; i < 9; ++i) r9[i] = (float)earthFromCam.val[i];
    EXPECT_LT(cv::norm(gravitypnp::upFromEarthRotation(r9) - s.upLive()), 1e-5);
}

TEST(GravityPnP, TwoPointsRecoverThePoseAcrossTiltsAndRolls) {
    for (double roll : {0.0, 90.0, -90.0, 180.0, 23.0}) {
        const Scene s(cv::Vec3d(0.9, 0.6, -0.4), cv::Vec3d(-0.2, 1.9, -3), roll);
        EXPECT_TRUE(recovers(s, s.upDoodle(), s.upLive())) << "roll " << roll;
    }
}

TEST(GravityPnP, AFlippedUpOnOneSideDoesNotRecoverThePose) {
    const Scene s;
    EXPECT_FALSE(recovers(s, -s.upDoodle(), s.upLive()));
    EXPECT_FALSE(recovers(s, s.upDoodle(), -s.upLive()));
    // Forgetting the GL -> OpenCV flip is the likeliest mistake.
    const cv::Vec3d glLive(s.live.view[4], s.live.view[5], s.live.view[6]);
    EXPECT_FALSE(recovers(s, s.upDoodle(), glLive));
}

TEST(GravityPnP, RansacSurvivesOutliersAndASmallGravityError) {
    const Scene s;
    cv::RNG rng((uint64_t)7);
    std::vector<cv::Point3f> obj;
    std::vector<cv::Point2f> img;
    const int good = 60, bad = 90;
    for (int i = 0; i < good + bad; ++i) {
        const cv::Vec3d world(rng.uniform(-1.3, 1.1), rng.uniform(0.7, 2.6), -3.0 + rng.uniform(-0.02, 0.02));
        const cv::Vec3d X = s.toDoodle(world);
        const cv::Vec3d q = s.R * X + s.t;
        obj.emplace_back((float)X[0], (float)X[1], (float)X[2]);
        if (i < good)
            img.emplace_back((float)(kK4[0] * q[0] / q[2] + kK4[2]), (float)(kK4[1] * q[1] / q[2] + kK4[3]));
        else
            img.emplace_back((float)rng.uniform(0.0, 640.0), (float)rng.uniform(0.0, 480.0));
    }
    // One degree of gravity error in the live frame.
    cv::Matx33d tilt;
    cv::Rodrigues(cv::Vec3d(CV_PI / 180.0, 0, 0), tilt);
    const gravitypnp::Pose p =
        gravitypnp::solveUpright(obj, img, kK4, s.upDoodle(), tilt * s.upLive(), 8.0);
    ASSERT_TRUE(p.ok);
    EXPECT_GE(p.explained, good - 2);
    cv::Matx33d R;
    cv::Rodrigues(p.rvec, R);
    EXPECT_LT(angleDeg(R, s.R), 0.3);
    const cv::Vec3d t(p.tvec.at<double>(0), p.tvec.at<double>(1), p.tvec.at<double>(2));
    EXPECT_LT(cv::norm(t - s.t), 0.03);
}

TEST(GravityPnP, UnknownGravityMeansNoHypothesis) {
    const std::vector<cv::Point3f> obj(10, cv::Point3f(0.f, 0.f, 2.f));
    const std::vector<cv::Point2f> img(10, cv::Point2f(320.f, 240.f));
    EXPECT_FALSE(gravitypnp::solveUpright(obj, img, kK4, cv::Vec3d(0, 0, 0), cv::Vec3d(0, -1, 0), 8.0).ok);
}

TEST(GravityPnP, MoreExplainedWinsAndATieGoesToTheLowerError) {
    gravitypnp::Pose a, b;
    a.ok = b.ok = true;
    a.explained = 10; a.meanErrPx = 3.0;
    b.explained = 9;  b.meanErrPx = 0.5;
    EXPECT_TRUE(gravitypnp::beats(a, b));
    EXPECT_FALSE(gravitypnp::beats(b, a));
    b.explained = 10;
    EXPECT_TRUE(gravitypnp::beats(b, a));
    a.ok = false;
    EXPECT_FALSE(gravitypnp::beats(a, b));
    EXPECT_TRUE(gravitypnp::beats(b, a));
}
