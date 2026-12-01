-- DCL 版：PENDING:<attempt> -> FAILED，回补库存，记录 processed，并移出 pending 清单
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- KEYS[4] = seckill:pending:{aid:skuId}
-- KEYS[5] = seckill:pending-retry:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = processedTtlSeconds
-- 返回：1 成功；0 当前不是本次 attempt 的 Pending
local member = ARGV[1] .. ':' .. ARGV[2]
local current = redis.call('HGET', KEYS[2], ARGV[1])
if current ~= ('PENDING:' .. ARGV[2]) and current ~= 'PENDING' then
    return 0
end
redis.call('HSET', KEYS[2], ARGV[1], 'FAILED')
-- stock key 已过期/被回收时不重建，避免产生幽灵库存
if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('INCR', KEYS[1])
end
redis.call('SADD', KEYS[3], ARGV[2])
redis.call('EXPIRE', KEYS[3], tonumber(ARGV[3]))
redis.call('ZREM', KEYS[4], member)
redis.call('HDEL', KEYS[5], member)
return 1
