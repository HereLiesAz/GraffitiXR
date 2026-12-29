#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>
#include <opencv2/opencv.hpp>

/**
 * The picture ARCore's image tracking looks for (docs/TELEOLOGICAL_SLAM.md, "The ARCore image
 * target"): the capture photo flattened onto the wall plane, whose painted paint-grid cells are
 * replaced by what the live camera sees of them.
 *
 * All geometry is in the Doodle frame (the capture camera's, OpenCV convention: +x right, +y down,
 * +z forward). Pure: no engine state, no locks; the caller serialises access.
 */
namespace imagetarget {

/** Long side of the target in pixels, and the short side it is kept at or above. */
constexpr int kMaxSide = 640;
constexpr int kMinSide = 300;
/** Extra wall around the Doodle and the design, as a share of the longer side of their box. */
constexpr double kMargin = 0.10;
/** Two sightings of a cell this far apart must agree before its pixels are taken (a hand moves). */
constexpr long long kSettleMs = 1000;
/** Mean absolute difference (0-255) below which two sightings of a cell are the same picture. */
constexpr double kStableDiff = 14.0;
/** Mean absolute difference a settled sighting needs from what the target holds to replace it. */
constexpr double kChangeDiff = 8.0;

/**
 * Where the target lies on the wall. Target pixel (x, y) is the Doodle-frame point
 * origin + metresPerPixel * (x u + y v); u runs right and v down as the capture camera saw the wall,
 * and n = u x v points into the wall.
 */
struct Geometry {
    bool ok = false;
    cv::Vec3d origin, u, v, n;
    double metresPerPixel = 0.0;
    int width = 0, height = 0;

    /** Physical width of the picture, as ARCore is told it. */
    float widthMeters() const { return (float)(width * metresPerPixel); }

    cv::Vec3d pointAt(double x, double y) const { return origin + metresPerPixel * (x * u + y * v); }

    /** Target pixel of a Doodle-frame point, dropped onto the plane along its normal. */
    cv::Point2d pixelOf(const cv::Vec3d& p) const {
        const cv::Vec3d d = p - origin;
        return cv::Point2d(d.dot(u) / metresPerPixel, d.dot(v) / metresPerPixel);
    }

    /**
     * Column-major 4x4 Doodle-frame <- ARCore image frame. ARCore's AugmentedImage pose has its origin
     * at the picture's centre, +X to the picture's right, +Z down the picture and +Y out of it toward
     * the viewer; hence the columns u, -n, v and the centre.
     */
    void fpFromImage(float out[16]) const {
        const cv::Vec3d c = pointAt((width - 1) / 2.0, (height - 1) / 2.0);
        const cv::Vec3d cols[4] = {u, -n, v, c};
        for (int col = 0; col < 4; ++col) {
            for (int row = 0; row < 3; ++row) out[col * 4 + row] = (float)cols[col][row];
            out[col * 4 + 3] = col == 3 ? 1.0f : 0.0f;
        }
    }
};

/**
 * Plans the target: a rectangle on the plane fitted to [doodle], holding the Doodle's points and the
 * design's corners [design] (may be empty), cut to what the capture photo covers.
 */
inline Geometry plan(const std::vector<cv::Point3f>& doodle, const std::vector<cv::Point3f>& design,
                     cv::Size photo, const float K[4]) {
    Geometry g;
    if (doodle.size() < 6 || photo.width < 8 || photo.height < 8 || !(K[0] > 0) || !(K[1] > 0)) return g;
    cv::Mat data((int)doodle.size(), 3, CV_64F);
    for (int i = 0; i < data.rows; ++i) {
        data.at<double>(i, 0) = doodle[(size_t)i].x; data.at<double>(i, 1) = doodle[(size_t)i].y;
        data.at<double>(i, 2) = doodle[(size_t)i].z;
    }
    cv::PCA pca(data, cv::Mat(), cv::PCA::DATA_AS_ROW);
    cv::Vec3d n(pca.eigenvectors.at<double>(2, 0), pca.eigenvectors.at<double>(2, 1), pca.eigenvectors.at<double>(2, 2));
    const cv::Vec3d c(pca.mean.at<double>(0, 0), pca.mean.at<double>(0, 1), pca.mean.at<double>(0, 2));
    const double nn = cv::norm(n);
    if (!(nn > 1e-9)) return g;
    n /= nn;
    double dist = n.dot(c);
    if (dist < 0) { n = -n; dist = -dist; }
    if (!(dist > 1e-3)) return g;
    cv::Vec3d u = cv::Vec3d(1, 0, 0) - n[0] * n;
    if (cv::norm(u) < 0.2) u = cv::Vec3d(0, 0, -1) + n[2] * n;   // a wall seen nearly edge-on along x
    u /= cv::norm(u);
    const cv::Vec3d v = n.cross(u);

    auto planeCoords = [&](const cv::Vec3d& p) { return cv::Point2d((p - c).dot(u), (p - c).dot(v)); };
    double x0 = 1e300, y0 = 1e300, x1 = -1e300, y1 = -1e300;
    auto take = [&](const cv::Point2d& q) {
        x0 = std::min(x0, q.x); y0 = std::min(y0, q.y); x1 = std::max(x1, q.x); y1 = std::max(y1, q.y);
    };
    for (const auto& p : doodle) take(planeCoords(cv::Vec3d(p.x, p.y, p.z)));
    for (const auto& p : design) take(planeCoords(cv::Vec3d(p.x, p.y, p.z)));
    const double pad = kMargin * std::max(x1 - x0, y1 - y0);
    x0 -= pad; y0 -= pad; x1 += pad; y1 += pad;

    // Cut to the photo's footprint on the wall: outside it there are no pixels to put there.
    double px0 = 1e300, py0 = 1e300, px1 = -1e300, py1 = -1e300;
    bool footprint = true;
    for (int i = 0; i < 4 && footprint; ++i) {
        const double x = (i & 1) ? photo.width - 1 : 0, y = (i & 2) ? photo.height - 1 : 0;
        const cv::Vec3d ray((x - K[2]) / K[0], (y - K[3]) / K[1], 1.0);
        const double along = n.dot(ray);
        if (!(along > 0.05)) { footprint = false; break; }   // that corner looks past the wall
        const cv::Point2d q = planeCoords(ray * (dist / along));
        px0 = std::min(px0, q.x); py0 = std::min(py0, q.y); px1 = std::max(px1, q.x); py1 = std::max(py1, q.y);
    }
    if (footprint) { x0 = std::max(x0, px0); y0 = std::max(y0, py0); x1 = std::min(x1, px1); y1 = std::min(y1, py1); }
    const double w = x1 - x0, h = y1 - y0;
    if (!(w > 0.02) || !(h > 0.02)) return g;

    // No finer than the photo itself resolves, no longer than kMaxSide, no shorter than kMinSide.
    double mpp = std::max(std::max(w, h) / kMaxSide, dist / K[0]);
    mpp = std::min(mpp, std::min(w, h) / kMinSide);
    g.width = (int)std::lround(w / mpp);
    g.height = (int)std::lround(h / mpp);
    if (g.width < 8 || g.height < 8 || g.width > 4 * kMaxSide || g.height > 4 * kMaxSide) return g;
    g.metresPerPixel = mpp;
    g.u = u; g.v = v; g.n = n;
    g.origin = c + (x0 + 0.5 * mpp) * u + (y0 + 0.5 * mpp) * v;
    g.ok = true;
    return g;
}

/**
 * Homography image <- target for a camera [camFromFp] (column-major 4x4, OpenCV convention) with
 * intrinsics [K]. False when any corner of the target is at or behind that camera.
 */
inline bool imageFromTarget(const Geometry& g, const float camFromFp[16], const float K[4], cv::Matx33d& H) {
    const cv::Matx33d R(camFromFp[0], camFromFp[4], camFromFp[8],
                        camFromFp[1], camFromFp[5], camFromFp[9],
                        camFromFp[2], camFromFp[6], camFromFp[10]);
    const cv::Vec3d t(camFromFp[12], camFromFp[13], camFromFp[14]);
    for (int i = 0; i < 4; ++i) {
        const cv::Vec3d p = R * g.pointAt((i & 1) ? g.width - 1 : 0, (i & 2) ? g.height - 1 : 0) + t;
        if (!(p[2] > 1e-3)) return false;
    }
    const cv::Vec3d a = R * (g.u * g.metresPerPixel), b = R * (g.v * g.metresPerPixel), o = R * g.origin + t;
    const cv::Matx33d k(K[0], 0, K[2], 0, K[1], K[3], 0, 0, 1);
    H = k * cv::Matx33d(a[0], b[0], o[0], a[1], b[1], o[1], a[2], b[2], o[2]);
    return true;
}

/** One design cell as the composer is told of it on one trusted lock. */
struct Cell {
    std::vector<cv::Point2d> quad;   // target pixels, in order
    bool painted = false;            // the paint grid holds it painted
    bool seen = false;               // and this very frame saw paint there
};

/** The target's pixels: the flattened capture photo, and that photo with the painted cells refreshed. */
class Composer {
public:
    long long settleMs = kSettleMs;

    void reset() { mGeometry = Geometry(); mBase.release(); mLatest.release(); mPaint.release(); mCells.clear(); }

    /**
     * Flattens [photoRgb] onto the planned rectangle. False leaves the composer empty. [keepPaint] is for
     * a re-plan over the same photo and Doodle (the design moved): wall pixels already refreshed are
     * carried to where they now lie, instead of being lost until those cells are seen again.
     */
    bool build(const Geometry& g, const cv::Mat& photoRgb, const float K[4], bool keepPaint = false) {
        const Geometry old = mGeometry;
        const cv::Mat oldLatest = mLatest, oldPaint = mPaint;   // released below, not overwritten
        reset();
        static const float identity[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
        cv::Matx33d H;
        if (!g.ok || photoRgb.type() != CV_8UC3 || !imageFromTarget(g, identity, K, H)) return false;
        // Where the photo has nothing, its own mean: no invented edges beyond the photo's border.
        cv::warpPerspective(photoRgb, mBase, H, cv::Size(g.width, g.height), cv::INTER_LINEAR | cv::WARP_INVERSE_MAP,
                            cv::BORDER_CONSTANT, cv::mean(photoRgb));
        mGeometry = g;
        mLatest = mBase.clone();
        mPaint = cv::Mat::zeros(mBase.size(), CV_8U);
        if (keepPaint && old.ok) {
            // Both rectangles lie on one wall plane: new target pixel -> old target pixel is affine.
            const cv::Vec3d off = g.origin - old.origin;
            const double s = 1.0 / old.metresPerPixel, m = g.metresPerPixel * s;
            const cv::Matx23d A(m * g.u.dot(old.u), m * g.v.dot(old.u), off.dot(old.u) * s,
                                m * g.u.dot(old.v), m * g.v.dot(old.v), off.dot(old.v) * s);
            cv::Mat moved;
            cv::warpAffine(oldLatest, moved, A, mBase.size(), cv::INTER_LINEAR | cv::WARP_INVERSE_MAP);
            cv::warpAffine(oldPaint, mPaint, A, mBase.size(), cv::INTER_NEAREST | cv::WARP_INVERSE_MAP);
            moved.copyTo(mLatest, mPaint);
        }
        return true;
    }

    bool ready() const { return mGeometry.ok; }
    const Geometry& geometry() const { return mGeometry; }
    const cv::Mat& original() const { return mBase; }
    const cv::Mat& latest() const { return mLatest; }
    /** True when [latest] differs from [original]. */
    bool hasLatest() const { return !mPaint.empty() && cv::countNonZero(mPaint) > 0; }

    /**
     * Takes one TRUSTED lock: [frame] (RGB or RGBA) seen by [camFromFp]/[K]. A cell that is not painted
     * shows the capture photo; a painted cell seen twice alike, [settleMs] apart, takes the live
     * pixels, matched to the photo's exposure over the cells that are not painted. Returns whether
     * [latest] changed.
     */
    bool update(const cv::Mat& frame, const float camFromFp[16], const float K[4], const std::vector<Cell>& cells,
                long long nowMs) {
        if (!ready() || frame.empty()) return false;
        if (mCells.size() != cells.size()) mCells.assign(cells.size(), State());
        cv::Matx33d H;
        if (!imageFromTarget(mGeometry, camFromFp, K, H)) return false;
        cv::Mat rgb = frame;
        if (frame.channels() == 4) cv::cvtColor(frame, rgb, cv::COLOR_RGBA2RGB);
        else if (frame.channels() != 3) return false;
        const cv::Size size(mGeometry.width, mGeometry.height);
        cv::Mat warped, valid;
        cv::warpPerspective(rgb, warped, H, size, cv::INTER_LINEAR | cv::WARP_INVERSE_MAP, cv::BORDER_CONSTANT);
        cv::warpPerspective(cv::Mat(rgb.size(), CV_8U, cv::Scalar(255)), valid, H, size,
                            cv::INTER_NEAREST | cv::WARP_INVERSE_MAP, cv::BORDER_CONSTANT);
        const cv::Rect whole(0, 0, size.width, size.height);

        // Exposure: live against photo over the visible wall that no painted cell covers.
        cv::Mat bare = valid.clone();
        for (const Cell& c : cells) if (c.painted) fill(bare, c.quad, cv::Point(), 0);
        cv::Scalar gain(1, 1, 1);
        if (cv::countNonZero(bare) >= 500) {
            const cv::Scalar was = cv::mean(mBase, bare), now = cv::mean(warped, bare);
            for (int i = 0; i < 3; ++i) gain[i] = std::min(2.0, std::max(0.5, was[i] / std::max(1.0, now[i])));
        }

        bool changed = false;
        for (size_t i = 0; i < cells.size(); ++i) {
            const Cell& c = cells[i];
            State& s = mCells[i];
            const cv::Rect box = c.quad.size() >= 3 ? boundsOf(c.quad) : cv::Rect();
            const bool inside = box.area() > 0 && (box & whole) == box;
            if (!c.painted) {
                s.candidate.release();
                if (s.committed) {
                    cv::Mat mask = cv::Mat::zeros(box.size(), CV_8U);
                    fill(mask, c.quad, box.tl(), 255);
                    mBase(box).copyTo(mLatest(box), mask);
                    mPaint(box).setTo(0, mask);
                    s.committed = false;
                    changed = true;
                }
                continue;
            }
            if (!c.seen || !inside) { s.candidate.release(); continue; }
            cv::Mat mask = cv::Mat::zeros(box.size(), CV_8U);
            fill(mask, c.quad, box.tl(), 255);
            const int area = cv::countNonZero(mask);
            cv::Mat unseen;
            cv::subtract(mask, valid(box), unseen);
            if (area == 0 || cv::countNonZero(unseen) > area / 50) { s.candidate.release(); continue; }
            cv::Mat patch;
            cv::multiply(warped(box), gain, patch);
            if (s.candidate.size() != patch.size() || meanAbsDiff(patch, s.candidate, mask) > kStableDiff) {
                s.candidate = patch;
                s.since = nowMs;
                continue;
            }
            if (nowMs - s.since < settleMs) continue;
            if (meanAbsDiff(patch, mLatest(box), mask) > kChangeDiff) {
                patch.copyTo(mLatest(box), mask);
                mPaint(box).setTo(255, mask);
                s.committed = true;
                changed = true;
            }
            s.candidate = patch;
            s.since = nowMs;
        }
        return changed;
    }

private:
    struct State {
        cv::Mat candidate;
        long long since = 0;
        bool committed = false;
    };

    static cv::Rect boundsOf(const std::vector<cv::Point2d>& quad) {
        double x0 = 1e300, y0 = 1e300, x1 = -1e300, y1 = -1e300;
        for (const auto& p : quad) {
            x0 = std::min(x0, p.x); y0 = std::min(y0, p.y); x1 = std::max(x1, p.x); y1 = std::max(y1, p.y);
        }
        if (!(x1 - x0 < 1e5) || !(y1 - y0 < 1e5)) return cv::Rect();
        const int l = (int)std::floor(x0), t = (int)std::floor(y0);
        return cv::Rect(l, t, (int)std::ceil(x1) - l + 1, (int)std::ceil(y1) - t + 1);
    }

    static void fill(cv::Mat& mask, const std::vector<cv::Point2d>& quad, const cv::Point& offset, int value) {
        std::vector<cv::Point> pts;
        for (const auto& p : quad) pts.emplace_back((int)std::lround(p.x) - offset.x, (int)std::lround(p.y) - offset.y);
        if (pts.size() >= 3) cv::fillConvexPoly(mask, pts, cv::Scalar(value));
    }

    static double meanAbsDiff(const cv::Mat& a, const cv::Mat& b, const cv::Mat& mask) {
        cv::Mat d;
        cv::absdiff(a, b, d);
        const cv::Scalar m = cv::mean(d, mask);
        return (m[0] + m[1] + m[2]) / 3.0;
    }

    Geometry mGeometry;
    cv::Mat mBase, mLatest, mPaint;   // mPaint: where mLatest holds wall pixels rather than the photo
    std::vector<State> mCells;
};

}  // namespace imagetarget
