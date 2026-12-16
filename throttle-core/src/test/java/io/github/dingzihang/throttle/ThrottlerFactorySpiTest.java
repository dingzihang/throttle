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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ThrottlerFactory} SPI 扩展点测试。
 * 测试工厂通过 src/test/resources/META-INF/services 注册。
 */
class ThrottlerFactorySpiTest {

    private ThrottleConfig config(long limit) {
        return ThrottleConfig.builder().limit(limit).period(Duration.ofSeconds(1)).build();
    }

    @Test
    @DisplayName("内置算法名称均可按名称创建且行为正确")
    void builtinNamesResolve() {
        for (ThrottleAlgorithm algorithm : ThrottleAlgorithm.values()) {
            Throttler throttler = Throttle.create(algorithm.getName(), config(1));
            assertNotNull(throttler);
            assertTrue(throttler.tryAcquire(), algorithm.getName() + " 首个许可应发放");
            assertFalse(throttler.tryAcquire(), algorithm.getName() + " 超出限额应拒绝");
        }
    }

    @Test
    @DisplayName("ServiceLoader 注册的自定义算法可按名称创建")
    void customAlgorithmDiscovered() {
        Throttler throttler = Throttle.create("test-always-pass", config(1));
        for (int i = 0; i < 100; i++) {
            assertTrue(throttler.tryAcquire(), "自定义永远放行算法应始终通过");
        }
    }

    @Test
    @DisplayName("内置名称优先于 SPI 中的同名注册")
    void builtinTakesPrecedenceOverSpi() {
        // ConflictingBuiltinFactory 注册了同名 token-bucket 的永远放行实现，
        // 此处应命中真实令牌桶：限额 1 时第二个请求被拒绝
        Throttler throttler = Throttle.create("token-bucket", config(1));
        assertTrue(throttler.tryAcquire());
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("未注册的算法名称抛出 IllegalArgumentException")
    void unknownAlgorithmRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> Throttle.create("no-such-algorithm", config(1)));
    }

    @Test
    @DisplayName("未知提供商标识抛出 IllegalArgumentException")
    void unknownProviderRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> Throttle.create("no-such-provider", "token-bucket", config(1)));
    }

    @Test
    @DisplayName("自定义提供者的 SPI 工厂按（提供者，算法）二元组发现且维度隔离")
    void customProviderDiscovered() {
        Throttler throttler = Throttle.create("test-store", "always-pass", config(1), "k");
        assertTrue(throttler.tryAcquire(), "自定义提供者的永远放行算法应通过");
        // 同名算法在 memory 提供者下无注册：两个维度互不串扰
        assertThrows(IllegalArgumentException.class,
                () -> Throttle.create("always-pass", config(1)));
    }

    @Test
    @DisplayName("null 参数抛出 NullPointerException")
    void nullArgumentsRejected() {
        assertThrows(NullPointerException.class, () -> Throttle.create(null, config(1)));
        assertThrows(NullPointerException.class, () -> Throttle.create("token-bucket", null));
    }
}