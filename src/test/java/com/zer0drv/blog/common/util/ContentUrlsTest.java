package com.zer0drv.blog.common.util;

import com.zer0drv.blog.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentUrlsTest {
    @Test
    void handlesDeepUploadPathsWithoutRecursion() {
        String path = "/uploads/" + "sub/".repeat(10_000);
        assertDoesNotThrow(() -> ContentUrls.requireAllowed(path + "image.png"));
        assertThrows(BusinessException.class, () -> ContentUrls.requireAllowed(path + "image.png/"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"https://example.org/path", "HTTP://localhost:9000/a.png?size=64", "/uploads/202611/photo.jpg"})
    void acceptsWebAndLocalUploads(String url) {
        assertDoesNotThrow(() -> ContentUrls.requireAllowed(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:void(0)", "data:image/png;base64,", "//example.org", "/assets/a",
            "http:missing-host", "/uploads/../test.jpg", "/uploads/%2E%2E/test.jpg"})
    void refusesOtherProtocolsAndPaths(String url) {
        var ex = assertThrows(BusinessException.class, () -> ContentUrls.requireAllowed(url));
        assertEquals("40023", ex.getCode());
    }
}
