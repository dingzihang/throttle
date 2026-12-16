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

import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisCommandInterruptedException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 基于 Lettuce 的默认脚本执行器，内置 SHA 缓存优化：
 * 首次执行前 {@code SCRIPT LOAD} 得到摘要并缓存，后续调用走
 * {@code EVALSHA} 仅传输 40 字符摘要，避免每次限流都发送完整脚本文本。
 *
 * <p>服务端脚本缓存被清空（重启、{@code SCRIPT FLUSH}）时，
 * {@code EVALSHA} 报 NOSCRIPT，自动回退 {@code EVAL}；
 * {@code EVAL} 本身会把脚本重新载入服务端缓存，后续调用无需重新 LOAD。
 * SHA 是脚本文本的 SHA-1 摘要，恒定不变，本地缓存无需失效。
 *
 * <p><b>超时与失败策略</b>：{@link FailurePolicy} 在命令抛异常之后才生效，
 * 降级时延等于命令超时。单参构造器沿用连接自身的超时配置
 * （Lettuce 默认 60 秒，Redis 故障时会长时间阻塞业务线程）；
 * 推荐使用 {@link #LettuceRedisScriptExecutor(StatefulRedisConnection, Duration)}
 * 指定短超时（如 100–500ms），走异步 API 按命令限时，超时立即抛出
 * {@link RedisCommandTimeoutException} 交由失败策略降级，
 * 降级时延与连接配置解耦。注意：超时取消不保证服务端停止执行，
 * 脚本可能已扣减额度，属于失败策略语义内的可接受偏差。
 *
 * <p>Lettuce 连接本身线程安全，本类可全局共享一个实例。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public final class LettuceRedisScriptExecutor implements RedisScriptExecutor {

    private final StatefulRedisConnection<String, String> connection;

    /** 命令级超时；{@code null} 表示沿用连接自身的超时配置（同步 API）。 */
    private final Duration commandTimeout;

    /** 脚本文本到 SHA 摘要的缓存：每段脚本仅首次承担一次 SCRIPT LOAD 往返。 */
    private final ConcurrentMap<String, String> shaCache = new ConcurrentHashMap<>();

    /**
     * 包装一个 Lettuce 连接，命令超时沿用连接自身配置。
     *
     * <p>注意：Lettuce 默认命令超时为 60 秒，Redis 故障时失败策略
     * 要等超时后才生效；对可用性敏感的场景请改用带超时的构造器。
     *
     * @param connection 字符串编解码的 Redis 连接，不可为 {@code null}，
     *                   生命周期由调用方管理
     */
    public LettuceRedisScriptExecutor(StatefulRedisConnection<String, String> connection) {
        this(connection, null);
    }

    /**
     * 包装一个 Lettuce 连接并指定命令级超时：走异步 API 按命令限时，
     * 超时立即抛出 {@link RedisCommandTimeoutException}，使失败策略的
     * 降级时延与连接自身的超时配置解耦（推荐 100–500ms）。
     *
     * @param connection 字符串编解码的 Redis 连接，不可为 {@code null}，
     *                   生命周期由调用方管理
     * @param commandTimeout 命令级超时，{@code null} 表示沿用连接自身配置；
     *                       非 {@code null} 时必须为正
     * @throws IllegalArgumentException 当 {@code commandTimeout} 非正时
     */
    public LettuceRedisScriptExecutor(StatefulRedisConnection<String, String> connection, Duration commandTimeout) {
        this.connection = Objects.requireNonNull(connection, "connection");
        if (commandTimeout != null && (commandTimeout.isZero() || commandTimeout.isNegative())) {
            throw new IllegalArgumentException("commandTimeout must be positive: " + commandTimeout);
        }
        this.commandTimeout = commandTimeout;
    }

    @Override
    public long execute(String script, String key, String... args) {
        // 锁外加载：ConcurrentHashMap 的映射函数持有 bin 锁，不得在其中
        // 执行阻塞网络往返；并发首次访问允许重复 LOAD 一次（幂等无害）
        String sha = shaCache.get(script);
        if (sha == null) {
            sha = scriptLoad(script);
            String existing = shaCache.putIfAbsent(script, sha);
            if (existing != null) {
                sha = existing;
            }
        }
        Long result;
        try {
            result = evalsha(sha, key, args);
        } catch (RedisNoScriptException e) {
            // 服务端脚本缓存已清空：回退 EVAL（其本身会重新缓存脚本，
            // 同一 SHA 的后续 EVALSHA 直接恢复，无需重新 LOAD）
            result = eval(script, key, args);
        }
        if (result == null) {
            throw new IllegalStateException("throttle script returned no integer result");
        }
        return result;
    }

    /** 加载脚本取得 SHA：未配置命令超时走同步 API，否则走异步限时。 */
    private String scriptLoad(String script) {
        if (commandTimeout == null) {
            return connection.sync().scriptLoad(script);
        }
        return await(connection.async().scriptLoad(script));
    }

    /** 按 SHA 执行脚本：未配置命令超时走同步 API，否则走异步限时。 */
    private Long evalsha(String sha, String key, String[] args) {
        if (commandTimeout == null) {
            return connection.sync().evalsha(sha, ScriptOutputType.INTEGER, new String[]{key}, args);
        }
        return await(connection.async().evalsha(sha, ScriptOutputType.INTEGER, new String[]{key}, args));
    }

    /** NOSCRIPT 回退的 EVAL：未配置命令超时走同步 API，否则走异步限时。 */
    private Long eval(String script, String key, String[] args) {
        if (commandTimeout == null) {
            return connection.sync().eval(script, ScriptOutputType.INTEGER, new String[]{key}, args);
        }
        return await(connection.async().eval(script, ScriptOutputType.INTEGER, new String[]{key}, args));
    }

    /**
     * 按配置的命令超时等待异步结果：超时取消命令并抛出
     * {@link RedisCommandTimeoutException}；中断恢复中断标记并抛出
     * {@link RedisCommandInterruptedException}；执行异常解包还原为
     * Lettuce 原生运行时异常（保留 NOSCRIPT 回退语义），
     * 三者均为 {@link RuntimeException}，交由失败策略统一处理。
     */
    private <T> T await(RedisFuture<T> future) {
        try {
            return future.get(Math.max(1L, commandTimeout.toMillis()), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RedisCommandInterruptedException(e);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new RedisCommandTimeoutException("Throttle script timed out after " + commandTimeout);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new RedisCommandExecutionException(cause);
        }
    }
}