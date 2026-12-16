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
package io.github.dingzihang.throttle.spring.autoconfigure;

import io.github.dingzihang.throttle.ThrottleAlgorithm;
import io.github.dingzihang.throttle.ThrottlerFactory;
import io.github.dingzihang.throttle.spring.ThrottleAspect;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.Ordered;

/**
 * 限流 starter 的配置项，前缀 {@code throttle}。
 *
 * <p>示例：
 * <pre>{@code
 * throttle:
 *   enabled: true
 *   algorithm: sliding-window   # 可选：全局算法（纯算法名），默认 token-bucket
 *   provider: redis              # 可选：提供者，默认 memory
 * }</pre>
 *
 * @author dingzihang
 * @since 0.1.0
 */
@ConfigurationProperties(prefix = "throttle")
public class ThrottleProperties {

    /**
     * 是否启用注解限流，关闭后自动配置整体退避。
     */
    private boolean enabled = true;

    /**
     * 限流切面的优先级，值越小越先执行。
     * 默认 {@code Ordered.LOWEST_PRECEDENCE - 1}：略高于最低优先级，
     * 保证先于事务等默认最低优先级的切面执行，被限流的请求
     * 不会白白开启事务后再回滚；需要其他顺序时显式配置本项。
     */
    private int order = Ordered.LOWEST_PRECEDENCE - 1;

    /**
     * 全局算法名，默认 {@code token-bucket}（开箱即用）：内置
     * {@code token-bucket}、{@code leaky-bucket}、{@code fixed-window}、
     * {@code sliding-window}，或 SPI 注册的自定义算法名。
     * 与 {@link #provider} 正交：算法管"怎么计数"，提供者管"限流在哪执行"。
     * 显式设为空白值时应用启动快速失败。
     */
    private String algorithm = ThrottleAlgorithm.TOKEN_BUCKET.getName();

    /**
     * 提供者，默认 {@code memory}（进程内限流）。设为 {@code redis} 等
     * 其他值时，由核心库按（提供者，算法）二元组查找 SPI 实现，
     * 需 classpath 上存在对应实现模块（如 throttle-redis）。
     */
    private String provider = ThrottlerFactory.PROVIDER_MEMORY;

    /**
     * 节流器注册表的容量上限，默认 {@value ThrottleAspect#DEFAULT_REGISTRY_MAXIMUM_SIZE} 条目。
     * 动态 key（如 {@code #userId}）场景下防止缓存无限增长的兜底：
     * 超出后按访问频率淘汰最冷条目。调大以换取更高精确度（更多内存），
     * 调小以收紧内存预算。必须为正数，非法值启动快速失败。
     */
    private long registryMaximumSize = ThrottleAspect.DEFAULT_REGISTRY_MAXIMUM_SIZE;

    /**
     * 返回是否启用注解限流。
     *
     * @return 启用返回 {@code true}，默认 {@code true}
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 设置是否启用注解限流，关闭后自动配置整体退避。
     *
     * @param enabled 是否启用
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * 返回限流切面的优先级。
     *
     * @return 优先级值，越小越先执行，默认 {@code Ordered.LOWEST_PRECEDENCE - 1}
     */
    public int getOrder() {
        return order;
    }

    /**
     * 设置限流切面的优先级。
     *
     * @param order 优先级值，越小越先执行
     */
    public void setOrder(int order) {
        this.order = order;
    }

    /**
     * 返回全局算法名（纯算法名）。
     *
     * @return 算法名，默认 {@code token-bucket}
     */
    public String getAlgorithm() {
        return algorithm;
    }

    /**
     * 设置全局算法名，内置四种算法或 SPI 注册的自定义算法名。
     *
     * @param algorithm 纯算法名，不可为空白
     */
    public void setAlgorithm(String algorithm) {
        this.algorithm = algorithm;
    }

    /**
     * 返回提供商标识。
     *
     * @return 提供商标识，默认 {@code memory}
     */
    public String getProvider() {
        return provider;
    }

    /**
     * 设置提供商标识，需 classpath 上存在对应的 SPI 实现模块。
     *
     * @param provider 提供商标识（如 {@code memory}、{@code redis}），不可为空白
     */
    public void setProvider(String provider) {
        this.provider = provider;
    }

    /**
     * 返回节流器注册表的容量上限。
     *
     * @return 容量上限（条目数），默认 {@value ThrottleAspect#DEFAULT_REGISTRY_MAXIMUM_SIZE}
     */
    public long getRegistryMaximumSize() {
        return registryMaximumSize;
    }

    /**
     * 设置节流器注册表的容量上限，必须为正数。
     *
     * @param registryMaximumSize 容量上限（条目数）
     */
    public void setRegistryMaximumSize(long registryMaximumSize) {
        this.registryMaximumSize = registryMaximumSize;
    }
}