package com.zer0drv.blog.upload.service;

import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import com.zer0drv.blog.sysconfig.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

/** 每个用户按自然日计数。原子预留一次上传，已有计数沿用，旧版无 TTL 的键补设过期时间。 */
@Component
@RequiredArgsConstructor
public class UploadQuota {
    private static final RedisScript<Long> RESERVE = RedisScript.of("""
            local count = tonumber(redis.call('GET', KEYS[1]) or '0')
            if count >= tonumber(ARGV[1]) then
                redis.call('EXPIRE', KEYS[1], 86400, 'NX')
                return 0
            end
            redis.call('INCR', KEYS[1])
            redis.call('EXPIRE', KEYS[1], 86400, 'NX')
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final SysConfigService sysConfig;

    public void reserve(long userId) {
        String key = "blog:upload:daily:%d:%s".formatted(userId, LocalDate.now());
        long limit = sysConfig.getLong("blog.upload-daily-limit");
        Long result = redis.execute(RESERVE, List.of(key), Long.toString(limit));
        if (result == null) throw new BusinessException(StatusCode.FILE_UPLOAD_FAILED);
        if (result == 0) throw new BusinessException(StatusCode.UPLOAD_DAILY_LIMIT_EXCEEDED);
    }
}
