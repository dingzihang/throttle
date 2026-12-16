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
import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;

/**
 * Redis 提供者的 SPI 工厂：{@code provider()} 为 {@code "redis"}，
 * 支持全部四种内置算法名（纯算法名，不带提供者前缀）。
 *
 * <p>从 {@link RedisThrottlers} 读取全局配置，把限流键映射为带前缀的
 * Redis 键后委托 {@link RedisThrottler}；每种算法对应一段专用 Lua
 * 脚本，在 Redis 服务端单往返原子执行。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public final class RedisThrottlerFactory implements ThrottlerFactory {

    /** 本工厂的提供商标识。 */
    public static final String PROVIDER_REDIS = "redis";

    /** 未携带限流键时使用的默认资源名。 */
    private static final String DEFAULT_RESOURCE = "default";

    @Override
    public String provider() {
        return PROVIDER_REDIS;
    }

    @Override
    public boolean supports(String algorithm) {
        return resolve(algorithm) != null;
    }

    /**
     * 启动期就绪校验：全局执行器尚未通过 {@link RedisThrottlers#configure}
     * 配置时立即报错，使 starter 在应用启动阶段即发现漏配，
     * 而非拖到首个限流请求。仅检查配置存在性，不发起网络 I/O。
     */
    @Override
    public void checkReady() {
        RedisThrottlers.requireConfigured();
    }

    @Override
    public Throttler create(String algorithm, ThrottleConfig config, String key) {
        ThrottleAlgorithm resolved = resolve(algorithm);
        if (resolved == null) {
            throw new IllegalArgumentException("Unsupported algorithm for redis provider: " + algorithm);
        }
        RedisThrottlers.Configuration configuration = RedisThrottlers.requireConfigured();
        String resource = key == null || key.isEmpty() ? DEFAULT_RESOURCE : key;
        return RedisThrottler.builder()
                .algorithm(resolved)
                .limit(config.getLimit())
                .period(config.getPeriod())
                .burstCapacity(config.getBurstCapacity())
                .key(configuration.getKeyPrefix() + resource)
                .executor(configuration.getExecutor())
                .failurePolicy(configuration.getFailurePolicy())
                .build();
    }

    /** 按纯算法名匹配内置算法枚举，未命中返回 {@code null}。 */
    private static ThrottleAlgorithm resolve(String algorithm) {
        for (ThrottleAlgorithm candidate : ThrottleAlgorithm.values()) {
            if (candidate.getName().equals(algorithm)) {
                return candidate;
            }
        }
        return null;
    }
}