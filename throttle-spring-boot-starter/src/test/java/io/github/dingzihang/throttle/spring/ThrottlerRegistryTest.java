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

import com.github.benmanes.caffeine.cache.Ticker;
import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ThrottlerRegistry} 缓存与淘汰策略测试。
 *
 * <p>通过可手动推进的 Caffeine 时钟确定性地模拟空闲过期，
 * 不依赖真实睡眠；以实例同一性断言复用与重建行为。
 */
class ThrottlerRegistryTest {

    private static final String PROVIDER = "registry-test";
    private static final String ALGORITHM = "token-bucket";

    @Test
    void sameKeyReusesInstanceAndDifferentKeysIsolated() {
        CountingFactory factory = new CountingFactory();
        ThrottlerRegistry registry = new ThrottlerRegistry(List.of(factory));
        ThrottleConfig config = config(10, Duration.ofSeconds(1), -1);
        Throttler first = registry.getOrCreate(PROVIDER, ALGORITHM, config, "user-a");
        assertSame(first, registry.getOrCreate(PROVIDER, ALGORITHM, config, "user-a"));
        assertNotSame(first, registry.getOrCreate(PROVIDER, ALGORITHM, config, "user-b"));
        assertEquals(2, factory.creations.get());
    }

    @Test
    void differentConfigIsolatedEvenWithSameKey() {
        ThrottlerRegistry registry = new ThrottlerRegistry(List.of(new CountingFactory()));
        Throttler small = registry.getOrCreate(PROVIDER, ALGORITHM, config(10, Duration.ofSeconds(1), -1), "shared");
        Throttler large = registry.getOrCreate(PROVIDER, ALGORITHM, config(20, Duration.ofSeconds(1), -1), "shared");
        assertNotSame(small, large);
    }

    @Test
    void idleEntryEvictedAfterSilentPeriod() {
        // 窗口类等价配置（burst = limit）：安全静默期 = 2 × period = 2s
        CountingFactory factory = new CountingFactory();
        ManualTicker ticker = new ManualTicker();
        ThrottlerRegistry registry = new ThrottlerRegistry(List.of(factory), ThrottlerRegistry.MAXIMUM_SIZE, ticker);
        ThrottleConfig config = config(10, Duration.ofSeconds(1), -1);
        Throttler first = registry.getOrCreate(PROVIDER, ALGORITHM, config, "idle-user");
        ticker.advance(Duration.ofSeconds(2).plusMillis(1));
        assertNotSame(first, registry.getOrCreate(PROVIDER, ALGORITHM, config, "idle-user"));
        assertEquals(2, factory.creations.get());
    }

    @Test
    void activeKeyRenewsOnEveryAccess() {
        // 每次访问间隔 1.5s（< 2s 静默期），持续 6s 仍复用同一实例
        CountingFactory factory = new CountingFactory();
        ManualTicker ticker = new ManualTicker();
        ThrottlerRegistry registry = new ThrottlerRegistry(List.of(factory), ThrottlerRegistry.MAXIMUM_SIZE, ticker);
        ThrottleConfig config = config(10, Duration.ofSeconds(1), -1);
        Throttler first = registry.getOrCreate(PROVIDER, ALGORITHM, config, "active-user");
        for (int i = 0; i < 4; i++) {
            ticker.advance(Duration.ofMillis(1500));
            assertSame(first, registry.getOrCreate(PROVIDER, ALGORITHM, config, "active-user"));
        }
        assertEquals(1, factory.creations.get());
    }

    @Test
    void burstCapacityExtendsIdleWindow() {
        // limit=10、burst=100：空桶补满需 10s，安全静默期 = 20s
        CountingFactory factory = new CountingFactory();
        ManualTicker ticker = new ManualTicker();
        ThrottlerRegistry registry = new ThrottlerRegistry(List.of(factory), ThrottlerRegistry.MAXIMUM_SIZE, ticker);
        ThrottleConfig config = config(10, Duration.ofSeconds(1), 100);
        Throttler first = registry.getOrCreate(PROVIDER, ALGORITHM, config, "burst-user");
        ticker.advance(Duration.ofSeconds(15));
        assertSame(first, registry.getOrCreate(PROVIDER, ALGORITHM, config, "burst-user"));
        // 上一次访问已续期：需从该时刻起再静默超过 20s 才淘汰
        ticker.advance(Duration.ofSeconds(21));
        assertNotSame(first, registry.getOrCreate(PROVIDER, ALGORITHM, config, "burst-user"));
    }

    @Test
    void capacityBackstopBoundsMemory() {
        ThrottlerRegistry registry = new ThrottlerRegistry(List.of(new CountingFactory()));
        ThrottleConfig config = config(10, Duration.ofSeconds(1), -1);
        for (long i = 0; i < ThrottlerRegistry.MAXIMUM_SIZE + 1000; i++) {
            registry.getOrCreate(PROVIDER, ALGORITHM, config, "user-" + i);
        }
        registry.cleanUp();
        assertTrue(registry.estimatedSize() <= ThrottlerRegistry.MAXIMUM_SIZE,
                "estimated size should be bounded: " + registry.estimatedSize());
    }

    @Test
    void customMaximumSizeBoundsMemory() {
        // 自定义小上限同样生效：插入远超上限的 key 后条目数有界
        ThrottlerRegistry registry = new ThrottlerRegistry(List.of(new CountingFactory()), 10);
        ThrottleConfig config = config(10, Duration.ofSeconds(1), -1);
        for (int i = 0; i < 1000; i++) {
            registry.getOrCreate(PROVIDER, ALGORITHM, config, "user-" + i);
        }
        registry.cleanUp();
        assertTrue(registry.estimatedSize() <= 10, "estimated size should be bounded: " + registry.estimatedSize());
    }

    @Test
    void nonPositiveMaximumSizeRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ThrottlerRegistry(List.of(), 0));
        assertThrows(IllegalArgumentException.class, () -> new ThrottlerRegistry(List.of(), -1));
    }

    @Test
    void idleTimeoutDerivation() {
        // 窗口类（burst = limit）：2 × period
        assertEquals(Duration.ofSeconds(2).toNanos(),
                ThrottlerRegistry.idleTimeoutNanos(config(10, Duration.ofSeconds(1), -1)));
        // 桶类 burst = 2 × limit：补满需 2 × period，静默期 = 4 × period
        assertEquals(Duration.ofSeconds(4).toNanos(),
                ThrottlerRegistry.idleTimeoutNanos(config(10, Duration.ofSeconds(1), 20)));
        // 乘法溢出：饱和为 Long.MAX_VALUE（等效永不过期）
        assertEquals(Long.MAX_VALUE,
                ThrottlerRegistry.idleTimeoutNanos(config(1, Duration.ofSeconds(1), Long.MAX_VALUE)));
        // 翻倍溢出：同样饱和
        assertEquals(Long.MAX_VALUE,
                ThrottlerRegistry.idleTimeoutNanos(config(1, Duration.ofNanos(Long.MAX_VALUE / 2 + 1), -1)));
    }

    /**
     * 构造测试配置，{@code burstCapacity} 传 {@code -1} 表示使用默认值（等于 limit）。
     */
    private static ThrottleConfig config(long limit, Duration period, long burstCapacity) {
        ThrottleConfig.Builder builder = ThrottleConfig.builder().limit(limit).period(period);
        if (burstCapacity >= 0) {
            builder.burstCapacity(burstCapacity);
        }
        return builder.build();
    }

    /**
     * 可手动推进的 Caffeine 时钟，用于确定性地模拟空闲过期。
     */
    private static final class ManualTicker implements Ticker {

        private final AtomicLong nanos = new AtomicLong();

        @Override
        public long read() {
            return nanos.get();
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }

    /**
     * 计数工厂：每次创建返回新的永远放行实例，
     * 便于以实例同一性断言复用/重建，并统计创建次数。
     */
    private static final class CountingFactory implements ThrottlerFactory {

        private final AtomicInteger creations = new AtomicInteger();

        @Override
        public String provider() {
            return PROVIDER;
        }

        @Override
        public boolean supports(String algorithm) {
            return true;
        }

        @Override
        public Throttler create(String algorithm, ThrottleConfig config, String key) {
            creations.incrementAndGet();
            return new AlwaysPassThrottlerFactory.AlwaysPassThrottler();
        }
    }
}