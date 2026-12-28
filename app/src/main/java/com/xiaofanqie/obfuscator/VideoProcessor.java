package com.xiaofanqie.obfuscator;

import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 视频混淆 / 还原处理器。
 *
 * 流程：MediaExtractor 读原视频 → MediaCodec 解码为 YUV420 帧 → 对每帧的 Y/U/V 平面做
 * 四叶草分块置换（SiyeVideo） → MediaCodec 重新编码（H.264，全 I 帧）→ MediaMuxer 写临时视频
 * → 把原视频的音频轨道无重编码合并进来 → 得到可直接播放的结果视频。
 *
 * 说明：
 *  - 逐帧只重排像素块，不改变颜色值；还原用逆置换即可恢复画面。
 *  - 出口视频每帧都是关键帧（全 I 帧），任意位置可独立解码，和四叶草原版一致，
 *    也避免帧间预测把混淆画面"修补"掉。
 *  - 音频不混淆，原样合并，保证播放有声音。
 */
final class VideoProcessor {

    private static final String TAG = "XFQVideo";

    interface Progress {
        void onProgress(int percent, String msg);
    }

    static final class Result {
        boolean ok;
        boolean cancelled;
        String error = "";
        String outPath = "";
        long outSize;
        int width, height;
        long durationMs;
        long elapsedMs;
        int frames;
        boolean audioKept;
        String audioError = "";
    }

    private static final class Cancelled extends Exception {
        Cancelled() { super("已取消"); }
    }

    private static final class EncState {
        int track = -1;
        boolean started = false;
        boolean done = false;
        int rotation = 0;
    }

    private VideoProcessor() {}

    static Result process(String inputPath, String outputPath, boolean dec, int mode,
                          Progress progress, AtomicBoolean cancel) {
        Result res = new Result();
        long startMs = System.currentTimeMillis();
        MediaExtractor ex = null;
        MediaCodec decCodec = null;
        MediaCodec encCodec = null;
        MediaMuxer muxer = null;
        String tmpVideo = outputPath + ".vtmp.mp4";
        boolean completed = false;
        boolean hasAudio = false;
        int rotation = 0;

        try {
            File inFile = new File(inputPath);
            if (!inFile.exists() || inFile.length() == 0) throw new Exception("视频文件不存在，请重新选择");
            File outFile = new File(outputPath);
            if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
            outFile.delete();
            new File(tmpVideo).delete();

            // ============ 1. 读取轨道信息 ============
            ex = new MediaExtractor();
            ex.setDataSource(inputPath);
            int vTrack = -1, aTrack = -1;
            MediaFormat vFmt = null, aFmt = null;
            String vMime = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (vTrack < 0 && mime.startsWith("video/")) {
                    vTrack = i; vFmt = f; vMime = mime;
                } else if (aTrack < 0 && mime.startsWith("audio/")) {
                    aTrack = i; aFmt = f;
                }
            }
            if (vTrack < 0 || vFmt == null) throw new Exception("该文件没有视频轨道");

            int srcW = getInt(vFmt, MediaFormat.KEY_WIDTH, 0);
            int srcH = getInt(vFmt, MediaFormat.KEY_HEIGHT, 0);
            long durationUs = getLong(vFmt, MediaFormat.KEY_DURATION, 0);
            int origBitrate = getInt(vFmt, MediaFormat.KEY_BIT_RATE, 0);
            int fps = getFrameRate(vFmt, 0);
            rotation = getInt(vFmt, "rotation-degrees", 0);

            // 元数据兜底（有些封装没有写入 MediaFormat）
            if (srcW <= 0 || srcH <= 0 || durationUs <= 0 || fps <= 0 || rotation == 0) {
                android.media.MediaMetadataRetriever mmr = null;
                try {
                    mmr = new android.media.MediaMetadataRetriever();
                    mmr.setDataSource(inputPath);
                    if (srcW <= 0) srcW = parseInt(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 0);
                    if (srcH <= 0) srcH = parseInt(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 0);
                    if (durationUs <= 0) {
                        long ms = parseLong(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION), 0);
                        durationUs = ms * 1000L;
                    }
                    if (fps <= 0) {
                        String fr = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
                        if (fr != null) fps = Math.round(parseFloat(fr, 0));
                    }
                    if (rotation == 0) {
                        rotation = parseInt(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0);
                    }
                } catch (Throwable ignore) {
                } finally {
                    if (mmr != null) try { mmr.release(); } catch (Throwable ignore) {}
                }
            }
            if (srcW <= 0 || srcH <= 0) throw new Exception("无法识别视频尺寸");
            if (fps <= 0 || fps > 120) fps = 30;
            if (fps < 1) fps = 1;
            if (origBitrate <= 0) {
                android.media.MediaMetadataRetriever mmr = null;
                try {
                    mmr = new android.media.MediaMetadataRetriever();
                    mmr.setDataSource(inputPath);
                    origBitrate = parseInt(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE), 0);
                } catch (Throwable ignore) {
                } finally {
                    if (mmr != null) try { mmr.release(); } catch (Throwable ignore) {}
                }
            }

            // 264/265 的 YUV420 要求宽高为偶数，奇数时裁掉最后 1 行/列
            final int W = srcW & ~1;
            final int H = srcH & ~1;
            if (W < 2 || H < 2) throw new Exception("视频尺寸过小，无法处理");

            // ============ 2. 准备解码器 ============
            ex.selectTrack(vTrack);
            decCodec = MediaCodec.createDecoderByType(vMime);
            decCodec.configure(vFmt, null, null, 0);
            decCodec.start();

            // ============ 3. 准备编码器（H.264 全 I 帧，失败则尝试 HEVC）============
            long estBitrate = (long) W * H * fps * 18 / 100; // 约 0.18 bpp
            long bitrate = Math.max(1_500_000L, estBitrate);
            if (origBitrate > 0) bitrate = Math.max(bitrate, (long) origBitrate + origBitrate / 4);
            bitrate = Math.min(bitrate, 20_000_000L);
            int encFps = Math.max(1, Math.min(60, fps));

            String[] triedTypes = {"video/avc", "video/hevc"};
            int[] colorFormats = {
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
            };
            Throwable lastEncErr = null;
            search:
            for (String type : triedTypes) {
                for (int cf : colorFormats) {
                    MediaCodec candidate = null;
                    try {
                        MediaFormat ef = MediaFormat.createVideoFormat(type, W, H);
                        ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, cf);
                        ef.setInteger(MediaFormat.KEY_BIT_RATE, (int) bitrate);
                        ef.setInteger(MediaFormat.KEY_FRAME_RATE, encFps);
                        ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0);
                        candidate = MediaCodec.createEncoderByType(type);
                        candidate.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                        encCodec = candidate;
                        break search;
                    } catch (Throwable te) {
                        lastEncErr = te;
                        if (candidate != null) try { candidate.release(); } catch (Throwable ignore) {}
                    }
                }
            }
            if (encCodec == null) {
                String m = lastEncErr != null && lastEncErr.getMessage() != null ? lastEncErr.getMessage() : "";
                throw new Exception("设备不支持视频编码" + (m.isEmpty() ? "" : "：" + m));
            }
            encCodec.start();

            // ============ 4. 预计算每帧置换表与复用缓冲区 ============
            final int cw = Math.max(1, W / 2);
            final int ch = Math.max(1, H / 2);
            SiyeVideo.PlanePerm yPerm = new SiyeVideo.PlanePerm(W, H, mode);
            SiyeVideo.PlanePerm cPerm = new SiyeVideo.PlanePerm(cw, ch, Math.max(1, mode / 2));
            byte[] yIn = new byte[W * H], yOut = new byte[W * H];
            byte[] uIn = new byte[cw * ch], uOut = new byte[cw * ch];
            byte[] vIn = new byte[cw * ch], vOut = new byte[cw * ch];

            muxer = new MediaMuxer(tmpVideo, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            EncState st = new EncState();
            st.rotation = rotation;

            // ============ 5. 逐帧解码 → 置换 → 编码 ============
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean decInputDone = false, decDone = false, encEosQueued = false;
            long lastPts = 0;
            boolean hasLast = false;
            int frames = 0;
            long totalEst = durationUs > 0
                    ? Math.max(1L, Math.round(durationUs / 1000000.0 * encFps)) : 0;
            int lastPct = -1;
            long lastReport = 0;

            while (!st.done) {
                if (cancel != null && cancel.get()) throw new Cancelled();
                boolean busy = false;

                // 喂解码器输入
                if (!decInputDone) {
                    int inIdx = decCodec.dequeueInputBuffer(0);
                    if (inIdx >= 0) {
                        ByteBuffer ib = decCodec.getInputBuffer(inIdx);
                        int sz = ib == null ? -1 : ex.readSampleData(ib, 0);
                        if (sz < 0) {
                            decCodec.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            decInputDone = true;
                        } else {
                            long t = ex.getSampleTime();
                            decCodec.queueInputBuffer(inIdx, 0, sz, t, 0);
                            ex.advance();
                        }
                        busy = true;
                    }
                }

                // 取解码输出
                if (!decDone) {
                    int outIdx = decCodec.dequeueOutputBuffer(info, 5000);
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        busy = true;
                    } else if (outIdx >= 0) {
                        busy = true;
                        boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        Image img = null;
                        try { img = decCodec.getOutputImage(outIdx); }
                        catch (Throwable t) { Log.w(TAG, "getOutputImage", t); }
                        if (img != null) {
                            int encIn = -1;
                            while (encIn < 0 && !st.done) {
                                if (cancel != null && cancel.get()) {
                                    decCodec.releaseOutputBuffer(outIdx, false);
                                    throw new Cancelled();
                                }
                                encIn = encCodec.dequeueInputBuffer(10000);
                                if (encIn >= 0) break;
                                drainEncoder(encCodec, muxer, st);
                            }
                            if (encIn >= 0) {
                                Image eimg = encCodec.getInputImage(encIn);
                                if (eimg == null) {
                                    decCodec.releaseOutputBuffer(outIdx, false);
                                    throw new Exception("编码器输入缓冲不可用");
                                }
                                readFrame(img, yIn, uIn, vIn, W, H, cw, ch);
                                yPerm.apply(yIn, yOut, dec);
                                cPerm.apply(uIn, uOut, dec);
                                cPerm.apply(vIn, vOut, dec);
                                writeFrame(eimg, yOut, uOut, vOut, W, H, cw, ch);
                                long pts = info.presentationTimeUs;
                                if (hasLast && pts <= lastPts) pts = lastPts + 1000;
                                lastPts = pts;
                                hasLast = true;
                                try {
                                    Bundle bp = new Bundle();
                                    bp.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                                    encCodec.setParameters(bp);
                                } catch (Throwable ignore) {}
                                encCodec.queueInputBuffer(encIn, 0, W * H * 3 / 2, pts, 0);
                                frames++;
                            }
                        }
                        decCodec.releaseOutputBuffer(outIdx, false);
                        if (eos) decDone = true;

                        long now = System.currentTimeMillis();
                        int pct;
                        if (totalEst > 0) pct = (int) Math.min(97, (long) frames * 97 / totalEst);
                        else pct = Math.min(97, frames / 30);
                        if (pct != lastPct && (pct > lastPct + 1 || now - lastReport > 300)) {
                            lastPct = pct;
                            lastReport = now;
                            if (progress != null) progress.onProgress(pct, "正在处理第 " + frames + " 帧");
                        }
                    }
                }

                // 写编码输出
                drainEncoder(encCodec, muxer, st);

                // 解码结束后给编码器送 EOS
                if (decDone && !encEosQueued && !st.done) {
                    int encIn = encCodec.dequeueInputBuffer(5000);
                    if (encIn >= 0) {
                        encCodec.queueInputBuffer(encIn, 0, 0, lastPts + 1000,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        encEosQueued = true;
                    }
                }

                if (!busy && !st.done && decDone && encEosQueued) {
                    try { Thread.sleep(2); } catch (InterruptedException ignore) {}
                }
            }

            if (frames <= 0) throw new Exception("视频解码失败（未读取到画面）");

            // 释放第一阶段资源
            try { muxer.stop(); } catch (Throwable ignore) {}
            try { muxer.release(); } catch (Throwable ignore) {}
            muxer = null;
            try { decCodec.stop(); } catch (Throwable ignore) {}
            try { decCodec.release(); } catch (Throwable ignore) {}
            decCodec = null;
            try { encCodec.stop(); } catch (Throwable ignore) {}
            try { encCodec.release(); } catch (Throwable ignore) {}
            encCodec = null;
            try { ex.release(); } catch (Throwable ignore) {}
            ex = null;

            // ============ 6. 音频处理（对齐四叶草原版） ============
            if (progress != null) progress.onProgress(98, dec ? "正在恢复原声…" : "正在合并原视频音频…");
            boolean audioKept = false;
            String audioError = "";
            if (aTrack >= 0 && aFmt != null) {
                try {
                    if (dec) {
                        // 还原：优先读取文件尾 SYCA stash 里的原声 PCM；没有 stash 时按四叶草原版
                        // 对音轨 PCM 做逆变换（flipSign + 帧倒序 + 44100 重采样）再编码
                        audioKept = restoreAudioCompat(tmpVideo, inputPath, outputPath, rotation, cancel);
                        if (!audioKept) audioError = "未找到原声数据（缺少 SYCA 原声或音轨为静音），已输出无声音视频";
                    } else {
                        // 混淆：保留原声音轨；并追加与四叶草原版相同格式的 SYCA stash（原声 PCM）
                        try {
                            audioKept = remuxWithAudio(tmpVideo, inputPath, outputPath, rotation, cancel);
                        } catch (Cancelled c) {
                            throw c;
                        } catch (Throwable te1) {
                            Log.e(TAG, "remuxWithAudio failed, try transcode", te1);
                            audioKept = transcodeAudioAndMux(tmpVideo, inputPath, outputPath, rotation, cancel);
                        }
                        if (audioKept) appendStashFromSource(outputPath, inputPath, cancel);
                    }
                } catch (Cancelled c) {
                    throw c;
                } catch (Throwable te) {
                    Log.e(TAG, "audio compat failed, try transcode fallback", te);
                    try {
                        audioKept = transcodeAudioAndMux(tmpVideo, inputPath, outputPath, rotation, cancel);
                    } catch (Cancelled c) {
                        throw c;
                    } catch (Throwable te2) {
                        Log.e(TAG, "transcode fallback failed", te2);
                        audioError = "原音频处理失败（" + shortMsg(te2) + "），已输出无声音视频";
                    }
                }
                if (audioKept) {
                    new File(tmpVideo).delete();
                } else {
                    // 回退纯视频：保证画面至少能恢复
                    try { new File(outputPath).delete(); } catch (Throwable ignore) {}
                    if (!new File(tmpVideo).renameTo(new File(outputPath))) {
                        copyFile(tmpVideo, outputPath);
                        new File(tmpVideo).delete();
                    }
                }
            } else {
                if (!new File(tmpVideo).renameTo(new File(outputPath))) {
                    copyFile(tmpVideo, outputPath);
                    new File(tmpVideo).delete();
                }
            }

            if (progress != null) progress.onProgress(100, "处理完成");
            res.ok = true;
            res.audioKept = audioKept;
            res.audioError = audioError;
            res.outPath = outputPath;
            res.outSize = new File(outputPath).length();
            res.width = W;
            res.height = H;
            // 有些封装没有写入总时长：退回按实际帧数/帧率估算，避免界面显示 0:00
            res.durationMs = durationUs > 0 ? durationUs / 1000
                    : Math.round(frames * 1000.0 / Math.max(1, encFps));
            res.frames = frames;
            completed = true;
        } catch (Cancelled ce) {
            res.ok = false;
            res.cancelled = true;
            res.error = "已取消";
        } catch (Throwable e) {
            Log.e(TAG, "video process failed", e);
            res.ok = false;
            String m = e.getMessage();
            res.error = e.getClass().getSimpleName() + (m != null && !m.isEmpty() ? "：" + m : "");
        } finally {
            if (muxer != null) {
                try { muxer.stop(); } catch (Throwable ignore) {}
                try { muxer.release(); } catch (Throwable ignore) {}
            }
            if (decCodec != null) {
                try { decCodec.stop(); } catch (Throwable ignore) {}
                try { decCodec.release(); } catch (Throwable ignore) {}
            }
            if (encCodec != null) {
                try { encCodec.stop(); } catch (Throwable ignore) {}
                try { encCodec.release(); } catch (Throwable ignore) {}
            }
            if (ex != null) try { ex.release(); } catch (Throwable ignore) {}
            if (!completed) {
                try { new File(tmpVideo).delete(); } catch (Throwable ignore) {}
                try { new File(outputPath).delete(); } catch (Throwable ignore) {}
            }
            res.elapsedMs = System.currentTimeMillis() - startMs;
        }
        return res;
    }

    // ==================== 编码器输出 ====================

    private static void drainEncoder(MediaCodec enc, MediaMuxer muxer, EncState st) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int idx = enc.dequeueOutputBuffer(info, 0);
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break;
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat of = enc.getOutputFormat();
                if (st.rotation != 0) {
                    try { of.setInteger("rotation-degrees", st.rotation); } catch (Throwable ignore) {}
                }
                st.track = muxer.addTrack(of);
                muxer.start();
                st.started = true;
                continue;
            }
            if (idx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) continue;
            if (idx < 0) continue;
            ByteBuffer ob = enc.getOutputBuffer(idx);
            if (ob != null && info.size > 0
                    && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    && st.started) {
                ob.position(info.offset);
                ob.limit(info.offset + info.size);
                muxer.writeSampleData(st.track, ob, info);
            }
            boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            enc.releaseOutputBuffer(idx, false);
            if (eos) {
                st.done = true;
                break;
            }
        }
    }

    // ==================== 音频合并（不重编码，直接 remux） ====================

    /** 逐 sample 读取轨道，统一处理负时间戳偏移与单调递增修正。 */
    private static final class SampleReader {
        final MediaExtractor ex;
        final ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
        int size;
        long pts;
        int flags;
        boolean has;
        long shift;
        long lastPts = Long.MIN_VALUE;

        SampleReader(MediaExtractor ex) { this.ex = ex; }

        void prime() {
            buf.clear();
            int n = ex.readSampleData(buf, 0);
            if (n <= 0) { has = false; size = 0; return; }
            size = n;
            pts = ex.getSampleTime();
            flags = ex.getSampleFlags();
            has = true;
        }

        long writePts() {
            long p = pts + shift;
            if (p < 0) p = 0;
            if (lastPts != Long.MIN_VALUE && p <= lastPts) p = lastPts + 1;
            lastPts = p;
            return p;
        }

        void consume() {
            ex.advance();
            prime();
        }
    }

    /**
     * 把临时视频（tmpVideo）与原视频的音频轨道合并成 outputPath。
     * 音频不重编码直接复制样本；返回 true=已写入音频，false=原文件没有可读音频样本。
     */
    private static boolean remuxWithAudio(String videoOnlyPath, String originalPath, String outputPath,
                                          int rotation, AtomicBoolean cancel) throws Exception {
        MediaExtractor vEx = null, aEx = null;
        MediaMuxer mux = null;
        try {
            vEx = new MediaExtractor();
            vEx.setDataSource(videoOnlyPath);
            int vt = -1;
            MediaFormat vf = null;
            for (int i = 0; i < vEx.getTrackCount(); i++) {
                MediaFormat f = vEx.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { vt = i; vf = f; break; }
            }
            if (vt < 0 || vf == null) throw new Exception("临时视频轨道丢失");
            vEx.selectTrack(vt);

            aEx = new MediaExtractor();
            aEx.setDataSource(originalPath);
            int at = -1;
            MediaFormat af = null;
            for (int i = 0; i < aEx.getTrackCount(); i++) {
                MediaFormat f = aEx.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { at = i; af = f; break; }
            }
            if (at < 0 || af == null) return false;
            aEx.selectTrack(at);

            SampleReader vr = new SampleReader(vEx);
            SampleReader ar = new SampleReader(aEx);
            vr.prime();
            ar.prime();
            if (!vr.has) throw new Exception("临时视频轨道为空");
            if (!ar.has) return false;

            // AAC 编码延迟等会让首帧时间戳为负；音画统一平移，保持相对同步且不向 Muxer 写负 PTS
            long shift = 0;
            if (vr.pts < 0) shift = Math.max(shift, -vr.pts);
            if (ar.pts < 0) shift = Math.max(shift, -ar.pts);
            if (shift > 5000000L) shift = 0;
            vr.shift = shift;
            ar.shift = shift;

            if (rotation != 0) {
                try { vf.setInteger("rotation-degrees", rotation); } catch (Throwable ignore) {}
            }

            mux = new MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vOut, aOut;
            try {
                vOut = mux.addTrack(vf);
                aOut = mux.addTrack(af);
            } catch (Throwable addErr) {
                Log.w(TAG, "addTrack raw format failed, retry sanitized", addErr);
                try { mux.release(); } catch (Throwable ignore) {}
                mux = null;
                try { new File(outputPath).delete(); } catch (Throwable ignore) {}
                MediaFormat v2 = sanitizeFormat(vf);
                MediaFormat a2 = sanitizeFormat(af);
                if (v2 == null || a2 == null) throw addErr;
                if (rotation != 0) {
                    try { v2.setInteger("rotation-degrees", rotation); } catch (Throwable ignore) {}
                }
                mux = new MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                vOut = mux.addTrack(v2);
                aOut = mux.addTrack(a2);
            }
            mux.start();

            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            long vWritten = 0, aWritten = 0;
            while (vr.has || ar.has) {
                if (cancel != null && cancel.get()) throw new Cancelled();
                boolean useV = vr.has && (!ar.has || vr.pts <= ar.pts);
                SampleReader r = useV ? vr : ar;
                bi.offset = 0;
                bi.size = r.size;
                bi.presentationTimeUs = r.writePts();
                bi.flags = (r.flags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                r.buf.position(0);
                r.buf.limit(r.size);
                mux.writeSampleData(useV ? vOut : aOut, r.buf, bi);
                if (useV) vWritten++; else aWritten++;
                r.consume();
            }
            if (vWritten == 0) throw new Exception("合并结果没有视频帧");
            if (aWritten == 0) return false;
            return true;
        } finally {
            if (mux != null) {
                try { mux.stop(); } catch (Throwable ignore) {}
                try { mux.release(); } catch (Throwable ignore) {}
            }
            if (vEx != null) try { vEx.release(); } catch (Throwable ignore) {}
            if (aEx != null) try { aEx.release(); } catch (Throwable ignore) {}
        }
    }

    /** 只保留 MediaMuxer 需要的标准键；部分工具产出的 MP4 带额外键会导致 addTrack 失败。 */
    private static MediaFormat sanitizeFormat(MediaFormat src) {
        try {
            MediaFormat f = new MediaFormat();
            String mime = src.getString(MediaFormat.KEY_MIME);
            if (mime == null) return null;
            f.setString(MediaFormat.KEY_MIME, mime);
            copyIntKey(src, f, MediaFormat.KEY_WIDTH);
            copyIntKey(src, f, MediaFormat.KEY_HEIGHT);
            copyIntKey(src, f, MediaFormat.KEY_SAMPLE_RATE);
            copyIntKey(src, f, MediaFormat.KEY_CHANNEL_COUNT);
            copyIntKey(src, f, MediaFormat.KEY_BIT_RATE);
            copyIntKey(src, f, MediaFormat.KEY_PROFILE);
            copyIntKey(src, f, MediaFormat.KEY_AAC_PROFILE);
            for (String k : src.getKeys()) {
                if (k == null || !k.startsWith("csd-")) continue;
                ByteBuffer b = null;
                try { b = src.getByteBuffer(k); } catch (Throwable ignore) {}
                if (b != null) f.setByteBuffer(k, b.duplicate());
            }
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void copyIntKey(MediaFormat src, MediaFormat dst, String key) {
        try {
            if (src.containsKey(key)) dst.setInteger(key, src.getInteger(key));
        } catch (Throwable ignore) {}
    }

    private static String shortMsg(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        if (m == null || m.trim().isEmpty()) m = t.getClass().getSimpleName();
        m = m.trim();
        return m.length() > 60 ? m.substring(0, 60) : m;
    }

    // ==================== 四叶草原版音频兼容（SYCA stash / 逆变换） ====================

    /** 四叶草原版追加在混淆文件末尾的原声 PCM（SYCA + LCG 异或 + SYCT）。 */
    private static final class Stash {
        byte[] pcm;
        int ch = 2;
        int sr = 44100;
    }

    /** 读取四叶草混淆文件尾部的原声 PCM；没有或格式不对时返回 null。 */
    private static Stash readStash(File file) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long length = raf.length();
            if (length < 64) return null;
            raf.seek(length - 8);
            int len2 = raf.readInt();
            byte[] tail = new byte[4];
            raf.readFully(tail);
            if (!"SYCT".equals(new String(tail, "US-ASCII"))) return null;
            long start = length - (long) len2;
            if (start < 0 || len2 < 24) return null;
            raf.seek(start);
            byte[] head = new byte[4];
            raf.readFully(head);
            if (!"SYCA".equals(new String(head, "US-ASCII"))) return null;
            raf.readByte();                                  // version
            int ch = raf.readByte() & 255;
            raf.readShort();
            int sr = raf.readInt();
            int pcmLen = raf.readInt();
            if (pcmLen <= 0 || pcmLen != len2 - 24) return null;
            byte[] pcm = new byte[pcmLen];
            byte[] chunk = new byte[Math.min(65536, pcmLen)];
            long j = 19088743L;
            int off = 0;
            while (off < pcmLen) {
                int n = Math.min(chunk.length, pcmLen - off);
                raf.readFully(chunk, 0, n);
                for (int k = 0; k < n; k++) {
                    j = j * 6364136223846793005L + 1442695040888963407L;
                    pcm[off + k] = (byte) (chunk[k] ^ (j >>> 40));
                }
                off += n;
            }
            Stash s = new Stash();
            s.pcm = pcm;
            s.ch = ch > 0 ? ch : 2;
            s.sr = sr > 0 ? sr : 44100;
            return s;
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignore) {}
        }
    }

    /** 按四叶草原版格式把 16 位 PCM 追加成 mp4 末尾的 free/SYCA stash。 */
    private static void appendStash(File mp4, File pcmFile, int ch, int sr) throws Exception {
        long pcmLenL = pcmFile.length();
        if (pcmLenL <= 0 || pcmLenL > Integer.MAX_VALUE - 64) throw new Exception("原声 PCM 大小异常");
        int pcmLen = (int) pcmLenL;
        int len2 = pcmLen + 24;
        RandomAccessFile raf = null;
        InputStream in = null;
        try {
            raf = new RandomAccessFile(mp4, "rw");
            raf.seek(raf.length());
            raf.writeInt(len2 + 8);
            raf.writeBytes("free");
            raf.writeBytes("SYCA");
            raf.writeByte(1);
            raf.writeByte(ch & 255);
            raf.writeShort(0);
            raf.writeInt(sr);
            raf.writeInt(pcmLen);
            in = new FileInputStream(pcmFile);
            byte[] buf = new byte[Math.min(65536, pcmLen)];
            long j = 19088743L;
            int n;
            while ((n = in.read(buf)) > 0) {
                byte[] out = new byte[n];
                for (int k = 0; k < n; k++) {
                    j = j * 6364136223846793005L + 1442695040888963407L;
                    out[k] = (byte) (buf[k] ^ (j >>> 40));
                }
                raf.write(out, 0, n);
            }
            raf.writeInt(len2);
            raf.writeBytes("SYCT");
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
            try { if (raf != null) raf.close(); } catch (Throwable ignore) {}
        }
    }

    /** 混淆完成后：解码原视频音轨为 PCM 并追加 SYCA stash，供小番茄/四叶草还原时取回原声。 */
    private static void appendStashFromSource(String outputPath, String inputPath, AtomicBoolean cancel) {
        File pcmTmp = new File(outputPath + ".stashpcm");
        try {
            int[] info = {2, 44100};
            if (decodeAudioToPcm(inputPath, pcmTmp, cancel, info)) {
                appendStash(new File(outputPath), pcmTmp, info[0], info[1]);
            }
        } catch (Cancelled c) {
            Log.w(TAG, "appendStash cancelled");
        } catch (Throwable t) {
            Log.w(TAG, "appendStash failed", t);
        } finally {
            try { pcmTmp.delete(); } catch (Throwable ignore) {}
        }
    }

    /**
     * 还原（dec=true）的音频恢复，对齐四叶草原版：
     *  - 文件末尾有 SYCA stash：直接取原声 PCM 重编码 AAC（四叶草混淆主音轨是静音，原声只在这里）；
     *  - 没有 stash：静音轨视为无可恢复原声；非静音则视为普通/旧版原声轨，原样保留。
     */
    private static boolean restoreAudioCompat(String tmpVideo, String inputPath, String outputPath,
                                               int rotation, AtomicBoolean cancel) throws Exception {
        File aacTmp = new File(outputPath + ".raudio.m4a");
        File pcmTmp = new File(outputPath + ".raudio.pcm");
        try {
            Stash st = readStash(new File(inputPath));
            if (st != null && st.pcm != null && st.pcm.length >= 4) {
                writeFileBytes(pcmTmp, st.pcm);
                encodePcmToAac(pcmTmp, aacTmp, st.sr, st.ch, cancel);
            } else {
                // 没有 stash：先判断音轨是不是静音（四叶草混淆的主音轨是静音，原声只存在 stash 中）
                int[] info = {2, 44100};
                if (!decodeAudioToPcm(inputPath, pcmTmp, cancel, info)) return false;
                byte[] pcm = readFileBytes(pcmTmp);
                if (isSilentPcm(pcm)) return false;
                // 非静音且无 stash：多半是旧版小番茄混淆输出或普通视频，音轨本身就是原声，
                // 原样保留音轨（避免误做逆变换把旧文件的声音弄成倒放/反相）
                return remuxWithAudio(tmpVideo, inputPath, outputPath, rotation, cancel);
            }
            return remuxWithAudio(tmpVideo, aacTmp.getPath(), outputPath, rotation, cancel);
        } finally {
            try { aacTmp.delete(); } catch (Throwable ignore) {}
            try { pcmTmp.delete(); } catch (Throwable ignore) {}
        }
    }

    /** 四叶草音频混淆：奇数序号采样取反。 */
    private static void flipSign(byte[] pcm) {
        int samples = pcm.length / 2;
        for (int i = 1; i < samples; i += 2) {
            int p = i * 2;
            short s = (short) ((pcm[p] & 255) | ((pcm[p + 1] & 255) << 8));
            int v = -s;
            pcm[p] = (byte) (v & 255);
            pcm[p + 1] = (byte) ((v >> 8) & 255);
        }
    }

    /** 四叶草音频混淆：以“帧”（每帧 = 声道数 × 2 字节）为单位整体倒序。 */
    private static void reverseFrames(byte[] pcm, int frameBytes) {
        if (frameBytes <= 0) return;
        int frames = pcm.length / frameBytes;
        for (int i = 0, j = frames - 1; i < j; i++, j--) {
            int a = i * frameBytes;
            int b = j * frameBytes;
            for (int k = 0; k < frameBytes; k++) {
                byte t = pcm[a + k];
                pcm[a + k] = pcm[b + k];
                pcm[b + k] = t;
            }
        }
    }

    /** 16 位 PCM 线性插值重采样（与四叶草原版一致）。 */
    private static byte[] resample(byte[] pcm, int ch, int fromSr, int toSr) {
        if (ch <= 0) ch = 2;
        int frameBytes = ch * 2;
        int frames = pcm.length / frameBytes;
        if (frames <= 1 || fromSr <= 0 || toSr <= 0 || fromSr == toSr) return pcm;
        int outFrames = (int) (((long) frames * toSr) / fromSr);
        if (outFrames <= 0) return new byte[0];
        byte[] out = new byte[outFrames * frameBytes];
        for (int i = 0; i < outFrames; i++) {
            double pos = (double) i * fromSr / toSr;
            int i0 = (int) pos;
            if (i0 >= frames) i0 = frames - 1;
            int i1 = Math.min(frames - 1, i0 + 1);
            double frac = pos - i0;
            for (int c = 0; c < ch; c++) {
                int a = (i0 * ch + c) * 2;
                int b = (i1 * ch + c) * 2;
                int s0 = (short) ((pcm[a] & 255) | ((pcm[a + 1] & 255) << 8));
                int s1 = (short) ((pcm[b] & 255) | ((pcm[b + 1] & 255) << 8));
                int v = (int) (s0 + (s1 - s0) * frac);
                if (v > 32767) v = 32767;
                if (v < -32768) v = -32768;
                int o = (i * ch + c) * 2;
                out[o] = (byte) (v & 255);
                out[o + 1] = (byte) ((v >> 8) & 255);
            }
        }
        return out;
    }

    /** 判断 PCM 是否近乎全静音（四叶草混淆会把主音轨编码成静音，原声只存在 stash 中）。 */
    private static boolean isSilentPcm(byte[] pcm) {
        if (pcm == null || pcm.length < 4) return true;
        int n = pcm.length / 2;
        for (int i = 0; i < n; i++) {
            short s = (short) ((pcm[i * 2] & 255) | ((pcm[i * 2 + 1] & 255) << 8));
            if (s > 16 || s < -16) return false;
        }
        return true;
    }

    private static byte[] readFileBytes(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            long len = f.length();
            if (len > Integer.MAX_VALUE - 64) throw new Exception("音频数据过大");
            byte[] out = new byte[(int) len];
            int off = 0;
            while (off < out.length) {
                int n = in.read(out, off, out.length - off);
                if (n < 0) break;
                off += n;
            }
            return out;
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
        }
    }

    private static void writeFileBytes(File f, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(data);
            out.flush();
        } finally {
            try { out.close(); } catch (Throwable ignore) {}
        }
    }

    // ==================== 音频转码兜底（原音频 → PCM → AAC → 合并） ====================

    /**
     * 当原音频无法直接封装（MP3/Opus/多声道/缺 csd 等）时，解码为 16 位 PCM，
     * 重新编码成 AAC 后再与已还原的画面合并，避免还原结果没有声音。
     * 返回 true=已写出带音频的 outputPath；false=原视频没有音频轨。
     */
    private static boolean transcodeAudioAndMux(String videoOnlyPath, String originalPath, String outputPath,
                                                int rotation, AtomicBoolean cancel) throws Exception {
        File pcmFile = new File(outputPath + ".apcm");
        File aacFile = new File(outputPath + ".atmp.m4a");
        try {
            int[] aInfo = {2, 44100};
            boolean hasAudio = decodeAudioToPcm(originalPath, pcmFile, cancel, aInfo);
            if (!hasAudio) return false;
            encodePcmToAac(pcmFile, aacFile, aInfo[1], aInfo[0], cancel);
            boolean ok = remuxWithAudio(videoOnlyPath, aacFile.getPath(), outputPath, rotation, cancel);
            if (!ok) throw new Exception("转码后的音频为空");
            return true;
        } finally {
            try { pcmFile.delete(); } catch (Throwable ignore) {}
            try { aacFile.delete(); } catch (Throwable ignore) {}
        }
    }

    private static int pickAudioTrack(MediaExtractor ex) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String m = f.getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith("audio/")) return i;
        }
        return -1;
    }

    /** 解码第一条音频轨为 16 位 PCM 写入 pcmFile；aInfo[0]=声道数, aInfo[1]=采样率。返回 false 表示没有音频轨。 */
    private static boolean decodeAudioToPcm(String path, File pcmFile, AtomicBoolean cancel, int[] aInfo) throws Exception {
        MediaExtractor ex = null;
        MediaCodec dec = null;
        FileOutputStream out = null;
        try {
            ex = new MediaExtractor();
            ex.setDataSource(path);
            int at = pickAudioTrack(ex);
            MediaFormat af = at < 0 ? null : ex.getTrackFormat(at);
            if (at < 0 || af == null) return false;
            String mime = af.getString(MediaFormat.KEY_MIME);
            int channels = Math.max(1, getInt(af, MediaFormat.KEY_CHANNEL_COUNT, 2));
            int sampleRate = Math.max(1, getInt(af, MediaFormat.KEY_SAMPLE_RATE, 44100));
            ex.selectTrack(at);

            try {
                if (android.os.Build.VERSION.SDK_INT >= 24) af.setInteger(MediaFormat.KEY_PCM_ENCODING, 2);
            } catch (Throwable ignore) {}
            dec = MediaCodec.createDecoderByType(mime);
            dec.configure(af, null, null, 0);
            dec.start();
            pcmFile.delete();
            out = new FileOutputStream(pcmFile);

            final long MAX_PCM_BYTES = 512L * 1024 * 1024;
            long writtenBytes = 0;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inEos = false, outEos = false;
            long idle = 0;
            while (!outEos) {
                if (cancel != null && cancel.get()) throw new Cancelled();
                boolean busy = false;
                if (!inEos) {
                    int inIdx = dec.dequeueInputBuffer(0);
                    if (inIdx >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(inIdx);
                        int sz = ib == null ? -1 : ex.readSampleData(ib, 0);
                        if (sz < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inEos = true;
                        } else {
                            long t = ex.getSampleTime();
                            dec.queueInputBuffer(inIdx, 0, sz, t < 0 ? 0 : t, 0);
                            ex.advance();
                        }
                        busy = true;
                    }
                }
                int outIdx = dec.dequeueOutputBuffer(info, busy ? 0 : 5000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    int pe = 2;
                    try {
                        if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) pe = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    } catch (Throwable ignore) {}
                    if (pe != 2) throw new Exception("音频解码输出不是 16 位 PCM");
                    int oc = getInt(of, MediaFormat.KEY_CHANNEL_COUNT, channels);
                    if (oc > 0) channels = oc;
                    int osr = getInt(of, MediaFormat.KEY_SAMPLE_RATE, sampleRate);
                    if (osr > 0) sampleRate = osr;
                    busy = true;
                } else if (outIdx >= 0) {
                    busy = true;
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (info.size > 0) {
                        writtenBytes += info.size;
                        if (writtenBytes > MAX_PCM_BYTES) throw new Exception("音频时长过长，无法转码合并");
                        ByteBuffer ob = dec.getOutputBuffer(outIdx);
                        if (ob != null) {
                            byte[] arr = new byte[info.size];
                            ob.position(info.offset);
                            ob.limit(info.offset + info.size);
                            ob.get(arr, 0, info.size);
                            out.write(arr);
                        }
                    }
                    dec.releaseOutputBuffer(outIdx, false);
                    if (eos) outEos = true;
                }
                if (!busy) {
                    idle++;
                    if (idle > 2000) throw new Exception("音频解码无响应");
                    try { Thread.sleep(2); } catch (InterruptedException ignore) {}
                } else {
                    idle = 0;
                }
            }
            out.flush();
            aInfo[0] = channels;
            aInfo[1] = sampleRate;
            return pcmFile.length() > 0;
        } finally {
            try { if (out != null) out.close(); } catch (Throwable ignore) {}
            if (dec != null) {
                try { dec.stop(); } catch (Throwable ignore) {}
                try { dec.release(); } catch (Throwable ignore) {}
            }
            if (ex != null) try { ex.release(); } catch (Throwable ignore) {}
        }
    }

    /** 读取 16 位 PCM，用系统 AAC 编码器重新编码为 m4a（AAC-LC）。 */
    private static void encodePcmToAac(File pcmFile, File aacFile, int sampleRate, int channels,
                                       AtomicBoolean cancel) throws Exception {
        if (sampleRate <= 0) sampleRate = 44100;
        if (channels <= 0) channels = 2;
        if (channels > 2) throw new Exception("音频为 " + channels + " 声道，无法转码合并");
        MediaCodec enc = null;
        MediaMuxer mux = null;
        FileInputStream in = null;
        try {
            MediaFormat ef = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, channels);
            ef.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            ef.setInteger(MediaFormat.KEY_BIT_RATE, channels >= 2 ? 256000 : 128000);
            ef.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            enc = MediaCodec.createEncoderByType("audio/mp4a-latm");
            enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();

            aacFile.delete();
            in = new FileInputStream(pcmFile);
            final int frameBytes = 1024 * channels * 2;
            byte[] frame = new byte[frameBytes];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int aTrack = -1;
            long fedSamples = 0;
            boolean inEos = false, outDone = false;
            long idle = 0;
            while (!outDone) {
                if (cancel != null && cancel.get()) throw new Cancelled();
                boolean busy = false;
                if (!inEos) {
                    int inIdx = enc.dequeueInputBuffer(0);
                    if (inIdx >= 0) {
                        ByteBuffer ib = enc.getInputBuffer(inIdx);
                        if (ib == null) throw new Exception("音频编码器输入缓冲不可用");
                        int n = readFully(in, frame, frameBytes);
                        long pts = fedSamples * 1000000L / sampleRate;
                        if (n <= 0) {
                            enc.queueInputBuffer(inIdx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inEos = true;
                        } else {
                            ib.clear();
                            ib.put(frame, 0, n);
                            enc.queueInputBuffer(inIdx, 0, n, pts, 0);
                            fedSamples += n / (channels * 2);
                        }
                        busy = true;
                    }
                }
                while (true) {
                    int outIdx = enc.dequeueOutputBuffer(info, 0);
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        mux = new MediaMuxer(aacFile.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                        aTrack = mux.addTrack(enc.getOutputFormat());
                        mux.start();
                        busy = true;
                        continue;
                    }
                    if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) break;
                    if (outIdx < 0) continue;
                    busy = true;
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    boolean cfg = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (info.size > 0 && !cfg && mux != null && aTrack >= 0) {
                        ByteBuffer ob = enc.getOutputBuffer(outIdx);
                        if (ob != null) {
                            ob.position(info.offset);
                            ob.limit(info.offset + info.size);
                            mux.writeSampleData(aTrack, ob, info);
                        }
                    }
                    enc.releaseOutputBuffer(outIdx, false);
                    if (eos) outDone = true;
                }
                if (!busy) {
                    idle++;
                    if (idle > 3000) throw new Exception("音频编码无响应");
                    try { Thread.sleep(2); } catch (InterruptedException ignore) {}
                } else {
                    idle = 0;
                }
            }
            if (mux == null) throw new Exception("音频编码没有输出格式");
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
            if (mux != null) {
                try { mux.stop(); } catch (Throwable ignore) {}
                try { mux.release(); } catch (Throwable ignore) {}
            }
            if (enc != null) {
                try { enc.stop(); } catch (Throwable ignore) {}
                try { enc.release(); } catch (Throwable ignore) {}
            }
        }
    }

    private static int readFully(InputStream in, byte[] buf, int len) throws Exception {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    // ==================== 帧平面读写 ====================

    private static void readFrame(Image img, byte[] y, byte[] u, byte[] v,
                                  int W, int H, int cw, int ch) {
        Rect crop = img.getCropRect();
        int left = crop != null ? crop.left : 0;
        int top = crop != null ? crop.top : 0;
        int cropW = crop != null ? crop.width() : W;
        int cropH = crop != null ? crop.height() : H;
        int copyW = Math.min(W, Math.max(0, cropW));
        int copyH = Math.min(H, Math.max(0, cropH));
        if (copyW < W || copyH < H) Arrays.fill(y, (byte) 0);
        int cCopyW = Math.min(cw, (copyW + 1) / 2);
        int cCopyH = Math.min(ch, (copyH + 1) / 2);
        if (cCopyW < cw || cCopyH < ch) {
            Arrays.fill(u, (byte) 0);
            Arrays.fill(v, (byte) 0);
        }
        Image.Plane[] ps = img.getPlanes();
        readPlane(ps[0], y, W, copyW, copyH, left, top);
        readPlane(ps[1], u, cw, cCopyW, cCopyH, left / 2, top / 2);
        readPlane(ps[2], v, cw, cCopyW, cCopyH, left / 2, top / 2);
    }

    private static void readPlane(Image.Plane p, byte[] dst, int dstStride,
                                  int copyW, int copyH, int left, int top) {
        if (copyW <= 0 || copyH <= 0) return;
        ByteBuffer b = p.getBuffer();
        int rowStride = p.getRowStride();
        int pix = p.getPixelStride();
        if (pix == 1) {
            ByteBuffer dup = b.duplicate();
            for (int y = 0; y < copyH; y++) {
                dup.position((top + y) * rowStride + left);
                dup.get(dst, y * dstStride, copyW);
            }
        } else {
            for (int y = 0; y < copyH; y++) {
                int base = (top + y) * rowStride + left * pix;
                int off = y * dstStride;
                for (int x = 0; x < copyW; x++) dst[off + x] = b.get(base + x * pix);
            }
        }
    }

    private static void writeFrame(Image img, byte[] y, byte[] u, byte[] v,
                                   int W, int H, int cw, int ch) {
        Rect crop = img.getCropRect();
        int left = crop != null ? crop.left : 0;
        int top = crop != null ? crop.top : 0;
        int availW = crop != null ? crop.width() : W;
        int availH = crop != null ? crop.height() : H;
        int copyW = Math.min(W, Math.max(0, availW));
        int copyH = Math.min(H, Math.max(0, availH));
        int cCopyW = Math.min(cw, (copyW + 1) / 2);
        int cCopyH = Math.min(ch, (copyH + 1) / 2);
        Image.Plane[] ps = img.getPlanes();
        writePlane(ps[0], y, W, copyW, copyH, left, top);
        writePlane(ps[1], u, cw, cCopyW, cCopyH, left / 2, top / 2);
        writePlane(ps[2], v, cw, cCopyW, cCopyH, left / 2, top / 2);
    }

    private static void writePlane(Image.Plane p, byte[] src, int srcStride,
                                   int copyW, int copyH, int left, int top) {
        if (copyW <= 0 || copyH <= 0) return;
        ByteBuffer b = p.getBuffer();
        int rowStride = p.getRowStride();
        int pix = p.getPixelStride();
        if (pix == 1) {
            ByteBuffer dup = b.duplicate();
            for (int y = 0; y < copyH; y++) {
                dup.position((top + y) * rowStride + left);
                dup.put(src, y * srcStride, copyW);
            }
        } else {
            for (int y = 0; y < copyH; y++) {
                int base = (top + y) * rowStride + left * pix;
                int off = y * srcStride;
                for (int x = 0; x < copyW; x++) {
                    b.put(base + x * pix, src[off + x]);
                }
            }
        }
    }

    // ==================== 工具 ====================

    private static void copyFile(String src, String dst) throws Exception {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
            try { out.close(); } catch (Throwable ignore) {}
        }
    }

    private static int getInt(MediaFormat f, String key, int def) {
        try { return f.getInteger(key); } catch (Throwable t) { return def; }
    }

    private static long getLong(MediaFormat f, String key, long def) {
        try { return f.getLong(key); } catch (Throwable t) { return def; }
    }

    private static int getFrameRate(MediaFormat f, int def) {
        try { return f.getInteger(MediaFormat.KEY_FRAME_RATE); } catch (Throwable ignore) {}
        try { return Math.round(f.getFloat(MediaFormat.KEY_FRAME_RATE)); } catch (Throwable ignore) {}
        return def;
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return def; }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Throwable t) { return def; }
    }

    private static float parseFloat(String s, float def) {
        try { return Float.parseFloat(s.trim()); } catch (Throwable t) { return def; }
    }
}
