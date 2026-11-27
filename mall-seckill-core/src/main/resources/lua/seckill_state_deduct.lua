-- 秒杀状态预扣（每用户每 SKU 限 1 件）
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}   Hash: userId -> state
-- KEYS[3] = seckill:pending:{aid:skuId} ZSet: userId:attempt
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = nowMillis
-- ARGV[4] = stateTtlSeconds
-- ARGV[5] = allowRetryCancelled ("1"/"0")
--
-- 返回：状态字符串，或 "SOLD_OUT"
local state = redis.call('HGET', KEYS[2], ARGV[1])
if state then
    local prefix = string.sub(state, 1, 8)
    if prefix == 'PENDING:' or prefix == 'SUCCESS:' then
        return state
    end

    local oldAttempt = nil
    if string.sub(state, 1, 7) == 'FAILED:' then
        -- 确定失败：允许用户重试
        oldAttempt = string.sub(state, 8)
    elseif string.sub(state, 1, 10) == 'CANCELLED:' then
        if ARGV[5] ~= '1' then
            return state
        end
        oldAttempt = string.match(state, '^CANCELLED:([^:]+):')
    else
        -- 未知状态不继续扣减
        return state
    end

    if oldAttempt then
        redis.call('ZREM', KEYS[3], ARGV[1] .. ':' .. oldAttempt)
    end
end

local stock = tonumber(redis.call('GET', KEYS[1]))
if not stock or stock < 1 then
    return 'SOLD_OUT'
end

redis.call('DECR', KEYS[1])
redis.call('HSET', KEYS[2], ARGV[1], 'PENDING:' .. ARGV[2])
redis.call('EXPIRE', KEYS[2], tonumber(ARGV[4]))
redis.call('ZADD', KEYS[3], tonumber(ARGV[3]), ARGV[1] .. ':' .. ARGV[2])

return 'PENDING:' .. ARGV[2]
