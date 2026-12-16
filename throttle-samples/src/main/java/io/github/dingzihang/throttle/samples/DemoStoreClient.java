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

import io.github.dingzihang.throttle.Ticker;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 模拟的“外部存储客户端”：按 key 持有固定窗口计数器。
 *
 * <p>真实场景中这里会是 Redis/Memcached/JDBC 等连接；示例用进程内
 * Map 代替，保证零外部依赖可运行。演示重点在注册方式：SPI 路径只能
 * 走无参构造，Bean 路径则可以把本客户端通过构造器注入工厂。
 *
 * <p>同一 key 即同一资源额度：不同 limit/period 的调用方若解析出
 * 相同 key，将共享同一窗口（与真实共享存储一致）；需要隔离时
 * 请在 key 中区分资源。
 *
 * @author dingzihang
 */
public final class DemoStoreClient {

    private final ConcurrentMap<String, Window> windows = new ConcurrentHashMap<>();

    /**
     * 固定窗口计数获取。
     *
     * @param key 限流 key
     * @param limit 窗口限额
     * @param period 窗口长度
     * @param ticker 时间源
     * @param permits 本次请求的许可数
     * @return 成功返回 0；否则返回距离窗口重置的纳秒数估计值
     */
    long tryAcquire(String key, long limit, Duration period, Ticker ticker, int permits) {
        Window window = windows.computeIfAbsent(key, k -> new Window());
        synchronized (window) {
            long now = ticker.read();
            long periodNanos = period.toNanos();
            if (!window.initialized || now - window.startNanos >= periodNanos) {
                window.initialized = true;
                window.startNanos = now;
                window.count = 0;
            }
            if (window.count + permits <= limit) {
                window.count += permits;
                return 0L;
            }
            return periodNanos - (now - window.startNanos);
        }
    }

    /** 单 key 的窗口状态，访问时持有实例锁。 */
    private static final class Window {

        private boolean initialized;

        private long startNanos;

        private long count;
    }
}