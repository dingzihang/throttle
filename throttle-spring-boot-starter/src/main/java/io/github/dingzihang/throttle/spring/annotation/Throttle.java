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
package io.github.dingzihang.throttle.spring.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 限流注解，可声明在方法或类上，由 {@code ThrottleAspect} 拦截并委托核心库
 * {@code io.github.dingzihang.throttle.Throttle} 执行速率控制。
 *
 * <p>类级声明作为本类所有方法的默认限流配置；方法上也有声明时，
 * 方法级完整覆盖类级（不做属性合并）。个别方法可通过
 * {@link ThrottleIgnore} 豁免类级默认配置。
 *
 * <p>快速开始：
 * <pre>{@code
 * @Throttle(limit = 100, period = "1s")
 * public String handle(String userId) {
 *     return doHandle(userId);
 * }
 * }</pre>
 *
 * <p>按参数维度限流并配置降级方法：
 * <pre>{@code
 * @Throttle(limit = 10, period = "1s", key = "#userId", fallback = "onBlock")
 * public String handle(String userId) {
 *     return doHandle(userId);
 * }
 *
 * // 降级方法：参数列表与原方法一致，可在末尾追加 ThrottleBlockedException
 * private String onBlock(String userId) {
 *     return "busy";
 * }
 * }</pre>
 *
 * <p>注意：与 {@code @Transactional}、{@code @Cacheable} 相同，
 * 基于 AOP 代理的限流对同类内部的自调用不生效。
 *
 * <p>算法与提供者是全局策略，由配置项 {@code throttle.algorithm}（默认 token-bucket）
 * 与 {@code throttle.provider}（默认 memory）统一指定，不在注解上重复声明。
 *
 * @author dingzihang
 * @since 0.1.0
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Throttle {

    /**
     * 每个 {@link #period()} 周期内最多发放的许可数，必须为正数。
     *
     * @return 每周期上限，默认 1
     */
    long limit() default 1;

    /**
     * 限流周期，支持 {@code "1s"}、{@code "500ms"} 等简写
     * 以及 ISO-8601 格式（如 {@code "PT1S"}），
     * 由 Spring Boot 的 {@code DurationStyle} 解析。
     *
     * @return 周期字符串，默认 1 秒
     */
    String period() default "1s";

    /**
     * 突发容量，仅对令牌桶与漏桶有意义。
     * {@code -1} 表示沿用核心库默认值（等于 {@link #limit()}）。
     *
     * @return 突发容量，默认 -1
     */
    long burstCapacity() default -1L;

    /**
     * 限流维度的 SpEL 表达式，如 {@code "#userId"}、{@code "#p0"}。
     * 空串表示方法级全局限流（不区分调用参数）。
     *
     * @return SpEL 表达式，默认空串
     */
    String key() default "";

    /**
     * 被限流时的降级方法名。方法须位于目标类（含父类）中，
     * 参数列表与原方法一致，或在其后追加一个
     * {@code ThrottleBlockedException} 参数；返回类型须兼容
     * （双方均为原始类型时须精确一致，不支持加宽）。
     * 空串表示被限流时直接抛出 {@code ThrottleBlockedException}。
     *
     * @return 降级方法名，默认空串
     */
    String fallback() default "";
}