// The relocalizer's GPU work (OpenGL ES 3.1 compute): the pass's image warps in one submission, SuperPoint's
// post-processing chained into descriptor matching in a second, and the upright solver's hypothesis
// generation and scoring. The pinned OpenCV SDK is built
// without OpenCL (cvconfig.h: HAVE_OPENCL undefined), so cv::ocl is not an option.
//
// Everything here except the functions at the bottom (GpuReloc.cpp) is pure and host-tested
// (core/nativebridge/src/test/cpp/GpuRelocTest.cpp). The GLSL in GpuReloc.cpp mirrors kernelPair,
// insertTopK, kernelWarpPixel, spSelect and spSample below: change them together.
//
// Every GPU entry point returns false on any doubt, and the caller then runs the CPU path.
#pragma once

#include <opencv2/core.hpp>
#include <opencv2/core/hal/hal.hpp>
#include <opencv2/imgproc.hpp>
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

// --- Image warps ----------------------------------------------------------------------------------
//
// The pass's derived images (rectified or turned view, scaled crops). Features are still found on the CPU
// (cv::dnn, ORB), so the pixels come back. The GPU version is not bit-exact with OpenCV: single-precision
// coordinates and weights, so a level or so of difference here and there.

enum WarpKind { kWarpPerspective = 0, kResizeLinear = 1, kResizeArea = 2 };

struct Warp {
    WarpKind kind = kWarpPerspective;
    cv::Mat H;              //!< perspective: source -> output, as cv::warpPerspective takes it
    cv::Rect roi;           //!< resize: the source crop
    double scale = 1.0;     //!< resize: the factor, both axes
    cv::Size size;          //!< output size
    cv::Mat out;            //!< CV_8UC1
};

/** cv::warpPerspective(gray, out, H, gray.size()) with [flags] INTER_LINEAR, constant black border. */
inline Warp perspectiveWarp(const cv::Mat& H, const cv::Size& size) {
    Warp w;
    w.H = H;
    w.size = size;
    return w;
}

/** cv::resize(gray(roi), out, Size(), scale, scale), INTER_AREA when shrinking, else INTER_LINEAR. */
inline Warp resizeWarp(const cv::Rect& roi, double scale) {
    Warp w;
    w.kind = scale < 1.0 ? kResizeArea : kResizeLinear;
    w.roi = roi;
    w.scale = scale;
    w.size = cv::Size(cv::saturate_cast<int>(roi.width * scale), cv::saturate_cast<int>(roi.height * scale));
    return w;
}

inline void cpuWarp(const cv::Mat& gray, Warp& w) {
    if (w.kind == kWarpPerspective)
        cv::warpPerspective(gray, w.out, w.H, w.size, cv::INTER_LINEAR, cv::BORDER_CONSTANT);
    else
        cv::resize(gray(w.roi), w.out, cv::Size(), w.scale, w.scale,
                   w.kind == kResizeArea ? cv::INTER_AREA : cv::INTER_LINEAR);
}

/** Output -> source, for the perspective kernel (the identity for a resize). */
inline cv::Matx33f warpInverse(const Warp& w) {
    if (w.kind != kWarpPerspective) return cv::Matx33f::eye();
    cv::Mat H64;
    w.H.convertTo(H64, CV_64F);
    cv::Matx33d H;
    for (int r = 0; r < 3; ++r) for (int c = 0; c < 3; ++c) H(r, c) = H64.at<double>(r, c);
    return (cv::Matx33f)H.inv();
}

/** One output pixel, as the warp kernel computes it. */
inline uint8_t kernelWarpPixel(const cv::Mat& gray, const Warp& w, const cv::Matx33f& inv, int x, int y) {
    float v = 0.0f;
    if (w.kind == kWarpPerspective) {
        const float z = inv(2, 0) * (float)x + inv(2, 1) * (float)y + inv(2, 2);
        const float iz = z != 0.0f ? 1.0f / z : 0.0f;
        const float sx = (inv(0, 0) * (float)x + inv(0, 1) * (float)y + inv(0, 2)) * iz;
        const float sy = (inv(1, 0) * (float)x + inv(1, 1) * (float)y + inv(1, 2)) * iz;
        if (sx > -1.0f && sy > -1.0f && sx < (float)gray.cols && sy < (float)gray.rows) {
            const int x0 = (int)std::floor(sx), y0 = (int)std::floor(sy);
            const float fx = sx - (float)x0, fy = sy - (float)y0;
            auto at = [&](int px, int py) {
                return px >= 0 && py >= 0 && px < gray.cols && py < gray.rows ? (float)gray.at<uint8_t>(py, px) : 0.0f;
            };
            v = (at(x0, y0) * (1.0f - fx) + at(x0 + 1, y0) * fx) * (1.0f - fy) +
                (at(x0, y0 + 1) * (1.0f - fx) + at(x0 + 1, y0 + 1) * fx) * fy;
        }
    } else {
        const float step = (float)(1.0 / w.scale);
        const int sw = w.roi.width, sh = w.roi.height;
        auto at = [&](int px, int py) { return (float)gray.at<uint8_t>(w.roi.y + py, w.roi.x + px); };
        if (w.kind == kResizeLinear) {
            float sx = ((float)x + 0.5f) * step - 0.5f, sy = ((float)y + 0.5f) * step - 0.5f;
            sx = std::min(std::max(sx, 0.0f), (float)(sw - 1));
            sy = std::min(std::max(sy, 0.0f), (float)(sh - 1));
            const int x0 = (int)sx, y0 = (int)sy;
            const int x1 = std::min(x0 + 1, sw - 1), y1 = std::min(y0 + 1, sh - 1);
            const float fx = sx - (float)x0, fy = sy - (float)y0;
            v = (at(x0, y0) * (1.0f - fx) + at(x1, y0) * fx) * (1.0f - fy) +
                (at(x0, y1) * (1.0f - fx) + at(x1, y1) * fx) * fy;
        } else {
            const float ax = (float)x * step, bx = std::min(ax + step, (float)sw);
            const float ay = (float)y * step, by = std::min(ay + step, (float)sh);
            float sum = 0.0f, total = 0.0f;
            for (int py = (int)ay; py < sh && (float)py < by; ++py) {
                const float wy = std::min((float)(py + 1), by) - std::max((float)py, ay);
                for (int px = (int)ax; px < sw && (float)px < bx; ++px) {
                    const float ww = wy * (std::min((float)(px + 1), bx) - std::max((float)px, ax));
                    sum += ww * at(px, py);
                    total += ww;
                }
            }
            v = total > 0.0f ? sum / total : 0.0f;
        }
    }
    return (uint8_t)std::min(255.0f, std::max(0.0f, std::floor(v + 0.5f)));
}

inline bool warpSupported(const cv::Mat& gray, const Warp& w) {
    if (gray.type() != CV_8UC1 || w.size.width <= 0 || w.size.height <= 0) return false;
    if (w.kind == kWarpPerspective) return w.H.rows == 3 && w.H.cols == 3;
    return w.scale > 0.0 && w.roi.width > 0 && w.roi.height > 0 &&
           (w.roi & cv::Rect(0, 0, gray.cols, gray.rows)) == w.roi;
}

// --- SuperPoint post-processing -------------------------------------------------------------------
//
// SuperPointDetector::extractKeypoints and sampleDescriptors, for the unmasked case: 65-way softmax per
// 8x8 cell, 9x9 non-maximum suppression with a 4 px border, the padding dropped, strongest first (ties by
// pixel index), top maxKps, bilinear descriptor sampling, L2 norm. On the GPU the softmax is single
// precision with the driver's exp(), so a score within rounding of the threshold or of a neighbour can
// fall the other way.

constexpr int kSpRadius = 4;               //!< NMS radius, and the border
constexpr int kSpBins = 65;
constexpr int kSpDim = 256;
constexpr int kSpMaxCandidates = 8192;     //!< more NMS survivors than this: the CPU does the pass

/** One network output to post-process. */
struct SpImage {
    cv::Mat semi, desc;                    //!< [1,65,Hc,Wc] and [1,256,Hc,Wc], CV_32F
    int validW = 0, validH = 0;            //!< network-input area that is image, not padding
    std::vector<cv::KeyPoint> kps;         //!< out: network-input pixels
    cv::Mat descs;                         //!< out: one row per keypoint
};

struct Selected {
    uint32_t idx;                          //!< y * (8 Wc) + x
    float score;
};

inline bool spSupported(const SpImage& im) {
    const cv::Mat& s = im.semi;
    const cv::Mat& d = im.desc;
    return s.dims == 4 && d.dims == 4 && s.type() == CV_32F && d.type() == CV_32F && s.isContinuous() &&
           d.isContinuous() && s.size[1] == kSpBins && d.size[1] == kSpDim && s.size[2] > 0 && s.size[3] > 0 &&
           d.size[2] == s.size[2] && d.size[3] == s.size[3];
}

/** The pixel bins' probabilities for one cell. */
inline void spCellScores(const float* semi, int cells, int cell, float out[kSpBins]) {
    float mx = semi[cell];
    for (int k = 1; k < kSpBins; ++k) mx = std::max(mx, semi[k * cells + cell]);
    float sum = 0.0f;
    for (int k = 0; k < kSpBins; ++k) {
        out[k] = std::exp(semi[k * cells + cell] - mx);
        sum += out[k];
    }
    for (int k = 0; k < kSpBins; ++k) out[k] /= sum;
}

/** Strongest first, ties by pixel index: the order both the kernel and the CPU detector emit. */
inline bool spBefore(const Selected& a, const Selected& b) {
    return a.score > b.score || (a.score == b.score && a.idx < b.idx);
}

inline std::vector<Selected> spSelect(const float* semi, int Hc, int Wc, int validW, int validH, float thresh,
                                      int maxKps) {
    const int W = Wc * 8, H = Hc * 8;
    std::vector<float> scores((size_t)W * (size_t)H);
    float cell[kSpBins];
    for (int r = 0; r < Hc; ++r)
        for (int c = 0; c < Wc; ++c) {
            spCellScores(semi, Hc * Wc, r * Wc + c, cell);
            for (int dy = 0; dy < 8; ++dy)
                for (int dx = 0; dx < 8; ++dx) scores[(size_t)((r * 8 + dy) * W + c * 8 + dx)] = cell[dy * 8 + dx];
        }
    std::vector<Selected> out;
    for (int y = kSpRadius; y < std::min(H - kSpRadius, validH); ++y)
        for (int x = kSpRadius; x < std::min(W - kSpRadius, validW); ++x) {
            const float v = scores[(size_t)(y * W + x)];
            if (!(v >= thresh)) continue;
            bool isMax = true;
            for (int dr = -kSpRadius; dr <= kSpRadius && isMax; ++dr)
                for (int dc = -kSpRadius; dc <= kSpRadius && isMax; ++dc)
                    if (scores[(size_t)((y + dr) * W + x + dc)] > v) isMax = false;
            if (isMax) out.push_back(Selected{(uint32_t)(y * W + x), v});
        }
    std::sort(out.begin(), out.end(), spBefore);
    if ((int)out.size() > maxKps) out.resize((size_t)std::max(0, maxKps));
    return out;
}

/** The descriptor at network-input pixel (x, y): kSpDim values into [row]. */
inline void spSample(const float* desc, int Hd, int Wd, float x, float y, float* row) {
    const float u = std::max(0.0f, std::min((float)(Wd - 1), x / 8.0f));
    const float v = std::max(0.0f, std::min((float)(Hd - 1), y / 8.0f));
    const int u0 = (int)u, v0 = (int)v;
    const int u1 = std::min(Wd - 1, u0 + 1), v1 = std::min(Hd - 1, v0 + 1);
    const float fu = u - (float)u0, fv = v - (float)v0;
    float len = 1e-8f;
    for (int d = 0; d < kSpDim; ++d) {
        const float* p = desc + (size_t)d * (size_t)Hd * (size_t)Wd;
        const float val = p[v0 * Wd + u0] * (1 - fu) * (1 - fv) + p[v0 * Wd + u1] * fu * (1 - fv) +
                          p[v1 * Wd + u0] * (1 - fu) * fv + p[v1 * Wd + u1] * fu * fv;
        row[d] = val;
        len += val * val;
    }
    len = std::sqrt(len);
    for (int d = 0; d < kSpDim; ++d) row[d] /= len;
}

/**
 * Whether the GPU's keypoints and descriptors for [im] are believable: in range, in order, and a few of them
 * recomputed on the CPU (the score, that it is a maximum, the descriptor) within float tolerance.
 */
inline bool spPlausible(const SpImage& im, const std::vector<Selected>& sel, float thresh) {
    if ((int)sel.size() != im.descs.rows) return false;
    const int Hc = im.semi.size[2], Wc = im.semi.size[3], W = Wc * 8, H = Hc * 8;
    for (size_t i = 0; i < sel.size(); ++i) {
        const int x = (int)(sel[i].idx % (uint32_t)W), y = (int)(sel[i].idx / (uint32_t)W);
        if (sel[i].idx >= (uint32_t)(W * H) || x < kSpRadius || y < kSpRadius || x >= std::min(W - kSpRadius, im.validW) ||
            y >= std::min(H - kSpRadius, im.validH) || !(sel[i].score >= thresh)) return false;
        if (i > 0 && !spBefore(sel[i - 1], sel[i])) return false;
    }
    if (sel.empty()) return true;
    const float* semi = im.semi.ptr<float>();
    auto scoreAt = [&](int x, int y) {
        float cell[kSpBins];
        spCellScores(semi, Hc * Wc, (y / 8) * Wc + x / 8, cell);
        return cell[(y % 8) * 8 + x % 8];
    };
    std::vector<float> row(kSpDim);
    for (const size_t i : {(size_t)0, sel.size() / 2, sel.size() - 1}) {
        const int x = (int)(sel[i].idx % (uint32_t)W), y = (int)(sel[i].idx / (uint32_t)W);
        const float v = scoreAt(x, y), tol = 1e-3f * v + 1e-6f;
        if (!(std::abs(v - sel[i].score) <= tol)) return false;
        if (scoreAt(x - 1, y) > v + tol || scoreAt(x + 1, y) > v + tol || scoreAt(x, y - 1) > v + tol ||
            scoreAt(x, y + 1) > v + tol) return false;
        spSample(im.desc.ptr<float>(), Hc, Wc, (float)x, (float)y, row.data());
        const float* got = im.descs.ptr<float>((int)i);
        for (int d = 0; d < kSpDim; ++d)
            if (!(std::abs(got[d] - row[(size_t)d]) <= 2e-3f)) return false;
    }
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
 * All of [warps] from one upload of [gray], in one submission and one readback. False = run them with
 * cpuWarp (any [out] already written is to be overwritten).
 */
bool warpBatch(const cv::Mat& gray, std::vector<Warp>& warps);

/**
 * SuperPoint post-processing of every image and then every job, in one submission and one readback: a job
 * whose queryImage[j] is >= 0 takes that image's descriptors as its query where they are made, on the GPU
 * (its [query] is filled in from the readback). False = nothing is to be used; do it all on the CPU.
 */
bool postAndMatch(std::vector<SpImage>& images, std::vector<Job>& jobs, const std::vector<int>& queryImage,
                  float scoreThresh, int maxKps);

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
