/*
 * Copyright 2026 the original author or authors.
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
 * 限流豁免标记注解，声明在方法上，使该方法不受类级 {@link Throttle}
 * 默认配置的影响，由 {@code ThrottleAspect} 识别后直接放行。
 *
 * <p>典型场景：Controller 类上声明了默认限流，但个别查询方法
 * （如 GET 接口）无需限流，就地标注本注解即可豁免：
 * <pre>{@code
 * @Throttle(limit = 100, period = "1s")
 * @RestController
 * public class OrderController {
 *
 *     @ThrottleIgnore                    // 豁免类级默认限流
 *     @GetMapping("/{id}")
 *     public Order getById(@PathVariable Long id) {
 *         return orderService.getById(id);
 *     }
 *
 *     @PostMapping                       // 继承类级默认限流
 *     public Order create(@RequestBody Order order) {
 *         return orderService.create(order);
 *     }
 * }
 * }</pre>
 *
 * <p>语义边界：
 * <ul>
 *   <li>仅用于豁免类级默认配置；方法上没有类级注解可继承时，
 *       本注解是无操作（方法本就不会被拦截）。</li>
 *   <li>与显式的方法级 {@link Throttle} 同时声明属于矛盾配置，
 *       首次调用时抛出 {@link IllegalStateException}（fail-fast）。</li>
 *   <li>声明在接口方法上时同样生效（JDK 代理场景）。</li>
 * </ul>
 *
 * @author dingzihang
 * @since 0.1.0
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ThrottleIgnore {
}