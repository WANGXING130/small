-- DCL 版：PENDING:<attempt> -> SUCCESS:orderNo，记录 processed，并移出 pending 清单
-- KEYS[1] = seckill:state:{aid:skuId}
-- KEYS[2] = seckill:processed:{aid:skuId}
-- KEYS[3] = seckill:pending:{aid:skuId}
-- KEYS[4] = seckill:pending-retry:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- ARGV[4] = processedTtlSeconds
-- 返回：1 成功；0 当前不是本次 attempt 的 Pending
local member = ARGV[1] .. ':' .. ARGV[2]
local current = redis.call('HGET', KEYS[1], ARGV[1])
-- 兼容滚动升级前写入的旧值 'PENDING'
if current ~= ('PENDING:' .. ARGV[2]) and current ~= 'PENDING' then
    return 0
end
redis.call('HSET', KEYS[1], ARGV[1], 'SUCCESS:' .. ARGV[3])
redis.call('SADD', KEYS[2], ARGV[2])
redis.call('EXPIRE', KEYS[2], tonumber(ARGV[4]))
redis.call('ZREM', KEYS[3], member)
redis.call('HDEL', KEYS[4], member)
return 1
