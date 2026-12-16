/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.dingzihang.throttle.redis;

import io.github.dingzihang.throttle.AbstractThrottler;
import io.github.dingzihang.throttle.ThrottleAlgorithm;
import io.github.dingzihang.throttle.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * 基于 Redis 的分布式节流器：四种内置算法各对应一个 Lua 脚本，
 * 全部状态转移在 Redis 服务端原子执行，多节点共享同一份额度。
 *
 * <p>与内存版的关键差异：
 * <ul>
 *   <li>时钟取 Redis 服务器 {@code TIME}，不受应用节点时钟漂移影响；</li>
 *   <li>状态存于 Redis 哈希并带 TTL，空闲资源自动清理；</li>
 *   <li>Redis 异常时按 {@link FailurePolicy} 决定放行或拒绝；降级时延
 *       等于命令超时，务必配置短超时（见 {@link LettuceRedisScriptExecutor}
 *       的命令级超时构造器），否则故障时会长时间阻塞业务线程。</li>
 * </ul>
 *
 * <p>并发策略：状态转移的原子性由 Redis 服务端 Lua 脚本保证，
 * 因此覆写骨架的 {@link #reserve(int)} 去除本地互斥锁，
 * 同一 key 的并发请求可并行发起脚本调用，吞吐不受单次往返耗时限制。
 *
 * <p>编程式用法：
 * <pre>{@code
 * RedisThrottler throttler = RedisThrottler.builder()
 *         .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
 *         .limit(100)
 *         .period(Duration.ofSeconds(1))
 *         .key("throttle:order-service")
 *         .executor(new LettuceRedisScriptExecutor(connection))
 *         .build();
 * }</pre>
 *
 * <p>注解式用法见 {@link RedisThrottlers}：配置一次全局执行器后，
 * SPI 工厂即可被 {@code Throttle.create("redis", "token-bucket", ...)}
 * 与 starter 的 {@code throttle.provider=redis} 配置发现。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public final class RedisThrottler extends AbstractThrottler {

    /** 故障日志：Redis 不可用属于需要运维关注的异常事件，记 WARN 级。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(RedisThrottler.class);

    /** 滑动窗口子桶数，与内存版默认值保持一致。 */
    private static final int SLIDING_WINDOW_BUCKETS = 10;

    /** 失败拒绝时的重试等待提示（100 毫秒）。 */
    private static final long FAIL_CLOSED_RETRY_HINT_NANOS = 100_000_000L;

    private static final Map<ThrottleAlgorithm, String> SCRIPTS = loadScripts();

    private final RedisScriptExecutor executor;
    private final String script;
    private final String key;
    private final ThrottleAlgorithm algorithm;
    private final long limit;
    private final long periodMicros;
    private final long burstCapacity;
    private final FailurePolicy failurePolicy;

    private RedisThrottler(Builder builder) {
        // 时间基准在 Redis 服务端，本地 Ticker 仅为满足骨架契约
        super(Ticker.systemTicker(), capacityOf(builder));
        this.executor = builder.executor;
        this.script = SCRIPTS.get(builder.algorithm);
        this.key = builder.key;
        this.algorithm = builder.algorithm;
        this.limit = builder.limit;
        this.periodMicros = Math.max(1L, builder.period.toNanos() / 1000L);
        this.burstCapacity = builder.burstCapacity < 0 ? builder.limit : builder.burstCapacity;
        this.failurePolicy = builder.failurePolicy;
    }

    /**
     * 返回建造者。
     *
     * @return 新的建造者实例
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * 去除骨架默认的实例级互斥锁：原子性已由 Redis Lua 脚本保证，
     * 本地锁只会让同步网络 I/O 串行化，并在 Redis 卡顿时
     * 导致同一 key 上的业务线程持锁堆积。
     */
    @Override
    protected long reserve(int permits) {
        return tryReserve(permits);
    }

    @Override
    protected long tryReserve(int permits) {
        try {
            return executor.execute(script, key, args(permits));
        } catch (RuntimeException e) {
            // Redis 不可用：按失败策略决定放行或给出重试提示，
            // 异常原因记入日志，避免静默降级难以排查
            LOGGER.warn("Redis throttle script failed: key={}, algorithm={}, policy={} -> {}",
                    key, algorithm.getName(), failurePolicy,
                    failurePolicy == FailurePolicy.FAIL_OPEN ? "pass" : "reject", e);
            return failurePolicy == FailurePolicy.FAIL_OPEN ? 0L : FAIL_CLOSED_RETRY_HINT_NANOS;
        }
    }

    /**
     * 按算法组装脚本参数，与各 Lua 脚本的 ARGV 约定一一对应。
     */
    private String[] args(int permits) {
        switch (algorithm) {
            case TOKEN_BUCKET:
            case LEAKY_BUCKET:
                return new String[]{Long.toString(limit), Long.toString(periodMicros),
                        Long.toString(burstCapacity), Integer.toString(permits)};
            case FIXED_WINDOW:
                return new String[]{Long.toString(limit), Long.toString(periodMicros),
                        Integer.toString(permits)};
            case SLIDING_WINDOW:
                return new String[]{Long.toString(limit), Long.toString(periodMicros),
                        Integer.toString(permits), Integer.toString(SLIDING_WINDOW_BUCKETS)};
            default:
                throw new IllegalStateException("Unsupported algorithm: " + algorithm);
        }
    }

    /**
     * 单次可获取的许可上限：桶类算法为突发容量，窗口类算法为限额。
     */
    private static long capacityOf(Builder builder) {
        if (builder.algorithm == ThrottleAlgorithm.TOKEN_BUCKET
                || builder.algorithm == ThrottleAlgorithm.LEAKY_BUCKET) {
            return builder.burstCapacity < 0 ? builder.limit : builder.burstCapacity;
        }
        return builder.limit;
    }

    private static Map<ThrottleAlgorithm, String> loadScripts() {
        Map<ThrottleAlgorithm, String> scripts = new EnumMap<>(ThrottleAlgorithm.class);
        scripts.put(ThrottleAlgorithm.TOKEN_BUCKET, readScript("token_bucket.lua"));
        scripts.put(ThrottleAlgorithm.LEAKY_BUCKET, readScript("leaky_bucket.lua"));
        scripts.put(ThrottleAlgorithm.FIXED_WINDOW, readScript("fixed_window.lua"));
        scripts.put(ThrottleAlgorithm.SLIDING_WINDOW, readScript("sliding_window.lua"));
        return scripts;
    }

    private static String readScript(String fileName) {
        String path = "/io/github/dingzihang/throttle/redis/scripts/" + fileName;
        try (InputStream in = RedisThrottler.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("throttle script not found: " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("failed to read throttle script: " + path, e);
        }
    }

    /**
     * {@link RedisThrottler} 建造者。
     */
    public static final class Builder {

        private ThrottleAlgorithm algorithm;
        private long limit = -1L;
        private Duration period;
        private long burstCapacity = -1L;
        private String key;
        private RedisScriptExecutor executor;
        private FailurePolicy failurePolicy = FailurePolicy.FAIL_OPEN;

        private Builder() {
        }

        /**
         * 设置算法，必填。
         *
         * @param algorithm 四种内置算法之一
         * @return 当前建造者
         */
        public Builder algorithm(ThrottleAlgorithm algorithm) {
            this.algorithm = algorithm;
            return this;
        }

        /**
         * 设置每周期持续发放的许可数，必填且必须为正数。
         *
         * @param limit 每周期许可数
         * @return 当前建造者
         */
        public Builder limit(long limit) {
            this.limit = limit;
            return this;
        }

        /**
         * 设置周期，必填且必须为正。
         *
         * @param period 周期
         * @return 当前建造者
         */
        public Builder period(Duration period) {
            this.period = period;
            return this;
        }

        /**
         * 设置令牌桶/漏桶的突发容量，默认等于 {@code limit}；
         * 窗口类算法忽略该值。
         *
         * @param burstCapacity 突发容量，必须为正数
         * @return 当前建造者
         */
        public Builder burstCapacity(long burstCapacity) {
            this.burstCapacity = burstCapacity;
            return this;
        }

        /**
         * 设置完整的 Redis 限流键，必填。不同键的额度相互独立，
         * 相同键的额度在所有节点间共享。
         *
         * @param key Redis 键，不可为空
         * @return 当前建造者
         */
        public Builder key(String key) {
            this.key = key;
            return this;
        }

        /**
         * 设置脚本执行器，必填。
         *
         * @param executor 脚本执行器
         * @return 当前建造者
         */
        public Builder executor(RedisScriptExecutor executor) {
            this.executor = executor;
            return this;
        }

        /**
         * 设置 Redis 不可用时的失败策略，默认 {@link FailurePolicy#FAIL_OPEN}。
         *
         * @param failurePolicy 失败策略
         * @return 当前建造者
         */
        public Builder failurePolicy(FailurePolicy failurePolicy) {
            this.failurePolicy = failurePolicy;
            return this;
        }

        /**
         * 构建节流器。
         *
         * @return 新的分布式节流器
         * @throws NullPointerException 当必填项为 {@code null} 时
         * @throws IllegalArgumentException 当数值项非法时
         */
        public RedisThrottler build() {
            Objects.requireNonNull(algorithm, "algorithm");
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(executor, "executor");
            Objects.requireNonNull(failurePolicy, "failurePolicy");
            if (limit <= 0) {
                throw new IllegalArgumentException("limit must be positive: " + limit);
            }
            if (period.isZero() || period.isNegative()) {
                throw new IllegalArgumentException("period must be positive: " + period);
            }
            if (key.isEmpty()) {
                throw new IllegalArgumentException("key must not be empty");
            }
            if (burstCapacity != -1L && burstCapacity <= 0) {
                throw new IllegalArgumentException("burstCapacity must be positive: " + burstCapacity);
            }
            return new RedisThrottler(this);
        }
    }
}