package com.zer0drv.blog.config;

import com.zer0drv.blog.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RequestIdFilterTest {
    private String observed;

    @RestController
    class Fixture {
        @GetMapping("/failure")
        void failure() {
            observed = MDC.get("requestId");
            throw new IllegalStateException("internal detail");
        }

        @GetMapping("/denied")
        void denied() {
            throw new BadCredentialsException("internal detail");
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Fixture())
            .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new RequestIdFilter()).build();

    @Test
    void unexpectedFailuresHaveMatchingMdcAndResponseId() throws Exception {
        mvc.perform(get("/failure").header("X-Request-Id", "gateway_1-2"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string("X-Request-Id", "gateway_1-2"))
                .andExpect(jsonPath("$.code").value("50000"))
                .andExpect(jsonPath("$.message").value("服务器错误"));
        assertEquals("gateway_1-2", observed);
        assertNull(MDC.get("requestId"));
    }

    @Test
    void missingAndUnsafeIdsAreReplacedAndOuterContextIsRestored() throws Exception {
        try (var ignored = MDC.putCloseable("requestId", "outer")) {
            String first = mvc.perform(get("/denied"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("40100"))
                    .andExpect(header().exists("X-Request-Id"))
                    .andReturn().getResponse().getHeader("X-Request-Id");
            mvc.perform(get("/failure").header("X-Request-Id", "bad id!"))
                    .andExpect(status().isInternalServerError());
            assertNotNull(observed);
            assertNotEquals(first, observed);
            assertNotEquals("bad id!", observed);
            assertEquals("outer", MDC.get("requestId"));
        }
    }
}
