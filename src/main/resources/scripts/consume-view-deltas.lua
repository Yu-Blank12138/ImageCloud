-- 原子扣减图片浏览量增量集合中已刷入数据库的部分，防止 ZRANGE 读取到 ZREM 删除间隙内新到达的增量被误删。
-- KEYS[1]: 浏览量增量 ZSET 键
-- ARGV: 成员与已刷增量的交替列表，格式为 [member1, flushed1, member2, flushed2, ...]
local key = KEYS[1]
for i = 1, #ARGV, 2 do
    local member = ARGV[i]
    local flushed = tonumber(ARGV[i + 1])
    local current = tonumber(redis.call('ZSCORE', key, member) or 'nil')
    if current ~= nil then
        if current - flushed <= 0 then
            redis.call('ZREM', key, member)
        else
            redis.call('ZADD', key, current - flushed, member)
        end
    end
end
return 1
