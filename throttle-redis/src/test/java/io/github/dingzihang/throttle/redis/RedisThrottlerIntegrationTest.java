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

import io.github.dingzihang.throttle.Throttle;
import io.github.dingzihang.throttle.ThrottleAlgorithm;
import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.ImagePullPolicy;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 真实 Redis 集成测试（Testcontainers 拉起 redis:7-alpine）。
 *
 * <p>验证分布式语义的核心命题：同一键的额度在多个节流器实例
 * （模拟多个应用节点）之间共享，且并发下不超发。
 * Docker 不可用时整类跳过，不影响纯单元测试。
 */
class RedisThrottlerIntegrationTest {

    private static GenericContainer<?> redis;
    private static RedisClient client;
    private static StatefulRedisConnection<String, String> connection;
    private static LettuceRedisScriptExecutor executor;

    @BeforeAll
    static void startRedis() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker 不可用，跳过 Redis 集成测试");
        DockerImageName image = DockerImageName.parse("redis:7.2");
        // 本地已有镜像时直接使用，避免访问 Docker Hub 卡死；CI 无缓存时正常拉取
        redis = new GenericContainer<>(image)
                .withExposedPorts(6379)
                .withImagePullPolicy(new LocalFirstPullPolicy());
        redis.start();
        client = RedisClient.create(RedisURI.create(redis.getHost(), redis.getFirstMappedPort()));
        connection = client.connect();
        executor = new LettuceRedisScriptExecutor(connection);
    }

    /**
     * 本地镜像优先的拉取策略：本地存在则直接返回，不存在才走远端拉取。
     */
    private static final class LocalFirstPullPolicy implements ImagePullPolicy {

        @Override
        public boolean shouldPull(DockerImageName image) {
            try {
                DockerClientFactory.instance().client().inspectImageCmd(image.asCanonicalNameString()).exec();
                return false;
            } catch (RuntimeException e) {
                return true;
            }
        }
    }

    @AfterAll
    static void stopRedis() {
        if (connection != null) {
            connection.close();
        }
        if (client != null) {
            client.shutdown();
        }
        if (redis != null) {
            redis.stop();
        }
    }

    @AfterEach
    void resetGlobalConfig() {
        RedisThrottlers.reset();
    }

    /** 每个用例独立的键，避免相互干扰。 */
    private static String newKey() {
        return "throttle:it:" + UUID.randomUUID();
    }

    private static RedisThrottler throttler(ThrottleAlgorithm algorithm, long limit, Duration period, String key) {
        return RedisThrottler.builder()
                .algorithm(algorithm)
                .limit(limit)
                .period(period)
                .key(key)
                .executor(executor)
                .build();
    }

    @Test
    void tokenBucketSharesQuotaAcrossInstances() {
        String key = newKey();
        // 长周期排除补充干扰：两个实例模拟两个节点，共享 5 个许可
        RedisThrottler nodeA = throttler(ThrottleAlgorithm.TOKEN_BUCKET, 5, Duration.ofHours(1), key);
        RedisThrottler nodeB = throttler(ThrottleAlgorithm.TOKEN_BUCKET, 5, Duration.ofHours(1), key);

        int granted = 0;
        for (int i = 0; i < 10; i++) {
            if ((i % 2 == 0 ? nodeA : nodeB).tryAcquire()) {
                granted++;
            }
        }
        assertEquals(5, granted);
    }

    @Test
    void tokenBucketRefillsOverTime() throws InterruptedException {
        String key = newKey();
        RedisThrottler throttler = throttler(ThrottleAlgorithm.TOKEN_BUCKET, 10, Duration.ofMillis(200), key);

        for (int i = 0; i < 10; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());

        Thread.sleep(300);
        assertTrue(throttler.tryAcquire());
    }

    @Test
    void leakyBucketStartsEmptyAndRejectsOverflow() {
        String key = newKey();
        RedisThrottler throttler = throttler(ThrottleAlgorithm.LEAKY_BUCKET, 5, Duration.ofHours(1), key);

        for (int i = 0; i < 5; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());
    }

    @Test
    void fixedWindowResetsAfterPeriod() throws InterruptedException {
        String key = newKey();
        RedisThrottler throttler = throttler(ThrottleAlgorithm.FIXED_WINDOW, 3, Duration.ofMillis(300), key);

        for (int i = 0; i < 3; i++) {
            assertTrue(throttler.tryAcquire());
        }
        assertFalse(throttler.tryAcquire());

        Thread.sleep(400);
        assertTrue(throttler.tryAcquire());
    }

    @Test
    void slidingWindowSharesQuotaAcrossInstances() {
        String key = newKey();
        RedisThrottler nodeA = throttler(ThrottleAlgorithm.SLIDING_WINDOW, 5, Duration.ofHours(1), key);
        RedisThrottler nodeB = throttler(ThrottleAlgorithm.SLIDING_WINDOW, 5, Duration.ofHours(1), key);

        int granted = 0;
        for (int i = 0; i < 10; i++) {
            if ((i % 2 == 0 ? nodeA : nodeB).tryAcquire()) {
                granted++;
            }
        }
        assertEquals(5, granted);
    }

    @Test
    void differentKeysAreIsolated() {
        RedisThrottler a = throttler(ThrottleAlgorithm.FIXED_WINDOW, 1, Duration.ofHours(1), newKey());
        RedisThrottler b = throttler(ThrottleAlgorithm.FIXED_WINDOW, 1, Duration.ofHours(1), newKey());

        assertTrue(a.tryAcquire());
        assertTrue(b.tryAcquire());
        assertFalse(a.tryAcquire());
    }

    @Test
    void stateKeysCarryTtlForIdleCleanup() {
        String key = newKey();
        RedisThrottler throttler = throttler(ThrottleAlgorithm.TOKEN_BUCKET, 10, Duration.ofSeconds(1), key);

        assertTrue(throttler.tryAcquire());
        Long pttl = connection.sync().pttl(key);
        assertTrue(pttl != null && pttl > 0, "状态键应带 TTL，实际: " + pttl);
    }

    @Test
    void spiPathThroughCoreFactory() {
        RedisThrottlers.configure(executor);
        ThrottleConfig config = ThrottleConfig.builder()
                .limit(2)
                .period(Duration.ofHours(1))
                .build();

        // 核心工厂按（提供者，算法）发现 Redis 实现，键透传为带前缀的 Redis 键
        Throttler throttler = Throttle.create("redis", "token-bucket", config, "it-spi");
        assertTrue(throttler.tryAcquire());
        assertTrue(throttler.tryAcquire());
        assertFalse(throttler.tryAcquire());
        assertTrue(connection.sync().exists("throttle:it-spi") > 0);
    }

    @Test
    void concurrentAcquireNeverExceedsLimit() throws InterruptedException {
        String key = newKey();
        int threads = 8;
        int attemptsPerThread = 50;
        RedisThrottler throttler = throttler(ThrottleAlgorithm.TOKEN_BUCKET, 100, Duration.ofHours(1), key);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger granted = new AtomicInteger();
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < attemptsPerThread; i++) {
                        if (throttler.tryAcquire()) {
                            granted.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS));
        pool.shutdown();

        // Lua 原子执行保证并发下精确发放 100 个许可，不超发
        assertEquals(100, granted.get());
    }
}