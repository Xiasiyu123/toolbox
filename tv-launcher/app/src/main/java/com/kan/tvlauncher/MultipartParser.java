package com.kan.tvlauncher;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 流式 multipart/form-data 解析（纯 Java，可本地自测）。
 * 只取第一个带文件名的 part，内容边读边写文件，不整文件进内存。
 * 文件名只取 basename 并消毒，防路径穿越；最终落盘名由调用方生成。
 */
public final class MultipartParser {

    public interface Progress {
        void onProgress(long writtenBytes);
    }

    private MultipartParser() {
    }

    /** 返回消毒后的原始文件名；失败抛 IOException（中文原因）。 */
    public static String parse(InputStream in, String boundary, File outFile,
                               long maxBytes, Progress progress) throws IOException {
        if (boundary == null || boundary.isEmpty()) {
            throw new IOException("上传格式不正确（缺少 boundary）");
        }
        Reader reader = new Reader(in);

        // 1) 跳过 preamble，找到第一条 --boundary
        String first = "--" + boundary;
        String line;
        boolean found = false;
        while ((line = reader.readLine()) != null) {
            if (line.equals(first) || line.startsWith(first + "--")) {
                found = true;
                break;
            }
        }
        if (!found) throw new IOException("上传格式不正确（没找到文件内容）");

        // 2) 读 part 头，取 filename
        String filename = null;
        while ((line = reader.readLine()) != null && !line.isEmpty()) {
            String lower = line.toLowerCase();
            if (lower.startsWith("content-disposition:")) {
                filename = extractFilename(line);
            }
        }
        if (filename == null || filename.isEmpty()) {
            throw new IOException("没有收到文件，请在手机上先选好视频或图片再点上传");
        }
        String safeName = sanitizeFilename(filename);

        // 3) 流式写文件，直到 \r\n--boundary
        byte[] delim = ("\r\n--" + boundary).getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(outFile))) {
            reader.streamUntil(delim, out, maxBytes, progress);
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            outFile.delete();
            throw e;
        }
        return safeName;
    }

    static String extractFilename(String disposition) {
        // filename*=UTF-8''%E8%A7%86%E9%A2%91.mp4 优先
        int star = disposition.indexOf("filename*=");
        if (star >= 0) {
            String rest = disposition.substring(star + "filename*=".length()).trim();
            int semi = rest.indexOf(';');
            if (semi >= 0) rest = rest.substring(0, semi).trim();
            int q1 = rest.indexOf('\'');
            int q2 = q1 >= 0 ? rest.indexOf('\'', q1 + 1) : -1;
            String enc = q2 >= 0 ? rest.substring(q2 + 1) : rest;
            try {
                return java.net.URLDecoder.decode(enc, "UTF-8");
            } catch (Exception ignored) {
                return enc;
            }
        }
        int i = disposition.indexOf("filename=");
        if (i < 0) return null;
        String rest = disposition.substring(i + "filename=".length()).trim();
        if (rest.startsWith("\"")) {
            int end = rest.indexOf('"', 1);
            return end > 0 ? rest.substring(1, end) : rest.substring(1);
        }
        int semi = rest.indexOf(';');
        return (semi >= 0 ? rest.substring(0, semi) : rest).trim();
    }

    /** 只保留 basename，去掉路径分隔符与控制字符，防 ../ 穿越。 */
    public static String sanitizeFilename(String name) {
        if (name == null) return "wallpaper";
        String base = name.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (c < 0x20 || c == '"' || c == '<' || c == '>' || c == ':' ||
                    c == '|' || c == '?' || c == '*') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String s = sb.toString().trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.isEmpty()) s = "wallpaper";
        if (s.length() > 120) s = s.substring(s.length() - 120);
        return s;
    }

    /** 带内部缓冲的字节读取器：readLine 与流式拷贝共用同一缓冲，不丢字节。 */
    private static final class Reader {
        private final InputStream in;
        private final byte[] buf = new byte[64 * 1024];
        private int pos = 0;
        private int len = 0;

        Reader(InputStream in) {
            this.in = in;
        }

        private int readByte() throws IOException {
            if (pos >= len) {
                len = in.read(buf);
                pos = 0;
                if (len < 0) return -1;
            }
            return buf[pos++] & 0xFF;
        }

        String readLine() throws IOException {
            StringBuilder sb = new StringBuilder();
            int c;
            boolean any = false;
            while ((c = readByte()) >= 0) {
                any = true;
                if (c == '\n') break;
                if (c != '\r') sb.append((char) c);
                if (sb.length() > 8192) throw new IOException("上传头过长");
            }
            if (!any && sb.length() == 0) return null;
            // 头部按 UTF-8 重新解码（文件名可能是中文，上面是逐字节拼的）
            byte[] raw = new byte[sb.length()];
            for (int i = 0; i < sb.length(); i++) raw[i] = (byte) sb.charAt(i);
            return new String(raw, StandardCharsets.UTF_8);
        }

        private int readChunk(byte[] dst) throws IOException {
            if (pos < len) {
                int n = Math.min(dst.length, len - pos);
                System.arraycopy(buf, pos, dst, 0, n);
                pos += n;
                return n;
            }
            return in.read(dst);
        }

        void streamUntil(byte[] delim, OutputStream out, long maxBytes,
                         Progress progress) throws IOException {
            byte[] pending = new byte[0];
            byte[] chunk = new byte[64 * 1024];
            long written = 0;
            long lastReport = 0;
            while (true) {
                int n = readChunk(chunk);
                if (n < 0) throw new IOException("上传中断（连接提前结束）");
                byte[] data = new byte[pending.length + n];
                System.arraycopy(pending, 0, data, 0, pending.length);
                System.arraycopy(chunk, 0, data, pending.length, n);

                int idx = indexOf(data, delim);
                if (idx >= 0) {
                    if (idx > 0) {
                        out.write(data, 0, idx);
                        written += idx;
                        if (written > maxBytes) throw tooLarge(maxBytes);
                    }
                    if (progress != null) progress.onProgress(written);
                    return;
                }
                // 保留末尾 delim.length-1 字节，防止分隔符被切在两块之间漏检
                int keep = delim.length - 1;
                int flush = data.length - keep;
                if (flush > 0) {
                    out.write(data, 0, flush);
                    written += flush;
                    if (written > maxBytes) throw tooLarge(maxBytes);
                    if (progress != null && written - lastReport >= 256 * 1024) {
                        lastReport = written;
                        progress.onProgress(written);
                    }
                    pending = Arrays.copyOfRange(data, flush, data.length);
                } else {
                    pending = data;
                }
            }
        }

        private IOException tooLarge(long maxBytes) {
            return new IOException("文件太大，超过 " + Math.max(1, maxBytes / 1024 / 1024) +
                    "MB 上限，请换一段小一点的视频（推荐 1080p MP4）");
        }

        private static int indexOf(byte[] data, byte[] target) {
            outer:
            for (int i = 0; i + target.length <= data.length; i++) {
                for (int j = 0; j < target.length; j++) {
                    if (data[i + j] != target[j]) continue outer;
                }
                return i;
            }
            return -1;
        }
    }
}
