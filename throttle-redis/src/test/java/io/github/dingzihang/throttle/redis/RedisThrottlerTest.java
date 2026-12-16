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
package io.github.dingzihang.throttle.redis;

import io.github.dingzihang.throttle.ThrottleAlgorithm;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link RedisThrottler} 单元测试：用 Fake 执行器验证参数组装、
 * 返回值契约与失败策略，不依赖真实 Redis。
 */
class RedisThrottlerTest {

    /** 记录调用并按预设结果应答的 Fake 执行器。 */
    private static final class RecordingExecutor implements RedisScriptExecutor {

        private final List<String[]> calls = new ArrayList<>();
        private final List<String> keys = new ArrayList<>();
        private long result;
        private RuntimeException error;

        @Override
        public long execute(String script, String key, String... args) {
            if (error != null) {
                throw error;
            }
            keys.add(key);
            calls.add(args);
            return result;
        }
    }

    private static RedisThrottler.Builder baseBuilder(ThrottleAlgorithm algorithm, RecordingExecutor executor) {
        return RedisThrottler.builder()
                .algorithm(algorithm)
                .limit(100)
                .period(Duration.ofSeconds(1))
                .key("throttle:test")
                .executor(executor);
    }

    @Test
    void builderRejectsMissingOrInvalidValues() {
        RecordingExecutor executor = new RecordingExecutor();
        assertThrows(NullPointerException.class, () -> RedisThrottler.builder().build());
        assertThrows(IllegalArgumentException.class,
                () -> baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor).limit(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor).period(Duration.ZERO).build());
        assertThrows(IllegalArgumentException.class,
                () -> baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor).key("").build());
        assertThrows(IllegalArgumentException.class,
                () -> baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor).burstCapacity(0).build());
    }

    @Test
    void tokenBucketArgsCarryBurstCapacity() {
        RecordingExecutor executor = new RecordingExecutor();
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor)
                .burstCapacity(200)
                .build();

        assertTrue(throttler.tryAcquire(3));
        assertEquals("throttle:test", executor.keys.get(0));
        // limit, period(微秒), burstCapacity, permits
        assertArrayEquals(new String[]{"100", "1000000", "200", "3"}, executor.calls.get(0));
    }

    @Test
    void leakyBucketDefaultsBurstToLimit() {
        RecordingExecutor executor = new RecordingExecutor();
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.LEAKY_BUCKET, executor).build();

        assertTrue(throttler.tryAcquire());
        assertArrayEquals(new String[]{"100", "1000000", "100", "1"}, executor.calls.get(0));
    }

    @Test
    void fixedWindowArgsHaveNoCapacity() {
        RecordingExecutor executor = new RecordingExecutor();
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.FIXED_WINDOW, executor).build();

        assertTrue(throttler.tryAcquire(2));
        // limit, period(微秒), permits
        assertArrayEquals(new String[]{"100", "1000000", "2"}, executor.calls.get(0));
    }

    @Test
    void slidingWindowArgsCarryBucketCount() {
        RecordingExecutor executor = new RecordingExecutor();
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.SLIDING_WINDOW, executor).build();

        assertTrue(throttler.tryAcquire());
        // limit, period(微秒), permits, buckets
        assertArrayEquals(new String[]{"100", "1000000", "1", "10"}, executor.calls.get(0));
    }

    @Test
    void positiveScriptResultMeansRejection() {
        RecordingExecutor executor = new RecordingExecutor();
        executor.result = 5_000_000L; // 建议等待 5ms
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor).build();

        assertFalse(throttler.tryAcquire());
        // 限时获取在超时预算内拿不到许可应返回 false
        assertFalse(throttler.tryAcquire(1, Duration.ofMillis(1)));
    }

    @Test
    void permitsExceedingCapacityFailFastWithoutRedisCall() {
        RecordingExecutor executor = new RecordingExecutor();
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor)
                .burstCapacity(5)
                .build();

        assertFalse(throttler.tryAcquire(6));
        assertTrue(executor.calls.isEmpty());
    }

    @Test
    void failOpenTreatsRedisErrorAsSuccess() {
        RecordingExecutor executor = new RecordingExecutor();
        executor.error = new IllegalStateException("connection lost");
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor)
                .failurePolicy(FailurePolicy.FAIL_OPEN)
                .build();

        assertTrue(throttler.tryAcquire());
    }

    @Test
    void failClosedTreatsRedisErrorAsRejection() {
        RecordingExecutor executor = new RecordingExecutor();
        executor.error = new IllegalStateException("connection lost");
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.TOKEN_BUCKET, executor)
                .failurePolicy(FailurePolicy.FAIL_CLOSED)
                .build();

        assertFalse(throttler.tryAcquire());
        assertFalse(throttler.tryAcquire(1, Duration.ofMillis(50)));
    }

    @Test
    void acquireRetriesUntilScriptGrants() throws InterruptedException {
        // 第一次拒绝（等待提示 1ms），第二次放行
        RedisScriptExecutor flaky = new RedisScriptExecutor() {
            private int calls;

            @Override
            public long execute(String script, String key, String... args) {
                return calls++ == 0 ? 1_000_000L : 0L;
            }
        };
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.FIXED_WINDOW, new RecordingExecutor())
                .executor(flaky)
                .build();

        throttler.acquire();
    }

    @Test
    void subMillisecondPeriodIsFlooredToOneMicrosecond() {
        RecordingExecutor executor = new RecordingExecutor();
        RedisThrottler throttler = baseBuilder(ThrottleAlgorithm.FIXED_WINDOW, executor)
                .period(Duration.ofNanos(500))
                .build();

        assertTrue(throttler.tryAcquire());
        assertEquals("1", executor.calls.get(0)[1]);
    }

    @Test
    void allFourAlgorithmsLoadTheirScript() {
        // 脚本资源缺失会在类初始化时抛异常；此处确认四种算法均可构建
        RecordingExecutor executor = new RecordingExecutor();
        List<ThrottleAlgorithm> algorithms = Arrays.asList(ThrottleAlgorithm.values());
        assertEquals(4, algorithms.size());
        for (ThrottleAlgorithm algorithm : algorithms) {
            assertTrue(baseBuilder(algorithm, executor).build().tryAcquire());
        }
        assertEquals(4, executor.calls.size());
    }
}