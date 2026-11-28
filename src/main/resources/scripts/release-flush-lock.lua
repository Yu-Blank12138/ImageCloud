-- 比对令牌后释放浏览量刷库分布式锁，避免误删其他实例持有的锁。
-- KEYS[1]: 锁键
-- ARGV[1]: 抢锁时生成的唯一令牌
if redis.call('GET', KEYS[1]) == ARGV[1] then
    return redis.call('DEL', KEYS[1])
end
return 0
