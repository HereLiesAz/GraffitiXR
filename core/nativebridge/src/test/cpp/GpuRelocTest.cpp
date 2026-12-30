// Host tests for the pure half of GpuReloc.h: what finishes the GPU's matches and hypotheses, and the C++
// twins of the two kernels. The GLSL itself only runs on a device, where every new context first has to
// reproduce these functions on known inputs.
#include <gtest/gtest.h>
#include <opencv2/opencv.hpp>
#include <cmath>
#include <vector>
#include "GpuReloc.h"

namespace {

const double kK4[4] = {600.0, 600.0, 320.0, 240.0};

gpureloc::Job randomJob(int type, int k, int queries, int train) {
    gpureloc::Job job;
    job.k = k;
    job.query.create(queries, 32, type);
    job.train.create(train, 32, type);
    cv::RNG rng((uint64_t)5);
    const double hi = type == CV_8UC1 ? 256.0 : 1.0;
    rng.fill(job.query, cv::RNG::UNIFORM, 0.0, hi);
    rng.fill(job.train, cv::RNG::UNIFORM, 0.0, hi);
    // Ties: the same row three times, and a query equal to it.
    job.train.row(2).copyTo(job.train.row(train - 1));
    job.train.row(2).copyTo(job.train.row(train / 2));
    job.train.row(2).copyTo(job.query.row(0));
    return job;
}

std::vector<std::vector<cv::DMatch>> openCv(const gpureloc::Job& job) {
    cv::BFMatcher matcher(job.query.type() == CV_32F ? cv::NORM_L2 : cv::NORM_HAMMING);
    std::vector<std::vector<cv::DMatch>> out;
    matcher.knnMatch(job.query, job.train, out, job.k);
    return out;
}

/** What the match kernel returns for query [q]: the [m] nearest in (distance, row) order. */
std::vector<gpureloc::Cand> kernelRow(const gpureloc::Job& job, int q) {
    const int m = gpureloc::candidatesFor(job);
    std::vector<gpureloc::Cand> best((size_t)m, gpureloc::Cand{3.0e38f, 0xffffffffu});
    for (int t = 0; t < job.train.rows; ++t)
        gpureloc::insertTopK(best.data(), m, gpureloc::exactDistance(job.query, q, job.train, t), (uint32_t)t);
    return best;
}

/** A scene with a 25 degree yaw about an up that is tipped in both frames, plus outliers. */
struct Scene {
    cv::Vec3d upObj{0.1, -0.98, 0.15};
    cv::Vec3d upCam;
    cv::Matx33d R;
    cv::Vec3d t{0.2, -0.1, 0.4};
    std::vector<cv::Point3f> obj;
    std::vector<cv::Point2f> img;

    Scene(int good, int bad) {
        gravitypnp::normalizeUnit(upObj);
        cv::Matx33d yaw;
        cv::Rodrigues(upObj * (25.0 * CV_PI / 180.0), yaw);
        cv::Matx33d tip;
        cv::Rodrigues(cv::Vec3d(0.2, 0.0, 0.1), tip);
        R = tip * yaw;
        upCam = R * upObj;
        cv::RNG rng((uint64_t)7);
        for (int i = 0; i < good + bad; ++i) {
            const cv::Vec3d X(rng.uniform(-1.0, 1.0), rng.uniform(-0.8, 0.8), 3.0 + rng.uniform(-0.05, 0.05));
            const cv::Vec3d q = R * X + t;
            obj.emplace_back((float)X[0], (float)X[1], (float)X[2]);
            if (i < good)
                img.emplace_back((float)(kK4[0] * q[0] / q[2] + kK4[2]), (float)(kK4[1] * q[1] / q[2] + kK4[3]));
            else
                img.emplace_back((float)rng.uniform(0.0, 640.0), (float)rng.uniform(0.0, 480.0));
        }
    }
};

/** What the hypothesis kernel returns, computed with its C++ twin. */
std::vector<gpureloc::Score> kernelScores(const Scene& s, const std::vector<gpureloc::Pair>& pairs,
                                          const cv::Vec3d& upObj, const cv::Vec3d& upCam, double loosePx) {
    const cv::Matx33f Ad = (cv::Matx33f)gravitypnp::rotationToZ(upObj);
    const cv::Matx33f Ac = (cv::Matx33f)gravitypnp::rotationToZ(upCam);
    std::vector<gpureloc::Score> out;
    for (const gpureloc::Pair& p : pairs) {
        const cv::Vec3f X0(s.obj[p.i].x, s.obj[p.i].y, s.obj[p.i].z), X1(s.obj[p.j].x, s.obj[p.j].y, s.obj[p.j].z);
        const cv::Vec3f f0((float)((s.img[p.i].x - kK4[2]) / kK4[0]), (float)((s.img[p.i].y - kK4[3]) / kK4[1]), 1.f);
        const cv::Vec3f f1((float)((s.img[p.j].x - kK4[2]) / kK4[0]), (float)((s.img[p.j].y - kK4[3]) / kK4[1]), 1.f);
        cv::Matx33f R[2];
        cv::Vec3f t[2];
        const int n = gpureloc::kernelPair(Ad, Ac, X0, X1, f0, f1, R, t);
        gpureloc::Score score{0u, 3.0e38f};
        for (int k = 0; k < n; ++k) {
            double sum = 0.0;
            const uint32_t count = (uint32_t)gravitypnp::inliersOf(
                (cv::Matx33d)R[k], cv::Vec3d(t[k][0], t[k][1], t[k][2]), s.obj, s.img, kK4, loosePx, sum).size();
            if (count > score.count || (count == score.count && (float)sum < score.err))
                score = gpureloc::Score{count, (float)sum};
        }
        out.push_back(score);
    }
    return out;
}

}  // namespace

TEST(GpuReloc, CpuRowAndTheFinishedCandidatesAreExactlyOpenCvsKnnMatch) {
    for (int type : {CV_8UC1, CV_32FC1}) {
        for (int k : {2, 8}) {
            const gpureloc::Job job = randomJob(type, k, 40, 60);
            const auto expected = openCv(job);
            for (int q = 0; q < job.query.rows; ++q) {
                EXPECT_TRUE(gpureloc::sameRow(gpureloc::cpuRow(job, q), expected[(size_t)q])) << type << " " << q;
                const std::vector<gpureloc::Cand> cand = kernelRow(job, q);
                std::vector<cv::DMatch> out;
                ASSERT_TRUE(gpureloc::finishRow(job, q, cand.data(), (int)cand.size(), out));
                EXPECT_TRUE(gpureloc::sameRow(out, expected[(size_t)q])) << type << " " << q;
            }
        }
    }
}

TEST(GpuReloc, ATrainSetSmallerThanKGivesWhatOpenCvGives) {
    const gpureloc::Job job = randomJob(CV_8UC1, 8, 5, 3);
    const auto expected = openCv(job);
    for (int q = 0; q < job.query.rows; ++q) EXPECT_TRUE(gpureloc::sameRow(gpureloc::cpuRow(job, q), expected[(size_t)q]));
}

TEST(GpuReloc, L2CandidatesInTheWrongOrderAreReorderedByExactDistance) {
    const gpureloc::Job job = randomJob(CV_32FC1, 2, 10, 50);
    std::vector<gpureloc::Cand> cand = kernelRow(job, 3);
    std::swap(cand[0], cand[1]);
    std::vector<cv::DMatch> out;
    ASSERT_TRUE(gpureloc::finishRow(job, 3, cand.data(), (int)cand.size(), out));
    EXPECT_TRUE(gpureloc::sameRow(out, openCv(job)[3]));
}

TEST(GpuReloc, AWrongDistanceOrRowIsRefused) {
    for (int type : {CV_8UC1, CV_32FC1}) {
        const gpureloc::Job job = randomJob(type, 2, 10, 50);
        std::vector<gpureloc::Cand> cand = kernelRow(job, 3);
        std::vector<cv::DMatch> out;
        cand[0].dist += 1.0f;
        EXPECT_FALSE(gpureloc::finishRow(job, 3, cand.data(), (int)cand.size(), out));
        cand = kernelRow(job, 3);
        cand[1].idx = 0xffffffffu;
        EXPECT_FALSE(gpureloc::finishRow(job, 3, cand.data(), (int)cand.size(), out));
    }
}

TEST(GpuReloc, UnsupportedJobsAreDeclined) {
    gpureloc::Job job = randomJob(CV_8UC1, 9, 4, 4);
    EXPECT_FALSE(gpureloc::jobSupported(job));
    job.k = 2;
    EXPECT_TRUE(gpureloc::jobSupported(job));
    job.train = cv::Mat();
    EXPECT_FALSE(gpureloc::jobSupported(job));
}

TEST(GpuReloc, TheClosedFormRecoversTheSamePoseAsUpright2p) {
    const Scene s(12, 0);
    const cv::Matx33f Ad = (cv::Matx33f)gravitypnp::rotationToZ(s.upObj);
    const cv::Matx33f Ac = (cv::Matx33f)gravitypnp::rotationToZ(s.upCam);
    for (int i = 0; i + 1 < 12; i += 2) {
        const cv::Vec3f X0(s.obj[i].x, s.obj[i].y, s.obj[i].z), X1(s.obj[i + 1].x, s.obj[i + 1].y, s.obj[i + 1].z);
        const cv::Vec3f f0((float)((s.img[i].x - kK4[2]) / kK4[0]), (float)((s.img[i].y - kK4[3]) / kK4[1]), 1.f);
        const cv::Vec3f f1((float)((s.img[i + 1].x - kK4[2]) / kK4[0]), (float)((s.img[i + 1].y - kK4[3]) / kK4[1]), 1.f);
        cv::Matx33f R[2];
        cv::Vec3f t[2];
        const int n = gpureloc::kernelPair(Ad, Ac, X0, X1, f0, f1, R, t);
        bool found = false;
        for (int k = 0; k < n; ++k)
            found |= cv::norm((cv::Matx33d)R[k] - s.R) < 1e-2 &&
                     cv::norm(cv::Vec3d(t[k][0], t[k][1], t[k][2]) - s.t) < 2e-2;
        EXPECT_TRUE(found) << "pair " << i;
    }
}

TEST(GpuReloc, FinishingTheKernelScoresGivesTheCpuSolversPose) {
    const Scene s(60, 60);
    cv::Vec3d upObj = s.upObj, upCam = s.upCam;
    ASSERT_TRUE(gravitypnp::uprightInputsOk(s.obj, s.img, kK4, upObj, upCam));
    const auto pairs = gpureloc::uprightPairs(s.obj);
    const auto scores = kernelScores(s, pairs, upObj, upCam, 8.0 * gravitypnp::kLooseFactor);
    gravitypnp::Pose gpu;
    ASSERT_TRUE(gpureloc::finishUpright(pairs, scores, s.obj, s.img, kK4, upObj, upCam, 8.0, gpu));
    const gravitypnp::Pose cpu = gravitypnp::solveUpright(s.obj, s.img, kK4, s.upObj, s.upCam, 8.0);
    ASSERT_TRUE(gpu.ok);
    ASSERT_TRUE(cpu.ok);
    EXPECT_GE(gpu.explained, cpu.explained - 1);
    EXPECT_LT(cv::norm(gpu.rvec - cpu.rvec), 1e-2);
    EXPECT_LT(cv::norm(gpu.tvec - cpu.tvec), 2e-2);
}

TEST(GpuReloc, ImplausibleScoresAreRefused) {
    const Scene s(40, 20);
    cv::Vec3d upObj = s.upObj, upCam = s.upCam;
    ASSERT_TRUE(gravitypnp::uprightInputsOk(s.obj, s.img, kK4, upObj, upCam));
    const auto pairs = gpureloc::uprightPairs(s.obj);
    gravitypnp::Pose out;
    auto refused = [&](const std::vector<gpureloc::Score>& scores) {
        return !gpureloc::finishUpright(pairs, scores, s.obj, s.img, kK4, upObj, upCam, 8.0, out);
    };
    EXPECT_TRUE(refused(std::vector<gpureloc::Score>(pairs.size(), gpureloc::Score{0u, 0.f})));          // silent kernel
    EXPECT_TRUE(refused(std::vector<gpureloc::Score>(pairs.size(), gpureloc::Score{0xffffffffu, 0.f}))); // unwritten
    EXPECT_TRUE(refused(std::vector<gpureloc::Score>(pairs.size(), gpureloc::Score{60u, 1.f})));         // too good
    EXPECT_TRUE(refused(std::vector<gpureloc::Score>()));
}
