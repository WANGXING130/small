-- DCL 版：SUCCESS:orderNo -> CANCELLED:orderNo，回补库存，并记录 attempt 到 processed Set
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- ARGV[4] = processedTtlSeconds
-- 返回：1 成功；0 状态不匹配
if redis.call('HGET', KEYS[2], ARGV[1]) ~= ('SUCCESS:' .. ARGV[3]) then
    return 0
end
redis.call('HSET', KEYS[2], ARGV[1], 'CANCELLED:' .. ARGV[3])
redis.call('INCR', KEYS[1])
redis.call('SADD', KEYS[3], ARGV[2])
redis.call('EXPIRE', KEYS[3], tonumber(ARGV[4]))
return 1
