-- PENDING:attempt -> SUCCESS:attempt:orderNo
-- KEYS[1] = seckill:state:{aid:skuId}
-- KEYS[2] = seckill:pending:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- 返回：1 迁移成功；0 当前状态不匹配（已成功/已失败/新尝试）
local expected = 'PENDING:' .. ARGV[2]
if redis.call('HGET', KEYS[1], ARGV[1]) ~= expected then
    return 0
end
redis.call('HSET', KEYS[1], ARGV[1], 'SUCCESS:' .. ARGV[2] .. ':' .. ARGV[3])
redis.call('ZREM', KEYS[2], ARGV[1] .. ':' .. ARGV[2])
return 1
