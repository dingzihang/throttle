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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenBucketThrottlerTest {

    private FakeTicker ticker;
    private Throttler throttler;

    @BeforeEach
    void setUp() {
        ticker = new FakeTicker();
        throttler = Throttle.create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
                .limit(10)
                .period(Duration.ofSeconds(1))
                .ticker(ticker)
                .build());
    }

    @Test
    @DisplayName("初始满桶：允许不超过限额的初始突发")
    void initialBurst() {
        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire(), "第 " + i + " 个许可应被发放");
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("许可按配置速率补充")
    void refillOverTime() {
        drain();
        ticker.advanceMillis(100);
        assertTrue(throttler.tryAcquire());
        assertFalse(throttler.tryAcquire());

        ticker.advanceMillis(900);
        for (int i = 0; i < 9; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("桶内许可永不超过容量上限")
    void refillCappedAtCapacity() {
        drain();
        ticker.advance(Duration.ofSeconds(60));
        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("显式配置的突发容量大于限额时生效")
    void customBurstCapacity() {
        Throttler bursty = Throttle.tokenBucket(10, Duration.ofSeconds(1), 20);
        // 使用系统时钟；仅对初始突发做确定性断言
        for (int i = 0; i < 20; i++) {
            assertTrue(bursty.tryAcquire());
        }
    }

    @Test
    @DisplayName("多许可获取原子地扣减桶内许可")
    void multiPermitAcquisition() {
        assertTrue(throttler.tryAcquire(6));
        assertFalse(throttler.tryAcquire(6));
        assertTrue(throttler.tryAcquire(4));
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("模拟时间下的持续速率与限额一致")
    void sustainedRate() {
        drain();
        int granted = 0;
        for (int i = 0; i < 100; i++) {
            ticker.advanceMillis(100);
            if (throttler.tryAcquire()) {
                granted++;
            }
        }
        assertEquals(100, granted);
    }

    private void drain() {
        while (throttler.tryAcquire()) {
            // 耗尽初始突发许可
        }
    }
}