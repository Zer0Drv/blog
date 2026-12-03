package com.zer0drv.blog.analytics;

import com.google.common.net.InternetDomainName;
import com.zer0drv.blog.common.analytics.ContentAnalyticsCapture;
import com.zer0drv.blog.common.sensitive.SensitiveWordChecker;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.IDN;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
@Slf4j
class ContentAnalyticsCollector implements ContentAnalyticsCapture {

    private static final int QUEUE_CAPACITY = 128;
    private static final long ONE_MINUTE = TimeUnit.MINUTES.toNanos(1);
    private static final int MAX_DOMAIN_LENGTH = 253;
    private static final int MAX_KEYWORD_LENGTH = 48;
    private static final Pattern AUTOMATED_AGENT = Pattern.compile(
            "bot|crawler|spider|slurp|headless|facebookexternalhit|preview|curl/|wget/|python-requests|httpclient",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPACES = Pattern.compile("\\p{Zs}+");
    private static final Pattern TOPIC_WORDS = Pattern.compile("\\p{L}[\\p{L}\\p{M}]*"
            + "(?: \\p{L}[\\p{L}\\p{M}]*){0,4}");
    private static final Pattern LONG_ASCII_FRAGMENT = Pattern.compile("[a-z]{25,}");
    private static final Pattern SENSITIVE_HINTS = Pattern.compile(
            "(?:^| )(?:passwords?|passwd|passphrases?|secrets?|tokens?|cookies?|bearer|credentials?"
                    + "|api ?keys?|session ?ids?|private ?keys?|user ?names?|e ?mail"
                    + "|phone ?numbers?|home ?address|credit ?cards?|passports?)(?: |$)"
                    + "|口令|密码|密钥|凭据|验证码|身份证|手机号|银行卡|信用卡|护照|用户名|邮箱|住址|令牌");

    private final ContentAnalyticsWriter writer;
    private final SensitiveWordChecker sensitiveWords;
    private final CaptureBudget views = new CaptureBudget(120);
    private final CaptureBudget searches = new CaptureBudget(30);
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY), Thread.ofPlatform().daemon().name("content-analytics-", 1).factory());

    @Override
    public void recordView(Long articleId, boolean firstToday, String referrer, String userAgent) {
        if (articleId == null || articleId <= 0 || !isVisitor(userAgent) || !views.take(System.nanoTime())) return;
        LocalDate day = LocalDate.now(ZoneOffset.UTC);
        String source = registrableDomain(referrer);
        submit(() -> writer.recordView(day, articleId, firstToday, source));
    }

    @Override
    public void recordEmptySearch(String keyword, String userAgent) {
        if (!isVisitor(userAgent)) return;
        String term = topicTerm(keyword);
        if (term == null || !searches.take(System.nanoTime())) return;
        LocalDate day = LocalDate.now(ZoneOffset.UTC);
        submit(() -> {
            if (!sensitiveWords.containsSensitiveWord(term)) writer.recordEmptySearch(day, term);
        });
    }

    private void submit(Runnable write) {
        try {
            executor.execute(() -> {
                try {
                    write.run();
                } catch (RuntimeException ignored) {
                    log.debug("Content analytics capture failed");
                }
            });
        } catch (RejectedExecutionException ignored) {
            log.debug("Content analytics queue unavailable");
        }
    }

    @PreDestroy
    void stopCapture() {
        executor.shutdownNow();
    }

    static boolean isVisitor(String userAgent) {
        return userAgent != null && userAgent.length() <= 1024 && !userAgent.isBlank()
                && !AUTOMATED_AGENT.matcher(userAgent).find();
    }

    static String registrableDomain(String hostname) {
        if (hostname == null || hostname.isBlank() || hostname.length() > MAX_DOMAIN_LENGTH) return null;
        try {
            String ascii = IDN.toASCII(hostname, IDN.USE_STD3_ASCII_RULES);
            InternetDomainName domain = InternetDomainName.from(ascii);
            // Drop all tenant subdomains, including identities attached to private hosting suffixes.
            return domain.isUnderRegistrySuffix() ? domain.topDomainUnderRegistrySuffix().toString() : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static String topicTerm(String keyword) {
        if (keyword == null || keyword.length() > MAX_KEYWORD_LENGTH * 4) return null;
        String normal = Normalizer.normalize(keyword, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String term = SPACES.matcher(normal).replaceAll(" ").strip();
        return term.codePointCount(0, term.length()) <= MAX_KEYWORD_LENGTH && TOPIC_WORDS.matcher(term).matches()
                && !LONG_ASCII_FRAGMENT.matcher(term).find() && !SENSITIVE_HINTS.matcher(term).find() ? term : null;
    }

    /** Separate per-process budgets bound anonymous writes without storing visitor information. */
    static final class CaptureBudget {
        private final int limit;
        private int used;
        private long started;

        CaptureBudget(int limit) {
            this.limit = limit;
        }

        synchronized boolean take(long now) {
            if (used == 0 || now - started >= ONE_MINUTE) {
                started = now;
                used = 0;
            }
            if (used >= limit) return false;
            used++;
            return true;
        }
    }
}
