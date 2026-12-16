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
 * 测试用 SPI 工厂：故意在 memory 提供者下注册与内置算法冲突的名称
 * {@code token-bucket}，用于验证内置算法优先于 SPI 同名注册的查找规则。
 */
public final class ConflictingBuiltinFactory implements ThrottlerFactory {

    @Override
    public String provider() {
        return PROVIDER_MEMORY;
    }

    @Override
    public boolean supports(String algorithm) {
        return "token-bucket".equals(algorithm);
    }

    @Override
    public Throttler create(String algorithm, ThrottleConfig config, String key) {
        return new AlwaysPassThrottlerFactory.AlwaysPassThrottler();
    }
}