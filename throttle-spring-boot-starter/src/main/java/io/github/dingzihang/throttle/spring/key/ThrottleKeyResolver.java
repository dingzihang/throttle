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
package io.github.dingzihang.throttle.spring.key;

import java.lang.reflect.Method;

/**
 * 限流 key 解析器扩展点。
 *
 * <p>默认实现 {@link SpelThrottleKeyResolver} 按注解中的 SpEL 表达式
 * 从方法参数解析 key。当需要按租户、IP 或其他上下文维度限流时，
 * 将自定义实现注册为 Spring Bean 即可整体替换默认实现：
 *
 * <pre>{@code
 * @Bean
 * public ThrottleKeyResolver tenantKeyResolver() {
 *     return (method, args, target) -> TenantContext.currentTenantId();
 * }
 * }</pre>
 *
 * <p>实现必须线程安全；返回的 key 参与节流器实例的缓存定位，
 * 相同 key 的调用共享同一个节流器。
 *
 * @author dingzihang
 * @since 0.1.0
 */
@FunctionalInterface
public interface ThrottleKeyResolver {

    /**
     * 解析本次调用的限流 key。
     *
     * @param method 被拦截的目标方法（JDK 代理下可能是接口方法，
     *               可结合 {@code target} 定位实现类上的具体方法）
     * @param args 本次调用的实参，永不为 {@code null}
     * @param target 目标对象（非代理），永不为 {@code null}
     * @return 限流 key，不可为 {@code null}
     */
    String resolve(Method method, Object[] args, Object target);
}