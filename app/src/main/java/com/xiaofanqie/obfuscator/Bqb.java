package com.xiaofanqie.obfuscator;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/* JADX INFO: loaded from: classes.dex */
public class Bqb {
    private static final int CONNECT_MS = 20000;
    private static SSLSocketFactory LOOSE = null;
    public static final long MAX_BQB = 5242880;
    public static final long MAX_GONGUI = 5242880;
    public static final long MAX_WOFENG = 52428800;
    public static final long MAX_XIXI = 5242880;
    private static final int READ_MS = 180000;

    public interface Cb {
        void step(int i, String str);
    }

    public static String upload(File file, String str, String str2, Cb cb) throws Exception {
        if (file == null || !file.exists()) {
            throw new Exception("文件不存在");
        }
        boolean zIsVideo = isVideo(file.getName());
        if ("bqb".equals(str)) {
            return upBqb(file, cb);
        }
        if ("wofeng".equals(str)) {
            return upWofeng(file, str2, zIsVideo, cb);
        }
        if ("xixi".equals(str)) {
            return upXixi(file, cb);
        }
        if ("gongui".equals(str)) {
            return upGongui(file, zIsVideo, cb);
        }
        throw new Exception("未知通道");
    }

    public static String linkOf(String str, String str2, boolean z) {
        if ("bqb".equals(str)) {
            StringBuilder sb = new StringBuilder("https://bqb-edge.caozhilou.cn/");
            sb.append(str2);
            sb.append(z ? ".mp4" : ".png");
            return sb.toString();
        }
        if (!"wofeng".equals(str)) {
            return "";
        }
        StringBuilder sb2 = new StringBuilder("https://pro-cs-freq.udeskcs.com/icon/tid26/");
        sb2.append(str2);
        sb2.append(z ? ".mp4" : ".png");
        return sb2.toString();
    }

    private static String upBqb(File file, Cb cb) throws Exception {
        String strPostFile = postFile("https://bqbjk.caozhilou.cn/", null, file, "file", file.getName(), mimeOf(file.getName()), cb);
        String strJget = jget(strPostFile, "fileName");
        if (strJget == null || strJget.length() == 0) {
            throw new Exception(errOf(strPostFile, "上传失败"));
        }
        StringBuilder sb = new StringBuilder("https://bqb-edge.caozhilou.cn/");
        sb.append(strJget);
        sb.append(isVideo(file.getName()) ? ".mp4" : ".png");
        return sb.toString();
    }

    private static String upWofeng(File file, String str, boolean z, Cb cb) throws Exception {
        String strHttpGet = httpGet("https://udesk.test.caozhilou.cn/spa1/file_upload_policy?marking=web.mg.rich_editor_copy&key=1", null);
        String strJget = jget(strHttpGet, "host");
        String strJget2 = jget(strHttpGet, "policy");
        String strJget3 = jget(strHttpGet, "signature");
        String strJget4 = jget(strHttpGet, "dir");
        if (strJget == null || strJget2 == null || strJget3 == null) {
            throw new Exception("通道繁忙，稍后再试");
        }
        if (strJget4 == null) {
            strJget4 = "icon/tid26/";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(strJget4);
        sb.append(str);
        sb.append(z ? ".mp4" : ".png");
        String string = sb.toString();
        LinkedHashMap linkedHashMap = new LinkedHashMap();
        linkedHashMap.put("key", string);
        linkedHashMap.put("policy", strJget2);
        linkedHashMap.put("OSSAccessKeyId", "LTAI5t6yX5M8PcbrAdeugTWP");
        linkedHashMap.put("signature", strJget3);
        linkedHashMap.put("success_action_status", "200");
        StringBuilder sb2 = new StringBuilder();
        sb2.append(str);
        sb2.append(z ? ".mp4" : ".png");
        postFile(strJget, linkedHashMap, file, "file", sb2.toString(), mimeOf(file.getName()), cb);
        return strJget + "/" + string;
    }

    private static String upXixi(File file, Cb cb) throws Exception {
        String strPostFile = postFile("https://cac.opple.com/yc-media/servlet/upload", null, file, "file", file.getName(), mimeOf(file.getName()), cb);
        String strJget = jget(strPostFile, "url");
        if (strJget == null || strJget.length() == 0) {
            throw new Exception(errOf(strPostFile, "上传失败"));
        }
        return "https://cac.opple.com" + strJget + "#." + extOf(file.getName());
    }

    private static String upGongui(File file, boolean z, Cb cb) throws Exception {
        String strJget = jget(httpPost("https://gongui.test.caozhilou.cn/commonrail/api/rest-api/qiniu/uToken.json", null, null), "token");
        if (strJget == null) {
            throw new Exception("通道未开放");
        }
        LinkedHashMap linkedHashMap = new LinkedHashMap();
        linkedHashMap.put("token", strJget);
        String strPostFile = postFile("https://upload.qiniup.com", linkedHashMap, file, "file", file.getName(), mimeOf(file.getName()), cb);
        String strJget2 = jget(strPostFile, "hash");
        if (strJget2 == null) {
            throw new Exception(errOf(strPostFile, "上传失败"));
        }
        return "https://static2.51gonggui.com/" + strJget2 + "#." + extOf(file.getName());
    }

    public static String store(String str, String str2) {
        try {
            return httpPost("https://xixikefu-edge.test.caozhilou.cn/url/store", "{\"url\":" + q(str) + ",\"watermark\":" + q(str2) + "}", "application/json");
        } catch (Throwable unused) {
            return "";
        }
    }

    public static String lookup(String str) {
        try {
            String strHttpGet = httpGet("https://xixikefu-edge.test.caozhilou.cn/url/get?watermark=" + URLEncoder.encode(str, "UTF-8"), null);
            String strJget = jget(strHttpGet, "url");
            if (strJget == null || strJget.length() <= 0) {
                return (strHttpGet == null || !strHttpGet.startsWith("http")) ? "" : strHttpGet;
            }
            return strJget;
        } catch (Throwable unused) {
            return "";
        }
    }

    private static SSLSocketFactory loose() {
        SSLSocketFactory sSLSocketFactory = LOOSE;
        if (sSLSocketFactory != null) {
            return sSLSocketFactory;
        }
        try {
            TrustManager[] trustManagerArr = {new X509TrustManager() { // from class: com.siyecao.app.Bqb.1
                @Override // javax.net.ssl.X509TrustManager
                public void checkClientTrusted(X509Certificate[] x509CertificateArr, String str) {
                }

                @Override // javax.net.ssl.X509TrustManager
                public void checkServerTrusted(X509Certificate[] x509CertificateArr, String str) {
                }

                @Override // javax.net.ssl.X509TrustManager
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext sSLContext = SSLContext.getInstance("TLS");
            sSLContext.init(null, trustManagerArr, new SecureRandom());
            LOOSE = sSLContext.getSocketFactory();
        } catch (Throwable unused) {
            LOOSE = null;
        }
        return LOOSE;
    }

    public static HttpURLConnection openConn(String str) throws Exception {
        HttpURLConnection httpURLConnection = (HttpURLConnection) new URL(str).openConnection();
        if (httpURLConnection instanceof HttpsURLConnection) {
            HttpsURLConnection httpsURLConnection = (HttpsURLConnection) httpURLConnection;
            SSLSocketFactory sSLSocketFactoryLoose = loose();
            if (sSLSocketFactoryLoose != null) {
                httpsURLConnection.setSSLSocketFactory(sSLSocketFactoryLoose);
            }
            httpsURLConnection.setHostnameVerifier(new HostnameVerifier() { // from class: com.siyecao.app.Bqb.2
                @Override // javax.net.ssl.HostnameVerifier
                public boolean verify(String str2, SSLSession sSLSession) {
                    return true;
                }
            });
        }
        return httpURLConnection;
    }

    private static String httpGet(String str, Map<String, String> map) throws Exception {
        HttpURLConnection httpURLConnectionOpenConn = openConn(str);
        httpURLConnectionOpenConn.setConnectTimeout(CONNECT_MS);
        httpURLConnectionOpenConn.setReadTimeout(READ_MS);
        httpURLConnectionOpenConn.setRequestProperty("Referer", "");
        if (map != null) {
            for (Map.Entry<String, String> entry : map.entrySet()) {
                httpURLConnectionOpenConn.setRequestProperty(entry.getKey(), entry.getValue());
            }
        }
        return read(httpURLConnectionOpenConn);
    }

    private static String httpPost(String str, String str2, String str3) throws Exception {
        HttpURLConnection httpURLConnectionOpenConn = openConn(str);
        httpURLConnectionOpenConn.setConnectTimeout(CONNECT_MS);
        httpURLConnectionOpenConn.setReadTimeout(READ_MS);
        httpURLConnectionOpenConn.setRequestMethod("POST");
        httpURLConnectionOpenConn.setDoOutput(true);
        if (str3 != null) {
            httpURLConnectionOpenConn.setRequestProperty("Content-Type", str3);
        }
        if (str2 != null) {
            byte[] bytes = str2.getBytes("UTF-8");
            httpURLConnectionOpenConn.setFixedLengthStreamingMode(bytes.length);
            OutputStream outputStream = httpURLConnectionOpenConn.getOutputStream();
            outputStream.write(bytes);
            outputStream.flush();
            outputStream.close();
        }
        return read(httpURLConnectionOpenConn);
    }

    private static String postFile(String str, LinkedHashMap<String, String> linkedHashMap, File file, String str2, String str3, String str4, Cb cb) throws Exception {
        int i;
        String str5 = "----BqbBoundary" + System.currentTimeMillis();
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        if (linkedHashMap != null) {
            for (Map.Entry<String, String> entry : linkedHashMap.entrySet()) {
                byteArrayOutputStream.write(("--" + str5 + "\r\n").getBytes("UTF-8"));
                byteArrayOutputStream.write(("Content-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n\r\n").getBytes("UTF-8"));
                byteArrayOutputStream.write((entry.getValue() == null ? "" : entry.getValue()).getBytes("UTF-8"));
                byteArrayOutputStream.write("\r\n".getBytes("UTF-8"));
            }
        }
        byteArrayOutputStream.write(("--" + str5 + "\r\n").getBytes("UTF-8"));
        byteArrayOutputStream.write(("Content-Disposition: form-data; name=\"" + str2 + "\"; filename=\"" + str3 + "\"\r\n").getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder("Content-Type: ");
        sb.append(str4);
        sb.append("\r\n\r\n");
        byteArrayOutputStream.write(sb.toString().getBytes("UTF-8"));
        byte[] byteArray = byteArrayOutputStream.toByteArray();
        byte[] bytes = ("\r\n--" + str5 + "--\r\n").getBytes("UTF-8");
        long length = ((long) byteArray.length) + file.length() + ((long) bytes.length);
        HttpURLConnection httpURLConnectionOpenConn = openConn(str);
        httpURLConnectionOpenConn.setConnectTimeout(CONNECT_MS);
        httpURLConnectionOpenConn.setReadTimeout(READ_MS);
        httpURLConnectionOpenConn.setRequestMethod("POST");
        httpURLConnectionOpenConn.setDoOutput(true);
        httpURLConnectionOpenConn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + str5);
        httpURLConnectionOpenConn.setFixedLengthStreamingMode(length);
        OutputStream outputStream = httpURLConnectionOpenConn.getOutputStream();
        outputStream.write(byteArray);
        FileInputStream fileInputStream = new FileInputStream(file);
        byte[] bArr = new byte[65536];
        long length2 = byteArray.length;
        int i2 = -1;
        while (true) {
            int i3 = fileInputStream.read(bArr);
            if (i3 <= 0) {
                break;
            }
            outputStream.write(bArr, 0, i3);
            length2 += (long) i3;
            if (cb != null && (i = (int) ((100 * length2) / length)) != i2) {
                cb.step(i, null);
                i2 = i;
            }
        }
        fileInputStream.close();
        outputStream.write(bytes);
        outputStream.flush();
        outputStream.close();
        if (cb != null) {
            cb.step(100, "处理中");
        }
        return read(httpURLConnectionOpenConn);
    }

    private static String read(HttpURLConnection httpURLConnection) throws Exception {
        String str;
        int responseCode = httpURLConnection.getResponseCode();
        InputStream errorStream = responseCode >= 400 ? httpURLConnection.getErrorStream() : httpURLConnection.getInputStream();
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        if (errorStream != null) {
            byte[] bArr = new byte[8192];
            while (true) {
                int i = errorStream.read(bArr);
                if (i <= 0) {
                    break;
                }
                byteArrayOutputStream.write(bArr, 0, i);
            }
            errorStream.close();
        }
        httpURLConnection.disconnect();
        String str2 = new String(byteArrayOutputStream.toByteArray(), "UTF-8");
        if (responseCode < 400) {
            return str2;
        }
        StringBuilder sb = new StringBuilder("HTTP ");
        sb.append(responseCode);
        if (str2.length() > 0) {
            str = " " + str2.substring(0, Math.min(80, str2.length()));
        } else {
            str = "";
        }
        sb.append(str);
        throw new Exception(sb.toString());
    }

    public static boolean isVideo(String str) {
        String strExtOf = extOf(str);
        return strExtOf.equals("mp4") || strExtOf.equals("mov") || strExtOf.equals("m4v") || strExtOf.equals("webm") || strExtOf.equals("avi") || strExtOf.equals("mkv");
    }

    public static String extOf(String str) {
        int iLastIndexOf = str == null ? -1 : str.lastIndexOf(46);
        return iLastIndexOf < 0 ? "png" : str.substring(iLastIndexOf + 1).toLowerCase();
    }

    public static String mimeOf(String str) {
        String strExtOf = extOf(str);
        if (strExtOf.equals("png")) {
            return "image/png";
        }
        if (strExtOf.equals("jpg") || strExtOf.equals("jpeg")) {
            return "image/jpeg";
        }
        if (strExtOf.equals("gif")) {
            return "image/gif";
        }
        if (strExtOf.equals("webp")) {
            return "image/webp";
        }
        if (strExtOf.equals("mp4")) {
            return "video/mp4";
        }
        if (strExtOf.equals("mov")) {
            return "video/quicktime";
        }
        if (strExtOf.equals("webm")) {
            return "video/webm";
        }
        return strExtOf.equals("avi") ? "video/x-msvideo" : "application/octet-stream";
    }

    public static String jget(String str, String str2) {
        int iIndexOf;
        if (str == null) {
            return null;
        }
        int iIndexOf2 = str.indexOf("\"" + str2 + "\"");
        if (iIndexOf2 < 0 || (iIndexOf = str.indexOf(58, iIndexOf2)) < 0) {
            return null;
        }
        do {
            iIndexOf++;
            if (iIndexOf >= str.length()) {
                break;
            }
        } while (Character.isWhitespace(str.charAt(iIndexOf)));
        if (iIndexOf >= str.length()) {
            return null;
        }
        if (str.charAt(iIndexOf) == '\"') {
            StringBuilder sb = new StringBuilder();
            while (true) {
                iIndexOf++;
                if (iIndexOf >= str.length()) {
                    break;
                }
                char cCharAt = str.charAt(iIndexOf);
                if (cCharAt == '\\') {
                    iIndexOf++;
                    if (iIndexOf < str.length()) {
                        sb.append(str.charAt(iIndexOf));
                    }
                } else {
                    if (cCharAt == '\"') {
                        break;
                    }
                    sb.append(cCharAt);
                }
            }
            return sb.toString();
        }
        int i = iIndexOf;
        while (i < str.length() && ",}] \r\n\t".indexOf(str.charAt(i)) < 0) {
            i++;
        }
        return str.substring(iIndexOf, i);
    }

    private static String errOf(String str, String str2) {
        String strJget = jget(str, "errorMessage");
        if (strJget == null) {
            strJget = jget(str, "message");
        }
        return (strJget == null || strJget.length() == 0) ? str2 : strJget;
    }

    private static String q(String str) {
        if (str == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < str.length(); i++) {
            char cCharAt = str.charAt(i);
            if (cCharAt == '\"' || cCharAt == '\\') {
                sb.append('\\');
                sb.append(cCharAt);
            } else if (cCharAt == '\n') {
                sb.append("\\n");
            } else if (cCharAt == '\r') {
                sb.append("\\r");
            } else {
                sb.append(cCharAt);
            }
        }
        sb.append('\"');
        return sb.toString();
    }
}
