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

import java.time.Duration;

/**
 * 核心库编程式用法示例：直接运行 main 方法即可，无需任何外部服务。
 *
 * <p>演示内容：令牌桶突发与补充、四种算法行为对比、限时等待获取。
 *
 * @author dingzihang
 */
public final class CoreSamples {

    private CoreSamples() {
    }

    /**
     * 示例入口。
     *
     * @param args 命令行参数（未使用）
     * @throws InterruptedException 演示睡眠被中断时
     */
    public static void main(String[] args) throws InterruptedException {
        tokenBucketBurstAndRefill();
        algorithmComparison();
        boundedWaiting();
    }

    /** 令牌桶：初始满桶允许突发，耗尽后按速率补充。 */
    private static void tokenBucketBurstAndRefill() throws InterruptedException {
        System.out.println("=== 令牌桶：突发与补充（5 个/秒）===");
        Throttler throttler = Throttle.tokenBucket(5, Duration.ofSeconds(1));

        int granted = 0;
        for (int i = 0; i < 8; i++) {
            if (throttler.tryAcquire()) {
                granted++;
            }
        }
        System.out.println("瞬间发起 8 次请求，通过 " + granted + " 次（初始满桶容量 5）");

        Thread.sleep(1100);
        System.out.println("等待 1.1 秒后再试：" + (throttler.tryAcquire() ? "通过（令牌已补充）" : "拒绝"));
        System.out.println();
    }

    /** 四种算法在相同配置下的行为对比。 */
    private static void algorithmComparison() {
        System.out.println("=== 四种算法对比（限额 3，周期 1 小时，瞬间发起 6 次）===");
        for (ThrottleAlgorithm algorithm : ThrottleAlgorithm.values()) {
            ThrottleConfig config = ThrottleConfig.builder()
                    .algorithm(algorithm)
                    .limit(3)
                    .period(Duration.ofHours(1))
                    .build();
            Throttler throttler = Throttle.create(config);

            int granted = 0;
            for (int i = 0; i < 6; i++) {
                if (throttler.tryAcquire()) {
                    granted++;
                }
            }
            System.out.println(algorithm.getName() + "：通过 " + granted + " 次");
        }
        System.out.println("（令牌桶初始满桶、漏桶初始空桶，故起始行为不同）");
        System.out.println();
    }

    /** 限时等待：拿不到许可时最多等一段时间，而不是立即失败或无限阻塞。 */
    private static void boundedWaiting() {
        System.out.println("=== 限时等待获取 ===");
        Throttler throttler = Throttle.fixedWindow(1, Duration.ofMillis(300));

        System.out.println("第 1 次：" + throttler.tryAcquire());
        long start = System.nanoTime();
        boolean ok = throttler.tryAcquire(1, Duration.ofMillis(500));
        long costMillis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("第 2 次（最多等 500ms）：" + ok + "，实际耗时约 " + costMillis + "ms（等到窗口重置）");
    }
}