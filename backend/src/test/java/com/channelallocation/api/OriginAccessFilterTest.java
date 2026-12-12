package com.channelallocation.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import static org.assertj.core.api.Assertions.assertThat;

class OriginAccessFilterTest {
    @Test void cloudApiAcceptsOnlyConfiguredOrigin() throws Exception {
        String secret = "origin-test-value-that-is-at-least-32-characters";
        var filter = new OriginAccessFilter(true, secret);
        for (String header : new String[] {null, "wrong", secret}) {
            var request = new MockHttpServletRequest("GET", "/api/portfolio");
            if (header != null) request.addHeader("X-Workbench-Origin", header);
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            filter.doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(secret.equals(header) ? 200 : 403);
        }
    }
}
