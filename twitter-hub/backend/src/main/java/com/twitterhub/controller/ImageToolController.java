package com.twitterhub.controller;

import com.twitterhub.service.ImageToolService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

/** 圖片格式轉換(無損並驗證)。需要登入(SecurityConfig 預設規則)。 */
@RestController
public class ImageToolController {

    private final ImageToolService service;

    public ImageToolController(ImageToolService service) {
        this.service = service;
    }

    /** JPG → JXL(JPEG 無損轉碼，保證可還原成位元組相同的 JPG)。 */
    @PostMapping("/api/tools/jpg-to-jxl")
    public ResponseEntity<byte[]> jpgToJxl(@RequestParam("file") MultipartFile file) {
        return convert(file, service::jpgToJxl, "image/jxl");
    }

    /** PNG → 無損 WebP(逐像素驗證和原圖相同)。 */
    @PostMapping("/api/tools/png-to-webp")
    public ResponseEntity<byte[]> pngToWebp(@RequestParam("file") MultipartFile file) {
        return convert(file, service::pngToLosslessWebp, "image/webp");
    }

    private ResponseEntity<byte[]> convert(MultipartFile file, java.util.function.Function<byte[], byte[]> fn,
                                           String contentType) {
        try {
            byte[] result = fn.apply(file.getBytes());
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(contentType)).body(result);
        } catch (ImageToolService.ToolException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "讀取上傳的檔案失敗");
        }
    }
}
