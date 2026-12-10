-- 修复 state 缺失 / 已被其它 attempt 接管后的旧 pending 残留。
-- 判定顺序：
--   1) 当前 state 仍是本 attempt 的 PENDING -> 仍是活跃预占，不结算；
--   2) processed 已包含本 attempt -> 已被终态脚本结案，只清理 pending 成员；
--   3) 否则 member 一定未结案：ZREM 成功者负责结算，按 restoreStock 决定是否回补；
--      state 已被新 attempt 接管时不要覆盖它。
-- 调用方必须持有用户+SKU 锁，避免与在途消费者交叉。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- KEYS[4] = seckill:pending:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = targetState（空字符串表示保持 state 缺失/不覆盖）
-- ARGV[4] = restoreStock ("1"/"0")
-- ARGV[5] = stateTtlSeconds
-- ARGV[6] = processedTtlSeconds
-- 返回：1 已处理；2 已处理但 stock key 缺失、未回补；0 无需处理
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

-- 本 attempt 仍是当前活跃预占，交给正常消费/恢复路径
if current == ('PENDING:' .. ARGV[2]) or current == 'PENDING' then
    return 0
end
-- 本 attempt 已由终态脚本结案（终态脚本会原子 ZREM），这里只做残留清理
if redis.call('SISMEMBER', KEYS[3], ARGV[2]) == 1 then
    redis.call('ZREM', KEYS[4], member)
    return 0
end
if redis.call('ZREM', KEYS[4], member) == 0 then
    return 0
end

local stockMissing = false
if ARGV[4] == '1' then
    -- stock key 已过期/被回收时不重建，避免产生幽灵库存
    if redis.call('EXISTS', KEYS[1]) == 0 then
        stockMissing = true
    else
        redis.call('INCR', KEYS[1])
    end
end

-- 只有 state 仍为空时才补写目标状态，避免覆盖并发新 attempt 的 PENDING。
if ARGV[3] ~= '' and not current then
    redis.call('HSET', KEYS[2], ARGV[1], ARGV[3])
    ensure_ttl(KEYS[2], tonumber(ARGV[5]))
end
redis.call('SADD', KEYS[3], ARGV[2])
ensure_ttl(KEYS[3], tonumber(ARGV[6]))

if stockMissing then
    return 2
end
return 1
