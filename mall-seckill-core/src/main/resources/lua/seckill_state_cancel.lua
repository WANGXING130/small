-- DCL 版：SUCCESS:orderNo 或 PENDING:<attempt> -> CANCELLED:orderNo，
-- 回补库存，记录 processed，并移出 pending 清单。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- KEYS[4] = seckill:pending:{aid:skuId}
-- KEYS[5] = seckill:pending-retry:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = orderNo
-- ARGV[4] = processedTtlSeconds
-- 返回：1 成功；0 状态不匹配
local member = ARGV[1] .. ':' .. ARGV[2]
local current = redis.call('HGET', KEYS[2], ARGV[1])
local success = 'SUCCESS:' .. ARGV[3]
local pending = 'PENDING:' .. ARGV[2]
if current ~= success and current ~= pending and current ~= 'PENDING' then
    return 0
end
redis.call('HSET', KEYS[2], ARGV[1], 'CANCELLED:' .. ARGV[3])
-- stock key 已过期/被回收时不重建，避免产生幽灵库存
if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('INCR', KEYS[1])
end
redis.call('SADD', KEYS[3], ARGV[2])
redis.call('EXPIRE', KEYS[3], tonumber(ARGV[4]))
redis.call('ZREM', KEYS[4], member)
redis.call('HDEL', KEYS[5], member)
return 1
