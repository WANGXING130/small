-- DCL 版：PENDING -> SUCCESS:orderNo，并记录 attempt 到 processed Set
-- KEYS[1] = seckill:state:{aid:skuId}
-- KEYS[2] = seckill:processed:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- ARGV[4] = processedTtlSeconds
-- 返回：1 成功；0 当前不是 Pending
if redis.call('HGET', KEYS[1], ARGV[1]) ~= 'PENDING' then
    return 0
end
redis.call('HSET', KEYS[1], ARGV[1], 'SUCCESS:' .. ARGV[3])
redis.call('SADD', KEYS[2], ARGV[2])
redis.call('EXPIRE', KEYS[2], tonumber(ARGV[4]))
return 1
