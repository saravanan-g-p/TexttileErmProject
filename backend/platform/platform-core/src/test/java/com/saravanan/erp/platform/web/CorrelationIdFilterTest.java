package com.saravanan.erp.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void keepsAValidIncomingIdAndExposesItDownstreamAndInTheMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader(CorrelationId.HEADER, "pos-BR01-T2:000123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenHeader = new AtomicReference<>();
        AtomicReference<String> seenMdc = new AtomicReference<>();

        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seenHeader.set(((HttpServletRequest) req).getHeader(CorrelationId.HEADER));
                seenMdc.set(MDC.get(CorrelationId.MDC_KEY));
            }
        });

        assertThat(seenHeader.get()).isEqualTo("pos-BR01-T2:000123");
        assertThat(seenMdc.get()).isEqualTo("pos-BR01-T2:000123");
        assertThat(response.getHeader(CorrelationId.HEADER)).isEqualTo("pos-BR01-T2:000123");
        assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
    }

    @Test
    void generatesAUuidV7WhenTheHeaderIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<HttpServletRequest> downstream = new AtomicReference<>();

        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                downstream.set((HttpServletRequest) req);
            }
        });

        String generated = response.getHeader(CorrelationId.HEADER);
        assertThat(UUID.fromString(generated).version()).isEqualTo(7);
        assertThat(downstream.get().getHeader(CorrelationId.HEADER)).isEqualTo(generated);
        assertThat(Collections.list(downstream.get().getHeaderNames())).contains(CorrelationId.HEADER);
    }

    @Test
    void replacesAMalformedIdSoLogsCannotBeInjected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        request.addHeader(CorrelationId.HEADER, "abc\n2026-11-28 ERROR forged line");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<HttpServletRequest> downstream = new AtomicReference<>();

        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                downstream.set((HttpServletRequest) req);
            }
        });

        String replaced = response.getHeader(CorrelationId.HEADER);
        assertThat(CorrelationId.isValid(replaced)).isTrue();
        assertThat(replaced).doesNotContain("forged");
        assertThat(Collections.list(downstream.get().getHeaders(CorrelationId.HEADER))).containsExactly(replaced);
    }

    @Test
    void rejectsIdsLongerThanTheColumn() {
        assertThat(CorrelationId.isValid("a".repeat(64))).isTrue();
        assertThat(CorrelationId.isValid("a".repeat(65))).isFalse();
        assertThat(CorrelationId.isValid("")).isFalse();
    }
}
