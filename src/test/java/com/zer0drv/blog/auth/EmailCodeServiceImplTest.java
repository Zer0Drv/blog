package com.zer0drv.blog.auth;

import com.zer0drv.blog.auth.service.EmailCodeService;
import com.zer0drv.blog.auth.service.impl.EmailCodeServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.mail.SimpleMailMessage;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证码邮件与冷却。真实 Redis 的失败计数、并发消费由 InfrastructureRealIT 验证。
 *
 * @author Yoruhaki
 */
@ExtendWith(MockitoExtension.class)
class EmailCodeServiceImplTest {

    private static final String SCENE = EmailCodeService.SCENE_RESET;
    private static final String EMAIL = "bob@example.com";
    private static final String LIMIT_KEY = "blog:email-code:limit:" + SCENE + ":" + EMAIL;

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private ObjectProvider<JavaMailSender> mailSenderProvider;

    private EmailCodeServiceImpl emailCodeService;

    @BeforeEach
    void setUp() {
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        emailCodeService = new EmailCodeServiceImpl(stringRedisTemplate, mailSenderProvider);
    }

    @Test
    void resetCooldownSharesEmailCaseAndExpires() {
        when(valueOperations.setIfAbsent(LIMIT_KEY, "1", Duration.ofSeconds(60))).thenReturn(true, false);
        assertTrue(emailCodeService.reserveReset(EMAIL));
        assertFalse(emailCodeService.reserveReset("Bob@example.com"));
    }

    @Test
    void reservedResetUsesConfiguredFromAndSixDigits() {
        var sender = org.mockito.Mockito.mock(JavaMailSender.class);
        when(mailSenderProvider.getIfAvailable()).thenReturn(sender);
        ReflectionTestUtils.setField(emailCodeService, "from", "blog@example.com");
        emailCodeService.sendReservedReset(EMAIL);
        var mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(mail.capture());
        assertEquals("blog@example.com", mail.getValue().getFrom());
        assertEquals(EMAIL, mail.getValue().getTo()[0]);
        assertTrue(mail.getValue().getText().matches(".*：[0-9]{6}，.*"));
    }
}
