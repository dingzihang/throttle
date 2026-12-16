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
 * Redis 不可用时的失败策略。
 *
 * <p>限流是保护性手段而非业务关键路径，默认 {@link #FAIL_OPEN}
 * 优先保业务可用性；对额度有强约束的场景可改为 {@link #FAIL_CLOSED}。
 *
 * <p><b>超时前提</b>：失败策略在命令抛异常之后才生效，降级时延等于
 * 客户端命令超时（Lettuce 默认 60 秒）。务必为连接配置短超时，或使用
 * {@link LettuceRedisScriptExecutor} 的命令级超时构造器（推荐 100–500ms），
 * 否则 Redis 故障时业务线程会被长时间阻塞，可用性承诺落空。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public enum FailurePolicy {

    /**
     * 失败放行：Redis 异常时视为获取成功，保业务可用性。
     * 注意放行发生在命令超时/报错之后，降级时延取决于
     * 客户端命令超时配置（见类级注释的超时前提）。
     */
    FAIL_OPEN,

    /**
     * 失败拒绝：Redis 异常时视为获取失败，并给出重试等待提示。
     * 限时获取 {@code tryAcquire(permits, timeout)} 在超时范围内持续重试；
     * 无超时的 {@code acquire()} 在故障持续期间不会返回（不断重试），
     * 调用方应优先使用限时获取。
     */
    FAIL_CLOSED
}