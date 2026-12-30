// Extra pose hypotheses for wall relocalization: a gravity-aware ("upright") two-point solver with its
// own RANSAC, and the rule that picks between it and OpenCV's solvers. Pure functions, header-only;
// host tests in core/nativebridge/src/test/cpp/GravityPnPTest.cpp.
//
// Conventions, used throughout:
//   * a pose is camera <- object: X_cam = R * X_obj + t;
//   * cameras are OpenCV cameras (x right, y down, z forward) of the display-upright image;
//   * "up" is the unit vector pointing AGAINST gravity, written in the named frame's axes.
#pragma once

#include <opencv2/core.hpp>
#include <opencv2/geometry.hpp>
#include <opencv2/calib3d.hpp>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <limits>
#include <vector>

namespace gravitypnp {

/** One candidate pose and how much of the correspondence set it explains (see score). */
struct Pose {
    bool ok = false;
    cv::Mat rvec, tvec;          //!< CV_64F 3x1, camera <- object
    std::vector<int> inliers;    //!< indices into the correspondences
    int explained = 0;           //!< correspondences the FINAL pose reprojects within the threshold
    double meanErrPx = std::numeric_limits<double>::infinity();   //!< over those
};

constexpr int kMinGravityInliers = 6;       //!< the relocalizer's own floor: fewer is not a hypothesis
constexpr int kMaxIterations = 1000;
constexpr int kMinIterations = 100;
constexpr double kConfidence = 0.995;
constexpr double kLooseFactor = 2.0;        //!< hypothesis threshold, to tolerate a small gravity error

/**
 * Up in the OpenCV camera's axes from a column-major GL view matrix (GL camera <- world) of a
 * gravity-aligned world with +Y up (ARCore). World up in GL camera axes is the rotation's second
 * column; OpenCV's camera is GL's with y and z negated.
 */
inline cv::Vec3d upFromGlView(const float* view16) {
    return cv::Vec3d(view16[4], -view16[5], -view16[6]);
}

/**
 * Up in frame F from a row-major earth <- F rotation (East-North-Up, +Z up): R^T (0,0,1), the third
 * row. For the camera attitude (earth <- OpenCV camera) and the earth-frame record (earth <- doodle).
 */
inline cv::Vec3d upFromEarthRotation(const float* earthFromF9) {
    return cv::Vec3d(earthFromF9[6], earthFromF9[7], earthFromF9[8]);
}

inline bool normalizeUnit(cv::Vec3d& v) {
    const double n = cv::norm(v);
    if (!std::isfinite(n) || !(n > 1e-9)) return false;
    v *= 1.0 / n;
    return true;
}

/** A proper rotation taking the unit vector [u] to (0,0,1): rows b1, u x b1, u. */
inline cv::Matx33d rotationToZ(const cv::Vec3d& u) {
    const cv::Vec3d helper = std::abs(u[0]) < 0.8 ? cv::Vec3d(1, 0, 0) : cv::Vec3d(0, 1, 0);
    cv::Vec3d b1 = helper - u * helper.dot(u);
    b1 *= 1.0 / cv::norm(b1);
    const cv::Vec3d b2 = u.cross(b1);
    return cv::Matx33d(b1[0], b1[1], b1[2],
                       b2[0], b2[1], b2[2],
                       u[0], u[1], u[2]);
}

/**
 * Absolute pose from TWO correspondences when up is known in both frames: R upObj = upCam leaves only
 * the yaw about gravity, so R = Ac^T Rz(yaw) Ad with Ad, Ac taking each frame's up to z. Each ray gives
 * two equations linear in (cos, sin, t); the one-dimensional solution space is cut by cos^2+sin^2 = 1.
 * [f] are viewing rays in the camera (any length). Returns the number of poses (0..2) with both points
 * in front of the camera.
 */
inline int upright2p(const cv::Vec3d X[2], const cv::Vec3d f[2], cv::Vec3d upObj, cv::Vec3d upCam,
                     cv::Matx33d R[2], cv::Vec3d t[2]) {
    if (!normalizeUnit(upObj) || !normalizeUnit(upCam)) return 0;
    const cv::Matx33d Ad = rotationToZ(upObj), Ac = rotationToZ(upCam);
    double m[20], rhs[4];
    for (int i = 0; i < 2; ++i) {
        const cv::Vec3d p = Ad * X[i];
        cv::Vec3d ray = Ac * f[i];
        if (!normalizeUnit(ray)) return 0;
        const cv::Matx33d B = rotationToZ(ray);   // rows 0 and 1 are perpendicular to the ray
        for (int k = 0; k < 2; ++k) {
            // n . (Rz p + t) = 0
            const cv::Vec3d n(B(k, 0), B(k, 1), B(k, 2));
            double* row = m + (i * 2 + k) * 5;
            row[0] = n[0] * p[0] + n[1] * p[1];
            row[1] = n[1] * p[0] - n[0] * p[1];
            row[2] = n[0];
            row[3] = n[1];
            row[4] = n[2];
            rhs[i * 2 + k] = -n[2] * p[2];
        }
    }
    const cv::Mat M(4, 5, CV_64F, m), b(4, 1, CV_64F, rhs);
    cv::Mat w, u, vt;
    cv::SVD::compute(M, w, u, vt, cv::SVD::FULL_UV);
    if (!(w.at<double>(3) > 1e-9 * w.at<double>(0))) return 0;   // degenerate pair
    double p0[5] = {0, 0, 0, 0, 0}, dir[5];
    for (int k = 0; k < 4; ++k) {
        const double coef = u.col(k).dot(b) / w.at<double>(k);
        for (int j = 0; j < 5; ++j) p0[j] += coef * vt.at<double>(k, j);
    }
    for (int j = 0; j < 5; ++j) dir[j] = vt.at<double>(4, j);

    const double qa = dir[0] * dir[0] + dir[1] * dir[1];
    const double qb = 2.0 * (p0[0] * dir[0] + p0[1] * dir[1]);
    const double qc = p0[0] * p0[0] + p0[1] * p0[1] - 1.0;
    double alphas[2];
    int roots = 0;
    if (qa < 1e-12) {
        if (std::abs(qc) < 1e-3) alphas[roots++] = 0.0;
    } else {
        double disc = qb * qb - 4.0 * qa * qc;
        if (disc < -1e-6) return 0;
        disc = std::sqrt(std::max(0.0, disc));
        alphas[roots++] = (-qb + disc) / (2.0 * qa);
        if (disc > 0.0) alphas[roots++] = (-qb - disc) / (2.0 * qa);
    }
    int count = 0;
    for (int s = 0; s < roots; ++s) {
        double c = p0[0] + alphas[s] * dir[0], sn = p0[1] + alphas[s] * dir[1];
        const double len = std::sqrt(c * c + sn * sn);
        if (!(len > 1e-9)) continue;
        c /= len; sn /= len;
        const cv::Matx33d Rz(c, -sn, 0, sn, c, 0, 0, 0, 1);
        const cv::Vec3d tr(p0[2] + alphas[s] * dir[2], p0[3] + alphas[s] * dir[3], p0[4] + alphas[s] * dir[4]);
        const cv::Matx33d Rs = Ac.t() * Rz * Ad;
        const cv::Vec3d ts = Ac.t() * tr;
        const cv::Vec3d q0 = Rs * X[0] + ts, q1 = Rs * X[1] + ts;
        if (!(q0.dot(f[0]) > 0.0) || !(q1.dot(f[1]) > 0.0)) continue;
        R[count] = Rs; t[count] = ts;
        ++count;
    }
    return count;
}

/** The correspondences (R, t) reprojects within [px] and in front of the camera; [errSum] over them. */
inline std::vector<int> inliersOf(const cv::Matx33d& R, const cv::Vec3d& t,
                                  const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                                  const double K4[4], double px, double& errSum) {
    std::vector<int> in;
    errSum = 0.0;
    const size_t n = std::min(obj.size(), img.size());
    for (size_t i = 0; i < n; ++i) {
        const cv::Vec3d q = R * cv::Vec3d(obj[i].x, obj[i].y, obj[i].z) + t;
        if (!(q[2] > 1e-6)) continue;
        const double e = std::hypot(K4[0] * q[0] / q[2] + K4[2] - img[i].x,
                                    K4[1] * q[1] / q[2] + K4[3] - img[i].y);
        if (!(e <= px)) continue;
        in.push_back((int)i);
        errSum += e;
    }
    return in;
}

inline std::vector<int> inliersOfRvec(const cv::Mat& rvec, const cv::Mat& tvec,
                                      const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                                      const double K4[4], double px, double& errSum) {
    cv::Mat Rm;
    cv::Rodrigues(rvec, Rm);
    const cv::Matx33d R = (cv::Matx33d)Rm;
    const cv::Vec3d t(tvec.at<double>(0), tvec.at<double>(1), tvec.at<double>(2));
    return inliersOf(R, t, obj, img, K4, px, errSum);
}

/** Fills [p].explained / meanErrPx the same way for every candidate, whatever solved it. */
inline void score(Pose& p, const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                  const double K4[4], double px) {
    p.explained = 0;
    p.meanErrPx = std::numeric_limits<double>::infinity();
    if (!p.ok) return;
    double sum = 0.0;
    p.explained = (int)inliersOfRvec(p.rvec, p.tvec, obj, img, K4, px, sum).size();
    if (p.explained > 0) p.meanErrPx = sum / p.explained;
}

/** More correspondences explained wins; a tie goes to the lower reprojection error. */
inline bool beats(const Pose& a, const Pose& b) {
    if (!a.ok) return false;
    if (!b.ok) return true;
    if (a.explained != b.explained) return a.explained > b.explained;
    return a.meanErrPx < b.meanErrPx;
}

/** One two-point hypothesis and its support at the loose threshold. */
struct Hypothesis {
    cv::Matx33d R = cv::Matx33d::eye();
    cv::Vec3d t = cv::Vec3d(0, 0, 0);
    int count = 0;
    double err = std::numeric_limits<double>::infinity();
};

/** What solveUpright requires before it samples; normalizes both up vectors. */
inline bool uprightInputsOk(const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                            const double K4[4], cv::Vec3d& upObj, cv::Vec3d& upCam) {
    if ((int)obj.size() < kMinGravityInliers || img.size() != obj.size()) return false;
    return K4[0] > 0.0 && K4[1] > 0.0 && normalizeUnit(upObj) && normalizeUnit(upCam);
}

/** Folds correspondences (i, j)'s solutions into [best]: more support wins, a tie the lower error. */
inline void tryPair(int i, int j, const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                    const double K4[4], const cv::Vec3d& upObj, const cv::Vec3d& upCam, double px,
                    Hypothesis& best) {
    const cv::Vec3d X[2] = {cv::Vec3d(obj[i].x, obj[i].y, obj[i].z), cv::Vec3d(obj[j].x, obj[j].y, obj[j].z)};
    if (cv::norm(X[0] - X[1]) < 1e-6) return;
    const cv::Vec3d f[2] = {cv::Vec3d((img[i].x - K4[2]) / K4[0], (img[i].y - K4[3]) / K4[1], 1.0),
                            cv::Vec3d((img[j].x - K4[2]) / K4[0], (img[j].y - K4[3]) / K4[1], 1.0)};
    cv::Matx33d R[2];
    cv::Vec3d t[2];
    const int solutions = upright2p(X, f, upObj, upCam, R, t);
    for (int s = 0; s < solutions; ++s) {
        double sum = 0.0;
        const int count = (int)inliersOf(R[s], t[s], obj, img, K4, px * kLooseFactor, sum).size();
        if (count > best.count || (count == best.count && sum < best.err)) {
            best.count = count; best.err = sum; best.R = R[s]; best.t = t[s];
        }
    }
}

/** RANSAC over upright2p on the CPU. Deterministic (its own seeded generator). */
inline Hypothesis searchUpright(const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                                const double K4[4], const cv::Vec3d& upObj, const cv::Vec3d& upCam, double px) {
    const int n = (int)obj.size();
    cv::RNG rng((uint64_t)0x5eed);
    Hypothesis best;
    int needed = kMaxIterations;
    for (int it = 0; it < needed; ++it) {
        const int i = rng.uniform(0, n), j = rng.uniform(0, n);
        if (i == j) continue;
        const int before = best.count;
        tryPair(i, j, obj, img, K4, upObj, upCam, px, best);
        const double w = (double)best.count / (double)n;
        if (best.count != before && w > 0.0) {
            const double k = std::log(1.0 - kConfidence) / std::log(1.0 - std::min(w * w, 0.999999));
            if (k < (double)kMaxIterations) needed = std::max(kMinIterations, (int)std::ceil(k));
        }
    }
    return best;
}

/**
 * The winning hypothesis refined in full 6-DoF on its inliers, so a small error in either up vector does
 * not stay in the pose. [px] is the final inlier threshold, the same as the other solvers'. Not ok with
 * fewer than kMinGravityInliers.
 */
inline Pose refineUpright(const Hypothesis& best, const std::vector<cv::Point3f>& obj,
                          const std::vector<cv::Point2f>& img, const double K4[4], double px) {
    Pose out;
    if (best.count < kMinGravityInliers) return out;

    cv::Mat rvec;
    cv::Rodrigues(best.R, rvec);
    // No `Mat_ << a, b, c` here: the pinned OpenCV 5 build does not provide that operator.
    cv::Mat tvec(3, 1, CV_64F);
    for (int i = 0; i < 3; ++i) tvec.at<double>(i, 0) = best.t[i];
    const cv::Matx33d K(K4[0], 0.0, K4[2], 0.0, K4[1], K4[3], 0.0, 0.0, 1.0);
    double sum = 0.0;
    std::vector<int> in = inliersOf(best.R, best.t, obj, img, K4, px * kLooseFactor, sum);
    for (int round = 0; round < 3 && in.size() >= 4; ++round) {
        std::vector<cv::Point3f> inObj;
        std::vector<cv::Point2f> inImg;
        for (int k : in) { inObj.push_back(obj[(size_t)k]); inImg.push_back(img[(size_t)k]); }
        cv::Mat rv = rvec.clone(), tv = tvec.clone();
        try {
            if (!cv::solvePnP(inObj, inImg, K, cv::noArray(), rv, tv, true, cv::SOLVEPNP_ITERATIVE)) break;
        } catch (const cv::Exception&) {
            break;
        }
        std::vector<int> next = inliersOfRvec(rv, tv, obj, img, K4, px, sum);
        if ((int)next.size() < kMinGravityInliers) break;
        rvec = rv; tvec = tv; in = next;
    }
    out.inliers = inliersOfRvec(rvec, tvec, obj, img, K4, px, sum);
    if ((int)out.inliers.size() < kMinGravityInliers) { out.inliers.clear(); return out; }
    out.rvec = rvec;
    out.tvec = tvec;
    out.ok = true;
    score(out, obj, img, K4, px);
    return out;
}

/** The whole upright solve on the CPU: search, then refine. */
inline Pose solveUpright(const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                         const double K4[4], cv::Vec3d upObj, cv::Vec3d upCam, double px) {
    if (!uprightInputsOk(obj, img, K4, upObj, upCam)) return Pose();
    return refineUpright(searchUpright(obj, img, K4, upObj, upCam, px), obj, img, K4, px);
}

}  // namespace gravitypnp
