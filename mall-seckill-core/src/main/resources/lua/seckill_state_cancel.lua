-- SUCCESS:attempt:orderNo -> CANCELLED:attempt:orderNo，并回补库存
-- 是否允许该用户重抢由 deduct 脚本的 allowRetryCancelled 参数控制。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:pending:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- 返回：1 已取消并回补；0 状态不匹配
local expected = 'SUCCESS:' .. ARGV[2] .. ':' .. ARGV[3]
if redis.call('HGET', KEYS[2], ARGV[1]) ~= expected then
    return 0
end
redis.call('HSET', KEYS[2], ARGV[1], 'CANCELLED:' .. ARGV[2] .. ':' .. ARGV[3])
redis.call('INCR', KEYS[1])
redis.call('ZREM', KEYS[3], ARGV[1] .. ':' .. ARGV[2])
return 1
