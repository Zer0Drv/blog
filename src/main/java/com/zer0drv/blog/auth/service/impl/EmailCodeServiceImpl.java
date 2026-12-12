package com.zer0drv.blog.auth.service.impl;

import com.zer0drv.blog.auth.service.EmailCodeService;
import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * 邮箱验证码服务实现（#3）：
 * - verify 失败计数：同一 scene+email 连续失败 5 次即作废当前验证码（需重新发送），防 6 位码爆破；
 * - dev 兜底日志不再打印明文验证码，仅提示是否写入 Redis。
 *
 * @author Yoruhaki
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailCodeServiceImpl implements EmailCodeService {

    private static final String CODE_KEY = "blog:email-code:%s:%s";
    private static final String LIMIT_KEY = "blog:email-code:limit:%s:%s";

    /**
     * 校验失败计数键（#3）：与验证码同 TTL
     */
    private static final String FAIL_KEY = "blog:email-code:fail:%s:%s";

    /**
     * 连续失败上限：达到即作废当前验证码（#3）
     */
    private static final long MAX_VERIFY_FAILURES = 5;

    private static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final Duration LIMIT_TTL = Duration.ofSeconds(60);

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;

    @Value("${blog.mail.from:${spring.mail.username:}}")
    private String from;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final RedisScript<Long> ISSUE = RedisScript.of("""
            redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])
            return redis.call('DEL', KEYS[2])
            """, Long.class);
    // 同一验证码只能成功一次。失败计数、过期及达上限作废与比对在一个原子操作内完成。
    private static final RedisScript<Long> VERIFY = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                redis.call('DEL', KEYS[1], KEYS[2])
                return 1
            end
            local failures = redis.call('INCR', KEYS[2])
            if failures == 1 then redis.call('EXPIRE', KEYS[2], ARGV[2]) end
            if failures >= tonumber(ARGV[3]) then redis.call('DEL', KEYS[1], KEYS[2]) end
            return 0
            """, Long.class);

    private static List<String> keys(String scene, String email) {
        return List.of(CODE_KEY.formatted(scene, email), FAIL_KEY.formatted(scene, email));
    }

    private boolean reserve(String scene, String email) {
        String limitKey = LIMIT_KEY.formatted(scene, email.toLowerCase(Locale.ROOT));
        return Boolean.TRUE.equals(stringRedisTemplate.opsForValue().setIfAbsent(limitKey, "1", LIMIT_TTL));
    }

    @Override
    public void sendCode(String scene, String email) {
        if (!reserve(scene, email)) throw new BusinessException(StatusCode.EMAIL_CODE_TOO_FREQUENT);
        deliver(scene, email);
    }

    @Override
    public boolean reserveReset(String email) {
        return reserve(SCENE_RESET, email);
    }

    @Async
    @Override
    public void sendReservedReset(String email) {
        deliver(SCENE_RESET, email);
    }

    private void deliver(String scene, String email) {
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        stringRedisTemplate.execute(ISSUE, keys(scene, email), code, Long.toString(CODE_TTL.toSeconds()));

        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null) {
            // dev 兜底（#3）：不再明文打印验证码，仅提示到 Redis 读取；生产必须配置 spring.mail.*
            log.warn("【dev-email-fallback】scene={}（未配置 SMTP，验证码仅写入 Redis）", scene);
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(email);
        message.setFrom(from);
        message.setSubject("【Blog】邮箱验证码");
        message.setText("您的验证码是：" + code + "，10 分钟内有效。若非本人操作请忽略。");
        mailSender.send(message);
    }

    @Override
    public boolean verify(String scene, String email, String code) {
        Long result = stringRedisTemplate.execute(VERIFY, keys(scene, email), code,
                Long.toString(CODE_TTL.toSeconds()), Long.toString(MAX_VERIFY_FAILURES));
        return Long.valueOf(1L).equals(result);
    }
}
