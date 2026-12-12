package com.zer0drv.blog.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertThrows;

class AllowedOriginsTest {
    @ParameterizedTest
    @ValueSource(strings = {"*", "https://*.example.org"})
    void rejectsWildcardsForBothHttpAndWebSocket(String origin) {
        assertThrows(IllegalArgumentException.class,
                () -> new AllowedOrigins(new String[]{"https://app.example.org", origin}));
    }
}
