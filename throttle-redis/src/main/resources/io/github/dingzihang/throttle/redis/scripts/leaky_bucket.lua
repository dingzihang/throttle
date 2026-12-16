-- 漏桶（计量风格，分布式版）：请求注水，桶按固定速率漏水，即将溢出时拒绝。
-- 时钟取 Redis 服务器 TIME，避免应用节点时钟漂移。
-- 时间戳以 2020-01-01 为原点存微秒偏移，保证 Lua double 运算精度；
-- 状态写入显式格式化，避免默认 tostring（%.14g）截断 15 位微秒时间戳。
-- KEYS[1]: 限流键
-- ARGV[1]: limit  ARGV[2]: period(微秒)  ARGV[3]: capacity  ARGV[4]: permits
-- 返回: 0 = 成功；正数 = 建议等待纳秒数
local key = KEYS[1]
local limit = tonumber(ARGV[1])
local period = tonumber(ARGV[2])
local capacity = tonumber(ARGV[3])
local permits = tonumber(ARGV[4])
local EPOCH_OFFSET = 1577836800000000 -- 2020-01-01T00:00:00Z 的微秒值

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000000 + tonumber(time[2]) - EPOCH_OFFSET

local water = tonumber(redis.call('HGET', key, 'w'))
local last = tonumber(redis.call('HGET', key, 't'))
if water == nil then
    water = 0
    last = now
end

local elapsed = math.max(0, now - last)
water = math.max(0, water - elapsed * limit / period)

if water + permits <= capacity then
    water = water + permits
    redis.call('HSET', key, 'w', string.format('%.6f', water), 't', string.format('%.0f', now))
    -- 空闲超过"漏完整桶所需时间 + 一个周期"后自动清理
    redis.call('PEXPIRE', key, math.ceil(capacity * period / limit / 1000) + math.ceil(period / 1000))
    return 0
end

redis.call('HSET', key, 'w', string.format('%.6f', water), 't', string.format('%.0f', now))
redis.call('PEXPIRE', key, math.ceil(capacity * period / limit / 1000) + math.ceil(period / 1000))
local wait = math.ceil((water + permits - capacity) * period / limit)
return math.max(wait, 1) * 1000