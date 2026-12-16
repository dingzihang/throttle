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
 * 固定窗口算法。计数器记录当前窗口内已发放的许可数，
 * 窗口到期后的首次访问惰性重置窗口。
 *
 * <p>已知局限：在跨越窗口边界的短区间内最多可能通过
 * {@code 2 * limit} 个许可。对此敏感时请改用
 * {@link SlidingWindowThrottler}。
 *
 * @author dingzihang
 * @since 0.1.0
 */
final class FixedWindowThrottler extends AbstractThrottler {

    private final long periodNanos;
    private final long limit;

    private long windowStartNanos;
    private long count;

    FixedWindowThrottler(long limit, Duration period, Ticker ticker) {
        super(ticker, limit);
        this.periodNanos = period.toNanos();
        this.limit = limit;
        this.windowStartNanos = ticker.read();
        this.count = 0L;
    }

    @Override
    protected long tryReserve(int permits) {
        long now = ticker.read();
        if (now - windowStartNanos >= periodNanos) {
            windowStartNanos = now;
            count = 0L;
        }
        if (count + permits <= limit) {
            count += permits;
            return 0L;
        }
        return periodNanos - (now - windowStartNanos) + 1L;
    }
}