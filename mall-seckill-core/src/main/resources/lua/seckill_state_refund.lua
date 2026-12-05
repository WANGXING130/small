-- 秒杀退款终态：SUCCESS:orderNo / PENDING:<attempt> / 已缺失 -> REFUNDED:orderNo
-- 退款只回补普通库存，不修改秒杀 stock key，也不恢复秒杀购买资格。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- KEYS[4] = seckill:pending:{aid:skuId}
-- KEYS[5] = seckill:pending-retry:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- ARGV[4] = processedTtlSeconds
-- 返回：1 成功；0 state 属于其他订单/attempt，拒绝覆盖
local member = ARGV[1] .. ':' .. ARGV[2]
local current = redis.call('HGET', KEYS[2], ARGV[1])
local success = 'SUCCESS:' .. ARGV[3]
local pending = 'PENDING:' .. ARGV[2]
local refunded = 'REFUNDED:' .. ARGV[3]

if current == refunded then
    return 1
end
if current and current ~= success and current ~= pending and current ~= 'PENDING' then
    return 0
end

redis.call('HSET', KEYS[2], ARGV[1], refunded)
redis.call('EXPIRE', KEYS[2], tonumber(ARGV[4]))
redis.call('SADD', KEYS[3], ARGV[2])
redis.call('EXPIRE', KEYS[3], tonumber(ARGV[4]))
redis.call('ZREM', KEYS[4], member)
redis.call('HDEL', KEYS[5], member)
-- 明确不执行 INCR KEYS[1]：秒杀退款不把商品放回秒杀池
return 1
