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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 骨架实现（模板方法模式）：统一处理许可数校验、互斥加锁以及
 * 阻塞/限时等待的获取循环。子类只需在持锁状态下实现算法相关的
 * {@link #tryReserve(int)}。
 *
 * <p>本类是公开扩展点：外部模块（如基于 Redis 的分布式实现）
 * 可继承本类复用获取语义，只需提供自己的 {@link #tryReserve(int)}。
 * 默认并发策略为实例级互斥锁，适合状态在本进程内存中的实现；
 * 原子性由远端存储保证的分布式实现（Redis、其他中间件等）
 * 可覆写 {@link #reserve(int)} 去除本地锁，避免网络 I/O 持锁串行化。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public abstract class AbstractThrottler implements Throttler {

    /** 判定明细日志（DEBUG 级），按实际子类命名，便于按实现过滤。 */
    private final Logger logger = LoggerFactory.getLogger(getClass());

    private final Object mutex = new Object();

    /** 时间源，子类可读取。 */
    protected final Ticker ticker;

    /** 单次可获取的许可上限，超出容量的请求永远无法成功。 */
    protected final long capacity;

    /**
     * 构造骨架。
     *
     * @param ticker 时间源，不可为 {@code null}
     * @param capacity 单次可获取的许可上限，必须为正数
     * @throws IllegalArgumentException 当 {@code capacity} 非正数时
     */
    protected AbstractThrottler(Ticker ticker, long capacity) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
    }

    @Override
    public boolean tryAcquire() {
        return tryAcquire(1);
    }

    @Override
    public boolean tryAcquire(int permits) {
        checkPermits(permits);
        if (permits > capacity) {
            logOverCapacity(permits);
            return false;
        }
        long waitNanos = reserve(permits);
        logDecision(permits, waitNanos);
        return waitNanos == 0L;
    }

    @Override
    public boolean tryAcquire(int permits, Duration timeout) {
        checkPermits(permits);
        Objects.requireNonNull(timeout, "timeout");
        if (permits > capacity) {
            logOverCapacity(permits);
            return false;
        }
        long deadline = System.nanoTime() + Math.max(timeout.toNanos(), 0L);
        while (true) {
            long waitNanos = reserve(permits);
            if (waitNanos == 0L) {
                logDecision(permits, 0L);
                return true;
            }
            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0L) {
                logDecision(permits, waitNanos);
                return false;
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(waitNanos, remainingNanos));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (logger.isDebugEnabled()) {
                    logger.debug("Acquisition interrupted: permits={}", permits);
                }
                return false;
            }
        }
    }

    @Override
    public void acquire() throws InterruptedException {
        acquire(1);
    }

    @Override
    public void acquire(int permits) throws InterruptedException {
        checkPermits(permits);
        if (permits > capacity) {
            throw new IllegalArgumentException(
                    "permits (" + permits + ") exceeds capacity (" + capacity + ") and can never be acquired");
        }
        while (true) {
            long waitNanos = reserve(permits);
            if (waitNanos == 0L) {
                logDecision(permits, 0L);
                return;
            }
            TimeUnit.NANOSECONDS.sleep(waitNanos);
        }
    }

    /**
     * 发放许可的并发策略钩子：默认在实例级互斥锁内调用
     * {@link #tryReserve(int)}，保证内存状态的原子性。
     *
     * <p>原子性由远端存储（如 Redis Lua 脚本）保证的分布式实现
     * 可覆写本方法为无锁直调，避免同步网络 I/O 持锁导致
     * 同一实例上的请求串行排队；覆写后子类需自行保证
     * {@link #tryReserve(int)} 的线程安全。
     *
     * @param permits 已校验的许可数，满足 {@code 1 <= permits <= capacity}
     * @return 发放成功返回 {@code 0}；否则返回重试前建议等待的纳秒数
     */
    protected long reserve(int permits) {
        synchronized (mutex) {
            return tryReserve(permits);
        }
    }

    /**
     * 输出一次限流判定明细。仅 DEBUG 级别开启时生效，
     * 关闭时热路径零开销。
     *
     * @param permits 本次请求的许可数
     * @param waitNanos 重试等待建议（纳秒），{@code 0} 表示通过
     */
    private void logDecision(int permits, long waitNanos) {
        if (logger.isDebugEnabled()) {
            if (waitNanos == 0L) {
                logger.debug("Acquisition granted: permits={}", permits);
            } else {
                logger.debug("Acquisition denied: permits={}, retry after {} ns", permits, waitNanos);
            }
        }
    }

    /**
     * 输出许可数超出容量导致的直接拒绝明细。
     *
     * @param permits 本次请求的许可数
     */
    private void logOverCapacity(int permits) {
        if (logger.isDebugEnabled()) {
            logger.debug("Acquisition denied: permits={} exceeds capacity {}, can never be acquired", permits, capacity);
        }
    }

    /**
     * 尝试立即发放指定数量的许可。默认经 {@link #reserve(int)}
     * 调用时已持有实例锁；覆写 reserve 去除本地锁的子类
     * 需自行保证本方法的线程安全。
     *
     * @param permits 已校验的许可数，满足 {@code 1 <= permits <= capacity}
     * @return 发放成功返回 {@code 0}；否则返回重试前建议等待的
     *         纳秒数估计值（正数）
     */
    protected abstract long tryReserve(int permits);

    /**
     * 校验许可数必须为正数，供子类复用。
     *
     * @param permits 待校验的许可数
     */
    protected static void checkPermits(int permits) {
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive: " + permits);
        }
    }
}