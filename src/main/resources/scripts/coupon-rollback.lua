-- 事务提交后才写终态。仅首次移除预占的确定失败请求可以回补，消息超时不能回补。
local config, stock, users, requests, pending = unpack(KEYS)
local settled = 0
for _, value in ipairs(ARGV) do
    local claim = cjson.decode(value)
    local field = claim.userId .. ':' .. claim.requestId
    local old = redis.call('HGET', requests, field)
    local reservation = old and cjson.decode(old) or claim
    local member = field .. ':' .. reservation.id .. ':' .. reservation.requestedAt
    if redis.call('ZREM', pending, member) == 1 then
        if claim.status == 'FAILED' then
            if tonumber(redis.call('GET', stock) or '-1') >= 0 then redis.call('INCR', stock) end
            if tonumber(redis.call('HGET', users, claim.userId) or '0') > 0 then
                redis.call('HINCRBY', users, claim.userId, -1)
            end
        end
        redis.call('HSET', requests, field, value)
        settled = settled + 1
    elseif not old or reservation.status == 'PENDING' or reservation.status == 'CONFIRMING' then
        -- 缓存丢失后仍有消息落库时，暂停新预占并让下一次预热从数据库恢复完整库存。
        redis.call('HDEL', users, '_ready')
        redis.call('DEL', config)
    end
end
return settled
