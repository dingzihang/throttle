-- 固定窗口（分布式版）：每个时间窗口一个计数器，窗口结束后重置。
-- 时钟取 Redis 服务器 TIME，避免应用节点时钟漂移。
-- 时间戳以 2020-01-01 为原点存微秒偏移，保证 Lua double 运算精度；
-- 状态写入显式格式化，避免默认 tostring（%.14g）截断 15 位微秒时间戳。
-- KEYS[1]: 限流键
-- ARGV[1]: limit  ARGV[2]: period(微秒)  ARGV[3]: permits
-- 返回: 0 = 成功；正数 = 建议等待纳秒数
local key = KEYS[1]
local limit = tonumber(ARGV[1])
local period = tonumber(ARGV[2])
local permits = tonumber(ARGV[3])
local EPOCH_OFFSET = 1577836800000000 -- 2020-01-01T00:00:00Z 的微秒值

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000000 + tonumber(time[2]) - EPOCH_OFFSET

local windowStart = tonumber(redis.call('HGET', key, 's'))
local count = tonumber(redis.call('HGET', key, 'c'))
if windowStart == nil or now - windowStart >= period then
    windowStart = now
    count = 0
end

if count + permits <= limit then
    count = count + permits
    redis.call('HSET', key, 's', string.format('%.0f', windowStart), 'c', string.format('%.0f', count))
    -- 窗口结束后自动清理
    redis.call('PEXPIRE', key, math.ceil((windowStart + period - now) / 1000) + 1)
    return 0
end

redis.call('HSET', key, 's', string.format('%.0f', windowStart), 'c', string.format('%.0f', count))
redis.call('PEXPIRE', key, math.ceil((windowStart + period - now) / 1000) + 1)
local wait = windowStart + period - now
return math.max(wait, 1) * 1000