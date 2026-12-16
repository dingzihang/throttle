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
/**
 * 基于 Redis 的分布式限流实现。
 *
 * <p>四种内置算法（令牌桶、漏桶、固定窗口、滑动窗口计数）各对应
 * 一个 Lua 脚本，状态转移在 Redis 服务端原子执行，多节点共享额度；
 * 时钟取 Redis 服务器时间，规避应用节点时钟漂移。
 *
 * <p>两条使用路径：
 * <ul>
 *   <li>编程式：{@link io.github.dingzihang.throttle.redis.RedisThrottler#builder()}
 *       直接构建，自行管理连接；</li>
 *   <li>SPI 式：启动时调用
 *       {@link io.github.dingzihang.throttle.redis.RedisThrottlers#configure(
 *       io.github.dingzihang.throttle.redis.RedisScriptExecutor)}，
 *       此后（提供者 {@code redis}，内置算法名）组合可被核心工厂与 Spring starter 自动发现。</li>
 * </ul>
 *
 * @author dingzihang
 * @since 0.1.0
 */
package io.github.dingzihang.throttle.redis;