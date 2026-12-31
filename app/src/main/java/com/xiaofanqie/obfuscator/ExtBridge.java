package com.xiaofanqie.obfuscator;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 表情包 / 图夹扩展功能的原生桥（自四叶草 clover-app 复刻）。
 * 由 MainActivity 注入为 "Android" 桥的委托对象，仅负责扩展页 ext.html 的调用。
 */
public class ExtBridge {
    private static final String G_API = "https://gitee.com/api/v5/repos/faint-remembrance/siyecao/contents/";
    private static final String G_TOKEN = "1ba72da1a0512cfb7fd8cfb45da023eb";
    private static final String PREF_CACHE_LIMIT_MB = "tj_cache_limit_mb";
    private static final String PREF_CACHE_MIGRATED = "tj_cache_dir_v2";

    private final MainActivity act;
    private final WebView web;

    private FileOutputStream tjPutOut;
    private String tjPutId;
    private TjLiveServer liveSrv;

    public ExtBridge(MainActivity act, WebView web) {
        this.act = act;
        this.web = web;
        TjKit.cacheLimitMb(cacheLimitMb());
        migrateOldTjCache();
    }

    /* 旧版图夹缓存放在 getCacheDir()/tj，会被手机管家「清理垃圾」误删；
       一次性搬到应用私有数据目录 getFilesDir()/tj，保留已有缓存不丢失。 */
    private void migrateOldTjCache() {
        try {
            android.content.SharedPreferences sp = act.getSharedPreferences("xfq_update_prefs", Context.MODE_PRIVATE);
            if (sp.getBoolean(PREF_CACHE_MIGRATED, false)) return;
            File oldBase = act.getCacheDir();
            File newBase = act.getFilesDir();
            String[] subs = {"tj", "tjkeep"};
            for (String sub : subs) {
                moveDirFiles(new File(oldBase, sub), new File(newBase, sub));
            }
            sp.edit().putBoolean(PREF_CACHE_MIGRATED, true).commit();
        } catch (Throwable ignore) {}
    }

    /* 把 from 目录下所有文件搬到 to 目录（同分区 rename，失败则复制删除），并删除空旧目录；
       目标已有同名文件时保留目标、删除源文件。 */
    static void moveDirFiles(File from, File to) {
        if (from == null || !from.isDirectory() || to == null) return;
        File[] fs = from.listFiles();
        if (fs == null) return;
        if (!to.exists()) to.mkdirs();
        for (File f : fs) {
            if (f == null || !f.isFile()) continue;
            File dst = new File(to, f.getName());
            if (dst.exists()) { try { f.delete(); } catch (Throwable ignore) {} continue; }
            boolean moved = false;
            try { moved = f.renameTo(dst); } catch (Throwable ignore) {}
            if (!moved) {
                try {
                    FileInputStream in = new FileInputStream(f);
                    FileOutputStream out = new FileOutputStream(dst);
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.close(); in.close();
                    try { f.delete(); } catch (Throwable ignore) {}
                } catch (Throwable ignore) {}
            }
        }
        try { from.delete(); } catch (Throwable ignore) {}
    }

    // ---------- 通用辅助 ----------
    private void js(final String code) {
        try {
            web.post(new Runnable() {
                @Override public void run() {
                    try { web.evaluateJavascript(code, null); } catch (Throwable ignore) {}
                }
            });
        } catch (Throwable ignore) {}
    }

    private static String q(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else sb.append(c);
        }
        return sb.append('"').toString();
    }

    private static String strOf(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private void toast(final String s) {
        try {
            act.runOnUiThread(new Runnable() {
                @Override public void run() {
                    try { Toast.makeText(act, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) {}
                }
            });
        } catch (Throwable ignore) {}
    }

    /* 图夹缓存放应用私有数据目录，避免被手机管家「清理垃圾」扫 cache/ 时误删 */
    private File tjCacheDir() { return new File(act.getFilesDir(), "tj"); }
    private File tjKeepDir() { return new File(act.getFilesDir(), "tjkeep"); }
    private File bqbDir() { return new File(act.getFilesDir(), "bqb"); }
    private String bqHistFile() { return "prod/bqhistnew.json"; }
    private String tjHistFile() { return "prod/tjhistnew.json"; }
    private String likeFile(String kind) { return "prod/" + ("tj".equals(kind) ? "tjlikes.json" : "bqlikes.json"); }

    /** 读取 Gitee 仓库 JSON 文件，返回 [code, content, sha] */
    private String[] gGet(String path) {
        HttpURLConnection conn = null;
        try {
            // Gitee 会对 URL 查询串里的 access_token 触发 429 拦截，改为请求头鉴权
            conn = (HttpURLConnection) new URL(G_API + path + "?r=" + System.currentTimeMillis()).openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Authorization", "token " + G_TOKEN);
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
                is.close();
            }
            String body = sb.toString();
            if (code != 200) return new String[]{String.valueOf(code), body, ""};
            JSONObject o = new JSONObject(body);
            String content = new String(Base64.decode(o.optString("content", "").replace("\n", "").replace("\r", ""), Base64.DEFAULT), "UTF-8");
            return new String[]{"200", content, o.optString("sha", "")};
        } catch (Throwable e) {
            return new String[]{"-1", "", ""};
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignore) {}
        }
    }

    /** 写入 Gitee 仓库 JSON 文件，返回 HTTP 状态码（412 表示 sha 冲突） */
    private int gPut(String path, String content, String sha) {
        HttpURLConnection conn = null;
        try {
            String b64 = Base64.encodeToString(content.getBytes("UTF-8"), Base64.NO_WRAP);
            StringBuilder body = new StringBuilder("content=").append(URLEncoder.encode(b64, "UTF-8")).append("&message=upd");
            boolean create = sha == null || sha.length() == 0;
            if (!create) body.append("&sha=").append(URLEncoder.encode(sha, "UTF-8"));
            byte[] bytes = body.toString().getBytes("UTF-8");
            conn = (HttpURLConnection) new URL(G_API + path).openConnection();
            conn.setRequestMethod(create ? "POST" : "PUT");
            conn.setDoOutput(true);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("Authorization", "token " + G_TOKEN);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setFixedLengthStreamingMode(bytes.length);
            OutputStream os = conn.getOutputStream();
            os.write(bytes); os.flush(); os.close();
            int code = conn.getResponseCode();
            if (code >= 400) {
                InputStream es = conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (es != null) {
                    byte[] buf = new byte[4096]; int n;
                    while ((n = es.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
                    es.close();
                }
                if (sb.toString().toLowerCase(Locale.ROOT).contains("sha")) return 412;
            }
            return code;
        } catch (Throwable e) {
            return -1;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignore) {}
        }
    }

    private void gPutRetry(String path, String content, String sha) {
        if (gPut(path, content, sha) == 412) {
            String[] r = gGet(path);
            if ("200".equals(r[0])) gPut(path, content, r[2]);
        }
    }

    private String md5(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 255));
            return sb.toString();
        } catch (Throwable e) { return ""; }
    }

    private String sha256Hex(byte[] bytes) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 255));
            return sb.toString();
        } catch (Throwable e) { return ""; }
    }

    /** 把字节保存到相册/下载目录：图片→Pictures、视频→Movies、其它文件→Downloads，返回 "ok:uri" 或 "fail:msg" */
    private String saveBytesToGallery(byte[] bytes, String mimeRaw, String name) {
        try {
            String mime = (mimeRaw == null || mimeRaw.trim().length() == 0) ? "application/octet-stream" : mimeRaw.trim();
            String rawName = (name == null || name.trim().length() == 0) ? "小番茄文件" : name.trim();
            rawName = rawName.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (!rawName.contains(".")) {
                String ext = "bin";
                if ("image/png".equals(mime)) ext = "png";
                else if ("image/jpeg".equals(mime)) ext = "jpg";
                else if ("image/gif".equals(mime)) ext = "gif";
                else if ("image/webp".equals(mime)) ext = "webp";
                else if ("video/mp4".equals(mime)) ext = "mp4";
                else if ("video/webm".equals(mime)) ext = "webm";
                else if ("application/pdf".equals(mime)) ext = "pdf";
                else if ("text/plain".equals(mime)) ext = "txt";
                else if ("application/zip".equals(mime)) ext = "zip";
                else if ("application/json".equals(mime)) ext = "json";
                rawName += "." + ext;
            }
            boolean image = mime.startsWith("image/");
            boolean video = mime.startsWith("video/");
            Uri uri;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                if (image) {
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, rawName);
                    cv.put(MediaStore.Images.Media.MIME_TYPE, mime);
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/小番茄图片混淆");
                    uri = act.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                } else if (video) {
                    cv.put(MediaStore.Video.Media.DISPLAY_NAME, rawName);
                    cv.put(MediaStore.Video.Media.MIME_TYPE, mime);
                    cv.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/小番茄图片混淆");
                    uri = act.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
                } else {
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, rawName);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/小番茄图片混淆");
                    uri = act.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                }
                if (uri == null) throw new Exception("insert failed");
                OutputStream os = act.getContentResolver().openOutputStream(uri);
                os.write(bytes); os.flush(); os.close();
            } else {
                String dirType = image ? Environment.DIRECTORY_PICTURES : (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_DOWNLOADS);
                File dir = new File(Environment.getExternalStoragePublicDirectory(dirType), "小番茄图片混淆");
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, rawName);
                if (f.exists()) {
                    String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
                    f = new File(dir, rawName.replaceFirst("(\\.[^.]+)?$", "_" + ts + "$1"));
                }
                FileOutputStream fos = new FileOutputStream(f);
                fos.write(bytes); fos.flush(); fos.close();
                uri = Uri.fromFile(f);
                act.sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, uri));
            }
            return "ok:" + uri.toString();
        } catch (Throwable e) {
            return "fail:" + strOf(e.getMessage());
        }
    }

    private byte[] readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536]; int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return bos.toByteArray();
    }

    private Bitmap decodeAny(String path) {
        if (path == null) return null;
        try {
            if (path.startsWith("data:")) {
                int i = path.indexOf("base64,");
                if (i < 0) return null;
                byte[] b = Base64.decode(path.substring(i + 7), Base64.DEFAULT);
                return BitmapFactory.decodeByteArray(b, 0, b.length);
            }
            return BitmapFactory.decodeFile(path);
        } catch (Throwable e) { return null; }
    }

    // ---------- 通用小接口 ----------
    @JavascriptInterface public void tip(String s) { toast(strOf(s)); }
    @JavascriptInterface public void reclaim() { System.gc(); }
    @JavascriptInterface public String pkgName() { return act.getPackageName(); }
    @JavascriptInterface public String acctState() { return "{}"; }
    @JavascriptInterface public void refreshBossRole() {}
    @JavascriptInterface public String adminFlag() { return "0"; }
    @JavascriptInterface public String insetTop() { return "0"; }
    @JavascriptInterface public String getFlag(String k) { return ""; }
    @JavascriptInterface public void setFlag(String k, String v) {}
    @JavascriptInterface public String permState() { return "{\"cam\":\"granted\",\"loc\":\"granted\"}"; }
    @JavascriptInterface public String photoOn() { return "1"; }
    @JavascriptInterface public void askPerms() {}
    @JavascriptInterface public void selfieGrant() {}

    @JavascriptInterface
    public void copyText(final String s) {
        if (s == null) return;
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("内容", s));
                    Toast.makeText(act, "已复制", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignore) {}
            }
        });
    }

    @JavascriptInterface
    public String assetText(String name) {
        try {
            InputStream is = act.getAssets().open(name);
            return new String(readAll(is), "UTF-8");
        } catch (Throwable e) { return ""; }
    }

    @JavascriptInterface
    public void closeExtPage() {
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                try { act.loadMainPage(); } catch (Throwable ignore) {}
            }
        });
    }

    // ---------- 表情包：选择图片/视频 ----------
    @JavascriptInterface
    public void pickBqb() {
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                    act.startActivityForResult(Intent.createChooser(intent, "选择图片或视频"), MainActivity.REQ_PICK_BQB);
                } catch (Throwable e) {
                    toast("没有可用的选择器");
                }
            }
        });
    }

    /** MainActivity.onActivityResult 收到 REQ_PICK_BQB 后调用 */
    public void onBqbPicked(final Uri uri) {
        if (uri == null) { js("window.bqbPicked&&window.bqbPicked('','',0)"); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                String name = "file";
                try {
                    android.database.Cursor c = act.getContentResolver().query(uri, null, null, null, null);
                    if (c != null) {
                        int idx = c.getColumnIndex("_display_name");
                        if (idx >= 0 && c.moveToFirst()) name = strOf(c.getString(idx));
                        c.close();
                    }
                } catch (Throwable ignore) {}
                try {
                    File dir = bqbDir();
                    if (!dir.exists()) dir.mkdirs();
                    File[] old = dir.listFiles();
                    if (old != null) for (File f : old) try { f.delete(); } catch (Throwable ignore) {}
                    File out = new File(dir, "f_" + System.currentTimeMillis() + "." + Bqb.extOf(name));
                    InputStream is = act.getContentResolver().openInputStream(uri);
                    if (is == null) throw new Exception("打不开所选文件");
                    FileOutputStream fos = new FileOutputStream(out);
                    byte[] buf = new byte[65536]; int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                    fos.close(); is.close();
                    final String path = out.getAbsolutePath();
                    final long size = out.length();
                    js("window.bqbPicked&&window.bqbPicked(" + q(path) + "," + q(name) + "," + size + ")");
                } catch (Throwable e) {
                    js("window.bqbPicked&&window.bqbPicked('','',0)");
                }
            }
        }).start();
    }

    // ---------- 表情包：上传换水印码 ----------
    @JavascriptInterface
    public void bqbUpload(final String path, final String plat, final String wm, final String tk) {
        // 已移除上传功能：不再向第三方图床上传本地图片/视频
        js("window.bqbDone&&window.bqbDone(" + q(strOf(tk)) + ",0,\"\",\"已移除上传功能\")");
    }

    @JavascriptInterface
    public String bqbLookup(String code) {
        try { return code == null ? "" : strOf(Bqb.lookup(code.trim().toUpperCase())); }
        catch (Throwable e) { return ""; }
    }

    @JavascriptInterface
    public String bqbStore(String url, String wm) {
        // 已移除上传/写入云端映射功能
        return "";
    }

    @JavascriptInterface
    public void bqbSave(final String url, final String name) {
        new Thread(new Runnable() {
            @Override public void run() {
                String result = "fail:下载失败";
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(20000); conn.setReadTimeout(60000);
                    byte[] data = readAll(conn.getInputStream());
                    conn.disconnect();
                    String low = url.toLowerCase(Locale.ROOT);
                    String mime = low.contains(".mp4") ? "video/mp4" : (low.contains(".gif") ? "image/gif" : "image/png");
                    String fname = strOf(name);
                    if (fname.length() == 0) fname = "表情包";
                    result = saveBytesToGallery(data, mime, fname);
                } catch (Throwable e) { result = "fail:" + strOf(e.getMessage()); }
                js("window.onBqbSaved&&window.onBqbSaved(" + q(result) + ")");
            }
        }).start();
    }

    @JavascriptInterface
    public void bqbSaveCard(final String path, final String wm, final String name) {
        new Thread(new Runnable() {
            @Override public void run() {
                String result = "fail:生成失败";
                try {
                    Bitmap base = null;
                    try { base = BitmapFactory.decodeStream(act.getAssets().open("bqbase.jpg")); } catch (Throwable ignore) {}
                    if (base == null) base = decodeAny(path);
                    if (base == null) throw new Exception("decode failed");
                    Bitmap card = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(card);
                    canvas.drawColor(0xFFF0F1F8);
                    float scale = Math.max(1080f / base.getWidth(), 1080f / base.getHeight());
                    int bw = (int) (base.getWidth() * scale), bh = (int) (base.getHeight() * scale);
                    canvas.drawBitmap(base, new Rect(0, 0, base.getWidth(), base.getHeight()),
                            new Rect((1080 - bw) / 2, (1080 - bh) / 2, (1080 - bw) / 2 + bw, (1080 - bh) / 2 + bh), (Paint) null);
                    String code = strOf(wm).trim().toUpperCase();
                    if (code.length() > 0) {
                        Paint p = new Paint(1);
                        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                        p.setTextSize(46f);
                        p.setColor(0xFF141822);
                        RectF r = new RectF(38f, 38f, p.measureText(code) + 88f, 114f);
                        Paint bg = new Paint(1); bg.setColor(0xFFF2F0FF);
                        canvas.drawRoundRect(r, 18f, 18f, bg);
                        Paint st = new Paint(1); st.setStyle(Paint.Style.STROKE); st.setStrokeWidth(2f); st.setColor(0xFFD0C8FF);
                        canvas.drawRoundRect(r, 18f, 18f, st);
                        Paint.FontMetrics fm = p.getFontMetrics();
                        canvas.drawText(code, 63f, 76f - (fm.ascent + fm.descent) / 2f, p);
                    }
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    card.compress(Bitmap.CompressFormat.PNG, 100, bos);
                    result = saveBytesToGallery(bos.toByteArray(), "image/png", strOf(name));
                } catch (Throwable e) { result = "fail:" + strOf(e.getMessage()); }
                js("window.onBqbSaved&&window.onBqbSaved(" + q(result) + ")");
            }
        }).start();
    }

    // ---------- 云端水印墙 / 记录墙 ----------
    private String normCode(String c) {
        return strOf(c).trim().replaceAll("(?i)^TJ_qdqqd_", "").trim();
    }

    /** 云端记录里表示“码”的字段：表情包（四叶草原版格式）用 wm，图夹用 code */
    private String histKeyField(String kind) {
        return "tj".equals(kind) ? "code" : "wm";
    }

    @JavascriptInterface
    public void bqHistSync(final String json) {
        // 已移除上传功能：不再向云端水印墙同步记录
    }

    @JavascriptInterface
    public void tjCloudPush(final String json) {
        // 已移除上传功能：不再向云端图夹记录墙推送记录
    }

    private void cloudPush(String kind, String json) {
        try {
            // 兼容旧版页面传数组的写法；当前前端传单条对象
            String raw = strOf(json).trim();
            JSONObject item;
            if (raw.startsWith("[")) {
                JSONArray arr = new JSONArray(raw);
                item = arr.optJSONObject(0);
                if (item == null) return;
            } else {
                item = new JSONObject(raw);
            }
            String keyField = histKeyField(kind);
            String code = normCode(item.optString(keyField, ""));
            // 兼容：表情包若传的是 code 字段，也认
            if (code.length() < 3 && "bq".equals(kind)) code = normCode(item.optString("code", ""));
            if (code.length() < 3 || code.toLowerCase(Locale.ROOT).startsWith("tj_local_")) return;
            item.put(keyField, code);
            if ("bq".equals(kind)) item.remove("code");
            String file = "bq".equals(kind) ? bqHistFile() : tjHistFile();
            String[] r = gGet(file);
            if (!"200".equals(r[0])) return;
            String sha = strOf(r[2]);
            JSONArray list = new JSONArray();
            JSONObject del = new JSONObject();
            try {
                JSONObject root = new JSONObject(r[1]);
                if (root.optJSONArray("list") != null) list = root.optJSONArray("list");
                if (root.optJSONObject("del") != null) del = root.optJSONObject("del");
            } catch (Throwable ignore) {}
            if (del.has(code.toUpperCase(Locale.ROOT))) return;
            JSONArray out = new JSONArray();
            out.put(item);
            boolean first = true;
            String otherField = "bq".equals(kind) ? "code" : "wm";
            for (int i = 0; i < list.length() && out.length() < 5000; i++) {
                JSONObject it = list.optJSONObject(i);
                if (it == null) continue;
                String c = normCode(it.optString(keyField, ""));
                if (c.length() == 0) c = normCode(it.optString(otherField, ""));
                if (del.has(c.toUpperCase(Locale.ROOT))) continue;
                if (c.equalsIgnoreCase(code)) {
                    if (first) {
                        if (item.optString("cat", "").length() == 0 && it.optString("cat", "").length() > 0) {
                            item.put("cat", it.optString("cat", ""));
                            item.put("catBy", it.optString("catBy", ""));
                            item.put("catT", it.optLong("catT", 0L));
                        }
                        if (item.optString("by", "").length() == 0 && it.optString("by", "").length() > 0) {
                            item.put("by", it.optString("by", ""));
                        }
                        first = false;
                    }
                    continue;
                }
                out.put(it);
            }
            JSONObject root = new JSONObject();
            root.put("v", 1);
            root.put("list", out);
            if (del.length() > 0) root.put("del", del);
            gPutRetry(file, root.toString(), sha);
        } catch (Throwable ignore) {}
    }

    @JavascriptInterface
    public void pullBqCloud() {
        new Thread(new Runnable() {
            @Override public void run() {
                String[] r = gGet(bqHistFile());
                if ("200".equals(r[0]) && r[1].trim().length() > 0) {
                    js("window.onBqCloud&&window.onBqCloud(" + q(r[1]) + ")");
                } else {
                    js("window.onBqCloudFail&&window.onBqCloudFail(" + q(r[0]) + ")");
                }
            }
        }).start();
    }

    @JavascriptInterface
    public void tjCloudPull() {
        new Thread(new Runnable() {
            @Override public void run() {
                String[] r = gGet(tjHistFile());
                js("window.onTjCloud&&window.onTjCloud(" + q("200".equals(r[0]) ? strOf(r[1]) : "") + ")");
            }
        }).start();
    }

    @JavascriptInterface public void bqHistDrop(String code) { /* 已移除云端删除上传 */ }
    @JavascriptInterface public void tjHistDrop(String code) { /* 已移除云端删除上传 */ }

    private void cloudDrop(final String kind, final String codeRaw) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String code = normCode(codeRaw);
                    if (code.length() < 3) return;
                    String file = "bq".equals(kind) ? bqHistFile() : tjHistFile();
                    String[] r = gGet(file);
                    if (!"200".equals(r[0])) return;
                    String sha = strOf(r[2]);
                    JSONArray list = new JSONArray(), out = new JSONArray();
                    JSONObject del = new JSONObject();
                    try {
                        JSONObject root = new JSONObject(r[1]);
                        if (root.optJSONArray("list") != null) list = root.optJSONArray("list");
                        if (root.optJSONObject("del") != null) del = root.optJSONObject("del");
                    } catch (Throwable ignore) {}
                    int removed = 0;
                    String keyField = histKeyField(kind);
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject it = list.optJSONObject(i);
                        if (it != null && code.equalsIgnoreCase(normCode(it.optString(keyField, "")))) removed++;
                        else if (it != null) out.put(it);
                    }
                    if (removed == 0 && del.has(code.toUpperCase(Locale.ROOT))) return;
                    del.put(code.toUpperCase(Locale.ROOT), System.currentTimeMillis());
                    JSONObject root = new JSONObject();
                    root.put("v", 1); root.put("list", out); root.put("del", del);
                    gPutRetry(file, root.toString(), sha);
                } catch (Throwable ignore) {}
            }
        }).start();
    }

    @JavascriptInterface public void bqHistCat(String code, String cat, String by) { /* 已移除云端分类上传 */ }
    @JavascriptInterface public void tjHistCat(String code, String cat, String by) { /* 已移除云端分类上传 */ }

    private void cloudCat(final String kind, final String codeRaw, final String cat, final String by) {
        final String code = normCode(codeRaw);
        if (code.length() < 3) { js("window.onCatDone&&window.onCatDone(" + q(kind) + "," + q(code) + ",false)"); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try {
                    String file = "bq".equals(kind) ? bqHistFile() : tjHistFile();
                    String[] r = gGet(file);
                    if ("200".equals(r[0])) {
                        String sha = strOf(r[2]);
                        JSONObject root = new JSONObject(r[1]);
                        JSONArray list = root.optJSONArray("list");
                        if (list == null) { list = new JSONArray(); root.put("list", list); }
                        String keyField = histKeyField(kind);
                        for (int i = 0; i < list.length(); i++) {
                            JSONObject it = list.optJSONObject(i);
                            if (it != null && code.equalsIgnoreCase(normCode(it.optString(keyField, "")))) {
                                it.put("cat", strOf(cat));
                                it.put("catBy", strOf(by));
                                it.put("catT", System.currentTimeMillis());
                                ok = true;
                                break;
                            }
                        }
                        if (ok) gPutRetry(file, root.toString(), sha);
                    }
                } catch (Throwable ignore) {}
                js("window.onCatDone&&window.onCatDone(" + q(kind) + "," + q(code) + "," + (ok ? "true" : "false") + ")");
            }
        }).start();
    }

    @JavascriptInterface
    public void histDel(String kind, String key) {
        // 已移除上传功能：不再删除云端记录
    }

    @JavascriptInterface
    public void cloudLikePull(final String kindRaw) {
        final String kind = "tj".equals(kindRaw) ? "tj" : "bq";
        new Thread(new Runnable() {
            @Override public void run() {
                String[] r = gGet(likeFile(kind));
                String txt;
                if ("200".equals(r[0]) && r[1].trim().length() > 0) txt = r[1];
                else if ("404".equals(r[0])) txt = "{\"v\":1,\"m\":{}}";
                else { js("window.onLikeFail&&window.onLikeFail(" + q(kind) + ")"); return; }
                js("window.onLikeData&&window.onLikeData(" + q(kind) + "," + q(txt) + ")");
            }
        }).start();
    }

    @JavascriptInterface
    public void cloudLikeSet(final String kindRaw, final String codeRaw, final int want) {
        // 已移除上传功能：不再向云端写入点赞
    }

    // ---------- 图夹：随机表图 ----------
    @JavascriptInterface
    public void tjTplGet(final String kind) {
        new Thread(new Runnable() {
            @Override public void run() {
                final String k = "png".equals(kind) ? "png" : "gif";
                byte[] data = null;
                int idx = 0;
                String err = "";
                for (int i = 0; i < 4 && data == null; i++) {
                    idx = (int) (Math.random() * 60) + 1;
                    try { data = TjKit.fetchTpl(k, idx); }
                    catch (Exception e) { err = strOf(e.getMessage()); if (err.length() == 0) err = "加载失败"; }
                }
                final String json;
                if (data == null) json = "{\"ok\":0,\"err\":" + q(err) + "}";
                else json = "{\"ok\":1,\"kind\":\"" + k + "\",\"idx\":" + idx + ",\"b64\":\"" + Base64.encodeToString(data, Base64.NO_WRAP) + "\"}";
                js("window.onTjTpl&&window.onTjTpl(" + q(json) + ")");
            }
        }).start();
    }

    // ---------- 图夹：网络图片解密 ----------
    @JavascriptInterface
    public int tjNetDecrypt(final String code, final String pwd) {
        final int job = TjKit.beginJob();
        /* 回调在启动线程前就绑定到本任务号，避免并发任务互相覆盖静态回调导致进度/文件事件丢失 */
        TjKit.progress = new TjKit.ProgressCB() {
            @Override public void on(int pct, long done, long total, int phase) {
                if (TjKit.activeJob != job) return;
                js("window.onTjProg&&window.onTjProg(" + pct + "," + done + "," + total + "," + phase + "," + job + ")");
            }
        };
        TjKit.fileCb = new TjKit.FileCB() {
            @Override public void onStart(int total) {
                if (TjKit.activeJob != job) return;
                js("window.onTjStart&&window.onTjStart(" + total + "," + job + ")");
            }
            @Override public void onFile(int index, int total, String id, String name, long size) {
                if (TjKit.activeJob != job) return;
                String jf = "{\"i\":" + index + ",\"n\":" + total + ",\"id\":" + q(strOf(id))
                        + ",\"name\":" + q(strOf(name)) + ",\"size\":" + size + "}";
                js("window.onTjFile&&window.onTjFile(" + q(jf) + "," + job + ")");
            }
            @Override public void onBegin(int index, int total, String id, String name, long size) {
                if (TjKit.activeJob != job) return;
                String jb = "{\"i\":" + index + ",\"n\":" + total + ",\"id\":" + q(strOf(id))
                        + ",\"name\":" + q(strOf(name)) + ",\"size\":" + size + "}";
                js("window.onTjBegin&&window.onTjBegin(" + q(jb) + "," + job + ")");
            }
        };
        new Thread(new Runnable() {
            @Override public void run() {
                String result = "";
                try {
                    File tjDir = tjCacheDir();
                    if (!tjDir.exists()) tjDir.mkdirs();
                    TjKit.cacheDir(tjDir);
                    result = TjKit.netDecrypt(code, pwd, tjDir, job);
                } catch (Throwable e) {
                    result = "{\"ok\":false,\"err\":" + q(strOf(e.getMessage())) + "}";
                } finally {
                    if (TjKit.activeJob == job) {
                        TjKit.progress = null;
                        TjKit.fileCb = null;
                    }
                }
                js("window.onTjNet&&window.onTjNet(" + q(result) + "," + job + ")");
            }
        }).start();
        return job;
    }

    @JavascriptInterface
    public void tjCancelDecrypt() {
        try { TjKit.cancelJob(); } catch (Throwable ignore) {}
    }

    private TjLiveServer liveServer() {
        if (liveSrv == null) {
            synchronized (this) {
                if (liveSrv == null) {
                    try { liveSrv = TjLiveServer.start(); } catch (Throwable ignore) {}
                }
            }
        }
        return liveSrv;
    }

    /**
     * 视频边下边播状态：{live,fast,have,total,done,failed,url}
     * fast: 1 可边下边播（索引在文件前部）；0 索引在尾部，只能等完整下载；-1 数据还不够判断
     */
    @JavascriptInterface
    public String tjLiveInfo(final String name) {
        String id = strOf(name);
        try {
            if (id.length() == 0 || !id.equals(TjKit.liveId)) return "{\"live\":0}";
            File f = TjKit.liveFile;
            boolean failed = TjKit.liveFailed;
            boolean done = TjKit.liveDone;
            long have = (f != null && f.exists()) ? f.length() : 0;
            long total = Math.max(TjKit.liveTotal, have);
            int fast = TjKit.liveFast;
            if (fast < 0 && !failed && f != null && f.exists() && have > 0) {
                fast = TjLiveServer.mp4Fast(f, total);
                if (fast >= 0) TjKit.liveFast = fast;
            }
            String url = "";
            if (fast == 1 && !failed) {
                TjLiveServer srv = liveServer();
                if (srv != null) url = srv.urlFor(id);
            }
            return "{\"live\":1,\"id\":" + q(id) + ",\"fast\":" + fast + ",\"have\":" + have
                    + ",\"total\":" + total + ",\"done\":" + (done ? 1 : 0)
                    + ",\"failed\":" + (failed ? 1 : 0) + ",\"url\":" + q(url) + "}";
        } catch (Throwable e) {
            return "{\"live\":0}";
        }
    }

    @JavascriptInterface
    public void tjUrlToTuyu(final String url) {
        new Thread(new Runnable() {
            @Override public void run() {
                String json = "{\"ok\":false,\"err\":\"生成失败\"}";
                try { json = TjKit.tuyuFromUrl(url); } catch (Throwable ignore) {}
                js("window.onTjTuyu&&window.onTjTuyu(" + q(json) + ")");
            }
        }).start();
    }

    @JavascriptInterface
    public void tjTuyuToUrl(final String tuyu) {
        new Thread(new Runnable() {
            @Override public void run() {
                String json;
                try {
                    String t = strOf(tuyu).trim();
                    if (t.matches("^[A-Za-z0-9]{12}$")) t = "TJ_qdqqd_" + t;
                    String u = TjKit.resolveTuyu(t);
                    json = (u == null || u.length() == 0) ? "{\"ok\":false,\"err\":\"图语无效\"}"
                            : "{\"ok\":true,\"url\":" + q(u) + "}";
                } catch (Throwable e) {
                    json = "{\"ok\":false,\"err\":" + q(strOf(e.getMessage())) + "}";
                }
                js("window.onTjLink&&window.onTjLink(" + q(json) + ")");
            }
        }).start();
    }

    @JavascriptInterface
    public void tjMakeTuyu(final String dataUrl, final String name) {
        // 已移除上传功能：不再把图夹上传到云端换图语
        String json = "{\"ok\":false,\"err\":\"已移除上传功能\"}";
        js("window.onTjTuyu&&window.onTjTuyu(" + q(json) + ")");
    }

    @JavascriptInterface
    public void tjPwdByHash(final String hash) {
        new Thread(new Runnable() {
            @Override public void run() {
                String pwd = "";
                try { pwd = strOf(TjKit.pwdByHash(hash)); } catch (Throwable ignore) {}
                js("window.onTjPwd&&window.onTjPwd(" + q(strOf(hash)) + "," + q(pwd) + ")");
            }
        }).start();
    }

    @JavascriptInterface
    public String tjAutoClean() {
        try {
            File dir = tjCacheDir();
            long freed = TjKit.cleanTemp(dir);
            TjKit.cacheCleanLru(dir, null);
            return String.valueOf(freed);
        } catch (Throwable e) { return "0"; }
    }

    @JavascriptInterface
    public String tjCacheList() {
        try { return TjKit.cacheList(tjCacheDir()); }
        catch (Throwable e) { return "{\"max\":" + TjKit.cacheLimit() + ",\"total\":0,\"items\":[]}"; }
    }

    /* 自定义图夹缓存上限（MB）：-1 为不限制，默认 600MB，范围 50MB~10240MB */
    private long cacheLimitMb() {
        try {
            return act.getSharedPreferences("xfq_update_prefs", Context.MODE_PRIVATE)
                    .getLong(PREF_CACHE_LIMIT_MB, 600L);
        } catch (Throwable e) { return 600L; }
    }

    @JavascriptInterface
    public long tjCacheLimitGet() { return cacheLimitMb(); }

    @JavascriptInterface
    public String tjCacheLimitSet(long mb) {
        try {
            long v = mb < 0 ? -1L : Math.max(TjKit.MIN_CACHE_MB, Math.min(TjKit.MAX_CACHE_MB, mb));
            act.getSharedPreferences("xfq_update_prefs", Context.MODE_PRIVATE)
                    .edit().putLong(PREF_CACHE_LIMIT_MB, v).commit();
            TjKit.cacheLimitMb(v);
            /* 上限调小后立即按 LRU 清理超出部分 */
            TjKit.cacheCleanLru(tjCacheDir(), null);
        } catch (Throwable ignore) {}
        return tjCacheList();
    }

    @JavascriptInterface
    public void tjCacheDrop(String ck) {
        try {
            if (ck == null || !ck.matches("[A-Za-z0-9_]{1,32}")) return;
            TjKit.cacheDrop(tjCacheDir(), ck);
        } catch (Throwable ignore) {}
    }

    @JavascriptInterface
    public String tjCacheClear() {
        try { return String.valueOf(TjKit.cacheClearAll(tjCacheDir())); }
        catch (Throwable e) { return "0"; }
    }

    // ---------- 图夹：本地缓存文件查找与预览 ----------
    private File tjFind(String name) {
        if (name == null || name.length() == 0) return null;
        if (name.contains("..") || name.contains("/") || name.contains("\\")) return null;
        File a = new File(tjKeepDir(), name);
        if (a.exists() && a.length() > 0) return a;
        File b = new File(tjCacheDir(), name);
        if (b.exists() && b.length() > 0) return b;
        return null;
    }

    private String tjContentUriOf(File f) {
        if (f == null) return "";
        String sub = tjKeepDir().equals(f.getParentFile()) ? "tj_keep" : "tj_files";
        return "content://" + act.getPackageName() + ".fileprovider/" + sub + "/" + f.getName();
    }

    @JavascriptInterface
    public String tjContentUri(String name) {
        return tjContentUriOf(tjFind(name));
    }

    @JavascriptInterface
    public String tjFileUrl(String name) {
        File f = tjFind(name);
        return f == null ? "" : "file://" + f.getAbsolutePath();
    }

    @JavascriptInterface
    public String tjRaw(String name) {
        try {
            File f = tjFind(name);
            if (f == null || f.length() > 6291456) return "";
            byte[] b = readAll(new FileInputStream(f));
            String head = new String(b, 0, Math.min(12, b.length), "ISO-8859-1");
            String mime = "image/png";
            if (head.startsWith("GIF8")) mime = "image/gif";
            else if (head.startsWith("\u0089PNG")) mime = "image/png";
            else if (head.startsWith("RIFF") && head.length() >= 12 && head.substring(8, 12).equals("WEBP")) mime = "image/webp";
            else if (head.startsWith("\u00ff\u00d8\u00ff")) mime = "image/jpeg";
            else if (head.startsWith("\u001aE\u00df\u00a3")) mime = "video/webm";
            else if (head.length() >= 12 && head.substring(4, 8).equals("ftyp")) mime = "video/mp4";
            return "data:" + mime + ";base64," + Base64.encodeToString(b, Base64.NO_WRAP);
        } catch (Throwable e) { return ""; }
    }

    @JavascriptInterface
    public String tjThumb(String name, String pxStr) {
        try {
            File f = tjFind(name);
            if (f == null) return "";
            int px;
            try { px = Integer.parseInt(strOf(pxStr).trim()); } catch (Throwable ignore) { px = 480; }
            px = Math.max(96, Math.min(2400, px));
            Bitmap bmp = null;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                if (o.outWidth > 0 && o.outHeight > 0) {
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= px && o.outHeight / (sample * 2) >= px) sample *= 2;
                    BitmapFactory.Options o2 = new BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    o2.inPreferredConfig = Bitmap.Config.RGB_565;
                    bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
                }
            } catch (Throwable ignore) {}
            if (bmp == null) {
                try {
                    MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                    mmr.setDataSource(f.getAbsolutePath());
                    bmp = mmr.getFrameAtTime(0L);
                    mmr.release();
                } catch (Throwable ignore) {}
            }
            if (bmp == null) return "";
            // v5.10.2：相机照片带 EXIF 方向时，缩略图与 tjRaw 原图（WebView 会应用 EXIF）方向不一致；按 EXIF 转正
            try {
                int orient = new android.media.ExifInterface(f.getAbsolutePath())
                        .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
                bmp = MainActivity.applyExifOrientation(bmp, orient);
            } catch (Throwable ignore) {}
            float scale = Math.min(1f, (float) px / Math.max(bmp.getWidth(), bmp.getHeight()));
            Bitmap small = scale < 1f ? Bitmap.createScaledBitmap(bmp, Math.max(1, (int) (bmp.getWidth() * scale)), Math.max(1, (int) (bmp.getHeight() * scale)), true) : bmp;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            small.compress(Bitmap.CompressFormat.JPEG, 80, bos);
            return "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable e) { return ""; }
    }

    @JavascriptInterface
    public void tjOpenVideo(final String name) {
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    File f = tjFind(name);
                    if (f == null) { toast("文件已失效，重新解包"); return; }
                    String mime = "video/mp4";
                    try {
                        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                        mmr.setDataSource(f.getAbsolutePath());
                        String mt = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
                        if (mt != null && mt.startsWith("video/")) mime = mt;
                        mmr.release();
                    } catch (Throwable ignore) {}
                    Uri uri = Uri.parse(tjContentUriOf(f));
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(uri, mime);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    act.startActivity(intent);
                } catch (Throwable e) { toast("没有可用的视频播放器"); }
            }
        });
    }

    // ---------- 图夹：分块写入缓存 ----------
    @JavascriptInterface
    public boolean tjPutBegin(String name) {
        try {
            String n = strOf(name).trim();
            if (n.length() == 0 || n.contains("..") || n.contains("/") || n.contains("\\")) return false;
            File dir = tjCacheDir();
            if (!dir.exists()) dir.mkdirs();
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) if (f != null && f.getName().startsWith("pv_")) try { f.delete(); } catch (Throwable ignore) {}
            if (tjPutOut != null) try { tjPutOut.close(); } catch (Throwable ignore) {}
            tjPutOut = new FileOutputStream(new File(dir, n));
            tjPutId = n;
            return true;
        } catch (Throwable e) { return false; }
    }

    @JavascriptInterface
    public boolean tjPutChunk(String b64) {
        if (tjPutOut == null) return false;
        try { tjPutOut.write(Base64.decode(strOf(b64), Base64.DEFAULT)); return true; }
        catch (Throwable e) { try { tjPutOut.close(); } catch (Throwable ignore) {} tjPutOut = null; return false; }
    }

    @JavascriptInterface
    public String tjPutEnd(String name) {
        try {
            if (tjPutOut != null) { tjPutOut.flush(); tjPutOut.close(); }
        } catch (Throwable ignore) {}
        tjPutOut = null;
        String n = strOf(name).trim();
        if (n.length() == 0) n = strOf(tjPutId);
        tjPutId = null;
        return tjContentUriOf(tjFind(n));
    }

    @JavascriptInterface
    public void tjPutAbort() {
        tjPutId = null;
        try { if (tjPutOut != null) tjPutOut.close(); } catch (Throwable ignore) {}
        tjPutOut = null;
    }

    // ---------- 图夹：保存到相册 ----------
    @JavascriptInterface
    public void tjSaveCached(final String name, final String saveName) {
        new Thread(new Runnable() {
            @Override public void run() {
                String result = "fail:文件不存在";
                try {
                    File f = tjFind(name);
                    if (f == null) throw new Exception("file not found");
                    byte[] data = readAll(new FileInputStream(f));
                    String fname = strOf(saveName);
                    if (fname.length() == 0) fname = f.getName();
                    String lower = fname.toLowerCase(Locale.ROOT);
                    String mime = "application/octet-stream";
                    if (lower.endsWith(".png")) mime = "image/png";
                    else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) mime = "image/jpeg";
                    else if (lower.endsWith(".gif")) mime = "image/gif";
                    else if (lower.endsWith(".webp")) mime = "image/webp";
                    else if (lower.endsWith(".mp4")) mime = "video/mp4";
                    result = saveBytesToGallery(data, mime, fname);
                } catch (Throwable e) { result = "fail:" + strOf(e.getMessage()); }
                js("window.onTjSaved&&window.onTjSaved(" + q(result) + ")");
            }
        }).start();
    }

    @JavascriptInterface
    public void saveTjFile(final String dataUrl, final String name, final String mime) {
        new Thread(new Runnable() {
            @Override public void run() {
                String result = "fail:保存失败";
                try {
                    String s = strOf(dataUrl);
                    String b64 = s.contains("base64,") ? s.substring(s.indexOf("base64,") + 7) : s;
                    byte[] data = Base64.decode(b64, Base64.DEFAULT);
                    String fname = strOf(name);
                    if (fname.length() == 0) fname = "图夹文件";
                    result = saveBytesToGallery(data, strOf(mime), fname);
                } catch (Throwable e) { result = "fail:" + strOf(e.getMessage()); }
                js("window.onTjSaved&&window.onTjSaved(" + q(result) + ")");
            }
        }).start();
    }

    // ---------- 图夹：分享缓存文件（复制到 cache/share 后调起系统分享） ----------
    @JavascriptInterface
    public void tjShareCached(final String name, final String displayName) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    File f = tjFind(name);
                    if (f == null) { toast("文件已失效，重新解包"); return; }
                    String fname = strOf(displayName);
                    if (fname.length() == 0) fname = f.getName();
                    fname = fname.replaceAll("[\\\\/:*?\"<>|]", "_");
                    String lower = fname.toLowerCase(Locale.ROOT);
                    String mime = "application/octet-stream";
                    if (lower.endsWith(".png")) mime = "image/png";
                    else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) mime = "image/jpeg";
                    else if (lower.endsWith(".gif")) mime = "image/gif";
                    else if (lower.endsWith(".webp")) mime = "image/webp";
                    else if (lower.endsWith(".mp4")) mime = "video/mp4";
                    else if (lower.endsWith(".webm")) mime = "video/webm";
                    else if (lower.endsWith(".mov")) mime = "video/quicktime";
                    File dir = new File(act.getCacheDir(), "share");
                    if (!dir.exists()) dir.mkdirs();
                    File[] old = dir.listFiles();
                    if (old != null) for (File o : old) { try { o.delete(); } catch (Throwable ignore) {} }
                    File out = new File(dir, fname);
                    FileInputStream in = new FileInputStream(f);
                    FileOutputStream os = new FileOutputStream(out);
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                    } finally {
                        try { in.close(); } catch (Throwable ignore) {}
                        try { os.close(); } catch (Throwable ignore) {}
                    }
                    Uri uri = androidx.core.content.FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", out);
                    Intent si = new Intent(Intent.ACTION_SEND);
                    si.setType(mime);
                    si.putExtra(Intent.EXTRA_STREAM, uri);
                    si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    act.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            try { act.startActivity(Intent.createChooser(si, "分享文件")); }
                            catch (Throwable e) { toast("没有可用的分享应用"); }
                        }
                    });
                } catch (Throwable e) {
                    toast("分享失败");
                }
            }
        }).start();
    }
}
