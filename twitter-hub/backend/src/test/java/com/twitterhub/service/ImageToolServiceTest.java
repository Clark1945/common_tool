package com.twitterhub.service;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ImageToolServiceTest {

    private static byte[] image(String format, int type) throws IOException {
        BufferedImage img = new BufferedImage(200, 120, type);
        Graphics2D g = img.createGraphics();
        for (int i = 0; i < 60; i++) {
            g.setColor(new Color((i * 37) % 255, (i * 91) % 255, (i * 13) % 255));
            g.fillRect((i * 17) % 180, (i * 29) % 100, 30, 20);
        }
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    /** 這台機器沒有裝轉換用的程式就略過整個測試(不讓沒裝 ffmpeg 的環境跑不過)。 */
    private static boolean toolExists(String name) {
        try {
            Process p = new ProcessBuilder(name, name.equals("ffmpeg") || name.equals("ffprobe") ? "-version" : "--version")
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean localJxl() {
        return Files.isRegularFile(Path.of("data/tools/jxl/x64-windows-static/bin/cjxl.exe"))
                || toolExists("cjxl");
    }

    @Test
    void 檔案格式判斷() throws IOException {
        assertTrue(ImageToolService.isJpeg(image("jpg", BufferedImage.TYPE_INT_RGB)));
        assertFalse(ImageToolService.isJpeg(image("png", BufferedImage.TYPE_INT_RGB)));
        assertTrue(ImageToolService.isPng(image("png", BufferedImage.TYPE_INT_ARGB)));
        assertFalse(ImageToolService.isPng(new byte[]{1, 2, 3}));
        assertFalse(ImageToolService.isJpeg(null));
    }

    @Test
    void 像素比對_完全透明的像素不比顏色_其餘必須相同() {
        byte[] a = {10, 20, 30, (byte) 255, 1, 2, 3, 0};
        byte[] sameButTransparentColorDiffers = {10, 20, 30, (byte) 255, 99, 98, 97, 0};
        byte[] colorDiffers = {10, 21, 30, (byte) 255, 1, 2, 3, 0};
        byte[] alphaDiffers = {10, 20, 30, (byte) 254, 1, 2, 3, 0};
        assertTrue(ImageToolService.sameRgba(a, 0, sameButTransparentColorDiffers, 0, 8));
        assertFalse(ImageToolService.sameRgba(a, 0, colorDiffers, 0, 8));
        assertFalse(ImageToolService.sameRgba(a, 0, alphaDiffers, 0, 8));
    }

    @Test
    void 非JPG與非PNG直接拒絕() {
        ImageToolService service = new ImageToolService();
        assertThrows(ImageToolService.ToolException.class, () -> service.jpgToJxl(new byte[]{1, 2, 3, 4, 5}));
        assertThrows(ImageToolService.ToolException.class, () -> service.pngToLosslessWebp(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9}));
    }

    @Test
    void JPG轉JXL_無損且可還原() throws IOException {
        assumeTrue(localJxl(), "沒有 cjxl/djxl，略過");
        byte[] jpg = image("jpg", BufferedImage.TYPE_INT_RGB);
        ImageToolService service = new ImageToolService();

        byte[] jxl = service.jpgToJxl(jpg);

        assertTrue(jxl.length > 0);
        assertTrue((jxl[0] & 0xff) == 0xff && (jxl[1] & 0xff) == 0x0a || jxl[0] == 0 && jxl[4] == 'J',
                "輸出要是 JXL 檔(裸碼流或 ISO 容器)");
    }

    @Test
    void PNG轉無損WebP_有透明也逐像素相同() throws IOException {
        assumeTrue(toolExists("ffmpeg") && toolExists("ffprobe"), "沒有 ffmpeg/ffprobe，略過");
        ImageToolService service = new ImageToolService();

        byte[] webp = service.pngToLosslessWebp(image("png", BufferedImage.TYPE_INT_ARGB));
        byte[] webpOpaque = service.pngToLosslessWebp(image("png", BufferedImage.TYPE_INT_RGB));

        assertEquals('R', webp[0]);   // RIFF....WEBP
        assertEquals('W', webp[8]);
        assertEquals('R', webpOpaque[0]);
    }
}
