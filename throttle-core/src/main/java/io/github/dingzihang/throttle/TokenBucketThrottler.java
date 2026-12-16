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
 * 令牌桶算法。许可按固定速率惰性补充至突发容量上限，
 * 不依赖任何后台线程。初始满桶，因此允许一波最多
 * {@code burstCapacity} 个许可的初始突发。
 *
 * @author dingzihang
 * @since 0.1.0
 */
final class TokenBucketThrottler extends AbstractThrottler {

    private final double refillPerNano;

    private double storedPermits;
    private long lastRefillNanos;

    TokenBucketThrottler(long limit, Duration period, long burstCapacity, Ticker ticker) {
        super(ticker, burstCapacity);
        this.refillPerNano = (double) limit / period.toNanos();
        this.storedPermits = burstCapacity;
        this.lastRefillNanos = ticker.read();
    }

    @Override
    protected long tryReserve(int permits) {
        long now = ticker.read();
        if (now > lastRefillNanos) {
            storedPermits = Math.min(capacity, storedPermits + (now - lastRefillNanos) * refillPerNano);
            lastRefillNanos = now;
        }
        if (storedPermits >= permits) {
            storedPermits -= permits;
            return 0L;
        }
        return (long) Math.ceil((permits - storedPermits) / refillPerNano) + 1L;
    }
}