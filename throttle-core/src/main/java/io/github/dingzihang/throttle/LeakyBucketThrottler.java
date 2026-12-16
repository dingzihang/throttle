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

/**
 * 漏桶算法（计量风格）。被接受的请求向桶中注水，
 * 桶按固定速率惰性漏水；即将溢出时拒绝请求。初始空桶。
 *
 * @author dingzihang
 * @since 0.1.0
 */
final class LeakyBucketThrottler extends AbstractThrottler {

    private final double leakPerNano;

    private double water;
    private long lastLeakNanos;

    LeakyBucketThrottler(long limit, Duration period, long capacity, Ticker ticker) {
        super(ticker, capacity);
        this.leakPerNano = (double) limit / period.toNanos();
        this.water = 0.0;
        this.lastLeakNanos = ticker.read();
    }

    @Override
    protected long tryReserve(int permits) {
        long now = ticker.read();
        if (now > lastLeakNanos) {
            water = Math.max(0.0, water - (now - lastLeakNanos) * leakPerNano);
            lastLeakNanos = now;
        }
        if (water + permits <= capacity) {
            water += permits;
            return 0L;
        }
        return (long) Math.ceil((water + permits - capacity) / leakPerNano) + 1L;
    }
}