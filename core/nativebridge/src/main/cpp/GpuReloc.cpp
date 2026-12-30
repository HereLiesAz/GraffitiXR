// The device side of GpuReloc.h: an EGL context of the reloc thread's own (the renderer's is never
// touched, and the display is never terminated) and two compute kernels.
#include "include/GpuReloc.h"

#ifndef __ANDROID__

namespace gpureloc {
void attachThread() {}
void releaseThread() {}
bool matchBatch(std::vector<Job>&) { return false; }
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
    if (q >= uQueries) return;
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

constexpr GLuint64 kTimeoutNs = 1000000000ull;
constexpr size_t kMaxBufferBytes = 64u << 20;
constexpr uint32_t kUnwritten = 0xffffffffu;

struct Context {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    GLuint matchProgram = 0, uprightProgram = 0;
    GLuint buffers[5] = {0, 0, 0, 0, 0};   // match in, match out, correspondences, pairs, scores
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

bool readBack(GLsync sync, GLuint buffer, void* out, size_t bytes) {
    if (!sync) return false;
    const GLenum waited = glClientWaitSync(sync, GL_SYNC_FLUSH_COMMANDS_BIT, kTimeoutNs);
    glDeleteSync(sync);
    if (waited != GL_ALREADY_SIGNALED && waited != GL_CONDITION_SATISFIED) return false;
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
    const void* mapped = glMapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, (GLsizeiptr)bytes, GL_MAP_READ_BIT);
    if (!mapped) return false;
    std::memcpy(out, mapped, bytes);
    return glUnmapBuffer(GL_SHADER_STORAGE_BUFFER) == GL_TRUE && glGetError() == GL_NO_ERROR;
}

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

/** The matching kernel over every job, without the CPU-side finishing: [out] holds (distance bits, row). */
bool runMatch(const std::vector<Job>& jobs, std::vector<Span>& spans, std::vector<uint32_t>& out) {
    std::vector<uint32_t> data;
    // A train set shared by jobs (the wall, every pass) is uploaded once.
    struct Uploaded { const uchar* ptr; int rows; uint32_t at; };
    std::vector<Uploaded> trains;
    size_t outWords = 0;
    spans.clear();
    for (const Job& j : jobs) {
        if (!jobSupported(j)) return false;
        Span s;
        s.words = (uint32_t)((size_t)j.query.cols * j.query.elemSize() / 4);
        s.cands = candidatesFor(j);
        s.query = append(data, j.query);
        s.train = kUnwritten;
        for (const Uploaded& u : trains)
            if (u.ptr == j.train.data && u.rows == j.train.rows) s.train = u.at;
        if (s.train == kUnwritten) {
            s.train = append(data, j.train);
            trains.push_back(Uploaded{j.train.data, j.train.rows, s.train});
        }
        s.out = (uint32_t)outWords;
        outWords += (size_t)j.query.rows * (size_t)s.cands * 2;
        spans.push_back(s);
        if (data.size() * 4 > kMaxBufferBytes || outWords * 4 > kMaxBufferBytes) return false;
    }
    Context& c = *tContext;
    out.assign(outWords, kUnwritten);
    upload(c.buffers[0], data.data(), data.size() * 4);
    upload(c.buffers[1], out.data(), outWords * 4);
    const GLuint p = c.matchProgram;
    glUseProgram(p);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, c.buffers[0]);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, c.buffers[1]);
    for (size_t i = 0; i < jobs.size(); ++i) {
        const Job& j = jobs[i];
        const Span& s = spans[i];
        glUniform1ui(uniformOf(p, "uQueryOff"), s.query);
        glUniform1ui(uniformOf(p, "uTrainOff"), s.train);
        glUniform1ui(uniformOf(p, "uOutOff"), s.out);
        glUniform1ui(uniformOf(p, "uQueries"), (GLuint)j.query.rows);
        glUniform1ui(uniformOf(p, "uTrain"), (GLuint)j.train.rows);
        glUniform1ui(uniformOf(p, "uWords"), s.words);
        glUniform1i(uniformOf(p, "uCands"), s.cands);
        glUniform1i(uniformOf(p, "uFloat"), j.query.type() == CV_32FC1 ? 1 : 0);
        glDispatchCompute((GLuint)((j.query.rows + 63) / 64), 1, 1);   // jobs write disjoint ranges
    }
    return readBack(fence(), c.buffers[1], out.data(), outWords * 4);
}

bool finishJobs(std::vector<Job>& jobs, const std::vector<Span>& spans, const std::vector<uint32_t>& out) {
    for (size_t i = 0; i < jobs.size(); ++i) {
        Job& j = jobs[i];
        const Span& s = spans[i];
        j.matches.assign((size_t)j.query.rows, std::vector<cv::DMatch>());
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
        std::vector<Span> spans;
        std::vector<uint32_t> out;
        if (!runMatch(jobs, spans, out) || !finishJobs(jobs, spans, out)) return false;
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
    glGenBuffers(5, c.buffers);
    if (!selfTest()) return fail("self-test disagreed with the CPU");
    GPU_LOG("ARDIAG gpu: ready (ES %d.%d)", major, minor);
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
    std::vector<Span> spans;
    std::vector<uint32_t> out;
    if (!runMatch(jobs, spans, out)) return fail("matching");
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
