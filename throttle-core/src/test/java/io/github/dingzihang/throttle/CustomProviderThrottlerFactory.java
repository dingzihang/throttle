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

/**
 * 测试用 SPI 工厂：注册自定义提供者 {@code test-store} 下的
 * {@code always-pass} 算法，用于验证（提供者，算法）二维发现机制
 * 与维度隔离（同名算法在 memory 提供者下不可见）。
 */
public final class CustomProviderThrottlerFactory implements ThrottlerFactory {

    @Override
    public String provider() {
        return "test-store";
    }

    @Override
    public boolean supports(String algorithm) {
        return "always-pass".equals(algorithm);
    }

    @Override
    public Throttler create(String algorithm, ThrottleConfig config, String key) {
        return new AlwaysPassThrottlerFactory.AlwaysPassThrottler();
    }
}