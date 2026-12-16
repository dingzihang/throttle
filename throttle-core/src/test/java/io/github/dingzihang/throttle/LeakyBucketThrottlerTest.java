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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeakyBucketThrottlerTest {

    private FakeTicker ticker;
    private Throttler throttler;

    @BeforeEach
    void setUp() {
        ticker = new FakeTicker();
        throttler = Throttle.create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.LEAKY_BUCKET)
                .limit(10)
                .period(Duration.ofSeconds(1))
                .ticker(ticker)
                .build());
    }

    @Test
    @DisplayName("初始空桶：容量内的请求通过，溢出被拒绝")
    void fillUntilOverflow() {
        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire(), "第 " + i + " 个请求应通过");
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("桶内水按配置速率漏出")
    void leakOverTime() {
        fill();
        ticker.advanceMillis(100);
        assertTrue(throttler.tryAcquire());
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("桶内水量不会漏至负值")
    void leakFloorAtZero() {
        fill();
        ticker.advance(Duration.ofSeconds(60));
        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("导致溢出的多许可请求被原子地拒绝")
    void multiPermitOverflow() {
        assertTrue(throttler.tryAcquire(8));
        assertFalse(throttler.tryAcquire(3));
        assertTrue(throttler.tryAcquire(2));
        assertFalse(throttler.tryAcquire());
    }

    private void fill() {
        while (throttler.tryAcquire()) {
            // 将桶注满至容量上限
        }
    }
}