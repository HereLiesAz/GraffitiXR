// The device side of GpuReloc.h: an EGL context of the reloc thread's own (the renderer's is never
// touched, and the display is never terminated) and its compute kernels.
#include "include/GpuReloc.h"

#ifndef __ANDROID__

namespace gpureloc {
void attachThread() {}
void releaseThread() {}
bool matchBatch(std::vector<Job>&) { return false; }
bool warpBatch(const cv::Mat&, std::vector<Warp>&) { return false; }
bool postAndMatch(std::vector<SpImage>&, std::vector<Job>&, const std::vector<int>&, float, int) { return false; }
bool submitUpright(const std::vector<Pair>&, const std::vector<cv::Point3f>&, const std::vector<cv::Point2f>&,
                   const double*, const cv::Vec3d&, const cv::Vec3d&, double) { return false; }
bool collectUpright(std::vector<Score>&) { return false; }
}  // namespace gpureloc

#else

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#include <android/log.h>
#include <sys/system_properties.h>

namespace gpureloc {
namespace {

#define GPU_LOG(...) __android_log_print(ANDROID_LOG_INFO, "graffitixr.MobileGS", __VA_ARGS__)

// Mirrors insertTopK and exactDistance in GpuReloc.h.
const char* const kMatchSource = R"GLSL(#version 310 es
layout(local_size_x = 64) in;
precision highp float;
precision highp int;
layout(std430, binding = 0) readonly buffer In { uint data[]; };
layout(std430, binding = 1) writeonly buffer Out { uint res[]; };
layout(std430, binding = 2) readonly buffer Count { uint found[]; };   // [0]: how many queries were made
uniform int uCounted;
uniform uint uQueryOff;
uniform uint uTrainOff;
uniform uint uOutOff;
uniform uint uQueries;
uniform uint uTrain;
uniform uint uWords;
uniform int uCands;
uniform int uFloat;
void main() {
    uint q = gl_GlobalInvocationID.x;
    if (q >= uQueries || (uCounted == 1 && q >= found[0])) return;
    float bestDist[10];
    uint bestIdx[10];
    for (int k = 0; k < 10; ++k) { bestDist[k] = 3.0e38; bestIdx[k] = 0xffffffffu; }
    uint qa = uQueryOff + q * uWords;
    for (uint t = 0u; t < uTrain; ++t) {
        uint ta = uTrainOff + t * uWords;
        float dist;
        if (uFloat == 1) {
            float sum = 0.0;
            for (uint w = 0u; w < uWords; ++w) {
                float d = uintBitsToFloat(data[qa + w]) - uintBitsToFloat(data[ta + w]);
                sum += d * d;
            }
            dist = sqrt(sum);
        } else {
            int bits = 0;
            for (uint w = 0u; w < uWords; ++w) bits += bitCount(data[qa + w] ^ data[ta + w]);
            dist = float(bits);
        }
        if (dist < bestDist[uCands - 1]) {
            int k = uCands - 2;
            while (k >= 0 && bestDist[k] > dist) {
                bestDist[k + 1] = bestDist[k];
                bestIdx[k + 1] = bestIdx[k];
                --k;
            }
            bestDist[k + 1] = dist;
            bestIdx[k + 1] = t;
        }
    }
    uint base = uOutOff + q * uint(uCands) * 2u;
    for (int k = 0; k < uCands; ++k) {
        res[base + uint(k) * 2u] = floatBitsToUint(bestDist[k]);
        res[base + uint(k) * 2u + 1u] = bestIdx[k];
    }
}
)GLSL";

// Mirrors kernelPair in GpuReloc.h; scoring mirrors gravitypnp::inliersOf.
const char* const kUprightSource = R"GLSL(#version 310 es
layout(local_size_x = 16) in;
precision highp float;
precision highp int;
layout(std430, binding = 0) readonly buffer Corr { float corr[]; };
layout(std430, binding = 1) readonly buffer Pairs { uint pairs[]; };
layout(std430, binding = 2) writeonly buffer Out { uint res[]; };
uniform uint uCorrCount;
uniform uint uPairCount;
uniform vec4 uK;
uniform mat3 uAd;
uniform mat3 uAc;
uniform float uThreshold;

vec3 objectAt(uint i) { return vec3(corr[i * 5u], corr[i * 5u + 1u], corr[i * 5u + 2u]); }
vec2 imageAt(uint i) { return vec2(corr[i * 5u + 3u], corr[i * 5u + 4u]); }

void main() {
    uint pair = gl_GlobalInvocationID.x;
    if (pair >= uPairCount) return;
    uint i = pairs[pair * 2u];
    uint j = pairs[pair * 2u + 1u];
    uint bestCount = 0u;
    float bestErr = 3.0e38;
    vec3 p0 = uAd * objectAt(i);
    vec3 p1 = uAd * objectAt(j);
    vec3 r0 = normalize(uAc * vec3((imageAt(i) - uK.zw) / uK.xy, 1.0));
    vec3 r1 = normalize(uAc * vec3((imageAt(j) - uK.zw) / uK.xy, 1.0));
    vec3 d = p1 - p0;
    float H = dot(d.xy, d.xy);
    float a = r1.z;
    float b = r0.z;
    float nn = a * a + b * b;
    if (H > 1e-6 * dot(d, d) && nn > 1e-8) {
        vec2 v0 = d.z / nn * (a * r1.xy + b * r0.xy);
        vec2 w = b * r1.xy - a * r0.xy;
        float A = dot(w, w);
        float B = dot(v0, w);
        float C = dot(v0, v0) - H;
        float disc = B * B - A * C;
        if (A > 1e-10 && disc >= -1e-4 * A * H) {
            float root = sqrt(max(disc, 0.0));
            for (int s = 0; s < 2; ++s) {
                float alpha = (s == 0 ? -B + root : -B - root) / A;
                float l0 = -d.z * b / nn + alpha * a;
                float l1 = d.z * a / nn + alpha * b;
                if (!(l0 > 0.0 && l1 > 0.0)) continue;
                vec2 v = v0 + alpha * w;
                vec2 cs = vec2(v.x * d.x + v.y * d.y, v.y * d.x - v.x * d.y);
                float len = length(cs);
                if (!(len > 0.0)) continue;
                cs /= len;
                mat3 Rz = mat3(cs.x, cs.y, 0.0, -cs.y, cs.x, 0.0, 0.0, 0.0, 1.0);
                vec3 ta = (r0 * l0 - Rz * p0 + r1 * l1 - Rz * p1) * 0.5;
                mat3 R = transpose(uAc) * Rz * uAd;
                vec3 t = transpose(uAc) * ta;
                uint count = 0u;
                float sum = 0.0;
                for (uint m = 0u; m < uCorrCount; ++m) {
                    vec3 q = R * objectAt(m) + t;
                    if (!(q.z > 1e-6)) continue;
                    float e = length(uK.xy * q.xy / q.z + uK.zw - imageAt(m));
                    if (!(e <= uThreshold)) continue;
                    ++count;
                    sum += e;
                }
                if (count > bestCount || (count == bestCount && sum < bestErr)) {
                    bestCount = count;
                    bestErr = sum;
                }
            }
        }
    }
    res[pair * 2u] = bestCount;
    res[pair * 2u + 1u] = floatBitsToUint(bestErr);
}
)GLSL";

// Mirrors kernelWarpPixel. Four output pixels per word, so no two invocations share one.
const char* const kWarpSource = R"GLSL(#version 310 es
layout(local_size_x = 64) in;
precision highp float;
precision highp int;
layout(std430, binding = 0) readonly buffer Src { uint src[]; };
layout(std430, binding = 1) writeonly buffer Dst { uint dst[]; };
uniform int uKind;
uniform ivec2 uSrc;
uniform ivec2 uDst;
uniform ivec4 uRoi;
uniform mat3 uInv;
uniform float uStep;

float at(int x, int y) {
    uint i = uint(y) * uint(uSrc.x) + uint(x);
    return float((src[i >> 2] >> ((i & 3u) * 8u)) & 255u);
}
float atBorder(int x, int y) { return (x >= 0 && y >= 0 && x < uSrc.x && y < uSrc.y) ? at(x, y) : 0.0; }

float pixel(int x, int y) {
    if (uKind == 0) {
        vec3 p = uInv * vec3(float(x), float(y), 1.0);
        float iz = p.z != 0.0 ? 1.0 / p.z : 0.0;
        vec2 s = p.xy * iz;
        if (!(s.x > -1.0 && s.y > -1.0 && s.x < float(uSrc.x) && s.y < float(uSrc.y))) return 0.0;
        ivec2 i = ivec2(floor(s));
        vec2 f = s - vec2(i);
        return mix(mix(atBorder(i.x, i.y), atBorder(i.x + 1, i.y), f.x),
                   mix(atBorder(i.x, i.y + 1), atBorder(i.x + 1, i.y + 1), f.x), f.y);
    }
    int sw = uRoi.z;
    int sh = uRoi.w;
    if (uKind == 1) {
        vec2 s = (vec2(float(x), float(y)) + 0.5) * uStep - 0.5;
        s = clamp(s, vec2(0.0), vec2(float(sw - 1), float(sh - 1)));
        ivec2 i = ivec2(s);
        ivec2 j = min(i + 1, ivec2(sw - 1, sh - 1));
        vec2 f = s - vec2(i);
        return mix(mix(at(uRoi.x + i.x, uRoi.y + i.y), at(uRoi.x + j.x, uRoi.y + i.y), f.x),
                   mix(at(uRoi.x + i.x, uRoi.y + j.y), at(uRoi.x + j.x, uRoi.y + j.y), f.x), f.y);
    }
    float ax = float(x) * uStep;
    float bx = min(ax + uStep, float(sw));
    float ay = float(y) * uStep;
    float by = min(ay + uStep, float(sh));
    float sum = 0.0;
    float total = 0.0;
    for (int py = int(ay); py < sh && float(py) < by; ++py) {
        float wy = min(float(py + 1), by) - max(float(py), ay);
        for (int px = int(ax); px < sw && float(px) < bx; ++px) {
            float ww = wy * (min(float(px + 1), bx) - max(float(px), ax));
            sum += ww * at(uRoi.x + px, uRoi.y + py);
            total += ww;
        }
    }
    return total > 0.0 ? sum / total : 0.0;
}

void main() {
    uint word = gl_GlobalInvocationID.x;
    uint perRow = uint(uDst.x + 3) / 4u;
    if (word >= perRow * uint(uDst.y)) return;
    int y = int(word / perRow);
    int x0 = int(word % perRow) * 4;
    uint four = 0u;
    for (int b = 0; b < 4; ++b) {
        if (x0 + b >= uDst.x) break;
        four |= uint(clamp(floor(pixel(x0 + b, y) + 0.5), 0.0, 255.0)) << uint(b * 8);
    }
    dst[word] = four;
}
)GLSL";

// The next four mirror spSelect and spSample. One cell per invocation.
const char* const kSoftmaxSource = R"GLSL(#version 310 es
layout(local_size_x = 64) in;
precision highp float;
precision highp int;
layout(std430, binding = 0) readonly buffer Semi { float semi[]; };
layout(std430, binding = 1) writeonly buffer Scores { float score[]; };
uniform uint uHc;
uniform uint uWc;
void main() {
    uint cell = gl_GlobalInvocationID.x;
    uint cells = uHc * uWc;
    if (cell >= cells) return;
    float vals[65];
    float mx = semi[cell];
    for (uint k = 1u; k < 65u; ++k) mx = max(mx, semi[k * cells + cell]);
    float sum = 0.0;
    for (uint k = 0u; k < 65u; ++k) {
        vals[k] = exp(semi[k * cells + cell] - mx);
        sum += vals[k];
    }
    uint r = cell / uWc;
    uint c = cell % uWc;
    for (uint dy = 0u; dy < 8u; ++dy)
        for (uint dx = 0u; dx < 8u; ++dx)
            score[(r * 8u + dy) * (uWc * 8u) + c * 8u + dx] = vals[dy * 8u + dx] / sum;
}
)GLSL";

// One pixel per invocation; survivors are appended in any order (the rank kernel orders them).
const char* const kNmsSource = R"GLSL(#version 310 es
layout(local_size_x = 64) in;
precision highp float;
precision highp int;
layout(std430, binding = 0) readonly buffer Scores { float score[]; };
layout(std430, binding = 1) buffer Cand { uint count; uint pad; uint data[]; };
uniform int uW;
uniform int uH;
uniform int uValidW;
uniform int uValidH;
uniform uint uCap;
uniform float uThresh;
void main() {
    int p = int(gl_GlobalInvocationID.x);
    if (p >= uW * uH) return;
    int x = p % uW;
    int y = p / uW;
    if (x < 4 || y < 4 || x >= min(uW - 4, uValidW) || y >= min(uH - 4, uValidH)) return;
    float v = score[p];
    if (!(v >= uThresh)) return;
    for (int dr = -4; dr <= 4; ++dr)
        for (int dc = -4; dc <= 4; ++dc)
            if (score[(y + dr) * uW + x + dc] > v) return;
    uint slot = atomicAdd(count, 1u);
    if (slot < uCap) {
        data[slot * 2u] = uint(p);
        data[slot * 2u + 1u] = floatBitsToUint(v);
    }
}
)GLSL";

// Each candidate counts those ahead of it (stronger, or equal at a lower pixel): its place, independent of
// the order the NMS invocations ran in. The first uMax go after the candidate list.
const char* const kRankSource = R"GLSL(#version 310 es
layout(local_size_x = 64) in;
precision highp float;
precision highp int;
layout(std430, binding = 1) buffer Cand { uint count; uint pad; uint data[]; };
uniform uint uCap;
uniform uint uMax;
void main() {
    uint i = gl_GlobalInvocationID.x;
    uint n = min(count, uCap);
    if (i >= n) return;
    uint idx = data[i * 2u];
    uint bits = data[i * 2u + 1u];
    float s = uintBitsToFloat(bits);
    uint rank = 0u;
    for (uint j = 0u; j < n; ++j) {
        float sj = uintBitsToFloat(data[j * 2u + 1u]);
        if (sj > s || (sj == s && data[j * 2u] < idx)) {
            ++rank;
            if (rank >= uMax) return;
        }
    }
    data[(uCap + rank) * 2u] = idx;
    data[(uCap + rank) * 2u + 1u] = bits;
}
)GLSL";

// One keypoint per invocation, written straight into the matcher's query rows.
const char* const kSampleSource = R"GLSL(#version 310 es
layout(local_size_x = 8) in;
precision highp float;
precision highp int;
layout(std430, binding = 0) readonly buffer Desc { float desc[]; };
layout(std430, binding = 1) readonly buffer Cand { uint count; uint pad; uint data[]; };
layout(std430, binding = 2) buffer Rows { uint rows[]; };
uniform int uHd;
uniform int uWd;
uniform uint uCap;
uniform uint uMax;
uniform uint uOut;
void main() {
    uint i = gl_GlobalInvocationID.x;
    if (i >= min(min(count, uCap), uMax)) return;
    int idx = int(data[(uCap + i) * 2u]);
    float x = float(idx % (uWd * 8));
    float y = float(idx / (uWd * 8));
    float u = clamp(x / 8.0, 0.0, float(uWd - 1));
    float v = clamp(y / 8.0, 0.0, float(uHd - 1));
    int u0 = int(u);
    int v0 = int(v);
    int u1 = min(uWd - 1, u0 + 1);
    int v1 = min(uHd - 1, v0 + 1);
    float fu = u - float(u0);
    float fv = v - float(v0);
    float row[256];
    float len = 1e-8;
    for (int d = 0; d < 256; ++d) {
        int base = d * uHd * uWd;
        float val = desc[base + v0 * uWd + u0] * (1.0 - fu) * (1.0 - fv)
                  + desc[base + v0 * uWd + u1] * fu * (1.0 - fv)
                  + desc[base + v1 * uWd + u0] * (1.0 - fu) * fv
                  + desc[base + v1 * uWd + u1] * fu * fv;
        row[d] = val;
        len += val * val;
    }
    len = sqrt(len);
    for (int d = 0; d < 256; ++d) rows[uOut + i * 256u + uint(d)] = floatBitsToUint(row[d] / len);
}
)GLSL";

constexpr GLuint64 kTimeoutNs = 1000000000ull;
constexpr size_t kMaxBufferBytes = 64u << 20;
constexpr uint32_t kUnwritten = 0xffffffffu;

struct Context {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    GLuint matchProgram = 0, uprightProgram = 0;
    GLuint warpProgram = 0, softmaxProgram = 0, nmsProgram = 0, rankProgram = 0, sampleProgram = 0;
    bool warps = false, superPoint = false;   // optional: built and agreed with the CPU
    // match in, match out, correspondences, pairs, scores, no-count, warp source
    GLuint buffers[7] = {0, 0, 0, 0, 0, 0, 0};
    std::vector<GLuint> extra;                // per warp, and four per SuperPoint image
    GLsync uprightSync = nullptr;
    size_t pairCount = 0;
};

thread_local bool tAllowed = false;
thread_local bool tDead = false;       // a failure: this thread stays on the CPU
thread_local Context* tContext = nullptr;

void destroyContext() {
    Context* c = tContext;
    tContext = nullptr;
    if (!c) return;
    if (c->context != EGL_NO_CONTEXT) {
        // Destroying the context frees its programs, buffers and syncs.
        eglMakeCurrent(c->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        eglDestroyContext(c->display, c->context);
    }
    if (c->surface != EGL_NO_SURFACE) eglDestroySurface(c->display, c->surface);
    eglReleaseThread();
    delete c;
}

bool fail(const char* what) {
    GPU_LOG("ARDIAG gpu: %s (gl 0x%x egl 0x%x): reloc stays on the CPU", what,
            eglGetCurrentContext() != EGL_NO_CONTEXT ? (unsigned)glGetError() : 0u, (unsigned)eglGetError());
    tDead = true;
    destroyContext();
    return false;
}

GLuint buildProgram(const char* source) {
    const GLuint shader = glCreateShader(GL_COMPUTE_SHADER);
    if (!shader) return 0;
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint ok = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[512] = {0};
        glGetShaderInfoLog(shader, sizeof(log) - 1, nullptr, log);
        GPU_LOG("ARDIAG gpu: shader: %s", log);
        glDeleteShader(shader);
        return 0;
    }
    const GLuint program = glCreateProgram();
    glAttachShader(program, shader);
    glLinkProgram(program);
    glDeleteShader(shader);
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    if (ok != GL_TRUE) {
        glDeleteProgram(program);
        return 0;
    }
    return program;
}

void upload(GLuint buffer, const void* data, size_t bytes) {
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
    glBufferData(GL_SHADER_STORAGE_BUFFER, (GLsizeiptr)bytes, data, GL_STREAM_DRAW);
}

GLsync fence() {
    glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
    const GLsync sync = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
    glFlush();
    return sync;
}

bool await(GLsync sync) {
    if (!sync) return false;
    const GLenum waited = glClientWaitSync(sync, GL_SYNC_FLUSH_COMMANDS_BIT, kTimeoutNs);
    glDeleteSync(sync);
    return waited == GL_ALREADY_SIGNALED || waited == GL_CONDITION_SATISFIED;
}

/** After await: [bytes] of [buffer] from [offset]. */
bool copyOut(GLuint buffer, size_t offset, void* out, size_t bytes) {
    if (bytes == 0) return true;
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
    const void* mapped = glMapBufferRange(GL_SHADER_STORAGE_BUFFER, (GLintptr)offset, (GLsizeiptr)bytes,
                                          GL_MAP_READ_BIT);
    if (!mapped) return false;
    std::memcpy(out, mapped, bytes);
    return glUnmapBuffer(GL_SHADER_STORAGE_BUFFER) == GL_TRUE && glGetError() == GL_NO_ERROR;
}

bool readBack(GLsync sync, GLuint buffer, void* out, size_t bytes) {
    return await(sync) && copyOut(buffer, 0, out, bytes);
}

/** The first [n] of the context's spare buffers, made on demand. */
const GLuint* extraBuffers(size_t n) {
    Context& c = *tContext;
    while (c.extra.size() < n) {
        GLuint b = 0;
        glGenBuffers(1, &b);
        c.extra.push_back(b);
    }
    return c.extra.data();
}

void between() { glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT); }

GLint uniformOf(GLuint program, const char* name) { return glGetUniformLocation(program, name); }

/** One job's place in the shared input and output buffers, in 32-bit words. */
struct Span {
    uint32_t query, train, out, words;
    int cands;
};

/** Appends [m]'s rows (bit patterns, unchanged) and returns where they start. */
uint32_t append(std::vector<uint32_t>& data, const cv::Mat& m) {
    const uint32_t at = (uint32_t)data.size();
    const size_t rowBytes = (size_t)m.cols * m.elemSize();
    const size_t rowWords = rowBytes / 4;
    data.resize(data.size() + rowWords * (size_t)m.rows);
    for (int r = 0; r < m.rows; ++r) std::memcpy(data.data() + at + rowWords * (size_t)r, m.ptr(r), rowBytes);
    return at;
}

/**
 * SuperPoint post-processing of every image, then the matching kernel over every job, in one submission and
 * one readback; without the CPU-side finishing: [out] holds (distance bits, row) and [picked] each image's
 * keypoints. False with [broken] false means only that this input is too big for the GPU path.
 */
bool runBatch(std::vector<SpImage>& images, std::vector<Job>& jobs, const std::vector<int>& queryImage,
              float thresh, int maxKps, std::vector<Span>& spans, std::vector<uint32_t>& out,
              std::vector<std::vector<Selected>>& picked, bool& broken) {
    broken = false;
    if (!images.empty() && (maxKps < 1 || maxKps > kSpMaxCandidates)) return false;
    const size_t queryWords = (size_t)maxKps * kSpDim;
    std::vector<uint32_t> data;
    std::vector<uint32_t> rowsAt;
    for (const SpImage& im : images) {
        if (!spSupported(im)) return false;
        rowsAt.push_back((uint32_t)data.size());
        data.resize(data.size() + queryWords, 0u);
    }
    // A train set shared by jobs (the wall, every pass) is uploaded once.
    struct Uploaded { const uchar* ptr; int rows; uint32_t at; };
    std::vector<Uploaded> trains;
    size_t outWords = 0;
    spans.clear();
    for (size_t i = 0; i < jobs.size(); ++i) {
        const Job& j = jobs[i];
        const int from = i < queryImage.size() ? queryImage[i] : -1;
        Span s;
        int rows;
        if (from >= 0) {
            if ((size_t)from >= images.size() || j.k < 1 || j.k > kMaxK || j.train.empty() ||
                j.train.type() != CV_32FC1 || j.train.cols != kSpDim) return false;
            s.words = kSpDim;
            s.cands = std::min(j.k + kL2Spare, j.train.rows);
            s.query = rowsAt[(size_t)from];
            rows = maxKps;
        } else {
            if (!jobSupported(j)) return false;
            s.words = (uint32_t)((size_t)j.query.cols * j.query.elemSize() / 4);
            s.cands = candidatesFor(j);
            s.query = append(data, j.query);
            rows = j.query.rows;
        }
        s.train = kUnwritten;
        for (const Uploaded& u : trains)
            if (u.ptr == j.train.data && u.rows == j.train.rows) s.train = u.at;
        if (s.train == kUnwritten) {
            s.train = append(data, j.train);
            trains.push_back(Uploaded{j.train.data, j.train.rows, s.train});
        }
        s.out = (uint32_t)outWords;
        outWords += (size_t)rows * (size_t)s.cands * 2;
        spans.push_back(s);
        if (data.size() * 4 > kMaxBufferBytes || outWords * 4 > kMaxBufferBytes) return false;
    }
    if (data.size() * 4 > kMaxBufferBytes) return false;
    broken = true;
    Context& c = *tContext;
    out.assign(std::max<size_t>(outWords, 1), kUnwritten);
    upload(c.buffers[0], data.data(), data.size() * 4);
    upload(c.buffers[1], out.data(), out.size() * 4);
    upload(c.buffers[5], out.data(), 4);

    // Per image: semi, desc, scores, candidates ([count, pad, cap pairs, maxKps ranked pairs]).
    const GLuint* buf = extraBuffers(images.size() * 4);
    std::vector<uint32_t> empty(2 + (size_t)(kSpMaxCandidates + (images.empty() ? 0 : maxKps)) * 2, kUnwritten);
    empty[0] = 0u;
    empty[1] = 0u;
    for (size_t i = 0; i < images.size(); ++i) {
        const SpImage& im = images[i];
        upload(buf[i * 4], im.semi.data, im.semi.total() * 4);
        upload(buf[i * 4 + 1], im.desc.data, im.desc.total() * 4);
        upload(buf[i * 4 + 2], nullptr, (size_t)im.semi.size[2] * 8 * (size_t)im.semi.size[3] * 8 * 4);
        upload(buf[i * 4 + 3], empty.data(), empty.size() * 4);
    }
    if (!images.empty()) {
        GLuint p = c.softmaxProgram;
        glUseProgram(p);
        for (size_t i = 0; i < images.size(); ++i) {
            const int Hc = images[i].semi.size[2], Wc = images[i].semi.size[3];
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, buf[i * 4]);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, buf[i * 4 + 2]);
            glUniform1ui(uniformOf(p, "uHc"), (GLuint)Hc);
            glUniform1ui(uniformOf(p, "uWc"), (GLuint)Wc);
            glDispatchCompute((GLuint)((Hc * Wc + 63) / 64), 1, 1);
        }
        between();
        p = c.nmsProgram;
        glUseProgram(p);
        for (size_t i = 0; i < images.size(); ++i) {
            const int H = images[i].semi.size[2] * 8, W = images[i].semi.size[3] * 8;
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, buf[i * 4 + 2]);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, buf[i * 4 + 3]);
            glUniform1i(uniformOf(p, "uW"), W);
            glUniform1i(uniformOf(p, "uH"), H);
            glUniform1i(uniformOf(p, "uValidW"), images[i].validW);
            glUniform1i(uniformOf(p, "uValidH"), images[i].validH);
            glUniform1ui(uniformOf(p, "uCap"), (GLuint)kSpMaxCandidates);
            glUniform1f(uniformOf(p, "uThresh"), thresh);
            glDispatchCompute((GLuint)((W * H + 63) / 64), 1, 1);
        }
        between();
        p = c.rankProgram;
        glUseProgram(p);
        glUniform1ui(uniformOf(p, "uCap"), (GLuint)kSpMaxCandidates);
        glUniform1ui(uniformOf(p, "uMax"), (GLuint)maxKps);
        for (size_t i = 0; i < images.size(); ++i) {
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, buf[i * 4 + 3]);
            glDispatchCompute((GLuint)((kSpMaxCandidates + 63) / 64), 1, 1);
        }
        between();
        p = c.sampleProgram;
        glUseProgram(p);
        glUniform1ui(uniformOf(p, "uCap"), (GLuint)kSpMaxCandidates);
        glUniform1ui(uniformOf(p, "uMax"), (GLuint)maxKps);
        for (size_t i = 0; i < images.size(); ++i) {
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, buf[i * 4 + 1]);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, buf[i * 4 + 3]);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, c.buffers[0]);
            glUniform1i(uniformOf(p, "uHd"), images[i].desc.size[2]);
            glUniform1i(uniformOf(p, "uWd"), images[i].desc.size[3]);
            glUniform1ui(uniformOf(p, "uOut"), rowsAt[i]);
            glDispatchCompute((GLuint)((maxKps + 7) / 8), 1, 1);
        }
        between();
    }
    const GLuint p = c.matchProgram;
    glUseProgram(p);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, c.buffers[0]);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, c.buffers[1]);
    for (size_t i = 0; i < jobs.size(); ++i) {
        const Job& j = jobs[i];
        const Span& s = spans[i];
        const int from = i < queryImage.size() ? queryImage[i] : -1;
        const int rows = from >= 0 ? maxKps : j.query.rows;
        const bool isFloat = from >= 0 || j.query.type() == CV_32FC1;
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, from >= 0 ? buf[(size_t)from * 4 + 3] : c.buffers[5]);
        glUniform1i(uniformOf(p, "uCounted"), from >= 0 ? 1 : 0);
        glUniform1ui(uniformOf(p, "uQueryOff"), s.query);
        glUniform1ui(uniformOf(p, "uTrainOff"), s.train);
        glUniform1ui(uniformOf(p, "uOutOff"), s.out);
        glUniform1ui(uniformOf(p, "uQueries"), (GLuint)rows);
        glUniform1ui(uniformOf(p, "uTrain"), (GLuint)j.train.rows);
        glUniform1ui(uniformOf(p, "uWords"), s.words);
        glUniform1i(uniformOf(p, "uCands"), s.cands);
        glUniform1i(uniformOf(p, "uFloat"), isFloat ? 1 : 0);
        glDispatchCompute((GLuint)((rows + 63) / 64), 1, 1);   // jobs write disjoint ranges
    }

    // One wait; everything is then read.
    if (!await(fence())) return false;
    if (!copyOut(c.buffers[1], 0, out.data(), outWords * 4)) return false;
    picked.assign(images.size(), std::vector<Selected>());
    for (size_t i = 0; i < images.size(); ++i) {
        SpImage& im = images[i];
        uint32_t count = 0;
        if (!copyOut(buf[i * 4 + 3], 0, &count, 4)) return false;
        if (count > (uint32_t)kSpMaxCandidates) {
            broken = false;
            return false;
        }
        const int n = (int)std::min(count, (uint32_t)maxKps);
        static_assert(sizeof(Selected) == 8, "std430 layout");
        picked[i].resize((size_t)n);
        if (!copyOut(buf[i * 4 + 3], (2 + (size_t)kSpMaxCandidates * 2) * 4, picked[i].data(), (size_t)n * 8))
            return false;
        im.kps.clear();
        im.descs = cv::Mat();
        if (n == 0) continue;
        im.descs.create(n, kSpDim, CV_32F);
        if (!copyOut(c.buffers[0], (size_t)rowsAt[i] * 4, im.descs.data, (size_t)n * kSpDim * 4)) return false;
        const uint32_t W = (uint32_t)im.semi.size[3] * 8;
        for (const Selected& k : picked[i])
            im.kps.emplace_back((float)(k.idx % W), (float)(k.idx / W), 1.0f, -1.0f, k.score);
    }
    for (size_t i = 0; i < jobs.size() && i < queryImage.size(); ++i)
        if (queryImage[i] >= 0) jobs[i].query = images[(size_t)queryImage[i]].descs;
    return true;
}

bool finishJobs(std::vector<Job>& jobs, const std::vector<Span>& spans, const std::vector<uint32_t>& out) {
    for (size_t i = 0; i < jobs.size(); ++i) {
        Job& j = jobs[i];
        const Span& s = spans[i];
        j.matches.assign((size_t)j.query.rows, std::vector<cv::DMatch>());
        if (j.query.rows == 0) continue;   // an image with no keypoints
        for (int q = 0; q < j.query.rows; ++q) {
            Cand cand[kMaxCandidates];
            const uint32_t* at = out.data() + s.out + (size_t)q * (size_t)s.cands * 2;
            for (int k = 0; k < s.cands; ++k) {
                std::memcpy(&cand[k].dist, at + k * 2, 4);
                cand[k].idx = at[k * 2 + 1];
            }
            if (!finishRow(j, q, cand, s.cands, j.matches[(size_t)q])) return false;
        }
        // The candidate check cannot see a neighbour the kernel never returned: redo two queries whole.
        for (int q : {0, j.query.rows / 2})
            if (!sameRow(j.matches[(size_t)q], cpuRow(j, q))) return false;
    }
    return true;
}

/** The warp kernel over every job: one upload of [gray], one readback. */
bool runWarps(const cv::Mat& gray, std::vector<Warp>& warps) {
    Context& c = *tContext;
    std::vector<uint32_t> src(((size_t)gray.cols * (size_t)gray.rows + 3) / 4, 0u);
    for (int r = 0; r < gray.rows; ++r)
        std::memcpy(reinterpret_cast<uint8_t*>(src.data()) + (size_t)r * (size_t)gray.cols, gray.ptr(r),
                    (size_t)gray.cols);
    upload(c.buffers[6], src.data(), src.size() * 4);
    const GLuint* buf = extraBuffers(warps.size());
    const GLuint p = c.warpProgram;
    glUseProgram(p);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, c.buffers[6]);
    for (size_t i = 0; i < warps.size(); ++i) {
        const Warp& w = warps[i];
        const size_t words = (size_t)((w.size.width + 3) / 4) * (size_t)w.size.height;
        upload(buf[i], nullptr, words * 4);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, buf[i]);
        const cv::Matx33f inv = warpInverse(w);
        glUniform1i(uniformOf(p, "uKind"), (GLint)w.kind);
        glUniform2i(uniformOf(p, "uSrc"), gray.cols, gray.rows);
        glUniform2i(uniformOf(p, "uDst"), w.size.width, w.size.height);
        glUniform4i(uniformOf(p, "uRoi"), w.roi.x, w.roi.y, w.roi.width, w.roi.height);
        glUniformMatrix3fv(uniformOf(p, "uInv"), 1, GL_TRUE, inv.val);
        glUniform1f(uniformOf(p, "uStep"), (float)(1.0 / w.scale));
        glDispatchCompute((GLuint)((words + 63) / 64), 1, 1);
    }
    if (!await(fence())) return false;
    for (size_t i = 0; i < warps.size(); ++i) {
        Warp& w = warps[i];
        const size_t stride = (size_t)((w.size.width + 3) / 4) * 4;
        std::vector<uint8_t> bytes(stride * (size_t)w.size.height);
        if (!copyOut(buf[i], 0, bytes.data(), bytes.size())) return false;
        w.out.create(w.size, CV_8UC1);
        for (int r = 0; r < w.size.height; ++r)
            std::memcpy(w.out.ptr(r), bytes.data() + stride * (size_t)r, (size_t)w.size.width);
        // A few pixels against the kernel's C++ twin: a broken dispatch shows.
        const cv::Matx33f inv = warpInverse(w);
        for (int k = 1; k <= 5; ++k) {
            const int x = (w.size.width - 1) * k / 6, y = (w.size.height - 1) * ((k * 2) % 5 + 1) / 6;
            if (std::abs((int)w.out.at<uint8_t>(y, x) - (int)kernelWarpPixel(gray, w, inv, x, y)) > 3) return false;
        }
    }
    return true;
}

bool dispatchUpright(const std::vector<Pair>& pairs, const std::vector<cv::Point3f>& obj,
                     const std::vector<cv::Point2f>& img, const double K4[4], const cv::Vec3d& upObj,
                     const cv::Vec3d& upCam, double loosePx) {
    static_assert(sizeof(Score) == 8 && sizeof(Pair) == 8, "std430 layout");
    Context& c = *tContext;
    std::vector<float> corr(obj.size() * 5);
    for (size_t i = 0; i < obj.size(); ++i) {
        float* at = corr.data() + i * 5;
        at[0] = obj[i].x; at[1] = obj[i].y; at[2] = obj[i].z; at[3] = img[i].x; at[4] = img[i].y;
    }
    const std::vector<uint32_t> unwritten(pairs.size() * 2, kUnwritten);
    upload(c.buffers[2], corr.data(), corr.size() * sizeof(float));
    upload(c.buffers[3], pairs.data(), pairs.size() * sizeof(Pair));
    upload(c.buffers[4], unwritten.data(), unwritten.size() * 4);
    const cv::Matx33f Ad = (cv::Matx33f)gravitypnp::rotationToZ(upObj);
    const cv::Matx33f Ac = (cv::Matx33f)gravitypnp::rotationToZ(upCam);
    const GLuint p = c.uprightProgram;
    glUseProgram(p);
    for (GLuint b = 0; b < 3; ++b) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, b, c.buffers[2 + b]);
    glUniform1ui(uniformOf(p, "uCorrCount"), (GLuint)obj.size());
    glUniform1ui(uniformOf(p, "uPairCount"), (GLuint)pairs.size());
    glUniform4f(uniformOf(p, "uK"), (float)K4[0], (float)K4[1], (float)K4[2], (float)K4[3]);
    glUniformMatrix3fv(uniformOf(p, "uAd"), 1, GL_TRUE, Ad.val);   // cv::Matx is row-major
    glUniformMatrix3fv(uniformOf(p, "uAc"), 1, GL_TRUE, Ac.val);
    glUniform1f(uniformOf(p, "uThreshold"), (float)loosePx);
    glDispatchCompute((GLuint)((pairs.size() + 15) / 16), 1, 1);
    if (c.uprightSync) glDeleteSync(c.uprightSync);   // left behind by a pass that threw
    c.uprightSync = fence();
    c.pairCount = pairs.size();
    return c.uprightSync != nullptr && glGetError() == GL_NO_ERROR;
}

bool readUpright(std::vector<Score>& scores) {
    Context& c = *tContext;
    const GLsync sync = c.uprightSync;
    c.uprightSync = nullptr;
    // An unwritten score keeps its all-ones count, which finishUpright rejects.
    scores.assign(c.pairCount, Score{kUnwritten, 0.0f});
    return !scores.empty() && readBack(sync, c.buffers[4], scores.data(), scores.size() * sizeof(Score));
}

/** A new context has to reproduce the CPU on known inputs before it is believed. */
bool selfTest() {
    cv::RNG rng((uint64_t)11);
    for (const int type : {CV_8UC1, CV_32FC1}) {
        Job job;
        job.k = 8;
        job.query.create(70, 32, type);
        job.train.create(90, 32, type);
        const double hi = type == CV_8UC1 ? 256.0 : 1.0;
        rng.fill(job.query, cv::RNG::UNIFORM, 0.0, hi);
        rng.fill(job.train, cv::RNG::UNIFORM, 0.0, hi);
        job.train.row(3).copyTo(job.train.row(40));   // a tie
        job.train.row(3).copyTo(job.query.row(1));
        std::vector<Job> jobs{job};
        std::vector<SpImage> none;
        std::vector<Span> spans;
        std::vector<uint32_t> out;
        std::vector<std::vector<Selected>> picked;
        bool broken = false;
        if (!runBatch(none, jobs, {}, 0.0f, 0, spans, out, picked, broken) || !finishJobs(jobs, spans, out))
            return false;
        for (int q = 0; q < job.query.rows; ++q)
            if (!sameRow(jobs[0].matches[(size_t)q], cpuRow(job, q))) return false;
    }
    const double K4[4] = {600.0, 600.0, 320.0, 240.0};
    const cv::Vec3d up(0.0, -1.0, 0.0);
    std::vector<cv::Point3f> obj;
    std::vector<cv::Point2f> img;
    for (int i = 0; i < 16; ++i) {
        const float x = 0.3f * (float)(i % 4) - 0.5f, y = 0.25f * (float)(i / 4) - 0.4f;
        const float z = 3.0f + 0.05f * (float)(i % 3);
        obj.emplace_back(x, y, z);
        img.emplace_back((float)(K4[0] * (x + 0.1f) / z + K4[2]), (float)(K4[1] * (y + 0.05f) / z + K4[3]));
    }
    std::vector<Score> scores;
    if (!dispatchUpright(uprightPairs(obj), obj, img, K4, up, up, 2.0) || !readUpright(scores)) return false;
    uint32_t most = 0;
    for (const Score& s : scores) {
        if (s.count > 16u) return false;
        most = std::max(most, s.count);
    }
    return most == 16u;
}

/** The warp kernel against OpenCV on a smooth image, every kind. */
bool selfTestWarps() {
    cv::RNG rng((uint64_t)23);
    cv::Mat noise(73, 97, CV_8UC1), gray;
    rng.fill(noise, cv::RNG::UNIFORM, 0.0, 256.0);
    cv::GaussianBlur(noise, gray, cv::Size(7, 7), 1.5);
    cv::Mat H(3, 3, CV_64F);
    const double h[9] = {0.95, 0.08, 3.0, -0.06, 1.04, 2.0, 0.0004, -0.0003, 1.0};
    for (int i = 0; i < 9; ++i) H.at<double>(i / 3, i % 3) = h[i];
    std::vector<Warp> warps{perspectiveWarp(H, gray.size()), resizeWarp(cv::Rect(9, 7, 61, 45), 2.0),
                            resizeWarp(cv::Rect(0, 0, 97, 73), 0.5), resizeWarp(cv::Rect(3, 2, 80, 60), 0.75)};
    if (!runWarps(gray, warps)) return false;
    for (const Warp& w : warps) {
        Warp cpu = w;
        cpu.out = cv::Mat();
        cpuWarp(gray, cpu);
        if (cpu.out.size() != w.out.size()) return false;
        cv::Mat diff;
        cv::absdiff(cpu.out, w.out, diff);
        if (cv::mean(diff)[0] > 1.5 || cv::countNonZero(diff > 4) > (int)diff.total() / 50) return false;
    }
    return true;
}

/** The post-processing chain, into matching, against spSelect / spSample on a random network output. */
bool selfTestSuperPoint() {
    cv::RNG rng((uint64_t)31);
    const int semiSize[4] = {1, kSpBins, 12, 16}, descSize[4] = {1, kSpDim, 12, 16};
    std::vector<SpImage> images(1);
    SpImage& im = images[0];
    im.semi.create(4, semiSize, CV_32F);
    im.desc.create(4, descSize, CV_32F);
    cv::Mat semiFlat(1, (int)im.semi.total(), CV_32F, im.semi.data);
    cv::Mat descFlat(1, (int)im.desc.total(), CV_32F, im.desc.data);
    rng.fill(semiFlat, cv::RNG::UNIFORM, -3.0, 3.0);
    rng.fill(descFlat, cv::RNG::UNIFORM, -1.0, 1.0);
    im.validW = 120;
    im.validH = 90;
    constexpr float kThresh = 0.05f;
    constexpr int kKeep = 40;
    Job job;
    job.k = 2;
    job.train.create(30, kSpDim, CV_32F);
    rng.fill(job.train, cv::RNG::UNIFORM, -1.0, 1.0);
    std::vector<Job> jobs{job};
    std::vector<Span> spans;
    std::vector<uint32_t> out;
    std::vector<std::vector<Selected>> picked;
    bool broken = false;
    if (!runBatch(images, jobs, {0}, kThresh, kKeep, spans, out, picked, broken) || !finishJobs(jobs, spans, out))
        return false;
    if (!spPlausible(im, picked[0], kThresh)) return false;
    const std::vector<Selected> cpu = spSelect(im.semi.ptr<float>(), 12, 16, im.validW, im.validH, kThresh, kKeep);
    if (cpu.empty()) return false;
    int shared = 0;
    for (const Selected& a : cpu)
        for (const Selected& b : picked[0]) shared += a.idx == b.idx ? 1 : 0;
    const int slack = 1 + (int)cpu.size() / 20;
    return std::abs((int)cpu.size() - (int)picked[0].size()) <= slack && shared >= (int)cpu.size() - slack;
}

/** The calling thread's context, created on first use. False = use the CPU. */
bool ready() {
    if (!tAllowed || tDead) return false;
    char value[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.graffitixr.gpu", value) > 0 && value[0] == '0') return false;
    if (tContext) return true;
    if (eglGetCurrentContext() != EGL_NO_CONTEXT) return false;   // someone else's thread after all
    tContext = new Context();
    Context& c = *tContext;
    c.display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (c.display == EGL_NO_DISPLAY || !eglInitialize(c.display, nullptr, nullptr)) return fail("no EGL display");
    const EGLint configAttribs[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
                                    EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_NONE};
    EGLConfig config = nullptr;
    EGLint configs = 0;
    if (!eglChooseConfig(c.display, configAttribs, &config, 1, &configs) || configs < 1) return fail("no config");
    // Low priority where the driver offers it, so the renderer's frames go first.
    const char* extensions = eglQueryString(c.display, EGL_EXTENSIONS);
    const bool priority = extensions && std::strstr(extensions, "EGL_IMG_context_priority");
    const EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3,
                                     priority ? EGL_CONTEXT_PRIORITY_LEVEL_IMG : EGL_NONE,
                                     EGL_CONTEXT_PRIORITY_LOW_IMG, EGL_NONE};
    c.context = eglCreateContext(c.display, config, EGL_NO_CONTEXT, contextAttribs);
    if (c.context == EGL_NO_CONTEXT) return fail("no context");
    const EGLint surfaceAttribs[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    c.surface = eglCreatePbufferSurface(c.display, config, surfaceAttribs);
    if (c.surface == EGL_NO_SURFACE) return fail("no surface");
    if (!eglMakeCurrent(c.display, c.surface, c.surface, c.context)) return fail("make current");
    GLint major = 0, minor = 0;
    glGetIntegerv(GL_MAJOR_VERSION, &major);
    glGetIntegerv(GL_MINOR_VERSION, &minor);
    if (major < 3 || (major == 3 && minor < 1)) return fail("OpenGL ES below 3.1");
    c.matchProgram = buildProgram(kMatchSource);
    c.uprightProgram = buildProgram(kUprightSource);
    if (!c.matchProgram || !c.uprightProgram) return fail("shader build");
    glGenBuffers(7, c.buffers);
    if (!selfTest()) return fail("self-test disagreed with the CPU");
    // The warps and the SuperPoint chain are extras: without them matching still runs here.
    c.warpProgram = buildProgram(kWarpSource);
    c.warps = c.warpProgram && selfTestWarps();
    c.softmaxProgram = buildProgram(kSoftmaxSource);
    c.nmsProgram = buildProgram(kNmsSource);
    c.rankProgram = buildProgram(kRankSource);
    c.sampleProgram = buildProgram(kSampleSource);
    c.superPoint = c.softmaxProgram && c.nmsProgram && c.rankProgram && c.sampleProgram && selfTestSuperPoint();
    while (glGetError() != GL_NO_ERROR) {}
    GPU_LOG("ARDIAG gpu: ready (ES %d.%d) warp=%d superpoint=%d", major, minor, c.warps ? 1 : 0,
            c.superPoint ? 1 : 0);
    return true;
}

}  // namespace

void attachThread() {
    tAllowed = true;
    tDead = false;
}

void releaseThread() {
    destroyContext();
    tAllowed = false;
}

bool matchBatch(std::vector<Job>& jobs) {
    if (jobs.empty()) return false;
    for (const Job& j : jobs)
        if (!jobSupported(j)) return false;
    if (!ready()) return false;
    std::vector<SpImage> none;
    std::vector<Span> spans;
    std::vector<uint32_t> out;
    std::vector<std::vector<Selected>> picked;
    bool broken = false;
    if (!runBatch(none, jobs, {}, 0.0f, 0, spans, out, picked, broken)) return broken ? fail("matching") : false;
    if (!finishJobs(jobs, spans, out)) return fail("matching disagreed with the CPU");
    return true;
}

bool warpBatch(const cv::Mat& gray, std::vector<Warp>& warps) {
    if (warps.empty()) return false;
    for (const Warp& w : warps)
        if (!warpSupported(gray, w)) return false;
    if (!ready() || !tContext->warps) return false;
    if (!runWarps(gray, warps)) return fail("warp");
    return true;
}

bool postAndMatch(std::vector<SpImage>& images, std::vector<Job>& jobs, const std::vector<int>& queryImage,
                  float scoreThresh, int maxKps) {
    if (images.empty() || queryImage.size() != jobs.size() || !ready() || !tContext->superPoint) return false;
    std::vector<Span> spans;
    std::vector<uint32_t> out;
    std::vector<std::vector<Selected>> picked;
    bool broken = false;
    if (!runBatch(images, jobs, queryImage, scoreThresh, maxKps, spans, out, picked, broken))
        return broken ? fail("post-processing") : false;
    for (size_t i = 0; i < images.size(); ++i)
        if (!spPlausible(images[i], picked[i], scoreThresh)) return fail("post-processing disagreed with the CPU");
    if (!finishJobs(jobs, spans, out)) return fail("matching disagreed with the CPU");
    return true;
}

bool submitUpright(const std::vector<Pair>& pairs, const std::vector<cv::Point3f>& obj,
                   const std::vector<cv::Point2f>& img, const double K4[4], const cv::Vec3d& upObj,
                   const cv::Vec3d& upCam, double loosePx) {
    if (pairs.empty() || obj.size() != img.size() || !ready()) return false;
    if (!dispatchUpright(pairs, obj, img, K4, upObj, upCam, loosePx)) return fail("hypothesis submit");
    return true;
}

bool collectUpright(std::vector<Score>& scores) {
    if (!tContext) return false;
    if (!readUpright(scores)) return fail("hypothesis readback");
    return true;
}

}  // namespace gpureloc

#endif  // __ANDROID__
