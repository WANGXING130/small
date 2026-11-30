-- SUCCESS:attempt:orderNo -> CANCELLED:attempt:orderNo，回补库存，并确保 attempt 在 processed Set
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:pending:{aid:skuId}
-- KEYS[4] = seckill:processed:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- ARGV[4] = processedSetTtlSeconds
-- 返回：1 已取消并回补；0 状态不匹配
local expected = 'SUCCESS:' .. ARGV[2] .. ':' .. ARGV[3]
if redis.call('HGET', KEYS[2], ARGV[1]) ~= expected then
    return 0
end
redis.call('HSET', KEYS[2], ARGV[1], 'CANCELLED:' .. ARGV[2] .. ':' .. ARGV[3])
redis.call('INCR', KEYS[1])
redis.call('ZREM', KEYS[3], ARGV[1] .. ':' .. ARGV[2])
redis.call('SADD', KEYS[4], ARGV[2])
redis.call('EXPIRE', KEYS[4], tonumber(ARGV[4]))
return 1
