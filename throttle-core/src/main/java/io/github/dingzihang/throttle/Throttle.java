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
package io.github.dingzihang.throttle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;
import java.util.ServiceLoader;

/**
 * 类库入口：创建 {@link Throttler} 实例的静态工厂，
 * 风格借鉴 Guava {@code RateLimiter}。
 *
 * <p>快速开始：
 * <pre>{@code
 * // 每秒 100 个请求，令牌桶
 * Throttler throttler = Throttle.tokenBucket(100, Duration.ofSeconds(1));
 *
 * if (throttler.tryAcquire()) {
 *     handleRequest();
 * } else {
 *     rejectRequest();
 * }
 * }</pre>
 *
 * <p>内置算法之外，可通过 {@link ThrottlerFactory} SPI 注册自定义实现，
 * 再用 {@link #create(String, String, ThrottleConfig, String)} 按
 * （提供者，算法）二元组创建；按名称创建的重载等价于 memory 提供者。
 *
 * <p>所有返回的节流器均线程安全，类库仅依赖 SLF4J 日志门面。本类不可实例化。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public final class Throttle {

    /** 创建路径日志：记录内置/SPI 的装配结果，便于排查实现发现问题。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(Throttle.class);

    private Throttle() {
    }

    /**
     * 根据配置创建内置算法的节流器。
     *
     * @param config 配置，不可为 {@code null}
     * @return 新的线程安全节流器，永不为 {@code null}
     * @throws NullPointerException 当 {@code config} 为 {@code null} 时
     */
    public static Throttler create(ThrottleConfig config) {
        Objects.requireNonNull(config, "config");
        return createBuiltin(config.getAlgorithm(), config);
    }

    /**
     * 按算法名称创建节流器（memory 提供者）：先匹配内置算法名称
     * （见 {@link ThrottleAlgorithm#getName()}），再通过
     * {@link ServiceLoader} 查找 {@link ThrottlerFactory} SPI 注册的
     * 自定义实现。内置名称优先于 SPI 中的同名注册。
     *
     * <p>本路径下以 {@code algorithm} 参数为准，
     * {@code config} 中的算法字段不参与决策。
     *
     * @param algorithm 算法名称，如 {@code "token-bucket"} 或自定义名称
     * @param config 配置，不可为 {@code null}
     * @return 新的节流器，永不为 {@code null}
     * @throws NullPointerException 当任一参数为 {@code null} 时
     * @throws IllegalArgumentException 当名称既不是内置算法，
     *         也没有对应的 SPI 注册时
     */
    public static Throttler create(String algorithm, ThrottleConfig config) {
        return create(algorithm, config, null);
    }

    /**
     * 按算法名称创建节流器并携带限流键（memory 提供者）。
     *
     * <p>内置算法的状态随实例隔离，会忽略限流键；共享存储型
     * 实现请改用 {@link #create(String, String, ThrottleConfig, String)}
     * 显式指定提供者维度。
     *
     * @param algorithm 算法名称，如 {@code "token-bucket"} 或自定义名称
     * @param config 配置，不可为 {@code null}
     * @param key 限流键，可为 {@code null}（表示不区分资源）
     * @return 新的节流器，永不为 {@code null}
     * @throws NullPointerException 当 {@code algorithm} 或 {@code config} 为 {@code null} 时
     * @throws IllegalArgumentException 当名称既不是内置算法，
     *         也没有对应的 SPI 注册时
     */
    public static Throttler create(String algorithm, ThrottleConfig config, String key) {
        return create(ThrottlerFactory.PROVIDER_MEMORY, algorithm, config, key);
    }

    /**
     * 按（提供者，算法）二元组创建节流器，不携带限流键。
     *
     * @param provider 提供商标识，如 {@code "memory"}、{@code "redis"}
     * @param algorithm 算法名称（纯算法名，不带提供者前缀）
     * @param config 配置，不可为 {@code null}
     * @return 新的节流器，永不为 {@code null}
     * @throws NullPointerException 当 {@code provider}、{@code algorithm}
     *         或 {@code config} 为 {@code null} 时
     * @throws IllegalArgumentException 当组合无对应实现时
     */
    public static Throttler create(String provider, String algorithm, ThrottleConfig config) {
        return create(provider, algorithm, config, null);
    }

    /**
     * 按（提供者，算法）二元组创建节流器并携带限流键。
     *
     * <p>提供者与算法是两个正交维度：提供者管"限流在哪执行"，
     * 算法管"怎么计数"。memory 提供者下内置算法优先于 SPI 同名注册；
     * 其他提供者（如 {@code "redis"}）完全由 SPI 工厂提供，
     * 按 {@link ThrottlerFactory#provider()} 与
     * {@link ThrottlerFactory#supports(String)} 匹配。
     *
     * @param provider 提供商标识，如 {@code "memory"}、{@code "redis"}
     * @param algorithm 算法名称（纯算法名，不带提供者前缀）
     * @param config 配置，不可为 {@code null}
     * @param key 限流键，可为 {@code null}（表示不区分资源）
     * @return 新的节流器，永不为 {@code null}
     * @throws NullPointerException 当 {@code provider}、{@code algorithm}
     *         或 {@code config} 为 {@code null} 时
     * @throws IllegalArgumentException 当组合无对应实现时
     */
    public static Throttler create(String provider, String algorithm, ThrottleConfig config, String key) {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(algorithm, "algorithm");
        Objects.requireNonNull(config, "config");
        if (ThrottlerFactory.PROVIDER_MEMORY.equals(provider)) {
            for (ThrottleAlgorithm builtin : ThrottleAlgorithm.values()) {
                if (builtin.getName().equals(algorithm)) {
                    LOGGER.debug("Creating built-in throttler: provider={}, algorithm={}", provider, algorithm);
                    return createBuiltin(builtin, config);
                }
            }
        }
        for (ThrottlerFactory factory : ServiceLoader.load(ThrottlerFactory.class)) {
            if (provider.equals(factory.provider()) && factory.supports(algorithm)) {
                LOGGER.debug("Creating throttler via SPI factory {}: provider={}, algorithm={}, key={}",
                        factory.getClass().getName(), provider, algorithm, key);
                return factory.create(algorithm, config, key);
            }
        }
        throw new IllegalArgumentException("Unknown algorithm '" + algorithm + "' for provider '" + provider
                + "', register a custom one via the ThrottlerFactory SPI");
    }

    /**
     * 创建令牌桶节流器，突发容量等于 {@code limit}，初始满桶。
     *
     * @param limit 每周期持续发放的许可数，必须为正数
     * @param period 补充周期，必须为正
     * @return 新的线程安全节流器，永不为 {@code null}
     */
    public static Throttler tokenBucket(long limit, Duration period) {
        return create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
                .limit(limit)
                .period(period)
                .build());
    }

    /**
     * 创建令牌桶节流器，显式指定突发容量，初始满桶。
     *
     * @param limit 每周期持续发放的许可数，必须为正数
     * @param period 补充周期，必须为正
     * @param burstCapacity 桶内可存储的最大许可数，必须为正数
     * @return 新的线程安全节流器，永不为 {@code null}
     */
    public static Throttler tokenBucket(long limit, Duration period, long burstCapacity) {
        return create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
                .limit(limit)
                .period(period)
                .burstCapacity(burstCapacity)
                .build());
    }

    /**
     * 创建漏桶（计量风格）节流器，容量等于 {@code limit}，初始空桶。
     *
     * @param limit 每周期的漏水速率（许可数），必须为正数
     * @param period 漏水周期，必须为正
     * @return 新的线程安全节流器，永不为 {@code null}
     */
    public static Throttler leakyBucket(long limit, Duration period) {
        return create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.LEAKY_BUCKET)
                .limit(limit)
                .period(period)
                .build());
    }

    /**
     * 创建固定窗口节流器。注意窗口边界处可能通过 {@code 2 * limit}
     * 个许可。
     *
     * @param limit 每个窗口的最大许可数，必须为正数
     * @param period 窗口长度，必须为正
     * @return 新的线程安全节流器，永不为 {@code null}
     */
    public static Throttler fixedWindow(long limit, Duration period) {
        return create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.FIXED_WINDOW)
                .limit(limit)
                .period(period)
                .build());
    }

    /**
     * 创建滑动窗口计数节流器，每周期默认划分 10 个子桶。
     *
     * @param limit 滑动周期内的最大许可数，必须为正数
     * @param period 滑动周期，必须为正
     * @return 新的线程安全节流器，永不为 {@code null}
     */
    public static Throttler slidingWindow(long limit, Duration period) {
        return create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.SLIDING_WINDOW)
                .limit(limit)
                .period(period)
                .build());
    }

    /**
     * 内置算法的统一创建入口，按算法枚举分发到具体实现。
     */
    private static Throttler createBuiltin(ThrottleAlgorithm algorithm, ThrottleConfig config) {
        switch (algorithm) {
            case TOKEN_BUCKET:
                return new TokenBucketThrottler(config.getLimit(), config.getPeriod(),
                        config.getBurstCapacity(), config.getTicker());
            case LEAKY_BUCKET:
                return new LeakyBucketThrottler(config.getLimit(), config.getPeriod(),
                        config.getBurstCapacity(), config.getTicker());
            case FIXED_WINDOW:
                return new FixedWindowThrottler(config.getLimit(), config.getPeriod(), config.getTicker());
            case SLIDING_WINDOW:
                return new SlidingWindowThrottler(config.getLimit(), config.getPeriod(), config.getTicker());
            default:
                throw new IllegalStateException("Unsupported algorithm: " + algorithm);
        }
    }
}