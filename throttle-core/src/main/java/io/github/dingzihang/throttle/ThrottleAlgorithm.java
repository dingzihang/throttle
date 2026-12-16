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
package io.github.dingzihang.throttle;

/**
 * {@link Throttle} 内置支持的节流算法。
 *
 * <p>选型建议：
 * <ul>
 *   <li>{@link #TOKEN_BUCKET} - 平均速率平滑，支持可配置的突发流量，
 *       大多数场景的默认首选。</li>
 *   <li>{@link #LEAKY_BUCKET} - 严格约束桶内容量，超出部分直接拒绝
 *       而非排队。</li>
 *   <li>{@link #FIXED_WINDOW} - 最简单、开销最低，但窗口边界处
 *       可能通过两倍限额。</li>
 *   <li>{@link #SLIDING_WINDOW} - 以有界内存消除固定窗口的边界突发，
 *       精度取决于子桶粒度。</li>
 * </ul>
 *
 * <p>自定义算法请勿扩展本枚举，而是实现 {@link ThrottlerFactory} SPI
 * 并通过 {@link Throttle#create(String, ThrottleConfig)} 按名称创建。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public enum ThrottleAlgorithm {

    /**
     * 令牌桶：许可按固定速率累积至突发容量上限，每次请求从桶中扣减许可。
     */
    TOKEN_BUCKET("token-bucket"),

    /**
     * 漏桶（计量风格）：请求向桶中注水，桶按固定速率漏水，
     * 即将溢出时拒绝请求。
     */
    LEAKY_BUCKET("leaky-bucket"),

    /**
     * 固定窗口：每个时间窗口维护一个计数器，窗口结束后重置。
     */
    FIXED_WINDOW("fixed-window"),

    /**
     * 滑动窗口计数：将周期划分为若干子桶，对最近若干子桶的计数之和
     * 进行限额，以 O(子桶数) 的内存近似真实滑动窗口。
     */
    SLIDING_WINDOW("sliding-window");

    private final String name;

    ThrottleAlgorithm(String name) {
        this.name = name;
    }

    /**
     * 返回算法的规范名称（短横线命名），用于
     * {@link Throttle#create(String, ThrottleConfig)} 按名称创建，
     * 与 {@link ThrottlerFactory#supports(String)} 的命名约定一致。
     *
     * @return 算法名称，如 {@code "token-bucket"}
     */
    public String getName() {
        return name;
    }
}