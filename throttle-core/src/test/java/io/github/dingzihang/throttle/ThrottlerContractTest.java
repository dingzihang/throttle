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
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 所有算法实现都必须满足的行为契约测试。
 * 使用真实系统时钟与短周期。
 */
class ThrottlerContractTest {

    private static final long LIMIT = 5;
    private static final Duration PERIOD = Duration.ofMillis(200);

    private Throttler newThrottler(ThrottleAlgorithm algorithm) {
        return Throttle.create(ThrottleConfig.builder()
                .algorithm(algorithm)
                .limit(LIMIT)
                .period(PERIOD)
                .build());
    }

    private void exhaust(Throttler throttler) {
        while (throttler.tryAcquire()) {
            // 耗尽当前可用的许可
        }
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @DisplayName("非正数许可数抛出 IllegalArgumentException")
    void rejectsNonPositivePermits(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        assertThrows(IllegalArgumentException.class, () -> throttler.tryAcquire(0));
        assertThrows(IllegalArgumentException.class, () -> throttler.tryAcquire(-1));
        assertThrows(IllegalArgumentException.class, () -> throttler.acquire(0));
        assertThrows(IllegalArgumentException.class, () -> throttler.acquire(-1));
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @DisplayName("超过容量的许可数永远无法获取")
    void permitsExceedingCapacity(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        int tooMany = (int) LIMIT + 1;
        assertFalse(throttler.tryAcquire(tooMany));
        assertFalse(throttler.tryAcquire(tooMany, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> throttler.acquire(tooMany));
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @DisplayName("timeout 为 null 抛出 NullPointerException")
    void rejectsNullTimeout(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        assertThrows(NullPointerException.class, () -> throttler.tryAcquire(1, null));
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @DisplayName("零超时等价于非阻塞 tryAcquire")
    void zeroTimeoutDoesNotWait(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        exhaust(throttler);
        assertFalse(throttler.tryAcquire(1, Duration.ZERO));
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @Timeout(5)
    @DisplayName("限时等待在许可可用后成功")
    void boundedWaitSucceeds(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        exhaust(throttler);
        assertTrue(throttler.tryAcquire(1, Duration.ofSeconds(2)));
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @Timeout(5)
    @DisplayName("超时过短时限时等待放弃")
    void boundedWaitTimesOut(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        exhaust(throttler);
        assertFalse(throttler.tryAcquire(1, Duration.ofMillis(5)));
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @Timeout(5)
    @DisplayName("阻塞获取等待至许可可用")
    void blockingAcquireWaits(ThrottleAlgorithm algorithm) throws InterruptedException {
        Throttler throttler = newThrottler(algorithm);
        exhaust(throttler);
        long start = System.nanoTime();
        throttler.acquire();
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMillis >= 1, "acquire 应当发生了等待，实际耗时=" + elapsedMillis + "ms");
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @Timeout(5)
    @DisplayName("限时等待被中断时返回 false 并恢复中断标记")
    void interruptedBoundedWait(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        exhaust(throttler);
        Thread.currentThread().interrupt();
        try {
            assertFalse(throttler.tryAcquire(1, Duration.ofSeconds(1)));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted(); // 清除中断标记
        }
    }

    @ParameterizedTest
    @EnumSource(ThrottleAlgorithm.class)
    @Timeout(5)
    @DisplayName("阻塞获取被中断时抛出 InterruptedException")
    void interruptedBlockingAcquire(ThrottleAlgorithm algorithm) {
        Throttler throttler = newThrottler(algorithm);
        exhaust(throttler);
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, throttler::acquire);
        } finally {
            Thread.interrupted(); // 清除中断标记
        }
    }
}