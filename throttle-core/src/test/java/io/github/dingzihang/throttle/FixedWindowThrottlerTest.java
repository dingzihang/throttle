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

class FixedWindowThrottlerTest {

    private FakeTicker ticker;
    private Throttler throttler;

    @BeforeEach
    void setUp() {
        ticker = new FakeTicker();
        throttler = Throttle.create(ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.FIXED_WINDOW)
                .limit(5)
                .period(Duration.ofSeconds(1))
                .ticker(ticker)
                .build());
    }

    @Test
    @DisplayName("窗口内严格执行限额")
    void limitWithinWindow() {
        for (int i = 0; i < 5; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
        ticker.advanceMillis(999);
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("窗口到期后计数器重置")
    void resetOnNewWindow() {
        exhaust();
        ticker.advanceMillis(1000);
        for (int i = 0; i < 5; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    @DisplayName("已知局限：边界处最多可通过 2 倍限额")
    void boundaryBurst() {
        ticker.advanceMillis(999);
        for (int i = 0; i < 5; i++) {
            assertTrue(throttler.tryAcquire());
        }
        ticker.advanceMillis(2);
        for (int i = 0; i < 5; i++) {
            assertTrue(throttler.tryAcquire());
        }
        // 跨越窗口边界的 3ms 内通过了 10 个许可
        assertFalse(throttler.tryAcquire());
    }

    private void exhaust() {
        while (throttler.tryAcquire()) {
            // 耗尽当前窗口的许可
        }
    }
}