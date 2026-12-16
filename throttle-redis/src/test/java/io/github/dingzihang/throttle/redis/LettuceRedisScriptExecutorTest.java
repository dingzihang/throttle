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

import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link LettuceRedisScriptExecutor} 单元测试：用动态代理伪造 Lettuce 连接，
 * 验证 SHA 缓存（SCRIPT LOAD 仅一次）、NOSCRIPT 回退 EVAL 与恢复、
 * 结果契约，以及命令级超时（异步路径）的限时与异常语义，不依赖真实 Redis。
 */
class LettuceRedisScriptExecutorTest {

    /** 记录命令序列并按预设行为应答的 Fake Redis。 */
    private static final class FakeRedis implements InvocationHandler {

        private final List<String> commands = new ArrayList<>();
        private boolean noScriptOnNextEvalsha;
        private Long result = 0L;
        /** 当前是否处于异步 API 路径（由 sync/async 调用切换）。 */
        private boolean async;
        /** 模拟永不完成的命令：限时等待必超时。 */
        private boolean pendingCommands;

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "sync":
                    async = false;
                    return newProxy(RedisCommands.class, this);
                case "async":
                    async = true;
                    return newProxy(RedisAsyncCommands.class, this);
                case "scriptLoad":
                    commands.add("load");
                    String sha = "sha-" + args[0].hashCode();
                    return async ? future(sha, null, pendingCommands) : sha;
                case "evalsha":
                    commands.add("evalsha");
                    if (noScriptOnNextEvalsha) {
                        noScriptOnNextEvalsha = false;
                        RedisNoScriptException error = new RedisNoScriptException("NOSCRIPT No matching script");
                        if (async) {
                            return future(null, error, pendingCommands);
                        }
                        throw error;
                    }
                    return async ? future(result, null, pendingCommands) : result;
                case "eval":
                    commands.add("eval");
                    return async ? future(result, null, pendingCommands) : result;
                case "toString":
                    return "FakeRedis";
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        }
    }

    @Test
    void loadsOnceThenUsesEvalsha() {
        FakeRedis redis = new FakeRedis();
        LettuceRedisScriptExecutor executor = executor(redis);
        assertEquals(0L, executor.execute("return 0", "k"));
        assertEquals(0L, executor.execute("return 0", "k"));
        // SCRIPT LOAD 仅首次一次，后续全部走 EVALSHA
        assertEquals(Arrays.asList("load", "evalsha", "evalsha"), redis.commands);
    }

    @Test
    void distinctScriptsLoadedSeparately() {
        FakeRedis redis = new FakeRedis();
        LettuceRedisScriptExecutor executor = executor(redis);
        executor.execute("return 0", "k");
        executor.execute("return 1", "k");
        assertEquals(Arrays.asList("load", "evalsha", "load", "evalsha"), redis.commands);
    }

    @Test
    void noscriptFallsBackToEvalAndRecovers() {
        FakeRedis redis = new FakeRedis();
        redis.noScriptOnNextEvalsha = true;
        LettuceRedisScriptExecutor executor = executor(redis);
        assertEquals(0L, executor.execute("return 0", "k"));
        // EVAL 已把脚本重新载入服务端缓存：第二次直接 EVALSHA，无需重新 LOAD
        assertEquals(0L, executor.execute("return 0", "k"));
        assertEquals(Arrays.asList("load", "evalsha", "eval", "evalsha"), redis.commands);
    }

    @Test
    void positiveResultPassedThrough() {
        FakeRedis redis = new FakeRedis();
        redis.result = 5_000_000L;
        assertEquals(5_000_000L, executor(redis).execute("return 5000000", "k"));
    }

    @Test
    void nullResultRejected() {
        FakeRedis redis = new FakeRedis();
        redis.result = null;
        LettuceRedisScriptExecutor executor = executor(redis);
        assertThrows(IllegalStateException.class, () -> executor.execute("return nil", "k"));
    }

    @Test
    void nonPositiveCommandTimeoutRejected() {
        StatefulRedisConnection<String, String> connection = newProxy(StatefulRedisConnection.class, new FakeRedis());
        assertThrows(IllegalArgumentException.class,
                () -> new LettuceRedisScriptExecutor(connection, Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new LettuceRedisScriptExecutor(connection, Duration.ofMillis(-1)));
    }

    @Test
    void asyncModeLoadsOnceThenUsesEvalsha() {
        FakeRedis redis = new FakeRedis();
        LettuceRedisScriptExecutor executor = timedExecutor(redis);
        assertEquals(0L, executor.execute("return 0", "k"));
        assertEquals(0L, executor.execute("return 0", "k"));
        // 异步路径同样仅首次 SCRIPT LOAD，后续全部 EVALSHA
        assertEquals(Arrays.asList("load", "evalsha", "evalsha"), redis.commands);
    }

    @Test
    void asyncNoscriptFallsBackToEval() {
        FakeRedis redis = new FakeRedis();
        redis.noScriptOnNextEvalsha = true;
        LettuceRedisScriptExecutor executor = timedExecutor(redis);
        // 异步异常经 ExecutionException 解包后仍须命中 NOSCRIPT 回退
        assertEquals(0L, executor.execute("return 0", "k"));
        assertEquals(Arrays.asList("load", "evalsha", "eval"), redis.commands);
    }

    @Test
    void commandTimeoutTriggersTimeoutException() {
        FakeRedis redis = new FakeRedis();
        redis.pendingCommands = true;
        LettuceRedisScriptExecutor executor =
                new LettuceRedisScriptExecutor(newProxy(StatefulRedisConnection.class, redis), Duration.ofMillis(50));
        // 命令永不完成：限时等待到期即抛超时异常，交由失败策略降级
        assertThrows(RedisCommandTimeoutException.class, () -> executor.execute("return 0", "k"));
    }

    private static LettuceRedisScriptExecutor executor(FakeRedis redis) {
        return new LettuceRedisScriptExecutor(newProxy(StatefulRedisConnection.class, redis));
    }

    private static LettuceRedisScriptExecutor timedExecutor(FakeRedis redis) {
        return new LettuceRedisScriptExecutor(newProxy(StatefulRedisConnection.class, redis), Duration.ofSeconds(1));
    }

    /** 构造只实现等待/取消语义的 Fake RedisFuture，其余方法不参与测试路径。 */
    @SuppressWarnings("unchecked")
    private static <T> RedisFuture<T> future(T value, RuntimeException error, boolean pending) {
        return (RedisFuture<T>) newProxy(RedisFuture.class, (proxy, method, args) -> {
            switch (method.getName()) {
                case "get":
                    if (pending) {
                        throw new TimeoutException("command never completes");
                    }
                    if (error != null) {
                        throw new ExecutionException(error);
                    }
                    return value;
                case "cancel":
                    return true;
                case "toString":
                    return "FakeFuture";
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T newProxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }
}