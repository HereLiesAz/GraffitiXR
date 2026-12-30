// The relocalizer's GPU work (OpenGL ES 3.1 compute): descriptor matching for a whole pass in one
// submission, and the upright solver's hypothesis generation and scoring. The pinned OpenCV SDK is built
// without OpenCL (cvconfig.h: HAVE_OPENCL undefined), so cv::ocl is not an option.
//
// Everything here except the functions at the bottom (GpuReloc.cpp) is pure and host-tested
// (core/nativebridge/src/test/cpp/GpuRelocTest.cpp). The GLSL in GpuReloc.cpp mirrors kernelPair and
// insertTopK below: change them together.
//
// Every GPU entry point returns false on any doubt, and the caller then runs the CPU path.
#pragma once

#include <opencv2/core.hpp>
#include <opencv2/core/hal/hal.hpp>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <utility>
#include <vector>
#include "GravityPnP.h"

namespace gpureloc {

// --- Matching -------------------------------------------------------------------------------------

constexpr int kMaxK = 8;                      //!< the most neighbours a job may ask for
constexpr int kL2Spare = 2;                   //!< extra GPU candidates, so exact L2 can settle the order
constexpr int kMaxCandidates = kMaxK + kL2Spare;
constexpr float kL2RelTol = 1e-4f;            //!< bound on the GPU's float L2 error against OpenCV's
constexpr float kL2AbsTol = 1e-5f;

/** One knnMatch: every row of [query] against every row of [train], brute force. */
struct Job {
    cv::Mat query, train;                     //!< CV_8U (Hamming) or CV_32F (L2), same type and width
    int k = 2;
    std::vector<std::vector<cv::DMatch>> matches;   //!< what cv::BFMatcher::knnMatch returns
};

/** A candidate neighbour: distance and train row. */
struct Cand {
    float dist;
    uint32_t idx;
};

inline bool jobSupported(const Job& j) {
    if (j.query.empty() || j.train.empty() || j.k < 1 || j.k > kMaxK) return false;
    if (j.query.type() != j.train.type() || j.query.cols != j.train.cols) return false;
    if (j.query.type() == CV_32FC1) return true;
    return j.query.type() == CV_8UC1 && j.query.cols % 4 == 0;
}

/** OpenCV's brute-force distance for row [q] of the query and row [t] of the train set. */
inline float exactDistance(const cv::Mat& query, int q, const cv::Mat& train, int t) {
    if (query.type() == CV_32FC1)
        return std::sqrt(cv::hal::normL2Sqr_(query.ptr<float>(q), train.ptr<float>(t), query.cols));
    const uchar* a = query.ptr<uchar>(q);
    const uchar* b = train.ptr<uchar>(t);
    int bits = 0;
    for (int i = 0; i + 4 <= query.cols; i += 4) {
        uint32_t x, y;
        std::memcpy(&x, a + i, 4);
        std::memcpy(&y, b + i, 4);
        bits += __builtin_popcount(x ^ y);
    }
    return (float)bits;
}

/**
 * The kernel's list insertion, and OpenCV's: [best] holds the [m] smallest so far in (distance, train row)
 * order, given rows arrive in ascending order. An equal distance stays behind the earlier row.
 */
inline void insertTopK(Cand* best, int m, float dist, uint32_t idx) {
    if (!(dist < best[m - 1].dist)) return;
    int k = m - 2;
    while (k >= 0 && best[k].dist > dist) { best[k + 1] = best[k]; --k; }
    best[k + 1].dist = dist;
    best[k + 1].idx = idx;
}

/** One query's knnMatch on the CPU. */
inline std::vector<cv::DMatch> cpuRow(const Job& job, int q) {
    const int k = std::min(job.k, job.train.rows);
    Cand best[kMaxCandidates];
    for (int i = 0; i < kMaxCandidates; ++i) best[i] = Cand{3.0e38f, 0xffffffffu};
    for (int t = 0; t < job.train.rows; ++t)
        insertTopK(best, k, exactDistance(job.query, q, job.train, t), (uint32_t)t);
    std::vector<cv::DMatch> out;
    for (int i = 0; i < k; ++i)
        if (best[i].idx != 0xffffffffu) out.emplace_back(q, (int)best[i].idx, 0, best[i].dist);
    return out;
}

/** How many candidates the kernel keeps for [job]. */
inline int candidatesFor(const Job& job) {
    const int want = job.query.type() == CV_32FC1 ? job.k + kL2Spare : job.k;
    return std::min(want, job.train.rows);
}

/**
 * Query [q]'s matches from the GPU's [m] candidates, identical to the CPU's. Hamming distances are integers
 * and must agree exactly. L2 distances are recomputed exactly and re-ordered; when a row the GPU left out
 * could still belong (within float tolerance), this query is solved on the CPU. False = the GPU's answer is
 * wrong, and the whole batch is to be distrusted.
 */
inline bool finishRow(const Job& job, int q, const Cand* cand, int m, std::vector<cv::DMatch>& out) {
    const int k = std::min(job.k, job.train.rows);
    if (m != candidatesFor(job) || k > m) return false;
    const bool l2 = job.query.type() == CV_32FC1;
    std::pair<float, int> exact[kMaxCandidates];
    for (int i = 0; i < m; ++i) {
        if (cand[i].idx >= (uint32_t)job.train.rows) return false;
        const int t = (int)cand[i].idx;
        const float d = exactDistance(job.query, q, job.train, t);
        if (l2 ? !(std::abs(d - cand[i].dist) <= kL2RelTol * d + kL2AbsTol) : d != cand[i].dist) return false;
        exact[i] = std::make_pair(d, t);
    }
    if (l2) {
        std::sort(exact, exact + m);
        if (m < job.train.rows && !(cand[m - 1].dist * (1.0f - kL2RelTol) - kL2AbsTol > exact[k - 1].first)) {
            out = cpuRow(job, q);
            return true;
        }
    }
    out.clear();
    for (int i = 0; i < k; ++i) out.emplace_back(q, exact[i].second, 0, exact[i].first);
    return true;
}

/** Bit-for-bit equality of two rows of matches. */
inline bool sameRow(const std::vector<cv::DMatch>& a, const std::vector<cv::DMatch>& b) {
    if (a.size() != b.size()) return false;
    for (size_t i = 0; i < a.size(); ++i)
        if (a[i].queryIdx != b[i].queryIdx || a[i].trainIdx != b[i].trainIdx || a[i].distance != b[i].distance)
            return false;
    return true;
}

// --- Upright hypotheses ---------------------------------------------------------------------------

struct Pair { uint32_t i, j; };

/** Support of a pair's better solution at the loose threshold: what one kernel invocation returns. */
struct Score { uint32_t count; float err; };

/** The pairs gravitypnp::searchUpright draws, all kMaxIterations of them (same generator, same order). */
inline std::vector<Pair> uprightPairs(const std::vector<cv::Point3f>& obj) {
    std::vector<Pair> out;
    const int n = (int)obj.size();
    if (n < 2) return out;
    cv::RNG rng((uint64_t)0x5eed);
    for (int it = 0; it < gravitypnp::kMaxIterations; ++it) {
        const int i = rng.uniform(0, n), j = rng.uniform(0, n);
        if (i == j) continue;
        const double dx = (double)obj[(size_t)i].x - obj[(size_t)j].x;
        const double dy = (double)obj[(size_t)i].y - obj[(size_t)j].y;
        const double dz = (double)obj[(size_t)i].z - obj[(size_t)j].z;
        if (std::sqrt(dx * dx + dy * dy + dz * dz) < 1e-6) continue;
        out.push_back(Pair{(uint32_t)i, (uint32_t)j});
    }
    return out;
}

/**
 * upright2p in closed form and single precision, as the kernel computes it (no SVD). [Ad] and [Ac] take each
 * frame's up to +z (gravitypnp::rotationToZ), so a yaw and translation remain: l1 r1 - l0 r0 = Rz (p1 - p0),
 * whose z row is linear in the two depths and whose xy length is preserved by the yaw, giving a quadratic.
 * [f0] and [f1] are viewing rays. Returns the number of poses (0..2) with both depths positive.
 */
inline int kernelPair(const cv::Matx33f& Ad, const cv::Matx33f& Ac, const cv::Vec3f& X0, const cv::Vec3f& X1,
                      const cv::Vec3f& f0, const cv::Vec3f& f1, cv::Matx33f R[2], cv::Vec3f t[2]) {
    const cv::Vec3f p0 = Ad * X0, p1 = Ad * X1;
    cv::Vec3f r0 = Ac * f0, r1 = Ac * f1;
    r0 *= 1.0f / std::sqrt(r0.dot(r0));
    r1 *= 1.0f / std::sqrt(r1.dot(r1));
    const cv::Vec3f d = p1 - p0;
    const float H = d[0] * d[0] + d[1] * d[1];
    if (!(H > 1e-6f * d.dot(d))) return 0;   // the two points are one above the other: yaw is free
    const float a = r1[2], b = r0[2], nn = a * a + b * b;
    if (!(nn > 1e-8f)) return 0;             // both rays level: the depths are free
    const float v0x = d[2] / nn * (a * r1[0] + b * r0[0]), v0y = d[2] / nn * (a * r1[1] + b * r0[1]);
    const float wx = b * r1[0] - a * r0[0], wy = b * r1[1] - a * r0[1];
    const float A = wx * wx + wy * wy;
    if (!(A > 1e-10f)) return 0;
    const float B = v0x * wx + v0y * wy, C = v0x * v0x + v0y * v0y - H;
    const float disc = B * B - A * C;
    if (!(disc >= -1e-4f * A * H)) return 0;
    const float root = std::sqrt(std::max(disc, 0.0f));
    int count = 0;
    for (int s = 0; s < 2; ++s) {
        const float alpha = (s == 0 ? -B + root : -B - root) / A;
        const float l0 = -d[2] * b / nn + alpha * a, l1 = d[2] * a / nn + alpha * b;
        if (!(l0 > 0.0f && l1 > 0.0f)) continue;
        const float vx = v0x + alpha * wx, vy = v0y + alpha * wy;
        float c = vx * d[0] + vy * d[1], sn = vy * d[0] - vx * d[1];
        const float len = std::sqrt(c * c + sn * sn);
        if (!(len > 0.0f)) continue;
        c /= len;
        sn /= len;
        const cv::Matx33f Rz(c, -sn, 0.0f, sn, c, 0.0f, 0.0f, 0.0f, 1.0f);
        const cv::Vec3f q0 = Rz * p0, q1 = Rz * p1;
        const cv::Vec3f ta = (r0 * l0 - q0 + r1 * l1 - q1) * 0.5f;
        R[count] = Ac.t() * Rz * Ad;
        t[count] = Ac.t() * ta;
        ++count;
    }
    return count;
}

/**
 * The pose from the kernel's scores: the winning pair is solved again in double on the CPU, then refined by
 * the same code and held to the same floors as the CPU path. False when the scores are not believable: a
 * missing or impossible value, no pair explaining even itself, or the winner or any of a few spread-out
 * pairs counting differently on the CPU. [upObj] / [upCam] must be unit (gravitypnp::uprightInputsOk).
 */
inline bool finishUpright(const std::vector<Pair>& pairs, const std::vector<Score>& scores,
                          const std::vector<cv::Point3f>& obj, const std::vector<cv::Point2f>& img,
                          const double K4[4], const cv::Vec3d& upObj, const cv::Vec3d& upCam, double px,
                          gravitypnp::Pose& out) {
    const int n = (int)obj.size();
    if (pairs.empty() || scores.size() != pairs.size() || img.size() != obj.size()) return false;
    size_t win = 0;
    for (size_t p = 0; p < scores.size(); ++p) {
        if (scores[p].count > (uint32_t)n || !std::isfinite(scores[p].err)) return false;
        if (scores[p].count > scores[win].count ||
            (scores[p].count == scores[win].count && scores[p].err < scores[win].err)) win = p;
    }
    if (scores[win].count < 2) return false;
    const int slack = std::max(2, n / 20);
    gravitypnp::Hypothesis winner;
    constexpr size_t kChecks = 8;
    for (size_t s = 0; s <= kChecks; ++s) {
        const size_t p = s == kChecks ? win : s * pairs.size() / kChecks;
        if (pairs[p].i >= (uint32_t)n || pairs[p].j >= (uint32_t)n) return false;
        gravitypnp::Hypothesis h;
        gravitypnp::tryPair((int)pairs[p].i, (int)pairs[p].j, obj, img, K4, upObj, upCam, px, h);
        if (std::abs(h.count - (int)scores[p].count) > slack) return false;
        if (s == kChecks) winner = h;
    }
    out = gravitypnp::refineUpright(winner, obj, img, K4, px);
    return true;
}

// --- The device side (GpuReloc.cpp; on a host build these all decline) ----------------------------

/** Lets the calling thread use the GPU (it gets its own EGL context). Only the reloc worker calls this. */
void attachThread();
/** Destroys the calling thread's context. */
void releaseThread();

/**
 * Every job in one submission and one readback. False = no job was filled; run them all on the CPU.
 * After `adb shell setprop debug.graffitixr.gpu 0` this and submitUpright decline, for comparison.
 */
bool matchBatch(std::vector<Job>& jobs);

/** Queues the hypotheses and returns at once, so the CPU solvers run while the GPU works. */
bool submitUpright(const std::vector<Pair>& pairs, const std::vector<cv::Point3f>& obj,
                   const std::vector<cv::Point2f>& img, const double K4[4], const cv::Vec3d& upObj,
                   const cv::Vec3d& upCam, double loosePx);
/** Waits for the submitted hypotheses' scores. */
bool collectUpright(std::vector<Score>& scores);

}  // namespace gpureloc
