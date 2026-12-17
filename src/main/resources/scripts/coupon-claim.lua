-- 同一模板使用相同的 Redis 哈希标签。雪花 ID 全程以字符串传递，避免 Lua 数值精度损失。
local config, stock, users, requests, pending = unpack(KEYS)
local action = ARGV[1]

-- 不能将回写了个别结果的残缺哈希当作已完整预热的数据。
local function ready()
    return redis.call('EXISTS', stock) == 1 and redis.call('HEXISTS', users, '_ready') == 1
            and redis.call('HEXISTS', requests, '_ready') == 1
end

-- 详情重建、管理员编辑和全量预热共用模板级互斥令牌，检查缓存和获取令牌一次完成。
if action == 'warm' or action == 'pause' or action == 'reload' then
    if redis.call('HEXISTS', config, 'loading') == 1 then return 'BUSY' end
    if action ~= 'pause' and ready() then
        if redis.call('HEXISTS', config, 'detail') == 1 then
            -- 旧版创建的永久配置只补设一次过期时间，不因巡检续期。
            if redis.call('TTL', config) == -1 then redis.call('EXPIRE', config, ARGV[3]) end
            return 'READY'
        end
        -- 只有详情过期时允许带着在途请求重载，严禁重置库存和领取记录。
        redis.call('HSET', config, 'loading', ARGV[2])
        redis.call('EXPIRE', config, 10)
        return 'CONFIG'
    end
    if action == 'reload' then return 'BUSY' end
    if redis.call('ZCARD', pending) > 0 then return 'BUSY' end
    -- 全量切换中断后仍须重建库存，不能把它误判为普通的详情过期。
    redis.call('HDEL', users, '_ready')
    redis.call('HSET', config, 'loading', ARGV[2])
    redis.call('HDEL', config, 'detail')
    redis.call('EXPIRE', config, 60)
    return 'LOAD'
end

if action == 'install' or action == 'remove' or action == 'saveDetail' or action == 'unlock' then
    if redis.call('HGET', config, 'loading') ~= ARGV[2] then return 'BUSY' end
    if action == 'unlock' then
        redis.call('HDEL', config, 'loading')
        return 'OK'
    end
    if action == 'remove' then
        redis.call('UNLINK', config, stock, users, requests)
        return 'OK'
    end
    if action == 'install' then
        -- 预热在脚本外分批写临时哈希，避免长脚本阻塞正常抢券。
        if redis.call('EXISTS', KEYS[6], KEYS[7]) ~= 2 then return 'BUSY' end
        redis.call('RENAME', KEYS[6], users)
        redis.call('RENAME', KEYS[7], requests)
        redis.call('PERSIST', users)
        redis.call('PERSIST', requests)
        redis.call('SET', stock, ARGV[5])
    end
    redis.call('HSET', config, 'detail', ARGV[3])
    redis.call('HDEL', config, 'loading')
    redis.call('EXPIRE', config, ARGV[4])
    return 'OK'
end

if action == 'due' then
    -- 原子延后本批检查时间，防止多实例同时补投。
    local now = tonumber(redis.call('TIME')[1])
    local members = redis.call('ZRANGEBYSCORE', pending, '-inf', now, 'LIMIT', 0, 50)
    local batch = {}
    for _, member in ipairs(members) do
        -- 即使请求哈希丢失，仍可从待处理成员独立恢复原消息，不能生成新的领取 ID。
        local uid, rid, id, at = string.match(member, '^([^:]+):([^:]+):([^:]+):(.+)$')
        local original = cjson.encode({userId = uid, requestId = rid, id = id,
                requestedAt = at, couponId = ARGV[2], status = 'CONFIRMING'})
        redis.call('HSETNX', requests, uid .. ':' .. rid, original)
        table.insert(batch, original)
        redis.call('ZADD', pending, now + 30, member)
    end
    return '[' .. table.concat(batch, ',') .. ']'
end

local user, field = ARGV[2], ARGV[3]
if field then
    -- 先查幂等结果，售罄、活动结束及确认乱序都不能改变已受理请求的状态。
    local existing = redis.call('HGET', requests, field)
    if existing then
        if action == 'confirm' then
            local claim = cjson.decode(existing)
            if claim.status == 'CONFIRMING' and claim.id == ARGV[4] then
                claim.status = 'PENDING'
                existing = cjson.encode(claim)
                redis.call('HSET', requests, field, existing)
            end
        end
        return existing
    end
    if action == 'confirm' then return 'BUSY' end
    if action == 'result' and redis.call('HEXISTS', requests, '_ready') == 1 then return 'MISSING' end
end

-- 重建后的内部重试不能重复计入用户限流，也不能影响原请求的幂等查询。
local raw
if action == 'claim' or action == 'detail' then
    raw = redis.call('HGET', config, 'detail')
    if not raw and ready() then
        if redis.call('HEXISTS', config, 'loading') == 1 then return 'WAIT' end
        return 'EXPIRED'
    end
end
if field then
    -- 只限制新的抢券请求和缓存缺失时的数据库回查，不惩罚同一请求的重试。
    local rate = redis.call('INCR', KEYS[6])
    if rate == 1 then redis.call('EXPIRE', KEYS[6], 1) end
    if rate > 3 then return 'RATE' end
    if action == 'result' then return 'LOOKUP' end
end

if not raw then
    if redis.call('EXISTS', config) == 1 then return 'BUSY' end
    return 'MISSING'
end
if not ready() then return 'BUSY' end
local detail = cjson.decode(raw)
local remaining = tonumber(redis.call('GET', stock))
local count = tonumber(redis.call('HGET', users, user) or '0')
if action == 'detail' then
    detail.remainingCount = remaining
    detail.claimedCount = count
    return cjson.encode(detail)
end

-- 使用服务端本地时间的固定秒精度字符串；领取时间与用户券使用日期分别计算。
local claim = cjson.decode(ARGV[4])
local at = claim.requestedAt
if detail.status ~= 'ACTIVE' then return 'ENDED' end
if type(detail.claimStartTime) == 'string' and at < detail.claimStartTime then return 'EARLY' end
if type(detail.claimEndTime) == 'string' and at > detail.claimEndTime then return 'ENDED' end
if detail.perUserLimit ~= -1 and count >= detail.perUserLimit then return 'LIMIT' end
if remaining == 0 then return 'EMPTY' end
if redis.call('ZCARD', pending) >= 10000 then return 'BUSY' end

local deadline = tonumber(redis.call('TIME')[1]) + 30
if remaining ~= -1 then redis.call('DECR', stock) end
redis.call('HINCRBY', users, user, 1)
redis.call('HSET', requests, field, ARGV[4])
redis.call('ZADD', pending, deadline, field .. ':' .. claim.id .. ':' .. at)
return 'NEW'
