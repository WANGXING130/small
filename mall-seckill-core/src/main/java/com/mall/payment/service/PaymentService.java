package com.mall.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.CreatePaymentRequest;
import com.mall.payment.api.dto.PaymentCallbackRequest;
import com.mall.payment.api.dto.PaymentResponse;
import com.mall.payment.channel.PaymentChannel;
import com.mall.payment.channel.PaymentIntent;
import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PayableOrder;
import com.mall.payment.repository.PayOrderRepository;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.properties.SeckillProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 支付编排：建支付单、处理渠道回调、查询。
 * 金额以业务订单为准；回调必须验签且金额一致。
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private static final int STATUS_PENDING = 0;
    private static final int STATUS_PAID = 1;

    private final SeckillProperties properties;
    private final PayOrderRepository payOrderRepository;
    private final PaymentOrderGateway orderGateway;
    private final PayNoGenerator payNoGenerator;
    private final ObjectMapper objectMapper;
    private final Map<String, PaymentChannel> channels;

    public PaymentService(SeckillProperties properties,
                          PayOrderRepository payOrderRepository,
                          PaymentOrderGateway orderGateway,
                          PayNoGenerator payNoGenerator,
                          ObjectMapper objectMapper,
                          List<PaymentChannel> channels) {
        this.properties = properties;
        this.payOrderRepository = payOrderRepository;
        this.orderGateway = orderGateway;
        this.payNoGenerator = payNoGenerator;
        this.objectMapper = objectMapper;
        this.channels = channels.stream()
                .collect(Collectors.toUnmodifiableMap(PaymentChannel::name, Function.identity()));
    }

    @Transactional
    public PaymentResponse create(long userId, CreatePaymentRequest request) {
        PayableOrder order = orderGateway.find(request.orderNo())
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        if (order.userId() != userId) {
            throw new BizException(ErrorCode.ORDER_NOT_FOUND);
        }
        PaymentChannel channel = currentChannel();

        if (order.status() == OrderStatus.PAID.getCode()) {
            Optional<PayOrder> paid = payOrderRepository.findByBizOrder(order.bizType(), order.orderNo())
                    .filter(pay -> pay.userId() == userId);
            if (paid.isPresent()) {
                return toResponse(paid.get(), null);
            }
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已支付");
        }
        if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单不是待支付状态");
        }
        if (!order.expireTime().isAfter(LocalDateTime.now())) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已超时");
        }

        Optional<PayOrder> existing = payOrderRepository.findByBizOrder(order.bizType(), order.orderNo());
        if (existing.isPresent()) {
            PayOrder pay = existing.get();
            if (pay.userId() != userId || pay.amount().compareTo(order.amount()) != 0) {
                throw new BizException(ErrorCode.PAYMENT_AMOUNT_MISMATCH);
            }
            return toResponse(pay, channel.create(pay.payNo(), pay.orderNo(), pay.amount()));
        }

        String payNo = payNoGenerator.next();
        try {
            payOrderRepository.insert(payNo, order.bizType(), order.orderNo(), userId,
                    order.amount(), channel.name());
        } catch (DuplicateKeyException e) {
            PayOrder pay = payOrderRepository.findByBizOrder(order.bizType(), order.orderNo())
                    .orElseThrow(() -> new BizException(ErrorCode.SYSTEM_BUSY));
            return toResponse(pay, channel.create(pay.payNo(), pay.orderNo(), pay.amount()));
        }

        PayOrder pay = new PayOrder(0L, payNo, order.bizType(), order.orderNo(), userId,
                order.amount(), channel.name(), STATUS_PENDING, null, null, null);
        return toResponse(pay, channel.create(payNo, order.orderNo(), order.amount()));
    }

    @Transactional
    public void handleCallback(String channelName, String rawBody, String signature) {
        PaymentChannel channel = channels.get(channelName);
        if (channel == null) {
            throw new BizException(ErrorCode.PARAM_ERROR, "未知支付渠道: " + channelName);
        }
        channel.verifyCallback(rawBody, signature);

        PaymentCallbackRequest request;
        try {
            request = objectMapper.readValue(rawBody, PaymentCallbackRequest.class);
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_ERROR, "回调报文解析失败");
        }

        long windowMillis = properties.getPayment().getCallbackWindowSeconds() * 1000L;
        long now = System.currentTimeMillis();
        if (request.timestamp() == null || Math.abs(now - request.timestamp()) > windowMillis) {
            throw new BizException(ErrorCode.SIGN_INVALID, "回调时间戳超出允许范围");
        }

        PayOrder pay = payOrderRepository.findByPayNo(request.payNo())
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        if (!pay.channel().equals(channelName)) {
            throw new BizException(ErrorCode.PARAM_ERROR, "支付渠道不匹配");
        }
        if (request.amount() == null || request.amount().compareTo(pay.amount()) != 0) {
            throw new BizException(ErrorCode.PAYMENT_AMOUNT_MISMATCH);
        }

        if (!"SUCCESS".equalsIgnoreCase(request.status())) {
            payOrderRepository.close(pay.payNo(), request.failReason());
            return;
        }

        if (pay.status() == STATUS_PAID) {
            return;
        }
        int rows = payOrderRepository.markPaid(pay.payNo(), request.channelTxnNo());
        if (rows == 0) {
            PayOrder latest = payOrderRepository.findByPayNo(pay.payNo())
                    .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
            if (latest.isPaid()) {
                return;
            }
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL);
        }

        boolean orderPaid = orderGateway.markPaid(pay.bizType(), pay.orderNo());
        if (!orderPaid) {
            // 支付已成功但订单已关闭：记录并交给对账/退款流程
            log.warn("payment succeeded but order is not payable, refund required. payNo={}, orderNo={}, bizType={}",
                    pay.payNo(), pay.orderNo(), pay.bizType());
        }
    }

    public PaymentResponse query(long userId, String payNo) {
        PayOrder pay = payOrderRepository.findByPayNo(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        PaymentIntent intent = null;
        if (pay.status() == STATUS_PENDING) {
            PaymentChannel channel = channels.get(pay.channel());
            if (channel != null) {
                intent = channel.create(pay.payNo(), pay.orderNo(), pay.amount());
            }
        }
        return toResponse(pay, intent);
    }

    private PaymentChannel currentChannel() {
        String name = properties.getPayment().getChannel();
        PaymentChannel channel = channels.get(name);
        if (channel == null) {
            throw new IllegalStateException("payment channel not configured: " + name);
        }
        return channel;
    }

    private static PaymentResponse toResponse(PayOrder pay, PaymentIntent intent) {
        return new PaymentResponse(pay.payNo(), pay.orderNo(), pay.bizType(), pay.amount(),
                pay.channel(), statusName(pay.status()), pay.channelTxnNo(),
                intent == null ? null : intent.payUrl());
    }

    private static String statusName(int status) {
        return switch (status) {
            case 1 -> "PAID";
            case 2 -> "CLOSED";
            case 3 -> "FAILED";
            default -> "PENDING";
        };
    }
}
