package com.am.mcp.client;

import com.am.mcp.auth.AuthTokenProvider;
import com.am.mcp.config.AmMcpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * HTTP client for Phase 3 authenticated write operations (Journal, Paper Trade, Portfolio Edit, Basket Drafts, OMS Orders).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WriteApiClient {

    private final RestClient restClient;
    private final AuthTokenProvider authTokenProvider;
    private final AmMcpProperties props;

    public Object get(String baseUrl, String path) {
        String token = authTokenProvider.getToken();
        RestClient.RequestHeadersSpec<?> spec = restClient.get()
                .uri(baseUrl + path)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.retrieve().body(Object.class);
    }

    public Object post(String baseUrl, String path, Object body) {
        String token = authTokenProvider.getToken();
        RestClient.RequestBodySpec spec = restClient.post()
                .uri(baseUrl + path)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.body(body != null ? body : Map.of()).retrieve().body(Object.class);
    }

    public Object postWithHeaders(String baseUrl, String path, Object body, Map<String, String> headers) {
        String token = authTokenProvider.getToken();
        RestClient.RequestBodySpec spec = restClient.post()
                .uri(baseUrl + path)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        for (Map.Entry<String, String> h : headers.entrySet()) {
            spec = spec.header(h.getKey(), h.getValue());
        }
        return spec.body(body != null ? body : Map.of()).retrieve().body(Object.class);
    }

    public Object put(String baseUrl, String path, Object body) {
        String token = authTokenProvider.getToken();
        RestClient.RequestBodySpec spec = restClient.put()
                .uri(baseUrl + path)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.body(body != null ? body : Map.of()).retrieve().body(Object.class);
    }

    public String tradeBaseUrl() {
        return props.getServices().getTradeUrl();
    }

    public String portfolioBaseUrl() {
        return props.getServices().getPortfolioUrl();
    }

    public String omsBaseUrl() {
        return props.getServices().getOmsUrl();
    }
}
