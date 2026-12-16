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

import java.time.Duration;

/**
 * 节流器：限制许可（如请求）的发放速率，例如每秒 100 个请求。
 * 实例通过 {@link Throttle} 创建，可安全地被多线程并发使用。
 *
 * <p>提供两种获取风格，与 Guava {@code RateLimiter} 对齐：
 * <ul>
 *   <li>{@code tryAcquire} - 非阻塞（或限时等待），无法立即满足时
 *       返回 {@code false} 而不是无限等待；</li>
 *   <li>{@code acquire} - 阻塞直到许可可用。</li>
 * </ul>
 *
 * <p>许可数语义：{@code permits} 必须为正数。请求超过配置容量的
 * 许可数永远无法成功：{@code tryAcquire} 立即返回 {@code false}，
 * {@code acquire} 抛出 {@link IllegalArgumentException}。
 *
 * <p>本接口是公开扩展点：可自行实现或装饰（如叠加监控指标），
 * 参见 {@link ThrottlerFactory}。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public interface Throttler {

    /**
     * 尝试获取 1 个许可，仅在无需等待即可发放时成功。
     *
     * @return 获取成功返回 {@code true}，否则返回 {@code false}
     */
    boolean tryAcquire();

    /**
     * 尝试获取指定数量的许可，仅在无需等待即可发放时成功。
     *
     * @param permits 要获取的许可数，必须为正数
     * @return 获取成功返回 {@code true}，否则返回 {@code false}
     * @throws IllegalArgumentException 当 {@code permits} 不是正数时
     */
    boolean tryAcquire(int permits);

    /**
     * 获取指定数量的许可，必要时最多等待给定的超时时间。
     *
     * <p>等待期间若当前线程被中断，会恢复中断标记并返回 {@code false}。
     *
     * @param permits 要获取的许可数，必须为正数
     * @param timeout 最长等待时间，不可为 {@code null}；
     *                零或负值表示不等待
     * @return 在超时时间内获取成功返回 {@code true}，否则返回 {@code false}
     * @throws IllegalArgumentException 当 {@code permits} 不是正数时
     * @throws NullPointerException 当 {@code timeout} 为 {@code null} 时
     */
    boolean tryAcquire(int permits, Duration timeout);

    /**
     * 获取 1 个许可，阻塞直到可以发放。
     *
     * @throws InterruptedException 等待期间当前线程被中断时
     */
    void acquire() throws InterruptedException;

    /**
     * 获取指定数量的许可，阻塞直到可以发放。
     *
     * @param permits 要获取的许可数，必须为正数且不超过配置容量
     * @throws IllegalArgumentException 当 {@code permits} 不是正数
     *                                  或超过配置容量时
     * @throws InterruptedException 等待期间当前线程被中断时
     */
    void acquire(int permits) throws InterruptedException;
}