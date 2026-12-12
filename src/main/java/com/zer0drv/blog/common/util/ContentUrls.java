package com.zer0drv.blog.common.util;

import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import org.jsoup.Jsoup;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/** 公开内容的 URL 校验与富文本清洗。可选字段仍允许留空。 */
public final class ContentUrls {
    private static final Pattern UPLOAD_PATH = Pattern.compile("/uploads/(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+[.][a-zA-Z0-9]+");
    private static final Cleaner CLEANER = new Cleaner(Safelist.relaxed().preserveRelativeLinks(true));

    private ContentUrls() {}

    public static void requireAllowed(String value) {
        if (value != null && !value.isBlank() && !allowed(value)) {
            throw new BusinessException(StatusCode.PARAM_INVALID.getCode(), "仅支持 HTTP(S) 地址或本站 /uploads/ 图片路径");
        }
    }

    private static boolean allowed(String value) {
        try {
            URI uri = new URI(value);
            if (value.startsWith("/uploads/")) return UPLOAD_PATH.matcher(uri.getRawPath()).matches();
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    public static String cleanRichText(String html) {
        // 基址仅供 jsoup 检查协议，保留本站相对路径，不把占位域名写回正文。
        var body = CLEANER.clean(Jsoup.parseBodyFragment(html, "https://site.invalid/")).body();
        body.select("img[src]").forEach(img -> {
            if (!allowed(img.attr("src"))) img.removeAttr("src");
        });
        return body.html();
    }
}
