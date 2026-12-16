-- 滑动窗口计数（分布式版）：周期划分为 N 个子桶，对最近 N 个子桶计数之和限额。
-- 与内存版语义一致：纪元标签 + 惰性重置，窗口判定为 epoch - epochs[i] < N。
-- 时钟取 Redis 服务器 TIME，避免应用节点时钟漂移。
-- 时间戳以 2020-01-01 为原点存微秒偏移，保证 Lua double 运算精度；
-- 状态写入显式格式化，避免默认 tostring（%.14g）截断 15 位微秒时间戳。
-- KEYS[1]: 限流键
-- ARGV[1]: limit  ARGV[2]: period(微秒)  ARGV[3]: permits  ARGV[4]: buckets(子桶数)
-- 返回: 0 = 成功；正数 = 建议等待纳秒数
local key = KEYS[1]
local limit = tonumber(ARGV[1])
local period = tonumber(ARGV[2])
local permits = tonumber(ARGV[3])
local buckets = tonumber(ARGV[4])
local EPOCH_OFFSET = 1577836800000000 -- 2020-01-01T00:00:00Z 的微秒值
local bucketMicros = math.max(1, math.floor(period / buckets))

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000000 + tonumber(time[2]) - EPOCH_OFFSET
local epoch = math.floor(now / bucketMicros)
local index = epoch % buckets

-- 当前子桶惰性重置（纪元标签对不上即过期）
local curEpoch = tonumber(redis.call('HGET', key, 'e' .. index))
if curEpoch ~= epoch then
    redis.call('HSET', key, 'e' .. index, string.format('%.0f', epoch), 'c' .. index, 0)
end

-- 汇总最近 N 个纪元内的计数，并记录最早的有效子桶
local total = 0
local oldestEpoch = nil
for i = 0, buckets - 1 do
    local e = tonumber(redis.call('HGET', key, 'e' .. i))
    local c = tonumber(redis.call('HGET', key, 'c' .. i))
    if e ~= nil and c ~= nil and c > 0 and epoch - e < buckets then
        total = total + c
        if oldestEpoch == nil or e < oldestEpoch then
            oldestEpoch = e
        end
    end
end

if total + permits <= limit then
    local cur = tonumber(redis.call('HGET', key, 'c' .. index)) or 0
    redis.call('HSET', key, 'c' .. index, string.format('%.0f', cur + permits))
    -- 空闲超过两个周期后自动清理（旧纪元数据届时必然全部失效）
    redis.call('PEXPIRE', key, math.ceil(2 * period / 1000))
    return 0
end

redis.call('PEXPIRE', key, math.ceil(2 * period / 1000))
-- 等待最早的有效子桶滑出窗口
local wait = (oldestEpoch + buckets) * bucketMicros - now + 1
return math.max(wait, 1) * 1000