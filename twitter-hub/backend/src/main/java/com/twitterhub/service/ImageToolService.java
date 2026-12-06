package com.twitterhub.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 圖片格式轉換工具(給「圖片壓縮」頁用)，都是無損的，而且轉完一定驗證：
 * - JPG → JXL：用 cjxl 做 JPEG 無損轉碼(不重新編碼畫面)，再用 djxl 還原成 JPG，位元組必須和原檔完全相同；
 * - PNG → WebP：用 ffmpeg 的 libwebp 無損模式，再把兩邊都解碼成 RGBA 逐像素比對，必須完全相同。
 * 驗證不過就丟 {@link ToolException}，不會回傳一個「聲稱無損其實有差」的檔案。
 * 需要在伺服器上安裝 cjxl / djxl / ffmpeg / ffprobe；找不到就回報「沒有安裝」。
 */
@Service
public class ImageToolService {

    /** 轉換失敗或驗證不過，訊息可以直接顯示給使用者。 */
    public static class ToolException extends RuntimeException {
        public ToolException(String message) {
            super(message);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(ImageToolService.class);
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    /** 官方 libjxl Windows 版解壓後放的位置(不進版控)，找得到就優先用，不用設 PATH。 */
    private static final String LOCAL_JXL_DIR = "data/tools/jxl/x64-windows-static/bin";

    @Value("${twitterhub.tools.cjxl:}")
    private String cjxlConfigured;
    @Value("${twitterhub.tools.djxl:}")
    private String djxlConfigured;
    @Value("${twitterhub.tools.ffmpeg:}")
    private String ffmpegConfigured;
    @Value("${twitterhub.tools.ffprobe:}")
    private String ffprobeConfigured;
    @Value("${twitterhub.tools.timeout-seconds:180}")
    private long timeoutSeconds;

    /** 同時最多幾個轉換在跑，免得一次丟一個資料夾把 CPU 與記憶體吃光。 */
    private final Semaphore slots = new Semaphore(2);

    // ---------- 對外 ----------

    /** JPG → JXL(JPEG 無損轉碼)。回傳的 JXL 保證可以還原成和輸入位元組完全相同的 JPG。 */
    public byte[] jpgToJxl(byte[] jpg) {
        if (!isJpeg(jpg)) {
            throw new ToolException("這不是 JPG 檔案");
        }
        return withTempDir(dir -> {
            Path in = dir.resolve("in.jpg");
            Path out = dir.resolve("out.jxl");
            Path back = dir.resolve("back.jpg");
            Files.write(in, jpg);
            run(List.of(tool(cjxlConfigured, "cjxl"), in.toString(), out.toString(), "--lossless_jpeg=1", "-e", "7"),
                    "cjxl(JPG 轉 JXL)");
            run(List.of(tool(djxlConfigured, "djxl"), out.toString(), back.toString()), "djxl(還原驗證)");
            if (!java.util.Arrays.equals(jpg, Files.readAllBytes(back))) {
                throw new ToolException("驗證失敗：JXL 還原後和原本的 JPG 不完全相同，已放棄這張");
            }
            return Files.readAllBytes(out);
        });
    }

    /** PNG → 無損 WebP。回傳的 WebP 保證每個像素都和原圖相同(完全透明的像素不比較顏色)。 */
    public byte[] pngToLosslessWebp(byte[] png) {
        if (!isPng(png)) {
            throw new ToolException("這不是 PNG 檔案");
        }
        return withTempDir(dir -> {
            Path in = dir.resolve("in.png");
            Path out = dir.resolve("out.webp");
            Files.write(in, png);
            String pixFmt = probePixFmt(in);
            if (pixFmt.contains("48") || pixFmt.contains("64") || pixFmt.contains("gray16")) {
                // WebP 只有 8 位元色彩，16 位元的 PNG 轉了就不是無損
                throw new ToolException("這張 PNG 是 16 位元色彩，WebP 無法無損保存，已略過");
            }
            run(List.of(tool(ffmpegConfigured, "ffmpeg"), "-y", "-v", "error", "-i", in.toString(),
                    "-c:v", "libwebp", "-lossless", "1", "-quality", "100", "-compression_level", "6",
                    out.toString()), "ffmpeg(PNG 轉 WebP)");
            if (!samePixels(in, out)) {
                throw new ToolException("驗證失敗：WebP 和原圖的像素不完全相同，已放棄這張");
            }
            return Files.readAllBytes(out);
        });
    }

    // ---------- 驗證用的小工具(可單獨測試) ----------

    static boolean isJpeg(byte[] b) {
        return b != null && b.length > 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff;
    }

    static boolean isPng(byte[] b) {
        return b != null && b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    /**
     * 兩段 RGBA 像素資料是否相同：每 4 個位元組一個像素，完全透明(A=0)的像素不比較 RGB
     * (透明的地方顏色看不到，編碼器可能改它)。
     */
    static boolean sameRgba(byte[] a, int aOff, byte[] b, int bOff, int length) {
        for (int i = 0; i + 3 < length; i += 4) {
            int alphaA = a[aOff + i + 3];
            int alphaB = b[bOff + i + 3];
            if (alphaA != alphaB) {
                return false;
            }
            if (alphaA == 0) {
                continue;
            }
            if (a[aOff + i] != b[bOff + i] || a[aOff + i + 1] != b[bOff + i + 1] || a[aOff + i + 2] != b[bOff + i + 2]) {
                return false;
            }
        }
        return true;
    }

    // ---------- 執行外部程式 ----------

    private interface DirTask<T> {
        T run(Path dir) throws IOException;
    }

    private <T> T withTempDir(DirTask<T> task) {
        boolean acquired = false;
        Path dir = null;
        try {
            acquired = slots.tryAcquire(60, TimeUnit.SECONDS);
            if (!acquired) {
                throw new ToolException("伺服器正忙，請稍後再試");
            }
            dir = Files.createTempDirectory("twh-img-");
            return task.run(dir);
        } catch (IOException e) {
            throw new ToolException("處理檔案時發生錯誤：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("已中斷");
        } finally {
            if (acquired) {
                slots.release();
            }
            if (dir != null) {
                deleteQuietly(dir);
            }
        }
    }

    /** 路徑一律用程式自己產生的固定檔名，不用使用者的檔名，也不經過 shell，沒有指令注入的問題。 */
    private void run(List<String> cmd, String what) throws IOException {
        Process p = start(cmd, what);
        try {
            byte[] output = p.getInputStream().readAllBytes();   // stderr 併進 stdout(redirectErrorStream)
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new ToolException(what + " 執行超過 " + timeoutSeconds + " 秒，已中止");
            }
            if (p.exitValue() != 0) {
                String text = new String(output, StandardCharsets.UTF_8).strip();
                log.warn("{} 失敗(結束碼 {}): {}", what, p.exitValue(), lastLine(text));
                throw new ToolException(what + " 失敗：" + lastLine(text));
            }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new ToolException("已中斷");
        }
    }

    private Process start(List<String> cmd, String what) {
        try {
            return new ProcessBuilder(cmd).redirectErrorStream(true).start();
        } catch (IOException e) {
            throw new ToolException("伺服器上找不到 " + what + " 需要的程式(" + cmd.get(0) + ")，請先安裝");
        }
    }

    private String probePixFmt(Path in) throws IOException {
        Process p = start(List.of(tool(ffprobeConfigured, "ffprobe"), "-v", "error", "-select_streams", "v:0",
                "-show_entries", "stream=pix_fmt", "-of", "csv=p=0", in.toString()), "ffprobe");
        try {
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new ToolException("ffprobe 執行逾時");
            }
            return out.toLowerCase();
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new ToolException("已中斷");
        }
    }

    /** 把原圖和 WebP 都用 ffmpeg 解碼成 RGBA 原始像素，兩邊同步一塊一塊比對(不需要把整張圖放進記憶體)。 */
    private boolean samePixels(Path a, Path b) throws IOException {
        Process pa = start(decodeCmd(a), "ffmpeg(解碼原圖)");
        Process pb = start(decodeCmd(b), "ffmpeg(解碼 WebP)");
        try (InputStream ia = pa.getInputStream(); InputStream ib = pb.getInputStream()) {
            byte[] bufA = new byte[1 << 16];
            byte[] bufB = new byte[1 << 16];
            while (true) {
                int na = ia.readNBytes(bufA, 0, bufA.length);
                int nb = ib.readNBytes(bufB, 0, bufB.length);
                if (na != nb) {
                    return false;
                }
                if (na == 0) {
                    return true;
                }
                if (!sameRgba(bufA, 0, bufB, 0, na - (na % 4))) {
                    return false;
                }
            }
        } finally {
            pa.destroyForcibly();
            pb.destroyForcibly();
        }
    }

    private List<String> decodeCmd(Path file) {
        return List.of(tool(ffmpegConfigured, "ffmpeg"), "-v", "error", "-i", file.toString(),
                "-pix_fmt", "rgba", "-f", "rawvideo", "-");
    }

    /** 用設定指定的程式；沒設就找本機解壓的 libjxl，再不然用 PATH 裡的。 */
    private static String tool(String configured, String name) {
        if (configured != null && !configured.isBlank()) {
            return configured.strip();
        }
        if (name.equals("cjxl") || name.equals("djxl")) {
            Path local = Path.of(LOCAL_JXL_DIR, name + (WINDOWS ? ".exe" : ""));
            if (Files.isRegularFile(local)) {
                return local.toAbsolutePath().toString();
            }
        }
        return name;
    }

    private static String lastLine(String text) {
        String[] lines = text.split("\\R");
        return lines.length == 0 ? "" : lines[lines.length - 1];
    }

    private static void deleteQuietly(Path dir) {
        try (var paths = Files.walk(dir)) {
            List<Path> all = new ArrayList<>();
            paths.sorted(Comparator.reverseOrder()).forEach(all::add);
            for (Path p : all) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            log.debug("清理暫存資料夾失敗 {}: {}", dir, e.getMessage());
        }
    }
}
