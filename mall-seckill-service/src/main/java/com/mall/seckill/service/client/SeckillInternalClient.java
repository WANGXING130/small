package com.mall.seckill.service.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.close.api.CloseResult;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.seckill.api.dto.SeckillOrderLine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 单体 payment/close 调用 mall-seckill 内部 API 的客户端（seckill-internal-api.yaml）。
 *
 * <p>显式配置 connect/read 超时；网络异常映射 SYSTEM_BUSY，业务错误按 code 映射。</p>
 */
@Component
@ConditionalOnProperty(prefix = "seckill.remote", name = "enabled", havingValue = "true")
public class SeckillInternalClient {

    private static final String ORDERS_PATH = "/internal/seckill/orders/{orderNo}";
    private static final String REFUND_TASKS_PATH = "/internal/seckill/refund-tasks";
    private static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String internalToken;

    @Autowired
    public SeckillInternalClient(ObjectMapper objectMapper,
                                 SeckillRemoteProperties properties,
                                 @Value("${seckill.internal.token:}") String internalToken) {
        this(objectMapper, internalToken, buildRestClient(properties.getBaseUrl(),
                properties.getConnectTimeoutMs(), properties.getReadTimeoutMs()));
    }

    /**
     * 测试装配入口。
     */
    SeckillInternalClient(ObjectMapper objectMapper, String internalToken, RestClient restClient) {
        this.objectMapper = objectMapper;
        this.internalToken = internalToken;
        this.restClient = restClient;
    }

    static RestClient buildRestClient(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(positiveOrDefault(connectTimeoutMs, 2000));
        requestFactory.setReadTimeout(positiveOrDefault(readTimeoutMs, 5000));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    private static int positiveOrDefault(int value, int defaultValue) {
        return value > 0 ? value : defaultValue;
    }

    public Optional<PayableOrder> findOrder(String orderNo) {
        JsonNode root = execute(HttpMethod.GET, ORDERS_PATH, null, true, orderNo);
        return decodeData(root, PayableOrder.class);
    }

    public boolean markPaid(String orderNo) {
        JsonNode root = execute(HttpMethod.POST, ORDERS_PATH + "/paid", null, false, orderNo);
        return root != null && root.path("data").asBoolean(false);
    }

    public boolean markRefunded(String orderNo) {
        JsonNode root = execute(HttpMethod.POST, ORDERS_PATH + "/refunded", null, false, orderNo);
        return root != null && root.path("data").asBoolean(false);
    }

    public CloseResult close(String orderNo) {
        JsonNode root = execute(HttpMethod.POST, ORDERS_PATH + "/close", null, false, orderNo);
        return decodeRequiredData(root, CloseResult.class);
    }

    public Optional<SeckillOrderLine> findLine(String orderNo) {
        JsonNode root = execute(HttpMethod.GET, ORDERS_PATH + "/line", null, true, orderNo);
        return decodeData(root, SeckillOrderLine.class);
    }

    public void scheduleRefundTask(String refundNo, String orderNo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("refundNo", refundNo);
        body.put("orderNo", orderNo);
        execute(HttpMethod.POST, REFUND_TASKS_PATH, body, false);
    }

    private <T> Optional<T> decodeData(JsonNode root, Class<T> type) {
        if (root == null) {
            return Optional.empty();
        }
        JsonNode data = root.path("data");
        if (data.isMissingNode() || data.isNull()) {
            return Optional.empty();
        }
        return Optional.of(decode(data, type));
    }

    private <T> T decodeRequiredData(JsonNode root, Class<T> type) {
        JsonNode data = root == null ? null : root.path("data");
        if (data == null || data.isMissingNode() || data.isNull()) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "seckill internal api missing response data");
        }
        return decode(data, type);
    }

    private <T> T decode(JsonNode data, Class<T> type) {
        try {
            return objectMapper.treeToValue(data, type);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "failed to decode seckill internal api response");
        }
    }

    private JsonNode execute(HttpMethod method, String path, Object body,
                             boolean notFoundAsEmpty, Object... pathVars) {
        RestClient.RequestBodySpec request = restClient.method(method).uri(path, pathVars);
        if (internalToken != null && !internalToken.isBlank()) {
            request.header(INTERNAL_TOKEN_HEADER, internalToken);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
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
                    "seckill internal api request failed: " + e.getMessage());
        }
        if (notFoundAsEmpty && raw.status() == 404) {
            return null;
        }
        JsonNode root;
        try {
            root = raw.body().isBlank()
                    ? objectMapper.createObjectNode()
                    : objectMapper.readTree(raw.body());
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR,
                    "seckill internal api invalid response: HTTP " + raw.status());
        }
        int code = root.path("code").asInt(-1);
        if (code == 0) {
            return root;
        }
        if (notFoundAsEmpty && code == ErrorCode.ORDER_NOT_FOUND.getCode()) {
            return null;
        }
        String message = root.path("message").asText("seckill internal api failed");
        throw new BizException(mapErrorCode(code), message);
    }

    private static ErrorCode mapErrorCode(int code) {
        for (ErrorCode value : ErrorCode.values()) {
            if (value.getCode() == code) {
                return value;
            }
        }
        return ErrorCode.INTERNAL_ERROR;
    }

    private record RawResponse(int status, String body) {
    }
}
