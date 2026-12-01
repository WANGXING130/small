-- DCL 版预占：state 只存状态，attempt 仅用于返回值判断是否由本次请求完成 Pending 迁移
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:state:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = attempt
-- ARGV[3] = stateTtlSeconds
-- ARGV[4] = allowRetryCancelled ("1"/"0")
--
-- 返回：
--   SOLD_OUT
--   PENDING               已存在 Pending，本次未扣减
--   PENDING:<attempt>     本次新建 Pending，应发送 MQ
--   SUCCESS:<orderNo>
--   FAILED / CANCELLED:<orderNo>
local state = redis.call('HGET', KEYS[2], ARGV[1])
if state then
    if state == 'PENDING' or string.sub(state, 1, 8) == 'SUCCESS:' then
        return state
    end
    if state == 'FAILED' then
        -- 允许用户重试
    elseif string.sub(state, 1, 10) == 'CANCELLED:' then
        if ARGV[4] ~= '1' then
            return state
        end
    else
        return state
    end
end

local stock = tonumber(redis.call('GET', KEYS[1]))
if not stock or stock < 1 then
    return 'SOLD_OUT'
end

redis.call('DECR', KEYS[1])
redis.call('HSET', KEYS[2], ARGV[1], 'PENDING')
redis.call('EXPIRE', KEYS[2], tonumber(ARGV[3]))
return 'PENDING:' .. ARGV[2]
