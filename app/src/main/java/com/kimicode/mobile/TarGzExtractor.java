package com.kimicode.mobile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** 纯 Java 的 tar.gz 解压器：支持 PAX 扩展头、GNU 长路径/长链接、目录权限与符号链接 */
final class TarGzExtractor {

    interface Progress {
        void onProgress(int percent, String path);
    }

    private TarGzExtractor() {}

    static void extract(File archive, File dest, int stripComponents, Progress progress) throws IOException {
        dest.mkdirs();
        byte[] header = new byte[512];
        byte[] buf = new byte[32768];
        String pendingPath = null;
        String pendingLink = null;
        Long pendingSize = null;
        String gnuLongName = null;
        String gnuLongLink = null;
        try (InputStream fin = new java.io.FileInputStream(archive);
             GZIPInputStream gz = new GZIPInputStream(fin)) {
            long processed = 0;
            while (readFully(gz, header)) {
                boolean allZero = true;
                for (byte b : header) { if (b != 0) { allZero = false; break; } }
                if (allZero) break;

                long rawSize = octal(header, 124, 12);
                char type = (char) header[156];

                // PAX / GNU 扩展记录：自身数据需要读取并解析，不能当成普通条目直接丢弃。
                if (type == 'x' || type == 'g' || type == 'L' || type == 'K') {
                    byte[] data = readBytes(gz, rawSize, buf);
                    skipFully(gz, (512 - (rawSize % 512)) % 512, buf);
                    String text = new String(data, StandardCharsets.UTF_8);
                    if (type == 'x') {
                        Map<String, String> kv = parsePax(data);
                        if (kv.containsKey("path")) pendingPath = kv.get("path");
                        if (kv.containsKey("linkpath")) pendingLink = kv.get("linkpath");
                        if (kv.containsKey("size")) {
                            try { pendingSize = Long.parseLong(kv.get("size")); } catch (Exception ignored) {}
                        }
                    } else if (type == 'L') {
                        gnuLongName = trimNul(text);
                    } else if (type == 'K') {
                        gnuLongLink = trimNul(text);
                    }
                    // type 'g' 的全局属性不影响本 App 所需文件，数据已正确消费。
                    continue;
                }

                String ustarName = str(header, 0, 100);
                String prefix = str(header, 345, 155);
                if (!prefix.isEmpty()) ustarName = prefix + "/" + ustarName;
                String name = pendingPath != null ? pendingPath : (gnuLongName != null ? gnuLongName : ustarName);
                String link = pendingLink != null ? pendingLink : (gnuLongLink != null ? gnuLongLink : str(header, 157, 100));
                long size = pendingSize != null ? pendingSize : rawSize;
                pendingPath = null;
                pendingLink = null;
                pendingSize = null;
                gnuLongName = null;
                gnuLongLink = null;

                String path = strip(name, stripComponents);
                if (path.isEmpty() || path.equals(".")) {
                    skipFully(gz, size, buf);
                    skipFully(gz, (512 - (size % 512)) % 512, buf);
                    continue;
                }

                int mode = 0;
                try { mode = Integer.parseInt(str(header, 100, 8).trim(), 8) & 0777; } catch (Exception ignored) {}
                File target = new File(dest, path);

                // 统一原则：switch 只负责“消费 size 字节的数据”，padding 一律在循环末尾跳一次。
                long dataLeft = size;
                try {
                    switch (type) {
                        case '5':
                            target.mkdirs();
                            break;
                        case '2':
                            File parent = target.getParentFile();
                            if (parent != null) parent.mkdirs();
                            if (!link.isEmpty()) {
                                deleteIfExists(target);
                                try { Files.createSymbolicLink(target.toPath(), java.nio.file.Paths.get(link)); }
                                catch (Exception ignored) {}
                            }
                            break;
                        case '1':
                            File hp = target.getParentFile();
                            if (hp != null) hp.mkdirs();
                            if (!link.isEmpty()) {
                                File source = new File(dest, strip(link, stripComponents));
                                try { Files.createLink(target.toPath(), source.toPath()); }
                                catch (Exception ignored) {
                                    // 源尚未出现时退化为复制，避免硬链接顺序导致丢文件
                                    if (source.isFile()) Files.copy(source.toPath(), target.toPath());
                                }
                            }
                            break;
                        case '0':
                        case '\0':
                        case '7':
                            File p = target.getParentFile();
                            if (p != null) p.mkdirs();
                            try (FileOutputStream out = new FileOutputStream(target)) {
                                long remaining = size;
                                while (remaining > 0) {
                                    int n = gz.read(buf, 0, (int) Math.min(buf.length, remaining));
                                    if (n < 0) break;
                                    out.write(buf, 0, n);
                                    remaining -= n;
                                }
                                dataLeft = remaining;
                            }
                            target.setReadable(true, false);
                            target.setWritable(true, false);
                            target.setExecutable((mode & 0111) != 0, false);
                            break;
                        default:
                            break;
                    }
                } catch (IOException e) {
                    // 单个文件失败时仍保证流位置正确，继续解压其余文件
                }

                if (dataLeft > 0) skipFully(gz, dataLeft, buf);
                skipFully(gz, (512 - (size % 512)) % 512, buf);
                processed += size;
                if (progress != null && (processed / (10L * 1024 * 1024)) != ((processed - size) / (10L * 1024 * 1024))) {
                    progress.onProgress((int) (processed / (1024 * 1024)), path);
                }
            }
        }
    }

    /** 解析 PAX 记录："25 path=long/file/name\n"，长度包含记录自身 */
    private static Map<String, String> parsePax(byte[] data) {
        Map<String, String> out = new HashMap<>();
        int pos = 0;
        while (pos < data.length) {
            int space = pos;
            while (space < data.length && data[space] != ' ') space++;
            if (space >= data.length) break;
            int len;
            try { len = Integer.parseInt(new String(data, pos, space - pos, StandardCharsets.US_ASCII)); }
            catch (Exception e) { break; }
            if (len <= 0 || pos + len > data.length) break;
            String record = new String(data, space + 1, pos + len - space - 1, StandardCharsets.UTF_8);
            if (record.endsWith("\n")) record = record.substring(0, record.length() - 1);
            int eq = record.indexOf('=');
            if (eq > 0) out.put(record.substring(0, eq), record.substring(eq + 1));
            pos += len;
        }
        return out;
    }

    private static byte[] readBytes(InputStream in, long size, byte[] buf) throws IOException {
        if (size < 0 || size > 8 * 1024 * 1024) throw new IOException("invalid extended header size: " + size);
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) size);
        long left = size;
        while (left > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (n < 0) break;
            out.write(buf, 0, n);
            left -= n;
        }
        return out.toByteArray();
    }

    private static String trimNul(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == 0 || s.charAt(end - 1) == '\n')) end--;
        return s.substring(0, end);
    }

    private static void deleteIfExists(File f) {
        try { Files.deleteIfExists(f.toPath()); } catch (Exception ignored) {}
    }

    private static void skipFully(InputStream in, long n, byte[] buf) throws IOException {
        long left = n;
        while (left > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (r < 0) break;
            left -= r;
        }
    }

    private static boolean readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) return off > 0;
            off += n;
        }
        return true;
    }

    private static String str(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8);
    }

    private static long octal(byte[] b, int off, int len) {
        String s = str(b, off, len).trim();
        if (s.isEmpty()) return 0;
        try { return Long.parseLong(s, 8); } catch (Exception e) { return 0; }
    }

    private static String strip(String name, int n) {
        if (n <= 0) return name;
        String[] parts = name.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = n; i < parts.length; i++) {
            if (sb.length() > 0) sb.append('/');
            sb.append(parts[i]);
        }
        return sb.toString();
    }
}
