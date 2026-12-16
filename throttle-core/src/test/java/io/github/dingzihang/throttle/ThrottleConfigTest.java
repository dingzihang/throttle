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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ThrottleConfigTest {

    @Test
    @DisplayName("默认值：令牌桶、1 秒周期、突发容量=限额、系统时钟")
    void defaults() {
        ThrottleConfig config = ThrottleConfig.builder().limit(10).build();
        assertEquals(ThrottleAlgorithm.TOKEN_BUCKET, config.getAlgorithm());
        assertEquals(10, config.getLimit());
        assertEquals(Duration.ofSeconds(1), config.getPeriod());
        assertEquals(10, config.getBurstCapacity());
        assertSame(Ticker.systemTicker(), config.getTicker());
    }

    @Test
    @DisplayName("显式设置的值被完整保留")
    void explicitValues() {
        FakeTicker ticker = new FakeTicker();
        ThrottleConfig config = ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.SLIDING_WINDOW)
                .limit(100)
                .period(Duration.ofMinutes(1))
                .burstCapacity(200)
                .ticker(ticker)
                .build();
        assertEquals(ThrottleAlgorithm.SLIDING_WINDOW, config.getAlgorithm());
        assertEquals(100, config.getLimit());
        assertEquals(Duration.ofMinutes(1), config.getPeriod());
        assertEquals(200, config.getBurstCapacity());
        assertSame(ticker, config.getTicker());
    }

    @Test
    @DisplayName("limit 必填且必须为正数")
    void limitValidation() {
        assertThrows(IllegalArgumentException.class, () -> ThrottleConfig.builder().build());
        assertThrows(IllegalArgumentException.class, () -> ThrottleConfig.builder().limit(0).build());
        assertThrows(IllegalArgumentException.class, () -> ThrottleConfig.builder().limit(-1).build());
    }

    @Test
    @DisplayName("period 必须为正且非 null")
    void periodValidation() {
        assertThrows(IllegalArgumentException.class,
                () -> ThrottleConfig.builder().limit(1).period(Duration.ZERO).build());
        assertThrows(IllegalArgumentException.class,
                () -> ThrottleConfig.builder().limit(1).period(Duration.ofMillis(-1)).build());
        assertThrows(NullPointerException.class,
                () -> ThrottleConfig.builder().period(null));
    }

    @Test
    @DisplayName("突发容量设置时必须为正数")
    void burstCapacityValidation() {
        assertThrows(IllegalArgumentException.class,
                () -> ThrottleConfig.builder().limit(1).burstCapacity(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> ThrottleConfig.builder().limit(1).burstCapacity(-5).build());
    }

    @Test
    @DisplayName("algorithm 与 ticker 为 null 时被拒绝")
    void nullValidation() {
        assertThrows(NullPointerException.class, () -> ThrottleConfig.builder().algorithm(null));
        assertThrows(NullPointerException.class, () -> ThrottleConfig.builder().ticker(null));
    }

    @Test
    @DisplayName("工厂可为每种算法创建节流器，并拒绝 null 配置")
    void factory() {
        for (ThrottleAlgorithm algorithm : ThrottleAlgorithm.values()) {
            Throttler throttler = Throttle.create(ThrottleConfig.builder()
                    .algorithm(algorithm)
                    .limit(10)
                    .build());
            assertNotNull(throttler);
        }
        assertThrows(NullPointerException.class, () -> Throttle.create(null));
    }
}