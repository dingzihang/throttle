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
package io.github.dingzihang.throttle.samples;

import io.github.dingzihang.throttle.Throttle;
import io.github.dingzihang.throttle.ThrottleAlgorithm;
import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.redis.LettuceRedisScriptExecutor;
import io.github.dingzihang.throttle.redis.RedisThrottlers;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;

import java.time.Duration;

/**
 * Redis 分布式限流示例：需要一个可访问的 Redis 实例。
 *
 * <p>运行方式：{@code RedisSamples [redis://host:port]}，缺省连接
 * {@code redis://localhost:6379}。可用 Docker 快速起一个：
 * {@code docker run -d -p 6379:6379 redis:7.2}。
 *
 * <p>演示内容：两个"应用节点"共享同一份全局额度（单机内存版做不到）、
 * 按资源键隔离额度、SPI 算法名用法。
 *
 * @author dingzihang
 */
public final class RedisSamples {

    /** 演示用资源键（运行前会清理，保证可重复执行）。 */
    private static final String SHARED_KEY = "samples:shared";
    private static final String USER_KEY_PREFIX = "samples:user:";

    private RedisSamples() {
    }

    /**
     * 示例入口。
     *
     * @param args 可选的 Redis URI，缺省 redis://localhost:6379
     */
    public static void main(String[] args) {
        String uri = args.length > 0 ? args[0] : "redis://localhost:6379";
        RedisClient client = RedisClient.create(uri);
        try (StatefulRedisConnection<String, String> connection = client.connect()) {
            // 第一步：启动时配置一次执行器（SPI 工厂随后即可工作）
            RedisThrottlers.configure(new LettuceRedisScriptExecutor(connection));
            // 清理上次运行遗留的演示键，保证示例可重复执行
            connection.sync().del("throttle:" + SHARED_KEY,
                    "throttle:" + USER_KEY_PREFIX + "alice", "throttle:" + USER_KEY_PREFIX + "bob");

            sharedQuotaAcrossNodes();
            perResourceIsolation();
        } catch (RuntimeException e) {
            System.err.println("无法连接 Redis（" + uri + "）：" + e.getMessage());
            System.err.println("请先启动 Redis，例如：docker run -d -p 6379:6379 redis:7.2");
        } finally {
            client.shutdown();
        }
    }

    /** 两个独立限流器实例（模拟两个应用节点）共享 5 次/小时的全局额度。 */
    private static void sharedQuotaAcrossNodes() {
        System.out.println("=== 跨节点共享额度（redis 提供者 + token-bucket，5 次/小时）===");
        ThrottleConfig config = ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
                .limit(5)
                .period(Duration.ofHours(1))
                .build();
        // 两个实例互不相识，但指向同一个 Redis 键 → 额度全局共享
        Throttler nodeA = Throttle.create("redis", "token-bucket", config, SHARED_KEY);
        Throttler nodeB = Throttle.create("redis", "token-bucket", config, SHARED_KEY);

        int granted = 0;
        for (int i = 0; i < 10; i++) {
            Throttler node = (i % 2 == 0) ? nodeA : nodeB;
            if (node.tryAcquire()) {
                granted++;
            }
        }
        System.out.println("两节点交替发起 10 次请求，合计通过 " + granted + " 次（全局额度 5，不超发）");
        System.out.println();
    }

    /** 不同资源键各自独立计额。 */
    private static void perResourceIsolation() {
        System.out.println("=== 按资源键隔离（每用户 2 次/小时）===");
        ThrottleConfig config = ThrottleConfig.builder()
                .algorithm(ThrottleAlgorithm.FIXED_WINDOW)
                .limit(2)
                .period(Duration.ofHours(1))
                .build();
        Throttler alice = Throttle.create("redis", "fixed-window", config, USER_KEY_PREFIX + "alice");
        Throttler bob = Throttle.create("redis", "fixed-window", config, USER_KEY_PREFIX + "bob");

        System.out.println("alice 第 1 次：" + alice.tryAcquire());
        System.out.println("alice 第 2 次：" + alice.tryAcquire());
        System.out.println("alice 第 3 次：" + alice.tryAcquire() + "（额度耗尽）");
        System.out.println("bob   第 1 次：" + bob.tryAcquire() + "（不受 alice 影响）");
    }
}