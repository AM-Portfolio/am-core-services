package com.am.mcp.client;

import com.am.mcp.auth.AuthTokenProvider;
import com.am.mcp.config.AmMcpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

/**
 * Thin HTTP client for Phase 2b extended market-data routes (Waves M1–M4) on am-market-data.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MarketExtendedApiClient {

    private final RestClient restClient;
    private final AuthTokenProvider authTokenProvider;
    private final AmMcpProperties props;

    public Object get(String path, Map<String, Object> queryParams) {
        UriComponentsBuilder uri = UriComponentsBuilder
                .fromHttpUrl(props.getServices().getMarketDataUrl() + path);
        if (queryParams != null) {
            queryParams.forEach((k, v) -> {
                if (v != null && !v.toString().isBlank()) {
                    uri.queryParam(k, v);
                }
            });
        }
        String token = authTokenProvider.getToken();
        RestClient.RequestHeadersSpec<?> spec = restClient.get()
                .uri(uri.toUriString())
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.retrieve().body(Object.class);
    }

    public Object post(String path, Object body) {
        String url = props.getServices().getMarketDataUrl() + path;
        String token = authTokenProvider.getToken();
        RestClient.RequestBodySpec spec = restClient.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.body(body != null ? body : Map.of()).retrieve().body(Object.class);
    }

    public Object delete(String path) {
        String url = props.getServices().getMarketDataUrl() + path;
        String token = authTokenProvider.getToken();
        RestClient.RequestHeadersSpec<?> spec = restClient.delete()
                .uri(url)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.retrieve().body(Object.class);
    }
}
