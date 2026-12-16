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
package io.github.dingzihang.throttle.spring;

import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;
import io.github.dingzihang.throttle.spring.annotation.Throttle;
import io.github.dingzihang.throttle.spring.annotation.ThrottleIgnore;
import io.github.dingzihang.throttle.spring.key.ThrottleKeyResolver;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 拦截 {@link Throttle} 注解的限流切面。
 *
 * <p>执行流程：解析注解配置（按方法缓存）→ 通过 {@link ThrottleKeyResolver}
 * 解析限流 key → 从注册表获取复用的节流器 → {@code tryAcquire()} 成功放行，
 * 失败时调用降级方法或抛出 {@link ThrottleBlockedException}。
 *
 * <p>注解声明在接口方法上时同样参与解析（JDK 代理场景）；
 * 但切入点按实现类匹配，若注解仅声明在接口方法上且实现类
 * 无类级注解，该方法不会被拦截（AspectJ 语义，与 Spring 一致）。
 * 类级注解作为本类方法的默认配置，方法级注解完整覆盖类级；
 * 方法上声明 {@link ThrottleIgnore} 可豁免类级默认配置，
 * 但与显式方法级 {@link Throttle} 同时声明时首次调用即报错（fail-fast）。
 * 注解解析结果（生效注解定位、豁免标记、限流配置、降级方法名）
 * 以实现类的具体方法为键整体缓存，热路径不再重复扫描元注解；
 * JDK 代理下同一接口的不同实现 Bean 各自独立，豁免标记与类级配置
 * 不会跨实现串用；解析失败（矛盾声明、非法参数）不缓存，后续调用仍报错。
 * 与所有 Spring AOP 组件一样，同类内部自调用不会被拦截。本类线程安全。
 *
 * @author dingzihang
 * @since 0.1.0
 */
@Aspect
public class ThrottleAspect implements Ordered {

    /** 拦截明细日志（DEBUG 级）：记录被限流的方法与 key，便于排查误拦。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(ThrottleAspect.class);

    /**
     * 节流器注册表的默认容量上限（{@value} 条目），
     * 与配置项 {@code throttle.registry-maximum-size} 的默认值一致。
     */
    public static final long DEFAULT_REGISTRY_MAXIMUM_SIZE = ThrottlerRegistry.MAXIMUM_SIZE;

    private final ThrottleKeyResolver keyResolver;

    private final int order;

    /** 全局提供商标识（如 memory、redis），所有注解方法共用。 */
    private final String provider;

    /** 全局算法名（纯算法名），所有注解方法共用。 */
    private final String algorithm;

    private final ThrottlerRegistry registry;

    private final FallbackInvoker fallbackInvoker = new FallbackInvoker();

    /**
     * 注解解析结果缓存：以实现类具体方法为键，避免 JDK 代理下接口方法作键
     * 导致跨实现配置串用；一次解析覆盖注解定位、豁免标记、限流配置与降级名，
     * 热路径仅剩一次缓存查找。解析失败不缓存，保留 fail-fast 语义。
     */
    private final ConcurrentMap<Method, ResolvedThrottle> resolutionCache = new ConcurrentHashMap<>();

    /**
     * 构造限流切面。
     *
     * @param keyResolver 限流 key 解析器，不可为 {@code null}
     * @param order 切面优先级，值越小越先执行
     * @param provider 全局提供商标识（如 {@code "memory"}、{@code "redis"}），不可为空
     * @param algorithm 全局算法名（纯算法名），不可为空
     */
    public ThrottleAspect(ThrottleKeyResolver keyResolver, int order, String provider, String algorithm) {
        this(keyResolver, order, provider, algorithm, Collections.emptyList());
    }

    /**
     * 构造限流切面，并注册容器内声明的工厂 Bean（Bean 即注册），
     * 节流器注册表使用默认容量上限 {@link #DEFAULT_REGISTRY_MAXIMUM_SIZE}。
     *
     * <p>查找优先级：Bean 工厂（按列表顺序，首个匹配者生效）
     * &gt; memory 提供者下的内置算法 &gt; SPI 注册，即 Bean 工厂
     * 亦可覆盖内置算法；均未匹配时抛出 {@link IllegalArgumentException}。
     *
     * @param keyResolver 限流 key 解析器，不可为 {@code null}
     * @param order 切面优先级，值越小越先执行
     * @param provider 全局提供商标识（如 {@code "memory"}、{@code "redis"}），不可为空
     * @param algorithm 全局算法名（纯算法名），不可为空
     * @param beanFactories 容器内的工厂 Bean 列表（按 {@code @Order} 排序），不可为 {@code null}
     * @throws NullPointerException 任一参数为 {@code null} 时
     */
    public ThrottleAspect(ThrottleKeyResolver keyResolver, int order, String provider, String algorithm,
            List<ThrottlerFactory> beanFactories) {
        this(keyResolver, order, provider, algorithm, beanFactories, DEFAULT_REGISTRY_MAXIMUM_SIZE);
    }

    /**
     * 构造限流切面，并指定节流器注册表的容量上限。
     *
     * <p>查找优先级与注解解析规则同
     * {@link #ThrottleAspect(ThrottleKeyResolver, int, String, String, List)}。
     *
     * @param keyResolver 限流 key 解析器，不可为 {@code null}
     * @param order 切面优先级，值越小越先执行
     * @param provider 全局提供商标识（如 {@code "memory"}、{@code "redis"}），不可为空
     * @param algorithm 全局算法名（纯算法名），不可为空
     * @param beanFactories 容器内的工厂 Bean 列表（按 {@code @Order} 排序），不可为 {@code null}
     * @param registryMaximumSize 节流器注册表容量上限，必须为正数
     * @throws NullPointerException 任一参数为 {@code null} 时
     * @throws IllegalArgumentException 当 provider/algorithm 为空白或容量上限非正数时
     */
    public ThrottleAspect(ThrottleKeyResolver keyResolver, int order, String provider, String algorithm,
            List<ThrottlerFactory> beanFactories, long registryMaximumSize) {
        this.keyResolver = Objects.requireNonNull(keyResolver, "keyResolver");
        this.order = order;
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(algorithm, "algorithm");
        if (provider.isBlank() || algorithm.isBlank()) {
            throw new IllegalArgumentException("provider and algorithm must not be blank");
        }
        this.provider = provider;
        this.algorithm = algorithm;
        this.registry = new ThrottlerRegistry(Objects.requireNonNull(beanFactories, "beanFactories"), registryMaximumSize);
    }

    /**
     * 环绕拦截标注 {@link Throttle} 的方法，以及标注类中未单独声明的方法。
     *
     * @param joinPoint 连接点
     * @return 原方法或降级方法的返回值
     * @throws Throwable 原方法抛出的异常，或未配置降级时的 {@link ThrottleBlockedException}
     */
    @Around("@annotation(io.github.dingzihang.throttle.spring.annotation.Throttle)"
            + " || @within(io.github.dingzihang.throttle.spring.annotation.Throttle)")
    public Object around(ProceedingJoinPoint joinPoint) throws Throwable {
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        Object target = joinPoint.getTarget();
        Method specificMethod = AopUtils.getMostSpecificMethod(method, target.getClass());
        ResolvedThrottle resolved = resolutionCache.computeIfAbsent(specificMethod, m -> resolve(method, m));
        // 豁免标记命中：跳过类级默认限流直接放行
        if (resolved.ignored()) {
            return joinPoint.proceed();
        }
        String key = keyResolver.resolve(resolved.annotatedMethod(), joinPoint.getArgs(), target);
        ThrottleSetting setting = resolved.setting();
        Throttler throttler = registry.getOrCreate(provider, setting.algorithm(), setting.config(), key);
        if (throttler.tryAcquire()) {
            return joinPoint.proceed();
        }
        if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("Request throttled: method={}, key={}, fallback={}",
                    resolved.annotatedMethod(), key,
                    resolved.fallback().isEmpty() ? "none (throw exception)" : resolved.fallback());
        }
        ThrottleBlockedException blocked = new ThrottleBlockedException(key);
        if (resolved.fallback().isEmpty()) {
            throw blocked;
        }
        return fallbackInvoker.invoke(target, resolved.annotatedMethod(), joinPoint.getArgs(), resolved.fallback(), blocked);
    }

    /**
     * 一次性解析方法的全部注解信息（仅首次调用执行）：生效注解定位、
     * 豁免判定、限流配置与降级方法名。矛盾声明与非法参数在此抛出，
     * 异常不被缓存，后续调用仍会报错（fail-fast）。
     */
    private ResolvedThrottle resolve(Method method, Method specificMethod) {
        // 注解仅声明在接口方法上时（JDK 代理），回退到接口方法解析
        Method annotatedMethod = AnnotatedElementUtils.hasAnnotation(specificMethod, Throttle.class)
                ? specificMethod : method;
        if (resolveIgnored(method, specificMethod)) {
            return new ResolvedThrottle(annotatedMethod, true, null, null);
        }
        Throttle throttle = resolveThrottle(annotatedMethod, specificMethod);
        return new ResolvedThrottle(annotatedMethod, false,
                ThrottleSetting.from(throttle, algorithm), throttle.fallback());
    }

    /**
     * 判定方法是否声明 {@link ThrottleIgnore} 豁免标记（实现方法与接口方法均检查）。
     * 豁免标记与显式方法级 {@link Throttle} 同时存在属于矛盾声明，
     * 抛出 {@link IllegalStateException}；异常不被缓存，后续调用仍会报错。
     */
    private static boolean resolveIgnored(Method method, Method specificMethod) {
        boolean ignored = AnnotatedElementUtils.hasAnnotation(specificMethod, ThrottleIgnore.class)
                || AnnotatedElementUtils.hasAnnotation(method, ThrottleIgnore.class);
        if (ignored && (AnnotatedElementUtils.hasAnnotation(specificMethod, Throttle.class)
                || AnnotatedElementUtils.hasAnnotation(method, Throttle.class))) {
            throw new IllegalStateException("@ThrottleIgnore conflicts with method-level @Throttle: " + specificMethod);
        }
        return ignored;
    }

    /**
     * 解析生效的注解：方法级优先（含接口方法），其次类级兜底；
     * 方法级完整覆盖类级，不做属性合并。切入点已保证两者至少其一存在。
     */
    private static Throttle resolveThrottle(Method annotatedMethod, Method specificMethod) {
        Throttle throttle = AnnotatedElementUtils.findMergedAnnotation(annotatedMethod, Throttle.class);
        if (throttle == null) {
            throttle = AnnotatedElementUtils.findMergedAnnotation(specificMethod.getDeclaringClass(), Throttle.class);
        }
        return Objects.requireNonNull(throttle, "throttle annotation");
    }

    @Override
    public int getOrder() {
        return order;
    }

    /**
     * 注解解析结果的缓存载体：生效注解所在方法（供 key 解析器与降级定位使用）、
     * 豁免标记、算法名称 + 核心库配置、降级方法名。豁免方法的配置与降级名为 {@code null}。
     */
    private record ResolvedThrottle(Method annotatedMethod, boolean ignored, ThrottleSetting setting, String fallback) {
    }

    /**
     * 注解解析结果的配置载体：算法名称 + 核心库配置。
     */
    private record ThrottleSetting(String algorithm, ThrottleConfig config) {

        static ThrottleSetting from(Throttle throttle, String algorithm) {
            if (throttle.limit() <= 0) {
                throw new IllegalArgumentException("@Throttle limit must be positive: " + throttle.limit());
            }
            ThrottleConfig.Builder builder = ThrottleConfig.builder()
                    .limit(throttle.limit())
                    .period(DurationStyle.detectAndParse(throttle.period()));
            if (throttle.burstCapacity() >= 0) {
                builder.burstCapacity(throttle.burstCapacity());
            }
            return new ThrottleSetting(algorithm, builder.build());
        }
    }
}