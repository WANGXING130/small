-- PENDING:attempt -> FAILED:attempt，并回补库存
-- 仅用于“确定不会建单”的失败（消费者永久失败/人工确认），不得用于 ACK 超时。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:pending:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- 返回：1 已回补；0 状态不匹配
local expected = 'PENDING:' .. ARGV[2]
if redis.call('HGET', KEYS[2], ARGV[1]) ~= expected then
    return 0
end
redis.call('HSET', KEYS[2], ARGV[1], 'FAILED:' .. ARGV[2])
redis.call('INCR', KEYS[1])
redis.call('ZREM', KEYS[3], ARGV[1] .. ':' .. ARGV[2])
return 1
