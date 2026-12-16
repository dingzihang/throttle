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
 * 自定义节流实现的 SPI 扩展点，按「提供者 × 算法」两个正交维度发现：
 * 提供者管"限流在哪执行"（进程内内存、Redis 等），算法管"怎么计数"
 * （令牌桶、滑动窗口等），二者独立组合，不做拼接命名。
 *
 * <p>当内置实现无法满足需求时（例如基于 Redis 的分布式限流），
 * 实现本接口并通过 JDK {@link java.util.ServiceLoader} 机制注册，
 * 即可在不修改库代码的前提下接入 {@link Throttle} 工厂：
 *
 * <ol>
 *   <li>实现本接口，{@link #provider()} 返回提供商标识（如 {@code "redis"}），
 *       {@link #supports(String)} 声明支持的算法名（纯算法名，
 *       如 {@code "sliding-window"}，不带提供者前缀）；</li>
 *   <li>在 {@code META-INF/services/io.github.dingzihang.throttle.ThrottlerFactory}
 *       文件中写入实现类的全限定名；</li>
 *   <li>通过 {@link Throttle#create(String, String, ThrottleConfig, String)}
 *       按（提供者，算法）二元组创建。</li>
 * </ol>
 *
 * <p>示例（使用 HTML 转义写法，兼容 JDK 8 的 javadoc 解析）：
 * <pre>
 * public final class RedisThrottlerFactory implements ThrottlerFactory {
 *
 *     &#64;Override
 *     public String provider() {
 *         return "redis";
 *     }
 *
 *     &#64;Override
 *     public boolean supports(String algorithm) {
 *         return "sliding-window".equals(algorithm);
 *     }
 *
 *     &#64;Override
 *     public Throttler create(String algorithm, ThrottleConfig config, String key) {
 *         return new RedisThrottler(config, key);
 *     }
 * }
 * </pre>
 *
 * <p>实现类必须提供公开的无参构造器；{@link #create(String, ThrottleConfig, String)}
 * 返回的实例应当线程安全。同一（提供者，算法）组合存在多个 SPI 注册时，
 * 取 {@link ServiceLoader} 迭代顺序中的第一个；memory 提供者下内置算法
 * 优先于 SPI 注册的同名算法。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public interface ThrottlerFactory {

    /** 进程内内存提供者的标识，内置算法均工作在该提供者下。 */
    String PROVIDER_MEMORY = "memory";

    /**
     * 返回提供商标识，作为查找的提供者维度，如 {@code "memory"}、
     * {@code "redis"}。命名建议使用短横线风格的小写单词。
     *
     * @return 提供商标识，不可为 {@code null} 或空串
     */
    String provider();

    /**
     * 判断是否支持指定算法。算法名为纯算法名（不带提供者前缀），
     * 内置算法名见 {@link ThrottleAlgorithm#getName()}，
     * 也可以是自定义名称。
     *
     * @param algorithm 算法名称，永不为 {@code null}
     * @return 支持时返回 {@code true}
     */
    boolean supports(String algorithm);

    /**
     * 根据算法、配置与限流键创建节流器实例。配置中的 {@code limit}、
     * {@code period}、{@code burstCapacity}、{@code ticker} 由实现方
     * 自行解释；{@code algorithm} 字段在本路径下不参与决策。
     *
     * <p>进程内实现的状态随实例隔离，可忽略键；共享存储型实现
     * （如 Redis 分布式限流）应将键映射为提供者中的资源标识，
     * 以区分不同资源的额度。
     *
     * @param algorithm 算法名称，已通过 {@link #supports(String)} 匹配
     * @param config 节流配置，永不为 {@code null}
     * @param key 限流键，可为 {@code null}（表示不区分资源）
     * @return 线程安全的节流器实例，不可为 {@code null}
     */
    Throttler create(String algorithm, ThrottleConfig config, String key);

    /**
     * 不携带限流键的便捷重载，默认以 {@code null} 键委托
     * {@link #create(String, ThrottleConfig, String)}。
     *
     * @param algorithm 算法名称，已通过 {@link #supports(String)} 匹配
     * @param config 节流配置，永不为 {@code null}
     * @return 线程安全的节流器实例，不可为 {@code null}
     */
    default Throttler create(String algorithm, ThrottleConfig config) {
        return create(algorithm, config, null);
    }

    /**
     * 启动期就绪校验钩子（可选覆写）。需要全局预配置的提供者
     * （如 Redis 执行器须经 {@code RedisThrottlers.configure} 注入）
     * 可覆写本方法校验配置已就绪，未就绪时抛出
     * {@link IllegalStateException} 并在消息中指明补齐配置的方法。
     *
     * <p>starter 自动装配时会对匹配当前（提供者，算法）配置的工厂
     * （Bean 工厂或 SPI 注册）调用本钩子，把漏配错误从首个请求
     * 提前到应用启动（fail-fast）；未匹配到工厂时保持首次调用
     * 懒失败语义。默认空实现，无需预配置的提供者不必覆写。
     *
     * <p>实现应仅做轻量状态检查，不得创建节流器实例或发起网络 I/O；
     * 编程式路径（{@link Throttle#create}）不调用本钩子。
     *
     * @throws IllegalStateException 当工厂尚未就绪时
     */
    default void checkReady() {
    }
}