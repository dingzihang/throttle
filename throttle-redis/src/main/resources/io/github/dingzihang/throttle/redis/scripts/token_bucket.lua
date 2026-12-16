-- 令牌桶（分布式版）：许可按固定速率累积至突发容量上限，请求扣减许可。
-- 时钟取 Redis 服务器 TIME，避免应用节点时钟漂移。
-- 时间戳以 2020-01-01 为原点存微秒偏移，保证 Lua double 运算精度；
-- 状态写入显式格式化，避免默认 tostring（%.14g）截断 15 位微秒时间戳。
-- KEYS[1]: 限流键
-- ARGV[1]: limit  ARGV[2]: period(微秒)  ARGV[3]: burstCapacity  ARGV[4]: permits
-- 返回: 0 = 成功；正数 = 建议等待纳秒数
local key = KEYS[1]
local limit = tonumber(ARGV[1])
local period = tonumber(ARGV[2])
local capacity = tonumber(ARGV[3])
local permits = tonumber(ARGV[4])
local EPOCH_OFFSET = 1577836800000000 -- 2020-01-01T00:00:00Z 的微秒值

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000000 + tonumber(time[2]) - EPOCH_OFFSET

local stored = tonumber(redis.call('HGET', key, 'p'))
local last = tonumber(redis.call('HGET', key, 't'))
if stored == nil then
    stored = capacity
    last = now
end

local elapsed = math.max(0, now - last)
stored = math.min(capacity, stored + elapsed * limit / period)

if stored >= permits then
    stored = stored - permits
    redis.call('HSET', key, 'p', string.format('%.6f', stored), 't', string.format('%.0f', now))
    -- 空闲超过"注满整桶所需时间 + 一个周期"后自动清理
    redis.call('PEXPIRE', key, math.ceil(capacity * period / limit / 1000) + math.ceil(period / 1000))
    return 0
end

redis.call('HSET', key, 'p', string.format('%.6f', stored), 't', string.format('%.0f', now))
redis.call('PEXPIRE', key, math.ceil(capacity * period / limit / 1000) + math.ceil(period / 1000))
local wait = math.ceil((permits - stored) * period / limit)
return math.max(wait, 1) * 1000