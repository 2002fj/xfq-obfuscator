package com.xiaofanqie.obfuscator;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;

/**
 * 图夹视频「边下边播」本机代理：
 * 只监听 127.0.0.1，按 Range 请求读取 TjKit 正在边解边写的视频文件；
 * 读到文件末尾但数据还没下完时会等待（像在线视频缓冲），直到下一次写入或任务结束。
 */
final class TjLiveServer {
    private final ServerSocket ss;
    private volatile boolean closed = false;

    private TjLiveServer() throws IOException {
        ss = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "tj-live-http");
        t.setDaemon(true);
        t.start();
    }

    static TjLiveServer start() throws IOException { return new TjLiveServer(); }

    String urlFor(String id) { return "http://127.0.0.1:" + ss.getLocalPort() + "/tj/" + id; }

    void shutdown() {
        closed = true;
        try { ss.close(); } catch (Throwable ignore) {}
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                final Socket s = ss.accept();
                Thread t = new Thread(new Runnable() {
                    @Override public void run() { handle(s); }
                }, "tj-live-conn");
                t.setDaemon(true);
                t.start();
            } catch (Throwable e) {
                if (closed) return;
                try { Thread.sleep(80); } catch (Throwable ignore) {}
            }
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) break;
        }
        if (c < 0 && sb.length() == 0) return null;
        return sb.toString();
    }

    private static String mimeOf(String id) {
        String s = id == null ? "" : id.toLowerCase(Locale.ROOT);
        if (s.endsWith(".mp4") || s.endsWith(".m4v")) return "video/mp4";
        if (s.endsWith(".mov")) return "video/quicktime";
        if (s.endsWith(".webm")) return "video/webm";
        if (s.endsWith(".mkv")) return "video/x-matroska";
        if (s.endsWith(".avi")) return "video/x-msvideo";
        if (s.endsWith(".3gp")) return "video/3gpp";
        return "application/octet-stream";
    }

    private static void sendText(OutputStream out, int code, String text) {
        try {
            byte[] body = (text == null ? "" : text).getBytes("UTF-8");
            String h = "HTTP/1.1 " + code + " " + (code == 404 ? "Not Found" : (code == 403 ? "Forbidden" : "Error")) + "\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(h.getBytes("ISO-8859-1"));
            out.write(body);
            out.flush();
        } catch (Throwable ignore) {}
    }

    private void handle(Socket sock) {
        RandomAccessFile raf = null;
        try {
            sock.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(sock.getInputStream(), 8192);
            OutputStream out = new BufferedOutputStream(sock.getOutputStream(), 65536);

            String reqLine = readLine(in);
            if (reqLine == null || reqLine.length() == 0) return;
            String[] seg = reqLine.split(" ");
            if (seg.length < 2) return;
            String method = seg[0].toUpperCase(Locale.ROOT);
            String path = seg[1];
            String range = null;
            String line;
            while ((line = readLine(in)) != null && line.length() > 0) {
                int c = line.indexOf(':');
                if (c > 0) {
                    String k = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
                    if ("range".equals(k)) range = line.substring(c + 1).trim();
                }
            }

            String id = path.startsWith("/tj/") ? path.substring(4) : "";
            int q = id.indexOf('?');
            if (q >= 0) id = id.substring(0, q);
            try { id = java.net.URLDecoder.decode(id, "UTF-8"); } catch (Throwable ignore) {}
            if (id.length() == 0 || id.contains("..") || id.contains("/") || id.contains("\\")) {
                sendText(out, 403, "forbidden");
                return;
            }

            File dir = TjKit.liveDir;
            boolean isLive = id.equals(TjKit.liveId) && TjKit.liveFile != null;
            File f = isLive ? TjKit.liveFile : (dir == null ? null : new File(dir, id));
            if (f == null || (!isLive && !f.exists())) {
                sendText(out, 404, "not found");
                return;
            }

            long total = isLive ? Math.max(TjKit.liveTotal, f.exists() ? f.length() : 0) : f.length();
            if (total <= 0) {
                // live 刚开始、表头大小尚未生效时直接等一会儿
                long t0 = System.currentTimeMillis();
                while (total <= 0 && System.currentTimeMillis() - t0 < 15000) {
                    boolean still = id.equals(TjKit.liveId) && !TjKit.liveFailed;
                    if (!still) break;
                    try { Thread.sleep(60); } catch (InterruptedException ie) { return; }
                    total = Math.max(TjKit.liveTotal, f.exists() ? f.length() : 0);
                }
                if (total <= 0) { sendText(out, 404, "not ready"); return; }
            }

            long start = 0, end = total - 1;
            boolean hasRange = false;
            if (range != null) {
                String rr = range.toLowerCase(Locale.ROOT);
                if (rr.startsWith("bytes=")) {
                    String r = rr.substring(6).trim();
                    int comma = r.indexOf(',');
                    if (comma >= 0) r = r.substring(0, comma).trim();
                    int dash = r.indexOf('-');
                    if (dash >= 0) {
                        String a = r.substring(0, dash).trim();
                        String b = r.substring(dash + 1).trim();
                        try {
                            if (a.length() == 0) {
                                long suffix = Long.parseLong(b);
                                if (suffix <= 0) { start = total; end = total - 1; }
                                else { start = Math.max(0, total - suffix); end = total - 1; }
                            } else {
                                start = Long.parseLong(a);
                                end = b.length() == 0 ? total - 1 : Math.min(total - 1, Long.parseLong(b));
                            }
                            hasRange = true;
                        } catch (Throwable ignore) { hasRange = false; start = 0; end = total - 1; }
                    }
                }
            }
            if (start < 0) start = 0;
            if (hasRange && (start > end || start >= total)) {
                String h = "HTTP/1.1 416 Range Not Satisfiable\r\n"
                        + "Content-Range: bytes */" + total + "\r\n"
                        + "Content-Length: 0\r\nConnection: close\r\n\r\n";
                out.write(h.getBytes("ISO-8859-1"));
                out.flush();
                return;
            }
            if (end > total - 1) end = total - 1;

            StringBuilder h = new StringBuilder();
            h.append(hasRange ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            h.append("Content-Type: ").append(mimeOf(id)).append("\r\n");
            h.append("Accept-Ranges: bytes\r\n");
            h.append("Content-Length: ").append(Math.max(0, end - start + 1)).append("\r\n");
            if (hasRange) h.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n");
            h.append("Cache-Control: no-store\r\n");
            h.append("Access-Control-Allow-Origin: *\r\n");
            h.append("Connection: close\r\n\r\n");
            out.write(h.toString().getBytes("ISO-8859-1"));
            out.flush();
            if ("HEAD".equals(method)) return;
            if (!"GET".equals(method)) { sendText(out, 403, "method"); return; }

            long pos = start;
            long lastData = System.currentTimeMillis();
            byte[] buf = new byte[65536];
            while (pos <= end && !closed) {
                if (id.equals(TjKit.liveId) && TjKit.liveFailed) break;
                if (raf == null && f.exists()) raf = new RandomAccessFile(f, "r");
                long have = raf == null ? 0 : raf.length();
                if (pos < have) {
                    long remain = Math.min(have, end + 1) - pos;
                    raf.seek(pos);
                    int n = raf.read(buf, 0, (int) Math.min(buf.length, remain));
                    if (n > 0) {
                        out.write(buf, 0, n);
                        out.flush();
                        pos += n;
                        lastData = System.currentTimeMillis();
                        continue;
                    }
                }
                boolean stillLive = id.equals(TjKit.liveId) && !TjKit.liveDone;
                if (!stillLive) {
                    // 文件已完成：读到末尾就结束
                    if (raf == null && !f.exists()) break;
                    if (pos > end) break;
                    long cur = raf == null ? 0 : raf.length();
                    if (pos >= cur) break;
                    continue;
                }
                if (System.currentTimeMillis() - lastData > 120000L) break;
                try { Thread.sleep(50); } catch (InterruptedException ie) { break; }
            }
            out.flush();
        } catch (Throwable ignore) {
            // 播放器断开、取消任务等
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignore) {}
            try { sock.close(); } catch (Throwable ignore) {}
        }
    }

    /**
     * 判断 mp4 的索引（moov）是否在文件前部，可在只下载前一段时播放。
     * 返回 1 可边播，0 moov 在 mdat 之后（需整包下完），-1 数据还不够、继续等。
     */
    static int mp4Fast(File f, long total) {
        if (f == null || !f.exists()) return -1;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            long pos = 0;
            byte[] hd = new byte[16];
            int loops = 0;
            while (pos + 8 <= len && loops++ < 256) {
                raf.seek(pos);
                if (raf.read(hd, 0, 8) < 8) return -1;
                long size = ((long) (hd[0] & 255) << 24) | ((long) (hd[1] & 255) << 16)
                        | ((long) (hd[2] & 255) << 8) | (long) (hd[3] & 255);
                String type = new String(hd, 4, 4, "ISO-8859-1");
                long hdr = 8;
                if (size == 1) {
                    if (raf.read(hd, 8, 8) < 8) return -1;
                    size = 0;
                    for (int i = 0; i < 8; i++) size = (size << 8) | (hd[8 + i] & 255L);
                    hdr = 16;
                } else if (size == 0) {
                    size = total - pos;
                }
                if (size < hdr) return -1;
                if ("moov".equals(type) || "moof".equals(type)) {
                    // 索引盒要整个已经下到才能解码
                    if (pos + size <= len) return 1;
                    return -1;
                }
                if ("mdat".equals(type)) return 0;
                pos += size;
                if (pos > len) return -1;
            }
            return -1;
        } catch (Throwable e) {
            return -1;
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignore) {}
        }
    }
}
