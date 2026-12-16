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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

/**
 * SPI 路径的全局配置入口。
 *
 * <p>SPI 工厂由 {@link java.util.ServiceLoader} 以无参构造器实例化，
 * 无法通过构造参数注入 Redis 连接，因此采用"先配置、后发现"的模式
 * （与 Sentinel 数据源的初始化方式类似）：应用启动时调用一次
 * {@link #configure(RedisScriptExecutor)}，此后
 * {@code Throttle.create("redis", "token-bucket", config, key)} 与
 * starter 的 {@code throttle.algorithm=token-bucket} + {@code throttle.provider=redis}
 * 即可自动使用 Redis 分布式限流。
 *
 * <p>编程式路径（{@link RedisThrottler#builder()}）不依赖本类。
 *
 * <p>漏配保护：starter 启动时经 SPI 工厂的 {@code checkReady()} 钩子
 * 校验全局配置已就绪，{@code throttle.provider=redis} 但忘记调用
 * {@link #configure} 时应用启动即快速失败，而非拖到首个限流请求。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public final class RedisThrottlers {

    /** 装配日志：全局配置属启动期一次性事件，记 INFO 级。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(RedisThrottlers.class);

    /** 默认键前缀，避免与业务键冲突。 */
    public static final String DEFAULT_KEY_PREFIX = "throttle:";

    private static volatile Configuration configuration;

    private RedisThrottlers() {
    }

    /**
     * 以默认键前缀与失败放行策略配置全局执行器。
     *
     * @param executor 脚本执行器，不可为 {@code null}
     */
    public static void configure(RedisScriptExecutor executor) {
        configure(executor, DEFAULT_KEY_PREFIX, FailurePolicy.FAIL_OPEN);
    }

    /**
     * 配置全局执行器、键前缀与失败策略。重复调用以最后一次为准。
     *
     * @param executor 脚本执行器，不可为 {@code null}
     * @param keyPrefix Redis 键前缀，不可为 {@code null}（可为空串）
     * @param failurePolicy Redis 不可用时的失败策略，不可为 {@code null}
     */
    public static void configure(RedisScriptExecutor executor, String keyPrefix, FailurePolicy failurePolicy) {
        Objects.requireNonNull(executor, "executor");
        Objects.requireNonNull(keyPrefix, "keyPrefix");
        Objects.requireNonNull(failurePolicy, "failurePolicy");
        configuration = new Configuration(executor, keyPrefix, failurePolicy);
        LOGGER.info("throttle-redis configured: keyPrefix={}, failurePolicy={}", keyPrefix, failurePolicy);
    }

    /**
     * 清除全局配置，主要供测试隔离使用。
     */
    public static void reset() {
        configuration = null;
    }

    /**
     * 读取全局配置，未配置时抛出带指引的异常。
     */
    static Configuration requireConfigured() {
        Configuration current = configuration;
        if (current == null) {
            throw new IllegalStateException("throttle-redis is not configured; "
                    + "call RedisThrottlers.configure(executor) at application startup "
                    + "before using the redis provider");
        }
        return current;
    }

    /**
     * 全局配置快照，不可变。
     */
    static final class Configuration {

        private final RedisScriptExecutor executor;
        private final String keyPrefix;
        private final FailurePolicy failurePolicy;

        Configuration(RedisScriptExecutor executor, String keyPrefix, FailurePolicy failurePolicy) {
            this.executor = executor;
            this.keyPrefix = keyPrefix;
            this.failurePolicy = failurePolicy;
        }

        RedisScriptExecutor getExecutor() {
            return executor;
        }

        String getKeyPrefix() {
            return keyPrefix;
        }

        FailurePolicy getFailurePolicy() {
            return failurePolicy;
        }
    }
}