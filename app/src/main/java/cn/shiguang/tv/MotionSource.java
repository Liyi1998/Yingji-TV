package cn.shiguang.tv;

import android.media.MediaDataSource;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** Seekable view of the MP4 appended to a Motion Photo JPEG. No temporary file. */
public final class MotionSource extends MediaDataSource {
    private static final int LIMIT = 48 * 1024 * 1024;
    private static final int BLOCK = 64 * 1024;
    private byte[][] blocks = new byte[LIMIT / BLOCK][];
    private int length;
    private int start;
    private int end;

    private MotionSource() {}

    /** Takes ownership of the input. A negative content length means unknown. */
    public static MotionSource read(InputStream source, long contentLength) throws IOException {
        MotionSource data = new MotionSource();
        try (InputStream in = source) {
            if (contentLength > LIMIT) throw new IOException("实况照片超过 48 MiB");
            int limit = contentLength < 0 ? LIMIT : (int) contentLength;
            while (data.length < limit) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("读取实况照片已取消");
                int block = data.length / BLOCK, offset = data.length % BLOCK;
                if (offset == 0) data.blocks[block] = new byte[Math.min(BLOCK, limit - data.length)];
                int count = in.read(data.blocks[block], offset, data.blocks[block].length - offset);
                if (count < 0) break;
                if (count == 0) throw new IOException("实况照片读取中断");
                data.length += count;
            }
            if (data.length == limit && in.read() != -1) throw new IOException("实况照片超出读取范围");
            if (contentLength >= 0 && data.length != limit) throw new IOException("实况照片不完整");
            data.start = data.findMovie();
            return data;
        } catch (IOException | RuntimeException error) {
            data.close();
            throw error;
        }
    }

    private int at(int p) {
        return blocks[p / BLOCK][p % BLOCK] & 255;
    }

    private int word(int p) {
        return at(p) << 24 | at(p + 1) << 16 | at(p + 2) << 8 | at(p + 3);
    }

    private int little(int p) {
        return Integer.reverseBytes(word(p));
    }

    private boolean matches(int p, String ascii) {
        if (p < 0 || p > length - ascii.length()) return false;
        for (int i = 0; i < ascii.length(); i++) {
            if (at(p + i) != ascii.charAt(i)) return false;
        }
        return true;
    }

    // Samsung SEF may contain a second, unrelated video. Only expose the indexed
    // MotionPhoto_Data value and never fall back to scanning a damaged directory.
    private int samsungMovie(int jpegEnd) throws IOException {
        if (length < 8) throw new IOException("三星实况目录不完整");
        int directorySize = little(length - 8);
        if (directorySize < 24 || directorySize > length - 8 - jpegEnd)
            throw new IOException("三星实况目录长度无效");
        int directory = length - 8 - directorySize;
        int count = little(directory + 8);
        if (!matches(directory, "SEFH") || count <= 0 || count > 16384
                || directorySize != 12 + count * 12)
            throw new IOException("三星实况目录无效");
        int movie = -1;
        for (int entry = directory + 12; entry < length - 8; entry += 12) {
            if (little(entry) != 0x0a300000) continue;
            int back = little(entry + 4), size = little(entry + 8);
            if (back <= 0 || back > directory - jpegEnd || size < 24 + 16 || size > back)
                throw new IOException("三星实况片段越界");
            int pos = directory - back;
            if (little(pos + 4) != 16 || !matches(pos + 8, "MotionPhoto_Data")) continue;
            if (movie >= 0) throw new IOException("三星实况片段重复");
            movie = pos + 24;
            end = pos + size;
        }
        if (movie < 0 || !validMovie(movie)) throw new IOException("三星实况视频不完整");
        return movie;
    }

    private int findMovie() throws IOException {
        if (length < 4 || at(0) != 0xff || at(1) != 0xd8) throw new IOException("实况照片不是 JPEG");
        int marker = 2;
        while (marker < length - 1 && !(at(marker) == 0xff && at(marker + 1) == 0xd9)) marker++;
        if (marker >= length - 1) throw new IOException("实况照片缺少 JPEG 结束标记");
        int jpegEnd = marker + 2;
        if (matches(length - 4, "SEFT")) return samsungMovie(jpegEnd);
        end = matches(length - 60, "v2_f00  ") ? length - 60 : length;
        // Some cameras insert padding between the JPEG end marker and the first box.
        int candidates = 0;
        for (int i = jpegEnd; i <= end - 16; i++) {
            if (at(i + 4) != 'f' || word(i + 4) != 0x66747970) continue; // ftyp
            if (++candidates > 64) break;
            if (validMovie(i)) return i;
        }
        throw new IOException("未找到完整的实况视频");
    }

    // Read sizes as unsigned values. A box larger than this bounded buffer cannot fit.
    private boolean validMovie(int first) {
        if (first > end - 16 || word(first + 4) != 0x66747970) return false;
        boolean moov = false, mdat = false;
        int boxes = 0;
        for (int p = first; p < end; ) {
            if (end - p < 8 || ++boxes > 16384) return false;
            int size = word(p), type = word(p + 4), header = 8;
            if (size == 1) {
                if (end - p < 16 || word(p + 8) != 0) return false;
                size = word(p + 12);
                header = 16;
            } else if (size == 0) {
                size = end - p;
            }
            if (size < header || size > end - p) return false;
            if (p == first) {
                int payload = size - header;
                if (payload < 8 || payload > 4096 || payload % 4 != 0) return false;
                boolean supported = false;
                for (int b = p + header; b < p + size; b += 4) {
                    if (b == p + header + 4) continue; // minor_version
                    int brand = word(b);
                    if (brand == 0x6d703432 || brand == 0x6d703431 || brand == 0x69736f6d
                            || (brand >>> 8) == 0x69736f && at(b + 3) >= '2' && at(b + 3) <= '9') {
                        supported = true; // mp42, mp41, isom, iso2 ... iso9
                        break;
                    }
                }
                if (!supported) return false;
            } else if (type == 0x66747970) {
                return false;
            } else if (type == 0x6d6f6f76) { // moov
                if (moov || size - header < 8) return false;
                moov = true;
            } else if (type == 0x6d646174) { // mdat
                if (size > header) mdat = true;
            }
            p += size;
        }
        return moov && mdat;
    }

    @Override public synchronized int readAt(long position, byte[] buffer, int offset, int size)
            throws IOException {
        if (blocks == null) throw new IOException("实况视频已关闭");
        if (position < 0 || buffer == null || offset < 0 || size < 0 || offset > buffer.length - size)
            throw new IOException("实况视频读取范围无效");
        if (size == 0) return 0;
        if (position >= end - start) return -1;
        int p = start + (int) position;
        int count = Math.min(size, end - p);
        for (int copied = 0; copied < count; ) {
            int n = Math.min(count - copied, BLOCK - p % BLOCK);
            System.arraycopy(blocks[p / BLOCK], p % BLOCK, buffer, offset + copied, n);
            copied += n;
            p += n;
        }
        return count;
    }

    @Override public synchronized long getSize() throws IOException {
        if (blocks == null) throw new IOException("实况视频已关闭");
        return end - start;
    }

    @Override public synchronized void close() {
        if (blocks == null) return;
        for (byte[] block : blocks) if (block != null) Arrays.fill(block, (byte) 0);
        blocks = null;
    }
}
