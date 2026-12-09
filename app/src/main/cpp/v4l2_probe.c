// V4L2 probe: enumerate what a /dev/video node really offers, then try to grab exactly one frame.
//
// Automotive head units (R-Car VIN here) often refuse to hand their cameras to the Camera2 HAL but
// leave the raw V4L2 nodes world-writable. Java cannot issue ioctls, so this is the only way to find
// out whether direct capture is possible - and what pixel format and size to ask for.
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <linux/videodev2.h>

#define OUT_MAX 8192

static void fourcc_str(__u32 f, char *out) {
    out[0] = (char)(f & 0xff);
    out[1] = (char)((f >> 8) & 0xff);
    out[2] = (char)((f >> 16) & 0xff);
    out[3] = (char)((f >> 24) & 0xff);
    out[4] = 0;
    for (int i = 0; i < 4; i++) if (out[i] < 32 || out[i] > 126) out[i] = '.';
}

static void append(char *buf, int *used, const char *fmt, ...) {
    if (*used >= OUT_MAX - 1) return;
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(buf + *used, OUT_MAX - *used, fmt, ap);
    va_end(ap);
    if (n > 0) *used += n;
    if (*used > OUT_MAX - 1) *used = OUT_MAX - 1;
}
// Tries one format/size pair end to end. Returns 1 once a frame came back.
static int try_capture(int fd, __u32 pixfmt, __u32 w, __u32 h, char *out, int *used) {
    struct v4l2_format f;
    memset(&f, 0, sizeof(f));
    f.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    f.fmt.pix.width = w;
    f.fmt.pix.height = h;
    f.fmt.pix.pixelformat = pixfmt;
    f.fmt.pix.field = V4L2_FIELD_ANY;
    char four[5];
    fourcc_str(pixfmt, four);
    if (ioctl(fd, VIDIOC_S_FMT, &f) != 0) return 0;   // pair unsupported: caller tries the next

    append(out, used, "\nS_FMT ok: %s %ux%u stride=%u sizeimage=%u", four,
           f.fmt.pix.width, f.fmt.pix.height, f.fmt.pix.bytesperline, f.fmt.pix.sizeimage);

    struct v4l2_requestbuffers rb;
    memset(&rb, 0, sizeof(rb));
    rb.count = 1;
    rb.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    rb.memory = V4L2_MEMORY_MMAP;
    if (ioctl(fd, VIDIOC_REQBUFS, &rb) != 0) {
        append(out, used, "\n  REQBUFS failed errno=%d (%s)", errno, strerror(errno));
        return 0;
    }

    struct v4l2_buffer b;
    memset(&b, 0, sizeof(b));
    b.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    b.memory = V4L2_MEMORY_MMAP;
    b.index = 0;
    if (ioctl(fd, VIDIOC_QUERYBUF, &b) != 0) {
        append(out, used, "\n  QUERYBUF failed errno=%d (%s)", errno, strerror(errno));
        return 0;
    }

    void *mem = mmap(NULL, b.length, PROT_READ | PROT_WRITE, MAP_SHARED, fd, b.m.offset);
    if (mem == MAP_FAILED) {
        append(out, used, "\n  mmap failed errno=%d (%s)", errno, strerror(errno));
        return 0;
    }
    if (ioctl(fd, VIDIOC_QBUF, &b) != 0) {
        append(out, used, "\n  QBUF failed errno=%d (%s)", errno, strerror(errno));
        munmap(mem, b.length);
        return 0;
    }
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    if (ioctl(fd, VIDIOC_STREAMON, &type) != 0) {
        append(out, used, "\n  STREAMON failed errno=%d (%s)", errno, strerror(errno));
        munmap(mem, b.length);
        return 0;
    }

    int got = 0;
    struct pollfd pfd;
    pfd.fd = fd;
    pfd.events = POLLIN;
    pfd.revents = 0;
    int pr = poll(&pfd, 1, 3000);
    if (pr > 0) {
        struct v4l2_buffer dq;
        memset(&dq, 0, sizeof(dq));
        dq.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
        dq.memory = V4L2_MEMORY_MMAP;
        if (ioctl(fd, VIDIOC_DQBUF, &dq) == 0) {
            append(out, used, "\nFRAME: ok bytes=%u seq=%u", dq.bytesused, dq.sequence);
            got = 1;
        } else {
            append(out, used, "\n  DQBUF failed errno=%d (%s)", errno, strerror(errno));
        }
    } else {
        append(out, used, "\n  FRAME: none (poll=%d errno=%d %s)", pr, errno, strerror(errno));
    }
    ioctl(fd, VIDIOC_STREAMOFF, &type);
    munmap(mem, b.length);
    return got;
}

JNIEXPORT jstring JNICALL
Java_com_lyne_adas_l1_diagnostics_V4l2Probe_nativeProbe(JNIEnv *env, jclass cls, jstring jpath) {
    (void) cls;
    static char out[OUT_MAX];
    int used = 0;
    out[0] = 0;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (path == NULL) return (*env)->NewStringUTF(env, "unavailable (path null)");

    int fd = open(path, O_RDWR | O_NONBLOCK);
    if (fd < 0) {
        append(out, &used, "open: failed errno=%d (%s)", errno, strerror(errno));
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return (*env)->NewStringUTF(env, out);
    }
    append(out, &used, "open: ok (O_RDWR)");

    struct v4l2_capability cap;
    memset(&cap, 0, sizeof(cap));
    if (ioctl(fd, VIDIOC_QUERYCAP, &cap) == 0) {
        append(out, &used, "\ndriver: %s | card: %s | bus: %s | caps=0x%08x device_caps=0x%08x",
               cap.driver, cap.card, cap.bus_info, cap.capabilities, cap.device_caps);
        append(out, &used, "\ncapture=%d streaming=%d mplane=%d",
               (cap.device_caps & V4L2_CAP_VIDEO_CAPTURE) != 0,
               (cap.device_caps & V4L2_CAP_STREAMING) != 0,
               (cap.device_caps & V4L2_CAP_VIDEO_CAPTURE_MPLANE) != 0);
    } else {
        append(out, &used, "\nQUERYCAP failed errno=%d (%s)", errno, strerror(errno));
    }

    // --- formats, and the sizes they advertise (most R-Car VIN drivers advertise none) ---
    __u32 enum_w = 0, enum_h = 0;
    for (int i = 0; i < 12; i++) {
        struct v4l2_fmtdesc fmt;
        memset(&fmt, 0, sizeof(fmt));
        fmt.index = i;
        fmt.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
        if (ioctl(fd, VIDIOC_ENUM_FMT, &fmt) != 0) break;
        char four[5];
        fourcc_str(fmt.pixelformat, four);
        append(out, &used, "\nfmt[%d]: %s %s", i, four, fmt.description);
        for (int j = 0; j < 8; j++) {
            struct v4l2_frmsizeenum fs;
            memset(&fs, 0, sizeof(fs));
            fs.index = j;
            fs.pixel_format = fmt.pixelformat;
            if (ioctl(fd, VIDIOC_ENUM_FRAMESIZES, &fs) != 0) break;
            if (fs.type == V4L2_FRMSIZE_TYPE_DISCRETE) {
                append(out, &used, " %ux%u", fs.discrete.width, fs.discrete.height);
                if (enum_w == 0 && fs.discrete.width <= 1920 && fs.discrete.height <= 1080) {
                    enum_w = fs.discrete.width;
                    enum_h = fs.discrete.height;
                }
            } else {
                append(out, &used, " stepwise %ux%u..%ux%u", fs.stepwise.min_width, fs.stepwise.min_height,
                       fs.stepwise.max_width, fs.stepwise.max_height);
                break;
            }
        }
    }

    // --- one frame: sizes must be discovered by asking, not by enumerating ---
    static const __u32 sizes[6][2] = {{1920, 1080}, {1280, 720}, {1024, 768}, {640, 480}, {800, 600}, {320, 240}};
    __u32 fmt_order[4] = {V4L2_PIX_FMT_NV12, V4L2_PIX_FMT_YUYV, V4L2_PIX_FMT_ABGR32, V4L2_PIX_FMT_XBGR32};
    int got_frame = 0;
    for (int fi = 0; fi < 4 && got_frame == 0; fi++) {
        for (int si = 0; si < 6 && got_frame == 0; si++) {
            __u32 w = (si == 0 && enum_w != 0) ? enum_w : sizes[si][0];
            __u32 h = (si == 0 && enum_w != 0) ? enum_h : sizes[si][1];
            got_frame = try_capture(fd, fmt_order[fi], w, h, out, &used);
        }
    }
    if (got_frame == 0) append(out, &used, "\ncapture: no frame from any format/size candidate");

    close(fd);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return (*env)->NewStringUTF(env, out);
}