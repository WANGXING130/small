package com.mall.commerce.remote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.close.api.CloseResult;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CommerceInternalClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void shouldCallCloseEndpointAndDecodeResult() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://commerce");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CommerceInternalClient client = new CommerceInternalClient(MAPPER, "secret-token", builder.build());
        server.expect(requestTo("http://commerce/internal/commerce/orders/N-1/close"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Token", "secret-token"))
                .andRespond(withSuccess("""
                        {"code":0,"message":"OK","serverTime":1,
                         "data":{"status":"CLOSED","remainingSeconds":0}}
                        """, MediaType.APPLICATION_JSON));

        CloseResult result = client.close("N-1");

        assertThat(result.status()).isEqualTo(CloseResult.Status.CLOSED);
        server.verify();
    }

    @Test
    void shouldMapBusinessErrorAndInvalidResponse() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://commerce");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CommerceInternalClient client = new CommerceInternalClient(MAPPER, "token", builder.build());
        server.expect(requestTo("http://commerce/internal/commerce/orders/N-2/close"))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":4002,\"message\":\"订单状态已变化\",\"serverTime\":1}"));
        assertThatThrownBy(() -> client.close("N-2"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        server.verify();

        RestClient.Builder builder2 = RestClient.builder().baseUrl("http://commerce");
        MockRestServiceServer server2 = MockRestServiceServer.bindTo(builder2).build();
        CommerceInternalClient client2 = new CommerceInternalClient(MAPPER, "token", builder2.build());
        server2.expect(requestTo("http://commerce/internal/commerce/orders/N-3/close"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.TEXT_PLAIN)
                        .body("not found"));
        assertThatThrownBy(() -> client2.close("N-3"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        server2.verify();
    }

    @Test
    void shouldFailFastWhenInternalTokenIsBlank() {
        RestClient client = RestClient.builder().build();
        assertThatThrownBy(() -> new CommerceInternalClient(MAPPER, " ", client))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("commerce.internal.token");
    }
}
