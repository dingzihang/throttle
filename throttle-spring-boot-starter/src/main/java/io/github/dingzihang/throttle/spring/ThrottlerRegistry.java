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
package io.github.dingzihang.throttle.spring;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.RemovalCause;
import com.github.benmanes.caffeine.cache.Ticker;
import io.github.dingzihang.throttle.Throttle;
import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

/**
 * 节流器实例注册表：按「提供者 + 算法 + 配置 + key」缓存并复用节流器。
 *
 * <p>节流器是有状态的（令牌数、窗口计数等），必须跨调用复用，
 * 因此不能每次调用都创建新实例。缓存键包含完整配置，
 * 注解参数不同的方法即使 key 相同也互不干扰。
 *
 * <p>淘汰策略（基于 Caffeine，防止动态 key 场景条目无限增长）：
 * <ul>
 *   <li><b>按条目空闲过期</b>：每个条目按其限流配置推导安全静默期
 *       （见 {@link #idleTimeoutNanos(ThrottleConfig)}），静默期内无任何访问
 *       才淘汰；此时额度状态已自然恢复满额，重建实例语义无损。
 *       每次访问都会续期，活跃 key 不会被过期淘汰；</li>
 *   <li><b>容量上限兜底</b>：默认 {@value #MAXIMUM_SIZE} 条目，可通过
 *       {@code throttle.registry-maximum-size} 调整；极端高基数下按
 *       Caffeine 的 W-TinyLFU 策略淘汰低频条目，保证内存有界。
 *       被兜底淘汰的活跃 key 重建后额度重置，
 *       属于有界内存与绝对精确之间的约定取舍。</li>
 * </ul>
 *
 * <p>本类线程安全。
 *
 * @author dingzihang
 * @since 0.1.0
 */
final class ThrottlerRegistry {

    /** 创建明细日志（DEBUG 级）：记录节流器来源（Bean 工厂/核心库），便于排查装配问题。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(ThrottlerRegistry.class);

    /**
     * 默认缓存容量上限：正常场景条目数 = 注解方法数 × key 基数，
     * 十万级足以覆盖绝大多数按用户/租户限流的应用；
     * 超出后按访问频率淘汰最冷条目，保证内存有界。
     * 可通过 {@code throttle.registry-maximum-size} 配置项调整。
     */
    static final long MAXIMUM_SIZE = 100_000L;

    /** 容器内声明的工厂 Bean，优先于 SPI 查找；可为空列表。 */
    private final List<ThrottlerFactory> beanFactories;

    private final Cache<String, CachedThrottler> throttlers;

    /**
     * 构造注册表，使用默认容量上限与系统时钟。
     *
     * @param beanFactories 容器内的工厂 Bean 列表（按注入顺序），不可为 {@code null}；内部防御拷贝
     */
    ThrottlerRegistry(List<ThrottlerFactory> beanFactories) {
        this(beanFactories, MAXIMUM_SIZE);
    }

    /**
     * 构造注册表并指定容量上限，使用系统时钟。
     *
     * @param beanFactories 容器内的工厂 Bean 列表（按注入顺序），不可为 {@code null}；内部防御拷贝
     * @param maximumSize 缓存容量上限，必须为正数
     */
    ThrottlerRegistry(List<ThrottlerFactory> beanFactories, long maximumSize) {
        this(beanFactories, maximumSize, Ticker.systemTicker());
    }

    /**
     * 构造注册表并指定容量上限与时间源，时间源注入仅供测试模拟空闲过期。
     *
     * @param beanFactories 容器内的工厂 Bean 列表（按注入顺序），不可为 {@code null}；内部防御拷贝
     * @param maximumSize 缓存容量上限，必须为正数
     * @param ticker Caffeine 时间源，不可为 {@code null}
     * @throws IllegalArgumentException 当 {@code maximumSize} 非正数时
     */
    ThrottlerRegistry(List<ThrottlerFactory> beanFactories, long maximumSize, Ticker ticker) {
        if (maximumSize <= 0) {
            throw new IllegalArgumentException("maximumSize must be positive: " + maximumSize);
        }
        this.beanFactories = List.copyOf(beanFactories);
        this.throttlers = Caffeine.newBuilder()
                .maximumSize(maximumSize)
                .expireAfter(new IdleExpiry())
                .ticker(Objects.requireNonNull(ticker, "ticker"))
                .removalListener((String key, CachedThrottler value, RemovalCause cause) -> {
                    if (LOGGER.isDebugEnabled()) {
                        LOGGER.debug("Throttler evicted: key={}, cause={}", key, cause);
                    }
                })
                .build();
    }

    /**
     * 获取或创建节流器。同一缓存键原子复用同一实例；
     * 条目空闲过期或被容量兜底淘汰后，下次访问自动重建。
     *
     * @param provider 提供商标识（如 memory、redis）
     * @param algorithm 算法名称（纯算法名）
     * @param config 节流配置
     * @param key 限流 key
     * @return 复用的线程安全节流器
     */
    Throttler getOrCreate(String provider, String algorithm, ThrottleConfig config, String key) {
        String cacheKey = provider + '|' + algorithm + '|' + config.getLimit() + '|' + config.getPeriod()
                + '|' + config.getBurstCapacity() + '|' + key;
        return throttlers.get(cacheKey,
                k -> new CachedThrottler(create(provider, algorithm, config, key), idleTimeoutNanos(config)))
                .throttler();
    }

    /**
     * 推导条目的安全静默期（纳秒）：静默超过该时长后，额度状态已自然
     * 恢复满额，淘汰重建不会让用户获得额外额度。
     *
     * <p>桶类算法从空桶补满需 {@code burstCapacity * period / limit}；
     * 窗口类算法静默一个 {@code period} 后计数完全失效。
     * 取两者较大值再乘 2 作为边界余量；乘法溢出时饱和为
     * {@link Long#MAX_VALUE}（等效永不过期，仅受容量兜底约束）。
     *
     * @param config 节流配置
     * @return 空闲过期时长（纳秒），恒为正数
     */
    static long idleTimeoutNanos(ThrottleConfig config) {
        long periodNanos = config.getPeriod().toNanos();
        long refillNanos;
        try {
            refillNanos = Math.multiplyExact(periodNanos, config.getBurstCapacity()) / config.getLimit();
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
        long base = Math.max(periodNanos, refillNanos);
        return base > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : base * 2;
    }

    /**
     * 当前缓存条目数的估计值，仅供测试观察淘汰行为。
     *
     * @return 估计条目数
     */
    long estimatedSize() {
        return throttlers.estimatedSize();
    }

    /**
     * 立即执行挂起的维护操作（过期清理、容量淘汰），仅供测试使用。
     */
    void cleanUp() {
        throttlers.cleanUp();
    }

    /**
     * 创建节流器：Bean 工厂优先（按注入顺序，首个匹配者生效，
     * 可覆盖内置算法），未命中时回退核心库的（提供者，算法）
     * 二维查找（memory 下内置算法优先于 SPI）。
     */
    private Throttler create(String provider, String algorithm, ThrottleConfig config, String key) {
        for (ThrottlerFactory factory : beanFactories) {
            if (provider.equals(factory.provider()) && factory.supports(algorithm)) {
                LOGGER.debug("Creating throttler: provider={}, algorithm={}, key={}, source=bean factory {}",
                        provider, algorithm, key, factory.getClass().getName());
                return factory.create(algorithm, config, key);
            }
        }
        LOGGER.debug("Creating throttler: provider={}, algorithm={}, key={}, source=core (built-in/SPI)",
                provider, algorithm, key);
        return Throttle.create(provider, algorithm, config, key);
    }

    /**
     * 缓存条目：节流器实例 + 按配置推导的空闲过期时长。
     */
    private record CachedThrottler(Throttler throttler, long idleTimeoutNanos) {
    }

    /**
     * 按条目空闲过期策略：创建与每次读取均按该条目的安全静默期续期，
     * 保证活跃 key 不被过期淘汰，静默 key 到期自动回收。
     */
    private static final class IdleExpiry implements Expiry<String, CachedThrottler> {

        @Override
        public long expireAfterCreate(String key, CachedThrottler value, long currentTime) {
            return value.idleTimeoutNanos();
        }

        @Override
        public long expireAfterUpdate(String key, CachedThrottler value, long currentTime, long currentDuration) {
            return value.idleTimeoutNanos();
        }

        @Override
        public long expireAfterRead(String key, CachedThrottler value, long currentTime, long currentDuration) {
            return value.idleTimeoutNanos();
        }
    }
}