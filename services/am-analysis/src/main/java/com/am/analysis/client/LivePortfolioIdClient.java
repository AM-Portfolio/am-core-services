package com.am.analysis.client;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Fetches live am-portfolio IDs for an owner (internal secret).
 * Used by the dashboard orphan filter so deleted books cannot inflate wealth.
 */
@Slf4j
@Component
public class LivePortfolioIdClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String internalSecret;

    @Autowired
    public LivePortfolioIdClient(
            RestTemplateBuilder restTemplateBuilder,
            @Value("${am.portfolio.service.url:http://am-portfolio-dev:8080}") String baseUrl,
            @Value("${app.jwt.internal-secret:}") String internalSecret) {
        this.restTemplate = restTemplateBuilder
                .setConnectTimeout(Duration.ofSeconds(2))
                .setReadTimeout(Duration.ofSeconds(5))
                .build();
        this.baseUrl = baseUrl != null && baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;
        this.internalSecret = internalSecret != null ? internalSecret : "";
    }

    /** Test entry point. */
    LivePortfolioIdClient(RestTemplate restTemplate, String baseUrl, String internalSecret) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl != null && baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;
        this.internalSecret = internalSecret != null ? internalSecret : "";
    }

    /**
     * @return empty when fetch cannot be trusted (fail-open); otherwise the live UUID set
     *         (may be empty if the user has no portfolios)
     */
    @CircuitBreaker(name = "portfolioService", fallbackMethod = "liveIdsFallback")
    @Retry(name = "portfolioService")
    public Optional<Set<String>> fetchLivePortfolioIds(String ownerId) {
        if (ownerId == null || ownerId.isBlank()) {
            return Optional.empty();
        }
        if (internalSecret.isBlank()) {
            log.warn("[LivePortfolioIds] app.jwt.internal-secret unset — skipping orphan filter");
            return Optional.empty();
        }

        String url = UriComponentsBuilder
                .fromUriString(baseUrl + "/v1/portfolios/internal/ids")
                .queryParam("ownerId", ownerId)
                .toUriString();

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Secret", internalSecret);

        ResponseEntity<List<String>> response = restTemplate.exchange(
                url,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<List<String>>() {});

        List<String> body = response.getBody();
        if (body == null) {
            return Optional.of(Collections.emptySet());
        }
        Set<String> ids = new HashSet<>();
        for (String id : body) {
            if (id != null && !id.isBlank()) {
                ids.add(id.trim());
            }
        }
        return Optional.of(ids);
    }

    @SuppressWarnings("unused")
    Optional<Set<String>> liveIdsFallback(String ownerId, Throwable ex) {
        log.warn("[LivePortfolioIds] portfolio list failed for ownerId={} — fail-open: {}",
                ownerId, ex != null ? ex.getMessage() : "unknown");
        return Optional.empty();
    }
}
