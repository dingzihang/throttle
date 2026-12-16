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
 * 单调纳秒时钟抽象，设计借鉴 Guava 的 {@code Ticker}。
 * 默认实现委托给 {@link System#nanoTime()}。
 *
 * <p>该抽象主要用于测试：通过假时钟可以在不真实休眠的情况下，
 * 确定性地验证与时间相关的节流行为。可通过
 * {@link ThrottleConfig.Builder#ticker(Ticker)} 注入。
 *
 * <p>实现必须线程安全且单调递增；返回值只有与同一时钟的其他读数
 * 做差值比较时才有意义。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public abstract class Ticker {

    private static final Ticker SYSTEM_TICKER = new Ticker() {
        @Override
        public long read() {
            return System.nanoTime();
        }
    };

    /**
     * 返回基于 {@link System#nanoTime()} 的系统时钟。
     *
     * @return 系统时钟，永不为 {@code null}
     */
    public static Ticker systemTicker() {
        return SYSTEM_TICKER;
    }

    /**
     * 返回当前纳秒读数。读数单调递增但起点任意，
     * 只有两次读数的差值才有意义。
     *
     * @return 当前纳秒读数
     */
    public abstract long read();
}