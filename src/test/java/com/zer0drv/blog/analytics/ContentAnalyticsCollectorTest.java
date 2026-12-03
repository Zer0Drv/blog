package com.zer0drv.blog.analytics;

import com.zer0drv.blog.common.sensitive.SensitiveWordChecker;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentAnalyticsCollectorTest {
    private static final String BROWSER = "Mozilla/5.0 Chrome/147.0.0.0 Safari/537.36";

    @Test
    void sourceExcludesSubdomainsPathsIdentifiersAndLocalAddresses() {
        assertEquals("example.co.uk", ContentAnalyticsCollector.registrableDomain("Visitor.Example.CO.UK."));
        assertEquals("github.io", ContentAnalyticsCollector.registrableDomain("reader.github.io"));
        assertEquals("xn--bcher-kva.de", ContentAnalyticsCollector.registrableDomain("Bücher.de"));
        for (String value : new String[]{"", "https://example.com/private?token=x", "example.com/privacy",
                "name@example.com", "example.com:443", "192.0.2.1", "[::1]", "localhost", "co.uk", "home.lan"}) {
            assertNull(ContentAnalyticsCollector.registrableDomain(value), value);
        }
    }

    @Test
    void onlyBoundedTopicTermsAreEligible() {
        assertEquals("java 教程", ContentAnalyticsCollector.topicTerm("  ＪＡＶＡ　教程  "));
        assertEquals("café", ContentAnalyticsCollector.topicTerm("Cafe\u0301"));
        for (String value : new String[]{"", "user@example.com", "https://example.com", "12987654321",
                "a_credential", "数据库密码", " API　KEY ", "sessionid", "password my login", "张三 邮箱", "e mail alex",
                "alpha beta gamma delta epsilon zeta", "a".repeat(25), "搜".repeat(49)}) {
            assertNull(ContentAnalyticsCollector.topicTerm(value), value);
        }
    }

    @Test
    void ignoresKnownBotsAndClientsWithoutUserAgent() {
        assertTrue(ContentAnalyticsCollector.isVisitor(BROWSER));
        for (String value : new String[]{null, " ", "Googlebot/2.1", "Mozilla HeadlessChrome/150", "curl/8.0"}) {
            assertFalse(ContentAnalyticsCollector.isVisitor(value), value);
        }
    }

    @Test
    void captureBudgetsRecoverIndependentlyAfterOneMinute() {
        var views = new ContentAnalyticsCollector.CaptureBudget(2);
        var searches = new ContentAnalyticsCollector.CaptureBudget(1);
        long start = 100L;
        assertTrue(views.take(start));
        assertTrue(views.take(start));
        assertFalse(views.take(start + TimeUnit.SECONDS.toNanos(59)));
        assertTrue(searches.take(start + 1));
        assertTrue(views.take(start + TimeUnit.MINUTES.toNanos(1)));
        assertFalse(searches.take(start + TimeUnit.MINUTES.toNanos(1)));
        assertTrue(searches.take(start + 1 + TimeUnit.MINUTES.toNanos(1)));
    }

    @Test
    void failedWritesAndConfiguredSensitiveTermsAreDiscardedWithoutBlockingFollowingCapture() {
        var writer = mock(ContentAnalyticsWriter.class);
        var sensitiveWords = mock(SensitiveWordChecker.class);
        doThrow(new IllegalStateException()).when(writer).recordView(any(), eq(10L), eq(true), eq("example.com"));
        when(sensitiveWords.containsSensitiveWord("remove this")).thenReturn(true);
        var collector = new ContentAnalyticsCollector(writer, sensitiveWords);
        try {
            collector.recordView(10L, true, "user.example.com", BROWSER);
            collector.recordEmptySearch("remove this", BROWSER);
            collector.recordEmptySearch(" Java 教程 ", BROWSER);

            verify(writer, timeout(3000)).recordEmptySearch(any(), eq("java 教程"));
            verify(writer).recordView(any(), eq(10L), eq(true), eq("example.com"));
            verify(writer, never()).recordEmptySearch(any(), eq("remove this"));
        } finally {
            collector.stopCapture();
        }
    }
}
