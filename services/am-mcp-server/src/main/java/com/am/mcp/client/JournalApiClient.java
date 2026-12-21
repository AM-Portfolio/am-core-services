package com.am.mcp.client;

import com.am.mcp.auth.AuthTokenProvider;
import com.am.mcp.config.AmMcpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Thin HTTP client for trade journal read APIs on am-trade-management-service.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JournalApiClient {

    private final RestClient restClient;
    private final AuthTokenProvider authTokenProvider;
    private final AmMcpProperties props;

    public Object getUserEntries(String userId, String symbol, String status, Integer limit) {
        UriComponentsBuilder uri = UriComponentsBuilder
                .fromHttpUrl(props.getServices().getTradeUrl() + "/v1/journal/user");
        if (userId != null && !userId.isBlank()) {
            uri.queryParam("userId", userId);
        }
        if (symbol != null && !symbol.isBlank()) {
            uri.queryParam("symbol", symbol);
        }
        if (status != null && !status.isBlank()) {
            uri.queryParam("status", status);
        }
        if (limit != null && limit > 0) {
            uri.queryParam("limit", Math.min(limit, 100));
        }
        return get(uri.toUriString());
    }

    public Object getSummary(String userId) {
        return getWithUser("/v1/journal/summary", userId);
    }

    public Object getMistakeSummary(String userId) {
        return getWithUser("/v1/journal/mistakes/summary", userId);
    }

    public Object getLessons(String userId) {
        return getWithUser("/v1/journal/lessons", userId);
    }

    public Object getAdherence(String userId) {
        return getWithUser("/v1/journal/adherence", userId);
    }

    public Object getReportCard(String userId) {
        return getWithUser("/v1/journal/report-card", userId);
    }

    private Object getWithUser(String path, String userId) {
        UriComponentsBuilder uri = UriComponentsBuilder
                .fromHttpUrl(props.getServices().getTradeUrl() + path);
        if (userId != null && !userId.isBlank()) {
            uri.queryParam("userId", userId);
        }
        return get(uri.toUriString());
    }

    private Object get(String uri) {
        String token = authTokenProvider.getToken();
        RestClient.RequestHeadersSpec<?> spec = restClient.get()
                .uri(uri)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.retrieve().body(Object.class);
    }
}
