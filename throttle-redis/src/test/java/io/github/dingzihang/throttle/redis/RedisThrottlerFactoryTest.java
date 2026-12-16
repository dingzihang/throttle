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

import io.github.dingzihang.throttle.Throttle;
import io.github.dingzihang.throttle.ThrottleAlgorithm;
import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SPI 工厂与全局配置入口的单元测试（Fake 执行器，不依赖真实 Redis）。
 */
class RedisThrottlerFactoryTest {

    /** 记录限流键的 Fake 执行器。 */
    private static final class KeyRecordingExecutor implements RedisScriptExecutor {

        private final List<String> keys = new ArrayList<>();

        @Override
        public long execute(String script, String key, String... args) {
            keys.add(key);
            return 0L;
        }
    }

    @AfterEach
    void tearDown() {
        RedisThrottlers.reset();
    }

    @Test
    void unconfiguredFactoryThrowsWithGuidance() {
        ThrottleConfig config = ThrottleConfig.builder().limit(10).build();
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> new RedisThrottlerFactory().create("token-bucket", config, "x"));
        assertTrue(exception.getMessage().contains("RedisThrottlers.configure"));
    }

    @Test
    void checkReadyFailsFastWhenUnconfigured() {
        // 启动期就绪校验：漏配时立即报错并指明补齐配置的方法
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> new RedisThrottlerFactory().checkReady());
        assertTrue(exception.getMessage().contains("RedisThrottlers.configure"));
    }

    @Test
    void checkReadyPassesOnceConfigured() {
        RedisThrottlers.configure(new KeyRecordingExecutor());
        new RedisThrottlerFactory().checkReady();
    }

    @Test
    void redisFactoryIsDiscoverableAndSupportsAllBuiltinAlgorithms() {
        boolean found = false;
        for (ThrottlerFactory factory : ServiceLoader.load(ThrottlerFactory.class)) {
            if ("redis".equals(factory.provider())) {
                found = true;
                for (ThrottleAlgorithm algorithm : ThrottleAlgorithm.values()) {
                    assertTrue(factory.supports(algorithm.getName()),
                            "redis 提供者应支持 " + algorithm.getName());
                }
            }
        }
        assertTrue(found, "ServiceLoader 应发现 redis 提供者的工厂");
    }

    @Test
    void unsupportedAlgorithmRejected() {
        ThrottleConfig config = ThrottleConfig.builder().limit(10).build();
        assertThrows(IllegalArgumentException.class,
                () -> new RedisThrottlerFactory().create("no-such-algorithm", config, "x"));
    }

    @Test
    void factoryPrefixesKeyAndUsesDefaultResourceWhenAbsent() {
        KeyRecordingExecutor executor = new KeyRecordingExecutor();
        RedisThrottlers.configure(executor);
        ThrottleConfig config = ThrottleConfig.builder().limit(10).build();

        Throttler withKey = new RedisThrottlerFactory().create("token-bucket", config, "user:1");
        Throttler withoutKey = new RedisThrottlerFactory().create("token-bucket", config);
        withKey.tryAcquire();
        withoutKey.tryAcquire();

        assertEquals("throttle:user:1", executor.keys.get(0));
        assertEquals("throttle:default", executor.keys.get(1));
    }

    @Test
    void customPrefixAndFailurePolicyAreHonored() {
        KeyRecordingExecutor executor = new KeyRecordingExecutor();
        RedisThrottlers.configure(executor, "rl:", FailurePolicy.FAIL_CLOSED);
        ThrottleConfig config = ThrottleConfig.builder().limit(10).build();

        new RedisThrottlerFactory().create("sliding-window", config, "api").tryAcquire();
        assertEquals("rl:api", executor.keys.get(0));
    }

    @Test
    void throttleFactoryRoutesRedisProviderWithKey() {
        KeyRecordingExecutor executor = new KeyRecordingExecutor();
        RedisThrottlers.configure(executor);
        ThrottleConfig config = ThrottleConfig.builder()
                .limit(10)
                .period(Duration.ofSeconds(1))
                .build();

        // 核心工厂的（提供者，算法）查找路径应把键透传给 SPI 工厂
        Throttler throttler = Throttle.create("redis", "fixed-window", config, "order");
        assertTrue(throttler.tryAcquire());
        assertEquals("throttle:order", executor.keys.get(0));
    }

    @Test
    void builtinNamesStillIgnoreKey() {
        ThrottleConfig config = ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.FIXED_WINDOW)
                .limit(1)
                .period(Duration.ofHours(1))
                .build();

        // 内置算法不经过 Redis，键不影响其行为
        Throttler throttler = Throttle.create("fixed-window", config, "any");
        assertTrue(throttler.tryAcquire());
        assertTrue(!throttler.tryAcquire());
    }
}