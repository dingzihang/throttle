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

import java.time.Duration;
import java.util.Objects;

/**
 * {@link Throttler} 的不可变配置，通过 {@link #builder()} 创建。
 *
 * <p>示例：
 * <pre>{@code
 * ThrottleConfig config = ThrottleConfig.builder()
 *         .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
 *         .limit(100)
 *         .period(Duration.ofSeconds(1))
 *         .burstCapacity(200)
 *         .build();
 * Throttler throttler = Throttle.create(config);
 * }</pre>
 *
 * @author dingzihang
 * @since 0.1.0
 */
public final class ThrottleConfig {

    private final ThrottleAlgorithm algorithm;
    private final long limit;
    private final Duration period;
    private final long burstCapacity;
    private final Ticker ticker;

    private ThrottleConfig(Builder builder) {
        this.algorithm = builder.algorithm;
        this.limit = builder.limit;
        this.period = builder.period;
        this.burstCapacity = builder.burstCapacity < 0 ? builder.limit : builder.burstCapacity;
        this.ticker = builder.ticker;
    }

    /**
     * 返回使用默认值的新建造者：算法为 {@link ThrottleAlgorithm#TOKEN_BUCKET}，
     * 周期为 1 秒，时钟为系统时钟。{@code limit} 必须显式设置。
     *
     * @return 新的建造者，永不为 {@code null}
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * 返回节流算法。
     *
     * @return 算法，永不为 {@code null}
     */
    public ThrottleAlgorithm getAlgorithm() {
        return algorithm;
    }

    /**
     * 返回每个 {@link #getPeriod()} 周期内最多发放的许可数。
     *
     * @return 每周期上限，恒为正数
     */
    public long getLimit() {
        return limit;
    }

    /**
     * 返回限额的补充周期。
     *
     * @return 周期，永不为 {@code null} 且恒为正
     */
    public Duration getPeriod() {
        return period;
    }

    /**
     * 返回突发容量。仅对 {@link ThrottleAlgorithm#TOKEN_BUCKET} 和
     * {@link ThrottleAlgorithm#LEAKY_BUCKET} 有意义；
     * 窗口类算法始终以 {@link #getLimit()} 作为容量。
     *
     * @return 突发容量，恒为正数
     */
    public long getBurstCapacity() {
        return burstCapacity;
    }

    /**
     * 返回节流器使用的时间源。
     *
     * @return 时钟，永不为 {@code null}
     */
    public Ticker getTicker() {
        return ticker;
    }

    /**
     * {@link ThrottleConfig} 的可变建造者。非线程安全。
     *
     * @since 0.1.0
     */
    public static final class Builder {

        private ThrottleAlgorithm algorithm = ThrottleAlgorithm.TOKEN_BUCKET;
        private long limit = -1L;
        private Duration period = Duration.ofSeconds(1);
        private long burstCapacity = -1L;
        private Ticker ticker = Ticker.systemTicker();

        private Builder() {
        }

        /**
         * 设置节流算法。默认为 {@link ThrottleAlgorithm#TOKEN_BUCKET}。
         *
         * @param algorithm 算法，不可为 {@code null}
         * @return 当前建造者
         */
        public Builder algorithm(ThrottleAlgorithm algorithm) {
            this.algorithm = Objects.requireNonNull(algorithm, "algorithm");
            return this;
        }

        /**
         * 设置每周期最多发放的许可数。必填项。
         *
         * @param limit 每周期上限，必须为正数
         * @return 当前建造者
         */
        public Builder limit(long limit) {
            this.limit = limit;
            return this;
        }

        /**
         * 设置限额补充周期。默认为 1 秒。
         *
         * @param period 周期，不可为 {@code null}、零或负值
         * @return 当前建造者
         */
        public Builder period(Duration period) {
            this.period = Objects.requireNonNull(period, "period");
            return this;
        }

        /**
         * 设置令牌桶/漏桶算法的突发容量。默认等于 {@code limit}，
         * 窗口类算法会忽略该值。
         *
         * @param burstCapacity 突发容量，必须为正数
         * @return 当前建造者
         */
        public Builder burstCapacity(long burstCapacity) {
            this.burstCapacity = burstCapacity;
            return this;
        }

        /**
         * 设置时间源，主要用于测试。默认为 {@link Ticker#systemTicker()}。
         *
         * @param ticker 时钟，不可为 {@code null}
         * @return 当前建造者
         */
        public Builder ticker(Ticker ticker) {
            this.ticker = Objects.requireNonNull(ticker, "ticker");
            return this;
        }

        /**
         * 构建不可变配置，并校验所有取值。
         *
         * @return 配置实例，永不为 {@code null}
         * @throws IllegalArgumentException 当 {@code limit} 未设置为正数、
         *         {@code period} 为零或负值、或 {@code burstCapacity}
         *         被设置为非正数时
         */
        public ThrottleConfig build() {
            if (limit <= 0) {
                throw new IllegalArgumentException("limit must be positive: " + limit);
            }
            if (period.isZero() || period.isNegative()) {
                throw new IllegalArgumentException("period must be positive: " + period);
            }
            if (burstCapacity != -1L && burstCapacity <= 0) {
                throw new IllegalArgumentException("burstCapacity must be positive: " + burstCapacity);
            }
            return new ThrottleConfig(this);
        }
    }
}