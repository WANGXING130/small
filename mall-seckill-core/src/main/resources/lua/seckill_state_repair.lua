-- 修复 state 已缺失的 pending 残留：
-- 只有成功从 pending 清单移除 member 的调用方，才有资格结算/回补，保证只处理一次。
-- 调用方必须持有用户+SKU 锁，避免与在途消费者交叉。
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- KEYS[3] = seckill:processed:{aid:skuId}
-- KEYS[4] = seckill:pending:{aid:skuId}
-- KEYS[5] = seckill:pending-retry:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = targetState（空字符串表示保持 state 缺失，允许用户重试）
-- ARGV[4] = restoreStock ("1"/"0")
-- ARGV[5] = ttlSeconds（state/processed 的保留时间）
-- 返回：1 已处理；2 已处理但 stock key 缺失、未回补；0 state 已恢复或 member 已被其他实例处理
local member = ARGV[1] .. ':' .. ARGV[2]
if redis.call('HGET', KEYS[2], ARGV[1]) then
    return 0
end
if redis.call('ZREM', KEYS[4], member) == 0 then
    return 0
end
redis.call('HDEL', KEYS[5], member)

if ARGV[3] ~= '' then
    redis.call('HSET', KEYS[2], ARGV[1], ARGV[3])
    redis.call('EXPIRE', KEYS[2], tonumber(ARGV[5]))
    redis.call('SADD', KEYS[3], ARGV[2])
    redis.call('EXPIRE', KEYS[3], tonumber(ARGV[5]))
end

if ARGV[4] == '1' then
    -- stock key 已过期/被删除时不重建，避免产生幽灵库存
    if redis.call('EXISTS', KEYS[1]) == 0 then
        return 2
    end
    redis.call('INCR', KEYS[1])
end
return 1
