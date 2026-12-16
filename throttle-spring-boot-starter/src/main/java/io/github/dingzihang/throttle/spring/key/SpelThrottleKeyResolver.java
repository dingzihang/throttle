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
import org.springframework.aop.support.AopUtils;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 基于 SpEL 的默认限流 key 解析器。
 *
 * <p>注解 {@code key} 为空串时返回方法级默认 key
 * （类全限定名 + 方法签名，重载方法互不干扰）；
 * 非空时按 SpEL 表达式求值，支持 {@code #参数名}、{@code #p0}、
 * {@code #a0} 以及目标对象属性访问。注解查找结果以实现类具体方法为键
 * 缓存，表达式预解析并缓存，热路径不再重复扫描元注解；
 * 求值上下文按调用惰性加载参数。
 *
 * <p>注解查找与切面一致：方法级优先，方法上无注解时回退类级。
 * JDK 代理下传入的可能是接口方法，类级回退与默认 key 均定位到
 * 实现类上的具体方法，保证不同实现类不共享限流额度；
 * SpEL 参数名同样从实现类方法发现（接口 jar 常未开启
 * {@code -parameters}，实现类由宿主工程编译通常携带参数名）。
 *
 * <p>表达式结果为 {@code null} 时 key 为字符串 {@code "null"}，
 * 即所有空值调用共享同一限流维度。本类线程安全。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public class SpelThrottleKeyResolver implements ThrottleKeyResolver {

    private final ExpressionParser parser = new SpelExpressionParser();

    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();

    private final ConcurrentMap<String, Expression> expressionCache = new ConcurrentHashMap<>();

    /**
     * 注解 key 表达式查找缓存：以实现类具体方法为键（与切面一致，
     * 防止 JDK 代理下同接口不同实现的类级表达式跨实现串用），
     * 避免每次拦截都执行 merged-annotation 扫描。无注解时缓存空串。
     */
    private final ConcurrentMap<Method, String> keyExpressionCache = new ConcurrentHashMap<>();

    @Override
    public String resolve(Method method, Object[] args, Object target) {
        // JDK 代理下传入的可能是接口方法：定位实现类上的具体方法，
        // 使类级注解查找与默认 key 和切面的解析规则保持一致
        Method specificMethod = AopUtils.getMostSpecificMethod(method, target.getClass());
        String expression = keyExpressionCache.computeIfAbsent(specificMethod, m -> findKeyExpression(method, m));
        if (expression.isEmpty()) {
            return defaultKey(specificMethod);
        }
        Expression parsed = expressionCache.computeIfAbsent(expression, parser::parseExpression);
        // 参数名从实现类具体方法发现：接口方法可能无参数名信息（未开 -parameters）
        EvaluationContext context =
                new MethodBasedEvaluationContext(target, specificMethod, args, parameterNameDiscoverer);
        return Objects.toString(parsed.getValue(context), "null");
    }

    /**
     * 查找生效注解的 key 表达式（仅首次调用执行）：方法级优先，
     * 方法上无注解时回退实现类的类级注解（而非接口）；均无注解时返回空串。
     */
    private static String findKeyExpression(Method method, Method specificMethod) {
        Throttle throttle = AnnotatedElementUtils.findMergedAnnotation(method, Throttle.class);
        if (throttle == null) {
            throttle = AnnotatedElementUtils.findMergedAnnotation(specificMethod.getDeclaringClass(), Throttle.class);
        }
        return throttle != null ? throttle.key() : "";
    }

    /**
     * 方法级默认 key：类全限定名 + 方法名 + 参数类型列表，保证重载方法相互隔离。
     * 仅保留 {@code [a-zA-Z0-9._-]} 安全字符，其余字符经 {@link #sanitize(CharSequence)}
     * 双射编码转义，确保对 Redis、Kafka、RabbitMQ 等任意存储后端均合法。
     * 用户自定义 key（SpEL 求值结果）不做任何修改。
     */
    private static String defaultKey(Method method) {
        StringBuilder key = new StringBuilder(method.getDeclaringClass().getName())
                .append('#').append(method.getName()).append('(');
        Class<?>[] parameterTypes = method.getParameterTypes();
        for (int i = 0; i < parameterTypes.length; i++) {
            if (i > 0) {
                key.append(',');
            }
            key.append(parameterTypes[i].getName());
        }
        key.append(')');
        return sanitize(key);
    }

    /**
     * 将字符串中不属于 {@code [a-zA-Z0-9._-]} 的字符双射编码为安全字符：
     * 字面下划线转义为 {@code __}，其余不安全字符编码为 {@code _} + 4 位
     * 小写十六进制（如 {@code #} → {@code _0023}、{@code $} → {@code _0024}）。
     * 编码是单射：不同方法签名不会因归一化碰撞到同一 key
     * （如内部类的 {@code $} 与字面 {@code _}），避免不相关方法共享限流额度。
     */
    private static String sanitize(CharSequence raw) {
        StringBuilder safe = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-') {
                safe.append(c);
            } else if (c == '_') {
                safe.append("__");
            } else {
                safe.append('_');
                String hex = Integer.toHexString(c);
                for (int pad = hex.length(); pad < 4; pad++) {
                    safe.append('0');
                }
                safe.append(hex);
            }
        }
        return safe.toString();
    }
}