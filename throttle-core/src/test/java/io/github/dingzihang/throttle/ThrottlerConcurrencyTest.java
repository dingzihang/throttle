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
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThrottlerConcurrencyTest {

    @Test
    @Timeout(30)
    @DisplayName("并发 tryAcquire 发放量不超过突发容量+补充量")
    void concurrentTryAcquireRespectsLimit() throws Exception {
        int threads = 8;
        int attemptsPerThread = 500;
        Throttler throttler = Throttle.tokenBucket(1000, Duration.ofSeconds(1));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch startGate = new CountDownLatch(1);
            AtomicInteger granted = new AtomicInteger();
            long start = System.nanoTime();
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    await(startGate);
                    for (int i = 0; i < attemptsPerThread; i++) {
                        if (throttler.tryAcquire()) {
                            granted.incrementAndGet();
                        }
                    }
                }));
            }
            startGate.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

            // 初始突发 1000 个，外加每毫秒至多补充 1 个
            assertTrue(granted.get() >= 1000, "初始突发应全部发放，实际=" + granted.get());
            assertTrue(granted.get() <= 1000 + elapsedMillis + 10,
                    "发放量 " + granted.get() + " 超过 " + elapsedMillis + "ms 内的突发+补充上限");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(30)
    @DisplayName("并发阻塞获取按配置速率发放全部请求")
    void concurrentBlockingAcquirePacesRequests() throws Exception {
        int threads = 4;
        int acquiresPerThread = 25;
        // 每 100ms 发放 10 个；扣除初始突发后 100 个请求至少耗时约 900ms
        Throttler throttler = Throttle.fixedWindow(10, Duration.ofMillis(100));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch startGate = new CountDownLatch(1);
            AtomicInteger acquired = new AtomicInteger();
            long start = System.nanoTime();
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    await(startGate);
                    for (int i = 0; i < acquiresPerThread; i++) {
                        try {
                            throttler.acquire();
                            acquired.incrementAndGet();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }));
            }
            startGate.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

            assertEquals(threads * acquiresPerThread, acquired.get());
            assertTrue(elapsedMillis >= 800,
                    "按 10/100ms 发放 100 个请求应耗时 >= 800ms，实际=" + elapsedMillis + "ms");
        } finally {
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}