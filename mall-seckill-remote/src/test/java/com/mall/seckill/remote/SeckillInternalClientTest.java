package com.mall.seckill.remote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mall.close.api.CloseResult;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.seckill.api.dto.SeckillOrderLine;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SeckillInternalClientTest {

    private MockRestServiceServer server;
    private SeckillInternalClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://seckill.test");
        server = MockRestServiceServer.bindTo(builder).build();
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        client = new SeckillInternalClient(objectMapper, "internal-token", builder.build());
    }

    @Test
    void shouldFindOrderWithInternalTokenAndDecodeLocalDateTime() {
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/S-1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Internal-Token", "internal-token"))
                .andRespond(withSuccess("""
                        {"code":0,"message":"OK","data":{"bizType":2,"orderNo":"S-1",
                        "userId":9,"amount":9.90,"status":0,
                        "expireTime":"2026-12-15T12:00:00"}}
                        """, MediaType.APPLICATION_JSON));

        Optional<PayableOrder> result = client.findOrder("S-1");

        assertThat(result).isPresent().get().satisfies(order -> {
            assertThat(order.bizType()).isEqualTo(2);
            assertThat(order.orderNo()).isEqualTo("S-1");
            assertThat(order.userId()).isEqualTo(9L);
            assertThat(order.amount()).isEqualByComparingTo("9.90");
            assertThat(order.status()).isZero();
            assertThat(order.expireTime()).isEqualTo(LocalDateTime.of(2026, 12, 15, 12, 0));
        });
        server.verify();
    }

    @Test
    void shouldReturnEmptyWhenOrderNotFound() {
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/missing"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":4001,\"message\":\"订单不存在\"}"));

        assertThat(client.findOrder("missing")).isEmpty();
        server.verify();
    }

    @Test
    void shouldNotTreatArbitraryHttp404AsOrderNotFound() {
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/wrong-path"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.findOrder("wrong-path"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        server.verify();
    }

    @Test
    void shouldFailFastWhenInternalTokenBlank() {
        SeckillRemoteProperties properties = new SeckillRemoteProperties();

        assertThatThrownBy(() -> new SeckillInternalClient(
                new ObjectMapper(), properties, " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("seckill.internal.token");
    }

    @Test
    void shouldMarkPaidAndRefunded() {
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/S-1/paid"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Token", "internal-token"))
                .andRespond(withSuccess("{\"code\":0,\"data\":true}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/S-1/refunded"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"code\":0,\"data\":false}",
                        MediaType.APPLICATION_JSON));

        assertThat(client.markPaid("S-1")).isTrue();
        assertThat(client.markRefunded("S-1")).isFalse();
        server.verify();
    }

    @Test
    void shouldCloseOrderAndDecodeCloseResult() {
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/S-1/close"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"code\":0,\"data\":{\"status\":\"CLOSED\",\"remainingSeconds\":0}}",
                        MediaType.APPLICATION_JSON));

        CloseResult result = client.close("S-1");

        assertThat(result).isEqualTo(CloseResult.closed());
        server.verify();
    }

    @Test
    void shouldFindLineAndTreatNotFoundAsEmpty() {
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/S-1/line"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"code\":0,\"data\":{\"skuId\":2001,\"quantity\":1}}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/missing/line"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"code\":4001,\"message\":\"订单不存在\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(client.findLine("S-1")).contains(new SeckillOrderLine(2001L, 1));
        assertThat(client.findLine("missing")).isEmpty();
        server.verify();
    }

    @Test
    void shouldScheduleRefundTaskWithJsonBody() {
        server.expect(requestTo("http://seckill.test/internal/seckill/refund-tasks"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Token", "internal-token"))
                .andExpect(content().json("{\"refundNo\":\"R-1\",\"orderNo\":\"S-1\"}"))
                .andRespond(withSuccess("{\"code\":0,\"message\":\"OK\"}",
                        MediaType.APPLICATION_JSON));

        client.scheduleRefundTask("R-1", "S-1");

        server.verify();
    }

    @Test
    void shouldMapBusinessErrorAndInvalidResponse() {
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/S-1/paid"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"code\":4002,\"message\":\"订单状态不允许该操作\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://seckill.test/internal/seckill/orders/S-1/close"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("not-json", MediaType.TEXT_PLAIN));

        assertThatThrownBy(() -> client.markPaid("S-1"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        assertThatThrownBy(() -> client.close("S-1"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        server.verify();
    }

    @Test
    void shouldFailFastWhenRemoteReadTimesOut() throws Exception {
        HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor = Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r);
            thread.setDaemon(true);
            return thread;
        });
        httpServer.setExecutor(executor);
        httpServer.createContext("/internal/seckill/orders/S-TIMEOUT", exchange -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"code\":0}".getBytes(StandardCharsets.UTF_8);
            try {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } catch (Exception ignored) {
                // client already timed out
            } finally {
                exchange.close();
            }
        });
        httpServer.start();
        try {
            int port = httpServer.getAddress().getPort();
            SeckillInternalClient timedClient = new SeckillInternalClient(
                    new ObjectMapper(), "internal-token",
                    SeckillInternalClient.buildRestClient(
                            "http://127.0.0.1:" + port, 300, 200));

            long start = System.nanoTime();
            assertThatThrownBy(() -> timedClient.findOrder("S-TIMEOUT"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SYSTEM_BUSY));
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isLessThan(Duration.ofMillis(1200));
        } finally {
            httpServer.stop(0);
            executor.shutdownNow();
        }
    }
}
