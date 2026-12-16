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
package io.github.dingzihang.throttle.spring.key;

import io.github.dingzihang.throttle.spring.annotation.Throttle;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SpelThrottleKeyResolver} 单元测试：
 * 参数名/索引取值、默认 key、空值与表达式缓存、
 * JDK 代理下接口方法的类级回退与实现类隔离。
 */
class SpelThrottleKeyResolverTest {

    private final SpelThrottleKeyResolver resolver = new SpelThrottleKeyResolver();

    private final SampleService target = new SampleService();

    @Test
    void resolvesByParameterName() throws NoSuchMethodException {
        String key = resolver.resolve(method("byName", String.class), new Object[]{"u1"}, target);
        assertEquals("u1", key);
    }

    @Test
    void resolvesByParameterIndex() throws NoSuchMethodException {
        String key = resolver.resolve(method("byIndex", String.class), new Object[]{"u2"}, target);
        assertEquals("u2", key);
    }

    @Test
    void defaultKeyContainsClassAndSignature() throws NoSuchMethodException {
        String key = resolver.resolve(method("global", String.class), new Object[]{"u1"}, target);
        // 特殊字符双射编码：$ → _0024、# → _0023、( → _0028、) → _0029，仅保留 [a-zA-Z0-9._-]
        assertEquals("io.github.dingzihang.throttle.spring.key.SpelThrottleKeyResolverTest_0024SampleService"
                + "_0023global_0028java.lang.String_0029", key);
    }

    @Test
    void defaultKeyOnlyContainsSafeCharacters() throws NoSuchMethodException {
        String key = resolver.resolve(method("global", String.class), new Object[]{"u1"}, target);
        assertTrue(key.matches("[a-zA-Z0-9._-]+"), "key contains unsafe characters: " + key);
    }

    @Test
    void userDefinedKeyIsNotModified() throws NoSuchMethodException {
        // 用户自定义 key 含特殊字符时原样透传，不做任何替换
        String key = resolver.resolve(method("specialKey", String.class), new Object[]{"a$b#c(d)"}, target);
        assertEquals("a$b#c(d)", key);
    }

    @Test
    void overloadedMethodsHaveDistinctDefaultKeys() throws NoSuchMethodException {
        String withArg = resolver.resolve(method("global", String.class), new Object[]{"u1"}, target);
        String noArg = resolver.resolve(method("global"), new Object[]{}, target);
        assertNotEquals(withArg, noArg);
    }

    @Test
    void bijectiveEncodingAvoidsSanitizeCollision() throws NoSuchMethodException {
        // 碰撞回归：内部类分隔符 $ 与字面 _ 在旧的"统一替换下划线"方案下
        // 会归一化为同一 key；双射编码后必须不同，不共享限流额度
        Method inner = Collision$Inner.class.getMethod("call");
        Method literal = Collision_Inner.class.getMethod("call");
        String first = resolver.resolve(inner, new Object[]{}, new Collision$Inner());
        String second = resolver.resolve(literal, new Object[]{}, new Collision_Inner());
        assertNotEquals(first, second);
    }

    @Test
    void nullArgumentResolvesToNullLiteral() throws NoSuchMethodException {
        String key = resolver.resolve(method("byName", String.class), new Object[]{null}, target);
        assertEquals("null", key);
    }

    @Test
    void repeatedResolutionIsStable() throws NoSuchMethodException {
        Method method = method("byName", String.class);
        String first = resolver.resolve(method, new Object[]{"u1"}, target);
        String second = resolver.resolve(method, new Object[]{"u1"}, target);
        assertEquals(first, second);
    }

    @Test
    void interfaceMethodFallsBackToImplClassLevelKey() throws NoSuchMethodException {
        // JDK 代理场景：传入接口方法，类级 key 应取自实现类而非接口
        Method interfaceMethod = KeyedApi.class.getMethod("call", String.class);
        String key = resolver.resolve(interfaceMethod, new Object[]{"u1"}, new KeyedApiImpl());
        assertEquals("u1", key);
    }

    @Test
    void distinctImplsOfSameInterfaceHaveDistinctDefaultKeys() throws NoSuchMethodException {
        // 同接口不同实现：默认 key 基于实现类，不共享限流额度
        Method interfaceMethod = PlainApi.class.getMethod("call");
        String first = resolver.resolve(interfaceMethod, new Object[]{}, new PlainApiImplA());
        String second = resolver.resolve(interfaceMethod, new Object[]{}, new PlainApiImplB());
        assertNotEquals(first, second);
    }

    @Test
    void parameterNamesDiscoveredFromImplMethod() throws NoSuchMethodException {
        // JDK 代理场景：传入接口方法，SpEL 参数名须从实现类方法发现；
        // 接口参数名（id）与实现（userId）不一致时 #userId 仍须解析成功
        Method interfaceMethod = NamedParamApi.class.getMethod("call", String.class);
        String key = resolver.resolve(interfaceMethod, new Object[]{"u1"}, new NamedParamApiImpl());
        assertEquals("u1", key);
    }

    private static Method method(String name, Class<?>... parameterTypes) throws NoSuchMethodException {
        return SampleService.class.getMethod(name, parameterTypes);
    }

    /**
     * 注解样例服务，仅用于反射取方法。
     */
    public static class SampleService {

        @Throttle(limit = 1, key = "#userId")
        public String byName(String userId) {
            return userId;
        }

        @Throttle(limit = 1, key = "#p0")
        public String byIndex(String userId) {
            return userId;
        }

        @Throttle(limit = 1)
        public String global(String userId) {
            return userId;
        }

        @Throttle(limit = 1)
        public String global() {
            return "x";
        }

        @Throttle(limit = 1, key = "#p0")
        public String specialKey(String raw) {
            return raw;
        }
    }

    /** JDK 代理回归样例：接口无注解，类级 key 声明在实现类上。 */
    interface KeyedApi {

        String call(String id);
    }

    /** 实现类携带类级 SpEL key。 */
    @Throttle(limit = 1, key = "#id")
    static class KeyedApiImpl implements KeyedApi {

        @Override
        public String call(String id) {
            return id;
        }
    }

    /** 默认 key 隔离样例：接口无注解。 */
    interface PlainApi {

        String call();
    }

    /** 实现 A：类级注解无 key，走默认 key。 */
    @Throttle(limit = 1)
    static class PlainApiImplA implements PlainApi {

        @Override
        public String call() {
            return "a";
        }
    }

    /** 实现 B：与 A 同接口同配置，默认 key 必须不同。 */
    @Throttle(limit = 1)
    static class PlainApiImplB implements PlainApi {

        @Override
        public String call() {
            return "b";
        }
    }

    /** 参数名回归样例：注解在接口方法，SpEL 引用实现类参数名。 */
    interface NamedParamApi {

        @Throttle(limit = 1, key = "#userId")
        String call(String id);
    }

    /** 实现类参数名（userId）与接口（id）不一致。 */
    static class NamedParamApiImpl implements NamedParamApi {

        @Override
        public String call(String userId) {
            return userId;
        }
    }

    /** 碰撞回归样例：类名含内部类分隔符 $。 */
    static class Collision$Inner {

        public String call() {
            return "inner";
        }
    }

    /** 碰撞回归样例：类名含字面 _，旧方案下与 Collision$Inner 归一化后同 key。 */
    static class Collision_Inner {

        public String call() {
            return "literal";
        }
    }
}