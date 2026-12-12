-- 本 attempt 的预占被“另一个 attempt 的活跃订单”取代时使用：
-- 释放本 attempt 的库存预占，并把 state 写成旧订单的终态（通常 SUCCESS:orderNo）。
-- 只会处理当前 state 恰好是本 attempt PENDING 的情况；state 已变化时返回 0。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- KEYS[4] = seckill:pending:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = targetState（必须有值）
-- ARGV[4] = processedTtlSeconds
-- ARGV[5] = stateTtlSeconds
-- 返回：1 已释放并写入终态；0 state 已不是本 attempt 的 Pending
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
if current ~= ('PENDING:' .. ARGV[2]) and current ~= 'PENDING' then
    return 0
end

-- 本 attempt 的预占是多余的：有活跃订单的是另一个 attempt
if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('INCR', KEYS[1])
end
redis.call('HSET', KEYS[2], ARGV[1], ARGV[3])
ensure_ttl(KEYS[2], tonumber(ARGV[5]))
if ARGV[2] ~= '' then
    redis.call('SADD', KEYS[3], ARGV[2])
    ensure_ttl(KEYS[3], tonumber(ARGV[4]))
end
redis.call('ZREM', KEYS[4], member)
return 1
