-- clientRequestId 按用户隔离：避免跨用户复用同一幂等键拿到他人订单
ALTER TABLE `oms_order`
    DROP INDEX `uk_client_request`,
    ADD UNIQUE KEY `uk_user_client_request` (`user_id`, `client_request_id`);
