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

/**
 * Lua 脚本原子执行器：把"脚本 + 键 + 参数"交给 Redis 原子执行，
 * 返回脚本的整数结果（{@code 0} = 发放成功，正数 = 建议等待纳秒数）。
 *
 * <p>这是提供者侧的扩展点：默认实现基于 Lettuce，用户也可以提供
 * 自己的实现（例如 Jedis、Redisson 或带监控装饰的执行器），
 * 只要保证脚本在 Redis 服务端原子执行即可。
 *
 * @author dingzihang
 * @since 0.1.0
 */
@FunctionalInterface
public interface RedisScriptExecutor {

    /**
     * 原子执行限流脚本。
     *
     * @param script Lua 脚本文本
     * @param key 限流键（脚本中的 {@code KEYS[1]}）
     * @param args 脚本参数（对应 {@code ARGV[1..n]}，均为十进制整数字符串）
     * @return 脚本返回的整数：{@code 0} 表示发放成功，正数表示建议等待纳秒数
     */
    long execute(String script, String key, String... args);
}