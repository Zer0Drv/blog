package com.zer0drv.blog.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/** HTTP 与 WebSocket 共用显式的跨源白名单。同源请求无须配置。 */
@Component
public final class AllowedOrigins {
    private final String[] origins;

    public AllowedOrigins(@Value("${blog.cors.allowed-origins:${CORS_ALLOWED_ORIGINS:http://localhost:5173}}")
                          String[] configured) {
        if (Arrays.stream(configured).anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalArgumentException("Credentialed CORS requires explicit allowed origins");
        }
        this.origins = Arrays.stream(configured).map(String::trim).filter(origin -> !origin.isEmpty()).toArray(String[]::new);
    }

    public String[] values() {
        return origins.clone();
    }
}
