-- 秒杀退款终态：SUCCESS:orderNo / PENDING:<attempt> / 已缺失 -> REFUNDED:orderNo
-- 退款只回补普通库存，不修改秒杀 stock key，也不恢复秒杀购买资格。
-- state/processed 都是 key 级 TTL：这里只允许延长，不能缩短，
-- 否则一次退款会把活动进行中其他用户的 state 提前删掉。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- KEYS[4] = seckill:pending:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- ARGV[4] = processedTtlSeconds
-- ARGV[5] = stateTtlSeconds
-- 返回：1 成功；0 state 属于其他订单/attempt，拒绝覆盖
local function ensure_ttl(key, ttl)
    if ttl <= 0 then
        return
    end
    local pttl = redis.call('PTTL', key)
    if pttl < 0 or pttl < ttl * 1000 then
        redis.call('EXPIRE', key, ttl)
    end
end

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
ensure_ttl(KEYS[2], tonumber(ARGV[5]))
if ARGV[2] ~= '' then
    redis.call('SADD', KEYS[3], ARGV[2])
    ensure_ttl(KEYS[3], tonumber(ARGV[4]))
end
redis.call('ZREM', KEYS[4], member)
-- 明确不执行 INCR KEYS[1]：秒杀退款不把商品放回秒杀池
return 1
