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

import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;
import io.github.dingzihang.throttle.spring.ThrottleAspect;
import io.github.dingzihang.throttle.spring.ThrottleBlockedException;
import io.github.dingzihang.throttle.spring.annotation.Throttle;
import io.github.dingzihang.throttle.spring.key.SpelThrottleKeyResolver;
import io.github.dingzihang.throttle.spring.key.ThrottleKeyResolver;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.MapPropertySource;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ThrottleAutoConfiguration} 装配测试。
 *
 * <p>刻意只使用纯 Spring 上下文 API（不依赖 Boot 测试工具类），
 * 保证同一套测试在 Boot 3.5 与 4.x 矩阵下均可运行。
 */
class ThrottleAutoConfigurationTest {

    @Test
    void registersDefaultBeans() {
        try (AnnotationConfigApplicationContext context = refresh(Map.of(), ThrottleAutoConfiguration.class)) {
            assertInstanceOf(SpelThrottleKeyResolver.class, context.getBean(ThrottleKeyResolver.class));
            assertTrue(context.getBean(ThrottleProperties.class).isEnabled());
            assertEquals("token-bucket", context.getBean(ThrottleProperties.class).getAlgorithm());
            assertEquals("memory", context.getBean(ThrottleProperties.class).getProvider());
            assertEquals(ThrottleAspect.DEFAULT_REGISTRY_MAXIMUM_SIZE,
                    context.getBean(ThrottleProperties.class).getRegistryMaximumSize());
            // 默认略高于最低优先级：先于事务等默认最低优先级的切面执行
            assertEquals(Integer.MAX_VALUE - 1, context.getBean(ThrottleAspect.class).getOrder());
        }
    }

    @Test
    void backsOffWhenDisabled() {
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of("throttle.enabled", "false"), ThrottleAutoConfiguration.class)) {
            assertEquals(0, context.getBeanNamesForType(ThrottleAspect.class).length);
            assertEquals(0, context.getBeanNamesForType(ThrottleKeyResolver.class).length);
        }
    }

    @Test
    void customKeyResolverOverridesDefault() {
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of(), CustomResolverConfig.class, ThrottleAutoConfiguration.class)) {
            assertSame(CustomResolverConfig.CUSTOM, context.getBean(ThrottleKeyResolver.class));
        }
    }

    @Test
    void orderComesFromProperties() {
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of("throttle.order", "5"), ThrottleAutoConfiguration.class)) {
            assertEquals(5, context.getBean(ThrottleAspect.class).getOrder());
        }
    }

    @Test
    void endToEndLimitingThroughSpringProxy() {
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of(), EndToEndConfig.class, ThrottleAutoConfiguration.class)) {
            DemoService service = context.getBean(DemoService.class);
            assertTrue(AopUtils.isAopProxy(service));
            assertEquals("ok", service.call());
            assertThrows(ThrottleBlockedException.class, service::call);
        }
    }

    @Test
    void algorithmComesFromProperties() {
        // 全局算法改为 SPI 常过算法：超过 limit 仍放行
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of("throttle.algorithm", "starter-test-always-pass"),
                             EndToEndConfig.class, ThrottleAutoConfiguration.class)) {
            DemoService service = context.getBean(DemoService.class);
            for (int i = 0; i < 5; i++) {
                assertEquals("ok", service.call());
            }
        }
    }

    @Test
    void zeroConfigurationWorksOutOfTheBox() {
        // 开箱即用：不写任何 throttle.* 配置也能正常启动，
        // algorithm/provider 均回退约定默认值
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(ThrottleAutoConfiguration.class);
            context.refresh();
            assertEquals("token-bucket", context.getBean(ThrottleProperties.class).getAlgorithm());
            assertEquals("memory", context.getBean(ThrottleProperties.class).getProvider());
        }
    }

    @Test
    void providerComesFromProperties() {
        // 提供者配置原样绑定并透传核心库二维查找，不做任何拼接映射；
        // classpath 无对应 SPI 实现时保持首次调用懒失败语义
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of("throttle.provider", "redis"), ThrottleAutoConfiguration.class)) {
            assertEquals("redis", context.getBean(ThrottleProperties.class).getProvider());
        }
    }

    @Test
    void providerReadinessCheckedAtStartup() {
        // 就绪校验钩子：匹配到的工厂 checkReady 报错时启动即失败，
        // 而非拖到首个限流请求
        BeanCreationException error = assertThrows(BeanCreationException.class,
                () -> refresh(Map.of("throttle.provider", "ready-test-store"),
                        NotReadyFactoryConfig.class, ThrottleAutoConfiguration.class));
        // Spring 会多层包装（BeanCreationException → BeanInstantiationException → 原异常），沿异常链定位
        Throwable cause = error;
        while (cause != null && !(cause instanceof IllegalStateException)) {
            cause = cause.getCause();
        }
        assertTrue(cause instanceof IllegalStateException, String.valueOf(error));
        assertTrue(cause.getMessage().contains("not ready"), cause.getMessage());
    }

    @Test
    void registryMaximumSizeComesFromProperties() {
        // 注册表容量上限可配：绑定后透传切面构造
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of("throttle.registry-maximum-size", "500"), ThrottleAutoConfiguration.class)) {
            assertEquals(500L, context.getBean(ThrottleProperties.class).getRegistryMaximumSize());
        }
    }

    @Test
    void nonPositiveRegistryMaximumSizeRejected() {
        ThrottleProperties properties = new ThrottleProperties();
        properties.setRegistryMaximumSize(0);
        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> ThrottleAutoConfiguration.validate(properties));
        assertTrue(error.getMessage().contains("throttle.registry-maximum-size"), error.getMessage());
    }

    @Test
    void factoryBeanIsAdoptedWithoutSpi() {
        // Bean 即注册：容器内的工厂 Bean 覆盖内置 token-bucket，超过 limit 仍放行
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of(), FactoryBeanConfig.class, ThrottleAutoConfiguration.class)) {
            DemoService service = context.getBean(DemoService.class);
            assertTrue(AopUtils.isAopProxy(service));
            for (int i = 0; i < 5; i++) {
                assertEquals("ok", service.call());
            }
        }
    }

    @Test
    void factoryBeansAreSortedByOrderAnnotation() {
        // @Order 排序生效：注册在前但优先级低的工厂不得被采用，
        // 锁定 orderedStream 按注解排序而非注册顺序的语义
        try (AnnotationConfigApplicationContext context =
                     refresh(Map.of(), OrderedFactoryConfig.class, ThrottleAutoConfiguration.class)) {
            DemoService service = context.getBean(DemoService.class);
            for (int i = 0; i < 5; i++) {
                assertEquals("ok", service.call());
            }
        }
    }

    @Test
    void blankAlgorithmOrProviderRejected() {
        ThrottleProperties properties = new ThrottleProperties();
        properties.setAlgorithm(" ");
        assertThrows(IllegalStateException.class, () -> ThrottleAutoConfiguration.validate(properties));
        properties.setAlgorithm("token-bucket");
        properties.setProvider(" ");
        assertThrows(IllegalStateException.class, () -> ThrottleAutoConfiguration.validate(properties));
    }

    /**
     * 构造纯 Spring 上下文；属性源置于首位以模拟 application.yml 配置。
     * 未显式指定的配置项由默认值兜底；用户配置先于自动配置注册，
     * 与 Boot 中自动配置最后处理的顺序一致。
     */
    private static AnnotationConfigApplicationContext refresh(Map<String, Object> properties, Class<?>... configs) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("test", new HashMap<>(properties)));
        context.register(configs);
        context.refresh();
        return context;
    }

    @Configuration
    static class CustomResolverConfig {

        static final ThrottleKeyResolver CUSTOM = (method, args, target) -> "custom";

        @Bean
        ThrottleKeyResolver customKeyResolver() {
            return CUSTOM;
        }
    }

    @Configuration
    @EnableAspectJAutoProxy
    static class EndToEndConfig {

        @Bean
        DemoService demoService() {
            return new DemoService();
        }
    }

    /**
     * Bean 即注册样例：工厂以 Bean 形式声明（无 services 文件），
     * 覆盖内置 memory/token-bucket 组合为永远放行。
     */
    @Configuration
    @EnableAspectJAutoProxy
    static class FactoryBeanConfig {

        @Bean
        DemoService demoService() {
            return new DemoService();
        }

        @Bean
        ThrottlerFactory alwaysPassFactory() {
            return newAlwaysPassFactory(ThrottlerFactory.PROVIDER_MEMORY, "token-bucket");
        }
    }

    /**
     * 两个工厂均匹配 memory/token-bucket：注册在前但 @Order 优先级低，
     * 创建即抛异常；注册在后但优先级高，永远放行。
     * 若排序失效（如误用 stream()），低优先级工厂会被采用导致调用失败。
     */
    @Configuration
    @EnableAspectJAutoProxy
    static class OrderedFactoryConfig {

        @Bean
        DemoService demoService() {
            return new DemoService();
        }

        @Bean
        @Order(Ordered.LOWEST_PRECEDENCE)
        ThrottlerFactory lowPriorityFactory() {
            return new ThrottlerFactory() {
                @Override
                public String provider() {
                    return PROVIDER_MEMORY;
                }

                @Override
                public boolean supports(String algorithm) {
                    return "token-bucket".equals(algorithm);
                }

                @Override
                public Throttler create(String algorithm, ThrottleConfig config, String key) {
                    throw new IllegalStateException("low priority factory should not be used");
                }
            };
        }

        @Bean
        @Order(0)
        ThrottlerFactory highPriorityFactory() {
            return newAlwaysPassFactory(ThrottlerFactory.PROVIDER_MEMORY, "token-bucket");
        }
    }

    /**
     * 就绪校验样例：工厂 Bean 匹配 ready-test-store/token-bucket，
     * 但 checkReady 模拟全局配置漏配，启动期即报错。
     */
    @Configuration
    static class NotReadyFactoryConfig {

        @Bean
        ThrottlerFactory notReadyFactory() {
            return new ThrottlerFactory() {
                @Override
                public String provider() {
                    return "ready-test-store";
                }

                @Override
                public boolean supports(String algorithm) {
                    return "token-bucket".equals(algorithm);
                }

                @Override
                public Throttler create(String algorithm, ThrottleConfig config, String key) {
                    throw new IllegalStateException("should not be reached");
                }

                @Override
                public void checkReady() {
                    throw new IllegalStateException("ready-test-store is not ready: configure it at startup");
                }
            };
        }
    }

    /**
     * 构造指定（提供者，算法）维度永远放行的工厂，供各 Bean 声明复用。
     */
    private static ThrottlerFactory newAlwaysPassFactory(String provider, String algorithm) {
        return new ThrottlerFactory() {
            @Override
            public String provider() {
                return provider;
            }

            @Override
            public boolean supports(String candidate) {
                return algorithm.equals(candidate);
            }

            @Override
            public Throttler create(String candidate, ThrottleConfig config, String key) {
                return new Throttler() {
                    @Override
                    public boolean tryAcquire() {
                        return true;
                    }

                    @Override
                    public boolean tryAcquire(int permits) {
                        return true;
                    }

                    @Override
                    public boolean tryAcquire(int permits, Duration timeout) {
                        return true;
                    }

                    @Override
                    public void acquire() {
                        // 永远放行，无需等待
                    }

                    @Override
                    public void acquire(int permits) {
                        // 永远放行，无需等待
                    }
                };
            }
        };
    }

    /**
     * 端到端样例服务：每小时 1 次，第二次调用必须被拒绝。
     */
    public static class DemoService {

        @Throttle(limit = 1, period = "1h")
        public String call() {
            return "ok";
        }
    }
}