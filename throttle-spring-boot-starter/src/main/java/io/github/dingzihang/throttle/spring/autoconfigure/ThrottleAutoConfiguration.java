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
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;
import io.github.dingzihang.throttle.spring.ThrottleAspect;
import io.github.dingzihang.throttle.spring.key.SpelThrottleKeyResolver;
import io.github.dingzihang.throttle.spring.key.ThrottleKeyResolver;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

/**
 * 限流 starter 的自动配置。
 *
 * <p>classpath 上存在核心库与 AspectJ 且 {@code throttle.enabled=true}
 * （默认）时生效；缺少 AspectJ（用户未引入 {@code spring-boot-starter-aop}）
 * 时静默退避。两个 Bean 均可被用户自定义实现覆盖。
 *
 * @author dingzihang
 * @since 0.1.0
 */
@AutoConfiguration
@ConditionalOnClass({Throttler.class, Aspect.class})
@ConditionalOnProperty(prefix = "throttle", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(ThrottleProperties.class)
public class ThrottleAutoConfiguration {

    /** 装配日志：自动配置生效属启动期一次性事件，记 INFO 级。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(ThrottleAutoConfiguration.class);

    /**
     * 默认的 SpEL key 解析器，用户注册自定义 {@link ThrottleKeyResolver} Bean 即可替换。
     *
     * @return SpEL key 解析器
     */
    @Bean
    @ConditionalOnMissingBean
    public ThrottleKeyResolver throttleKeyResolver() {
        return new SpelThrottleKeyResolver();
    }

    /**
     * 限流切面：优先级来自 {@link ThrottleProperties#getOrder()}，
     * 提供者与算法两个正交配置原样透传给核心库的二维查找。
     *
     * <p>Bean 即注册：容器内声明的 {@link ThrottlerFactory} Bean
     * 按 {@code @Order} 排序后优先于 SPI 被采用，无需 services 文件，
     * 且可通过构造器注入连接等依赖。
     *
     * @param keyResolver key 解析器
     * @param properties 配置项
     * @param factoryProvider 容器内的工厂 Bean 提供者（无 Bean 时为空）
     * @return 限流切面
     */
    @Bean
    @ConditionalOnMissingBean
    public ThrottleAspect throttleAspect(ThrottleKeyResolver keyResolver, ThrottleProperties properties,
            ObjectProvider<ThrottlerFactory> factoryProvider) {
        validate(properties);
        List<ThrottlerFactory> beanFactories = factoryProvider.orderedStream().collect(Collectors.toList());
        checkProviderReady(properties.getProvider(), properties.getAlgorithm(), beanFactories);
        LOGGER.info("Throttle auto-configuration activated: provider={}, algorithm={}, order={}, bean factories={}, keyResolver={}",
                properties.getProvider(), properties.getAlgorithm(), properties.getOrder(),
                beanFactories.size(), keyResolver.getClass().getName());
        return new ThrottleAspect(keyResolver, properties.getOrder(),
                properties.getProvider(), properties.getAlgorithm(), beanFactories,
                properties.getRegistryMaximumSize());
    }

    /**
     * 校验配置合法性：algorithm 与 provider 均有默认值（开箱即用），
     * 但显式设为空白值时启动快速失败；注册表容量上限必须为正数。
     * 错误信息均指明配置项。提供者与算法不做任何拼接映射，
     * 由核心库按（提供者，算法）二元组发现 SPI 实现。
     *
     * @param properties 配置项
     */
    static void validate(ThrottleProperties properties) {
        String algorithm = properties.getAlgorithm();
        if (algorithm == null || algorithm.isBlank()) {
            throw new IllegalStateException(
                    "Property 'throttle.algorithm' must not be blank, e.g. throttle.algorithm=token-bucket");
        }
        String provider = properties.getProvider();
        if (provider == null || provider.isBlank()) {
            throw new IllegalStateException("Property 'throttle.provider' must not be blank");
        }
        if (properties.getRegistryMaximumSize() <= 0) {
            throw new IllegalStateException(
                    "Property 'throttle.registry-maximum-size' must be positive: " + properties.getRegistryMaximumSize());
        }
    }

    /**
     * 启动期就绪校验：对匹配当前（提供者，算法）配置的工厂调用
     * {@link ThrottlerFactory#checkReady()}，把全局配置漏配（如 redis
     * 提供者未调用 {@code RedisThrottlers.configure}）从首个请求提前到
     * 应用启动。查找优先级与节流器创建一致：Bean 工厂 &gt; memory
     * 内置算法（无需校验）&gt; SPI 注册；未匹配到工厂时保持首次调用
     * 懒失败语义（提供者实现可能由运行期环境补充）。
     *
     * @param provider 提供商标识
     * @param algorithm 全局算法名
     * @param beanFactories 容器内的工厂 Bean 列表（已按 {@code @Order} 排序）
     */
    static void checkProviderReady(String provider, String algorithm, List<ThrottlerFactory> beanFactories) {
        for (ThrottlerFactory factory : beanFactories) {
            if (provider.equals(factory.provider()) && factory.supports(algorithm)) {
                factory.checkReady();
                return;
            }
        }
        if (ThrottlerFactory.PROVIDER_MEMORY.equals(provider)) {
            for (ThrottleAlgorithm builtin : ThrottleAlgorithm.values()) {
                if (builtin.getName().equals(algorithm)) {
                    return;
                }
            }
        }
        for (ThrottlerFactory factory : ServiceLoader.load(ThrottlerFactory.class)) {
            if (provider.equals(factory.provider()) && factory.supports(algorithm)) {
                factory.checkReady();
                return;
            }
        }
    }
}