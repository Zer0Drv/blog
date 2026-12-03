package com.zer0drv.blog.analytics;

import com.zer0drv.blog.common.response.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** The admin route is covered by the role requirement in SecurityConfig. */
@RestController
@RequestMapping("/admin/stats")
@RequiredArgsConstructor
public class ContentAnalyticsController {
    private final ContentAnalyticsReportService reports;

    @GetMapping("/content")
    public Result<ContentAnalyticsReport> content(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return Result.ok(reports.report(from, to));
    }
}
