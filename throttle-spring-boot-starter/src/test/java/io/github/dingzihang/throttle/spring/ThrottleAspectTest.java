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
import io.github.dingzihang.throttle.spring.key.SpelThrottleKeyResolver;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.core.Ordered;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ThrottleAspect} 行为测试：通过 {@link AspectJProxyFactory}
 * 编程式织入切面，覆盖放行/拒绝、key 隔离、fallback 两种签名与受检异常传播、
 * 非法参数、全局算法（含 SPI 自定义算法）对所有方法生效、
 * 类级注解默认生效与方法级完整覆盖、{@link ThrottleIgnore} 豁免与矛盾声明 fail-fast、
 * Bean 工厂优先于 SPI。
 */
class ThrottleAspectTest {

    @Test
    void allowsUpToLimitThenBlocks() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok", proxy.limited());
        assertEquals("ok", proxy.limited());
        ThrottleBlockedException blocked = assertThrows(ThrottleBlockedException.class, proxy::limited);
        assertTrue(blocked.getKey().contains("limited"), blocked.getKey());
    }

    @Test
    void distinctKeysAreIsolated() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok:a", proxy.perKey("a"));
        ThrottleBlockedException blocked = assertThrows(ThrottleBlockedException.class, () -> proxy.perKey("a"));
        assertEquals("a", blocked.getKey());
        assertEquals("ok:b", proxy.perKey("b"));
    }

    @Test
    void sameKeyReusesThrottlerAcrossCalls() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok:a", proxy.perKey("a"));
        // 第二次调用若未复用实例则会再次放行，此处必须被拒绝
        assertThrows(ThrottleBlockedException.class, () -> proxy.perKey("a"));
    }

    @Test
    void fallbackWithIdenticalSignature() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok:x", proxy.withFallback("x"));
        assertEquals("fallback:x", proxy.withFallback("x"));
    }

    @Test
    void fallbackWithAppendedExceptionParameter() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok:x", proxy.withExceptionFallback("x"));
        // 未配置 key，降级方法收到的异常携带方法级默认 key
        String result = proxy.withExceptionFallback("x");
        assertTrue(result.startsWith("fallback:x:"), result);
        assertTrue(result.contains("withExceptionFallback"), result);
    }

    @Test
    void fallbackCheckedExceptionPropagatesUnwrapped() throws IOException {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok:x", proxy.checkedException("x"));
        // 受检异常须按原始类型传播，不得包装为 UndeclaredThrowableException
        IOException error = assertThrows(IOException.class, () -> proxy.checkedException("x"));
        assertEquals("fallback:x", error.getMessage());
    }

    @Test
    void fallbackCheckedExceptionWithAppendedParameterPropagatesUnwrapped() throws IOException {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok:x", proxy.checkedExceptionWithParam("x"));
        IOException error = assertThrows(IOException.class, () -> proxy.checkedExceptionWithParam("x"));
        assertTrue(error.getMessage().startsWith("fallback:x:"), error.getMessage());
    }

    @Test
    void missingFallbackFailsWithClearMessage() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok", proxy.missingFallback());
        IllegalStateException error = assertThrows(IllegalStateException.class, proxy::missingFallback);
        assertTrue(error.getMessage().contains("missing"), error.getMessage());
    }

    @Test
    void burstCapacityOverridesLimit() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals("ok", proxy.burst());
        assertEquals("ok", proxy.burst());
        assertEquals("ok", proxy.burst());
        assertThrows(ThrottleBlockedException.class, proxy::burst);
    }

    @Test
    void nonPositiveLimitRejected() {
        LimitedService proxy = proxy(new LimitedService());
        assertThrows(IllegalArgumentException.class, proxy::invalidLimit);
    }

    @Test
    void invalidPeriodRejected() {
        LimitedService proxy = proxy(new LimitedService());
        assertThrows(IllegalArgumentException.class, proxy::invalidPeriod);
    }

    @Test
    void globalCustomAlgorithmViaSpi() {
        // 全局算法设为 SPI 常过算法：所有方法超过 limit 仍放行
        LimitedService proxy = proxy(new LimitedService(), "starter-test-always-pass");
        for (int i = 0; i < 10; i++) {
            assertEquals("ok", proxy.limited());
        }
    }

    @Test
    void unknownGlobalAlgorithmRejected() {
        LimitedService proxy = proxy(new LimitedService(), "no-such-algorithm");
        assertThrows(IllegalArgumentException.class, proxy::limited);
    }

    @Test
    void classLevelAppliesToUnannotatedMethods() {
        // 类上限额 1：未单独声明的方法也受限
        ClassLevelService proxy = proxy(new ClassLevelService());
        assertEquals("ok", proxy.call());
        assertThrows(ThrottleBlockedException.class, proxy::call);
    }

    @Test
    void methodLevelFullyOverridesClassLevel() {
        ClassLevelService proxy = proxy(new ClassLevelService());
        // 方法级限额 3 完整覆盖类级限额 1
        assertEquals("ok", proxy.overridden());
        assertEquals("ok", proxy.overridden());
        assertEquals("ok", proxy.overridden());
        assertThrows(ThrottleBlockedException.class, proxy::overridden);
        // 同类未覆盖的方法仍按类级限额 1
        assertEquals("ok", proxy.call());
        assertThrows(ThrottleBlockedException.class, proxy::call);
    }

    @Test
    void classLevelKeyAndFallbackWork() {
        KeyedClassLevelService proxy = proxy(new KeyedClassLevelService());
        assertEquals("ok:a", proxy.call("a"));
        // 类级 key 隔离：b 不受 a 影响；a 超限走类级 fallback
        assertEquals("ok:b", proxy.call("b"));
        assertEquals("fallback:a", proxy.call("a"));
    }

    @Test
    void classLevelKeyWorksThroughJdkProxy() {
        // JDK 代理 + 类级 key：接口方法传入解析器时类级 key 不得丢失
        KeyedApi proxy = proxy((KeyedApi) new KeyedApiImpl());
        assertEquals("ok:a", proxy.call("a"));
        ThrottleBlockedException blocked = assertThrows(ThrottleBlockedException.class, () -> proxy.call("a"));
        assertEquals("a", blocked.getKey());
        assertEquals("ok:b", proxy.call("b"));
    }

    @Test
    void primitiveNarrowingFallbackRejected() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals(1L, proxy.primitiveNarrow());
        // int -> long 加宽在源码层合法，但反射装箱返回拆箱会 CCE，必须在定位阶段拒绝
        assertThrows(IllegalStateException.class, proxy::primitiveNarrow);
    }

    @Test
    void primitiveExactAndBoxedFallbackWork() {
        LimitedService proxy = proxy(new LimitedService());
        assertEquals(1L, proxy.primitiveExact());
        assertEquals(2L, proxy.primitiveExact());
        assertEquals(1L, proxy.primitiveBoxed());
        assertEquals(3L, proxy.primitiveBoxed());
    }

    @Test
    void throttleIgnoreExemptsClassLevelDefault() {
        ClassLevelService proxy = proxy(new ClassLevelService());
        // 豁免方法不受类级限额 1 约束
        for (int i = 0; i < 10; i++) {
            assertEquals("ok", proxy.ignored());
        }
        // 同类未豁免的方法仍按类级限额 1
        assertEquals("ok", proxy.call());
        assertThrows(ThrottleBlockedException.class, proxy::call);
    }

    @Test
    void conflictingIgnoreAndMethodLevelFailFast() {
        ConflictingService proxy = proxy(new ConflictingService());
        IllegalStateException error = assertThrows(IllegalStateException.class, proxy::call);
        assertTrue(error.getMessage().contains("conflicts"), error.getMessage());
        // 矛盾声明不缓存，后续调用仍报错
        assertThrows(IllegalStateException.class, proxy::call);
    }

    @Test
    void ignoreWithoutClassLevelIsNoop() {
        // 无类级注解时方法本就不会被拦截，豁免标记为无操作
        IgnoreOnlyService proxy = proxy(new IgnoreOnlyService());
        for (int i = 0; i < 10; i++) {
            assertEquals("ok", proxy.call());
        }
    }

    @Test
    void ignoreOnInterfaceMethodWorksWithJdkProxy() {
        IgnoredApi proxy = proxy((IgnoredApi) new IgnoredApiImpl());
        for (int i = 0; i < 10; i++) {
            assertEquals("ok", proxy.call());
        }
    }

    @Test
    void ignoreOnImplConflictsWithInterfaceMethodLevel() {
        // 豁免标记在实现方法、显式注解在接口方法，同样判定为矛盾声明
        ConflictApi proxy = proxy((ConflictApi) new ConflictApiImpl());
        assertThrows(IllegalStateException.class, proxy::call);
    }

    @Test
    void ignoreDoesNotLeakAcrossImplsSharingInterface() {
        // JDK 代理 + 类级注解 + 共享切面：实现 A 的豁免标记
        // 不得缓存到接口方法上导致实现 B 被静默放行
        ThrottleAspect aspect = new ThrottleAspect(new SpelThrottleKeyResolver(), Ordered.LOWEST_PRECEDENCE,
                "memory", "token-bucket");
        SharedApi ignoredImpl = proxyWith(aspect, (SharedApi) new SharedApiIgnoredImpl());
        SharedApi limitedImpl = proxyWith(aspect, (SharedApi) new SharedApiLimitedImpl());
        for (int i = 0; i < 5; i++) {
            assertEquals("ok", ignoredImpl.call());
        }
        assertEquals("ok", limitedImpl.call());
        assertThrows(ThrottleBlockedException.class, limitedImpl::call);
    }

    @Test
    void classLevelSettingDoesNotLeakAcrossImplsSharingInterface() {
        // JDK 代理 + 类级注解 + 共享切面：先调用实现的类级限额
        // 不得复用到同接口的另一实现（各自限额独立生效）
        ThrottleAspect aspect = new ThrottleAspect(new SpelThrottleKeyResolver(), Ordered.LOWEST_PRECEDENCE,
                "memory", "token-bucket");
        SharedApi strictImpl = proxyWith(aspect, (SharedApi) new SharedApiStrictImpl());
        SharedApi lenientImpl = proxyWith(aspect, (SharedApi) new SharedApiLenientImpl());
        assertEquals("ok", strictImpl.call());
        assertThrows(ThrottleBlockedException.class, strictImpl::call);
        for (int i = 0; i < 3; i++) {
            assertEquals("ok", lenientImpl.call());
        }
        assertThrows(ThrottleBlockedException.class, lenientImpl::call);
    }

    @Test
    void spelParameterNameResolvedFromImplThroughJdkProxy() {
        // JDK 代理传入接口方法，类级 SpEL key 引用实现类参数名：
        // 接口参数名（id）与实现参数名（userId）不一致时仍须解析成功
        NamedParamApi proxy = proxy((NamedParamApi) new NamedParamApiImpl());
        assertEquals("ok:a", proxy.call("a"));
        ThrottleBlockedException blocked = assertThrows(ThrottleBlockedException.class, () -> proxy.call("a"));
        assertEquals("a", blocked.getKey());
        assertEquals("ok:b", proxy.call("b"));
    }

    @Test
    void beanFactoryOverridesBuiltinAlgorithm() {
        // Bean 工厂覆盖内置 memory/token-bucket：超过 limit 仍放行
        LimitedService proxy = proxy(new LimitedService(), "memory", "token-bucket",
                List.of(alwaysPassBean("memory", "token-bucket")));
        for (int i = 0; i < 10; i++) {
            assertEquals("ok", proxy.limited());
        }
    }

    @Test
    void beanFactoryProvidesCustomProviderWithoutSpi() {
        // Bean 即注册：自定义提供者无需 services 文件，容器内声明即可用
        LimitedService proxy = proxy(new LimitedService(), "bean-test-store", "always-pass",
                List.of(alwaysPassBean("bean-test-store", "always-pass")));
        for (int i = 0; i < 10; i++) {
            assertEquals("ok", proxy.limited());
        }
        // 未注册该组合时回退 SPI 查找，未知组合必须拒绝
        LimitedService unregistered = proxy(new LimitedService(), "bean-test-store", "always-pass", List.of());
        assertThrows(IllegalArgumentException.class, unregistered::limited);
    }

    @Test
    void firstMatchingBeanFactoryWins() {
        // 多个 Bean 工厂按注入顺序取首个匹配者（自动配置层按 @Order 排序）
        ThrottlerFactory rejecting = new ThrottlerFactory() {
            @Override
            public String provider() {
                return "memory";
            }

            @Override
            public boolean supports(String algorithm) {
                return "token-bucket".equals(algorithm);
            }

            @Override
            public Throttler create(String algorithm, ThrottleConfig config, String key) {
                throw new IllegalStateException("should not be reached");
            }
        };
        LimitedService proxy = proxy(new LimitedService(), "memory", "token-bucket",
                List.of(alwaysPassBean("memory", "token-bucket"), rejecting));
        assertEquals("ok", proxy.limited());
    }

    /**
     * 构造指定（提供者，算法）维度永远放行的 Bean 工厂。
     */
    private static ThrottlerFactory alwaysPassBean(String provider, String algorithm) {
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
                return new AlwaysPassThrottlerFactory.AlwaysPassThrottler();
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target) {
        return proxy(target, "token-bucket");
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target, String algorithm) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new ThrottleAspect(new SpelThrottleKeyResolver(), Ordered.LOWEST_PRECEDENCE,
                "memory", algorithm));
        return (T) factory.getProxy();
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target, String provider, String algorithm, List<ThrottlerFactory> beanFactories) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new ThrottleAspect(new SpelThrottleKeyResolver(), Ordered.LOWEST_PRECEDENCE,
                provider, algorithm, beanFactories));
        return (T) factory.getProxy();
    }

    /**
     * 以共享切面实例织入 JDK 代理：同一接口的多个实现共用
     * 注解解析缓存，用于回归缓存键跨实现串用问题。
     */
    @SuppressWarnings("unchecked")
    private static <T> T proxyWith(ThrottleAspect aspect, T target) {
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(aspect);
        return (T) factory.getProxy();
    }

    /**
     * 覆盖各类注解配置的样例服务。周期取 1 小时，保证测试窗口内不补充许可。
     */
    public static class LimitedService {

        @Throttle(limit = 2, period = "1h")
        public String limited() {
            return "ok";
        }

        @Throttle(limit = 1, period = "1h", key = "#id")
        public String perKey(String id) {
            return "ok:" + id;
        }

        @Throttle(limit = 1, period = "1h", fallback = "onBlock")
        public String withFallback(String id) {
            return "ok:" + id;
        }

        private String onBlock(String id) {
            return "fallback:" + id;
        }

        @Throttle(limit = 1, period = "1h", fallback = "onBlockWithException")
        public String withExceptionFallback(String id) {
            return "ok:" + id;
        }

        private String onBlockWithException(String id, ThrottleBlockedException exception) {
            return "fallback:" + id + ":" + exception.getKey();
        }

        @Throttle(limit = 1, period = "1h", fallback = "checkedFallback")
        public String checkedException(String id) throws IOException {
            return "ok:" + id;
        }

        private String checkedFallback(String id) throws IOException {
            throw new IOException("fallback:" + id);
        }

        @Throttle(limit = 1, period = "1h", fallback = "checkedFallbackWithException")
        public String checkedExceptionWithParam(String id) throws IOException {
            return "ok:" + id;
        }

        private String checkedFallbackWithException(String id, ThrottleBlockedException exception) throws IOException {
            throw new IOException("fallback:" + id + ":" + exception.getKey());
        }

        @Throttle(limit = 1, period = "1h", fallback = "missing")
        public String missingFallback() {
            return "ok";
        }

        @Throttle(limit = 1, period = "1h", burstCapacity = 3)
        public String burst() {
            return "ok";
        }

        @Throttle(limit = 0)
        public String invalidLimit() {
            return "ok";
        }

        @Throttle(limit = 1, period = "abc")
        public String invalidPeriod() {
            return "ok";
        }

        @Throttle(limit = 1, period = "1h", fallback = "narrowFallback")
        public long primitiveNarrow() {
            return 1L;
        }

        private int narrowFallback() {
            return 1;
        }

        @Throttle(limit = 1, period = "1h", fallback = "exactFallback")
        public long primitiveExact() {
            return 1L;
        }

        private long exactFallback() {
            return 2L;
        }

        @Throttle(limit = 1, period = "1h", fallback = "boxedFallback")
        public long primitiveBoxed() {
            return 1L;
        }

        private Long boxedFallback() {
            return 3L;
        }
    }

    /** 类级注解服务：默认限额 1，overridden 方法级覆盖为 3，ignored 豁免。 */
    @Throttle(limit = 1, period = "1h")
    static class ClassLevelService {

        public String call() {
            return "ok";
        }

        @Throttle(limit = 3, period = "1h")
        public String overridden() {
            return "ok";
        }

        @ThrottleIgnore
        public String ignored() {
            return "ok";
        }
    }

    /** 矛盾声明服务：豁免标记与显式方法级注解同时存在。 */
    @Throttle(limit = 1, period = "1h")
    static class ConflictingService {

        @Throttle(limit = 2, period = "1h")
        @ThrottleIgnore
        public String call() {
            return "ok";
        }
    }

    /** 无类级注解服务：单独的豁免标记为无操作。 */
    static class IgnoreOnlyService {

        @ThrottleIgnore
        public String call() {
            return "ok";
        }
    }

    /** JDK 代理场景：豁免标记声明在接口方法上。 */
    interface IgnoredApi {

        @ThrottleIgnore
        String call();
    }

    /** 类级注解在实现类上，接口方法携带豁免标记。 */
    @Throttle(limit = 1, period = "1h")
    static class IgnoredApiImpl implements IgnoredApi {

        @Override
        public String call() {
            return "ok";
        }
    }

    /** 矛盾声明的接口变体：显式注解在接口方法上。 */
    interface ConflictApi {

        @Throttle(limit = 1, period = "1h")
        String call();
    }

    /** 豁免标记在实现方法上，与接口方法的显式注解矛盾（类级注解保证被拦截）。 */
    @Throttle(limit = 1, period = "1h")
    static class ConflictApiImpl implements ConflictApi {

        @Override
        @ThrottleIgnore
        public String call() {
            return "ok";
        }
    }

    /** 类级注解携带 key 与 fallback：验证类级配置完整生效。 */
    @Throttle(limit = 1, period = "1h", key = "#id", fallback = "onBlock")
    static class KeyedClassLevelService {

        public String call(String id) {
            return "ok:" + id;
        }

        private String onBlock(String id) {
            return "fallback:" + id;
        }
    }

    /** JDK 代理 + 类级 key 端到端回归：接口无注解。 */
    interface KeyedApi {

        String call(String id);
    }

    /** 类级 SpEL key 声明在实现类上。 */
    @Throttle(limit = 1, period = "1h", key = "#id")
    static class KeyedApiImpl implements KeyedApi {

        @Override
        public String call(String id) {
            return "ok:" + id;
        }
    }

    /** 缓存串用回归：同一接口的多个实现共享切面缓存。 */
    interface SharedApi {

        String call();
    }

    /** 实现 A：类级注解 + 方法豁免，豁免标记不得污染接口方法缓存。 */
    @Throttle(limit = 1, period = "1h")
    static class SharedApiIgnoredImpl implements SharedApi {

        @Override
        @ThrottleIgnore
        public String call() {
            return "ok";
        }
    }

    /** 实现 B：与 A 同接口，无豁免，必须仍受类级限额约束。 */
    @Throttle(limit = 1, period = "1h")
    static class SharedApiLimitedImpl implements SharedApi {

        @Override
        public String call() {
            return "ok";
        }
    }

    /** 实现 C：类级限额 1，先调用以将其配置写入缓存。 */
    @Throttle(limit = 1, period = "1h")
    static class SharedApiStrictImpl implements SharedApi {

        @Override
        public String call() {
            return "ok";
        }
    }

    /** 实现 D：类级限额 3，不得复用实现 C 的限额配置。 */
    @Throttle(limit = 3, period = "1h")
    static class SharedApiLenientImpl implements SharedApi {

        @Override
        public String call() {
            return "ok";
        }
    }

    /** 参数名回归：接口无注解且参数名（id）与实现类（userId）不一致。 */
    interface NamedParamApi {

        String call(String id);
    }

    /** 类级 SpEL key 引用实现类参数名；类级注解同时保证切入点按实现类匹配成功。 */
    @Throttle(limit = 1, period = "1h", key = "#userId")
    static class NamedParamApiImpl implements NamedParamApi {

        @Override
        public String call(String userId) {
            return "ok:" + userId;
        }
    }
}