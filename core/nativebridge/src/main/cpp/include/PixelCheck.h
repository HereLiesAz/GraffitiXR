// Checks a solved pose against pixels: warps the live frame onto the capture photo's flattened wall
// (TargetComposer.h) and compares the two where no paint is. No model, no descriptors, so it is
// independent of the matches that produced the pose.
#pragma once

#include <algorithm>
#include <cmath>
#include <vector>
#include <opencv2/opencv.hpp>
#include "TargetComposer.h"

namespace pixelcheck {

constexpr int kTile = 32;             // target pixels
constexpr double kMinStdDev = 6.0;    // grey levels: a flatter tile says nothing about alignment
constexpr int kMinTiles = 6;          // fewer comparable tiles is no verdict

struct Result {
    int tiles = 0;          // textured, unpainted, in-view tiles compared
    float score = 0.f;      // median of their correlations, -1..1; meaningless unless [measured]
    bool measured() const { return tiles >= kMinTiles; }
};

/**
 * [original] is the Composer's flattened capture photo (RGB) and [g] its geometry. [frame] (RGB, RGBA or
 * grey) was seen by [camFromFp]/[K]. Cells marked painted are left out. Each tile is normalised by its own
 * mean and contrast, so exposure and soft shadows do not count against a lock.
 */
inline Result compare(const imagetarget::Geometry& g, const cv::Mat& original, const cv::Mat& frame,
                      const float camFromFp[16], const float K[4], const std::vector<imagetarget::Cell>& cells) {
    Result r;
    cv::Matx33d H;
    if (!g.ok || original.empty() || frame.empty() || !imagetarget::imageFromTarget(g, camFromFp, K, H)) return r;
    cv::Mat grey = frame, was;
    if (frame.channels() == 3) cv::cvtColor(frame, grey, cv::COLOR_RGB2GRAY);
    else if (frame.channels() == 4) cv::cvtColor(frame, grey, cv::COLOR_RGBA2GRAY);
    cv::cvtColor(original, was, cv::COLOR_RGB2GRAY);
    cv::Mat now, valid;
    cv::warpPerspective(grey, now, H, was.size(), cv::INTER_LINEAR | cv::WARP_INVERSE_MAP, cv::BORDER_CONSTANT);
    cv::warpPerspective(cv::Mat(grey.size(), CV_8U, cv::Scalar(255)), valid, H, was.size(),
                        cv::INTER_NEAREST | cv::WARP_INVERSE_MAP, cv::BORDER_CONSTANT);
    for (const auto& c : cells) {
        if (!c.painted || c.quad.size() < 3) continue;
        std::vector<cv::Point> quad;
        for (const auto& p : c.quad) quad.emplace_back(cvRound(p.x), cvRound(p.y));
        cv::fillConvexPoly(valid, quad, cv::Scalar(0));
    }
    // A blur on both sides forgives the few pixels a good pose is still out by.
    cv::GaussianBlur(was, was, cv::Size(), 1.5);
    cv::GaussianBlur(now, now, cv::Size(), 1.5);

    std::vector<float> scores;
    for (int y = 0; y + kTile <= was.rows; y += kTile) {
        for (int x = 0; x + kTile <= was.cols; x += kTile) {
            const cv::Rect tile(x, y, kTile, kTile);
            if (cv::countNonZero(valid(tile)) < kTile * kTile * 9 / 10) continue;
            cv::Scalar ma, sa, mb, sb;
            cv::meanStdDev(was(tile), ma, sa, valid(tile));
            if (sa[0] < kMinStdDev) continue;   // judged by the photo alone: a blank live tile must count
            cv::meanStdDev(now(tile), mb, sb, valid(tile));
            cv::Mat a, b;
            was(tile).convertTo(a, CV_32F, 1.0, -ma[0]);
            now(tile).convertTo(b, CV_32F, 1.0, -mb[0]);
            const double cov = cv::mean(a.mul(b), valid(tile))[0];
            scores.push_back(sb[0] < 1.0 ? 0.f : (float)(cov / (sa[0] * sb[0])));
        }
    }
    r.tiles = (int)scores.size();
    if (scores.empty()) return r;
    std::nth_element(scores.begin(), scores.begin() + scores.size() / 2, scores.end());
    r.score = scores[scores.size() / 2];
    return r;
}

}  // namespace pixelcheck
