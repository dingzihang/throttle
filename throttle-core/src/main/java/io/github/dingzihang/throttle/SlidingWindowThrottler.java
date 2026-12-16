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
import java.util.Arrays;

/**
 * 滑动窗口计数算法。将周期划分为固定数量的子桶并以环形数组
 * 维护，对最近若干子桶的计数之和进行限额。与滑动日志不同，
 * 内存占用恒为 O(子桶数)，与流量无关。
 *
 * <p>近似误差以一个子桶长度（{@code period / buckets}）为界；
 * 默认 10 个子桶时，窗口精度为周期的 10%。
 *
 * @author dingzihang
 * @since 0.1.0
 */
final class SlidingWindowThrottler extends AbstractThrottler {

    /** 每周期默认的子桶数量。 */
    static final int DEFAULT_BUCKETS = 10;

    private final int buckets;
    private final long bucketNanos;
    private final long limit;
    private final long originNanos;
    private final long[] epochs;
    private final long[] counts;

    SlidingWindowThrottler(long limit, Duration period, Ticker ticker) {
        this(limit, period, DEFAULT_BUCKETS, ticker);
    }

    SlidingWindowThrottler(long limit, Duration period, int buckets, Ticker ticker) {
        super(ticker, limit);
        if (buckets <= 0) {
            throw new IllegalArgumentException("buckets must be positive: " + buckets);
        }
        this.buckets = buckets;
        this.bucketNanos = Math.max(1L, period.toNanos() / buckets);
        this.limit = limit;
        this.originNanos = ticker.read();
        this.epochs = new long[buckets];
        this.counts = new long[buckets];
        Arrays.fill(this.epochs, -1L);
    }

    @Override
    protected long tryReserve(int permits) {
        long now = ticker.read();
        long elapsed = Math.max(0L, now - originNanos);
        long epoch = elapsed / bucketNanos;
        int index = (int) (epoch % buckets);
        if (epochs[index] != epoch) {
            epochs[index] = epoch;
            counts[index] = 0L;
        }

        long total = 0L;
        long oldestEpoch = Long.MAX_VALUE;
        for (int i = 0; i < buckets; i++) {
            if (epoch - epochs[i] < buckets && counts[i] > 0L) {
                total += counts[i];
                oldestEpoch = Math.min(oldestEpoch, epochs[i]);
            }
        }
        if (total + permits <= limit) {
            counts[index] += permits;
            return 0L;
        }
        // 等待最早的有效子桶滑出窗口后再重试
        long waitNanos = (oldestEpoch + buckets) * bucketNanos - elapsed + 1L;
        return Math.max(waitNanos, 1L);
    }
}