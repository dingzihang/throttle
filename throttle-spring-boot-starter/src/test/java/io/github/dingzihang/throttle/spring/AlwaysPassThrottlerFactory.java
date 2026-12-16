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
package io.github.dingzihang.throttle.spring;

import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;

import java.time.Duration;

/**
 * 测试用 SPI 工厂：在 memory 提供者下注册名为 {@code starter-test-always-pass}
 * 的自定义算法，返回永远放行的节流器，用于验证注解路径复用核心库的
 * ServiceLoader 机制。通过测试资源目录下的 META-INF/services 文件注册。
 */
public final class AlwaysPassThrottlerFactory implements ThrottlerFactory {

    @Override
    public String provider() {
        return PROVIDER_MEMORY;
    }

    @Override
    public boolean supports(String algorithm) {
        return "starter-test-always-pass".equals(algorithm);
    }

    @Override
    public Throttler create(String algorithm, ThrottleConfig config, String key) {
        return new AlwaysPassThrottler();
    }

    /**
     * 永远放行的节流器，仅用于测试。
     */
    static final class AlwaysPassThrottler implements Throttler {

        @Override
        public boolean tryAcquire() {
            return true;
        }

        @Override
        public boolean tryAcquire(int permits) {
            return true;
        }

        @Override
        public boolean tryAcquire(int permits, Duration timeout) {
            return true;
        }

        @Override
        public void acquire() {
            // 永远放行，无需等待
        }

        @Override
        public void acquire(int permits) {
            // 永远放行，无需等待
        }
    }
}