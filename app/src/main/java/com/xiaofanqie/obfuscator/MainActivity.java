package com.xiaofanqie.obfuscator;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.MediaController;
import android.widget.VideoView;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;
import org.json.JSONArray;

public class MainActivity extends Activity {

    private static final String TAG = "XFQ";
    private static final int REQ_PICK_IMAGE = 1001;
    private static final int REQ_PICK_MULTI = 1002;
    private static final int REQ_PICK_VIDEO = 1003;
    private static final int REQ_PICK_IMPORT_ZIP = 1004;
    static final int REQ_PICK_BQB = 1006;
    private static final int REQ_PERM_SAVE_VIDEO = 2002;

    private WebView web;
    private ExtBridge ext;
    private volatile boolean extOpen = false;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean fromNativePick = false;
    private boolean fromNativeMultiPick = false;

    // ===== WebView 视频原生全屏（响应 <video controls> 的全屏按钮） =====
    private FrameLayout videoFullWrap = null;
    private View videoFullView = null;
    private WebChromeClient.CustomViewCallback videoFullCb = null;
    private int baseUiFlags = 0;

    // 批量原图缓存：只保留文件引用，不把大图常驻内存
    private File batchDir;
    private int batchSeq = 0;
    private static final int BATCH_MAX = 50;          // 与页面 BATCH_MAX 一致：一次最多保留 50 张
    // 画质：取消旧的 3200px + JPEG95 有损通道，按原图分辨率无损处理（安全上限 5200px / 2100 万像素）
    static final int IMAGE_MAX_SIDE = 5200;
    static final int IMAGE_MAX_PIXELS = 21000000;
    private static final int IMAGE_DECODE_CAP = 6000; // 采样解码上限：超大原图先采样解码，避免整张进内存
    private static final int SINGLE_PREVIEW_SIDE = 3200; // 页面显示/放大预览尺寸
    private static final int SINGLE_HIST_PNG_SIDE = 2400; // 单图历史记录无损快照尺寸
    private static final int BATCH_HIST_PNG_SIDE = 1800; // 批量历史记录无损快照尺寸
    private final Map<Integer, int[]> batchMeta = new java.util.concurrent.ConcurrentHashMap<>(); // idx -> {w, h, hasOut}
    private final Object batchLock = new Object();
    private int batchGen = 0;                         // 每次清空自增：后台导入发现代次变化立即中止
    private final ExecutorService batchExec = Executors.newSingleThreadExecutor(); // 后台串行导入，避免主线程 ANR/卡死
    private final ExecutorService batchSaveExec = Executors.newSingleThreadExecutor(); // 批量保存串行后台执行，避免主线程卡顿/OOM
    private boolean batchAppendNext = false;          // 本次唤起选择器是否为「+ 添加」追加模式

    // ===== 单图原图分辨率原生处理（v5.10.15 原始像素缓存，保存/分享时再编码全尺寸 PNG） =====
    private File singleDir;
    private final Object singleLock = new Object();
    private final ExecutorService singleExec = Executors.newSingleThreadExecutor();
    private int singleGen = 0;                        // 每次重新选图/清空自增，旧任务作废
    private boolean singleHasOut = false;             // 当前是否有处理结果（0_out.raw）
    private int singleW = 0, singleH = 0;
    private String singleName = "相册图片";

    // ===== 视频混淆 =====
    private final ExecutorService videoExec = Executors.newSingleThreadExecutor();
    private volatile boolean videoBusy = false;
    private final AtomicBoolean videoCancel = new AtomicBoolean(false);
    private volatile String videoInputPath = null;
    private volatile String videoInputName = "";
    private String pendingSaveVideoPath = null;

    // ===== 在线更新 =====
    private static final String PREFS_NAME = "xfq_update_prefs";
    private static final String KEY_UPDATE_URL = "update_url";
    private static final int REQ_INSTALL_UNKNOWN = 2001;
    private final ExecutorService netExec = Executors.newSingleThreadExecutor();
    private volatile boolean downloading = false; // 防止重复下载
    private File pendingInstallApk = null; // 等待"安装未知应用"授权后安装的 APK
    private JSONObject lastUpdateInfo = null; // 最近一次解析到的更新信息（含期望大小/摘要）
    private volatile boolean histOpen = false; // 历史记录二级页是否打开
    private volatile boolean lbOpen = false;   // 通用图片放大查看器是否打开

    // ===== 历史记录导入（读取 ZIP 备份）=====
    private ZipFile importZipFile = null;
    private InputStream importEntryStream = null;
    private String importEntryName = null;
    private long importEntryOffset = 0;

    // ===== 页面热更新（无需重装 APK）=====
    // 用 loadDataWithBaseURL 加载缓存页面，baseUrl 固定为 file:///android_asset/index.html，
    // 使页面的 origin 与内置页一致，IndexedDB 历史数据安全；原生桥接正常注入，脚本正常执行。
    private static final String PAGE_BASE_URL = "file:///android_asset/";
    private static final String PREF_PAGE_VERSION = "page_version"; // 本地已应用的页面版本
    private static final String PREF_PAGE_CHANGELOG = "page_changelog"; // 最近一次界面更新内容
    private static final String PAGE_FILE = "index_cached.html";     // 本地缓存页面文件名
    private static final int BUILTIN_PAGE_VERSION = 70;              // 内置页面版本（v5.9.8 内置 v70：顶部留出通知栏、固定槽位等）


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        setContentView(web);

        // 沉浸式状态栏：让橙色 header 延伸到状态栏后面，前端再按状态栏高度预留顶部空间
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            baseUiFlags = decor.getSystemUiVisibility();
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setDomStorageEnabled(true);
        // 禁止 WebView 自带的双指 / 双击页面缩放；图夹大图查看器内部由网页自己的触摸逻辑缩放
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            // 页面为本地打包资源，关闭跨文件 URL / 跨域访问，收缩文件域权限；
            // 本地素材与 file:// 视频仍通过 AllowFileAccess 加载。
            s.setAllowFileAccessFromFileURLs(false);
            s.setAllowUniversalAccessFromFileURLs(false);
        }

        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView wv, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                fromNativePick = false;
                fromNativeMultiPick = false;
                // 兼容图夹的多选与任意类型文件选择
                boolean multi = params != null && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                String type = "*/*";
                if (params != null) {
                    String[] acc = params.getAcceptTypes();
                    if (acc != null && acc.length > 0 && acc[0] != null) {
                        String a = acc[0].trim().toLowerCase();
                        if (a.startsWith("image/")) type = "image/*";
                        else if (a.startsWith("video/")) type = "video/*";
                    }
                }
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType(type);
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multi);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(Intent.createChooser(intent, "选择文件"), REQ_PICK_IMAGE);
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }

            // 接通 HTML5 <video controls> 自带的全屏按钮：点右下角全屏图标即进入真全屏
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                showVideoFull(view, callback);
            }

            @Override
            public void onShowCustomView(View view, int requestedOrientation, CustomViewCallback callback) {
                showVideoFull(view, callback);
            }

            @Override
            public void onHideCustomView() {
                hideVideoFull();
            }
        });
        ext = new ExtBridge(this, web);
        web.addJavascriptInterface(new JsBridge(), "Android");
        loadPage();
    }

    // ===== WebView 原生视频全屏（HTML5 <video> 右下角全屏按钮触发） =====
    private void showVideoFull(View view, WebChromeClient.CustomViewCallback cb) {
        try {
            if (videoFullView != null) {
                // 已有全屏视图时，直接忽略新的请求并告知隐藏，避免叠加
                if (cb != null) cb.onCustomViewHidden();
                return;
            }
            videoFullView = view;
            videoFullCb = cb;
            if (videoFullWrap == null) {
                videoFullWrap = new FrameLayout(this);
                videoFullWrap.setBackgroundColor(Color.BLACK);
                ViewGroup decor = (ViewGroup) getWindow().getDecorView();
                decor.addView(videoFullWrap, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            }
            videoFullWrap.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            videoFullWrap.setVisibility(View.VISIBLE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
            callJs("window.__onNativeVideoFull && window.__onNativeVideoFull(true)");
        } catch (Throwable e) {
            Log.e(TAG, "showVideoFull", e);
        }
    }

    private void hideVideoFull() {
        View view = videoFullView;
        WebChromeClient.CustomViewCallback cb = videoFullCb;
        videoFullView = null;
        videoFullCb = null;
        try {
            if (view != null && videoFullWrap != null) videoFullWrap.removeView(view);
            if (videoFullWrap != null) videoFullWrap.setVisibility(View.GONE);
        } catch (Throwable e) {
            Log.e(TAG, "hideVideoFull remove", e);
        }
        if (cb != null) {
            try { cb.onCustomViewHidden(); } catch (Throwable ignore) {}
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().getDecorView().setSystemUiVisibility(baseUiFlags);
        }
        callJs("window.__onNativeVideoFull && window.__onNativeVideoFull(false)");
    }

    // 启动/重启时选择加载源：有热更新缓存则加载缓存页，否则用内置页
    private void loadPage() {
        try {
            File cached = new File(getFilesDir(), PAGE_FILE);
            if (cached.exists() && cached.length() > 100) {
                String html = readFileAsString(cached);
                if (html != null && html.length() > 100) {
                    web.loadDataWithBaseURL(PAGE_BASE_URL + "index.html", html, "text/html", "UTF-8", null);
                    return;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "loadPage cached", e);
        }
        web.loadUrl("file:///android_asset/index.html");
    }

    // 打开表情包/图夹扩展页（基于四叶草 clover-app 前端，注入入口模式）
    // 注意：@JavascriptInterface 方法运行在 JavaBridge 后台线程，WebView 的操作必须切回 UI 线程，
    // 否则会抛 "A WebView method was called on thread 'JavaBridge'"，表现为点击后提示扩展页加载失败。
    void openExtPage(final String mode) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    InputStream is = getAssets().open("ext.html");
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384]; int n;
                    while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                    is.close();
                    String html = new String(bos.toByteArray(), "UTF-8").replace("__EXT_MODE__", mode == null ? "bq" : mode);
                    // 写入私有目录后用 file:// 加载（与四叶草原版一致，避免大页面 loadData 的 origin/缓存问题）
                    File out = new File(getFilesDir(), "ext_page.html");
                    FileOutputStream fos = new FileOutputStream(out);
                    try { fos.write(html.getBytes("UTF-8")); } finally { fos.close(); }
                    extOpen = true;
                    web.loadUrl("file://" + out.getAbsolutePath());
                } catch (Exception e) {
                    Log.e(TAG, "openExtPage", e);
                    extOpen = false;
                    Toast.makeText(MainActivity.this, "扩展页加载失败：" + errMsg(e), Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    // 从扩展页返回小番茄主页面
    void loadMainPage() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                extOpen = false;
                loadPage();
            }
        });
    }

    private static String readFileAsString(File f) {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        } finally {
            if (fis != null) try { fis.close(); } catch (Exception ignore) {}
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        // ===== 表情包/图夹：选择图片或视频 =====
        if (requestCode == REQ_PICK_BQB) {
            Uri u = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            if (ext != null) ext.onBqbPicked(u);
            return;
        }

        // ===== 在线更新：从"安装未知应用"设置页返回 =====
        if (requestCode == REQ_INSTALL_UNKNOWN) {
            boolean canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    || getPackageManager().canRequestPackageInstalls();
            if (canInstall && pendingInstallApk != null) {
                doInstall(pendingInstallApk);
            } else if (!canInstall) {
                Toast.makeText(this, "未授权安装，无法更新", Toast.LENGTH_LONG).show();
            }
            pendingInstallApk = null;
            return;
        }

        // ===== 视频：选择视频后复制到缓存并读取元数据 =====
        if (requestCode == REQ_PICK_VIDEO) {
            Uri pickedVideo = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            if (pickedVideo == null) {
                callJs("window.onVideoPicked && window.onVideoPicked("
                        + jsString("{\"ok\":false,\"error\":\"未选择视频\"}") + ")");
                return;
            }
            handlePickedVideo(pickedVideo);
            return;
        }

        // ===== 批量多选：原图原样缓存为文件，JS 只收缩略图 =====
        // 解码/缩放/写 PNG 全部放到后台线程逐张做：主线程只负责接收结果并更新进度。
        // 这样即使一次选几十张高像素照片，也不会因主线程长时间阻塞触发 ANR 或整图解码 OOM 闪退。
        if (requestCode == REQ_PICK_MULTI) {
            fromNativeMultiPick = false;
            final boolean appendMode = batchAppendNext;
            batchAppendNext = false;
            if (resultCode != RESULT_OK || data == null) {
                callJs("window.onNativePickMultiDone && window.onNativePickMultiDone(0,0)");
                return;
            }
            final List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (batchDir == null) {
                batchDir = new File(getCacheDir(), "batch");
            }
            batchDir.mkdirs();
            final int total = uris.size();
            try {
                batchExec.execute(new Runnable() {
                    @Override public void run() {
                        importBatchUris(uris, total, appendMode);
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "批量导入任务提交失败", e);
                callJs("window.onNativePickMultiDone && window.onNativePickMultiDone(" + total + ",0,0)");
            }
            return;
        }

        // ===== 历史记录导入：选择 ZIP 备份文件，解析清单与条目列表回传 JS =====
        if (requestCode == REQ_PICK_IMPORT_ZIP) {
            Uri uri = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            if (uri == null) {
                callJs("window.onImportPicked && window.onImportPicked(" + jsString("{\"ok\":false,\"msg\":\"未选择文件\"}") + ")");
                return;
            }
            netExec.execute(new Runnable() {
                @Override public void run() {
                    JSONObject res = new JSONObject();
                    try {
                        closeImportZip();
                        File tmp = new File(getCacheDir(), "xfq_import.zip");
                        InputStream in = getContentResolver().openInputStream(uri);
                        if (in == null) throw new Exception("无法读取所选文件");
                        FileOutputStream fos = new FileOutputStream(tmp);
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                        fos.close();
                        in.close();
                        importZipFile = new ZipFile(tmp);
                        JSONArray files = new JSONArray();
                        String manifest = null;
                        Enumeration<? extends java.util.zip.ZipEntry> en = importZipFile.entries();
                        while (en.hasMoreElements()) {
                            java.util.zip.ZipEntry e = en.nextElement();
                            if (e.isDirectory()) continue;
                            String nm = e.getName();
                            if (nm.equals("manifest.json")) {
                                InputStream mis = importZipFile.getInputStream(e);
                                ByteArrayOutputStream mb = new ByteArrayOutputStream();
                                while ((n = mis.read(buf)) > 0) mb.write(buf, 0, n);
                                mis.close();
                                manifest = new String(mb.toByteArray(), StandardCharsets.UTF_8);
                            } else {
                                JSONObject fo = new JSONObject();
                                fo.put("name", nm);
                                fo.put("size", e.getSize());
                                files.put(fo);
                            }
                        }
                        res.put("ok", true);
                        res.put("files", files);
                        if (manifest != null) res.put("manifest", manifest);
                    } catch (Exception e) {
                        Log.e(TAG, "import zip", e);
                        closeImportZip();
                        try {
                            res.put("ok", false);
                            res.put("msg", safe(e.getMessage()));
                        } catch (Exception ignore) {}
                    }
                    final String json = res.toString();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            callJs("window.onImportPicked && window.onImportPicked(" + jsString(json) + ")");
                        }
                    });
                }
            });
            return;
        }

        if (requestCode != REQ_PICK_IMAGE) return;
        Uri picked = (resultCode == RESULT_OK && data != null) ? data.getData() : null;

        if (fromNativePick) {
            fromNativePick = false;
            if (picked != null) handleNativePick(picked);
            return;
        }

        if (filePathCallback == null) return;
        Uri[] results = null;
        if (resultCode == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null && clip.getItemCount() > 0) {
                results = new Uri[clip.getItemCount()];
                for (int i = 0; i < results.length; i++) results[i] = clip.getItemAt(i).getUri();
            } else if (data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
        }
        filePathCallback.onReceiveValue(results);
        filePathCallback = null;
    }

    // 单图：长边上限 3200px + JPEG 高质量（有透明通道用无损 PNG）。
    // 3200px 比旧版 2000px 清晰约 60%，且 dataURL 体积远小于原图 PNG，
    // 避免超大原图经字符串传入 WebView 时超出单次传参上限导致"读取图片失败"。
    private String uriToDataUrl(Uri uri) { return uriToDataUrl(uri, 3200); }

    /* ===== 相机照片 EXIF 方向：BitmapFactory 不会自动应用 EXIF Orientation =====
       竖拍照片多为「横向编码像素 + EXIF Orientation=6/8」，若不按 EXIF 旋转，竖图会以横向
       （宽高颠倒）进入页面，混淆/还原后方向与比例都不对。这里解析 JPEG APP1 的 Orientation（1..8），
       解码缩放后按方向旋转/翻转，输出不再带 EXIF 的直立位图（宽高即显示方向的宽高）。 */
    private static int exifOrientationOf(InputStream is) {
        try {
            if (is == null) return 1;
            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[16384];
            int total = 0, n;
            while (total < 262144 && (n = is.read(buf)) > 0) { bos.write(buf, 0, n); total += n; }
            return exifOrientationOf(bos.toByteArray());
        } catch (Throwable e) { return 1; }
    }

    private static int exifOrientationOf(byte[] b) {
        try {
            int len = b == null ? 0 : b.length;
            if (len < 4 || (b[0] & 0xff) != 0xFF || (b[1] & 0xff) != 0xD8) return 1;
            int i = 2;
            while (i + 4 <= len) {
                if ((b[i] & 0xff) != 0xFF) return 1;
                int marker = b[i + 1] & 0xff;
                if (marker == 0xFF) { i++; continue; }
                if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) { i += 2; continue; }
                if (marker == 0xDA || marker == 0xD9) return 1; // 到图像数据/结束，后面不会再有 APP1
                int segLen = ((b[i + 2] & 0xff) << 8) | (b[i + 3] & 0xff);
                if (segLen < 2 || i + 2 + segLen > len) return 1;
                if (marker == 0xE1 && segLen > 8 && b[i + 4] == 'E' && b[i + 5] == 'x' && b[i + 6] == 'i' && b[i + 7] == 'f'
                        && b[i + 8] == 0 && b[i + 9] == 0) {
                    int tiff = i + 10, end = i + 2 + segLen;
                    if (tiff + 8 > end) return 1;
                    boolean le = b[tiff] == 'I' && b[tiff + 1] == 'I';
                    boolean be = b[tiff] == 'M' && b[tiff + 1] == 'M';
                    if (!le && !be) return 1;
                    int ifd = le
                            ? ((b[tiff + 4] & 0xff) | ((b[tiff + 5] & 0xff) << 8) | ((b[tiff + 6] & 0xff) << 16) | ((b[tiff + 7] & 0xff) << 24))
                            : (((b[tiff + 4] & 0xff) << 24) | ((b[tiff + 5] & 0xff) << 16) | ((b[tiff + 6] & 0xff) << 8) | (b[tiff + 7] & 0xff));
                    int p = tiff + ifd;
                    if (ifd <= 0 || p + 2 > end) return 1;
                    int count = le ? ((b[p] & 0xff) | ((b[p + 1] & 0xff) << 8)) : (((b[p] & 0xff) << 8) | (b[p + 1] & 0xff));
                    p += 2;
                    for (int k = 0; k < count && p + 12 <= end; k++, p += 12) {
                        int tag = le ? ((b[p] & 0xff) | ((b[p + 1] & 0xff) << 8)) : (((b[p] & 0xff) << 8) | (b[p + 1] & 0xff));
                        if (tag == 0x0112) {
                            int val = le ? ((b[p + 8] & 0xff) | ((b[p + 9] & 0xff) << 8)) : (((b[p + 8] & 0xff) << 8) | (b[p + 9] & 0xff));
                            return (val >= 1 && val <= 8) ? val : 1;
                        }
                    }
                    return 1;
                }
                i += 2 + segLen;
            }
        } catch (Throwable ignore) {}
        return 1;
    }

    /* 按 EXIF Orientation 旋转/翻转位图；返回新位图（旧位图已回收）或原位图 */
    static Bitmap applyExifOrientation(Bitmap src, int orientation) {
        if (src == null || orientation <= 1 || orientation > 8) return src;
        try {
            Matrix m = new Matrix();
            switch (orientation) {
                case 2: m.setScale(-1f, 1f); break;
                case 3: m.setRotate(180f); break;
                case 4: m.setScale(1f, -1f); break;
                case 5: m.setRotate(90f); m.postScale(-1f, 1f); break;
                case 6: m.setRotate(90f); break;
                case 7: m.setRotate(-90f); m.postScale(-1f, 1f); break;
                case 8: m.setRotate(-90f); break;
                default: return src;
            }
            Bitmap r = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (r != null && r != src) { src.recycle(); return r; }
        } catch (Throwable ignore) {}
        return src;
    }

    private int exifOrientationOfUri(Uri uri) {
        InputStream ex = null;
        try {
            ex = getContentResolver().openInputStream(uri);
            return exifOrientationOf(ex);
        } catch (Throwable e) {
            return 1;
        } finally {
            if (ex != null) try { ex.close(); } catch (Exception ignored) {}
        }
    }

    private String uriToDataUrl(Uri uri, int max) {
        InputStream is = null;
        try {
            int orient = exifOrientationOfUri(uri);
            is = getContentResolver().openInputStream(uri);
            Bitmap bmp = BitmapFactory.decodeStream(is);
            if (bmp == null) return null;
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (w > max || h > max) {
                float sc = Math.min((float) max / w, (float) max / h);
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.round(w * sc), Math.round(h * sc), true);
                if (scaled != bmp) bmp.recycle();
                bmp = scaled;
            }
            bmp = applyExifOrientation(bmp, orient);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            String mime;
            if (!bmp.hasAlpha() && bmp.compress(Bitmap.CompressFormat.JPEG, 95, bos)) {
                mime = "jpeg";
            } else {
                bos.reset();
                bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
                mime = "png";
            }
            byte[] data = bos.toByteArray();
            bmp.recycle();
            return "data:image/" + mime + ";base64," + Base64.encodeToString(data, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e(TAG, "uriToDataUrl", e);
            return null;
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignored) {}
        }
    }

    /* ===== 单图原图分辨率通道 =====
       旧通道把原图压到 3200px + JPEG95 再塞进 WebView dataURL，混淆/还原各走一次就会二次有损变糊。
       新通道：原生按原图分辨率解码（最高 5200px / 2100 万像素）→ 无损 PNG 缓存 → 原生置换 → 全尺寸 PNG 保存/分享；
       页面只拿缩小预览图，不再经过大 dataURL。旧缓存页面没有 onNativeSinglePick 时自动回退旧通道。 */
    private void handleNativePick(final Uri picked) {
        try {
            web.evaluateJavascript("(typeof window.onNativeSinglePick==='function')", new ValueCallback<String>() {
                @Override public void onReceiveValue(String value) {
                    boolean hasNew = value != null && value.contains("true");
                    if (hasNew) {
                        pickSingleNative(picked);
                    } else {
                        // 兼容升级 APK 后尚未热更新到新页面的情况
                        String dataUrl = uriToDataUrl(picked);
                        if (dataUrl != null && web != null) {
                            web.evaluateJavascript("window.onNativePick && window.onNativePick(" + jsString(dataUrl) + ")", null);
                        } else {
                            Toast.makeText(MainActivity.this, "读取图片失败", Toast.LENGTH_SHORT).show();
                        }
                    }
                }
            });
        } catch (Throwable e) {
            Log.e(TAG, "handleNativePick", e);
            Toast.makeText(this, "读取图片失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void deleteSingleOutFiles() {
        if (singleDir == null) return;
        String[] names = {"0_out.raw", "0_out.raw.tmp", "0_out.png", "0_out.png.tmp"};
        for (String n : names) {
            File f = new File(singleDir, n);
            if (f.exists()) f.delete();
        }
    }

    private void pickSingleNative(final Uri picked) {
        if (singleDir == null) singleDir = new File(getCacheDir(), "single");
        singleDir.mkdirs();
        final int gen;
        synchronized (singleLock) { gen = ++singleGen; }
        callJs("window.onNativeSinglePickStart && window.onNativeSinglePickStart()");
        singleExec.execute(new Runnable() {
            @Override public void run() {
                Bitmap bmp = null;
                int[] px = null;
                try {
                    bmp = decodeUriBitmap(picked, IMAGE_MAX_SIDE, IMAGE_MAX_PIXELS);
                    if (bmp == null) throw new Exception("图片解码失败");
                    final int w = bmp.getWidth(), h = bmp.getHeight();
                    if (w <= 0 || h <= 0) throw new Exception("图片尺寸异常");
                    final String name = displayNameOf(picked, "相册图片");

                    // 只保留一份像素缓存：写入原始 ARGB，不再整张压 PNG
                    px = new int[w * h];
                    bmp.getPixels(px, 0, w, 0, 0, w, h);
                    bmp.recycle(); bmp = null;

                    File tmp = new File(singleDir, "0.raw.tmp");
                    writeRawPixels(tmp, px, w, h);
                    if (tmp.length() < 12) { tmp.delete(); throw new Exception("写入原图缓存失败"); }
                    String prev = pixelsScaledDataUrl(px, w, h, SINGLE_PREVIEW_SIDE, false, 95);
                    px = null;
                    if (prev == null || prev.isEmpty()) { tmp.delete(); throw new Exception("预览生成失败"); }

                    File dst = new File(singleDir, "0.raw");
                    synchronized (singleLock) {
                        if (gen != singleGen) { tmp.delete(); return; }
                        deleteSingleOutFiles();
                        File oldLegacy = new File(singleDir, "0.img");
                        if (oldLegacy.exists()) oldLegacy.delete();
                        if (!tmp.renameTo(dst)) {
                            if (dst.exists()) dst.delete();
                            if (!copyFile(tmp, dst)) { tmp.delete(); throw new Exception("写入原图缓存失败"); }
                            tmp.delete();
                        }
                        singleHasOut = false;
                        singleW = w;
                        singleH = h;
                        singleName = name;
                    }
                    JSONObject o = new JSONObject();
                    o.put("ok", true);
                    o.put("prev", prev);
                    o.put("w", w);
                    o.put("h", h);
                    o.put("name", name);
                    final String json = o.toString();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (web != null) web.evaluateJavascript("window.onNativeSinglePick && window.onNativeSinglePick(" + json + ")", null);
                        }
                    });
                } catch (Throwable e) {
                    Log.e(TAG, "pickSingleNative", e);
                    String msg = e.getMessage();
                    if (e instanceof OutOfMemoryError || (msg != null && msg.toLowerCase().contains("out of memory"))) msg = "内存不足，图片过大";
                    if (msg == null || msg.trim().isEmpty()) msg = "读取图片失败";
                    try {
                        JSONObject o = new JSONObject();
                        o.put("ok", false);
                        o.put("msg", msg);
                        final String json = o.toString();
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (web != null) web.evaluateJavascript("window.onNativeSinglePick && window.onNativeSinglePick(" + json + ")", null);
                            }
                        });
                    } catch (Exception ignore) {}
                } finally {
                    if (bmp != null && !bmp.isRecycled()) { try { bmp.recycle(); } catch (Throwable ignore) {} }
                    px = null;
                }
            }
        });
    }

    private String displayNameOf(Uri uri, String fallback) {
        android.database.Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
        } catch (Throwable ignore) {}
        finally {
            if (c != null) try { c.close(); } catch (Throwable ignore) {}
        }
        return fallback;
    }

    // 按长边/总像素上限采样解码原图，应用 EXIF 方向；不重编码，返回可继续处理的位图
    private Bitmap decodeUriBitmap(Uri uri, int maxSide, int maxPixels) {
        InputStream is = null;
        Bitmap work = null;
        try {
            int orient = exifOrientationOfUri(uri);
            int bw = 0, bh = 0;
            try {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                is = getContentResolver().openInputStream(uri);
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, bounds);
                bw = bounds.outWidth; bh = bounds.outHeight;
            } finally {
                if (is != null) { try { is.close(); } catch (Exception ignored) {} is = null; }
            }
            if (bw <= 0 || bh <= 0) return null;

            int sample = 1;
            while (sample < 64 && ((bw / sample) > IMAGE_DECODE_CAP || (bh / sample) > IMAGE_DECODE_CAP)) sample *= 2;
            for (int attempt = 0; attempt < 3 && work == null; attempt++) {
                try {
                    BitmapFactory.Options opt = new BitmapFactory.Options();
                    opt.inSampleSize = sample;
                    is = getContentResolver().openInputStream(uri);
                    if (is == null) return null;
                    work = BitmapFactory.decodeStream(is, null, opt);
                } catch (OutOfMemoryError oom) {
                    work = null;
                    System.gc();
                } catch (Throwable e) {
                    Log.e(TAG, "decodeUriBitmap decode", e);
                    work = null;
                } finally {
                    if (is != null) { try { is.close(); } catch (Exception ignored) {} is = null; }
                }
                if (work == null && attempt < 2) sample *= 2;
            }
            if (work == null) return null;

            int w = work.getWidth(), h = work.getHeight();
            if (w <= 0 || h <= 0) { work.recycle(); return null; }
            double sc = 1.0;
            if (maxSide > 0 && Math.max(w, h) > maxSide) sc = Math.min(sc, (double) maxSide / Math.max(w, h));
            if (maxPixels > 0 && (long) w * h > (long) maxPixels) sc = Math.min(sc, Math.sqrt((double) maxPixels / ((double) w * h)));
            if (sc < 0.999) {
                int nw = Math.max(1, (int) Math.round(w * sc)), nh = Math.max(1, (int) Math.round(h * sc));
                try {
                    Bitmap scaled = Bitmap.createScaledBitmap(work, nw, nh, true);
                    if (scaled != null && scaled != work) { work.recycle(); work = scaled; }
                } catch (OutOfMemoryError oom) {
                    System.gc();
                }
            }
            work = applyExifOrientation(work, orient);
            return work;
        } catch (Throwable e) {
            Log.e(TAG, "decodeUriBitmap", e);
            if (work != null && !work.isRecycled()) { try { work.recycle(); } catch (Throwable ignore) {} }
            return null;
        }
    }

    // 从本地缓存文件按与 decodeUriBitmap 相同规则解码（采样上限 + EXIF 方向）
    private Bitmap decodeFileBitmap(File file, int maxSide, int maxPixels) {
        InputStream is = null;
        Bitmap work = null;
        try {
            if (file == null || !file.exists()) return null;
            int orient = 1;
            try { is = new FileInputStream(file); orient = exifOrientationOf(is); }
            catch (Throwable ignore) {}
            finally { if (is != null) { try { is.close(); } catch (Exception ignored) {} is = null; } }

            int bw = 0, bh = 0;
            try {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                is = new FileInputStream(file);
                BitmapFactory.decodeStream(is, null, bounds);
                bw = bounds.outWidth; bh = bounds.outHeight;
            } finally {
                if (is != null) { try { is.close(); } catch (Exception ignored) {} is = null; }
            }
            if (bw <= 0 || bh <= 0) return null;

            int sample = 1;
            while (sample < 64 && ((bw / sample) > IMAGE_DECODE_CAP || (bh / sample) > IMAGE_DECODE_CAP)) sample *= 2;
            for (int attempt = 0; attempt < 3 && work == null; attempt++) {
                try {
                    BitmapFactory.Options opt = new BitmapFactory.Options();
                    opt.inSampleSize = sample;
                    is = new FileInputStream(file);
                    work = BitmapFactory.decodeStream(is, null, opt);
                } catch (OutOfMemoryError oom) {
                    work = null;
                    System.gc();
                } catch (Throwable e) {
                    Log.e(TAG, "decodeFileBitmap decode", e);
                    work = null;
                } finally {
                    if (is != null) { try { is.close(); } catch (Exception ignored) {} is = null; }
                }
                if (work == null && attempt < 2) sample *= 2;
            }
            if (work == null) return null;

            int w = work.getWidth(), h = work.getHeight();
            if (w <= 0 || h <= 0) { work.recycle(); return null; }
            double sc = 1.0;
            if (maxSide > 0 && Math.max(w, h) > maxSide) sc = Math.min(sc, (double) maxSide / Math.max(w, h));
            if (maxPixels > 0 && (long) w * h > (long) maxPixels) sc = Math.min(sc, Math.sqrt((double) maxPixels / ((double) w * h)));
            if (sc < 0.999) {
                int nw = Math.max(1, (int) Math.round(w * sc)), nh = Math.max(1, (int) Math.round(h * sc));
                try {
                    Bitmap scaled = Bitmap.createScaledBitmap(work, nw, nh, true);
                    if (scaled != null && scaled != work) { work.recycle(); work = scaled; }
                } catch (OutOfMemoryError oom) { System.gc(); }
            }
            work = applyExifOrientation(work, orient);
            return work;
        } catch (Throwable e) {
            Log.e(TAG, "decodeFileBitmap", e);
            if (work != null && !work.isRecycled()) { try { work.recycle(); } catch (Throwable ignore) {} }
            return null;
        } finally {
            if (is != null) { try { is.close(); } catch (Exception ignored) {} }
        }
    }

    // 生成缩放后的 dataURL 预览（png=true 强制无损 PNG；否则有透明通道用 PNG，照片用高质量 JPEG）
    private static String bitmapScaledDataUrl(Bitmap src, int maxSide, boolean forcePng, int quality) {
        Bitmap t = null;
        try {
            if (src == null) return "";
            int w = src.getWidth(), h = src.getHeight();
            if (w <= 0 || h <= 0) return "";
            double sc = 1.0;
            if (maxSide > 0 && Math.max(w, h) > maxSide) sc = (double) maxSide / Math.max(w, h);
            t = src;
            if (sc < 0.999) {
                int nw = Math.max(1, (int) Math.round(w * sc)), nh = Math.max(1, (int) Math.round(h * sc));
                t = Bitmap.createScaledBitmap(src, nw, nh, true);
            }
            boolean png = forcePng || t.hasAlpha();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (png) t.compress(Bitmap.CompressFormat.PNG, 100, bos);
            else t.compress(Bitmap.CompressFormat.JPEG, Math.max(1, Math.min(100, quality)), bos);
            if (t != null && t != src && !t.isRecycled()) { try { t.recycle(); } catch (Throwable ignore) {} }
            t = null;
            return "data:image/" + (png ? "png" : "jpeg") + ";base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable e) {
            Log.e(TAG, "bitmapScaledDataUrl", e);
            if (t != null && t != src && !t.isRecycled()) { try { t.recycle(); } catch (Throwable ignore) {} }
            return "";
        }
    }

    // ===== 单图原始像素缓存（v5.10.15）：避免整张 PNG 反复编解码拖慢处理 =====
    private static final class RawPixels {
        int w, h;
        int[] px;
    }

    private static void writeRawPixels(File dst, int[] px, int w, int h) throws Exception {
        BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(dst), 128 * 1024);
        try {
            byte[] head = new byte[]{
                    (byte) w, (byte) (w >>> 8), (byte) (w >>> 16), (byte) (w >>> 24),
                    (byte) h, (byte) (h >>> 8), (byte) (h >>> 16), (byte) (h >>> 24)
            };
            bos.write(head);
            int n = w * h;
            byte[] buf = new byte[128 * 1024];
            int bi = 0;
            for (int i = 0; i < n; i++) {
                int v = px[i];
                buf[bi++] = (byte) v;
                buf[bi++] = (byte) (v >>> 8);
                buf[bi++] = (byte) (v >>> 16);
                buf[bi++] = (byte) (v >>> 24);
                if (bi == buf.length) { bos.write(buf, 0, bi); bi = 0; }
            }
            if (bi > 0) bos.write(buf, 0, bi);
            bos.flush();
        } finally {
            try { bos.close(); } catch (Exception ignore) {}
        }
    }

    private static RawPixels readRawPixels(File f) throws Exception {
        long len = f.length();
        if (len < 8) throw new Exception("图片缓存损坏");
        BufferedInputStream bis = new BufferedInputStream(new FileInputStream(f), 128 * 1024);
        try {
            byte[] head = new byte[8];
            int got = 0;
            while (got < 8) {
                int r = bis.read(head, got, 8 - got);
                if (r < 0) throw new Exception("图片缓存损坏");
                got += r;
            }
            int w = (head[0] & 0xff) | ((head[1] & 0xff) << 8) | ((head[2] & 0xff) << 16) | ((head[3] & 0xff) << 24);
            int h = (head[4] & 0xff) | ((head[5] & 0xff) << 8) | ((head[6] & 0xff) << 16) | ((head[7] & 0xff) << 24);
            long nLong = (long) w * h;
            if (w <= 0 || h <= 0 || nLong <= 0 || nLong > 50000000L || nLong * 4L + 8L != len) {
                throw new Exception("图片缓存损坏");
            }
            int n = (int) nLong;
            int[] px = new int[n];
            byte[] buf = new byte[128 * 1024];
            int idx = 0;
            while (idx < n) {
                int bytesWant = (int) Math.min((long) buf.length, (long) (n - idx) * 4L);
                int bytesGot = 0;
                while (bytesGot < bytesWant) {
                    int r = bis.read(buf, bytesGot, bytesWant - bytesGot);
                    if (r < 0) throw new Exception("图片缓存损坏");
                    bytesGot += r;
                }
                int cnt = bytesGot / 4;
                for (int i = 0, b = 0; i < cnt; i++, b += 4) {
                    px[idx + i] = (buf[b] & 0xff) | ((buf[b + 1] & 0xff) << 8)
                            | ((buf[b + 2] & 0xff) << 16) | ((buf[b + 3] & 0xff) << 24);
                }
                idx += cnt;
            }
            RawPixels rp = new RawPixels();
            rp.w = w; rp.h = h; rp.px = px;
            return rp;
        } finally {
            try { bis.close(); } catch (Exception ignore) {}
        }
    }

    // 直接从像素数组生成缩放预览/历史快照：只建小图，不建全尺寸 Bitmap，也不写大 PNG
    private static String pixelsScaledDataUrl(int[] px, int w, int h, int maxSide, boolean forcePng, int quality) {
        Bitmap t = null;
        try {
            if (px == null || w <= 0 || h <= 0) return "";
            double sc = 1.0;
            if (maxSide > 0 && Math.max(w, h) > maxSide) sc = (double) maxSide / Math.max(w, h);
            int nw = Math.max(1, (int) Math.round(w * sc)), nh = Math.max(1, (int) Math.round(h * sc));
            boolean hasAlpha = false;
            int[] dst;
            if (nw == w && nh == h) {
                for (int i = 0, n = w * h; i < n; i++) {
                    if ((px[i] >>> 24) != 255) { hasAlpha = true; break; }
                }
                dst = px;
            } else {
                dst = new int[nw * nh];
                int[] colMap = new int[nw];
                for (int x = 0; x < nw; x++) {
                    int sx = (int) ((x + 0.5d) * w / nw);
                    if (sx >= w) sx = w - 1;
                    colMap[x] = sx;
                }
                int row = 0;
                for (int y = 0; y < nh; y++) {
                    int sy = (int) ((y + 0.5d) * h / nh);
                    if (sy >= h) sy = h - 1;
                    int base = sy * w;
                    for (int x = 0; x < nw; x++) {
                        int v = px[base + colMap[x]];
                        if ((v >>> 24) != 255) hasAlpha = true;
                        dst[row++] = v;
                    }
                }
            }
            t = Bitmap.createBitmap(dst, nw, nh, Bitmap.Config.ARGB_8888);
            dst = null;
            t.setHasAlpha(hasAlpha);
            boolean png = forcePng || hasAlpha;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (png) t.compress(Bitmap.CompressFormat.PNG, 100, bos);
            else t.compress(Bitmap.CompressFormat.JPEG, Math.max(1, Math.min(100, quality)), bos);
            t.recycle(); t = null;
            return "data:image/" + (png ? "png" : "jpeg") + ";base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable e) {
            Log.e(TAG, "pixelsScaledDataUrl", e);
            if (t != null && !t.isRecycled()) { try { t.recycle(); } catch (Throwable ignore) {} }
            return "";
        }
    }

    private static Bitmap rawFileToBitmap(File f) throws Exception {
        RawPixels rp = readRawPixels(f);
        Bitmap bmp = Bitmap.createBitmap(rp.px, rp.w, rp.h, Bitmap.Config.ARGB_8888);
        rp.px = null;
        return bmp;
    }

    private static boolean copyFile(File src, File dst) {
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            return dst.length() > 0;
        } catch (Throwable e) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignore) {}
            if (out != null) try { out.close(); } catch (Exception ignore) {}
        }
    }

    // ===== 批量原图缓存工具 =====
    private boolean copyUriToFile(Uri uri, File dst) {
        InputStream is = null;
        FileOutputStream os = null;
        try {
            is = getContentResolver().openInputStream(uri);
            if (is == null) return false;
            os = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            os.flush();
            return dst.length() > 0;
        } catch (Exception e) {
            Log.e(TAG, "copyUriToFile", e);
            return false;
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignored) {}
            if (os != null) try { os.close(); } catch (Exception ignored) {}
        }
    }

    // 后台线程：逐张导入批量选中的图片，限制最多保留 BATCH_MAX 张，超出的直接跳过并回传忽略数量。
    private void importBatchUris(final List<Uri> uris, final int total, boolean appendMode) {
        int gen;
        synchronized (batchLock) { gen = batchGen; }
        if (batchDir == null) batchDir = new File(getCacheDir(), "batch");
        batchDir.mkdirs();
        int ok = 0, fail = 0, ignored = 0;
        for (Uri u : uris) {
            synchronized (batchLock) {
                if (gen != batchGen) return; // 期间被清空/重选，本轮作废
                if (batchMeta.size() >= BATCH_MAX) { ignored++; continue; }
            }
            int idx;
            synchronized (batchLock) {
                if (gen != batchGen) return;
                if (batchMeta.size() >= BATCH_MAX) { ignored++; continue; }
                idx = batchSeq++;
            }
            JSONObject info = decodeUriToCache(u, idx, gen);
            if (info == null) {
                synchronized (batchLock) {
                    if (gen == batchGen && batchSeq == idx + 1) batchSeq = idx; // 回退序号，避免空洞
                }
                synchronized (batchLock) {
                    if (gen != batchGen) return;
                }
                fail++;
                Log.w(TAG, "批量导入一张失败: " + u);
                continue;
            }
            try {
                final int w = info.getInt("w"), h = info.getInt("h");
                final String thumb = info.getString("thumb");
                synchronized (batchLock) {
                    if (gen != batchGen) return;
                    batchMeta.put(idx, new int[]{w, h, 0});
                }
                final String js = "window.onNativePickMultiOne && window.onNativePickMultiOne("
                        + idx + "," + jsString(thumb) + "," + w + "," + h + ")";
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        synchronized (batchLock) { if (gen != batchGen) return; }
                        try { if (web != null) web.evaluateJavascript(js, null); } catch (Throwable ignore) {}
                    }
                });
                ok++;
            } catch (Exception je) {
                synchronized (batchLock) {
                    if (gen == batchGen && batchSeq == idx + 1) batchSeq = idx;
                }
                fail++;
                Log.e(TAG, "批量导入回传失败", je);
            }
        }
        final int fOk = ok, fFail = fail, fIgnored = ignored, fTotal = total;
        runOnUiThread(new Runnable() {
            @Override public void run() {
                synchronized (batchLock) { if (gen != batchGen) return; } // 已清空/重选则不再回调
                try {
                    if (web != null) {
                        web.evaluateJavascript("window.onNativePickMultiDone && window.onNativePickMultiDone("
                                + fTotal + "," + fOk + "," + fFail + "," + fIgnored + ")", null);
                    }
                } catch (Throwable ignore) {}
            }
        });
    }

    private void deleteBatchOutFiles(int idx) {
        if (batchDir == null) return;
        String[] names = {idx + "_out.raw", idx + "_out.raw.tmp", idx + "_out.png", idx + "_out.png.tmp"};
        for (String n : names) {
            File f = new File(batchDir, n);
            if (f.exists()) f.delete();
        }
    }

    // 批量选图：v5.10.16 直接缓存原始文件字节（不整张解码 PNG/PNG 不重编码），加载更快、缓存更小；
    // 缩略图与处理时再按同一规则（采样上限 + EXIF）从缓存文件解码，保证像素置换精确。
    private JSONObject decodeUriToCache(Uri uri, int idx, int gen) {
        Bitmap work = null;
        File srcFile = new File(batchDir, idx + ".src");
        File tmpFile = new File(batchDir, idx + ".src.tmp");
        try {
            if (batchDir == null) return null;
            // 直接拷贝原始图片字节（不重编码），导入几乎无编码耗时
            if (tmpFile.exists()) tmpFile.delete();
            if (!copyUriToFile(uri, tmpFile)) { tmpFile.delete(); return null; }
            synchronized (batchLock) {
                if (gen != batchGen) { tmpFile.delete(); return null; }
            }
            if (srcFile.exists()) srcFile.delete();
            if (!tmpFile.renameTo(srcFile)) {
                if (!copyFile(tmpFile, srcFile)) { tmpFile.delete(); return null; }
                tmpFile.delete();
            }

            work = decodeFileBitmap(srcFile, IMAGE_MAX_SIDE, IMAGE_MAX_PIXELS);
            if (work == null) { srcFile.delete(); return null; }
            int w = work.getWidth(), h = work.getHeight();
            if (w <= 0 || h <= 0) { work.recycle(); srcFile.delete(); return null; }

            // 缩略图（160px）供网格显示
            Bitmap tb = null;
            String thumb;
            try {
                float ts = Math.min(1f, 160f / Math.max(w, h));
                int tw = Math.max(1, Math.round(w * ts)), th = Math.max(1, Math.round(h * ts));
                tb = Bitmap.createScaledBitmap(work, tw, th, true);
                ByteArrayOutputStream tbo = new ByteArrayOutputStream();
                tb.compress(Bitmap.CompressFormat.JPEG, 65, tbo);
                thumb = "data:image/jpeg;base64," + Base64.encodeToString(tbo.toByteArray(), Base64.NO_WRAP);
                tbo.close();
            } finally {
                if (tb != null && !tb.isRecycled()) { try { tb.recycle(); } catch (Throwable ignored) {} }
            }

            // 清理旧版缓存与旧结果，避免混用
            File legacy = new File(batchDir, idx + ".img");
            if (legacy.exists()) legacy.delete();
            File oldRaw = new File(batchDir, idx + ".raw");
            if (oldRaw.exists()) oldRaw.delete();
            deleteBatchOutFiles(idx);
            synchronized (batchLock) {
                if (gen != batchGen) { srcFile.delete(); return null; }
            }

            JSONObject o = new JSONObject();
            o.put("w", w); o.put("h", h); o.put("thumb", thumb);
            return o;
        } catch (Throwable e) {
            Log.e(TAG, "decodeUriToCache", e);
            return null;
        } finally {
            if (work != null && !work.isRecycled()) { try { work.recycle(); } catch (Throwable ignored) {} }
        }
    }

    private byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    private void writeAll(File f, byte[] bytes) throws Exception {
        FileOutputStream os = new FileOutputStream(f);
        os.write(bytes);
        os.flush();
        os.close();
    }

    // 文件字节直接转 dataURL，零解码零重编码（原图无损、内存省）
    private String fileToDataUrl(File f) {
        try {
            byte[] b = readAll(f);
            if (b.length < 2) return null;
            String mime;
            if ((b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8) mime = "image/jpeg";
            else if ((b[0] & 0xff) == 0x89 && (b[1] & 0xff) == 0x50) mime = "image/png";
            else if (b[0] == 'G' && b[1] == 'I') mime = "image/gif";
            else if (b.length > 11 && b[0] == 'R' && b[1] == 'I' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') mime = "image/webp";
            else mime = "image/jpeg";
            return "data:" + mime + ";base64," + Base64.encodeToString(b, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e(TAG, "fileToDataUrl", e);
            return null;
        }
    }

    // 用 inSampleSize 高效解码缩略图，避免整张原图进内存
    private String thumbOf(File f, int max) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return "";
            int sample = 1;
            while (sample < 64 && Math.max(o.outWidth, o.outHeight) / sample / 2 >= max) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b == null) return "";
            float sc = (float) max / Math.max(b.getWidth(), b.getHeight());
            if (sc < 1) {
                Bitmap r = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * sc)), Math.max(1, Math.round(b.getHeight() * sc)), true);
                b.recycle();
                b = r;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 65, bos);
            b.recycle();
            return "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e(TAG, "thumbOf", e);
            return "";
        }
    }

    private void clearBatch() {
        synchronized (batchLock) {
            batchGen++;      // 让正在后台跑的批量导入立即中止
            batchSeq = 0;
            batchMeta.clear();
            if (batchDir != null && batchDir.exists()) {
                File[] fs = batchDir.listFiles();
                if (fs != null) for (File f : fs) f.delete();
            }
        }
    }

    // ===== 置乱算法（与前端 JS 逐字节一致，保证单图/批量、混淆/还原互通） =====
    private static int gcd(int a,int b){while(b!=0){int t=a%b;a=b;b=t;}return a;}
    private static int sign(int v){return v>0?1:(v<0?-1:0);}

    // Gilbert2d 曲线：返回 int[N]，每项是像素线性下标 x + y*w
    private static int[] gilbertCurve(int w,int h){
        int N=w*h;int[] c=new int[N];int[] cnt=new int[1];
        if(w>=h) gen(0,0,w,0,0,h,c,cnt); else gen(0,0,0,h,w,0,c,cnt);
        return c;
    }
    private static void gen(int x,int y,int ax,int ay,int bx,int by,int[] c,int[] cnt){
        int w=Math.abs(ax+ay),h=Math.abs(bx+by);
        int dax=sign(ax),day=sign(ay),dbx=sign(bx),dby=sign(by);
        if(h==1){for(int i=0;i<w;i++){c[cnt[0]++]=x+y*cW;x+=dax;y+=day;}return;}
        if(w==1){for(int i=0;i<h;i++){c[cnt[0]++]=x+y*cW;x+=dbx;y+=dby;}return;}
        int ax2=Math.floorDiv(ax,2),ay2=Math.floorDiv(ay,2),bx2=Math.floorDiv(bx,2),by2=Math.floorDiv(by,2);
        int w2=Math.abs(ax2+ay2),h2=Math.abs(bx2+by2);
        if(2*w>3*h){
            if((Math.floorMod(w2,2)==1)&&w>2){ax2+=dax;ay2+=day;}
            gen(x,y,ax2,ay2,bx,by,c,cnt);
            gen(x+ax2,y+ay2,ax-ax2,ay-ay2,bx,by,c,cnt);
        }else{
            if((Math.floorMod(h2,2)==1)&&h>2){bx2+=dbx;by2+=dby;}
            gen(x,y,bx2,by2,ax2,ay2,c,cnt);
            gen(x+bx2,y+by2,ax,ay,bx-bx2,by-by2,c,cnt);
            gen(x+(ax-dax)+(bx2-dbx),y+(ay-day)+(by2-dby),-bx2,-by2,-(ax-ax2),-(ay-ay2),c,cnt);
        }
    }
    private static int cW; // gen 递归里访问的图像宽度

    private static int arnoldK(int N,int w){int k=w+1;while(gcd(k,N)!=1)k++;return k;}
    private static int hashSeed(String s){
        int h=0x811C9DC5; // FNV offset basis = 2166136261
        for(int i=0;i<s.length();i++){h^=s.charAt(i);h*=16777619;}
        return h;
    }
    private static int[] permFor(int N,String seedStr){
        int a=hashSeed(seedStr);
        int[] p=new int[N];for(int i=0;i<N;i++)p[i]=i;
        for(int i=N-1;i>0;i--){
            // mulberry32
            a=a+0x6D2B79F5;
            int t=(a^(a>>>15))*(1|a);
            t=(t+((t^(t>>>7))*(61|t)))^t;
            double r=((t^(t>>>14)) & 0xFFFFFFFFL)/4294967296.0;
            int j=(int)Math.floor(r*(i+1));
            int tmp=p[i];p[i]=p[j];p[j]=tmp;
        }
        return p;
    }

    /* 对 ARGB int[] 像素做置乱：src→out。dec=false 混淆，dec=true 还原。
       每个像素是一个 int，整体搬运即可（等价于 JS 里每 4 字节一组搬运）。 */
    private static void scramble(int[] src,int[] out,int w,int h,boolean dec,String algo,String seed){
        int N=w*h;
        if("hilbert".equals(algo)){
            cW=w;int[] curve=gilbertCurve(w,h);
            int off=(int)Math.round(((Math.sqrt(5)-1)/2.0)*N);
            for(int i=0;i<N;i++){
                int op=curve[i],np=curve[(i+off)%N];
                if(!dec)out[np]=src[op];else out[op]=src[np];
            }
        }else if("arnold".equals(algo)){
            int k=arnoldK(N,w);
            for(int i=0;i<N;i++){
                long j=((long)k*i)%N;
                if(!dec)out[(int)j]=src[i];else out[i]=src[(int)j];
            }
        }else if("gilbert".equals(algo)){
            // Gilbert：与 Hilbert 同一条曲线，但逆序遍历 + 1/3 偏移，图案不同且严格可逆
            cW=w;int[] curve=gilbertCurve(w,h);
            int off=Math.max(1,N/3);
            for(int i=0;i<N;i++){
                int op=curve[N-1-i],np=curve[N-1-((i+off)%N)];
                if(!dec)out[np]=src[op];else out[op]=src[np];
            }
        }else if("random".equals(algo)){
            int[] p=permFor(N,seed);
            for(int i=0;i<N;i++){
                if(!dec)out[p[i]]=src[i];else out[i]=src[p[i]];
            }
        }else{
            System.arraycopy(src,0,out,0,src.length);
        }
    }

    /* 原地版置乱：不分配 out[N]，峰值内存从「位图 + px + out + curve」降到「位图 + px + curve」，
       结果与上面的 scramble()（以及前端 JS）逐像素完全一致（已做多尺寸/全算法加解密校验）。
       这样原图分辨率提升到 5200px / 2100 万像素时也不会因多一份大数组而轻易 OOM。 */
    private static long modInverse(long a, long m) {
        long t = 0, newt = 1, r = m, newr = a % m;
        if (newr < 0) newr += m;
        while (newr != 0) {
            long q = r / newr;
            long tmp = t - q * newt; t = newt; newt = tmp;
            tmp = r - q * newr; r = newr; newr = tmp;
        }
        if (r > 1) return -1;
        if (t < 0) t += m;
        return t;
    }

    private static void reverseOrder(int[] px, int[] curve, int N, int l, int r, boolean rev) {
        while (l < r) {
            int a = curve[rev ? N - 1 - l : l];
            int b = curve[rev ? N - 1 - r : r];
            int t = px[a]; px[a] = px[b]; px[b] = t;
            l++; r--;
        }
    }

    private static void rightRotateOrder(int[] px, int[] curve, int N, int k, boolean rev) {
        if (N <= 1) return;
        k %= N; if (k < 0) k += N;
        if (k == 0) return;
        reverseOrder(px, curve, N, 0, N - 1, rev);
        reverseOrder(px, curve, N, 0, k - 1, rev);
        reverseOrder(px, curve, N, k, N - 1, rev);
    }

    private static void permuteCycles(int[] px, int N, int mult) {
        long[] seen = new long[(N + 63) >>> 6];
        for (int s = 0; s < N; s++) {
            if ((seen[s >>> 6] & (1L << (s & 63))) != 0) continue;
            int temp = px[s];
            int cur = s;
            seen[cur >>> 6] |= 1L << (cur & 63);
            while (true) {
                int next = (int) (((long) mult * cur) % N);
                if (next == s) { px[s] = temp; break; }
                int oldNext = px[next];
                px[next] = temp;
                temp = oldNext;
                seen[next >>> 6] |= 1L << (next & 63);
                cur = next;
            }
        }
    }

    private static void permuteRandomForward(int[] px, int[] p) {
        int N = px.length;
        long[] seen = new long[(N + 63) >>> 6];
        for (int s = 0; s < N; s++) {
            if ((seen[s >>> 6] & (1L << (s & 63))) != 0) continue;
            int temp = px[s];
            int cur = s;
            seen[cur >>> 6] |= 1L << (cur & 63);
            while (true) {
                int next = p[cur];
                if (next == s) { px[s] = temp; break; }
                int oldNext = px[next];
                px[next] = temp;
                temp = oldNext;
                seen[next >>> 6] |= 1L << (next & 63);
                cur = next;
            }
        }
    }

    private static void permuteRandomBackward(int[] px, int[] p) {
        int N = px.length;
        long[] seen = new long[(N + 63) >>> 6];
        for (int s = 0; s < N; s++) {
            if ((seen[s >>> 6] & (1L << (s & 63))) != 0) continue;
            int first = px[s];
            int cur = s;
            seen[cur >>> 6] |= 1L << (cur & 63);
            while (true) {
                int next = p[cur];
                if (next == s) { px[cur] = first; break; }
                px[cur] = px[next];
                cur = next;
                seen[cur >>> 6] |= 1L << (cur & 63);
            }
        }
    }

    private static void scrambleInPlace(int[] px, int w, int h, boolean dec, String algo, String seed) {
        int N = w * h;
        if (N <= 0) return;
        if ("hilbert".equals(algo)) {
            cW = w;
            int[] curve = gilbertCurve(w, h);
            int off = (int) Math.round(((Math.sqrt(5) - 1) / 2.0) * N);
            off %= N; if (off < 0) off += N;
            if (dec) off = (N - off) % N;
            rightRotateOrder(px, curve, N, off, false);
        } else if ("arnold".equals(algo)) {
            if (N <= 1) return;
            int k = arnoldK(N, w);
            int mult = k;
            if (dec) {
                long inv = modInverse(k, N);
                if (inv >= 0) mult = (int) inv;
            }
            permuteCycles(px, N, mult);
        } else if ("gilbert".equals(algo)) {
            cW = w;
            int[] curve = gilbertCurve(w, h);
            int off = Math.max(1, N / 3);
            off %= N; if (off < 0) off += N;
            if (dec) off = (N - off) % N;
            rightRotateOrder(px, curve, N, off, true);
        } else if ("random".equals(algo)) {
            int[] p = permFor(N, seed);
            if (!dec) permuteRandomForward(px, p);
            else permuteRandomBackward(px, p);
        }
    }

    private String jsString(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "") + "\"";
    }

    // ==================== 在线更新：网络 / 下载 / 安装 ====================

    // 读取更新源地址（用户可在设置里填 GitHub Releases 或 通用 JSON 直链）
    // 默认走"多镜像自动选择"：并发请求全部可用镜像，取版本号最新的一份，再把下载地址改写为同一镜像；
    // 避免国内网络下单一域名（raw.githubusercontent / cdn.jsdelivr）被阻断导致检查更新失败
    private static final String REPO_SLUG = "2002fj/xfq-obfuscator";
    private static final String REPO_BRANCH = "main";
    private static final String UPDATE_MANIFEST = "version.json";
    private static final String[] MIRROR_BASES = {
            "https://ghproxy.net/https://raw.githubusercontent.com/" + REPO_SLUG + "/" + REPO_BRANCH + "/",
            "https://gh-proxy.com/https://raw.githubusercontent.com/" + REPO_SLUG + "/" + REPO_BRANCH + "/",
            "https://cdn.jsdelivr.net/gh/" + REPO_SLUG + "@" + REPO_BRANCH + "/",
            "https://fastly.jsdelivr.net/gh/" + REPO_SLUG + "@" + REPO_BRANCH + "/",
            "https://gcore.jsdelivr.net/gh/" + REPO_SLUG + "@" + REPO_BRANCH + "/",
            "https://testingcf.jsdelivr.net/gh/" + REPO_SLUG + "@" + REPO_BRANCH + "/",
            "https://raw.githubusercontent.com/" + REPO_SLUG + "/" + REPO_BRANCH + "/"
    };
    private static final String DEFAULT_UPDATE_URL = MIRROR_BASES[2] + UPDATE_MANIFEST;
    private static final String LEGACY_UPDATE_URL =
            "https://raw.githubusercontent.com/" + REPO_SLUG + "/" + REPO_BRANCH + "/" + UPDATE_MANIFEST;
    private static final String KEY_UPDATE_MIRROR = "update_mirror"; // 上次成功的镜像基址
    private volatile String activeMirrorBase = null; // 本次检查更新命中的镜像

    private String getUpdateUrl() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_UPDATE_URL, DEFAULT_UPDATE_URL);
    }

    private void setUpdateUrl(String url) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_UPDATE_URL, url == null ? "" : url).apply();
    }

    // 是否为"默认自动更新源"：未自定义，或填的就是内置默认/旧的 raw 地址
    private boolean isAutoUpdateSource(String url) {
        if (url == null) return true;
        String u = url.trim();
        return u.isEmpty() || DEFAULT_UPDATE_URL.equals(u) || LEGACY_UPDATE_URL.equals(u);
    }

    // 把仓库内相对路径的下载地址（jsDelivr / raw / 代理镜像等任意前缀）还原成相对路径，无法识别返回 null
    private static String repoRelativePath(String url) {
        if (url == null) return null;
        for (String base : MIRROR_BASES) {
            if (url.startsWith(base)) return url.substring(base.length());
        }
        return null;
    }

    // 将下载地址改写为指定镜像基址；非本仓库地址原样返回
    private static String rewriteToMirror(String url, String base) {
        String rel = repoRelativePath(url);
        if (rel == null || base == null) return url;
        return base + rel;
    }

    // 实时回源的镜像（不经过长期 CDN 缓存），命中即可直接采信
    private static boolean isLiveMirror(String base) {
        return base != null && (base.startsWith("https://ghproxy.net/")
                || base.startsWith("https://gh-proxy.com/")
                || base.startsWith("https://raw.githubusercontent.com/"));
    }

    // raw.githubusercontent.com 在国内移动网络下经常无法直连：只用于取清单，不用于下载文件
    private static boolean isRawMirror(String base) {
        return base != null && base.startsWith("https://raw.githubusercontent.com/");
    }

    // 并行请求所有镜像抓取 version.json，返回 {info, base}；取 versionCode 最大的那份（规避 CDN 缓存滞后）
    private Object[] fetchManifestAuto() throws Exception {
        final String prefer = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_UPDATE_MIRROR, "");
        final List<String> order = new ArrayList<>();
        if (prefer != null && !prefer.isEmpty() && Arrays.asList(MIRROR_BASES).contains(prefer)) order.add(prefer);
        for (String b : MIRROR_BASES) if (!order.contains(b)) order.add(b);

        ExecutorService pool = Executors.newFixedThreadPool(order.size());
        java.util.concurrent.ExecutorCompletionService<Object[]> ecs =
                new java.util.concurrent.ExecutorCompletionService<>(pool);
        for (final String base : order) {
            ecs.submit(new java.util.concurrent.Callable<Object[]>() {
                @Override public Object[] call() {
                    try {
                        String body = httpGet(base + UPDATE_MANIFEST, 5000, 6000);
                        JSONObject info = parseUpdateInfo(body, base + UPDATE_MANIFEST);
                        return new Object[]{info, base};
                    } catch (Throwable e) {
                        return null;
                    }
                }
            });
        }
        JSONObject best = null;
        String bestBase = null;
        Exception lastErr = null;
        int pending = order.size();
        long deadline = System.currentTimeMillis() + 9000;
        try {
            while (pending > 0) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                java.util.concurrent.Future<Object[]> f = ecs.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (f == null) break;
                pending--;
                Object[] r;
                try { r = f.get(); } catch (Exception e) { lastErr = e; continue; }
                if (r == null) continue;
                JSONObject info = (JSONObject) r[0];
                String base = (String) r[1];
                // 同时比较 APK versionCode 与页面 pageVersion：
                // 纯页面热更新时 versionCode 不变，若只看 versionCode，缓存滞后的 CDN 清单先返回就会被误当成最新
                int ic = info.optInt("versionCode", 0), bc = best == null ? -1 : best.optInt("versionCode", 0);
                int ip = info.optInt("pageVersion", 0), bp = best == null ? -1 : best.optInt("pageVersion", 0);
                boolean newer = (best == null || ic > bc || (ic == bc && ip > bp));
                boolean same = (best != null && ic == bc && ip == bp);
                // 版本相同时优先采用实时回源镜像（raw / gh-proxy），避免留在滞后的 CDN 清单上
                boolean betterMirror = same && isLiveMirror(base) && !isLiveMirror(bestBase);
                if (newer || betterMirror) {
                    best = info; bestBase = base;
                }
                // 代理/直连类镜像是实时回源的，结果必然最新：采用后不再空等其它慢镜像
                if (isLiveMirror(base)) break;
                if (pending <= 0) break;
            }
        } finally {
            pool.shutdownNow();
        }
        if (best == null) {
            throw new Exception(lastErr != null && lastErr.getMessage() != null
                    ? ("全部更新源不可达（" + lastErr.getMessage() + "）") : "全部更新源不可达，请检查网络");
        }
        // 下载地址不要改写到 raw.githubusercontent.com（国内常被阻断，表现为 Failed to connect to raw...）
        String dlBase = bestBase;
        if (isRawMirror(dlBase)) dlBase = MIRROR_BASES[0];
        activeMirrorBase = dlBase;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_UPDATE_MIRROR, dlBase).apply();
        best.put("apkUrl", rewriteToMirror(best.optString("apkUrl", ""), dlBase));
        best.put("pageUrl", rewriteToMirror(best.optString("pageUrl", ""), dlBase));
        return new Object[]{best, bestBase};
    }

    // 简易 HTTP GET，返回字符串；非 2xx 抛异常
    private static String httpGet(String urlStr) throws Exception {
        return httpGet(urlStr, 12000, 12000);
    }

    private static String httpGet(String urlStr, int connectTimeoutMs, int readTimeoutMs) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 XFQ-Updater");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            return sb.toString();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /* 从更新源拉取并解析成标准 JSON：
       {ok, versionCode, versionName, changelog, apkUrl, size}
       支持两种源：
       1) GitHub Releases API：URL 含 "/releases/latest"，取 tag_name / body / assets[].browser_download_url
       2) 通用 JSON 直链：直接返回上面这些字段
       安全校验：通用 JSON 必须带 appId == com.xiaofanqie.obfuscator，防止误指向别人的更新源。
    */
    private JSONObject fetchUpdateInfo(String src) throws Exception {
        String url = src == null ? "" : src.trim();
        // 默认源走多镜像并发兜底；用户自定义源（GitHub Releases / 其他 JSON 直链）按原地址直连
        if (isAutoUpdateSource(url)) {
            return (JSONObject) fetchManifestAuto()[0];
        }
        if (url.isEmpty()) throw new Exception("尚未配置更新源地址");
        String body = httpGet(url);
        return parseUpdateInfo(body, url);
    }

    // 解析更新清单：支持 GitHub Releases API 与通用 JSON 直链两种格式
    private static JSONObject parseUpdateInfo(String body, String url) throws Exception {
        JSONObject o = new JSONObject(body);

        // GitHub Releases API 格式
        if (url.contains("/releases/latest") || o.has("tag_name")) {
            String tag = o.optString("tag_name", "");
            String name = tag.replaceFirst("^[vV]", "").trim();
            int code = parseVersionCode(name);
            String changelog = o.optString("body", "");
            String apkUrl = "";
            long size = 0;
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                // 优先选 .apk 且体积最大的
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String dn = a.optString("name", "");
                    String dl = a.optString("browser_download_url", "");
                    long sz = a.optLong("size", 0);
                    if (dn.toLowerCase().endsWith(".apk") || dl.toLowerCase().endsWith(".apk")) {
                        if (sz >= size) { apkUrl = dl; size = sz; }
                    }
                }
            }
            if (apkUrl.isEmpty()) throw new Exception("发布版本里没有 APK 附件");
            JSONObject r = new JSONObject();
            r.put("ok", true);
            r.put("versionCode", code);
            r.put("versionName", name);
            r.put("changelog", changelog);
            r.put("apkUrl", apkUrl);
            r.put("size", size);
            r.put("apkSha256", o.optString("apkSha256", o.optString("sha256", "")));
            return r;
        }

        // 通用 JSON 直链格式
        String appId = o.optString("appId", "");
        if (!appId.isEmpty() && !"com.xiaofanqie.obfuscator".equals(appId)) {
            throw new Exception("更新源不匹配（appId 错误）");
        }
        String apkUrl = o.optString("apkUrl", "");
        if (apkUrl.isEmpty()) throw new Exception("更新信息缺少 apkUrl");
        String name = o.optString("versionName", "");
        int code = o.optInt("versionCode", parseVersionCode(name));
        JSONObject r = new JSONObject();
        r.put("ok", true);
        r.put("versionCode", code);
        r.put("versionName", name);
        r.put("changelog", o.optString("changelog", ""));
        r.put("apkUrl", apkUrl);
        r.put("size", o.optLong("size", 0));
        r.put("apkSha256", o.optString("apkSha256", o.optString("sha256", "")));
        // 页面热更新字段（可选，缺省为 0/空，不影响纯 APK 更新）
        r.put("pageVersion", o.optInt("pageVersion", 0));
        r.put("pageUrl", o.optString("pageUrl", ""));
        r.put("pageMd5", o.optString("pageMd5", ""));
        return r;
    }

    private static int parseVersionCode(String name) {
        try {
            String[] parts = name.replaceAll("[^0-9.]", "").split("\\.");
            int major = parts.length > 0 ? Integer.parseInt(parts[0]) : 0;
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            int patch = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            return major * 10000 + minor * 100 + patch;
        } catch (Exception e) {
            return 0;
        }
    }

    private int currentVersionCode() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    // 从安装包读取真实版本名，避免各处硬编码导致显示不一致
    private String currentVersionName() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi.versionName != null && pi.versionName.length() > 0) return pi.versionName;
        } catch (Exception ignored) {}
        return "";
    }

    private void callJs(String js) {
        web.evaluateJavascript(js, null);
    }

    private static String safe(String s) {
        return s == null ? "" : s.replace("\\", "").replace("'", "").replace("\n", " ");
    }

    // 关闭导入 ZIP 与当前条目流，删除临时文件
    private void closeImportZip() {
        try { if (importEntryStream != null) importEntryStream.close(); } catch (Exception ignore) {}
        importEntryStream = null;
        importEntryName = null;
        importEntryOffset = 0;
        try { if (importZipFile != null) importZipFile.close(); } catch (Exception ignore) {}
        importZipFile = null;
        File tmp = new File(getCacheDir(), "xfq_import.zip");
        if (tmp.exists()) tmp.delete();
    }

    // 读取导入 ZIP 中某个条目从 offset 起的 len 字节，返回 base64；读完返回空串
    private String readImportChunk(String name, int offset, int len) {
        try {
            if (importZipFile == null) return "";
            if (!name.equals(importEntryName) || offset < importEntryOffset) {
                if (importEntryStream != null) importEntryStream.close();
                java.util.zip.ZipEntry e = importZipFile.getEntry(name);
                if (e == null) return "";
                importEntryStream = new BufferedInputStream(importZipFile.getInputStream(e));
                importEntryName = name;
                importEntryOffset = 0;
            }
            while (importEntryOffset < offset) {
                long skipped = importEntryStream.skip(offset - importEntryOffset);
                if (skipped <= 0) {
                    if (importEntryStream.read() < 0) return "";
                    importEntryOffset++;
                } else {
                    importEntryOffset += skipped;
                }
            }
            byte[] buf = new byte[len];
            int got = 0;
            while (got < len) {
                int n = importEntryStream.read(buf, got, len - got);
                if (n < 0) break;
                got += n;
            }
            if (got <= 0) return "";
            importEntryOffset += got;
            byte[] out = (got == len) ? buf : Arrays.copyOf(buf, got);
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e(TAG, "readImportChunk", e);
            return "";
        }
    }

    // ==================== 页面热更新（无需重装 APK）====================

    private int getPageVersion() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getInt(PREF_PAGE_VERSION, BUILTIN_PAGE_VERSION);
    }

    private void setPageVersion(int v) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(PREF_PAGE_VERSION, v).apply();
    }

    private String getPageChangelog() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(PREF_PAGE_CHANGELOG, "");
    }

    private void setPageChangelog(String s) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(PREF_PAGE_CHANGELOG, s == null ? "" : s).apply();
    }

    /* 用本地缓存的 HTML 正常导航加载（立即生效，无需重启）：
       使用 loadDataWithBaseURL，baseUrl 固定，页面 origin 与内置页一致，
       IndexedDB 历史数据安全，原生桥接正常注入，脚本正常执行。 */
    private void applyCachedPage() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                loadPage();
            }
        });
    }

    // 恢复官方内置页面：删除缓存并重置页面版本，重新加载 assets 内置页
    private void restoreBuiltinPage() {
        try {
            File cached = new File(getFilesDir(), PAGE_FILE);
            if (cached.exists()) cached.delete();
            setPageVersion(BUILTIN_PAGE_VERSION);
            setPageChangelog("");
        } catch (Exception e) {
            Log.e(TAG, "restoreBuiltinPage", e);
        }
        runOnUiThread(new Runnable() {
            @Override public void run() {
                web.loadUrl("file:///android_asset/index.html");
            }
        });
    }

    // 检查并下载页面更新：比对 pageVersion，下载新 HTML→MD5 校验→原子替换→保存版本
    private void checkPageUpdate() {
        netExec.execute(new Runnable() {
            @Override public void run() {
                JSONObject res = new JSONObject();
                try {
                    JSONObject info = fetchUpdateInfo(getUpdateUrl());
                    int remotePage = info.optInt("pageVersion", 0);
                    int localPage = getPageVersion();
                    String pageUrl = info.optString("pageUrl", "");
                    String pageMd5 = info.optString("pageMd5", "");
                    String changelog = info.optString("changelog", "");
                    res.put("ok", true);
                    res.put("changelog", changelog);
                    res.put("hasUpdate", remotePage > localPage);
                    res.put("localPage", localPage);
                    res.put("remotePage", remotePage);
                    if (remotePage > localPage && !pageUrl.isEmpty()) {
                        // 页面下载：命中镜像优先，失败/校验不过则依次回退其余镜像（单个镜像慢或被阻断也能更新成功）
                        byte[] data = null;
                        String rel = repoRelativePath(pageUrl);
                        List<String> cands = new ArrayList<>();
                        cands.add(pageUrl);
                        if (rel != null) {
                            for (String b : MIRROR_BASES) {
                                if (isRawMirror(b)) continue; // raw 直链国内常被阻断，不作为页面下载候选
                                String u = b + rel;
                                if (!cands.contains(u)) cands.add(u);
                            }
                        }
                        Throwable lastErr = null;
                        for (String u : cands) {
                            try {
                                byte[] d = httpGetBytes(u);
                                if (d.length < 100) throw new Exception("页面文件过小");
                                if (!pageMd5.isEmpty()) {
                                    String actual = md5Hex(d);
                                    if (!actual.equalsIgnoreCase(pageMd5)) throw new Exception("页面校验失败");
                                }
                                data = d;
                                break;
                            } catch (Throwable de) {
                                lastErr = de;
                            }
                        }
                        if (data == null) {
                            String em = lastErr != null ? safe(lastErr.getMessage()) : "";
                            throw new Exception(em.isEmpty() ? "页面下载失败" : em);
                        }
                        File dir = getFilesDir();
                        File tmp = new File(dir, PAGE_FILE + ".tmp");
                        FileOutputStream fos = new FileOutputStream(tmp);
                        fos.write(data); fos.flush(); fos.close();
                        File dst = new File(dir, PAGE_FILE);
                        if (dst.exists() && !dst.delete()) throw new Exception("旧页面无法删除");
                        if (!tmp.renameTo(dst)) throw new Exception("页面写入失败");
                        setPageVersion(remotePage);
                        setPageChangelog(changelog);
                        res.put("applied", true);
                    } else {
                        res.put("applied", false);
                    }
                } catch (final Throwable e) {
                    Log.e(TAG, "checkPageUpdate", e);
                    try { res.put("ok", false); res.put("msg", safe(e.getMessage())); } catch (Exception ignore) {}
                }
                final String json = res.toString();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        callJs("window.onPageUpdateResult && window.onPageUpdateResult(" + jsString(json) + ")");
                    }
                });
            }
        });
    }

    // 下载页面 HTML 字节流
    private static byte[] httpGetBytes(String urlStr) throws Exception {
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 XFQ-Updater");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignore) {}
            if (conn != null) conn.disconnect();
        }
    }

    private static String md5Hex(byte[] data) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    // 计算文件 SHA-256（用于更新包摘要校验），流式读取避免整包进内存
    private static String sha256Hex(File f) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        FileInputStream fis = new FileInputStream(f);
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = fis.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            try { fis.close(); } catch (Exception ignore) {}
        }
        byte[] d = md.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    // 提取 PackageInfo 签名（兼容 API 28 前后两套签名模型）
    private static Signature[] extractSignatures(PackageInfo pi) {
        if (pi == null) return null;
        if (pi.signingInfo != null) return pi.signingInfo.getApkContentsSigners();
        return pi.signatures;
    }

    // 校验待安装 APK 的签名证书是否与当前已安装应用一致，不一致则拦截
    private boolean signaturesMatch(File apkFile) {
        try {
            PackageManager pm = getPackageManager();
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo installed = pm.getPackageInfo(getPackageName(), flags);
            PackageInfo archive = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flags);
            Signature[] a = extractSignatures(installed);
            Signature[] b = extractSignatures(archive);
            if (a == null || b == null || a.length == 0 || b.length == 0) return false;
            Set<String> installedFps = new HashSet<>();
            for (Signature s : a) installedFps.add(s.toCharsString());
            for (Signature s : b) {
                if (!installedFps.contains(s.toCharsString())) return false;
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "signaturesMatch", t);
            return false;
        }
    }

    // 重启应用：让页面更新在干净环境生效
    private void restartApp() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
                    if (i != null) {
                        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                        finish();
                    }
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "重启失败，请手动重开", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    // 下载 APK：流式写文件，回传进度；完成后回传本地路径
    // 候选地址：识别到本仓库地址时按"上次命中镜像优先 → 其余镜像依次回退"逐个尝试，单个镜像被阻断也能下载成功
    private void downloadApk(final String apkUrl) {
        if (downloading) {
            callJs("window.onUpdateError && window.onUpdateError('正在下载中，请稍候')");
            return;
        }
        downloading = true;
        netExec.execute(new Runnable() {
            @Override public void run() {
                String lastMsg = "下载失败，请稍后重试";
                try {
                    List<String> candidates = new ArrayList<>();
                    String rel = repoRelativePath(apkUrl);
                    if (rel != null) {
                        String prefer = activeMirrorBase;
                        if (prefer == null || !Arrays.asList(MIRROR_BASES).contains(prefer)) {
                            prefer = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_UPDATE_MIRROR, "");
                        }
                        if (prefer != null && Arrays.asList(MIRROR_BASES).contains(prefer) && !isRawMirror(prefer)) candidates.add(prefer + rel);
                        for (String b : MIRROR_BASES) {
                            if (isRawMirror(b)) continue; // 跳过国内常被阻断的 raw 直链
                            String u = b + rel;
                            if (!candidates.contains(u)) candidates.add(u);
                        }
                    } else if (apkUrl != null && !apkUrl.isEmpty()) {
                        candidates.add(apkUrl);
                    }
                    for (String url : candidates) {
                        try {
                            downloadApkOnce(url);
                            return; // 已在 downloadApkOnce 内回调 onDownloadDone
                        } catch (Throwable e) {
                            Log.e(TAG, "downloadApk mirror failed: " + url, e);
                            lastMsg = safe(e.getMessage());
                        }
                    }
                } catch (Throwable e) {
                    Log.e(TAG, "downloadApk", e);
                    lastMsg = safe(e.getMessage());
                } finally {
                    downloading = false;
                }
                final String msg = lastMsg;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        callJs("window.onUpdateError && window.onUpdateError(" + jsString(msg) + ")");
                    }
                });
            }
        });
    }

    // 单镜像下载尝试：成功后回调 onDownloadDone，失败抛异常由上层切换下一个镜像
    private void downloadApkOnce(String apkUrl) throws Exception {
        HttpURLConnection conn = null;
        InputStream is = null;
        FileOutputStream fos = null;
        try {
            conn = (HttpURLConnection) new URL(apkUrl).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 XFQ-Updater");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            long total = conn.getContentLength();
            File dir = getExternalFilesDir("update");
            if (dir == null) dir = getCacheDir();
            dir.mkdirs();
            File dst = new File(dir, "xfq-update.apk");
            if (dst.exists()) dst.delete();
            is = conn.getInputStream();
            fos = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            long done = 0;
            int lastPct = -1;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
                done += n;
                if (total > 0) {
                    int pct = (int) (done * 100 / total);
                    if (pct != lastPct) {
                        lastPct = pct;
                        final int p = pct;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                callJs("window.onDownloadProgress && window.onDownloadProgress(" + p + ")");
                            }
                        });
                    }
                }
            }
            fos.flush();
            if (dst.length() < 1024) throw new Exception("下载文件过小");
            // 大小 / 摘要校验：更新源未提供期望字段时跳过该项，但签名校验在安装前仍会执行
            long expectSize = lastUpdateInfo != null ? lastUpdateInfo.optLong("size", 0) : 0;
            String expectSha = lastUpdateInfo != null
                    ? lastUpdateInfo.optString("apkSha256", lastUpdateInfo.optString("sha256", "")) : "";
            if (expectSize > 0 && dst.length() != expectSize) throw new Exception("安装包大小校验失败");
            if (!expectSha.isEmpty()) {
                String actual = sha256Hex(dst);
                if (!actual.equalsIgnoreCase(expectSha)) {
                    dst.delete();
                    throw new Exception("安装包摘要校验失败");
                }
            }
            final String path = dst.getAbsolutePath();
            final long sz = dst.length();
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    callJs("window.onDownloadDone && window.onDownloadDone(" + jsString(path) + "," + sz + ")");
                }
            });
        } finally {
            try { if (fos != null) fos.close(); } catch (Exception ignore) {}
            try { if (is != null) is.close(); } catch (Exception ignore) {}
            if (conn != null) conn.disconnect();
        }
    }


    // 安装 APK：Android 8+ 需要"安装未知应用"权限，未授权则跳设置页
    private void installApk(final String path) {
        File apk = new File(path);
        if (!apk.exists()) {
            Toast.makeText(this, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show();
            return;
        }
        // 安装前比对签名证书，签名不一致直接拦截，避免装上被替换的包
        if (!signaturesMatch(apk)) {
            Toast.makeText(this, "安装包签名与当前应用不一致，已拦截", Toast.LENGTH_LONG).show();
            callJs("window.onUpdateError && window.onUpdateError('签名校验失败，已拦截安装')");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            pendingInstallApk = apk;
            try {
                Uri pkgUri = Uri.parse("package:" + getPackageName());
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri);
                startActivityForResult(intent, REQ_INSTALL_UNKNOWN);
            } catch (Exception e) {
                Toast.makeText(this, "请在设置中允许本应用安装未知应用", Toast.LENGTH_LONG).show();
            }
            return;
        }
        doInstall(apk);
    }

    private void doInstall(File apk) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Uri uri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                String authority = getPackageName() + ".fileprovider";
                uri = androidx.core.content.FileProvider.getUriForFile(this, authority, apk);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                uri = Uri.fromFile(apk);
            }
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            startActivity(intent);
        } catch (Throwable e) {
            Log.e(TAG, "doInstall", e);
            Toast.makeText(this, "安装失败：" + safe(e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onBackPressed() {
        /* 放大预览在最上层：侧滑/返回键先关闭放大照片，而不是退出 APP 或关掉下层页面 */
        if (lbOpen) {
            lbOpen = false;
            callJs("window.lbClose && window.lbClose()");
            return;
        }
        if (videoFullView != null) {
            hideVideoFull();
            return;
        }
        if (extOpen) {
            loadMainPage();
            return;
        }
        if (histOpen) {
            callJs("window.closeHist && window.closeHist()");
            return;
        }
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private String writeBitmapToGallery(Bitmap bmp, String ext, String nameHint) throws Exception {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.getDefault()).format(new Date());
        String name = (nameHint != null ? nameHint + "_" : "") + ts + "." + ext;
        String mime = ext.equalsIgnoreCase("png") ? "image/png" : "image/jpeg";
        android.content.ContentValues values = new android.content.ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, mime);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/小番茄图片混淆");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new Exception("无法创建相册条目");
        OutputStream os = getContentResolver().openOutputStream(uri);
        if (os == null) throw new Exception("无法写入相册");
        bmp.compress(ext.equalsIgnoreCase("png") ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 100, os);
        os.flush();
        os.close();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            android.content.ContentValues done = new android.content.ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
        }
        return name;
    }

    private String saveToGallery(String dataUrl, String ext, String nameHint) throws Exception {
        String base64 = dataUrl.substring(dataUrl.indexOf(",") + 1);
        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (bmp == null) throw new Exception("图片解码失败");
        return writeBitmapToGallery(bmp, ext, nameHint);
    }

    // ==================== 视频混淆 ====================

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_SAVE_VIDEO) {
            String p = pendingSaveVideoPath;
            pendingSaveVideoPath = null;
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && p != null) {
                doSaveVideoToGallery(p);
            } else {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(MainActivity.this, "未授予存储权限，无法保存视频", Toast.LENGTH_LONG).show();
                        callJs("window.onVideoSaved && window.onVideoSaved(false," + jsString("未授予存储权限") + ")");
                    }
                });
            }
        }
    }

    @Override
    protected void onDestroy() {
        try {
            if (videoFullView != null) hideVideoFull();
        } catch (Throwable ignore) {}
        try {
            videoCancel.set(true);
            videoExec.shutdownNow();
        } catch (Throwable ignore) {}
        try { batchExec.shutdownNow(); } catch (Throwable ignore) {}
        try { batchSaveExec.shutdownNow(); } catch (Throwable ignore) {}
        super.onDestroy();
    }

    private void handlePickedVideo(final Uri uri) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (videoBusy) {
                    Toast.makeText(MainActivity.this, "视频正在处理中，请稍候", Toast.LENGTH_SHORT).show();
                    callJs("window.onVideoPicked && window.onVideoPicked(" + jsString("{\"ok\":false,\"error\":\"视频处理中，请稍候\"}") + ")");
                    return;
                }
                callJs("window.onVideoPicking && window.onVideoPicking()");
            }
        });
        videoExec.execute(new Runnable() {
            @Override public void run() {
                JSONObject o = new JSONObject();
                try {
                    if (videoBusy) throw new Exception("视频处理中，请稍候");
                    File dir = new File(getCacheDir(), "video_src");
                    if (!dir.exists()) dir.mkdirs();
                    File[] olds = dir.listFiles();
                    if (olds != null) for (File f : olds) { try { f.delete(); } catch (Throwable ignore) {} }

                    String name = queryDisplayName(uri);
                    // 保留原始扩展名（.mov/.mkv/.webm 等），不要一律改名成 .mp4，否则部分机型识别元数据会失败
                    String ext = videoExtFor(uri, name);
                    File dst = new File(dir, "src_" + System.currentTimeMillis() + ext);
                    if (!copyUriToFile(uri, dst)) throw new Exception("读取视频失败，请换一个视频试试（视频过大或存储空间不足时请先清理空间）");

                    // v5.10.5：MediaMetadataRetriever 在部分封装/编码（MKV/MOV/AV1 等）上会取不到宽高或时长；
                    // 增加 MediaExtractor 轨道信息兜底，并允许时长未知时继续（处理器会按实际帧推进）。
                    long[] meta = readVideoMeta(dst.getPath(), null);
                    if (meta[0] <= 0 || meta[1] <= 0 || meta[4] <= 0) {
                        long[] meta2 = readVideoMeta(null, uri); // 再用原始 content Uri 试一次
                        for (int i = 0; i < 5; i++) if (meta[i] <= 0) meta[i] = meta2[i];
                    }
                    int w = (int) meta[0], h = (int) meta[1], rot = (int) meta[2], fps = (int) meta[3];
                    long durMs = meta[4];
                    if (w <= 0 || h <= 0) {
                        throw new Exception("无法识别该视频（可能是手机不支持的封装或编码，如 MKV/FLV/AV1），建议先用相册或剪辑软件导出为 MP4（H.264）再试");
                    }

                    videoInputPath = dst.getPath();
                    videoInputName = name;
                    o.put("ok", true);
                    o.put("path", dst.getPath());
                    o.put("name", name);
                    o.put("size", dst.length());
                    o.put("w", w);
                    o.put("h", h);
                    o.put("rotation", rot);
                    o.put("durationMs", durMs);
                    o.put("fps", fps);
                } catch (Throwable e) {
                    Log.e(TAG, "handlePickedVideo", e);
                    try {
                        o = new JSONObject();
                        o.put("ok", false);
                        o.put("error", errMsg(e));
                    } catch (Exception ignore) {}
                }
                final String json = o.toString();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        callJs("window.onVideoPicked && window.onVideoPicked(" + jsString(json) + ")");
                    }
                });
            }
        });
    }

    // 按原始文件名 / MIME 推断视频扩展名（仅用于缓存文件命名，便于系统解码器按真实封装识别）
    private String videoExtFor(Uri uri, String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String[] known = {".mp4", ".mov", ".m4v", ".mkv", ".webm", ".3gp", ".3g2", ".ts", ".m2ts", ".avi", ".flv", ".wmv"};
        for (String k : known) if (lower.endsWith(k)) return k;
        String mime = null;
        try { mime = getContentResolver().getType(uri); } catch (Throwable ignore) {}
        if (mime != null) {
            mime = mime.toLowerCase(Locale.ROOT);
            if (mime.contains("mp4")) return ".mp4";
            if (mime.contains("quicktime")) return ".mov";
            if (mime.contains("matroska")) return ".mkv";
            if (mime.contains("webm")) return ".webm";
            if (mime.contains("3gpp2")) return ".3g2";
            if (mime.contains("3gpp")) return ".3gp";
            if (mime.contains("mp2t")) return ".ts";
            if (mime.contains("avi")) return ".avi";
            if (mime.contains("flv")) return ".flv";
        }
        return ".mp4";
    }

    // 读取视频元数据：返回 {w, h, rotation, fps, durationMs}。
    // 先 MediaMetadataRetriever，缺失字段再用 MediaExtractor 轨道信息补齐；path 为空时读取原始 content Uri。
    private long[] readVideoMeta(String path, Uri uri) {
        long[] out = new long[]{0, 0, 0, 0, 0};
        android.media.MediaMetadataRetriever mmr = null;
        try {
            mmr = new android.media.MediaMetadataRetriever();
            if (path != null) mmr.setDataSource(path);
            else mmr.setDataSource(MainActivity.this, uri);
            long w = parseIntSafe(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 0);
            long h = parseIntSafe(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 0);
            long rot = parseIntSafe(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0);
            String fr = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
            long fps = 0;
            if (fr != null) { try { fps = Math.round(Float.parseFloat(fr)); } catch (Throwable ignore) {} }
            long dur = parseLongSafe(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION), 0);
            long[] r = new long[]{w, h, rot, fps, dur};
            if (w > 0 && h > 0 && dur > 0) return r;
            out = r;
        } catch (Throwable te) {
            Log.e(TAG, "readVideoMeta mmr", te);
        } finally {
            if (mmr != null) try { mmr.release(); } catch (Throwable ignore) {}
        }
        // MediaExtractor 兜底：直接读视频轨道的 MediaFormat（不依赖解码器）
        android.media.MediaExtractor ex = null;
        try {
            ex = new android.media.MediaExtractor();
            if (path != null) ex.setDataSource(path);
            else ex.setDataSource(MainActivity.this, uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                if (f == null) continue;
                String mime = null;
                try { mime = f.getString(android.media.MediaFormat.KEY_MIME); } catch (Throwable ignore) {}
                if (mime == null || !mime.startsWith("video/")) continue;
                if (out[0] <= 0) out[0] = getIntSafe(f, android.media.MediaFormat.KEY_WIDTH, 0);
                if (out[1] <= 0) out[1] = getIntSafe(f, android.media.MediaFormat.KEY_HEIGHT, 0);
                if (out[2] <= 0) out[2] = getIntSafe(f, "rotation-degrees", 0);
                if (out[3] <= 0) {
                    int fr2 = getIntSafe(f, android.media.MediaFormat.KEY_FRAME_RATE, 0);
                    if (fr2 > 0) out[3] = fr2;
                }
                if (out[4] <= 0) {
                    try {
                        long us = f.getLong(android.media.MediaFormat.KEY_DURATION);
                        if (us > 0) out[4] = us / 1000L;
                    } catch (Throwable ignore) {}
                    if (out[4] <= 0) {
                        try {
                            float usf = f.getFloat(android.media.MediaFormat.KEY_DURATION);
                            if (usf > 0) out[4] = (long) (usf / 1000f);
                        } catch (Throwable ignore) {}
                    }
                }
                break;
            }
        } catch (Throwable te) {
            Log.e(TAG, "readVideoMeta extractor", te);
        } finally {
            if (ex != null) try { ex.release(); } catch (Throwable ignore) {}
        }
        return out;
    }

    private static int getIntSafe(android.media.MediaFormat f, String key, int def) {
        try {
            if (f.containsKey(key)) {
                try { return f.getInteger(key); } catch (Throwable ignore) {}
                try { return Math.round(f.getFloat(key)); } catch (Throwable ignore) {}
                try { return (int) f.getLong(key); } catch (Throwable ignore) {}
            }
        } catch (Throwable ignore) {}
        return def;
    }

    private String queryDisplayName(Uri uri) {
        String name = null;
        android.database.Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Throwable ignore) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignore) {}
        }
        if (name == null || name.trim().isEmpty()) name = "视频.mp4";
        return name;
    }

    private void startVideoProcess(final boolean dec, final int mode) {
        if (videoBusy) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    callJs("window.onVideoDone && window.onVideoDone("
                            + jsString("{\"ok\":false,\"error\":\"正在处理中，请稍候\"}") + ")");
                }
            });
            return;
        }
        final String inPath = videoInputPath;
        if (inPath == null || !new File(inPath).exists()) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    callJs("window.onVideoDone && window.onVideoDone("
                            + jsString("{\"ok\":false,\"error\":\"请先选择视频\"}") + ")");
                }
            });
            return;
        }
        final int useMode = mode < 1 ? 8 : mode;
        File baseDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (baseDir == null) baseDir = getFilesDir();
        final File outDir = new File(baseDir, "video");
        if (!outDir.exists()) outDir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        final File outFile = new File(outDir, "xfq_" + (dec ? "dec" : "enc") + "_" + stamp + ".mp4");

        videoBusy = true;
        videoCancel.set(false);
        videoExec.execute(new Runnable() {
            @Override public void run() {
                VideoProcessor.Result r = VideoProcessor.process(inPath, outFile.getPath(), dec, useMode,
                        new VideoProcessor.Progress() {
                            @Override public void onProgress(final int percent, final String msg) {
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        callJs("window.onVideoProgress && window.onVideoProgress("
                                                + percent + "," + jsString(msg) + ")");
                                    }
                                });
                            }
                        }, videoCancel);
                videoBusy = false;
                JSONObject o = new JSONObject();
                try {
                    o.put("ok", r.ok);
                    o.put("cancelled", r.cancelled);
                    o.put("error", r.error == null ? "" : r.error);
                    o.put("path", r.ok ? r.outPath : "");
                    o.put("name", r.ok ? outFile.getName() : "");
                    o.put("size", r.ok ? r.outSize : 0);
                    o.put("w", r.width);
                    o.put("h", r.height);
                    o.put("durationMs", r.durationMs);
                    o.put("elapsedMs", r.elapsedMs);
                    o.put("frames", r.frames);
                    o.put("dec", dec);
                    o.put("mode", useMode);
                    o.put("audioKept", r.audioKept);
                    o.put("audioError", r.audioError == null ? "" : r.audioError);
                } catch (Exception ignore) {}
                if (r.ok) cleanupOldVideoOutputs(outDir, outFile.getName());
                final String json = o.toString();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        callJs("window.onVideoDone && window.onVideoDone(" + jsString(json) + ")");
                    }
                });
            }
        });
    }

    private void cleanupOldVideoOutputs(File dir, String keepName) {
        try {
            File[] fs = dir.listFiles();
            if (fs == null) return;
            for (File f : fs) {
                if (f.isFile() && !f.getName().equals(keepName)) {
                    try { f.delete(); } catch (Throwable ignore) {}
                }
            }
        } catch (Throwable ignore) {}
    }

    // ===== v5.10.9：视频历史记录持久化 =====
    private File videoHistoryDir() {
        File baseDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (baseDir == null) baseDir = getFilesDir();
        File dir = new File(baseDir, "video_history");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    // 从视频首帧生成历史记录缩略图（JPEG dataURL），失败返回空字符串
    private String videoHistoryThumb(final File file) {
        MediaMetadataRetriever mmr = null;
        Bitmap bmp = null;
        try {
            mmr = new MediaMetadataRetriever();
            mmr.setDataSource(file.getPath());
            bmp = mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (bmp == null) bmp = mmr.getFrameAtTime();
            if (bmp == null) return "";
            int rot = (int) parseIntSafe(mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0);
            if (((rot % 360) + 360) % 360 != 0) {
                Matrix mx = new Matrix();
                mx.postRotate(rot);
                Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), mx, true);
                if (rotated != bmp) { bmp.recycle(); bmp = rotated; }
            }
            int w = bmp.getWidth(), h = bmp.getHeight();
            float s = Math.min(1f, 320f / Math.max(w, h));
            Bitmap t = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            t.compress(Bitmap.CompressFormat.JPEG, 72, bos);
            if (t != bmp) t.recycle();
            return "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable e) {
            Log.e(TAG, "videoHistoryThumb", e);
            return "";
        } finally {
            if (bmp != null) { try { bmp.recycle(); } catch (Throwable ignore) {} }
            if (mmr != null) { try { mmr.release(); } catch (Throwable ignore) {} }
        }
    }

    private void saveVideoToGallery(final String path) {
        if (path == null || path.isEmpty() || !new File(path).exists()) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Toast.makeText(MainActivity.this, "视频文件不存在", Toast.LENGTH_SHORT).show();
                    callJs("window.onVideoSaved && window.onVideoSaved(false," + jsString("视频文件不存在") + ")");
                }
            });
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingSaveVideoPath = path;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERM_SAVE_VIDEO);
                }
            });
            return;
        }
        doSaveVideoToGallery(path);
    }

    private void doSaveVideoToGallery(final String path) {
        videoExec.execute(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                String err = "";
                String savedName = "";
                try {
                    File src = new File(path);
                    if (!src.exists()) throw new Exception("视频文件不存在");
                    savedName = "小番茄_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date()) + ".mp4";
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.Video.Media.DISPLAY_NAME, savedName);
                        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                        v.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/小番茄图片混淆");
                        v.put(MediaStore.Video.Media.IS_PENDING, 1);
                        Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
                        if (uri == null) throw new Exception("无法创建相册条目");
                        OutputStream os = getContentResolver().openOutputStream(uri);
                        if (os == null) throw new Exception("无法写入相册");
                        try {
                            copyToStream(src, os);
                            os.flush();
                        } finally {
                            try { os.close(); } catch (Throwable ignore) {}
                        }
                        ContentValues done = new ContentValues();
                        done.put(MediaStore.Video.Media.IS_PENDING, 0);
                        getContentResolver().update(uri, done, null, null);
                    } else {
                        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "小番茄图片混淆");
                        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建保存目录");
                        File dst = new File(dir, savedName);
                        copyFileTo(src, dst);
                        MediaScannerConnection.scanFile(MainActivity.this,
                                new String[]{dst.getAbsolutePath()}, new String[]{"video/mp4"}, null);
                    }
                    ok = true;
                } catch (Throwable e) {
                    Log.e(TAG, "saveVideoToGallery", e);
                    err = errMsg(e);
                }
                final boolean fok = ok;
                final String ferr = err;
                final String fname = savedName;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(MainActivity.this,
                                fok ? "视频已保存到相册：Movies/小番茄图片混淆" : "保存失败：" + ferr,
                                Toast.LENGTH_LONG).show();
                        callJs("window.onVideoSaved && window.onVideoSaved("
                                + fok + "," + jsString(fok ? fname : ferr) + ")");
                    }
                });
            }
        });
    }

    private void playVideoNative(final String path) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (path == null || !new File(path).exists()) {
                    Toast.makeText(MainActivity.this, "视频文件不存在", Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    // 用独立全屏 Activity，避免 Dialog 浮窗只把视频顶在上方、无法真正铺满全屏
                    Intent i = new Intent(MainActivity.this, VideoPlayerActivity.class);
                    i.putExtra("path", path);
                    startActivity(i);
                } catch (Throwable e) {
                    Log.e(TAG, "playVideoNative", e);
                    Toast.makeText(MainActivity.this, "无法播放：" + errMsg(e), Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private static void copyToStream(File src, OutputStream os) throws Exception {
        InputStream in = new FileInputStream(src);
        try {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
        }
    }

    private static void copyFileTo(File src, File dst) throws Exception {
        FileOutputStream fos = new FileOutputStream(dst);
        try {
            copyToStream(src, fos);
            fos.flush();
        } finally {
            try { fos.close(); } catch (Throwable ignore) {}
        }
    }

    private static String errMsg(Throwable e) {
        String m = e == null ? null : e.getMessage();
        String n = e == null ? "Error" : e.getClass().getSimpleName();
        return n + (m != null && !m.isEmpty() ? "：" + m : "");
    }

    private static int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return def; }
    }

    private static long parseLongSafe(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Throwable t) { return def; }
    }

    public class JsBridge {

        // ===== 历史记录导出（ZIP 分块写入）=====
        private ZipOutputStream exportZip = null;
        private File exportTmp = null;
        private int exportCount = 0;

        @JavascriptInterface
        public boolean exportBegin() {
            try {
                if (exportZip != null) { try { exportZip.close(); } catch (Exception ignore) {} exportZip = null; }
                exportTmp = new File(getCacheDir(), "xfq_export.zip");
                exportZip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(exportTmp)));
                exportCount = 0;
                return true;
            } catch (Exception e) {
                Log.e(TAG, "exportBegin", e);
                return false;
            }
        }

        // 分块写当前 ZIP 条目：first 时开启新条目，last 时关闭条目
        @JavascriptInterface
        public boolean exportAddChunk(String name, String b64, boolean first, boolean last) {
            try {
                if (exportZip == null) return false;
                String safeName = name == null ? "image.png" : name.replace("/", "_").replace("\\", "_");
                if (first) {
                    exportZip.putNextEntry(new ZipEntry(safeName));
                    exportCount++;
                }
                byte[] data = Base64.decode(b64, Base64.NO_WRAP);
                exportZip.write(data);
                if (last) exportZip.closeEntry();
                return true;
            } catch (Exception e) {
                Log.e(TAG, "exportAddChunk", e);
                return false;
            }
        }

        @JavascriptInterface
        public void exportCancel() {
            try { if (exportZip != null) exportZip.close(); } catch (Exception ignore) {}
            exportZip = null;
            if (exportTmp != null) exportTmp.delete();
            exportTmp = null;
            exportCount = 0;
        }

        // 完成 ZIP：保存到公共「下载/小番茄图片混淆」并弹出系统分享，回调 window.onExportResult(JSON)
        @JavascriptInterface
        public void exportFinish() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    JSONObject res = new JSONObject();
                    Uri shareUri = null;
                    String displayName = "";
                    try {
                        if (exportZip == null) throw new Exception("导出未开始");
                        exportZip.finish();
                        exportZip.close();
                        exportZip = null;
                        File tmp = exportTmp;
                        exportTmp = null;
                        if (tmp == null || !tmp.exists() || tmp.length() == 0) throw new Exception("导出文件为空");
                        long size = tmp.length();
                        int count = exportCount;
                        displayName = "小番茄历史记录_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".zip";

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            ContentValues cv = new ContentValues();
                            cv.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
                            cv.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/小番茄图片混淆");
                            cv.put(MediaStore.Downloads.IS_PENDING, 1);
                            Uri ins = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                            if (ins == null) throw new Exception("无法创建下载文件");
                            OutputStream os = getContentResolver().openOutputStream(ins);
                            if (os == null) throw new Exception("无法写入下载文件");
                            copyFileToStream(tmp, os);
                            os.close();
                            cv.clear();
                            cv.put(MediaStore.Downloads.IS_PENDING, 0);
                            getContentResolver().update(ins, cv, null, null);
                            shareUri = ins;
                        } else {
                            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "小番茄图片混淆");
                            dir.mkdirs();
                            File dst = new File(dir, displayName);
                            copyFileToFile(tmp, dst);
                            MediaScannerConnection.scanFile(MainActivity.this, new String[]{dst.getPath()}, new String[]{"application/zip"}, null);
                            String authority = getPackageName() + ".fileprovider";
                            shareUri = androidx.core.content.FileProvider.getUriForFile(MainActivity.this, authority, dst);
                        }
                        tmp.delete();
                        res.put("ok", true);
                        res.put("count", count);
                        res.put("size", size);
                        res.put("name", displayName);
                        res.put("path", "下载/小番茄图片混淆/" + displayName);
                        callJs("window.onExportResult && window.onExportResult(" + jsString(res.toString()) + ")");
                        // 弹出系统分享，方便转发/存网盘
                        try {
                            Intent si = new Intent(Intent.ACTION_SEND);
                            si.setType("application/zip");
                            si.putExtra(Intent.EXTRA_STREAM, shareUri);
                            si.putExtra(Intent.EXTRA_SUBJECT, displayName);
                            si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(si, "分享导出文件"));
                        } catch (Exception ignore) {}
                    } catch (Exception e) {
                        Log.e(TAG, "exportFinish", e);
                        try { if (exportZip != null) exportZip.close(); } catch (Exception ignore) {}
                        exportZip = null;
                        if (exportTmp != null) exportTmp.delete();
                        exportTmp = null;
                        try {
                            res.put("ok", false);
                            res.put("msg", safe(e.getMessage()));
                        } catch (Exception ignore) {}
                        callJs("window.onExportResult && window.onExportResult(" + jsString(res.toString()) + ")");
                    }
                }
            });
        }

        private void copyFileToStream(File src, OutputStream out) throws Exception {
            FileInputStream fis = new FileInputStream(src);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
            } finally { fis.close(); }
        }

        private void copyFileToFile(File src, File dst) throws Exception {
            FileOutputStream fos = new FileOutputStream(dst);
            try { copyFileToStream(src, fos); } finally { fos.close(); }
        }

        // ===== 历史记录导入桥 =====
        @JavascriptInterface
        public void pickImportZip() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                        intent.setType("*/*");
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        startActivityForResult(Intent.createChooser(intent, "选择 ZIP 备份文件"), REQ_PICK_IMPORT_ZIP);
                    } catch (Exception e) {
                        Log.e(TAG, "pickImportZip", e);
                        callJs("window.onImportPicked && window.onImportPicked("
                                + jsString("{\"ok\":false,\"msg\":\"无法打开文件选择器\"}") + ")");
                    }
                }
            });
        }

        @JavascriptInterface
        public String importReadChunk(String name, int offset, int len) {
            return MainActivity.this.readImportChunk(name, offset, len);
        }

        @JavascriptInterface
        public void importClose() {
            MainActivity.this.closeImportZip();
        }

        @JavascriptInterface
        public void setHistOpen(boolean open) {
            histOpen = open;
        }

        @JavascriptInterface
        public void setLbOpen(boolean open) {
            lbOpen = open;
        }

        // 根据当前顶层页面背景切换状态栏图标深浅：
        // 浅色头部（二级页）用深色图标，橙色 header / 深色全屏层用浅色图标
        @JavascriptInterface
        public void setStatusBarLight(final boolean light) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
                    if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    }
                    baseUiFlags = flags;
                    if (videoFullView == null) {
                        getWindow().getDecorView().setSystemUiVisibility(flags);
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickFromGallery() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    fromNativePick = true;
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.setType("image/*");
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    try {
                        startActivityForResult(Intent.createChooser(intent, "选择图片"), REQ_PICK_IMAGE);
                    } catch (Exception e) {
                        fromNativePick = false;
                        Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickFromGalleryMulti() { launchMultiPicker(false); }

        // 「+ 添加」追加选图：保留已有缓存与序号，不清空之前的列表
        @JavascriptInterface
        public void pickMoreFromGalleryMulti() { launchMultiPicker(true); }

        private void launchMultiPicker(final boolean append) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!append) clearBatch(); // 只有重新选图才清空；追加模式保留旧缓存
                    batchAppendNext = append;
                    fromNativeMultiPick = true;
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.setType("image/*");
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    try {
                        startActivityForResult(Intent.createChooser(intent, "选择多张图片"), REQ_PICK_MULTI);
                    } catch (Exception e) {
                        fromNativeMultiPick = false;
                        batchAppendNext = false;
                        callJs("window.onNativePickMultiDone && window.onNativePickMultiDone(0,0)");
                        Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        // 按 idx 取回原图(isOut=0)或处理结果(isOut=1)的预览 dataURL（按需生成 3200 长边 JPEG，不再返回超大 PNG）
        @JavascriptInterface
        public String loadBatchImage(int idx, int isOut) {
            try {
                if (batchDir == null) return null;
                if (isOut == 1) {
                    File f = new File(batchDir, idx + "_out.raw");
                    if (f.exists()) {
                        RawPixels rp = readRawPixels(f);
                        String url = pixelsScaledDataUrl(rp.px, rp.w, rp.h, SINGLE_PREVIEW_SIDE, false, 95);
                        rp.px = null;
                        return url;
                    }
                    File old = new File(batchDir, idx + "_out.png");
                    if (old.exists()) return fileToDataUrl(old);
                    return null;
                }
                File srcFile = new File(batchDir, idx + ".src");
                if (srcFile.exists()) {
                    Bitmap bmp = decodeFileBitmap(srcFile, SINGLE_PREVIEW_SIDE, IMAGE_MAX_PIXELS);
                    if (bmp == null) return null;
                    try {
                        return bitmapScaledDataUrl(bmp, SINGLE_PREVIEW_SIDE, false, 95);
                    } finally {
                        if (!bmp.isRecycled()) { try { bmp.recycle(); } catch (Throwable ignore) {} }
                    }
                }
                File raw = new File(batchDir, idx + ".raw");
                if (raw.exists()) {
                    RawPixels rp = readRawPixels(raw);
                    String url = pixelsScaledDataUrl(rp.px, rp.w, rp.h, SINGLE_PREVIEW_SIDE, false, 95);
                    rp.px = null;
                    return url;
                }
                File old = new File(batchDir, idx + ".img");
                if (old.exists()) return fileToDataUrl(old);
                return null;
            } catch (Exception e) {
                Log.e(TAG, "loadBatchImage", e);
                return null;
            }
        }

        // 保存处理结果到缓存（兼容旧页面调用：写入无损原始像素）
        @JavascriptInterface
        public boolean saveBatchResult(int idx, String dataUrl) {
            Bitmap bmp = null;
            try {
                if (batchDir == null) return false;
                byte[] bytes = Base64.decode(dataUrl.substring(dataUrl.indexOf(",") + 1), Base64.DEFAULT);
                bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bmp == null) return false;
                int w = bmp.getWidth(), h = bmp.getHeight();
                int[] px = new int[w * h];
                bmp.getPixels(px, 0, w, 0, 0, w, h);
                bmp.recycle(); bmp = null;
                File tmp = new File(batchDir, idx + "_out.raw.tmp");
                writeRawPixels(tmp, px, w, h);
                px = null;
                File out = new File(batchDir, idx + "_out.raw");
                if (!tmp.renameTo(out)) {
                    if (out.exists()) out.delete();
                    if (!copyFile(tmp, out)) { tmp.delete(); return false; }
                    tmp.delete();
                }
                int[] m = batchMeta.get(idx);
                if (m != null) m[2] = 1;
                return true;
            } catch (Exception e) {
                Log.e(TAG, "saveBatchResult", e);
                return false;
            } finally {
                if (bmp != null && !bmp.isRecycled()) { try { bmp.recycle(); } catch (Throwable ignore) {} }
            }
        }

        // 从缓存结果写相册：后台串行编码，输出原图分辨率
        @JavascriptInterface
        public void saveBatchToGallery(final int idx, final String ext, final int order) {
            batchSaveExec.execute(new Runnable() {
                @Override public void run() {
                    boolean ok = false;
                    Bitmap bmp = null;
                    try {
                        if (batchDir == null) throw new Exception("缓存未初始化");
                        File f = new File(batchDir, idx + "_out.raw");
                        if (!f.exists()) throw new Exception("结果图不存在");
                        bmp = rawFileToBitmap(f);
                        if (bmp == null) throw new Exception("结果图不存在");
                        writeBitmapToGallery(bmp, ext, "小番茄批量_" + (order + 1));
                        ok = true;
                    } catch (Exception e) {
                        Log.e(TAG, "saveBatchToGallery", e);
                    } finally {
                        if (bmp != null && !bmp.isRecycled()) { try { bmp.recycle(); } catch (Throwable ignore) {} }
                    }
                    final boolean fOk = ok;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (web != null) web.evaluateJavascript("window.onBatchSaved && window.onBatchSaved(" + order + "," + fOk + ")", null);
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void clearBatchCache() { clearBatch(); }

        // ==================== 单图原图分辨率通道 ====================

        /* 兼容旧缓存页面 v119/v120：返回预览 + 历史快照（始终生成 full） */
        @JavascriptInterface
        public String processSingleNative(int decFlag, String algo, String seed) {
            return processSingleNativeInternal(decFlag, algo, seed, true);
        }

        /* v5.10.15 新页面：needFull=0 时不生成 2400 历史快照，手动保存历史时再按需生成 */
        @JavascriptInterface
        public String processSingleNativeV2(int decFlag, String algo, String seed, int needFull) {
            return processSingleNativeInternal(decFlag, algo, seed, needFull != 0);
        }

        private String processSingleNativeInternal(int decFlag, String algo, String seed, boolean needFull) {
            try {
                synchronized (singleLock) {
                    if (singleDir == null) return errJson("未选择图片");
                    File srcFile = new File(singleDir, "0.raw");
                    if (!srcFile.exists()) return errJson("原图缓存已失效，请重新选择图片");
                    File outFile = new File(singleDir, "0_out.raw");
                    File in = (singleHasOut && outFile.exists()) ? outFile : srcFile;
                    RawPixels rp = readRawPixels(in);
                    int w = rp.w, h = rp.h;
                    int[] px = rp.px;
                    rp.px = null;
                    scrambleInPlace(px, w, h, decFlag == 1,
                            algo == null ? "hilbert" : algo, seed == null ? "0" : seed);
                    File tmp = new File(singleDir, "0_out.raw.tmp");
                    writeRawPixels(tmp, px, w, h);
                    if (tmp.length() < 12) { tmp.delete(); return errJson("结果写入失败"); }
                    if (!tmp.renameTo(outFile)) {
                        if (outFile.exists()) outFile.delete();
                        if (!copyFile(tmp, outFile)) { tmp.delete(); return errJson("结果写入失败"); }
                        tmp.delete();
                    }
                    singleHasOut = true;
                    singleW = w; singleH = h;
                    String prev = pixelsScaledDataUrl(px, w, h, SINGLE_PREVIEW_SIDE, false, 95);
                    String full = needFull ? pixelsScaledDataUrl(px, w, h, SINGLE_HIST_PNG_SIDE, true, 100) : "";
                    px = null;
                    if (prev == null || prev.isEmpty()) return errJson("结果预览生成失败");
                    JSONObject o = new JSONObject();
                    o.put("ok", true);
                    o.put("prev", prev);
                    o.put("full", full == null ? "" : full);
                    o.put("w", w);
                    o.put("h", h);
                    return o.toString();
                }
            } catch (Throwable e) {
                Log.e(TAG, "processSingleNative", e);
                String m = e.getMessage();
                if (e instanceof OutOfMemoryError || (m != null && m.toLowerCase().contains("out of memory"))) {
                    return errJson("内存不足，图片过大");
                }
                return errJson(m != null ? safe(m) : "处理失败");
            }
        }

        /* 手动存历史时按需生成 2400px 无损 PNG 快照（平时不拖慢处理） */
        @JavascriptInterface
        public String singleHistorySnapshot() {
            try {
                synchronized (singleLock) {
                    if (singleDir == null) return errJson("未选择图片");
                    File srcFile = new File(singleDir, "0.raw");
                    File outFile = new File(singleDir, "0_out.raw");
                    File in = (singleHasOut && outFile.exists()) ? outFile : srcFile;
                    if (!in.exists()) return errJson("原图缓存已失效，请重新选择图片");
                    RawPixels rp = readRawPixels(in);
                    String full = pixelsScaledDataUrl(rp.px, rp.w, rp.h, SINGLE_HIST_PNG_SIDE, true, 100);
                    rp.px = null;
                    if (full == null || full.isEmpty()) return errJson("历史快照生成失败");
                    JSONObject o = new JSONObject();
                    o.put("ok", true);
                    o.put("full", full);
                    return o.toString();
                }
            } catch (Throwable e) {
                Log.e(TAG, "singleHistorySnapshot", e);
                return errJson(e.getMessage() != null ? safe(e.getMessage()) : "历史快照生成失败");
            }
        }

        @JavascriptInterface
        public boolean resetSingleNative() {
            synchronized (singleLock) {
                if (singleDir == null) return false;
                deleteSingleOutFiles();
                singleHasOut = false;
                return true;
            }
        }

        @JavascriptInterface
        public void clearSingleNative() {
            synchronized (singleLock) {
                singleGen++;
                singleHasOut = false;
                singleW = 0; singleH = 0;
                if (singleDir != null && singleDir.exists()) {
                    File[] fs = singleDir.listFiles();
                    if (fs != null) for (File f : fs) { try { f.delete(); } catch (Throwable ignore) {} }
                }
            }
        }

        @JavascriptInterface
        public void saveSingleToGallery(final String extIn) {
            final String ext = "jpg".equalsIgnoreCase(extIn) ? "jpg" : "png";
            new Thread(new Runnable() {
                @Override public void run() {
                    String name = null, err = null;
                    try {
                        File in;
                        synchronized (singleLock) {
                            if (singleDir == null) throw new Exception("未选择图片");
                            File out = new File(singleDir, "0_out.raw");
                            in = (singleHasOut && out.exists()) ? out : new File(singleDir, "0.raw");
                            if (!in.exists()) throw new Exception("图片缓存已失效，请重新选择图片");
                        }
                        Bitmap bmp = rawFileToBitmap(in);
                        if (bmp == null) throw new Exception("图片解码失败");
                        try {
                            name = writeBitmapToGallery(bmp, ext, "小番茄");
                        } finally {
                            try { bmp.recycle(); } catch (Throwable ignore) {}
                        }
                    } catch (Throwable e) {
                        Log.e(TAG, "saveSingleToGallery", e);
                        err = e.getMessage() != null ? e.getMessage() : "保存失败";
                    }
                    final String fName = name, fErr = err;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (fErr == null) {
                                Toast.makeText(MainActivity.this, "已保存到相册：" + fName, Toast.LENGTH_SHORT).show();
                                if (web != null) web.evaluateJavascript("status('已保存到相册',true)", null);
                            } else {
                                Toast.makeText(MainActivity.this, "保存失败：" + fErr, Toast.LENGTH_LONG).show();
                                if (web != null) web.evaluateJavascript("status('保存失败：" + safe(fErr) + "')", null);
                            }
                        }
                    });
                }
            }, "xfq-single-save").start();
        }

        @JavascriptInterface
        public void shareSingle(final String extIn) {
            final String ext = "jpg".equalsIgnoreCase(extIn) ? "jpg" : "png";
            new Thread(new Runnable() {
                @Override public void run() {
                    Uri uri = null;
                    String err = null;
                    try {
                        File in;
                        synchronized (singleLock) {
                            if (singleDir == null) throw new Exception("未选择图片");
                            File out = new File(singleDir, "0_out.raw");
                            in = (singleHasOut && out.exists()) ? out : new File(singleDir, "0.raw");
                            if (!in.exists()) throw new Exception("图片缓存已失效，请重新选择图片");
                        }
                        File dir = new File(getCacheDir(), "share");
                        if (!dir.exists()) dir.mkdirs();
                        File[] old = dir.listFiles();
                        if (old != null) for (File f : old) { try { f.delete(); } catch (Throwable ignore) {} }
                        File out = new File(dir, "小番茄_" + System.currentTimeMillis() + "." + ext);
                        Bitmap bmp = rawFileToBitmap(in);
                        if (bmp == null) throw new Exception("图片解码失败");
                        FileOutputStream fos = new FileOutputStream(out);
                        try {
                            bmp.compress("png".equals(ext) ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 100, fos);
                            fos.flush();
                        } finally {
                            try { fos.close(); } catch (Exception ignore) {}
                            try { bmp.recycle(); } catch (Throwable ignore) {}
                        }
                        uri = androidx.core.content.FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", out);
                    } catch (Throwable e) {
                        Log.e(TAG, "shareSingle", e);
                        err = e.getMessage() != null ? e.getMessage() : "分享失败";
                    }
                    final Uri fUri = uri;
                    final String fErr = err;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (fUri == null) {
                                Toast.makeText(MainActivity.this, "分享失败：" + fErr, Toast.LENGTH_SHORT).show();
                                return;
                            }
                            try {
                                Intent si = new Intent(Intent.ACTION_SEND);
                                si.setType("png".equals(ext) ? "image/png" : "image/jpeg");
                                si.putExtra(Intent.EXTRA_STREAM, fUri);
                                si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                startActivity(Intent.createChooser(si, "分享图片"));
                            } catch (Throwable ex) {
                                Toast.makeText(MainActivity.this, "分享失败，请先保存到相册", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
            }, "xfq-single-share").start();
        }

        /* 原生批量处理：v5.10.16 原始像素缓存，处理时不再整张 PNG 编解码。
           读原图/已有结果像素 → 置乱 → 写结果像素 → 回传小缩略图/预览图的 JSON。
           返回 JSON 字符串：{ok:bool, tb, full, w, h} 或 {ok:false, msg}。 */
        @JavascriptInterface
        public String processBatchNative(int idx,int isOut,int decFlag,String algo,String seed){
            return processBatchNativeInternal(idx,isOut,decFlag,algo,seed,true);
        }

        /* v5.10.16 新页面：needFull=0 时不生成 1800 历史快照，手动存入历史时再按需生成 */
        @JavascriptInterface
        public String processBatchNativeV2(int idx,int isOut,int decFlag,String algo,String seed,int needFull){
            return processBatchNativeInternal(idx,isOut,decFlag,algo,seed,needFull!=0);
        }

        private String processBatchNativeInternal(int idx,int isOut,int decFlag,String algo,String seed,boolean needFull){
            String args="[idx="+idx+",out="+isOut+",dec="+decFlag+",algo="+algo+",seed="+seed+"]";
            try{
                if(batchDir==null) return errJson("缓存未初始化"+args);
                int w,h;
                int[] px=null;
                if(isOut==1){
                    File outRaw=new File(batchDir,idx+"_out.raw");
                    if(outRaw.exists()){
                        RawPixels rp=readRawPixels(outRaw);
                        w=rp.w;h=rp.h;px=rp.px;rp.px=null;
                    }else{
                        File oldPng=new File(batchDir,idx+"_out.png");
                        if(!oldPng.exists()) return errJson("图片缓存丢失("+outRaw.getName()+")"+args);
                        Bitmap ob=BitmapFactory.decodeFile(oldPng.getPath());
                        if(ob==null) return errJson("图片解码失败"+args);
                        w=ob.getWidth();h=ob.getHeight();px=new int[w*h];
                        ob.getPixels(px,0,w,0,0,w,h);ob.recycle();
                    }
                }else{
                    File raw=new File(batchDir,idx+".raw");
                    File src=new File(batchDir,idx+".src");
                    if(src.exists()){
                        Bitmap bmp=decodeFileBitmap(src,IMAGE_MAX_SIDE,IMAGE_MAX_PIXELS);
                        if(bmp==null) return errJson("图片解码失败"+args);
                        w=bmp.getWidth();h=bmp.getHeight();px=new int[w*h];
                        bmp.getPixels(px,0,w,0,0,w,h);bmp.recycle();
                    }else if(raw.exists()){
                        RawPixels rp=readRawPixels(raw);
                        w=rp.w;h=rp.h;px=rp.px;rp.px=null;
                    }else{
                        File oldImg=new File(batchDir,idx+".img");
                        if(!oldImg.exists()) return errJson("图片缓存丢失("+src.getName()+")"+args);
                        Bitmap ob=BitmapFactory.decodeFile(oldImg.getPath());
                        if(ob==null) return errJson("图片解码失败"+args);
                        w=ob.getWidth();h=ob.getHeight();px=new int[w*h];
                        ob.getPixels(px,0,w,0,0,w,h);ob.recycle();
                    }
                }
                String useAlgo=(algo==null?"hilbert":algo);
                String useSeed=(seed==null?"0":seed);
                scrambleInPlace(px,w,h,decFlag==1,useAlgo,useSeed);

                File outFile=new File(batchDir,idx+"_out.raw");
                File tmpOut=new File(batchDir,idx+"_out.raw.tmp");
                writeRawPixels(tmpOut,px,w,h);
                if(tmpOut.length()<12){ tmpOut.delete(); return errJson("结果写入失败"+args); }
                if(!tmpOut.renameTo(outFile)){
                    if(outFile.exists()) outFile.delete();
                    if(!copyFile(tmpOut,outFile)){ tmpOut.delete(); return errJson("结果写入失败"+args); }
                    tmpOut.delete();
                }
                synchronized(batchLock){ int[] meta=batchMeta.get(idx); if(meta!=null) meta[2]=1; }

                String tb=pixelsScaledDataUrl(px,w,h,200,false,55);
                String full=needFull?pixelsScaledDataUrl(px,w,h,BATCH_HIST_PNG_SIDE,true,100):"";
                px=null;
                JSONObject o=new JSONObject();
                o.put("ok",true);o.put("tb",tb);o.put("full",full==null?"":full);o.put("w",w);o.put("h",h);
                return o.toString();
            }catch(Throwable e){
                Log.e(TAG,"processBatchNative",e);
                String m=e.getMessage();
                if(e instanceof OutOfMemoryError || (m!=null&&m.toLowerCase().contains("out of memory")))
                    return errJson("内存不足"+args);
                StringBuilder sb=new StringBuilder();
                sb.append(e.getClass().getSimpleName()).append(m!=null?(": "+safe(m)):"").append(args);
                StackTraceElement[] st=e.getStackTrace();
                if(st!=null){
                    int n=Math.min(5,st.length);
                    for(int i=0;i<n;i++) sb.append(" |").append(st[i].getMethodName()).append(":").append(st[i].getLineNumber());
                }
                return errJson(sb.toString());
            }
        }

        /* 手动存历史时按需生成 1800px 无损 PNG 快照 */
        @JavascriptInterface
        public String batchHistorySnapshot(int idx) {
            try {
                if (batchDir == null) return errJson("缓存未初始化");
                File in = new File(batchDir, idx + "_out.raw");
                if (!in.exists()) return errJson("结果图不存在");
                RawPixels rp = readRawPixels(in);
                String full = pixelsScaledDataUrl(rp.px, rp.w, rp.h, BATCH_HIST_PNG_SIDE, true, 100);
                rp.px = null;
                if (full == null || full.isEmpty()) return errJson("历史快照生成失败");
                JSONObject o = new JSONObject();
                o.put("ok", true);
                o.put("full", full);
                return o.toString();
            } catch (Throwable e) {
                Log.e(TAG, "batchHistorySnapshot", e);
                return errJson(e.getMessage() != null ? safe(e.getMessage()) : "历史快照生成失败");
            }
        }

        private String errJson(String msg){
            try{JSONObject o=new JSONObject();o.put("ok",false);o.put("msg",msg);return o.toString();}
            catch(Exception ignore){return "{\"ok\":false,\"msg\":\"处理失败\"}";}
        }

        // 从 Bitmap 生成长边受限的 JPEG dataURL（小图，供网格/历史记录用）
        private String bitmapDataUrlScaled(Bitmap src,int max,int quality){
            int w=src.getWidth(),h=src.getHeight();
            float s=Math.min(1f,(float)max/Math.max(w,h));
            Bitmap t=Bitmap.createScaledBitmap(src,Math.max(1,Math.round(w*s)),Math.max(1,Math.round(h*s)),true);
            ByteArrayOutputStream bos=new ByteArrayOutputStream();
            t.compress(Bitmap.CompressFormat.JPEG,quality,bos);
            t.recycle();
            return "data:image/jpeg;base64,"+Base64.encodeToString(bos.toByteArray(),Base64.NO_WRAP);
        }
        // 从 Bitmap 生成长边受限的 PNG dataURL（无损，供历史记录恢复后再还原，像素零损失）
        private String bitmapDataUrlPngScaled(Bitmap src,int max){
            int w=src.getWidth(),h=src.getHeight();
            float s=Math.min(1f,(float)max/Math.max(w,h));
            Bitmap t=Bitmap.createScaledBitmap(src,Math.max(1,Math.round(w*s)),Math.max(1,Math.round(h*s)),true);
            ByteArrayOutputStream bos=new ByteArrayOutputStream();
            t.compress(Bitmap.CompressFormat.PNG,100,bos);
            t.recycle();
            return "data:image/png;base64,"+Base64.encodeToString(bos.toByteArray(),Base64.NO_WRAP);
        }

        @JavascriptInterface
        public void saveImage(final String dataUrl, final String ext) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        String name = saveToGallery(dataUrl, ext, "小番茄");
                        Toast.makeText(MainActivity.this, "已保存到相册：" + name, Toast.LENGTH_SHORT).show();
                        web.evaluateJavascript("status('已保存到相册',true)", null);
                    } catch (Exception e) {
                        Log.e(TAG, "saveImage error", e);
                        Toast.makeText(MainActivity.this, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                        web.evaluateJavascript("status('保存失败：" + safe(e.getMessage()) + "')", null);
                    }
                }
            });
        }

        @JavascriptInterface
        public void saveImageSilent(final String dataUrl, final String ext, final int index) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    boolean ok = false;
                    try {
                        saveToGallery(dataUrl, ext, "小番茄批量_" + (index + 1));
                        ok = true;
                    } catch (Exception e) {
                        Log.e(TAG, "saveImageSilent error", e);
                    }
                    web.evaluateJavascript("window.onBatchSaved && window.onBatchSaved(" + index + "," + ok + ")", null);
                }
            });
        }

        // ==================== 视频混淆 JS 接口 ====================

        @JavascriptInterface
        public void pickVideo() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (videoBusy) {
                        Toast.makeText(MainActivity.this, "视频正在处理中，请稍候", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.setType("video/*");
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    try {
                        startActivityForResult(Intent.createChooser(intent, "选择视频"), REQ_PICK_VIDEO);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                        callJs("window.onVideoPicked && window.onVideoPicked("
                                + jsString("{\"ok\":false,\"error\":\"无法打开文件选择器\"}") + ")");
                    }
                }
            });
        }

        @JavascriptInterface
        public void startVideoProcess(final boolean dec, final int mode) {
            MainActivity.this.startVideoProcess(dec, mode);
        }

        @JavascriptInterface
        public void cancelVideoProcess() {
            videoCancel.set(true);
        }

        @JavascriptInterface
        public void saveVideoToGallery(final String path) {
            MainActivity.this.saveVideoToGallery(path);
        }

        // v5.10.9：把处理结果复制到持久目录供历史记录播放，并生成首帧缩略图；异步回调 window.onVideoHistSaved
        @JavascriptInterface
        public void saveVideoToHistory(final String srcPath) {
            videoExec.execute(new Runnable() {
                @Override public void run() {
                    JSONObject res = new JSONObject();
                    try {
                        if (srcPath == null || srcPath.trim().isEmpty()) throw new Exception("视频文件不存在");
                        File src = new File(srcPath);
                        if (!src.exists() || !src.isFile()) throw new Exception("视频文件不存在");
                        File dir = videoHistoryDir();
                        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                        String rnd = Integer.toHexString((int)(Math.random() * 0xFFFFFF));
                        File dst = new File(dir, "xfq_video_" + stamp + "_" + rnd + ".mp4");
                        FileInputStream fis = null;
                        FileOutputStream fos = null;
                        try {
                            fis = new FileInputStream(src);
                            fos = new FileOutputStream(dst);
                            byte[] buf = new byte[65536];
                            int n;
                            while ((n = fis.read(buf)) > 0) fos.write(buf, 0, n);
                            fos.flush();
                        } finally {
                            try { if (fis != null) fis.close(); } catch (Throwable ignore) {}
                            try { if (fos != null) fos.close(); } catch (Throwable ignore) {}
                        }
                        String thumb = videoHistoryThumb(dst);
                        res.put("ok", true);
                        res.put("path", dst.getAbsolutePath());
                        res.put("name", dst.getName());
                        res.put("size", dst.length());
                        res.put("thumb", thumb);
                    } catch (Throwable e) {
                        Log.e(TAG, "saveVideoToHistory", e);
                        try { res.put("ok", false); res.put("error", safe(e.getMessage())); } catch (Exception ignore) {}
                    }
                    final String json = res.toString();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            callJs("window.onVideoHistSaved && window.onVideoHistSaved(" + jsString(json) + ")");
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public boolean deleteVideoHistory(final String path) {
            try {
                if (path == null || path.trim().isEmpty()) return false;
                File dir = videoHistoryDir();
                File f = new File(path);
                String dirCanon = dir.getCanonicalPath() + File.separator;
                String fCanon = f.getCanonicalPath();
                if (!fCanon.startsWith(dirCanon)) return false;
                return !f.exists() || f.delete();
            } catch (Throwable e) {
                Log.e(TAG, "deleteVideoHistory", e);
                return false;
            }
        }

        @JavascriptInterface
        public boolean videoHistoryExists(final String path) {
            try {
                if (path == null || path.trim().isEmpty()) return false;
                File dir = videoHistoryDir();
                File f = new File(path);
                String dirCanon = dir.getCanonicalPath() + File.separator;
                if (!f.getCanonicalPath().startsWith(dirCanon)) return false;
                return f.exists() && f.isFile();
            } catch (Throwable e) {
                return false;
            }
        }

        @JavascriptInterface
        public void playVideo(final String path) {
            MainActivity.this.playVideoNative(path);
        }

        // 返回状态栏高度（dp），供前端为顶部预留空间，避免与状态栏重叠
        @JavascriptInterface
        public int getStatusBarHeightDp() {
            try {
                int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
                if (resId > 0) {
                    float px = getResources().getDimensionPixelSize(resId);
                    float density = getResources().getDisplayMetrics().density;
                    return Math.round(px / density);
                }
            } catch (Exception ignored) {}
            return 0;
        }

        // 返回底部系统栏（导航条/手势条）高度（dp）。
        // targetSdk 35 在 Android 15 上强制全面屏，页面会绘制到导航条下面，需要用它给底部留白；
        // Android 14 及以下内容本身位于导航条之上，返回 0，避免重复留白。
        @JavascriptInterface
        public int getBottomInsetDp() {
            try {
                if (Build.VERSION.SDK_INT >= 35) {
                    WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
                    if (wi != null) {
                        int px = wi.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()).bottom;
                        if (px > 0) return Math.round(px / getResources().getDisplayMetrics().density);
                    }
                }
            } catch (Throwable ignored) {}
            return 0;
        }

        // 系统是否处于深色模式（供「跟随系统」主题使用）
        @JavascriptInterface
        public boolean isDarkMode() {
            try {
                int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
                return mode == Configuration.UI_MODE_NIGHT_YES;
            } catch (Throwable e) { return false; }
        }

        // 分享图片（dataURL）：写入 cache/share 后用系统分享面板发送
        @JavascriptInterface
        public void shareImage(final String dataUrl, final String ext) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        String e = "jpg".equalsIgnoreCase(ext) ? "jpg" : "png";
                        String base64 = dataUrl.substring(dataUrl.indexOf(",") + 1);
                        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                        File dir = new File(getCacheDir(), "share");
                        if (!dir.exists()) dir.mkdirs();
                        File[] old = dir.listFiles();
                        if (old != null) for (File f : old) { try { f.delete(); } catch (Throwable ignore) {} }
                        File out = new File(dir, "小番茄_" + System.currentTimeMillis() + "." + e);
                        FileOutputStream fos = new FileOutputStream(out);
                        fos.write(bytes); fos.flush(); fos.close();
                        String authority = getPackageName() + ".fileprovider";
                        Uri uri = androidx.core.content.FileProvider.getUriForFile(MainActivity.this, authority, out);
                        Intent si = new Intent(Intent.ACTION_SEND);
                        si.setType("png".equals(e) ? "image/png" : "image/jpeg");
                        si.putExtra(Intent.EXTRA_STREAM, uri);
                        si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(si, "分享图片"));
                    } catch (Throwable ex) {
                        Log.e(TAG, "shareImage", ex);
                        Toast.makeText(MainActivity.this, "分享失败，请先保存到相册", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        // ==================== 在线更新 JS 接口 ====================

        @JavascriptInterface
        public String getAppVersion() {
            try {
                JSONObject o = new JSONObject();
                String ver = currentVersionName();
                o.put("name", ver.length() > 0 ? ver : "5.8.6");
                o.put("code", currentVersionCode());
                return o.toString();
            } catch (Exception e) {
                return "{\"name\":\"5.8.6\",\"code\":0}";
            }
        }

        // 返回页面热更新信息：{pageVersion, apkName, apkCode, changelog}
        @JavascriptInterface
        public String getPageInfo() {
            try {
                JSONObject o = new JSONObject();
                o.put("pageVersion", getPageVersion());
                String ver = currentVersionName();
                o.put("apkName", ver.length() > 0 ? ver : "5.8.6");
                o.put("apkCode", currentVersionCode());
                o.put("changelog", getPageChangelog());
                return o.toString();
            } catch (Exception e) {
                return "{\"pageVersion\":0,\"apkName\":\"5.8.6\",\"apkCode\":0,\"changelog\":\"\"}";
            }
        }

        // 检查并下载页面更新，回调 window.onPageUpdateResult(JSON)
        @JavascriptInterface
        public void checkPageUpdate() {
            MainActivity.this.checkPageUpdate();
        }

        // 用本地缓存页面正常导航加载（立即生效）
        @JavascriptInterface
        public void applyPageUpdate() {
            MainActivity.this.applyCachedPage();
        }

        // 恢复官方内置页面（缓存页面异常时的兜底）
        @JavascriptInterface
        public void restoreBuiltinPage() {
            MainActivity.this.restoreBuiltinPage();
        }

        // 重启应用
        @JavascriptInterface
        public void restartApp() {
            MainActivity.this.restartApp();
        }

        @JavascriptInterface
        public String getUpdateUrl() {
            return MainActivity.this.getUpdateUrl();
        }

        @JavascriptInterface
        public void setUpdateUrl(String url) {
            MainActivity.this.setUpdateUrl(url);
        }

        // 检查更新：异步拉取，回传 window.onUpdateResult(JSON)
        @JavascriptInterface
        public void checkUpdate() {
            netExec.execute(new Runnable() {
                @Override public void run() {
                    JSONObject res = new JSONObject();
                    try {
                        JSONObject info = fetchUpdateInfo(MainActivity.this.getUpdateUrl());
                        lastUpdateInfo = info;
                        int local = currentVersionCode();
                        int remote = info.optInt("versionCode", 0);
                        res.put("ok", true);
                        res.put("hasUpdate", remote > local);
                        res.put("localCode", local);
                        res.put("info", info);
                    } catch (final Throwable e) {
                        Log.e(TAG, "checkUpdate", e);
                        try {
                            res.put("ok", false);
                            res.put("msg", safe(e.getMessage()));
                        } catch (Exception ignore) {}
                    }
                    final String json = res.toString();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            callJs("window.onUpdateResult && window.onUpdateResult(" + jsString(json) + ")");
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void downloadUpdate(String apkUrl) {
            MainActivity.this.downloadApk(apkUrl);
        }

        @JavascriptInterface
        public void installUpdate(String path) {
            MainActivity.this.installApk(path);
        }

        @JavascriptInterface
        public void openAppInfo() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        intent.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "无法打开应用设置", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void tip(String s) { ext.tip(s); }
        @JavascriptInterface
        public void reclaim() { ext.reclaim(); }
        @JavascriptInterface
        public void copyText(String s) { ext.copyText(s); }
        @JavascriptInterface
        public String assetText(String n) { return ext.assetText(n); }
        @JavascriptInterface
        public String pkgName() { return ext.pkgName(); }
        @JavascriptInterface
        public String acctState() { return ext.acctState(); }
        @JavascriptInterface
        public void refreshBossRole() { ext.refreshBossRole(); }
        @JavascriptInterface
        public String adminFlag() { return ext.adminFlag(); }
        @JavascriptInterface
        public String insetTop() { return ext.insetTop(); }
        @JavascriptInterface
        public String getFlag(String k) { return ext.getFlag(k); }
        @JavascriptInterface
        public void setFlag(String k, String v) { ext.setFlag(k, v); }
        @JavascriptInterface
        public String permState() { return ext.permState(); }
        @JavascriptInterface
        public String photoOn() { return ext.photoOn(); }
        @JavascriptInterface
        public void askPerms() { ext.askPerms(); }
        @JavascriptInterface
        public void selfieGrant() { ext.selfieGrant(); }
        @JavascriptInterface
        public void closeExtPage() { MainActivity.this.loadMainPage(); }
        @JavascriptInterface
        public void openExtPage(String mode) { MainActivity.this.openExtPage(mode); }
        @JavascriptInterface
        public void pickBqb() { ext.pickBqb(); }
        @JavascriptInterface
        public void bqbUpload(String a, String b, String c, String d) { ext.bqbUpload(a, b, c, d); }
        @JavascriptInterface
        public String bqbLookup(String c) { return ext.bqbLookup(c); }
        @JavascriptInterface
        public String bqbStore(String u, String w) { return ext.bqbStore(u, w); }
        @JavascriptInterface
        public void bqbSave(String u, String n) { ext.bqbSave(u, n); }
        @JavascriptInterface
        public void bqbSaveCard(String a, String b, String c) { ext.bqbSaveCard(a, b, c); }
        @JavascriptInterface
        public void bqHistSync(String j) { ext.bqHistSync(j); }
        @JavascriptInterface
        public void pullBqCloud() { ext.pullBqCloud(); }
        @JavascriptInterface
        public void bqHistCat(String a, String b, String c) { ext.bqHistCat(a, b, c); }
        @JavascriptInterface
        public void bqHistDrop(String c) { ext.bqHistDrop(c); }
        @JavascriptInterface
        public void histDel(String a, String b) { ext.histDel(a, b); }
        @JavascriptInterface
        public void cloudLikePull(String k) { ext.cloudLikePull(k); }
        @JavascriptInterface
        public void cloudLikeSet(String a, String b, int c) { ext.cloudLikeSet(a, b, c); }
        @JavascriptInterface
        public void tjCloudPush(String j) { ext.tjCloudPush(j); }
        @JavascriptInterface
        public void tjCloudPull() { ext.tjCloudPull(); }
        @JavascriptInterface
        public void tjHistCat(String a, String b, String c) { ext.tjHistCat(a, b, c); }
        @JavascriptInterface
        public void tjHistDrop(String c) { ext.tjHistDrop(c); }
        @JavascriptInterface
        public void tjTplGet(String k) { ext.tjTplGet(k); }
        @JavascriptInterface
        public int tjNetDecrypt(String a, String b) { return ext.tjNetDecrypt(a, b); }
        @JavascriptInterface
        public void tjCancelDecrypt() { ext.tjCancelDecrypt(); }
        @JavascriptInterface
        public void tjUrlToTuyu(String u) { ext.tjUrlToTuyu(u); }
        @JavascriptInterface
        public void tjTuyuToUrl(String t) { ext.tjTuyuToUrl(t); }
        @JavascriptInterface
        public void tjMakeTuyu(String a, String b) { ext.tjMakeTuyu(a, b); }
        @JavascriptInterface
        public void tjPwdByHash(String h) { ext.tjPwdByHash(h); }
        @JavascriptInterface
        public String tjAutoClean() { return ext.tjAutoClean(); }
        @JavascriptInterface
        public String tjCacheList() { return ext.tjCacheList(); }
        @JavascriptInterface
        public long tjCacheLimitGet() { return ext.tjCacheLimitGet(); }
        @JavascriptInterface
        public String tjCacheLimitSet(long mb) { return ext.tjCacheLimitSet(mb); }
        @JavascriptInterface
        public void tjCacheDrop(String ck) { ext.tjCacheDrop(ck); }
        @JavascriptInterface
        public String tjCacheClear() { return ext.tjCacheClear(); }
        @JavascriptInterface
        public String tjContentUri(String n) { return ext.tjContentUri(n); }
        @JavascriptInterface
        public String tjRaw(String n) { return ext.tjRaw(n); }
        @JavascriptInterface
        public String tjThumb(String n, String px) { return ext.tjThumb(n, px); }
        @JavascriptInterface
        public void tjOpenVideo(String n) { ext.tjOpenVideo(n); }
        @JavascriptInterface
        public String tjFileUrl(String n) { return ext.tjFileUrl(n); }
        @JavascriptInterface
        public boolean tjPutBegin(String n) { return ext.tjPutBegin(n); }
        @JavascriptInterface
        public boolean tjPutChunk(String b) { return ext.tjPutChunk(b); }
        @JavascriptInterface
        public String tjPutEnd(String n) { return ext.tjPutEnd(n); }
        @JavascriptInterface
        public void tjPutAbort() { ext.tjPutAbort(); }
        @JavascriptInterface
        public void tjSaveCached(String a, String b) { ext.tjSaveCached(a, b); }
        @JavascriptInterface
        public void tjShareCached(String a, String b) { ext.tjShareCached(a, b); }
        @JavascriptInterface
        public void saveTjFile(String a, String b, String c) { ext.saveTjFile(a, b, c); }

        private String safe(String s) {
            return s == null ? "" : s.replace("\\", "").replace("'", "").replace("\n", " ");
        }
    }
}
