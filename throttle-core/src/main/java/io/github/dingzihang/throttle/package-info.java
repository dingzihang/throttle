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
 * 轻量级的 Java 8+ 节流（限流）类库，仅依赖 SLF4J 日志门面。
 *
 * <p>从 {@link io.github.dingzihang.throttle.Throttle} 开始：
 * <pre>{@code
 * Throttler throttler = Throttle.tokenBucket(100, Duration.ofSeconds(1));
 * if (throttler.tryAcquire()) {
 *     // 放行
 * }
 * }</pre>
 *
 * <p>内置算法：令牌桶、漏桶、固定窗口、滑动窗口计数；
 * 自定义算法可通过 {@link io.github.dingzihang.throttle.ThrottlerFactory}
 * SPI 扩展。所有节流器均线程安全，状态惰性计算（无后台线程），
 * 基于单调时钟。
 *
 * @author dingzihang
 * @since 0.1.0
 */
package io.github.dingzihang.throttle;