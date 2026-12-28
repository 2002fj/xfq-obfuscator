package com.xiaofanqie.obfuscator;

/**
 * 四叶草混淆算法（逆向复刻自 com.siyecao.app 的 NativeVideo.buildMap）。
 *
 * 核心：把 w×h 的平面按 mode 切成 mx×my 个块，对块网格生成 Gilbert 空间填充曲线，
 * 再用黄金比例偏移 round = Math.round(nb * 0.618034f) 做块置换：
 *     perm[g[(i + round) % nb]] = g[i]
 * 块内像素顺序不变，只重排块的位置（边缘不足一块的行列保持原位，保证是双射）。
 *
 * 与文档中的 Java 实现保持一致：
 *   perm[srcBlock] = dstBlock（即 map[src] = dst）
 *   混淆：dst[i] = src[map[i]]      （目标块 i 取来源块 perm[i]）
 *   还原：dst[i] = src[inv[i]]      （目标块 i 取来源块 invPerm[i]）
 *
 * 视频帧在 MediaCodec 中可以直接拿到 Y/U/V 三个平面，本类直接对平面做块置换：
 * 不需要 YUV<->RGB 转换，速度快，且颜色值完全不变，还原可逐像素回退（仅受视频编码影响）。
 */
final class SiyeVideo {

    private SiyeVideo() {}

    static final float OFF_RATIO = 0.618034f;

    /** 一个 w×h 平面的块置换表。 */
    static final class PlanePerm {
        final int w, h, mode, mx, my, nb;
        final int[] perm;     // perm[srcBlock] = dstBlock
        final int[] invPerm;  // invPerm[dstBlock] = srcBlock

        PlanePerm(int w, int h, int mode) {
            this.w = w;
            this.h = h;
            int m = mode < 1 ? 8 : mode;
            if (w < 1 || h < 1) {
                this.mode = 1; this.mx = 0; this.my = 0; this.nb = 0;
                this.perm = new int[0]; this.invPerm = new int[0];
                return;
            }
            if (m > w || m > h) m = Math.max(1, Math.min(w, h));
            this.mode = m;
            this.mx = Math.max(1, w / m);
            this.my = Math.max(1, h / m);
            this.nb = mx * my;
            int[] g = gilbert(mx, my);
            int round = Math.round(nb * OFF_RATIO);
            perm = new int[nb];
            for (int i = 0; i < nb; i++) {
                perm[g[(i + round) % nb]] = g[i];
            }
            invPerm = new int[nb];
            for (int i = 0; i < nb; i++) invPerm[perm[i]] = i;
        }

        /**
         * 对平面数据做置换：src 与 dst 长度均为 w*h，可相同（内部先整段拷贝）。
         * dec=false 混淆（dst 块 i ← src 块 perm[i]），dec=true 还原（dst 块 i ← src 块 invPerm[i]）。
         */
        void apply(byte[] src, byte[] dst, boolean dec) {
            System.arraycopy(src, 0, dst, 0, w * h);
            if (nb <= 0) return;
            int m = mode;
            int[] p = dec ? invPerm : perm;
            for (int i = 0; i < nb; i++) {
                int sb = p[i];
                int bx = (i % mx) * m;
                int by = (i / mx) * m;
                int sx = (sb % mx) * m;
                int sy = (sb / mx) * m;
                if (bx + m > w || by + m > h || sx + m > w || sy + m > h) continue;
                for (int dy = 0; dy < m; dy++) {
                    System.arraycopy(src, (sy + dy) * w + sx, dst, (by + dy) * w + bx, m);
                }
            }
        }
    }

    static int sign(int x) {
        return x > 0 ? 1 : (x < 0 ? -1 : 0);
    }

    /** 与文档 NativeVideo.gilbert 完全一致（注意 sign(0) 必须返回 0）。 */
    static int[] gilbert(int w, int h) {
        int[] arr = new int[w * h];
        int[] pos = {0};
        if (w >= h) walk(arr, pos, 0, 0, w, 0, 0, h, w);
        else walk(arr, pos, 0, 0, 0, h, w, 0, w);
        return arr;
    }

    private static void walk(int[] arr, int[] pos, int x0, int y0,
                             int dx, int dy, int ex, int ey, int width) {
        int ax1 = Math.abs(dx + dy);
        int ax2 = Math.abs(ex + ey);
        int s1 = sign(dx), s2 = sign(dy), s3 = sign(ex), s4 = sign(ey);
        if (ax2 == 1) {
            int cx = x0, cy = y0;
            for (int k = 0; k < ax1; k++) {
                arr[pos[0]++] = cy * width + cx;
                cx += s1; cy += s2;
            }
        } else if (ax1 == 1) {
            int cx = x0, cy = y0;
            for (int k = 0; k < ax2; k++) {
                arr[pos[0]++] = cy * width + cx;
                cx += s3; cy += s4;
            }
        } else {
            int hx = Math.floorDiv(dx, 2), hy = Math.floorDiv(dy, 2);
            int fx = Math.floorDiv(ex, 2), fy = Math.floorDiv(ey, 2);
            int ahx = Math.abs(hx + hy);
            int afy = Math.abs(fx + fy);
            if (ax1 * 2 > ax2 * 3) {
                if ((ahx & 1) != 0 && ax1 > 2) { hx += s1; hy += s2; }
                walk(arr, pos, x0, y0, hx, hy, ex, ey, width);
                walk(arr, pos, x0 + hx, y0 + hy, dx - hx, dy - hy, ex, ey, width);
                return;
            }
            if ((afy & 1) != 0 && ax2 > 2) { fx += s3; fy += s4; }
            int mx = fx, my = fy;
            walk(arr, pos, x0, y0, mx, my, hx, hy, width);
            walk(arr, pos, x0 + mx, y0 + my, dx, dy, ex - mx, ey - my, width);
            walk(arr, pos, x0 + (dx - s1) + (mx - s3), y0 + (dy - s2) + (my - s4),
                    -mx, -my, -(dx - hx), -(dy - hy), width);
        }
    }
}
