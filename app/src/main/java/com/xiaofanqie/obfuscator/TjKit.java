package com.xiaofanqie.obfuscator;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.Base64;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Array;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/* JADX INFO: loaded from: classes.dex */
public final class TjKit {
    static final String API = "https://api-tj.qdqqd.com";
    static volatile File CACHE_DIR = null;
    static final int MAX_BYTES = 146800640;
    static final String OSS_API = "https://urc.icve.com.cn/stage-api";
    static final String OSS_PRODUCT = "12321321321321321321";
    static final String OSS_USER = "f6c0acd88f5a4690acd39514558b1fde";
    static final String PROXY = "https://ali-esa.qdqqd.com/tj/";
    static final String SITE = "https://tj.qdqqd.com/";
    static final int TPL_MAX = 60;
    static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    static volatile String lastHash;
    static volatile long lastSoftMs;
    static volatile ProgressCB progress;
    /* 视频图夹边下边播：当前正在边写边解的视频文件状态（供 TjLiveServer 读取） */
    static volatile String liveId = null;
    static volatile File liveFile = null;
    static volatile File liveDir = null;
    static volatile long liveTotal = 0;
    static volatile int liveJob = 0;
    static volatile boolean liveDone = false;
    static volatile boolean liveFailed = false;
    static volatile int liveFast = -1; /* -1 未知，1 moov 在前可边播，0 moov 在尾不可边播 */
    static final byte[] DYN_MAGIC = "DYNAMIC_V2_".getBytes();
    static final byte[] V6 = "STEGDATA V6".getBytes();

    public static class Item {
        public String id;
        public String name;
        public long size;
        public String thumb;
    }

    public interface ProgressCB {
        void on(int i, long j, long j2, int i2);
    }

    static void keepCopy(File file, File file2) {
    }

    static void cacheDir(File file) {
        CACHE_DIR = file;
    }

    static File cacheFile() {
        File file = CACHE_DIR;
        if (file == null) {
            return null;
        }
        try {
            if (!file.exists()) {
                file.mkdirs();
            }
        } catch (Throwable unused) {
        }
        return new File(file, "tuyu.txt");
    }

    static String cacheGet(String str) {
        File fileCacheFile = cacheFile();
        if (fileCacheFile != null && fileCacheFile.exists()) {
            try {
                DataInputStream dataInputStream = new DataInputStream(new BufferedInputStream(new FileInputStream(fileCacheFile)));
                while (true) {
                    try {
                        String line = dataInputStream.readLine();
                        if (line == null) {
                            dataInputStream.close();
                            break;
                        }
                        int iIndexOf = line.indexOf(9);
                        if (iIndexOf > 0 && line.substring(0, iIndexOf).equals(str)) {
                            String strSubstring = line.substring(iIndexOf + 1);
                            dataInputStream.close();
                            return strSubstring;
                        }
                    } catch (Throwable th) {
                        dataInputStream.close();
                        throw th;
                    }
                }
            } catch (Throwable unused) {
            }
        }
        return null;
    }

    static void cachePut(String str, String str2) {
        File fileCacheFile;
        if (str == null || str.length() == 0 || str2 == null || str2.length() == 0 || (fileCacheFile = cacheFile()) == null) {
            return;
        }
        try {
            ArrayList arrayList = new ArrayList();
            if (fileCacheFile.exists()) {
                DataInputStream dataInputStream = new DataInputStream(new BufferedInputStream(new FileInputStream(fileCacheFile)));
                while (true) {
                    try {
                        String line = dataInputStream.readLine();
                        if (line == null) {
                            break;
                        }
                        int iIndexOf = line.indexOf(9);
                        if (iIndexOf > 0 && !line.substring(0, iIndexOf).equals(str) && arrayList.size() < 400) {
                            arrayList.add(line);
                        }
                    } catch (Throwable th) {
                        dataInputStream.close();
                        throw th;
                    }
                }
                dataInputStream.close();
            }
            arrayList.add(0, str + "\t" + str2);
            FileOutputStream fileOutputStream = new FileOutputStream(fileCacheFile);
            for (int i = 0; i < arrayList.size(); i++) {
                try {
                    fileOutputStream.write((((String) arrayList.get(i)) + "\n").getBytes("UTF-8"));
                } catch (Throwable th2) {
                    fileOutputStream.close();
                    throw th2;
                }
            }
            fileOutputStream.close();
        } catch (Throwable unused) {
        }
    }

    static void report(int i) {
        report(i, 0L, 0L, 1);
    }

    static void report(int i, long j, long j2) {
        report(i, j, j2, 1);
    }

    static void report(int i, long j, long j2, int i2) {
        ProgressCB progressCB = progress;
        if (progressCB != null) {
            try {
                progressCB.on(i, j, j2, i2);
            } catch (Throwable unused) {
            }
        }
    }

    private TjKit() {
    }

    static Exception pickBetter(Exception exc, Exception exc2) {
        if (exc == null) {
            return exc2;
        }
        String strMsg = msg(exc);
        String strMsg2 = msg(exc2);
        return (!(strMsg.contains("密码错误") || strMsg.contains("表头异常")) || (strMsg2.contains("密码错误") || strMsg2.contains("表头异常"))) ? exc2 : exc;
    }

    /* JADX WARN: Code duplicated, block: B:172:0x02df  */
    /* ===================== 图夹：流式解码 + 本机缓存 ===================== */

    public interface FileCB {
        void onStart(int total);
        void onFile(int index, int total, String id, String name, long size);
        default void onBegin(int index, int total, String id, String name, long size) {}
    }
    static boolean isVideoName(String n) {
        if (n == null) return false;
        String s = n.toLowerCase();
        return s.endsWith(".mp4") || s.endsWith(".m4v") || s.endsWith(".mov") || s.endsWith(".webm")
                || s.endsWith(".mkv") || s.endsWith(".avi") || s.endsWith(".3gp");
    }
    static void resetLive(File dir, int job) {
        liveId = null; liveFile = null; liveDir = dir; liveTotal = 0; liveJob = job;
        liveDone = false; liveFailed = false; liveFast = -1;
    }
    static volatile FileCB fileCb;
    static volatile int activeJob = 0;
    static volatile boolean cancelFlag = false;
    static final long MAX_CACHE_BYTES = 629145600L;   // 默认 600MB
    static final long MIN_CACHE_MB = 50L;              // 自定义下限 50MB
    static final long MAX_CACHE_MB = 10240L;           // 自定义上限 10GB，-1 表示不限制
    static volatile long cacheLimitBytes = MAX_CACHE_BYTES;
    static long cacheLimit() { return cacheLimitBytes; }
    static void cacheLimitMb(long mb) {
        if (mb < 0) { cacheLimitBytes = -1L; return; }
        long m = Math.max(MIN_CACHE_MB, Math.min(MAX_CACHE_MB, mb));
        cacheLimitBytes = m * 1024L * 1024L;
    }
    /* 当前图夹网络任务（含分片线程）在用连接：取消或开新任务时立即断开，避免旧下载在后台继续 */
    static final InheritableThreadLocal<Integer> curJob = new InheritableThreadLocal<Integer>();
    static final Object connLock = new Object();
    static final ArrayList<HttpURLConnection> jobConns = new ArrayList<HttpURLConnection>();

    static void abortConns() {
        ArrayList<HttpURLConnection> copy;
        synchronized (connLock) {
            if (jobConns.isEmpty()) return;
            copy = new ArrayList<HttpURLConnection>(jobConns);
            jobConns.clear();
        }
        for (HttpURLConnection c : copy) {
            try { c.disconnect(); } catch (Throwable ignore) {}
        }
    }
    static HttpURLConnection regConn(HttpURLConnection c) {
        if (c != null && curJob.get() != null) {
            synchronized (connLock) { jobConns.add(c); }
        }
        return c;
    }
    static void unregConn(HttpURLConnection c) {
        if (c == null) return;
        synchronized (connLock) { jobConns.remove(c); }
    }
    static boolean stopMe() {
        Integer j = curJob.get();
        return j != null && stopNow(j.intValue());
    }
    static int beginJob() {
        int j;
        synchronized (connLock) {
            activeJob++;
            j = activeJob;
            cancelFlag = false;
        }
        abortConns();
        liveId = null; liveFile = null; liveFailed = true; liveDone = true; liveFast = -1;
        return j;
    }
    static void cancelJob() {
        cancelFlag = true;
        abortConns();
        liveId = null; liveFile = null; liveFailed = true; liveDone = true;
    }
    static boolean stopNow(int job) { return cancelFlag || activeJob != job; }

    static final class StreamFallback extends Exception {
        StreamFallback(String m) { super(m); }
    }

    static String cacheKey(String url) {
        return md5s(url == null ? "" : url).substring(0, 10);
    }
    static String cacheId(String ck, int i, String name) {
        String ext = "";
        if (name != null) {
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 9) {
                String e = name.substring(dot);
                if (e.matches("\\.[A-Za-z0-9]{1,8}")) ext = e.toLowerCase();
            }
        }
        return "c" + ck + "_" + i + "_" + md5s(name == null ? "" : name).substring(0, 4) + ext;
    }
    static void cacheDrop(File dir, String ck) {
        if (dir == null) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        String pre = "c" + ck + "_";
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(pre) || n.startsWith(".part_" + ck + "_") || n.equals("m_" + ck + ".txt")
                    || n.equals("t_" + ck + ".txt")) {
                try { f.delete(); } catch (Throwable ignore) {}
            }
        }
    }
    static List<Item> cacheLoad(File dir, String ck) {
        try {
            if (dir == null) return null;
            File meta = new File(dir, "m_" + ck + ".txt");
            if (!meta.exists() || meta.length() == 0) return null;
            ArrayList<String> lines = new ArrayList<String>();
            DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(meta)));
            try {
                String ln;
                while ((ln = in.readLine()) != null) lines.add(ln);
            } finally { try { in.close(); } catch (Throwable ignore) {} }
            if (lines.size() < 2) return null;
            ArrayList<Item> out = new ArrayList<Item>();
            for (int i = 1; i < lines.size(); i++) {
                String[] pp = lines.get(i).split("\t");
                if (pp.length < 3) return null;
                String name = new String(Base64.decode(pp[0], Base64.DEFAULT), "UTF-8");
                long size = Long.parseLong(pp[1]);
                String id = pp[2];
                if (id.contains("..") || id.contains("/") || id.contains("\\")) return null;
                File f = new File(dir, id);
                if (!f.exists() || f.length() != size) return null;
                Item it = new Item();
                it.name = name; it.size = size; it.id = id;
                out.add(it);
            }
            if (out.isEmpty()) return null;
            try { meta.setLastModified(System.currentTimeMillis()); } catch (Throwable ignore) {}
            return out;
        } catch (Throwable e) { return null; }
    }
    static void cacheRegister(File dir, String ck, List<Item> files, String url) {
        if (dir == null || files == null || files.isEmpty()) return;
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("v1\t").append(url == null ? "" : url).append('\n');
            for (int i = 0; i < files.size(); i++) {
                Item it = files.get(i);
                String id = cacheId(ck, i, it.name);
                if (it.id == null || !id.equals(it.id)) {
                    File src = new File(dir, it.id == null ? "" : it.id);
                    File dst = new File(dir, id);
                    if (dst.exists() && dst.length() == it.size) {
                        try { src.delete(); } catch (Throwable ignore) {}
                    } else if (src.exists()) {
                        try { dst.delete(); } catch (Throwable ignore) {}
                        if (!src.renameTo(dst)) {
                            FileInputStream fin = new FileInputStream(src);
                            FileOutputStream fout = new FileOutputStream(dst);
                            byte[] b = new byte[65536]; int n;
                            while ((n = fin.read(b)) > 0) fout.write(b, 0, n);
                            fout.close(); fin.close();
                            try { src.delete(); } catch (Throwable ignore) {}
                        }
                    }
                    it.id = id;
                }
                sb.append(Base64.encodeToString(it.name.getBytes("UTF-8"), Base64.NO_WRAP))
                  .append('\t').append(it.size).append('\t').append(it.id).append('\n');
            }
            File meta = new File(dir, "m_" + ck + ".txt");
            File tmp = new File(dir, "m_" + ck + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try { fos.write(sb.toString().getBytes("UTF-8")); } finally { try { fos.close(); } catch (Throwable ignore) {} }
            if (meta.exists()) meta.delete();
            if (!tmp.renameTo(meta)) {
                FileInputStream fin = new FileInputStream(tmp);
                FileOutputStream fout = new FileOutputStream(meta);
                byte[] b = new byte[65536]; int n;
                while ((n = fin.read(b)) > 0) fout.write(b, 0, n);
                fout.close(); fin.close();
                try { tmp.delete(); } catch (Throwable ignore) {}
            }
            /* 单独记录缓存入库时间：元文件 mtime 会被查看操作刷新给 LRU 用，不能当缓存时间展示 */
            File ts = new File(dir, "t_" + ck + ".txt");
            FileOutputStream tos = new FileOutputStream(ts);
            try { tos.write(String.valueOf(System.currentTimeMillis()).getBytes("UTF-8")); } finally { try { tos.close(); } catch (Throwable ignore) {} }
        } catch (Throwable ignore) {}
    }
    static void cacheCleanLru(File dir, String keepKey) {
        try {
            if (dir == null || !dir.exists()) return;
            File[] fs = dir.listFiles();
            if (fs == null) return;
            ArrayList<File> metas = new ArrayList<File>();
            for (File f : fs) {
                String n = f.getName();
                if (n.startsWith("m_") && n.endsWith(".txt") && f.isFile()) metas.add(f);
                else if (n.startsWith("m_") && n.endsWith(".tmp")) { try { f.delete(); } catch (Throwable ignore) {} }
            }
            java.util.Collections.sort(metas, new Comparator<File>() {
                @Override public int compare(File a, File b) {
                    long x = a.lastModified(), y = b.lastModified();
                    return x == y ? 0 : (x < y ? 1 : -1);
                }
            });
            long total = 0;
            HashSet<String> keep = new HashSet<String>();
            for (File m : metas) {
                String fn = m.getName();
                String ck = fn.substring(2, fn.length() - 4);
                ArrayList<String> ids = new ArrayList<String>();
                long gsz = 0;
                try {
                    DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(m)));
                    try {
                        String ln; boolean first = true;
                        while ((ln = in.readLine()) != null) {
                            if (first) { first = false; continue; }
                            String[] pp = ln.split("\t");
                            if (pp.length >= 3) {
                                ids.add(pp[2]);
                                File f = new File(dir, pp[2]);
                                if (f.exists()) gsz += f.length();
                            }
                        }
                    } finally { try { in.close(); } catch (Throwable ignore) {} }
                } catch (Throwable ignore) {}
                long lim = cacheLimit();
                /* 至少保留最近使用的一组，避免上限小于单个图夹时反复下载 */
                boolean mustKeep = ck.equals(keepKey) || total == 0L || lim < 0L || (total + gsz <= lim);
                if (mustKeep) {
                    total += gsz;
                    keep.addAll(ids);
                } else {
                    for (String id : ids) { try { new File(dir, id).delete(); } catch (Throwable ignore) {} }
                    try { m.delete(); } catch (Throwable ignore) {}
                    try { new File(dir, "t_" + ck + ".txt").delete(); } catch (Throwable ignore) {}
                }
            }
            long cutoff = System.currentTimeMillis() - 86400000L;
            for (File f : fs) {
                String n = f.getName();
                if (f.isFile() && f.lastModified() < cutoff && !keep.contains(n)
                        && (n.startsWith("c") || n.startsWith("fj") || n.startsWith(".part_") || n.startsWith("hid"))) {
                    try { f.delete(); } catch (Throwable ignore) {}
                }
            }
        } catch (Throwable ignore) {}
    }

    /* 返回已缓存图夹清单（JSON）：按缓存时间倒序，含文件数、占用字节、缓存时间、原链接。
       查看缓存时仍会 touch 元文件 mtime 供 LRU 清理使用，但列表顺序和 time 字段只认缓存时间。 */
    static String cacheList(File dir) {
        long total = 0L;
        ArrayList<String> items = new ArrayList<String>();
        ArrayList<Long> itemTimes = new ArrayList<Long>();
        try {
            if (dir != null && dir.exists()) {
                File[] fs = dir.listFiles();
                if (fs != null) {
                    ArrayList<File> metas = new ArrayList<File>();
                    for (File f : fs) {
                        String n = f.getName();
                        if (n.startsWith("m_") && n.endsWith(".txt") && f.isFile()) metas.add(f);
                    }
                    for (File m : metas) {
                        String fn = m.getName();
                        String ck = fn.substring(2, fn.length() - 4);
                        String url = "";
                        long cacheAt = 0L;
                        File tFile = new File(dir, "t_" + ck + ".txt");
                        if (tFile.exists() && tFile.isFile()) {
                            try {
                                byte[] tb = new byte[(int) Math.min(64L, tFile.length())];
                                FileInputStream tin = new FileInputStream(tFile);
                                try { int tn = tin.read(tb); if (tn > 0) cacheAt = Long.parseLong(new String(tb, 0, tn, "UTF-8").trim()); }
                                finally { try { tin.close(); } catch (Throwable ignore) {} }
                            } catch (Throwable ignore) {}
                            if (cacheAt <= 0L) cacheAt = tFile.lastModified();
                        }
                        ArrayList<String> names = new ArrayList<String>();
                        long gsz = 0L;
                        try {
                            DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(m)));
                            try {
                                String ln; boolean first = true;
                                while ((ln = in.readLine()) != null) {
                                    if (first) {
                                        first = false;
                                        int t = ln.indexOf('\t');
                                        if (t >= 0) url = ln.substring(t + 1);
                                        continue;
                                    }
                                    String[] pp = ln.split("\t");
                                    if (pp.length >= 3) {
                                        try { names.add(new String(Base64.decode(pp[0], Base64.DEFAULT), "UTF-8")); }
                                        catch (Throwable ignore) {}
                                        File f = new File(dir, pp[2]);
                                        if (f.exists()) {
                                            gsz += f.length();
                                            /* 旧版 v1 元文件没有缓存时间：用缓存文件下载时间兜底，不再用被查看刷新的元文件 mtime */
                                            if (cacheAt <= 0L && f.lastModified() > cacheAt) cacheAt = f.lastModified();
                                        }
                                    }
                                }
                            } finally { try { in.close(); } catch (Throwable ignore) {} }
                        } catch (Throwable ignore) {}
                        if (names.isEmpty()) continue;
                        if (cacheAt <= 0L) cacheAt = m.lastModified();
                        total += gsz;
                        String title = names.get(0);
                        for (int i = 0; i < names.size(); i++) {
                            String low = names.get(i).toLowerCase();
                            if (low.endsWith(".mp4") || low.endsWith(".mov") || low.endsWith(".mkv")
                                    || low.endsWith(".avi") || low.endsWith(".webm")) {
                                title = names.get(i); break;
                            }
                        }
                        items.add("{\"ck\":" + q(ck) + ",\"url\":" + q(url) + ",\"name\":" + q(title)
                                + ",\"size\":" + gsz + ",\"count\":" + names.size()
                                + ",\"time\":" + cacheAt + "}");
                        itemTimes.add(cacheAt);
                    }
                    /* 按缓存时间倒序（最新缓存的排最前） */
                    Integer[] order = new Integer[items.size()];
                    for (int i = 0; i < order.length; i++) order[i] = i;
                    final ArrayList<Long> sortTimes = itemTimes;
                    Arrays.sort(order, new Comparator<Integer>() {
                        @Override public int compare(Integer a, Integer b) {
                            long x = sortTimes.get(a), y = sortTimes.get(b);
                            return x == y ? 0 : (x < y ? 1 : -1);
                        }
                    });
                    ArrayList<String> sorted = new ArrayList<String>(items.size());
                    for (int i = 0; i < order.length; i++) sorted.add(items.get(order[i]));
                    items = sorted;
                }
            }
        } catch (Throwable ignore) {}
        long lim = cacheLimit();
        StringBuilder sb = new StringBuilder("{\"max\":").append(lim)
                .append(",\"limitMb\":").append(lim < 0 ? -1 : lim / (1024L * 1024L))
                .append(",\"total\":").append(total).append(",\"items\":[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(items.get(i));
        }
        return sb.append("]}").toString();
    }

    /* 清空全部图夹缓存（含元数据、解出文件与临时文件），返回释放字节数 */
    static long cacheClearAll(File dir) {
        long freed = 0L;
        try {
            if (dir == null || !dir.exists()) return 0L;
            File[] fs = dir.listFiles();
            if (fs == null) return 0L;
            ArrayList<String> cks = new ArrayList<String>();
            for (File f : fs) {
                String n = f.getName();
                if (n.startsWith("m_") && n.endsWith(".txt") && f.isFile()) {
                    cks.add(n.substring(2, n.length() - 4));
                }
                if (f.isFile() && (n.startsWith("c") || n.startsWith("fj") || n.startsWith("hid")
                        || n.startsWith(".part_") || n.startsWith("m_") || n.startsWith("t_") || n.endsWith(".len"))) {
                    freed += sizeOf(f);
                }
            }
            for (int i = 0; i < cks.size(); i++) cacheDrop(dir, cks.get(i));
            fs = dir.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    String n = f.getName();
                    if (f.isFile() && (n.startsWith("c") || n.startsWith("fj") || n.startsWith("hid")
                            || n.startsWith(".part_") || n.startsWith("m_") || n.startsWith("t_") || n.endsWith(".len"))) {
                        deleteTree(f);
                    }
                }
            }
        } catch (Throwable ignore) {}
        return freed;
    }

    static final int PK_STATE_COUNT = 0, PK_STATE_NAMELEN = 1, PK_STATE_NAME = 2, PK_STATE_SIZE = 3, PK_STATE_DATA = 4, PK_STATE_DONE = 5, PK_STATE_X = -1;
    static final class PngTableParser {
        final File dir; final String ck; final int job;
        int count = -1, index = 0, state = PK_STATE_X;
        byte[] head = new byte[256];
        int headLen = 0, headNeed = 4;
        long dataLeft = 0, curSize = 0;
        FileOutputStream fos; File part; String curName;
        boolean live = false, liveFinished = false; String liveKey = null;
        final ArrayList<Item> items = new ArrayList<Item>();

        PngTableParser(File dir, String ck, int job) { this.dir = dir; this.ck = ck; this.job = job; }

        void feed(byte[] buf, int off, int len) throws Exception {
            if (state == PK_STATE_X) {
                state = PK_STATE_COUNT; headNeed = 4; headLen = 0;
            }
            while (len > 0) {
                if (state == PK_STATE_DONE) return;
                if (state == PK_STATE_DATA) {
                    int n = Math.min(len, 262144);
                    if ((long) n > dataLeft) n = (int) dataLeft;
                    if (fos == null) throw new IOException("写入失败");
                    fos.write(buf, off, n);
                    off += n; len -= n; dataLeft -= (long) n;
                    if (dataLeft <= 0) finishOne();
                    continue;
                }
                int n = Math.min(len, headNeed - headLen);
                if (headLen + n > head.length) head = Arrays.copyOf(head, Math.max(head.length * 2, headLen + n));
                System.arraycopy(buf, off, head, headLen, n);
                headLen += n; off += n; len -= n;
                if (headLen < headNeed) continue;
                if (state == PK_STATE_COUNT) {
                    long c = u32l(head, 0);
                    if (c < 1 || c > 10000) throw new StreamFallback("表头异常");
                    count = (int) c; state = PK_STATE_NAMELEN; headNeed = 4; headLen = 0;
                    FileCB cb = fileCb;
                    if (cb != null) { try { cb.onStart(count); } catch (Throwable ignore) {} }
                } else if (state == PK_STATE_NAMELEN) {
                    long nl = u32l(head, 0);
                    if (nl < 1 || nl > 4096) throw new StreamFallback("表头异常");
                    state = PK_STATE_NAME; headNeed = (int) nl; headLen = 0;
                    if (head.length < nl) head = new byte[(int) nl];
                } else if (state == PK_STATE_NAME) {
                    curName = new String(head, 0, headNeed, "UTF-8");
                    state = PK_STATE_SIZE; headNeed = 8; headLen = 0;
                    if (head.length < 8) head = new byte[8];
                } else if (state == PK_STATE_SIZE) {
                    long sz = u64b(head, 0);
                    if (sz <= 0 || sz > 4294967295L) throw new StreamFallback("数据损坏");
                    curSize = sz; dataLeft = sz;
                    live = isVideoName(curName);
                    liveFinished = false;
                    if (live) {
                        String lid = cacheId(ck, index, curName);
                        File dst = new File(dir, lid);
                        try { dst.delete(); } catch (Throwable ignore) {}
                        part = dst;
                        liveKey = lid;
                        fos = new FileOutputStream(part);
                        liveId = lid; liveFile = dst; liveDir = dir; liveTotal = sz; liveJob = job;
                        liveDone = false; liveFailed = false; liveFast = -1;
                        FileCB cb = fileCb;
                        if (cb != null) { try { cb.onBegin(index, count, lid, curName, sz); } catch (Throwable ignore) {} }
                    } else {
                        part = new File(dir, ".part_" + ck + "_" + index);
                        try { part.delete(); } catch (Throwable ignore) {}
                        fos = new FileOutputStream(part);
                    }
                    state = PK_STATE_DATA; headLen = 0; headNeed = 0;
                }
            }
        }
        void finishOne() throws Exception {
            try { fos.flush(); } catch (Throwable ignore) {}
            try { fos.close(); } catch (Throwable ignore) {}
            fos = null;
            String id = live ? liveKey : cacheId(ck, index, curName);
            if (live) {
                liveFinished = true;
                if (id != null && id.equals(liveId)) { liveDone = true; liveFile = new File(dir, id); }
            } else {
                File dst = new File(dir, id);
                if (dst.exists() && dst.length() == curSize) {
                    try { part.delete(); } catch (Throwable ignore) {}
                } else {
                    try { dst.delete(); } catch (Throwable ignore) {}
                    if (!part.renameTo(dst)) {
                        FileInputStream in = new FileInputStream(part);
                        FileOutputStream out = new FileOutputStream(dst);
                        byte[] b = new byte[65536]; int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                        out.close(); in.close();
                        try { part.delete(); } catch (Throwable ignore) {}
                    }
                }
            }
            Item it = new Item();
            it.name = curName; it.size = curSize; it.id = id;
            items.add(it);
            int i = index;
            index++;
            if (index >= count) { state = PK_STATE_DONE; headLen = 0; headNeed = 0; }
            else { state = PK_STATE_NAMELEN; headNeed = 4; headLen = 0; }
            if (head.length < 16) head = new byte[16];
            FileCB cb = fileCb;
            if (cb != null) { try { cb.onFile(i, count, id, curName, curSize); } catch (Throwable ignore) {} }
        }
        void abort() {
            try { if (fos != null) fos.flush(); } catch (Throwable ignore) {}
            try { if (fos != null) fos.close(); } catch (Throwable ignore) {}
            fos = null;
            if (live && !liveFinished) {
                if (liveKey != null && liveKey.equals(liveId)) {
                    liveFailed = true;
                    liveFile = null;
                }
                try { if (part != null) part.delete(); } catch (Throwable ignore) {}
            } else if (!live) {
                try { if (part != null) part.delete(); } catch (Throwable ignore) {}
            }
        }
    }

    static final class TeeIn extends InputStream {
        final InputStream in; final OutputStream out; final MessageDigest md; final long total; final int job;
        long done = 0, lastReport = 0; int lastPct = -2;
        TeeIn(InputStream in, OutputStream out, MessageDigest md, long total, int job) {
            this.in = in; this.out = out; this.md = md; this.total = total; this.job = job;
            this.lastReport = System.currentTimeMillis();
        }
        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n < 0 ? -1 : (b[0] & 255);
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (stopNow(job)) throw new IOException("已取消");
            int n = in.read(b, off, Math.min(len, 65536));
            if (n > 0) {
                out.write(b, off, n);
                md.update(b, off, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastReport >= 250L) {
                    lastReport = now;
                    int pct = total > 0 ? (int) Math.min(70L, done * 70L / total) : 0;
                    if (pct != lastPct) {
                        lastPct = pct;
                        report(pct, done, total > 0 ? total : done, 0);
                    }
                }
            }
            return n;
        }
        @Override public void close() throws IOException { in.close(); }
    }

    /* ===== 并行分片预取：大图夹用多条连接同时下载原始文件，解码线程按顺序读取（保持边下边解/边下边播） ===== */
    static final long PAR_MIN_BYTES = 8L * 1024 * 1024;
    static final int PAR_WORKERS = 6;
    static final int PAR_CHUNK = 2 * 1024 * 1024;
    static final int PAR_TRIES = 6;

    static final class Prefetch {
        final String url; final File raw; final long total; final int job;
        final int chunk, chunks, threads;
        final AtomicLongArray have;
        final AtomicLong totalDone = new AtomicLong(0L);
        final AtomicInteger next = new AtomicInteger(0);
        final CountDownLatch latch;
        final HttpURLConnection[] conns;
        final ArrayList<Thread> workers = new ArrayList<Thread>();
        volatile boolean abort = false;
        volatile Exception err = null;

        Prefetch(String url, File raw, long total, int job) {
            this.url = url; this.raw = raw; this.total = total; this.job = job;
            this.chunk = PAR_CHUNK;
            this.chunks = (int) ((total + chunk - 1L) / chunk);
            this.threads = Math.max(1, Math.min(PAR_WORKERS, chunks));
            this.have = new AtomicLongArray(chunks);
            this.latch = new CountDownLatch(threads);
            this.conns = new HttpURLConnection[threads];
        }

        void start() throws Exception {
            RandomAccessFile raf = new RandomAccessFile(raw, "rw");
            try { raf.setLength(total); } finally { try { raf.close(); } catch (Throwable ignore) {} }
            for (int i = 0; i < threads; i++) {
                final int wi = i;
                Thread t = new Thread(new Runnable() {
                    @Override public void run() { work(wi); }
                }, "tjpre" + i);
                t.setDaemon(true);
                workers.add(t);
                t.start();
            }
        }

        void work(int wi) {
            RandomAccessFile raf = null;
            try {
                curJob.set(Integer.valueOf(job));
                raf = new RandomAccessFile(raw, "rw");
                while (!abort && !stopNow(job)) {
                    int ci = next.getAndIncrement();
                    if (ci >= chunks) break;
                    if (!fetchChunk(ci, raf, wi)) break;
                }
            } catch (Throwable ignore) {
            } finally {
                conns[wi] = null;
                try { if (raf != null) raf.close(); } catch (Throwable ignore) {}
                latch.countDown();
            }
        }

        void pause(long ms) {
            long end = System.currentTimeMillis() + ms;
            while (!abort && !stopNow(job)) {
                long left = end - System.currentTimeMillis();
                if (left <= 0L) break;
                try { Thread.sleep(Math.min(40L, left)); } catch (Throwable t) { break; }
            }
        }

        /* 每个分片单独用系统网络栈新建连接：由系统 DNS/路由各自选路（与旧版一致，不手工固定单个 CDN 节点），
           下完即断开，避免复用被限速/半死的连接拖慢后续分片 */
        boolean fetchChunk(int ci, RandomAccessFile raf, int wi) {
            long cstart = (long) ci * chunk;
            long clen = Math.min((long) chunk, total - cstart);
            int tries = 0;
            boolean useRef = false;
            Exception last = null;
            while (!abort && !stopNow(job)) {
                long got = have.get(ci);
                if (got >= clen) return true;
                if (tries >= PAR_TRIES) break;
                tries++;
                HttpURLConnection conn = null;
                InputStream in = null;
                try {
                    long from = cstart + got;
                    long to = cstart + clen - 1;
                    conn = useRef ? openRef(url) : open(url);
                    conns[wi] = conn;
                    conn.setRequestProperty("Range", "bytes=" + from + "-" + to);
                    int code = conn.getResponseCode();
                    if (code == 403 && !useRef) {
                        useRef = true;
                        continue;
                    }
                    if (code == 200) {
                        if (err == null) err = new StreamFallback("no-range");
                        abort = true;
                        return false;
                    }
                    if (code != 206) {
                        last = new IOException("HTTP " + code);
                        pause(Math.min(tries, 4) * 300L);
                        continue;
                    }
                    in = new BufferedInputStream(conn.getInputStream(), 65536);
                    byte[] buf = new byte[65536];
                    long left = clen - got;
                    while (left > 0) {
                        if (abort || stopNow(job)) return false;
                        int n = in.read(buf, 0, (int) Math.min((long) buf.length, left));
                        if (n < 0) break;
                        if (n == 0) continue;
                        raf.seek(from);
                        raf.write(buf, 0, n);
                        from += n; left -= n; got += n;
                        have.set(ci, got);
                        totalDone.addAndGet(n);
                    }
                    if (left <= 0) return true;
                    last = new IOException("分片不完整");
                    pause(200L);
                } catch (Throwable th) {
                    if (stopNow(job) || abort) return false;
                    last = (th instanceof Exception) ? (Exception) th : new IOException(msg(th));
                    pause(Math.min(tries, 4) * 300L);
                } finally {
                    try { if (in != null) in.close(); } catch (Throwable ignore) {}
                    if (conn != null) {
                        unregConn(conn);
                        try { conn.disconnect(); } catch (Throwable ignore) {}
                    }
                    conns[wi] = null;
                }
            }
            if (!abort && !stopNow(job)) {
                if (err == null) err = (last != null ? last : new IOException("分片下载失败"));
                abort = true;
            }
            return false;
        }

        boolean awaitComplete() {
            long lastTs = 0L;
            int lastPct = -2;
            while (latch.getCount() > 0L) {
                if (stopNow(job)) { abortNow(); return false; }
                long now = System.currentTimeMillis();
                if (now - lastTs >= 250L) {
                    lastTs = now;
                    long done = totalDone.get();
                    if (done > total) done = total;
                    int pct = total > 0 ? (int) Math.min(70L, done * 70L / total) : 0;
                    if (pct != lastPct) { lastPct = pct; report(pct, done, total > 0 ? total : done, 0); }
                }
                try { Thread.sleep(30L); } catch (InterruptedException ie) { abortNow(); return false; }
            }
            if (abort || err != null) return false;
            for (int i = 0; i < chunks; i++) {
                long clen = Math.min((long) chunk, total - (long) i * chunk);
                if (have.get(i) < clen) return false;
            }
            return true;
        }

        void abortNow() {
            abort = true;
            for (int i = 0; i < conns.length; i++) {
                HttpURLConnection c = conns[i];
                if (c != null) {
                    try { c.disconnect(); } catch (Throwable ignore) {}
                }
            }
        }

        void shutdown() {
            abortNow();
            long deadline = System.currentTimeMillis() + 800L;
            for (int i = 0; i < workers.size(); i++) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0L) break;
                try { workers.get(i).join(left); } catch (Throwable ignore) {}
            }
        }
    }

    static final class PrefetchIn extends InputStream {
        final Prefetch pf; final RandomAccessFile raf; final MessageDigest md; final long total; final int job;
        long pos = 0L, lastReport = System.currentTimeMillis();
        int lastPct = -2;
        PrefetchIn(Prefetch pf, File raw, MessageDigest md, long total, int job) throws IOException {
            this.pf = pf; this.raf = new RandomAccessFile(raw, "r"); this.md = md; this.total = total; this.job = job;
        }
        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n < 0 ? -1 : (b[0] & 255);
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len <= 0) return 0;
            if (pos >= total) return -1;
            int want = (int) Math.min((long) len, Math.min(65536L, total - pos));
            while (true) {
                if (stopNow(job)) throw new IOException("已取消");
                Exception e = pf.err;
                if (e != null) throw new IOException(msg(e));
                if (pf.abort) throw new IOException("已取消");
                int ci = (int) (pos / pf.chunk);
                long inChunk = pos - (long) ci * pf.chunk;
                long h = pf.have.get(ci);
                if (h > inChunk) {
                    int n = (int) Math.min((long) want, h - inChunk);
                    raf.seek(pos);
                    int r = raf.read(b, off, n);
                    if (r > 0) {
                        md.update(b, off, r);
                        pos += r;
                        reportProg();
                        return r;
                    }
                }
                if (pf.latch.getCount() == 0L) throw new IOException("分片不完整");
                try { Thread.sleep(12L); } catch (InterruptedException ie) { throw new IOException("已取消"); }
                reportProg();
            }
        }
        void reportProg() {
            long now = System.currentTimeMillis();
            if (now - lastReport >= 250L) {
                lastReport = now;
                long done = pf.totalDone.get();
                if (done > total) done = total;
                int pct = total > 0 ? (int) Math.min(70L, done * 70L / total) : 0;
                if (pct != lastPct) { lastPct = pct; report(pct, done, total > 0 ? total : done, 0); }
            }
        }
        @Override public void close() throws IOException { try { raf.close(); } catch (Throwable ignore) {} }
    }

    static void pumpPng(InputStream tin, PngTableParser parser, String pwd) throws Exception {
        Inflater inf = new Inflater();
        try {
            byte[] sig = new byte[8];
            readExact(tin, sig, 0, 8);
            if (!(sig[0] == (byte) 137 && sig[1] == 80 && sig[2] == 78 && sig[3] == 71 && sig[4] == 13 && sig[5] == 10 && sig[6] == 26 && sig[7] == 10)) {
                throw new StreamFallback("not png");
            }
            byte[] ch = new byte[8];
            byte[] inBuf = new byte[65536];
            byte[] outBuf = new byte[65536];
            long pixelSkip = 0;
            boolean done = false;
            byte[] iv = new byte[12];
            int ivLen = 0;
            Cipher cipher = null;
            boolean cipherReady = false;
            while (!done) {
                readExact(tin, ch, 0, 8);
                long clen = u32l(ch, 0);
                String ctype = new String(ch, 4, 4, "US-ASCII");
                if (clen < 0 || clen > 268435456L) throw new StreamFallback("chunk");
                int nlen = (int) clen;
                if ("IHDR".equals(ctype)) {
                    if (nlen < 13) throw new StreamFallback("ihdr");
                    byte[] ih = new byte[nlen];
                    readExact(tin, ih, 0, nlen);
                    readExact(tin, ch, 0, 4);
                    long w = u32l(ih, 0), h = u32l(ih, 4);
                    int ct = ih[9] & 255;
                    int bpp = ct == 0 ? 1 : (ct == 2 ? 3 : (ct == 3 ? 1 : (ct == 4 ? 2 : 4)));
                    pixelSkip = h * (w * bpp + 1);
                } else if ("IDAT".equals(ctype)) {
                    int left = nlen;
                    while (left > 0) {
                        int take = Math.min(left, inBuf.length);
                        readExact(tin, inBuf, 0, take);
                        left -= take;
                        inf.setInput(inBuf, 0, take);
                        while (true) {
                            int m;
                            try { m = inf.inflate(outBuf); }
                            catch (java.util.zip.DataFormatException de) { throw new StreamFallback("inflate"); }
                            if (m <= 0) break;
                            int o = 0;
                            if (pixelSkip > 0) {
                                int skip = (int) Math.min(pixelSkip, (long) m);
                                pixelSkip -= skip;
                                o += skip;
                            }
                            if (o >= m) continue;
                            int n = m - o;
                            if (pwd.length() == 0) {
                                parser.feed(outBuf, o, n);
                            } else {
                                if (!cipherReady) {
                                    int takeIv = Math.min(12 - ivLen, n);
                                    System.arraycopy(outBuf, o, iv, ivLen, takeIv);
                                    ivLen += takeIv; o += takeIv; n -= takeIv;
                                    if (ivLen < 12) continue;
                                    byte[] key = pbkdf2(pwd.getBytes("UTF-8"), "xcn2025".getBytes("UTF-8"), 100000, 32);
                                    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                                    c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
                                    cipher = c; cipherReady = true;
                                    if (n <= 0) continue;
                                }
                                byte[] dec;
                                try { dec = cipher.update(outBuf, o, n); }
                                catch (Throwable te) { throw new StreamFallback("dec"); }
                                if (dec != null && dec.length > 0) parser.feed(dec, 0, dec.length);
                            }
                        }
                    }
                    readExact(tin, ch, 0, 4);
                } else if ("IEND".equals(ctype)) {
                    if (nlen > 0) skipExact(tin, nlen);
                    readExact(tin, ch, 0, 4);
                    done = true;
                } else {
                    if (nlen > 0) skipExact(tin, nlen);
                    readExact(tin, ch, 0, 4);
                }
            }
            if (cipherReady) {
                byte[] tail;
                try { tail = cipher.doFinal(); }
                catch (Throwable te) { throw new StreamFallback("tag"); }
                if (tail != null && tail.length > 0) parser.feed(tail, 0, tail.length);
            }
        } finally {
            try { inf.end(); } catch (Throwable ignore) {}
        }
    }

    static void readExact(InputStream in, byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n = in.read(b, off, len);
            if (n < 0) throw new IOException("连接中断");
            off += n; len -= n;
        }
    }
    static void skipExact(InputStream in, long n) throws IOException {
        byte[] b = new byte[65536];
        while (n > 0) {
            int m = in.read(b, 0, (int) Math.min((long) b.length, n));
            if (m < 0) throw new IOException("连接中断");
            n -= m;
        }
    }
    static long u32l(byte[] b, int o) {
        return (((long) (b[o] & 255)) << 24) | (((long) (b[o + 1] & 255)) << 16) | (((long) (b[o + 2] & 255)) << 8) | ((long) (b[o + 3] & 255));
    }
    static long u64b(byte[] b, int o) { return (u32l(b, o) << 32) | u32l(b, o + 4); }
    static String hexOf(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte x : d) { String h = Integer.toHexString(x & 255); if (h.length() == 1) sb.append('0'); sb.append(h); }
        return sb.toString();
    }

    static List<Item> streamDecode(String url, File dir, String ck, String pwd, int job) throws Exception {
        if (dir == null) throw new StreamFallback("no dir");
        if (!dir.exists()) dir.mkdirs();
        if (pwd == null) pwd = "";
        File raw = new File(dir, "c2_" + md5s(url) + ".bin");
        try { raw.delete(); } catch (Throwable ignore) {}
        FileOutputStream rawOut = null;
        InputStream netIn = null;
        HttpURLConnection conn = null;
        Prefetch pf = null;
        long total = -1L;
        resetLive(dir, job);
        PngTableParser parser = new PngTableParser(dir, ck, job);
        boolean ok = false, keepRaw = false;
        try {
            conn = open(url);
            int code = conn.getResponseCode();
            if (code == 403) {
                try { conn.disconnect(); } catch (Throwable ignore) {}
                conn = openRef(url);
                code = conn.getResponseCode();
            }
            if (code < 200 || code >= 300) throw new StreamFallback("HTTP " + code);
            String enc = conn.getHeaderField("Content-Encoding");
            if (enc != null && enc.length() > 0 && !"identity".equalsIgnoreCase(enc)) throw new StreamFallback("encoding");
            total = conn.getContentLength();
            String etag = normEtag(conn.getHeaderField("ETag"));
            String ar = conn.getHeaderField("Accept-Ranges");
            boolean par = total > PAR_MIN_BYTES && ar != null && ar.toLowerCase().contains("bytes");
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            InputStream tin;
            if (par) {
                Prefetch p = new Prefetch(url, raw, total, job);
                boolean started = false;
                try { p.start(); started = true; } catch (Throwable ignore) { p.abortNow(); }
                if (started) {
                    pf = p;
                    try { conn.disconnect(); } catch (Throwable ignore) {}
                    conn = null;
                    tin = new PrefetchIn(p, raw, md5, total, job);
                } else {
                    rawOut = new FileOutputStream(raw);
                    netIn = new BufferedInputStream(conn.getInputStream(), 65536);
                    tin = new TeeIn(netIn, rawOut, md5, total, job);
                }
            } else {
                rawOut = new FileOutputStream(raw);
                netIn = new BufferedInputStream(conn.getInputStream(), 65536);
                tin = new TeeIn(netIn, rawOut, md5, total, job);
            }
            pumpPng(tin, parser, pwd);
            if (parser.state != PK_STATE_DONE) throw new StreamFallback("incomplete");
            String got = hexOf(md5.digest());
            if (etag.length() > 0 && !etag.equals(got)) {
                throw new Exception("下载校验失败，文件在网络传输中损坏，请再试一次");
            }
            ok = true;
            return parser.items;
        } catch (StreamFallback sf) {
            if (pf != null) {
                if (!stopNow(job) && pf.awaitComplete()) {
                    keepRaw = true;
                    try { markDone(raw, total); } catch (Throwable ignore) {}
                } else {
                    pf.abortNow();
                }
            } else {
                keepRaw = true;
            }
            throw sf;
        } catch (IOException ioe) {
            if (pf != null) {
                pf.shutdown();
                try { raw.delete(); } catch (Throwable ignore) {}
            } else {
                keepRaw = true;
            }
            if (stopNow(job) || msg(ioe).contains("已取消")) throw new Exception("已取消");
            throw new StreamFallback("io");
        } finally {
            if (pf != null) pf.shutdown();
            try { if (rawOut != null) { rawOut.flush(); rawOut.close(); } } catch (Throwable ignore) {}
            try { if (netIn != null) netIn.close(); } catch (Throwable ignore) {}
            try { if (conn != null) conn.disconnect(); } catch (Throwable ignore) {}
            if (!ok) {
                parser.abort();
                if (!keepRaw) {
                    try { raw.delete(); } catch (Throwable ignore) {}
                    try { new File(raw.getAbsolutePath() + ".len").delete(); } catch (Throwable ignore) {}
                }
            } else {
                try { raw.delete(); } catch (Throwable ignore) {}
            }
        }
    }

    static String buildResult(File dir, String url, List<Item> files, boolean cached) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"ok\":true,\"cached\":").append(cached ? 1 : 0).append(",\"url\":").append(q(url)).append(",\"files\":[");
        for (int i = 0; i < files.size(); i++) {
            Item it = files.get(i);
            if (i > 0) sb.append(',');
            boolean exists = false;
            try { exists = dir != null && new File(dir, it.id).exists(); } catch (Throwable ignore) {}
            sb.append("{\"name\":").append(q(it.name))
              .append(",\"size\":").append(it.size)
              .append(",\"id\":").append(q(it.id))
              .append(",\"has\":").append(exists ? 1 : 0).append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    public static String netDecrypt(String str, String str2, File file) throws Exception {
        return netDecrypt(str, str2, file, activeJob);
    }

    public static String netDecrypt(String str, String str2, File file, int job) throws Exception {
        lastHash = null;
        curJob.set(Integer.valueOf(job));
        try {
            if (str == null) throw new Exception("请输入内容");
            String input = str.trim();
            if (input.length() == 0) throw new Exception("请输入内容");
            if (input.matches("^[A-Za-z0-9]{12}$")) input = "TJ_qdqqd_" + input;
            if (input.matches("^TJ_qdqqd_[A-Za-z0-9]+$")) {
                String resolved = resolveTuyu(input);
                if (resolved == null || resolved.length() == 0) throw new Exception("图语无效");
                input = resolved;
            }
            if (!input.startsWith("http://") && !input.startsWith("https://")) {
                throw new Exception("不是有效的图片地址或图语");
            }
            if (file != null && !file.exists()) file.mkdirs();
            String pwd = str2 == null ? "" : str2.trim();
            String ckey = cacheKey(input);

            /* 1) 本机缓存命中：直接秒开，不再下载 */
            if (stopNow(job)) throw new Exception("已取消");
            if (file != null) {
                List<Item> hit = cacheLoad(file, ckey);
                if (hit != null && hit.size() > 0) {
                    return buildResult(file, input, hit, true);
                }
            }

            /* 2) 流式边下边解：明文 PNG 图夹每解出一个文件就回调前端预览 */
            if (file != null) {
                try {
                    List<Item> st = streamDecode(input, file, ckey, pwd, job);
                    if (stopNow(job)) throw new Exception("已取消");
                    if (st != null && st.size() > 0) {
                        cacheRegister(file, ckey, st, input);
                        cacheCleanLru(file, ckey);
                        report(100);
                        return buildResult(file, input, st, false);
                    }
                } catch (StreamFallback sf) {
                    /* 继续走完整下载 + 解包兜底 */
                } catch (Exception se) {
                    if (stopNow(job) || msg(se).contains("已取消")) throw new Exception("已取消");
                    throw se;
                }
            }

            /* 3) 兜底：完整下载（断点续传/重试/代理）+ 解包（GIF、加密、动态格式） */
            if (stopNow(job)) throw new Exception("已取消");
            File dl = downloadToFile(input, file);
            if (stopNow(job)) throw new Exception("已取消");
            if (dl == null) throw new Exception("下载失败");
            long len = dl.length();
            if (len == 0) throw new Exception("下载失败");
            List<Item> files = null;
            Exception lastErr = null;
            report(71);
            if (pwd.length() > 0) {
                try {
                    files = unpackFile(dl, pwd, file);
                    if (files != null && files.size() == 0) files = null;
                } catch (Exception e) {
                    lastErr = e;
                }
            } else {
                try {
                    files = unpackFile(dl, "", file);
                    if (files != null && files.size() == 0) files = null;
                } catch (Exception e) {
                    lastErr = e;
                }
                if (files == null) {
                    String hash = null;
                    try { hash = sha256Hex(dl); } catch (Throwable ignore) {}
                    lastHash = hash;
                    report(74);
                    ArrayList<String> pwds = new ArrayList<String>();
                    if (hash != null && hash.length() > 0) {
                        try {
                            String auto = pwdByHash(hash);
                            if (auto != null && auto.trim().length() > 0) pwds.add(auto.trim());
                        } catch (Throwable ignore) {}
                    }
                    if (!pwds.contains("0369")) pwds.add("0369");
                    for (int i = 0; i < pwds.size() && files == null; i++) {
                        try {
                            List<Item> r = unpackFile(dl, pwds.get(i), file);
                            if (r != null && r.size() > 0) files = r;
                        } catch (Exception e) {
                            lastErr = pickBetter(lastErr, e);
                        }
                    }
                }
            }
            if (files == null || files.size() == 0) {
                String em = lastErr == null ? "" : msg(lastErr);
                if (em.contains("密码错误")) {
                    throw new Exception("密码不对 " + em.substring(em.indexOf("密码错误") + 4).trim());
                }
                if (em.contains("非原图") || em.contains("无法识别") || em.contains("数据损坏") || em.contains("密码")) {
                    throw new Exception(em);
                }
                if (lastErr != null) throw lastErr;
                throw new Exception("解包失败");
            }
            if (stopNow(job)) throw new Exception("已取消");
            report(99);
            try { dl.delete(); } catch (Throwable ignore) {}
            try { new File(file, "hid3_" + len + ".bin").delete(); } catch (Throwable ignore) {}
            try { cleanTemp(file); } catch (Throwable ignore) {}
            if (file != null) {
                cacheRegister(file, ckey, files, input);
                cacheCleanLru(file, ckey);
            }
            return buildResult(file, input, files, false);
        } catch (Throwable th) {
            return "{\"ok\":false,\"err\":" + q(msg(th)) + ",\"hash\":\"" + (lastHash == null ? "" : lastHash) + "\"}";
        } finally {
            curJob.remove();
        }
    }

    public static String tuyuFromUrl(String str) throws Exception {
        if (str != null) {
            try {
                if (str.trim().length() != 0) {
                    return "{\"ok\":true,\"tuyu\":" + q(storeTuyu(str.trim())) + ",\"url\":" + q(str.trim()) + "}";
                }
            } catch (Throwable th) {
                return "{\"ok\":false,\"err\":" + q(msg(th)) + "}";
            }
        }
        throw new Exception("先填图片直链");
    }

    public static String makeTuyu(byte[] bArr, String str) throws Exception {
        try {
            String strUploadToOss = uploadToOss(bArr, str);
            return "{\"ok\":true,\"tuyu\":" + q(storeTuyu(strUploadToOss)) + ",\"url\":" + q(strUploadToOss) + "}";
        } catch (Throwable th) {
            return "{\"ok\":false,\"err\":" + q(msg(th)) + "}";
        }
    }

    static String serverPassword(File file) throws Exception {
        String strSha256Hex = sha256Hex(file);
        if (strSha256Hex.length() == 0) {
            return null;
        }
        lastHash = strSha256Hex;
        String strPick = pick(httpText("https://api-tj.qdqqd.com/xapi/get?hash=" + strSha256Hex, null), "password");
        if (strPick == null || strPick.length() == 0) {
            return null;
        }
        try {
            byte[] bArrB64d = b64d(strPick);
            if (bArrB64d == null) {
                return null;
            }
            return new String(bArrB64d, "UTF-8");
        } catch (Throwable unused) {
            return null;
        }
    }

    static String md5s(String str) {
        try {
            byte[] bArrDigest = MessageDigest.getInstance("MD5").digest(str.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bArrDigest) {
                String hexString = Integer.toHexString(b & 255);
                if (hexString.length() == 1) {
                    sb.append('0');
                }
                sb.append(hexString);
            }
            return sb.toString();
        } catch (Throwable unused) {
            return String.valueOf(str.hashCode());
        }
    }

    public static String pwdByHash(String str) {
        byte[] bArrB64d;
        if (str == null) {
            return "";
        }
        try {
            if (str.length() == 0) {
                return "";
            }
            String strPick = pick(httpText("https://api-tj.qdqqd.com/xapi/get?hash=" + str.trim(), null), "password");
            if (strPick != null && strPick.length() != 0 && (bArrB64d = b64d(strPick)) != null) {
                return new String(bArrB64d, "UTF-8");
            }
            return "";
        } catch (Throwable unused) {
            return "";
        }
    }

    static String sha256Hex(File file) throws Exception {
        int i;
        MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
        BufferedInputStream bufferedInputStream = new BufferedInputStream(new FileInputStream(file), 1048576);
        try {
            byte[] bArr = new byte[1048576];
            while (true) {
                int i2 = bufferedInputStream.read(bArr);
                if (i2 > 0) {
                    messageDigest.update(bArr, 0, i2);
                } else {
                    try {
                        break;
                    } catch (Throwable unused) {
                    }
                }
            }
            bufferedInputStream.close();
            byte[] bArrDigest = messageDigest.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : bArrDigest) {
                String hexString = Integer.toHexString(b & 255);
                if (hexString.length() == 1) {
                    sb.append('0');
                }
                sb.append(hexString);
            }
            return sb.toString();
        } catch (Throwable th) {
            try {
                bufferedInputStream.close();
            } catch (Throwable unused2) {
            }
            throw th;
        }
    }

    static String resolveTuyu(String str) throws Exception {
        String code = (str == null ? "" : str.trim()).replaceAll("(?i)^TJ_qdqqd_", "");
        if (code.length() == 0) throw new Exception("图语无效");
        String cached = cacheGet(code);
        if (cached != null && cached.length() > 0) return cached;

        String withPrefix = "{\"key\":\"" + b64(("TJ_qdqqd_" + code).getBytes("UTF-8")) + "\"}";
        String plain = "{\"key\":\"" + b64(code.getBytes("UTF-8")) + "\"}";
        String[] bodies = {withPrefix, plain};
        String[] paths = {"/xurl/get", "/xurl/get/"};
        boolean invalid = false;
        for (int attempt = 0; attempt < 3; attempt++) {
            boolean gotHttp = false;
            for (int b = 0; b < bodies.length; b++) {
                for (int p = 0; p < paths.length; p++) {
                    try {
                        String[] r = httpStatus(API + paths[p], bodies[b]);
                        int codeNum = num0(r[0]);
                        String txt = r[1] == null ? "" : r[1].trim();
                        if (codeNum == 200 && txt.length() > 0 && txt.charAt(0) == '{') {
                            gotHttp = true;
                            String pickUrl = pick(txt, "url");
                            if (pickUrl != null && pickUrl.length() > 0) {
                                byte[] dec = b64d(pickUrl);
                                if (dec != null) {
                                    String url = new String(dec, "UTF-8");
                                    if (url.length() > 0) {
                                        cachePut(code, url);
                                        return url;
                                    }
                                }
                            }
                            String lower = txt.toLowerCase();
                            if (!lower.contains("无效的key格式") && !lower.contains("invalid key format")
                                    && (lower.contains("不存在") || lower.contains("未找到") || lower.contains("not found")
                                        || lower.contains("nokey") || lower.contains("无效"))) {
                                invalid = true;
                            }
                        }
                    } catch (Throwable ignore) {}
                }
            }
            if (invalid) break;
            if (gotHttp) break;
            if (attempt < 2) {
                try { Thread.sleep(350L * (attempt + 1)); } catch (Throwable ignore) {}
            }
        }
        if (cached != null && cached.length() > 0) return cached;
        if (invalid) throw new Exception("图语无效");
        throw new Exception("网络异常，请稍后重试");
    }

    static String[] xurlCall(String str, String str2) throws IOException {
        String[] strArrHttpStatus;
        try {
            strArrHttpStatus = httpStatus(API + str, str2);
        } catch (Throwable unused) {
            strArrHttpStatus = null;
        }
        if (strArrHttpStatus != null && "200".equals(strArrHttpStatus[0])) {
            return strArrHttpStatus;
        }
        try {
            String[] strArrHttpStatus2 = httpStatus(API + str + "/", str2);
            if ("200".equals(strArrHttpStatus2[0]) || strArrHttpStatus == null) {
                return strArrHttpStatus2;
            }
        } catch (Throwable unused2) {
        }
        return strArrHttpStatus == null ? new String[]{"0", ""} : strArrHttpStatus;
    }

    static int num0(String str) {
        try {
            return Integer.parseInt(String.valueOf(str).trim());
        } catch (Throwable unused) {
            return -1;
        }
    }

    static String storeTuyu(String str) throws Exception {
        String str2 = xurlCall("/xurl/store", "{\"url\":\"" + b64(str.getBytes("UTF-8")) + "\"}")[1];
        if (str2 == null) {
            str2 = "";
        }
        String strPick = pick(str2, "key");
        if (strPick == null) {
            throw new Exception("生成图语失败");
        }
        return new String(b64d(strPick), "UTF-8");
    }

    /* JADX WARN: Code duplicated, block: B:13:0x0055  */
    static String uploadToOss(byte[] bArr, String str) throws Exception {
        String lowerCase;
        int iLastIndexOf;
        String strHttpText = httpText("https://urc.icve.com.cn/stage-api/getOssSecret", "{\"product_id\":\"12321321321321321321\",\"user_id\":\"f6c0acd88f5a4690acd39514558b1fde\",\"params\":\"\"}");
        String strPick = pick(strHttpText, "dir");
        String strPick2 = pick(strHttpText, "random");
        String strPick3 = pick(strHttpText, "policy");
        String strPick4 = pick(strHttpText, "accessId");
        String strPick5 = pick(strHttpText, "signature");
        String strPick6 = pick(strHttpText, "callback");
        String strPick7 = pick(strHttpText, "file_system_url");
        if (strPick == null || strPick3 == null || strPick7 == null) {
            throw new Exception("拿不到上传凭证");
        }
        if (str == null || (iLastIndexOf = str.lastIndexOf(46)) <= 0) {
            lowerCase = "png";
        } else {
            lowerCase = str.substring(iLastIndexOf + 1).toLowerCase();
            if (!lowerCase.matches("^[a-z0-9]{1,8}$")) {
                lowerCase = "png";
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(strPick);
        sb.append("/");
        if (strPick2 == null) {
            strPick2 = "r";
        }
        sb.append(strPick2);
        sb.append("/");
        sb.append(randName());
        sb.append(".");
        sb.append(lowerCase);
        String string = sb.toString();
        String str2 = "----tj" + System.currentTimeMillis();
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        writeField(byteArrayOutputStream, str2, "key", string);
        writeField(byteArrayOutputStream, str2, "policy", strPick3);
        writeField(byteArrayOutputStream, str2, "OSSAccessKeyId", strPick4);
        writeField(byteArrayOutputStream, str2, "success_action_status", "200");
        writeField(byteArrayOutputStream, str2, "signature", strPick5);
        writeField(byteArrayOutputStream, str2, "callback", strPick6);
        byteArrayOutputStream.write(("--" + str2 + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + string.replaceAll(".*/", "") + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes("UTF-8"));
        byteArrayOutputStream.write(bArr);
        StringBuilder sb2 = new StringBuilder("\r\n--");
        sb2.append(str2);
        sb2.append("--\r\n");
        byteArrayOutputStream.write(sb2.toString().getBytes("UTF-8"));
        HttpURLConnection httpURLConnection = (HttpURLConnection) new URL(strPick7).openConnection();
        httpURLConnection.setConnectTimeout(20000);
        httpURLConnection.setReadTimeout(120000);
        httpURLConnection.setRequestMethod("POST");
        httpURLConnection.setDoOutput(true);
        httpURLConnection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + str2);
        httpURLConnection.setRequestProperty("User-Agent", UA);
        OutputStream outputStream = httpURLConnection.getOutputStream();
        byteArrayOutputStream.writeTo(outputStream);
        outputStream.flush();
        outputStream.close();
        int responseCode = httpURLConnection.getResponseCode();
        String all = readAll(responseCode >= 400 ? httpURLConnection.getErrorStream() : httpURLConnection.getInputStream());
        if (responseCode < 200 || responseCode >= 300) {
            throw new Exception("上传失败(" + responseCode + ") " + head(all, 120));
        }
        return "https://file.icve.com.cn/" + string;
    }

    static void writeField(ByteArrayOutputStream byteArrayOutputStream, String str, String str2, String str3) throws IOException {
        StringBuilder sb = new StringBuilder("--");
        sb.append(str);
        sb.append("\r\nContent-Disposition: form-data; name=\"");
        sb.append(str2);
        sb.append("\"\r\n\r\n");
        if (str3 == null) {
            str3 = "";
        }
        sb.append(str3);
        sb.append("\r\n");
        byteArrayOutputStream.write(sb.toString().getBytes("UTF-8"));
    }

    static String randName() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            sb.append("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".charAt((int) (Math.random() * ((double) 62))));
        }
        return sb.toString();
    }

    static byte[] download(String str) throws Exception {
        try {
            return httpBytes(str, null);
        } catch (Throwable unused) {
            return httpBytes(PROXY + b64(str.getBytes("UTF-8")), null);
        }
    }

    static byte[] httpBytes(String str, String str2) throws IOException {
        HttpURLConnection httpURLConnection = (HttpURLConnection) new URL(str).openConnection();
        httpURLConnection.setConnectTimeout(20000);
        httpURLConnection.setReadTimeout(60000);
        httpURLConnection.setInstanceFollowRedirects(true);
        httpURLConnection.setRequestProperty("User-Agent", UA);
        httpURLConnection.setRequestProperty("Accept", "image/*,*/*;q=0.8");
        if (str2 != null) {
            httpURLConnection.setRequestProperty("Referer", str2);
        }
        int responseCode = httpURLConnection.getResponseCode();
        if (responseCode >= 400) {
            throw new IOException("HTTP " + responseCode);
        }
        InputStream inputStream = httpURLConnection.getInputStream();
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        byte[] bArr = new byte[65536];
        int i = 0;
        while (true) {
            int i2 = inputStream.read(bArr);
            if (i2 <= 0) {
                inputStream.close();
                return byteArrayOutputStream.toByteArray();
            }
            i += i2;
            if (i > MAX_BYTES) {
                throw new IOException("文件太大，请下载到本地再解包");
            }
            byteArrayOutputStream.write(bArr, 0, i2);
        }
    }

    static String[] httpStatus(String str, String str2) throws IOException {
        String all;
        HttpURLConnection httpURLConnection = (HttpURLConnection) new URL(str).openConnection();
        httpURLConnection.setConnectTimeout(15000);
        httpURLConnection.setReadTimeout(40000);
        httpURLConnection.setInstanceFollowRedirects(true);
        httpURLConnection.setRequestProperty("User-Agent", UA);
        if (str2 != null) {
            httpURLConnection.setRequestMethod("POST");
            httpURLConnection.setRequestProperty("Content-Type", "application/json");
            httpURLConnection.setDoOutput(true);
            OutputStream outputStream = httpURLConnection.getOutputStream();
            outputStream.write(str2.getBytes("UTF-8"));
            outputStream.flush();
            outputStream.close();
        }
        int responseCode = httpURLConnection.getResponseCode();
        try {
            all = readAll(responseCode >= 400 ? httpURLConnection.getErrorStream() : httpURLConnection.getInputStream());
        } catch (Throwable unused) {
            all = "";
        }
        return new String[]{String.valueOf(responseCode), all};
    }

    static String httpText(String str, String str2) throws IOException {
        HttpURLConnection httpURLConnection = (HttpURLConnection) new URL(str).openConnection();
        httpURLConnection.setConnectTimeout(15000);
        httpURLConnection.setReadTimeout(40000);
        httpURLConnection.setInstanceFollowRedirects(true);
        httpURLConnection.setRequestProperty("User-Agent", UA);
        if (str2 != null) {
            httpURLConnection.setRequestMethod("POST");
            httpURLConnection.setRequestProperty("Content-Type", "application/json");
            httpURLConnection.setDoOutput(true);
            OutputStream outputStream = httpURLConnection.getOutputStream();
            outputStream.write(str2.getBytes("UTF-8"));
            outputStream.flush();
            outputStream.close();
        }
        return readAll(httpURLConnection.getResponseCode() >= 400 ? httpURLConnection.getErrorStream() : httpURLConnection.getInputStream());
    }

    static String readAll(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            return "";
        }
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        byte[] bArr = new byte[8192];
        while (true) {
            int i = inputStream.read(bArr);
            if (i <= 0) {
                inputStream.close();
                return byteArrayOutputStream.toString("UTF-8");
            }
            byteArrayOutputStream.write(bArr, 0, i);
        }
    }

    public static String thumbOf(File file, int i) {
        if (file != null) {
            try {
                if (file.exists() && file.length() != 0) {
                    if (i < 96) {
                        i = 96;
                    }
                    if (i > 2400) {
                        i = 2400;
                    }
                    Bitmap frameAtTime = null;
                    try {
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                        if (options.outWidth > 0 && options.outHeight > 0) {
                            int i2 = 1;
                            while (true) {
                                int i3 = i2 * 2;
                                if (options.outWidth / i3 < i && options.outHeight / i3 < i) {
                                    break;
                                }
                                i2 = i3;
                            }
                            BitmapFactory.Options options2 = new BitmapFactory.Options();
                            options2.inSampleSize = i2;
                            options2.inPreferredConfig = Bitmap.Config.RGB_565;
                            frameAtTime = BitmapFactory.decodeFile(file.getAbsolutePath(), options2);
                        }
                    } catch (Throwable unused) {
                    }
                    if (frameAtTime == null) {
                        MediaMetadataRetriever mediaMetadataRetriever = new MediaMetadataRetriever();
                        try {
                            mediaMetadataRetriever.setDataSource(file.getAbsolutePath());
                            frameAtTime = mediaMetadataRetriever.getFrameAtTime(0L);
                        } catch (Throwable unused2) {
                        }
                        try {
                            mediaMetadataRetriever.release();
                        } catch (Throwable unused3) {
                        }
                    }
                    if (frameAtTime == null) {
                        return "";
                    }
                    int width = frameAtTime.getWidth();
                    int height = frameAtTime.getHeight();
                    int iMax = Math.max(width, height);
                    if (iMax > i) {
                        float f = i / iMax;
                        Bitmap bitmapCreateScaledBitmap = Bitmap.createScaledBitmap(frameAtTime, Math.max(1, Math.round(width * f)), Math.max(1, Math.round(height * f)), true);
                        if (bitmapCreateScaledBitmap != frameAtTime) {
                            try {
                                frameAtTime.recycle();
                            } catch (Throwable unused4) {
                            }
                            frameAtTime = bitmapCreateScaledBitmap;
                        }
                    }
                    ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
                    frameAtTime.compress(Bitmap.CompressFormat.JPEG, 80, byteArrayOutputStream);
                    try {
                        frameAtTime.recycle();
                    } catch (Throwable unused5) {
                    }
                    return "data:image/jpeg;base64," + Base64.encodeToString(byteArrayOutputStream.toByteArray(), 2);
                }
            } catch (Throwable unused6) {
            }
        }
        return "";
    }

    static File keepDir(File file) {
        try {
            File file2 = new File(file.getParentFile(), "tjkeep");
            if (!file2.exists()) {
                file2.mkdirs();
            }
            return file2;
        } catch (Throwable unused) {
            return null;
        }
    }

    static void markDone(File file, long j) {
        try {
            FileOutputStream fileOutputStream = new FileOutputStream(file.getAbsolutePath() + ".len");
            fileOutputStream.write(String.valueOf(j).getBytes("UTF-8"));
            fileOutputStream.close();
        } catch (Throwable unused) {
        }
    }

    static boolean isDone(File file) {
        byte[] bArr;
        int i;
        try {
            File file2 = new File(file.getAbsolutePath() + ".len");
            if (!file2.exists() || (i = new FileInputStream(file2).read((bArr = new byte[32]))) <= 0) {
                return false;
            }
            long j = Long.parseLong(new String(bArr, 0, i, "UTF-8").trim());
            return j > 0 && file.length() >= j;
        } catch (Throwable unused) {
            return false;
        }
    }

    /* JADX WARN: Code duplicated, block: B:58:0x014b A[RETURN] */
    /* JADX WARN: Code duplicated, block: B:59:0x014c  */
    /* JADX WARN: Code duplicated, block: B:66:0x00a9 A[EXC_TOP_SPLITTER, SYNTHETIC] */
    static void delQuiet(File file) {
        if (file == null) return;
        try { file.delete(); } catch (Throwable ignore) {}
        try { new File(file.getAbsolutePath() + ".len").delete(); } catch (Throwable ignore) {}
    }

    static File downloadToFile(String str, File file) throws Exception {
        if (stopMe()) throw new Exception("已取消");
        if (file != null && !file.exists()) {
            file.mkdirs();
        }
        File file2 = new File(file, "c2_" + md5s(str) + ".bin");
        String[] strArrProbeInfo = probeInfo(str);
        if (stopMe()) throw new Exception("已取消");
        long total;
        try {
            total = Long.parseLong(strArrProbeInfo[0]);
        } catch (Throwable unused) {
            total = -1L;
        }
        String etag = strArrProbeInfo[1] == null ? "" : strArrProbeInfo[1];
        if (file2.exists() && file2.length() > 0) {
            long fl = file2.length();
            boolean over = total > 0 && fl > total;
            boolean full = !over && isDone(file2) && (total > 0 ? fl == total : true);
            if (full) {
                if (etag.length() == 0 || etag.equals(md5File(file2))) {
                    markDone(file2, fl);
                    return file2;
                }
                delQuiet(file2);
            } else if (over) {
                delQuiet(file2);
            }
        }
        File got = null;
        Exception lastErr = null;
        for (int attempt = 0; attempt < 2 && got == null; attempt++) {
            if (stopMe()) throw new Exception("已取消");
            try {
                got = dl(str, file2);
            } catch (Exception e) {
                if (stopMe() || msg(e).contains("已取消")) throw new Exception("已取消");
                lastErr = e;
                if (attempt == 1) {
                    try {
                        got = dl(PROXY + b64(str.getBytes("UTF-8")), file2);
                    } catch (Exception e2) {
                        if (stopMe() || msg(e2).contains("已取消")) throw new Exception("已取消");
                        lastErr = e2;
                        throw new Exception("下载失败：" + head(msg(e2), 50));
                    }
                }
            }
            if (stopMe()) throw new Exception("已取消");
            if (got != null && etag.length() > 0 && !etag.equals(md5File(got))) {
                delQuiet(got);
                got = null;
                report(20, 0L, Math.max(1L, total), 0);
                try { Thread.sleep(200L); } catch (Throwable ignore) {}
                if (stopMe()) throw new Exception("已取消");
            }
        }
        if (got == null) {
            if (lastErr != null && msg(lastErr).length() > 0 && !msg(lastErr).contains("校验")) {
                throw new Exception("下载失败：" + head(msg(lastErr), 50));
            }
            throw new Exception("下载校验失败，文件在网络传输中损坏，请再试一次");
        }
        return got;
    }

    static HttpURLConnection open(String str) throws IOException {
        HttpURLConnection httpURLConnection = (HttpURLConnection) new URL(str).openConnection();
        httpURLConnection.setConnectTimeout(20000);
        httpURLConnection.setReadTimeout(60000);
        httpURLConnection.setInstanceFollowRedirects(true);
        httpURLConnection.setRequestProperty("User-Agent", UA);
        httpURLConnection.setRequestProperty("Accept", "image/*,*/*;q=0.8");
        httpURLConnection.setRequestProperty("Accept-Encoding", "identity");
        return regConn(httpURLConnection);
    }

    static HttpURLConnection openRef(String str) throws IOException {
        HttpURLConnection httpURLConnectionOpen = open(str);
        httpURLConnectionOpen.setRequestProperty("Referer", SITE);
        return httpURLConnectionOpen;
    }

    static String normEtag(String str) {
        if (str == null) {
            return "";
        }
        String strTrim = str.trim();
        if (strTrim.startsWith("W/")) {
            strTrim = strTrim.substring(2);
        }
        if (strTrim.length() > 2 && strTrim.charAt(0) == '\"' && strTrim.charAt(strTrim.length() - 1) == '\"') {
            strTrim = strTrim.substring(1, strTrim.length() - 1);
        }
        if (strTrim.length() != 32) {
            return "";
        }
        for (int i = 0; i < 32; i++) {
            char cCharAt = strTrim.charAt(i);
            if (!((cCharAt >= '0' && cCharAt <= '9') || (cCharAt >= 'a' && cCharAt <= 'f') || (cCharAt >= 'A' && cCharAt <= 'F'))) {
                return "";
            }
        }
        return strTrim.toLowerCase();
    }

    static String[] probeInfo(String str) {
        long j;
        try {
            HttpURLConnection httpURLConnectionOpen = open(str);
            httpURLConnectionOpen.setRequestMethod("HEAD");
            int responseCode = httpURLConnectionOpen.getResponseCode();
            long contentLength = httpURLConnectionOpen.getContentLength();
            String strNormEtag = normEtag(httpURLConnectionOpen.getHeaderField("ETag"));
            try {
                httpURLConnectionOpen.disconnect();
            } catch (Throwable unused) {
            }
            if (responseCode >= 200 && responseCode < 400 && contentLength > 0) {
                return new String[]{String.valueOf(contentLength), strNormEtag};
            }
        } catch (Throwable unused2) {
        }
        try {
            HttpURLConnection httpURLConnectionOpen2 = open(str);
            httpURLConnectionOpen2.setRequestProperty("Range", "bytes=0-0");
            int responseCode2 = httpURLConnectionOpen2.getResponseCode();
            String headerField = httpURLConnectionOpen2.getHeaderField("Content-Range");
            if (responseCode2 != 206 || headerField == null || headerField.indexOf(47) <= 0) {
                j = -1;
            } else {
                try {
                    j = Long.parseLong(headerField.substring(headerField.lastIndexOf(47) + 1).trim());
                } catch (Throwable unused3) {
                    j = -1;
                }
            }
            String strNormEtag2 = normEtag(httpURLConnectionOpen2.getHeaderField("ETag"));
            try {
                httpURLConnectionOpen2.disconnect();
            } catch (Throwable unused4) {
            }
            return new String[]{String.valueOf(j), strNormEtag2};
        } catch (Throwable unused5) {
            return new String[]{"-1", ""};
        }
    }

    static String md5File(File file) {
        int i;
        try {
            MessageDigest messageDigest = MessageDigest.getInstance("MD5");
            FileInputStream fileInputStream = new FileInputStream(file);
            byte[] bArr = new byte[1048576];
            while (true) {
                int i2 = fileInputStream.read(bArr);
                if (i2 > 0) {
                    messageDigest.update(bArr, 0, i2);
                } else {
                    try {
                        break;
                    } catch (Throwable unused) {
                    }
                }
            }
            fileInputStream.close();
            byte[] bArrDigest = messageDigest.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : bArrDigest) {
                String hexString = Integer.toHexString(b & 255);
                if (hexString.length() < 2) {
                    sb.append('0');
                }
                sb.append(hexString);
            }
            return sb.toString();
        } catch (Throwable unused2) {
            return "";
        }
    }

    /* JADX WARN: Code duplicated, block: B:14:0x0046  */
    static long probeTotal(String str) throws Exception {
        long contentLength;
        HttpURLConnection httpURLConnectionOpen = open(str);
        httpURLConnectionOpen.setRequestProperty("Range", "bytes=0-0");
        int responseCode = httpURLConnectionOpen.getResponseCode();
        String headerField = httpURLConnectionOpen.getHeaderField("Content-Range");
        if (responseCode == 206 && headerField != null && headerField.indexOf(47) > 0) {
            try {
                contentLength = Long.parseLong(headerField.substring(headerField.lastIndexOf(47) + 1).trim());
            } catch (Throwable unused) {
                contentLength = -1;
            }
        } else if (responseCode == 200) {
            contentLength = httpURLConnectionOpen.getContentLength();
            if (contentLength <= 0) {
                contentLength = -1;
            }
        } else {
            contentLength = -1;
        }
        try {
            httpURLConnectionOpen.disconnect();
        } catch (Throwable unused2) {
        }
        return contentLength;
    }

    static File dlParts(final String str, final File file, final long j, int i) throws Exception {
        Thread[] threadArr = null;
        AtomicLong atomicLong = null;
        int i2 = 0;
        boolean z;
        int i3 = i;
        if (i3 < 1) {
            i3 = 1;
        }
        int i4 = i3 > 8 ? 8 : i3;
        RandomAccessFile randomAccessFile = new RandomAccessFile(file, "rw");
        try {
            randomAccessFile.setLength(j);
            try {
                randomAccessFile.close();
                while (true) {
                    int i5 = 0;
                    while (true) {
                        if (i5 >= i2) {
                            z = false;
                            break;
                        }
                        if (threadArr[i5].isAlive()) {
                            z = true;
                            break;
                        }
                        i5++;
                    }
                    long j2 = atomicLong.get();
                    report((int) Math.min(70L, (j2 * 70) / Math.max(1L, j)), j2, j, 0);
                    if (!z) {
                        break;
                    }
                    Thread.sleep(400L);
                }
            } catch (Throwable unused) {
            }
            AtomicLong atomicLong2 = new AtomicLong(0L);
            final long j3 = j > 67108864 ? 4194304L : 2097152L;
            final long j4 = ((j + j3) - 1) / j3;
            boolean z2 = false;
            AtomicInteger atomicInteger = new AtomicInteger(0);
            Exception[] excArr = new Exception[1];
            Thread[] threadArr2 = new Thread[i4];
            int i6 = 0;
            while (i6 < i4) {
                final Exception[] excArr2 = excArr;
                final AtomicInteger atomicInteger2 = atomicInteger;
                Thread[] threadArr3 = threadArr2;
                int i7 = i6;
                final AtomicLong atomicLong3 = atomicLong2;
                Thread thread = new Thread(new Runnable() { // from class: com.siyecao.app.TjKit.1
                    @Override // java.lang.Runnable
                    public void run() {
                        boolean z3;
                        do {
                            synchronized (excArr2) {
                                if (excArr2[0] != null) {
                                    return;
                                }
                                long andIncrement = atomicInteger2.getAndIncrement();
                                if (andIncrement >= j4) {
                                    return;
                                }
                                long j5 = j3;
                                long j6 = andIncrement * j5;
                                long jMin = Math.min(j - 1, (j5 + j6) - 1);
                                z3 = false;
                                for (int i8 = 0; i8 < 4 && !z3; i8++) {
                                    try {
                                        TjKit.fetchRange(str, file, j6, jMin, atomicLong3);
                                        z3 = true;
                                    } catch (Exception e) {
                                        if (i8 == 3) {
                                            synchronized (excArr2) {
                                                Exception[] excArr3 = excArr2;
                                                if (excArr3[0] == null) {
                                                    excArr3[0] = e;
                                                }
                                            }
                                        } else {
                                            try {
                                                Thread.sleep(((long) (i8 + 1)) * 300);
                                            } catch (Throwable unused2) {
                                            }
                                        }
                                    }
                                }
                            }
                        } while (z3);
                    }
                });
                threadArr3[i7] = thread;
                thread.setName("tjpart" + i7);
                threadArr3[i7].start();
                i6 = i7 + 1;
                i4 = i4;
                threadArr2 = threadArr3;
                excArr = excArr;
                atomicInteger = atomicInteger;
                atomicLong2 = atomicLong3;
                z2 = false;
            }
            threadArr = threadArr2;
            Exception[] excArr3 = excArr;
            atomicLong = atomicLong2;
            i2 = i4;
            for (int i8 = 0; i8 < i2; i8++) {
                try {
                    threadArr[i8].join(1500L);
                } catch (Throwable unused2) {
                }
            }
            Exception exc = excArr3[0];
            if (exc != null) {
                throw exc;
            }
            if (file.length() < j) {
                throw new IOException("分片不完整");
            }
            report(70, j, j, 0);
            markDone(file, j);
            return file;
        } catch (Throwable th) {
            try {
                randomAccessFile.close();
                throw th;
            } catch (Throwable unused3) {
                throw th;
            }
        }
    }

    /* JADX WARN: Code duplicated, block: B:91:0x00ed A[SYNTHETIC] */
    /* JADX WARN: Code duplicated, block: B:94:0x0009 A[SYNTHETIC] */
    static void fetchRange(String str, File file, long j, long j2, AtomicLong atomicLong) throws Exception {
        byte[] bArr = new byte[131072];
        long j3 = j;
        int i = 0;
        while (j3 <= j2) {
            i++;
            if (i > 12) {
                throw new IOException("分片下载失败");
            }
            HttpURLConnection httpURLConnectionOpen = open(str);
            httpURLConnectionOpen.setRequestProperty("Range", "bytes=" + j3 + "-" + j2);
            int responseCode = httpURLConnectionOpen.getResponseCode();
            if (responseCode == 200 && j > 0) {
                try {
                    httpURLConnectionOpen.disconnect();
                } catch (Throwable unused) {
                }
                throw new IOException("服务器不支持分片");
            }
            if (responseCode != 206 && responseCode != 200) {
                try {
                    httpURLConnectionOpen.disconnect();
                } catch (Throwable unused2) {
                }
                Thread.sleep(((long) Math.min(i, 5)) * 400);
            } else {
                InputStream inputStream = httpURLConnectionOpen.getInputStream();
                RandomAccessFile randomAccessFile = new RandomAccessFile(file, "rw");
                try {
                    randomAccessFile.seek(j3);
                    long jCurrentTimeMillis = System.currentTimeMillis();
                    long j4 = j3;
                    while (true) {
                        if (j3 <= j2) {
                            try {
                                int i2 = inputStream.read(bArr);
                                if (i2 > 0) {
                                    long j5 = j3;
                                    try {
                                        int iMin = (int) Math.min(i2, (j2 - j3) + 1);
                                        try {
                                            randomAccessFile.write(bArr, 0, iMin);
                                            long j6 = iMin;
                                            long j7 = j5 + j6;
                                            try {
                                                atomicLong.addAndGet(j6);
                                                long jCurrentTimeMillis2 = System.currentTimeMillis();
                                                if (jCurrentTimeMillis2 - jCurrentTimeMillis >= 2500) {
                                                    if (j7 - j4 < 614400 && j7 <= j2) {
                                                        j3 = j7;
                                                        break;
                                                    } else {
                                                        jCurrentTimeMillis = jCurrentTimeMillis2;
                                                        j4 = j7;
                                                    }
                                                }
                                                j3 = j7;
                                            } catch (Throwable unused3) {
                                                j3 = j7;
                                                randomAccessFile.close();
                                            }
                                        } catch (Throwable unused4) {
                                            j3 = j5;
                                            randomAccessFile.close();
                                            inputStream.close();
                                            httpURLConnectionOpen.disconnect();
                                            if (j3 <= j2) {
                                                Thread.sleep(220L);
                                            }
                                        }
                                    } catch (Throwable unused5) {
                                    }
                                }
                            } catch (Throwable unused6) {
                                randomAccessFile.close();
                                inputStream.close();
                                httpURLConnectionOpen.disconnect();
                                if (j3 <= j2) {
                                    Thread.sleep(220L);
                                }
                            }
                        }
                        j3 = j3;
                        break;
                    }
                    try {
                        randomAccessFile.close();
                    } catch (Throwable unused7) {
                    }
                } catch (Throwable unused8) {
                }
                try {
                    inputStream.close();
                } catch (Throwable unused9) {
                }
                try {
                    httpURLConnectionOpen.disconnect();
                } catch (Throwable unused10) {
                }
                if (j3 <= j2) {
                    Thread.sleep(220L);
                }
            }
        }
    }

    static long sizeOf(File file) {
        long jSizeOf = 0;
        if (file != null && file.exists()) {
            if (file.isFile()) {
                return file.length();
            }
            File[] fileArrListFiles = file.listFiles();
            if (fileArrListFiles != null) {
                for (File file2 : fileArrListFiles) {
                    jSizeOf += sizeOf(file2);
                }
            }
        }
        return jSizeOf;
    }

    static boolean deleteTree(File file) {
        File[] fileArrListFiles;
        if (file == null || !file.exists()) {
            return false;
        }
        if (file.isDirectory() && (fileArrListFiles = file.listFiles()) != null) {
            for (File file2 : fileArrListFiles) {
                deleteTree(file2);
            }
        }
        return file.delete();
    }

    static long cleanBefore(File file, long j) {
        long j2 = 0;
        if (file != null && file.exists() && file.isDirectory()) {
            long jCurrentTimeMillis = System.currentTimeMillis() - j;
            File[] fileArrListFiles = file.listFiles();
            if (fileArrListFiles == null) {
                return 0L;
            }
            for (int i = 0; i < fileArrListFiles.length; i++) {
                if (fileArrListFiles[i].lastModified() < jCurrentTimeMillis) {
                    long jSizeOf = sizeOf(fileArrListFiles[i]);
                    if (deleteTree(fileArrListFiles[i])) {
                        j2 += jSizeOf;
                    }
                }
            }
        }
        return j2;
    }

    static long cleanOlder(File file, List<Item> list) {
        long j = 0;
        if (file != null && file.exists() && file.isDirectory()) {
            HashSet hashSet = new HashSet();
            long j2 = Long.MAX_VALUE;
            if (list != null) {
                for (int i = 0; i < list.size(); i++) {
                    Item item = list.get(i);
                    if (item != null && item.id != null) {
                        hashSet.add(item.id);
                        try {
                            long jLastModified = new File(file, item.id).lastModified();
                            if (jLastModified > 0 && jLastModified < j2) {
                                j2 = jLastModified;
                            }
                        } catch (Throwable unused) {
                        }
                    }
                }
            }
            File[] fileArrListFiles = file.listFiles();
            if (fileArrListFiles == null) {
                return 0L;
            }
            for (File file2 : fileArrListFiles) {
                if (!hashSet.contains(file2.getName())) {
                    long jLastModified2 = file2.lastModified();
                    boolean z = true;
                    if (j2 != Long.MAX_VALUE && jLastModified2 >= j2 - 2000) {
                        z = false;
                    }
                    if (z) {
                        long jSizeOf = sizeOf(file2);
                        if (deleteTree(file2)) {
                            j += jSizeOf;
                        }
                    }
                }
            }
        }
        return j;
    }

    static long cleanKeep(File file, int i) {
        File[] fileArrListFiles;
        long j = 0;
        if (file != null && file.exists() && file.isDirectory() && (fileArrListFiles = file.listFiles()) != null && fileArrListFiles.length > i) {
            Arrays.sort(fileArrListFiles, new Comparator<File>() { // from class: com.siyecao.app.TjKit.2
                @Override // java.util.Comparator
                public int compare(File file2, File file3) {
                    long jLastModified = file2.lastModified();
                    long jLastModified2 = file3.lastModified();
                    if (jLastModified == jLastModified2) {
                        return 0;
                    }
                    return jLastModified < jLastModified2 ? 1 : -1;
                }
            });
            for (int iMax = Math.max(0, i); iMax < fileArrListFiles.length; iMax++) {
                long jSizeOf = sizeOf(fileArrListFiles[iMax]);
                if (deleteTree(fileArrListFiles[iMax])) {
                    j += jSizeOf;
                }
            }
        }
        return j;
    }

    static long cleanTemp(File file) {
        long j = 0;
        if (file != null && file.exists()) {
            File[] fileArrListFiles = file.listFiles();
            if (fileArrListFiles == null) {
                return 0L;
            }
            for (File file2 : fileArrListFiles) {
                String name = file2.getName();
                if (name.startsWith("c2_") || name.startsWith("hid") || name.endsWith(".len")) {
                    long jSizeOf = sizeOf(file2);
                    if (deleteTree(file2)) {
                        j += jSizeOf;
                    }
                }
            }
        }
        return j;
    }

    static byte[] fetchTpl(String str, int i) throws Exception {
        String str2 = "png".equals(str) ? "png" : "gif";
        HttpURLConnection httpURLConnectionOpen = open(SITE + str2 + "/TJ" + i + "." + str2);
        try {
            int responseCode = httpURLConnectionOpen.getResponseCode();
            if (responseCode != 200) {
                throw new IOException("HTTP " + responseCode);
            }
            InputStream inputStream = httpURLConnectionOpen.getInputStream();
            ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream(262144);
            byte[] bArr = new byte[16384];
            do {
                int i2 = inputStream.read(bArr);
                if (i2 <= 0) {
                    break;
                }
                byteArrayOutputStream.write(bArr, 0, i2);
            } while (byteArrayOutputStream.size() <= 8388608);
            try {
                inputStream.close();
            } catch (Throwable unused) {
            }
            byte[] byteArray = byteArrayOutputStream.toByteArray();
            if (byteArray.length < 1024) {
                throw new IOException("表图太小");
            }
            try {
                httpURLConnectionOpen.disconnect();
            } catch (Throwable unused2) {
            }
            return byteArray;
        } catch (Throwable th) {
            try {
                httpURLConnectionOpen.disconnect();
            } catch (Throwable unused3) {
            }
            throw th;
        }
    }

    /* JADX WARN: Multi-variable type inference failed */
    static File dl(String str, File file) throws Exception {
        long expected = -1L;
        Exception lastErr = null;
        boolean useRef = false;
        for (int attempt = 0; attempt < 6; attempt++) {
            if (stopMe()) throw new Exception("已取消");
            long have = (!file.exists() || file.length() <= 0) ? 0L : file.length();
            if (have > 3221225472L) {
                delQuiet(file);
                have = 0L;
            }
            HttpURLConnection conn = null;
            InputStream in = null;
            FileOutputStream out = null;
            try {
                conn = useRef ? openRef(str) : open(str);
                if (have > 0) {
                    conn.setRequestProperty("Range", "bytes=" + have + "-");
                }
                int responseCode = conn.getResponseCode();
                if (responseCode == 403 && !useRef) {
                    useRef = true;
                    try { conn.disconnect(); } catch (Throwable ignore) {}
                    attempt--;
                    continue;
                }
                if (responseCode == 416) {
                    long tot = -1L;
                    try {
                        String cr = conn.getHeaderField("Content-Range");
                        if (cr != null && cr.indexOf('/') > 0) tot = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
                    } catch (Throwable ignore) {}
                    try { conn.disconnect(); } catch (Throwable ignore) {}
                    long cur = file.exists() ? file.length() : 0L;
                    if (tot > 0 && cur >= tot && isDone(file)) {
                        report(70, cur, tot, 0);
                        return file;
                    }
                    delQuiet(file);
                    continue;
                }
                if (responseCode >= 400) {
                    lastErr = new IOException("HTTP " + responseCode);
                    try { conn.disconnect(); } catch (Throwable ignore) {}
                    if (attempt < 5) {
                        try { Thread.sleep((attempt + 1) * 400L); } catch (Throwable ignore) {}
                        continue;
                    }
                    throw lastErr;
                }
                boolean append = (responseCode == 206 && have > 0);
                if (!append) {
                    have = 0L;
                    try { new File(file.getAbsolutePath() + ".len").delete(); } catch (Throwable ignore) {}
                }
                String contentRange = conn.getHeaderField("Content-Range");
                if (contentRange != null && contentRange.indexOf('/') > 0) {
                    try { expected = Long.parseLong(contentRange.substring(contentRange.lastIndexOf('/') + 1).trim()); } catch (Throwable ignore) {}
                }
                long contentLength = conn.getContentLength();
                if (contentLength > 0) {
                    expected = contentLength + have;
                }
                in = conn.getInputStream();
                out = new FileOutputStream(file, append);
                byte[] buf = new byte[65536];
                long done = have;
                long lastTs = 0L;
                while (true) {
                    if (stopMe()) throw new IOException("已取消");
                    int n = in.read(buf);
                    if (n < 0) break;
                    if (n == 0) continue;
                    out.write(buf, 0, n);
                    done += (long) n;
                    long now = System.currentTimeMillis();
                    if (now - lastTs >= 350L) {
                        lastTs = now;
                        if (expected > 0) {
                            report((int) Math.min(70L, (done * 70L) / expected), done, expected, 0);
                        } else {
                            report(-1, done, 0L, 0);
                        }
                    }
                }
                try { out.flush(); out.close(); } catch (Throwable ignore) {}
                out = null;
                try { in.close(); } catch (Throwable ignore) {}
                in = null;
                try { conn.disconnect(); } catch (Throwable ignore) {}
                long length = file.length();
                if (expected > 0 && length < expected) {
                    lastErr = new IOException("下载不完整（" + (length / 1048576) + "/" + (expected / 1048576) + "M），网络不稳定，请再试一次");
                    if (attempt < 5) {
                        try { Thread.sleep((attempt + 1) * 500L); } catch (Throwable ignore) {}
                        continue;
                    }
                    throw lastErr;
                }
                markDone(file, length);
                if (stopMe()) throw new Exception("已取消");
                report(70, length, expected > 0 ? expected : length, 0);
                return file;
            } catch (IOException e) {
                if (stopMe() || msg(e).contains("已取消")) {
                    if (out != null) try { out.flush(); out.close(); } catch (Throwable ignore) {}
                    if (in != null) try { in.close(); } catch (Throwable ignore) {}
                    if (conn != null) try { conn.disconnect(); } catch (Throwable ignore) {}
                    throw new Exception("已取消");
                }
                lastErr = e;
                if (out != null) try { out.flush(); out.close(); } catch (Throwable ignore) {}
                if (in != null) try { in.close(); } catch (Throwable ignore) {}
                if (conn != null) try { conn.disconnect(); } catch (Throwable ignore) {}
                long length = file.exists() ? file.length() : 0L;
                boolean resumable = length > 0 && (expected <= 0 || length < expected);
                if (attempt >= 5 || !resumable) {
                    if (attempt >= 5) {
                        throw new Exception("下载不完整（" + (length / 1048576) + "/" + Math.max(1L, expected) / 1048576 + "M），网络不稳定，请再试一次");
                    }
                    throw e;
                }
                try { Thread.sleep((attempt + 1) * 500L); } catch (Throwable ignore) {}
            }
        }
        throw new Exception(lastErr == null ? "下载失败" : msg(lastErr));
    }

    static List<Item> unpackFile(File file, String str, File file2) throws Exception {
        if (stopMe()) throw new Exception("已取消");
        File file3;
        if (file2 != null && !file2.exists()) {
            file2.mkdirs();
        }
        File file4 = new File(file2, "hid3_" + file.length() + ".bin");
        if (!file4.exists() || file4.length() < 1024) {
            RandomAccessFile randomAccessFile = new RandomAccessFile(file, "r");
            byte[] bArr = new byte[8];
            try {
                int i = randomAccessFile.read(bArr);
                randomAccessFile.seek(0L);
                report(76);
                if (i >= 6 && bArr[0] == 71 && bArr[1] == 73 && bArr[2] == 70) {
                    try {
                        gifToFile(randomAccessFile, file4);
                    } catch (Exception e) {
                        List<Item> listDynamicExtract = dynamicExtract(file, file2);
                        if (listDynamicExtract == null || listDynamicExtract.size() <= 0) {
                            throw e;
                        }
                        try {
                            randomAccessFile.close();
                        } catch (Throwable unused) {
                        }
                        return listDynamicExtract;
                    }
                } else {
                    if (i < 8 || (bArr[0] & 255) != 137 || bArr[1] != 80) {
                        List<Item> listDynamicExtract2 = dynamicExtract(file, file2);
                        if (listDynamicExtract2 == null || listDynamicExtract2.size() <= 0) {
                            throw new Exception("只支持 PNG / GIF 图夹");
                        }
                        try {
                            randomAccessFile.close();
                        } catch (Throwable unused2) {
                        }
                        return listDynamicExtract2;
                    }
                    try {
                        pngToFile(randomAccessFile, file4);
                    } catch (Exception e2) {
                        List<Item> listDynamicExtract3 = dynamicExtract(file, file2);
                        if (listDynamicExtract3 == null || listDynamicExtract3.size() <= 0) {
                            throw e2;
                        }
                        try {
                            randomAccessFile.close();
                        } catch (Throwable unused3) {
                        }
                        return listDynamicExtract3;
                    }
                }
                if (stopMe()) throw new Exception("已取消");
                try {
                    randomAccessFile.close();
                } catch (Throwable unused4) {
                }
            } catch (Throwable th) {
                try {
                    randomAccessFile.close();
                } catch (Throwable unused5) {
                }
                throw th;
            }
        }
        if (str == null || str.trim().length() <= 0) {
            file3 = file4;
        } else {
            report(80);
            file3 = new File(file2, "hid2.bin");
            gcmDecryptFile(file4, file3, str);
        }
        if (stopMe()) throw new Exception("已取消");
        report(93);
        List<Item> tableFile = parseTableFile(file3, file2);
        report(98);
        if (file3 != file4) {
            try {
                file3.delete();
            } catch (Throwable unused6) {
            }
        }
        return tableFile;
    }

    static long[] dynFind(RandomAccessFile randomAccessFile, long j) throws IOException {
        byte[] bArr;
        boolean z;
        byte[] bArr2 = new byte[1048640];
        long jMax = 0;
        while (jMax < j) {
            int iMin = (int) Math.min(1048576, j - jMax);
            randomAccessFile.seek(jMax);
            int i = 0;
            while (i < iMin) {
                int i2 = randomAccessFile.read(bArr2, i, iMin - i);
                if (i2 <= 0) {
                    break;
                }
                i += i2;
            }
            if (i <= 0) {
                return null;
            }
            int i3 = 0;
            while (true) {
                bArr = DYN_MAGIC;
                if (bArr.length + i3 > i) {
                    break;
                }
                int i4 = 0;
                while (true) {
                    byte[] bArr3 = DYN_MAGIC;
                    if (i4 >= bArr3.length) {
                        z = true;
                        break;
                    }
                    if (bArr2[i3 + i4] != bArr3[i4]) {
                        z = false;
                        break;
                    }
                    i4++;
                }
                if (z) {
                    return new long[]{jMax + ((long) i3), 0};
                }
                i3++;
            }
            if (i < iMin) {
                return null;
            }
            jMax += (long) Math.max(1, i - bArr.length);
        }
        return null;
    }

    static List<Item> dynamicExtract(File file, File file2) throws Exception {
        ArrayList arrayList;
        RandomAccessFile randomAccessFile;
        String strDynToken;
        String str;
        File file3 = file2;
        String str2 = "UTF-8";
        ArrayList arrayList2 = new ArrayList();
        ArrayList arrayList3 = null;
        if (file3 != null) {
            try {
                if (!file2.exists()) {
                    file2.mkdirs();
                }
            } catch (Throwable unused) {
                arrayList = null;
                randomAccessFile = null;
            }
        }
        randomAccessFile = new RandomAccessFile(file, "r");
        try {
            long length = randomAccessFile.length();
            long[] jArrDynFind = dynFind(randomAccessFile, length);
            if (jArrDynFind == null) {
                try {
                    randomAccessFile.close();
                } catch (Throwable unused2) {
                }
                return null;
            }
            long length2 = jArrDynFind[0] + ((long) DYN_MAGIC.length);
            randomAccessFile.seek(length2);
            StringBuilder sb = new StringBuilder();
            while (length2 < length && sb.length() < 64) {
                int i = randomAccessFile.read();
                length2++;
                if (i < 0) {
                    try {
                        randomAccessFile.close();
                    } catch (Throwable unused3) {
                    }
                    return null;
                }
                if (i == 124) {
                    int i2 = randomAccessFile.read();
                    int i3 = randomAccessFile.read();
                    length2 += 2;
                    if (i2 == 124 && i3 == 124) {
                        break;
                    }
                    sb.append((char) i);
                    sb.append((char) i2);
                    sb.append((char) i3);
                } else {
                    sb.append((char) i);
                }
            }
            String string = sb.toString();
            if (string.length() == 0) {
                try {
                    randomAccessFile.close();
                } catch (Throwable unused4) {
                }
                return null;
            }
            byte[] bytes = (string + "|||").getBytes("UTF-8");
            report(78);
            String strTrim = null;
            int i4 = 0;
            while (length2 < length) {
                i4++;
                if (i4 >= 100000 || (strDynToken = dynToken(randomAccessFile, bytes, 4096)) == null) {
                    break;
                }
                long filePointer = randomAccessFile.getFilePointer();
                try {
                    if ("filename".equals(strDynToken)) {
                        String strDynToken2 = dynToken(randomAccessFile, bytes, 4096);
                        if (strDynToken2 == null) {
                            break;
                        }
                        long filePointer2 = randomAccessFile.getFilePointer();
                        if (strDynToken2.length() > 0) {
                            String str3 = new String(b64d(strDynToken2), str2);
                            if (str3.trim().length() > 0) {
                                strTrim = str3.trim();
                            }
                        }
                        length2 = filePointer2;
                        arrayList3 = null;
                    } else if ("file".equals(strDynToken)) {
                        if (strTrim == null || strTrim.length() == 0) {
                            str = "file_" + arrayList2.size();
                        } else {
                            str = strTrim;
                        }
                        String strReplace = str.replace('/', '_').replace('\\', '_');
                        File file4 = new File(file3, strReplace);
                        /* 必须在 dynSkipTo 前记录起始位置：调用后文件指针已移到数据末尾，再相减恒为 0，导致解出的文件被当成空文件删除 */
                        long startFp = randomAccessFile.getFilePointer();
                        long jMax = Math.max(0L, dynSkipTo(randomAccessFile, bytes, file4) - startFp);
                        if (jMax > 0) {
                            Item item = new Item();
                            item.name = strReplace;
                            item.size = jMax;
                            item.id = strReplace;
                            arrayList2.add(item);
                            strTrim = null;
                        } else {
                            try {
                                file4.delete();
                            } catch (Throwable unused5) {
                            }
                        }
                        long filePointer3 = randomAccessFile.getFilePointer();
                        report(((int) Math.min(18L, (filePointer3 * 18) / Math.max(1L, length))) + 80);
                        file3 = file2;
                        str2 = str2;
                        length2 = filePointer3;
                        arrayList3 = null;
                    } else {
                        length2 = filePointer;
                        str2 = str2;
                        arrayList3 = null;
                        file3 = file2;
                    }
                } catch (Throwable unused6) {
                    arrayList = null;
                }
            }
            if (!arrayList2.isEmpty()) {
                try {
                    randomAccessFile.close();
                } catch (Throwable unused7) {
                }
                return arrayList2;
            }
            try {
                randomAccessFile.close();
                return null;
            } catch (Throwable unused8) {
                return null;
            }
        } catch (Throwable unused9) {
            arrayList = arrayList3;
        }
        try {
            if (arrayList2.size() <= 0) {
                arrayList2 = arrayList;
            }
            return arrayList2;
        } finally {
            if (randomAccessFile != null) {
                try {
                    randomAccessFile.close();
                } catch (Throwable unused10) {
                }
            }
        }
    }

    static String dynToken(RandomAccessFile randomAccessFile, byte[] bArr, int i) throws IOException {
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        int i2 = 0;
        do {
            int i3 = randomAccessFile.read();
            if (i3 < 0) {
                return null;
            }
            byteArrayOutputStream.write(i3);
            byte b = (byte) i3;
            if (b == bArr[i2]) {
                i2++;
                if (i2 == bArr.length) {
                    byte[] byteArray = byteArrayOutputStream.toByteArray();
                    return new String(byteArray, 0, byteArray.length - bArr.length, "UTF-8");
                }
            } else {
                i2 = b == bArr[0] ? 1 : 0;
            }
        } while (byteArrayOutputStream.size() <= i);
        return null;
    }

    static long dynSkipTo(RandomAccessFile randomAccessFile, byte[] bArr, File file) throws IOException {
        boolean z;
        FileOutputStream fileOutputStream = new FileOutputStream(file);
        long filePointer = randomAccessFile.getFilePointer();
        int length = bArr.length;
        int i = length - 1;
        int i2 = 1048576 + length;
        byte[] bArr2 = new byte[i2];
        long j = 0;
        int i3 = 0;
        int i4 = 0;
        while (true) {
            int i5 = i4 - length;
            int i6 = i3;
            while (true) {
                if (i6 > i5) {
                    i6 = -1;
                    break;
                }
                try {
                    int i7 = i5;
                    if (bArr2[i6] == bArr[i3]) {
                        int i8 = 1;
                        while (true) {
                            if (i8 >= length) {
                                z = true;
                                break;
                            }
                            if (bArr2[i6 + i8] != bArr[i8]) {
                                z = false;
                                break;
                            }
                            i8++;
                        }
                        if (z) {
                            break;
                        }
                    }
                    i6++;
                    i5 = i7;
                    i3 = 0;
                } catch (Throwable th) {
                    try {
                        fileOutputStream.flush();
                        fileOutputStream.close();
                    } catch (Throwable unused) {
                    }
                    throw th;
                }
            }
            if (i6 >= 0) {
                if (i6 > 0) {
                    fileOutputStream.write(bArr2, 0, i6);
                    j += (long) i6;
                }
                randomAccessFile.seek(randomAccessFile.getFilePointer() - ((long) (i4 - (i6 + length))));
                break;
            }
            int i9 = i4 - i;
            if (i9 > 0) {
                fileOutputStream.write(bArr2, 0, i9);
                j += (long) i9;
                System.arraycopy(bArr2, i9, bArr2, 0, i);
                i4 = i;
            }
            int i10 = randomAccessFile.read(bArr2, i4, i2 - i4);
            if (i10 <= 0) {
                if (i4 <= 0) {
                    break;
                }
                fileOutputStream.write(bArr2, 0, i4);
                j += (long) i4;
                break;
            }
            i4 += i10;
            i3 = 0;
        }
        try {
            fileOutputStream.flush();
            fileOutputStream.close();
        } catch (Throwable unused2) {
        }
        return filePointer + j;
    }

    static boolean markerAt(byte[] bArr, int i, int i2) {
        if (i >= 0) {
            int i3 = i + 3;
            if (V6.length + i3 <= i2 && (bArr[i] & 255) == 33 && (bArr[i + 1] & 255) == 255 && (bArr[i + 2] & 255) == 11) {
                int i4 = 0;
                while (true) {
                    byte[] bArr2 = V6;
                    if (i4 >= bArr2.length) {
                        return true;
                    }
                    if (bArr[i3 + i4] != bArr2[i4]) {
                        return false;
                    }
                    i4++;
                }
            }
        }
        return false;
    }

    static long findMarkerForward(RandomAccessFile randomAccessFile, long j) throws IOException {
        byte[] bArr = new byte[1048608];
        long j2 = 0;
        while (j2 < j) {
            int iMin = (int) Math.min(1048576, j - j2);
            randomAccessFile.seek(j2);
            int i = 0;
            while (i < iMin) {
                int i2 = randomAccessFile.read(bArr, i, iMin - i);
                if (i2 <= 0) {
                    break;
                }
                i += i2;
            }
            if (i <= 0) {
                return -1L;
            }
            for (int i3 = 0; i3 + 3 + V6.length <= i; i3++) {
                if (markerAt(bArr, i3, i)) {
                    return j2 + ((long) i3);
                }
            }
            if (i < iMin) {
                return -1L;
            }
            long j3 = i - 20;
            if (j3 < 1) {
                j3 = 1;
            }
            j2 += j3;
        }
        return -1L;
    }

    static long findMarkerBackward(RandomAccessFile randomAccessFile, long j) throws IOException {
        byte[] bArr = new byte[1048608];
        while (true) {
            long jMax = Math.max(0L, j - ((long) 1048576));
            int i = (int) (j - jMax);
            randomAccessFile.seek(jMax);
            int i2 = 0;
            while (i2 < i) {
                int i3 = randomAccessFile.read(bArr, i2, i - i2);
                if (i3 <= 0) {
                    break;
                }
                i2 += i3;
            }
            for (int length = (i2 - 3) - V6.length; length >= 0; length--) {
                if (markerAt(bArr, length, i2)) {
                    return jMax + ((long) length);
                }
            }
            if (jMax == 0) {
                return -1L;
            }
            j = 20 + jMax;
        }
    }

    static void gifToFile(RandomAccessFile randomAccessFile, File file) throws Exception {
        long length = randomAccessFile.length();
        long jFindMarkerForward = findMarkerForward(randomAccessFile, Math.min(length, 8388608L));
        long j = 0;
        if (jFindMarkerForward < 0) {
            jFindMarkerForward = findMarkerBackward(randomAccessFile, length);
        }
        String str = "没有找到图夹数据，可能是官网新版格式";
        if (jFindMarkerForward < 0) {
            throw new Exception("没有找到图夹数据，可能是官网新版格式");
        }
        long j2 = jFindMarkerForward + 3;
        byte[] bArr = V6;
        randomAccessFile.seek(((long) bArr.length) + j2);
        FileOutputStream fileOutputStream = new FileOutputStream(file);
        long jMax = Math.max(1L, length - (j2 + ((long) bArr.length)));
        int i = 1;
        byte[] bArr2 = new byte[1];
        byte[] bArr3 = new byte[65536];
        long j3 = 0;
        long j4 = 0;
        while (randomAccessFile.read(bArr2) == i) {
            try {
                int i2 = 0;
                int i3 = bArr2[0] & 255;
                if (i3 == 0) {
                    break;
                }
                while (i3 > 0) {
                    int i4 = randomAccessFile.read(bArr3, i2, Math.min(i3, 65536));
                    if (i4 <= 0) {
                        break;
                    }
                    fileOutputStream.write(bArr3, i2, i4);
                    String str2 = str;
                    j3 += (long) i4;
                    i3 -= i4;
                    if (j3 - j4 > 4194304) {
                        report(((int) Math.min(4L, (j3 * 4) / jMax)) + 76, j3, jMax);
                        j4 = j3;
                    }
                    str = str2;
                    i2 = 0;
                }
                str = str;
                i = 1;
                j = 0;
            } catch (Throwable th) {
                try {
                    fileOutputStream.flush();
                    fileOutputStream.close();
                } catch (Throwable unused) {
                }
                throw th;
            }
        }
        try {
            fileOutputStream.flush();
            fileOutputStream.close();
        } catch (Throwable unused2) {
        }
        if (j3 == j) {
            throw new Exception(str);
        }
        trimLengthPrefix(file);
    }

    static void trimLengthPrefix(File file) throws Exception {
        int i;
        RandomAccessFile randomAccessFile = new RandomAccessFile(file, "r");
        try {
            long length = randomAccessFile.length();
            if (length < 5) {
                try {
                    return;
                } catch (Throwable unused) {
                    return;
                }
            }
            byte[] bArr = new byte[4];
            randomAccessFile.readFully(bArr);
            long j = length - 4;
            if ((((((long) bArr[0]) & 255) << 24) | ((((long) bArr[1]) & 255) << 16) | ((((long) bArr[2]) & 255) << 8) | (255 & ((long) bArr[3]))) != j) {
                try {
                    return;
                } catch (Throwable unused2) {
                    return;
                }
            }
            randomAccessFile.seek(4L);
            File file2 = new File(file.getParentFile(), file.getName() + ".t");
            FileOutputStream fileOutputStream = new FileOutputStream(file2);
            byte[] bArr2 = new byte[65536];
            while (j > 0 && (i = randomAccessFile.read(bArr2, 0, (int) Math.min(j, 65536))) > 0) {
                fileOutputStream.write(bArr2, 0, i);
                j -= (long) i;
            }
            fileOutputStream.flush();
            fileOutputStream.close();
            randomAccessFile.close();
            if (!file2.renameTo(file)) {
                file.delete();
                file2.renameTo(file);
            }
        } finally {
            try {
                randomAccessFile.close();
            } catch (Throwable unused3) {
            }
        }
    }

    static void pngToFile(RandomAccessFile randomAccessFile, File file) throws Exception {
        int i;
        int iInflate;
        int iMin;
        randomAccessFile.seek(8L);
        Inflater inflater = new Inflater();
        FileOutputStream fileOutputStream = new FileOutputStream(file);
        byte[] bArr = new byte[65536];
        byte[] bArr2 = new byte[65536];
        long j = 0;
        long j2 = 0;
        while (true) {
            try {
                long filePointer = randomAccessFile.getFilePointer();
                if (randomAccessFile.length() - filePointer >= 12) {
                    int i2 = readInt(randomAccessFile);
                    byte[] bArr3 = new byte[4];
                    randomAccessFile.readFully(bArr3);
                    String str = new String(bArr3, "US-ASCII");
                    if (i2 < 0 || i2 > 134217728) {
                        break;
                    }
                    int i3 = 0;
                    if ("IHDR".equals(str)) {
                        byte[] bArr4 = new byte[i2];
                        randomAccessFile.readFully(bArr4);
                        int i4 = 2;
                        int i5 = ((bArr4[0] & 255) << 24) | ((bArr4[1] & 255) << 16) | ((bArr4[2] & 255) << 8) | (bArr4[3] & 255);
                        int i6 = ((bArr4[4] & 255) << 24) | ((bArr4[5] & 255) << 16) | ((bArr4[6] & 255) << 8) | (bArr4[7] & 255);
                        int i7 = bArr4[9] & 255;
                        if (i7 == 0) {
                            i4 = 1;
                            i = 4;
                        } else if (i7 == 2) {
                            i4 = 3;
                            i = 4;
                        } else if (i7 == 3) {
                            i4 = 1;
                            i = 4;
                        } else {
                            i = 4;
                            if (i7 != 4) {
                                i4 = 4;
                            }
                        }
                        j = ((long) i6) * ((((long) i5) * ((long) i4)) + 1);
                        randomAccessFile.skipBytes(i);
                    } else if ("IDAT".equals(str)) {
                        long j3 = i2;
                        while (j3 > 0) {
                            int iMin2 = (int) Math.min(j3, 65536);
                            randomAccessFile.readFully(bArr, i3, iMin2);
                            j3 -= (long) iMin2;
                            inflater.setInput(bArr, i3, iMin2);
                            while (!inflater.needsInput() && (iInflate = inflater.inflate(bArr2)) > 0) {
                                long j4 = iInflate;
                                j2 += j4;
                                if (j > 0) {
                                    iMin = (int) Math.min(j, j4);
                                    j -= (long) iMin;
                                } else {
                                    iMin = 0;
                                }
                                if (iMin < iInflate) {
                                    fileOutputStream.write(bArr2, iMin, iInflate - iMin);
                                }
                            }
                            i3 = 0;
                        }
                        randomAccessFile.skipBytes(4);
                    } else if ("IEND".equals(str)) {
                        break;
                    } else {
                        randomAccessFile.seek(filePointer + 12 + ((long) i2));
                    }
                } else {
                    break;
                }
            } catch (Throwable th) {
                try {
                    inflater.end();
                } catch (Throwable unused) {
                }
                try {
                    fileOutputStream.flush();
                    fileOutputStream.close();
                    throw th;
                } catch (Throwable unused2) {
                    throw th;
                }
            }
        }
        try {
            inflater.end();
        } catch (Throwable unused3) {
        }
        try {
            fileOutputStream.flush();
            fileOutputStream.close();
        } catch (Throwable unused4) {
        }
        if (j2 == 0 || j > 0) {
            throw new Exception("非原图或非图夹");
        }
        if (file.length() == 0) {
            throw new Exception("非原图或非图夹");
        }
    }

    static String hexHead(byte[] bArr, int i) {
        StringBuilder sb = new StringBuilder();
        for (int i2 = 0; i2 < i && i2 < bArr.length; i2++) {
            String hexString = Integer.toHexString(bArr[i2] & 255);
            if (hexString.length() < 2) {
                sb.append('0');
            }
            sb.append(hexString);
        }
        return sb.toString();
    }

    static String sha256Head(File file, int i) {
        try {
            MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
            FileInputStream fileInputStream = new FileInputStream(file);
            byte[] bArr = new byte[1048576];
            while (true) {
                int i2 = fileInputStream.read(bArr);
                if (i2 > 0) {
                    messageDigest.update(bArr, 0, i2);
                } else {
                    try {
                        break;
                    } catch (Throwable unused) {
                    }
                }
            }
            fileInputStream.close();
            String strHexHead = hexHead(messageDigest.digest(), 32);
            return strHexHead.length() > i ? strHexHead.substring(0, i) : strHexHead;
        } catch (Throwable unused2) {
            return "";
        }
    }

    static long be64(byte[] bArr, int i) {
        long j = 0;
        for (int i2 = 0; i2 < 8; i2++) {
            j = (j << 8) | (((long) bArr[i + i2]) & 255);
        }
        return j;
    }

    static void gcmMulX(long[] jArr) {
        long j = jArr[1];
        boolean z = (1 & j) != 0;
        long j2 = jArr[0];
        jArr[1] = (j >>> 1) | (j2 << 63);
        long j3 = j2 >>> 1;
        jArr[0] = j3;
        if (z) {
            jArr[0] = j3 ^ (-2233785415175766016L);
        }
    }

    static long[][] gcmTable(long j, long j2) {
        long j3;
        long[][] jArr = (long[][]) Array.newInstance((Class<?>) Long.TYPE, 32, 32);
        long[] jArr2 = {j, j2};
        long[] jArr3 = {j, j2};
        gcmMulX(jArr3);
        long[] jArr4 = {jArr3[0], jArr3[1]};
        gcmMulX(jArr4);
        long[] jArr5 = {jArr4[0], jArr4[1]};
        gcmMulX(jArr5);
        long[] jArr6 = {jArr5[0], jArr5[1]};
        gcmMulX(jArr6);
        for (int i = 0; i < 32; i++) {
            for (int i2 = 0; i2 < 16; i2++) {
                long j4 = 0;
                if ((i2 & 8) != 0) {
                    j4 = jArr2[0] ^ 0;
                    j3 = jArr2[1] ^ 0;
                } else {
                    j3 = 0;
                }
                if ((i2 & 4) != 0) {
                    j4 ^= jArr3[0];
                    j3 ^= jArr3[1];
                }
                if ((i2 & 2) != 0) {
                    j4 ^= jArr4[0];
                    j3 ^= jArr4[1];
                }
                if ((i2 & 1) != 0) {
                    j4 ^= jArr5[0];
                    j3 ^= jArr5[1];
                }
                long[] jArr7 = jArr[i];
                int i3 = i2 * 2;
                jArr7[i3] = j4;
                jArr7[i3 + 1] = j3;
            }
            long j5 = jArr6[0];
            jArr2[0] = j5;
            long j6 = jArr6[1];
            jArr2[1] = j6;
            jArr3[0] = j5;
            jArr3[1] = j6;
            gcmMulX(jArr3);
            jArr4[0] = jArr3[0];
            jArr4[1] = jArr3[1];
            gcmMulX(jArr4);
            jArr5[0] = jArr4[0];
            jArr5[1] = jArr4[1];
            gcmMulX(jArr5);
            jArr6[0] = jArr5[0];
            jArr6[1] = jArr5[1];
            gcmMulX(jArr6);
        }
        return jArr;
    }

    static void ghashBlock(byte[] bArr, int i, long[][] jArr, long[] jArr2) {
        long jBe64 = jArr2[0] ^ be64(bArr, i);
        long jBe65 = jArr2[1] ^ be64(bArr, i + 8);
        long j = 0;
        int i2 = 0;
        long j2 = 0;
        while (i2 < 32) {
            long j3 = i2 < 16 ? jBe64 >>> (60 - (i2 * 4)) : jBe65 >>> (60 - ((i2 - 16) * 4));
            long[] jArr3 = jArr[i2];
            int i3 = ((int) (15 & j3)) * 2;
            j ^= jArr3[i3];
            j2 ^= jArr3[i3 + 1];
            i2++;
        }
        jArr2[0] = j;
        jArr2[1] = j2;
    }

    static void ghashRun(byte[] bArr, int i, long[][] jArr, long[] jArr2) {
        int i2 = 0;
        while (true) {
            int i3 = i2 + 16;
            if (i3 > i) {
                break;
            }
            ghashBlock(bArr, i2, jArr, jArr2);
            i2 = i3;
        }
        if (i2 < i) {
            byte[] bArr2 = new byte[16];
            System.arraycopy(bArr, i2, bArr2, 0, i - i2);
            ghashBlock(bArr2, 0, jArr, jArr2);
        }
    }

    /* JADX WARN: Code duplicated, block: B:100:0x016b A[EXC_TOP_SPLITTER, SYNTHETIC] */
    /* JADX WARN: Code duplicated, block: B:54:0x0173 A[Catch: all -> 0x0188, TRY_ENTER, TRY_LEAVE, TryCatch #6 {all -> 0x0188, blocks: (B:16:0x00a7, B:38:0x0123, B:40:0x012d, B:41:0x013c, B:43:0x0153, B:54:0x0173), top: B:92:0x00a7 }] */
    /* JADX WARN: Code duplicated, block: B:57:0x017d  */
    /* JADX WARN: Code duplicated, block: B:58:0x017f  */
    static boolean gcmDecryptSoft(File file, File file2, String str) {
        FileOutputStream fileOutputStream;
        RandomAccessFile randomAccessFile;
        boolean z;
        boolean z2 = false;
        boolean z3;
        try {
            long length = file.length();
            if (length < 28) {
                return false;
            }
            randomAccessFile = new RandomAccessFile(file, "r");
            try {
                byte[] bArr = new byte[12];
                randomAccessFile.readFully(bArr);
                byte[] bArr2 = new byte[16];
                randomAccessFile.seek(length - 16);
                randomAccessFile.readFully(bArr2);
                long j = (length - 12) - 16;
                if (j <= 0) {
                    try {
                        randomAccessFile.close();
                    } catch (Throwable unused) {
                    }
                    return false;
                }
                byte[] bArrPbkdf2 = pbkdf2(str.getBytes("UTF-8"), "xcn2025".getBytes("UTF-8"), 100000, 32);
                Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
                cipher.init(1, new SecretKeySpec(bArrPbkdf2, "AES"));
                byte[] bArrDoFinal = cipher.doFinal(new byte[16]);
                byte[] bArr3 = new byte[16];
                System.arraycopy(bArr, 0, bArr3, 0, 12);
                bArr3[15] = 1;
                byte[] bArrDoFinal2 = cipher.doFinal(bArr3);
                byte[] bArr4 = new byte[16];
                System.arraycopy(bArr, 0, bArr4, 0, 12);
                bArr4[15] = 2;
                Cipher cipher2 = Cipher.getInstance("AES/CTR/NoPadding");
                cipher2.init(2, new SecretKeySpec(bArrPbkdf2, "AES"), new IvParameterSpec(bArr4));
                long[][] jArrGcmTable = gcmTable(be64(bArrDoFinal, 0), be64(bArrDoFinal, 8));
                long[] jArr = {0, 0};
                try {
                    FileOutputStream fileOutputStream2 = new FileOutputStream(file2);
                    int i = 65536;
                    try {
                        byte[] bArr5 = new byte[65536];
                        randomAccessFile.seek(12L);
                        long j2 = j;
                        long j3 = 0;
                        long j4 = 0;
                        while (j2 > j3) {
                            byte[] bArr6 = bArrDoFinal2;
                            int iMin = (int) Math.min(i, j2);
                            randomAccessFile.readFully(bArr5, 0, iMin);
                            ghashRun(bArr5, iMin, jArrGcmTable, jArr);
                            byte[] bArrUpdate = cipher2.update(bArr5, 0, iMin);
                            if (bArrUpdate != null && bArrUpdate.length > 0) {
                                fileOutputStream2.write(bArrUpdate);
                            }
                            long j5 = iMin;
                            j2 -= j5;
                            long j6 = j4 + j5;
                            long jCurrentTimeMillis = System.currentTimeMillis();
                            if (jCurrentTimeMillis - lastSoftMs > 400) {
                                lastSoftMs = jCurrentTimeMillis;
                                report(((int) Math.min(12L, (j6 * 12) / j)) + 80, j6, j);
                            }
                            bArr5 = bArr5;
                            i = 65536;
                            j3 = 0;
                            j4 = j6;
                            bArrDoFinal2 = bArr6;
                        }
                        byte[] bArr7 = bArrDoFinal2;
                        byte[] bArrDoFinal3 = cipher2.doFinal();
                        if (bArrDoFinal3 != null && bArrDoFinal3.length > 0) {
                            fileOutputStream2.write(bArrDoFinal3);
                        }
                        fileOutputStream2.flush();
                        fileOutputStream2.close();
                        byte[] bArr8 = new byte[16];
                        long j7 = j * 8;
                        int i2 = 0;
                        for (int i3 = 8; i2 < i3; i3 = 8) {
                            bArr8[15 - i2] = (byte) (j7 >>> (i2 * 8));
                            i2++;
                        }
                        ghashBlock(bArr8, 0, jArrGcmTable, jArr);
                        if ((jArr[0] ^ be64(bArr7, 0)) == be64(bArr2, 0)) {
                            z = true;
                            z2 = (jArr[1] ^ be64(bArr7, 8)) == be64(bArr2, 8);
                            if (!z2) {
                                try {
                                    file2.delete();
                                } catch (Throwable unused2) {
                                }
                                try {
                                    randomAccessFile.close();
                                    return false;
                                } catch (Throwable unused3) {
                                    return false;
                                }
                            }
                            if (file2.length() > 0) {
                                z3 = z;
                            } else {
                                z3 = false;
                            }
                            try {
                                randomAccessFile.close();
                            } catch (Throwable unused4) {
                            }
                            return z3;
                        }
                        z = true;
                        if (!z2) {
                            file2.delete();
                            randomAccessFile.close();
                            return false;
                        }
                        if (file2.length() > 0) {
                            z3 = z;
                        } else {
                            z3 = false;
                        }
                        randomAccessFile.close();
                        return z3;
                    } catch (Throwable unused5) {
                        fileOutputStream = fileOutputStream2;
                    }
                } catch (Throwable unused6) {
                    fileOutputStream = null;
                }
            } catch (Throwable unused7) {
            }
            fileOutputStream = null;
        } catch (Throwable unused8) {
            fileOutputStream = null;
            randomAccessFile = null;
        }
        if (fileOutputStream != null) {
            try {
                fileOutputStream.close();
            } catch (Throwable unused9) {
            }
        }
        try {
            file2.delete();
        } catch (Throwable unused10) {
        }
        if (randomAccessFile == null) {
            return false;
        }
        try {
            randomAccessFile.close();
            return false;
        } catch (Throwable unused11) {
            return false;
        }
    }

    /* JADX WARN: Code duplicated, block: B:50:0x00e0 A[RETURN] */
    /* JADX WARN: Code duplicated, block: B:51:0x00e1  */
    /* JADX WARN: Code duplicated, block: B:53:0x00e5  */
    /* JADX WARN: Code duplicated, block: B:54:0x00e7  */
    /* JADX WARN: Instruction removed from duplicated block: B:51:0x00e1, please report this as an issue */
    static void gcmDecryptFile(File file, File file2, String str) throws Exception {
        boolean z;
        Throwable th0 = null;
        boolean z2;
        String simpleName;
        long j;
        FileInputStream fileInputStream = new FileInputStream(file);
        byte[] bArr = new byte[12];
        try {
            try {
                if (fileInputStream.read(bArr) != 12) {
                    throw new Exception("非图夹");
                }
                byte[] bArrPbkdf2 = pbkdf2(str.getBytes("UTF-8"), "xcn2025".getBytes("UTF-8"), 100000, 32);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(2, new SecretKeySpec(bArrPbkdf2, "AES"), new GCMParameterSpec(128, bArr));
                FileOutputStream fileOutputStream = new FileOutputStream(file2);
                byte[] bArr2 = new byte[131072];
                long jMax = Math.max(1L, file.length() - 12);
                long j2 = 0;
                long j3 = 0;
                try {
                    while (true) {
                        try {
                            int i = fileInputStream.read(bArr2);
                            if (i <= 0) {
                                break;
                            }
                            byte[] bArrUpdate = cipher.update(bArr2, 0, i);
                            if (bArrUpdate != null && bArrUpdate.length > 0) {
                                fileOutputStream.write(bArrUpdate, 0, bArrUpdate.length);
                            }
                            long j4 = ((long) i) + j2;
                            long jCurrentTimeMillis = System.currentTimeMillis();
                            if (jCurrentTimeMillis - j3 > 400) {
                                j = 12;
                                try {
                                    report(((int) Math.min(12L, (j4 * 12) / jMax)) + 80, j4, jMax);
                                    j3 = jCurrentTimeMillis;
                                } catch (Throwable th) {
                                    // self-assign removed
                                    z = false;
                                }
                            } else {
                                j = 12;
                            }
                            bArr2 = bArr2;
                            j2 = j4;
                            // self-assign removed
                            z = false;
                        } catch (Throwable th2) {
                            th0 = th2;
                            z = false;
                        }
                        try {
                            fileOutputStream.close();
                        } catch (Throwable unused) {
                        }
                        try {
                            fileInputStream.close();
                        } catch (Throwable unused2) {
                        }
                        z2 = z;
                        if (z2 || file2.length() == 0) {
                            file2.delete();
                            if (gcmDecryptSoft(file, file2, str)) {
                                return;
                            }
                            if (th0 == null) {
                                simpleName = "";
                            } else {
                                simpleName = th0.getClass().getSimpleName();
                            }
                            if (simpleName.indexOf("AEADBadTag") < 0 || simpleName.indexOf("BadPadding") >= 0 || simpleName.length() == 0) {
                                throw new Exception("密码错误 iv=" + hexHead(bArr, 4) + " key=" + hexHead(bArrPbkdf2, 4) + " len=" + (file.length() / 1048576) + "M sha=" + sha256Head(file, 16));
                            }
                            StringBuilder sb = new StringBuilder("解密异常:");
                            sb.append(simpleName);
                            sb.append(" ");
                            sb.append(th0 != null ? String.valueOf(th0.getMessage()) : "");
                            throw new Exception(sb.toString());
                        }
                        return;
                    }
                    file2.delete();
                } catch (Throwable unused3) {
                }
                byte[] bArrDoFinal = cipher.doFinal();
                if (bArrDoFinal == null || bArrDoFinal.length <= 0) {
                    z = false;
                } else {
                    z = false;
                    try {
                        fileOutputStream.write(bArrDoFinal, 0, bArrDoFinal.length);
                    } catch (Throwable th3) {
                        th0 = th3;
                        fileOutputStream.close();
                        fileInputStream.close();
                        z2 = z;
                    }
                }
                fileOutputStream.flush();
                try {
                    fileOutputStream.close();
                } catch (Throwable unused4) {
                }
                try {
                    fileInputStream.close();
                } catch (Throwable unused5) {
                }
                th0 = null;
                z2 = true;
                if (z2) {
                }
                if (gcmDecryptSoft(file, file2, str)) {
                    return;
                }
                if (th0 == null) {
                    simpleName = "";
                } else {
                    simpleName = th0.getClass().getSimpleName();
                }
                if (simpleName.indexOf("AEADBadTag") < 0) {
                }
                throw new Exception("密码错误 iv=" + hexHead(bArr, 4) + " key=" + hexHead(bArrPbkdf2, 4) + " len=" + (file.length() / 1048576) + "M sha=" + sha256Head(file, 16));
            } catch (Throwable unused6) {
            }
        } catch (Exception unused7) {
            fileInputStream.close();
            throw new Exception("非图夹");
        }
        throw new Exception("非图夹");
    }

    static String headHex(File file, int i) {
        try {
            FileInputStream fileInputStream = new FileInputStream(file);
            byte[] bArr = new byte[i];
            int i2 = 0;
            while (i2 < i) {
                int i3 = fileInputStream.read(bArr, i2, i - i2);
                if (i3 <= 0) {
                    break;
                }
                i2 += i3;
            }
            try {
                fileInputStream.close();
            } catch (Throwable unused) {
            }
            if (i2 <= 0) {
                return "";
            }
            byte[] bArr2 = new byte[i2];
            System.arraycopy(bArr, 0, bArr2, 0, i2);
            return hexHead(bArr2, i2);
        } catch (Throwable unused2) {
            return "";
        }
    }

    static List<Item> parseTableFile(File file, File file2) throws Exception {
        long j;
        String str;
        DataInputStream dataInputStream = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
        ArrayList arrayList = new ArrayList();
        try {
            long u32 = readU32(dataInputStream);
            long j2 = 0;
            if (u32 <= 0 || u32 > 10000) {
                throw new Exception("表头异常 cnt=" + u32 + " len=" + (file.length() / 1048576) + "M/" + file.length() + "B h=" + headHex(file, 32));
            }
            if (file2 != null && !file2.exists()) {
                file2.mkdirs();
            }
            byte[] bArr = new byte[65536];
            report(93);
            long j3 = 0;
            while (j3 < u32) {
                long u33 = readU32(dataInputStream);
                if (u33 <= j2 || u33 > 4096) {
                    throw new Exception("数据损坏");
                }
                byte[] bArr2 = new byte[(int) u33];
                dataInputStream.readFully(bArr2);
                String str2 = new String(bArr2, "UTF-8");
                long u64 = readU64(dataInputStream);
                if (u64 < j2) {
                    throw new Exception("数据损坏");
                }
                File file3 = new File(file2, "fj" + System.currentTimeMillis() + "_" + j3);
                FileOutputStream fileOutputStream = new FileOutputStream(file3);
                String str3 = "数据损坏";
                long j4 = u64;
                while (true) {
                    j = u64;
                    str = str3;
                    if (j4 <= 0) {
                        break;
                    }
                    try {
                        int i = dataInputStream.read(bArr, 0, (int) Math.min(j4, 65536));
                        if (i <= 0) {
                            break;
                        }
                        fileOutputStream.write(bArr, 0, i);
                        j4 -= (long) i;
                        str3 = str;
                        u64 = j;
                    } catch (Throwable th) {
                        try {
                            fileOutputStream.flush();
                            fileOutputStream.close();
                        } catch (Throwable unused) {
                        }
                        throw th;
                    }
                }
                try {
                    fileOutputStream.flush();
                    fileOutputStream.close();
                } catch (Throwable unused2) {
                }
                if (j4 > 0) {
                    try {
                        file3.delete();
                    } catch (Throwable unused3) {
                    }
                    throw new Exception(str);
                }
                j3++;
                report(((int) Math.min(5L, (j3 * 5) / u32)) + 93);
                Item item = new Item();
                item.name = str2;
                item.size = j;
                item.id = file3.getName();
                try {
                    item.thumb = thumbOf(file3, 480);
                } catch (Throwable unused4) {
                }
                keepCopy(file2, file3);
                arrayList.add(item);
                j2 = 0;
            }
            try {
                dataInputStream.close();
            } catch (Throwable unused5) {
            }
            return arrayList;
        } catch (Throwable th2) {
            try {
                dataInputStream.close();
            } catch (Throwable unused6) {
            }
            throw th2;
        }
    }

    static int readInt(RandomAccessFile randomAccessFile) throws IOException {
        byte[] bArr = new byte[4];
        randomAccessFile.readFully(bArr);
        return ((bArr[0] & 255) << 24) | ((bArr[1] & 255) << 16) | ((bArr[2] & 255) << 8) | (bArr[3] & 255);
    }

    static long readU32(DataInputStream dataInputStream) throws IOException {
        byte[] bArr = new byte[4];
        dataInputStream.readFully(bArr);
        return ((((long) bArr[0]) & 255) << 24) | ((((long) bArr[1]) & 255) << 16) | ((((long) bArr[2]) & 255) << 8) | (255 & ((long) bArr[3]));
    }

    static long readU64(DataInputStream dataInputStream) throws IOException {
        return (readU32(dataInputStream) << 32) | readU32(dataInputStream);
    }

    public static List<Item> unpack(byte[] bArr, String str, File file) throws Exception {
        byte[] bArrFromPng;
        if (bArr.length < 12) {
            throw new Exception("不是图夹文件");
        }
        if (isGif(bArr)) {
            bArrFromPng = fromGif(bArr);
        } else {
            if (!isPng(bArr)) {
                throw new Exception("只支持 PNG / GIF 图夹");
            }
            bArrFromPng = fromPng(bArr);
        }
        if (str != null && str.trim().length() > 0) {
            bArrFromPng = aesDecrypt(bArrFromPng, str);
        }
        return parseTable(bArrFromPng, file);
    }

    static boolean isGif(byte[] bArr) {
        return bArr.length > 6 && bArr[0] == 71 && bArr[1] == 73 && bArr[2] == 70;
    }

    static boolean isPng(byte[] bArr) {
        return bArr.length > 8 && (bArr[0] & 255) == 137 && bArr[1] == 80 && bArr[2] == 78 && bArr[3] == 71;
    }

    /* JADX WARN: Code duplicated, block: B:26:0x0069  */
    static byte[] fromPng(byte[] bArr) throws Exception {
        int i;
        int iMin;
        int iU32;
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        int i2 = 8;
        int i3 = 6;
        int iU33 = 0;
        int iU34 = 0;
        while (true) {
            int i4 = i2 + 8;
            i = 4;
            if (i4 > bArr.length || (iU32 = u32(bArr, i2)) < 0 || i2 + 12 + iU32 > bArr.length) {
                break;
            }
            String str = new String(bArr, i2 + 4, 4, "US-ASCII");
            if ("IHDR".equals(str)) {
                iU33 = u32(bArr, i4);
                iU34 = u32(bArr, i4 + 4);
                i3 = bArr[i4 + 9] & 255;
            } else if ("IDAT".equals(str)) {
                byteArrayOutputStream.write(bArr, i4, iU32);
            } else if ("IEND".equals(str)) {
                break;
            }
            i2 = i4 + iU32 + 4;
        }
        if (byteArrayOutputStream.size() == 0 || iU33 <= 0 || iU34 <= 0) {
            throw new Exception("非原图或非图夹");
        }
        if (i3 == 0) {
            i = 1;
        } else if (i3 == 2) {
            i = 3;
        } else if (i3 == 3) {
            i = 1;
        } else if (i3 == 4) {
            i = 2;
        }
        long j = ((long) iU34) * ((((long) iU33) * ((long) i)) + 1);
        Inflater inflater = new Inflater();
        inflater.setInput(byteArrayOutputStream.toByteArray());
        byte[] bArr2 = new byte[65536];
        ByteArrayOutputStream byteArrayOutputStream2 = new ByteArrayOutputStream();
        while (!inflater.finished()) {
            int iInflate = inflater.inflate(bArr2);
            if (iInflate == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) {
                    break;
                }
            } else {
                if (j > 0) {
                    iMin = (int) Math.min(j, iInflate);
                    j -= (long) iMin;
                    if (iMin >= iInflate) {
                    }
                } else {
                    iMin = 0;
                }
                byteArrayOutputStream2.write(bArr2, iMin, iInflate - iMin);
            }
        }
        inflater.end();
        if (byteArrayOutputStream2.size() == 0) {
            throw new Exception("非原图或非图夹");
        }
        return byteArrayOutputStream2.toByteArray();
    }

    static byte[] fromGif(byte[] bArr) throws Exception {
        int i;
        boolean z;
        int length = bArr.length - 3;
        while (true) {
            if (length < 0) {
                length = -1;
                break;
            }
            if ((bArr[length] & 255) == 33 && (bArr[length + 1] & 255) == 255 && (bArr[length + 2] & 255) == 11) {
                int i2 = length + 3;
                int i3 = 0;
                while (true) {
                    byte[] bArr2 = V6;
                    if (i3 >= bArr2.length) {
                        z = true;
                        break;
                    }
                    int i4 = i2 + i3;
                    if (i4 >= bArr.length || bArr[i4] != bArr2[i3]) {
                        z = false;
                        break;
                    }
                    i3++;
                }
                if (z) {
                    break;
                }
            }
            length--;
        }
        if (length < 0) {
            throw new Exception("没有找到图夹数据，可能是官网新版格式");
        }
        int length2 = length + 3 + V6.length;
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        while (length2 < bArr.length && (i = bArr[length2] & 255) != 0) {
            int i5 = length2 + 1;
            if (i5 + i > bArr.length) {
                break;
            }
            byteArrayOutputStream.write(bArr, i5, i);
            length2 += i + 1;
        }
        byte[] byteArray = byteArrayOutputStream.toByteArray();
        if (byteArray.length < 4) {
            return byteArray;
        }
        long jU32 = ((long) u32(byteArray, 0)) & 4294967295L;
        return (jU32 != ((long) (byteArray.length - 4)) || jU32 <= 0) ? byteArray : Arrays.copyOfRange(byteArray, 4, byteArray.length);
    }

    static List<Item> parseTable(byte[] bArr, File file) throws Exception {
        int i;
        int i2 = 4;
        if (bArr.length < 4) {
            throw new Exception("数据损坏");
        }
        long jU32 = ((long) u32(bArr, 0)) & 4294967295L;
        long j = 0;
        if (jU32 <= 0 || jU32 > 10000) {
            throw new Exception("非原图或密码错误");
        }
        ArrayList arrayList = new ArrayList();
        long j2 = 0;
        while (j2 < jU32) {
            int i3 = i2 + 4;
            if (i3 > bArr.length) {
                throw new Exception("数据损坏");
            }
            int iU32 = u32(bArr, i2);
            if (iU32 < 0 || (i = i3 + iU32) > bArr.length) {
                throw new Exception("数据损坏");
            }
            String str = new String(bArr, i3, iU32, "UTF-8");
            int i4 = i + 8;
            if (i4 > bArr.length) {
                throw new Exception("数据损坏");
            }
            long jU64 = u64(bArr, i);
            if (jU64 < j || ((long) i4) + jU64 > bArr.length) {
                throw new Exception("数据损坏");
            }
            if (file != null && !file.exists()) {
                file.mkdirs();
            }
            File file2 = new File(file, "fj" + System.currentTimeMillis() + "_" + j2);
            FileOutputStream fileOutputStream = new FileOutputStream(file2);
            int i5 = (int) jU64;
            fileOutputStream.write(bArr, i4, i5);
            fileOutputStream.close();
            i2 = i4 + i5;
            Item item = new Item();
            item.name = str;
            item.size = jU64;
            item.id = file2.getName();
            try {
                item.thumb = thumbOf(file2, 480);
            } catch (Throwable unused) {
            }
            keepCopy(file, file2);
            arrayList.add(item);
            j2++;
            j = 0;
        }
        return arrayList;
    }

    static byte[] aesDecrypt(byte[] bArr, String str) throws Exception {
        if (bArr.length < 13) {
            throw new Exception("非图夹");
        }
        byte[] bArrCopyOfRange = Arrays.copyOfRange(bArr, 0, 12);
        byte[] bArrCopyOfRange2 = Arrays.copyOfRange(bArr, 12, bArr.length);
        byte[] bArrPbkdf2 = pbkdf2(str.getBytes("UTF-8"), "xcn2025".getBytes("UTF-8"), 100000, 32);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(2, new SecretKeySpec(bArrPbkdf2, "AES"), new GCMParameterSpec(128, bArrCopyOfRange));
        try {
            return cipher.doFinal(bArrCopyOfRange2);
        } catch (Throwable unused) {
            throw new Exception("密码错误");
        }
    }

    static byte[] pbkdf2(byte[] bArr, byte[] bArr2, int i, int i2) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(bArr, "HmacSHA256"));
        int i3 = ((i2 + 32) - 1) / 32;
        byte[] bArr3 = new byte[i3 * 32];
        for (int i4 = 1; i4 <= i3; i4++) {
            mac.update(bArr2);
            mac.update(new byte[]{(byte) (i4 >>> 24), (byte) (i4 >>> 16), (byte) (i4 >>> 8), (byte) i4});
            byte[] bArrDoFinal = mac.doFinal();
            byte[] bArr4 = (byte[]) bArrDoFinal.clone();
            for (int i5 = 1; i5 < i; i5++) {
                bArrDoFinal = mac.doFinal(bArrDoFinal);
                for (int i6 = 0; i6 < 32; i6++) {
                    bArr4[i6] = (byte) (bArr4[i6] ^ bArrDoFinal[i6]);
                }
            }
            System.arraycopy(bArr4, 0, bArr3, (i4 - 1) * 32, 32);
        }
        return Arrays.copyOf(bArr3, i2);
    }

    static int u32(byte[] bArr, int i) {
        return (bArr[i + 3] & 255) | ((bArr[i] & 255) << 24) | ((bArr[i + 1] & 255) << 16) | ((bArr[i + 2] & 255) << 8);
    }

    static long u64(byte[] bArr, int i) {
        return (((long) u32(bArr, i + 4)) & 4294967295L) | ((((long) u32(bArr, i)) & 4294967295L) << 32);
    }

    static String b64(byte[] bArr) {
        return Base64.encodeToString(bArr, 2);
    }

    static byte[] b64d(String str) {
        return Base64.decode(str, 0);
    }

    static String q(String str) {
        if (str == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < str.length(); i++) {
            char cCharAt = str.charAt(i);
            if (cCharAt == '\t') {
                sb.append("\\t");
            } else if (cCharAt == '\n') {
                sb.append("\\n");
            } else if (cCharAt == '\r') {
                sb.append("\\r");
            } else if (cCharAt == '\"') {
                sb.append("\\\"");
            } else if (cCharAt == '\\') {
                sb.append("\\\\");
            } else if (cCharAt < ' ') {
                sb.append(String.format("\\u%04x", Integer.valueOf(cCharAt)));
            } else {
                sb.append(cCharAt);
            }
        }
        sb.append('\"');
        return sb.toString();
    }

    static String msg(Throwable th) {
        String message = th.getMessage();
        return (message == null || message.length() == 0) ? th.getClass().getSimpleName() : message;
    }

    static String head(String str, int i) {
        if (str == null) {
            return "";
        }
        return str.length() <= i ? str : str.substring(0, i);
    }

    static String pick(String str, String str2) {
        if (str == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("\"" + str2 + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(str);
        if (matcher.find()) {
            return matcher.group(1).replace("\\/", "/").replace("\\\"", "\"").replace("\\\\", "\\");
        }
        return null;
    }

    static String enc(String str) {
        try {
            return URLEncoder.encode(str, "UTF-8");
        } catch (Throwable unused) {
            return str;
        }
    }
}
