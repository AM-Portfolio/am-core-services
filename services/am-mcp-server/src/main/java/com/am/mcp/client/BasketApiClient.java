package com.am.mcp.client;

import com.am.mcp.auth.AuthTokenProvider;
import com.am.mcp.config.AmMcpProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Thin HTTP client for portfolio basket APIs (not yet in am-portfolio-client-lib OpenAPI).
 */
@Slf4j
@Component
public class BasketApiClient {

    private final RestClient restClient;
    private final RestClient longTimeoutRestClient;
    private final AuthTokenProvider authTokenProvider;
    private final AmMcpProperties props;

    public BasketApiClient(RestClient restClient,
                           AuthTokenProvider authTokenProvider,
                           AmMcpProperties props) {
        this.restClient = restClient;
        this.authTokenProvider = authTokenProvider;
        this.props = props;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getTimeouts().getConnectMs());
        factory.setReadTimeout(props.getTimeouts().getBasketReadMs());
        this.longTimeoutRestClient = RestClient.builder().requestFactory(factory).build();
    }

    public Object getOpportunities(Map<String, Object> body) {
        return post(longTimeoutRestClient, "/v1/basket/opportunities", body);
    }

    public Object getExposure(Map<String, Object> body) {
        return post(restClient, "/v1/basket/exposure", body);
    }

    public Object getAllocations(Map<String, Object> body) {
        return post(restClient, "/v1/basket/allocations", body);
    }

    public Object getPreview(Map<String, Object> body) {
        return post(restClient, "/v1/basket/preview", body);
    }

    public Object calculateQuantities(Map<String, Object> body) {
        return post(restClient, "/v1/basket/calculate-quantities", body);
    }

    private Object post(RestClient client, String path, Map<String, Object> body) {
        String base = props.getServices().getPortfolioUrl();
        String token = authTokenProvider.getToken();
        RestClient.RequestBodySpec spec = client.post()
                .uri(base + path)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            spec = spec.header("Authorization", "Bearer " + token);
        }
        return spec.body(body).retrieve().body(Object.class);
    }
}
