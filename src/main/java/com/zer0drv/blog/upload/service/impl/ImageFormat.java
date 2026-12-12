package com.zer0drv.blog.upload.service.impl;

import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.HexFormat;
import java.util.Locale;
import java.util.List;

/** 仅读取有限的文件头。类型和存储 MIME 由内容决定，文件名只能进一步限制可接受的格式。 */
enum ImageFormat {
    JPEG("image/jpeg", "jpg", "jpeg"),
    PNG("image/png", "png"),
    GIF("image/gif", "gif"),
    WEBP("image/webp", "webp");

    private final String mime;
    private final List<String> extensions;

    ImageFormat(String mime, String... extensions) {
        this.mime = mime;
        this.extensions = List.of(extensions);
    }

    // 存储名只使用格式定义中的首选扩展名，原文件名仅参与校验。
    String storageExtension() {
        return extensions.getFirst();
    }

    String mime() {
        return mime;
    }

    static ImageFormat validate(MultipartFile file, String extension) {
        String declared = file.getContentType();
        if (declared != null && !declared.isBlank()) {
            String type = declared.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
            if (!type.equals("application/octet-stream") && !type.equals("image/jpg")
                    && !type.equals(JPEG.mime) && !type.equals(PNG.mime)
                    && !type.equals(GIF.mime) && !type.equals(WEBP.mime)) {
                throw invalid();
            }
        }
        try (InputStream input = file.getInputStream()) {
            ImageFormat detected = detect(input.readNBytes(16));
            if (!detected.extensions.contains(extension)) throw invalid();
            return detected;
        } catch (IOException e) {
            throw new BusinessException(StatusCode.FILE_UPLOAD_FAILED);
        }
    }

    private static ImageFormat detect(byte[] header) {
        if (header.length < 16) throw invalid();
        String hex = HexFormat.of().formatHex(header);
        if (hex.startsWith("ffd8ff")) return JPEG;
        if (hex.startsWith("89504e470d0a1a0a0000000d49484452")) return PNG;
        if (hex.startsWith("474946383761") || hex.startsWith("474946383961")) return GIF;
        // RIFF + 长度 + WEBP + 首块类型 VP8 / VP8L / VP8X
        if (hex.startsWith("52494646") && hex.startsWith("57454250565038", 16)
                && (header[15] == ' ' || header[15] == 'L' || header[15] == 'X')) return WEBP;
        throw invalid();
    }

    static BusinessException invalid() {
        return new BusinessException(StatusCode.PARAM_INVALID.getCode(), StatusCode.FILE_TYPE_NOT_ALLOWED.getMessage());
    }
}
