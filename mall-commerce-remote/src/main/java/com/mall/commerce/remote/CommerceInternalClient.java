package com.mall.commerce.remote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.close.api.CloseResult;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.nio.charset.StandardCharsets;

/**
 * 单体 close 调用 mall-commerce 内部 API 的客户端（commerce-internal-api.yaml）。
 *
 * <p>显式配置 connect/read 超时；网络异常映射 SYSTEM_BUSY，业务错误按 code 映射；
 * 内部 token 为空时启动 fail-fast。</p>
 */
public class CommerceInternalClient {

    private static final String ORDERS_PATH = "/internal/commerce/orders/{orderNo}";
    private static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 2000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 5000;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String internalToken;

    public CommerceInternalClient(ObjectMapper objectMapper,
                                  CommerceRemoteProperties properties,
                                  String internalToken) {
        this(objectMapper, internalToken, buildRestClient(properties.getBaseUrl(),
                properties.getConnectTimeoutMs(), properties.getReadTimeoutMs()));
    }

    CommerceInternalClient(ObjectMapper objectMapper, String internalToken, RestClient restClient) {
        if (internalToken == null || internalToken.isBlank()) {
            throw new IllegalStateException(
                    "commerce.internal.token must not be blank when commerce.remote.enabled=true");
        }
        this.objectMapper = objectMapper;
        this.internalToken = internalToken;
        this.restClient = restClient;
    }

    static RestClient buildRestClient(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(positiveOrDefault(connectTimeoutMs, DEFAULT_CONNECT_TIMEOUT_MS));
        requestFactory.setReadTimeout(positiveOrDefault(readTimeoutMs, DEFAULT_READ_TIMEOUT_MS));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    private static int positiveOrDefault(int value, int defaultValue) {
        return value > 0 ? value : defaultValue;
    }

    public CloseResult close(String orderNo) {
        JsonNode root = execute(HttpMethod.POST, ORDERS_PATH + "/close", orderNo);
        JsonNode data = root == null ? null : root.path("data");
        if (data == null || data.isMissingNode() || data.isNull()) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "commerce internal api missing response data");
        }
        try {
            return objectMapper.treeToValue(data, CloseResult.class);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "failed to decode commerce internal api response");
        }
    }

    private JsonNode execute(HttpMethod method, String path, Object... pathVars) {
        RestClient.RequestBodySpec request = restClient.method(method).uri(path, pathVars);
        request.header(INTERNAL_TOKEN_HEADER, internalToken);
        RawResponse raw;
        try {
            raw = request.exchange((req, response) -> {
                byte[] bytes = response.getBody() == null
                        ? new byte[0]
                        : response.getBody().readAllBytes();
                return new RawResponse(response.getStatusCode().value(),
                        new String(bytes, StandardCharsets.UTF_8));
            });
        } catch (RestClientException e) {
            throw new BizException(ErrorCode.SYSTEM_BUSY,
                    "commerce internal api request failed: " + e.getMessage());
        }
        JsonNode root;
        try {
            root = raw.body().isBlank()
                    ? objectMapper.createObjectNode()
                    : objectMapper.readTree(raw.body());
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "commerce internal api invalid response: HTTP " + raw.status());
        }
        int code = root.path("code").asInt(-1);
        if (code == 0) {
            return root;
        }
        String message = root.path("message").asText("commerce internal api failed");
        for (ErrorCode value : ErrorCode.values()) {
            if (value.getCode() == code) {
                throw new BizException(value, message);
            }
        }
        throw new BizException(ErrorCode.INTERNAL_ERROR,
                "commerce internal api HTTP " + raw.status() + ": " + message);
    }

    private record RawResponse(int status, String body) {
    }
}
