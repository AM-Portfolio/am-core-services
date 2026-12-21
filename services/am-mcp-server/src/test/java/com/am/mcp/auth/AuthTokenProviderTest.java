package com.am.mcp.auth;

import com.am.mcp.config.AmMcpProperties;
import com.am.security.context.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AuthTokenProviderTest {

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    void prefersInboundUserTokenOverStaticAndServiceLogin() {
        AmMcpProperties props = new AmMcpProperties();
        props.getAuth().setStaticToken("static-token");
        props.getAuth().setUsername("svc");
        props.getAuth().setPassword("pw");
        props.getAuth().setUrl("http://identity");

        AuthTokenProvider provider = new AuthTokenProvider(props, mock(RestClient.class));
        String userJwt = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "."
                + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"u-1\",\"email\":\"alice@example.com\",\"preferred_username\":\"alice\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + ".sig";
        UserContext.setToken(userJwt);

        assertThat(provider.getToken()).isEqualTo(userJwt);
    }

    @Test
    void fallsBackToStaticWhenNoUserContext() {
        AmMcpProperties props = new AmMcpProperties();
        props.getAuth().setStaticToken("static-token");

        AuthTokenProvider provider = new AuthTokenProvider(props, mock(RestClient.class));

        assertThat(provider.getToken()).isEqualTo("static-token");
    }
}
