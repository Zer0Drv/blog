package com.zer0drv.blog.upload.controller;

import com.zer0drv.blog.attachment.domain.Attachment;
import com.zer0drv.blog.attachment.service.AttachmentService;
import com.zer0drv.blog.common.response.Result;
import com.zer0drv.blog.common.util.JwtSubjects;
import com.zer0drv.blog.upload.service.UploadService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * @author Yoruhaki
 */
@RestController
@RequestMapping("/upload")
@RequiredArgsConstructor
public class UploadController {
    private final UploadService uploadService;
    private final AttachmentService attachmentService;

    /**
     * 上传图片（已登录即可），返回 {url, id}。
     * 上传成功后落一条附件库记录（未分组）；id 以字符串返回避免 JS Long 精度丢失，
     * 前端只消费 url，不受影响。
     * 频率限制（#6-4）：每用户每日配额，超限拒绝（UPLOAD_DAILY_LIMIT_EXCEEDED）。
     */
    @PostMapping("/image")
    public Result<Map<String, String>> uploadImage(@AuthenticationPrincipal Jwt jwt,
                                                   @RequestParam("file") MultipartFile file) {
        Long userId = JwtSubjects.userIdOf(jwt);
        UploadService.UploadedImage image = uploadService.uploadImage(userId, file);
        Attachment attachment = attachmentService.recordUpload(userId, file, image.url(), image.mediaType());
        return Result.ok(Map.of("url", image.url(), "id", String.valueOf(attachment.getId())));
    }
}
