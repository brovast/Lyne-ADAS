// V4L2 capture for head units whose camera HAL refuses third-party opens (Camera2 dead, node usable).
//
// The driver hands us a full-size YUV/RGB frame; the detector wants a small square. Converting at
// full resolution would cost tens of milliseconds per frame on an automotive SoC, so the conversion
// samples straight into the destination size - the same trick the CameraX path uses.
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <linux/videodev2.h>

#define NBUF 3

typedef struct {
    int fd;
    void *mem[NBUF];
    size_t len[NBUF];
    int n;
    __u32 w, h, stride, pixfmt;
} cap_t;

static int xioctl(int fd, unsigned long req, void *arg) {
    int r;
    do { r = ioctl(fd, req, arg); } while (r == -1 && errno == EINTR);
    return r;
}

static inline int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

static inline int yuv2r(int y, int u, int v) { return clamp255((298 * (y - 16) + 409 * (v - 128) + 128) >> 8); }
static inline int yuv2g(int y, int u, int v) { return clamp255((298 * (y - 16) - 100 * (u - 128) - 208 * (v - 128) + 128) >> 8); }
static inline int yuv2b(int y, int u, int v) { return clamp255((298 * (y - 16) + 516 * (u - 128) + 128) >> 8); }

static void fill_rgba(cap_t *c, const unsigned char *base, jint *out, int outW, int outH) {
    const __u32 sw = c->w, sh = c->h;
    const __u32 stride = c->stride ? c->stride : sw;
    for (int y = 0; y < outH; y++) {
        const __u32 sy = (__u32) y * sh / (__u32) outH;
        const size_t yrow = (size_t) sy * stride;
        jint *dstRow = out + (size_t) y * outW;
        for (int x = 0; x < outW; x++) {
            const __u32 sx = (__u32) x * sw / (__u32) outW;
            int r, g, b;
            if (c->pixfmt == V4L2_PIX_FMT_NV12) {
                const int Y = base[yrow + sx];
                const size_t cIdx = (size_t) sh * stride + (size_t)(sy / 2) * stride + (sx & ~1u);
                const int U = base[cIdx];
                const int V = base[cIdx + 1];
                r = yuv2r(Y, U, V); g = yuv2g(Y, U, V); b = yuv2b(Y, U, V);
            } else if (c->pixfmt == V4L2_PIX_FMT_YUYV) {
                const size_t p = yrow + (size_t)(sx & ~1u) * 2;
                const int Y = base[p + (sx & 1u)];
                const int U = base[p + 1];
                const int V = base[p + 3];
                r = yuv2r(Y, U, V); g = yuv2g(Y, U, V); b = yuv2b(Y, U, V);
            } else { // AR24 / XR24: 32-bit BGRA / BGRX
                const size_t p = yrow + (size_t) sx * 4;
                b = base[p]; g = base[p + 1]; r = base[p + 2];
            }
            dstRow[x] = (jint)(0xFF000000u | ((__u32) r << 16) | ((__u32) g << 8) | (__u32) b);
        }
    }
}

JNIEXPORT jstring JNICALL
Java_com_lyne_adas_l1_camera_V4l2Capture_nativeOpen(JNIEnv *env, jclass cls, jstring jpath) {
    (void) cls;
    static char msg[256];
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return (*env)->NewStringUTF(env, "err: path null");
    int fd = open(path, O_RDWR | O_NONBLOCK);
    if (fd < 0) {
        snprintf(msg, sizeof(msg), "err: open %s errno=%d (%s)", path, errno, strerror(errno));
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return (*env)->NewStringUTF(env, msg);
    }
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    snprintf(msg, sizeof(msg), "ok: %d", fd);
    return (*env)->NewStringUTF(env, msg);
}

// Starts streaming, picking the first format/size the driver accepts.
JNIEXPORT jstring JNICALL
Java_com_lyne_adas_l1_camera_V4l2Capture_nativeStart(JNIEnv *env, jclass cls, jint fd, jint wantW, jint wantH) {
    (void) cls;
    static char msg[512];
    static const __u32 fmts[4] = {V4L2_PIX_FMT_NV12, V4L2_PIX_FMT_YUYV, V4L2_PIX_FMT_ABGR32, V4L2_PIX_FMT_XBGR32};
    struct { __u32 w, h; } sizes[6] = {
        {( __u32)(wantW > 0 ? wantW : 1920), (__u32)(wantH > 0 ? wantH : 1080)},
        {1920, 1080}, {1280, 720}, {1024, 768}, {640, 480}, {320, 240}
    };
    int chosen = -1;
    struct v4l2_format f;
    for (int i = 0; i < 4 && chosen < 0; i++) {
        for (int s = 0; s < 6 && chosen < 0; s++) {
            memset(&f, 0, sizeof(f));
            f.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
            f.fmt.pix.width = sizes[s].w;
            f.fmt.pix.height = sizes[s].h;
            f.fmt.pix.pixelformat = fmts[i];
            f.fmt.pix.field = V4L2_FIELD_ANY;
            if (xioctl(fd, VIDIOC_S_FMT, &f) == 0) chosen = i;
        }
    }
    if (chosen < 0) {
        snprintf(msg, sizeof(msg), "err: no format accepted");
        return (*env)->NewStringUTF(env, msg);
    }
    struct v4l2_requestbuffers rb;
    memset(&rb, 0, sizeof(rb));
    rb.count = NBUF;
    rb.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    rb.memory = V4L2_MEMORY_MMAP;
    if (xioctl(fd, VIDIOC_REQBUFS, &rb) != 0) {
        snprintf(msg, sizeof(msg), "err: REQBUFS errno=%d (%s)", errno, strerror(errno));
        return (*env)->NewStringUTF(env, msg);
    }
    int queued = 0;
    for (unsigned int i = 0; i < rb.count && i < NBUF; i++) {
        struct v4l2_buffer b;
        memset(&b, 0, sizeof(b));
        b.type = V4L2_BUF_TYPE_VIDEO_CAPTURE; b.memory = V4L2_MEMORY_MMAP; b.index = i;
        if (xioctl(fd, VIDIOC_QUERYBUF, &b) != 0) break;
        void *m = mmap(NULL, b.length, PROT_READ | PROT_WRITE, MAP_SHARED, fd, b.m.offset);
        if (m == MAP_FAILED) break;
        if (xioctl(fd, VIDIOC_QBUF, &b) != 0) break;
        queued++;
    }
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    if (queued == 0 || xioctl(fd, VIDIOC_STREAMON, &type) != 0) {
        snprintf(msg, sizeof(msg), "err: STREAMON queued=%d errno=%d (%s)", queued, errno, strerror(errno));
        return (*env)->NewStringUTF(env, msg);
    }
    char four[5] = {0};
    four[0] = (char)(f.fmt.pix.pixelformat & 0xff);
    four[1] = (char)((f.fmt.pix.pixelformat >> 8) & 0xff);
    four[2] = (char)((f.fmt.pix.pixelformat >> 16) & 0xff);
    four[3] = (char)((f.fmt.pix.pixelformat >> 24) & 0xff);
    snprintf(msg, sizeof(msg), "ok: %s %ux%u stride=%u bufs=%d", four, f.fmt.pix.width, f.fmt.pix.height,
             f.fmt.pix.bytesperline, queued);
    return (*env)->NewStringUTF(env, msg);
}

// Dequeues one frame, converts it into out[outW*outH], re-queues. 1 = frame, 0 = timeout, <0 = error.
JNIEXPORT jint JNICALL
Java_com_lyne_adas_l1_camera_V4l2Capture_nativeGrab(JNIEnv *env, jclass cls, jint fd, jint pixfmt,
                                                    jint srcW, jint srcH, jint stride,
                                                    jintArray jout, jint outW, jint outH, jint timeoutMs) {
    (void) cls;
    static cap_t c;   // one capture session at a time (a car has one camera source)
    struct pollfd pfd;
    pfd.fd = fd; pfd.events = POLLIN; pfd.revents = 0;
    int pr = poll(&pfd, 1, timeoutMs);
    if (pr == 0) return 0;
    if (pr < 0) return -1;
    struct v4l2_buffer b;
    memset(&b, 0, sizeof(b));
    b.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    b.memory = V4L2_MEMORY_MMAP;
    if (xioctl(fd, VIDIOC_DQBUF, &b) != 0) return -2;

    // Buffer pointers are cached per index, and cleared whenever the fd changes: a stale mmap from a
    // closed session would point at unmapped memory.
    static void *cached[NBUF];
    static int cachedFd = -1;
    if (cachedFd != fd) {
        for (int i = 0; i < NBUF; i++) cached[i] = NULL;
        cachedFd = fd;
    }
    if (cached[b.index] == NULL) {
        struct v4l2_buffer q;
        memset(&q, 0, sizeof(q));
        q.type = V4L2_BUF_TYPE_VIDEO_CAPTURE; q.memory = V4L2_MEMORY_MMAP; q.index = b.index;
        if (xioctl(fd, VIDIOC_QUERYBUF, &q) != 0) return -3;
        void *m = mmap(NULL, q.length, PROT_READ | PROT_WRITE, MAP_SHARED, fd, q.m.offset);
        if (m == MAP_FAILED) return -4;
        cached[b.index] = m;
    }

    c.w = (__u32) srcW; c.h = (__u32) srcH; c.stride = (__u32) stride; c.pixfmt = (__u32) pixfmt;
    jint *out = (*env)->GetPrimitiveArrayCritical(env, jout, NULL);
    if (out == NULL) {
        xioctl(fd, VIDIOC_QBUF, &b);
        return -5;
    }
    fill_rgba(&c, (const unsigned char *) cached[b.index], out, outW, outH);
    (*env)->ReleasePrimitiveArrayCritical(env, jout, out, 0);

    xioctl(fd, VIDIOC_QBUF, &b);
    return 1;
}

JNIEXPORT void JNICALL
Java_com_lyne_adas_l1_camera_V4l2Capture_nativeStop(JNIEnv *env, jclass cls, jint fd) {
    (void) env; (void) cls;
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    xioctl(fd, VIDIOC_STREAMOFF, &type);
}

JNIEXPORT void JNICALL
Java_com_lyne_adas_l1_camera_V4l2Capture_nativeClose(JNIEnv *env, jclass cls, jint fd) {
    (void) env; (void) cls;
    if (fd >= 0) close(fd);
}