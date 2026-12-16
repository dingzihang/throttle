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

class SlidingWindowThrottlerTest {

    private FakeTicker ticker;
    private Throttler throttler;

    @BeforeEach
    void setUp() {
        ticker = new FakeTicker();
        throttler = Throttle.create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.SLIDING_WINDOW)
                .limit(10)
                .period(Duration.ofSeconds(1))
                .ticker(ticker)
                .build());
    }

    @Test
    @DisplayName("滑动周期内严格执行限额")
    void limitWithinPeriod() {
        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("无边界突发：周期刚过的请求仍能看到旧计数")
    void noBoundaryBurst() {
        exhaust();
        // 半个周期后，旧子桶仍在窗口内
        ticker.advanceMillis(500);
        assertFalse(throttler.tryAcquire());
        // 突发后整整一个周期，旧子桶已滑出窗口
        ticker.advanceMillis(500);
        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("窗口滑动时计数逐桶过期")
    void gradualExpiry() {
        // 整个周期内每个 100ms 子桶发放 1 个许可
        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire());
            ticker.advanceMillis(100);
        }
        // t=1000ms 时子桶 0 过期，恰好空出 1 个名额
        assertTrue(throttler.tryAcquire());
        assertFalse(throttler.tryAcquire());
        ticker.advanceMillis(100);
        assertTrue(throttler.tryAcquire());
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("模拟时间下的持续速率与限额一致")
    void sustainedRate() {
        int granted = 0;
        for (int i = 0; i < 200; i++) {
            if (throttler.tryAcquire()) {
                granted++;
            }
            ticker.advanceMillis(100);
        }
        // 每推进 100ms 滑出一个子桶，恰好释放一个名额
        assertEquals(200, granted);
    }

    private void exhaust() {
        while (throttler.tryAcquire()) {
            // 耗尽当前窗口的许可
        }
    }
}