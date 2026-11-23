-- 原子登记刷新会话并按登录时间淘汰最旧设备，返回被淘汰的 jti 列表。
-- KEYS[1]: 用户会话有序集合键
-- ARGV: jti、登录毫秒时间戳、会话上限、集合过期秒数
local key = KEYS[1]
local member = ARGV[1]
local score = tonumber(ARGV[2])
local limit = tonumber(ARGV[3])
local ttlSeconds = tonumber(ARGV[4])
redis.call('ZADD', key, score, member)
local size = redis.call('ZCARD', key)
local evicted = {}
if size > limit then
    evicted = redis.call('ZRANGE', key, 0, size - limit - 1)
    for _, item in ipairs(evicted) do
        redis.call('ZREM', key, item)
    end
end
redis.call('EXPIRE', key, ttlSeconds)
return evicted
