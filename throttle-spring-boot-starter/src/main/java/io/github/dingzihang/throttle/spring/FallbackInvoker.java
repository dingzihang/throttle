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

import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 降级方法定位与调用器。
 *
 * <p>在目标类（含父类）中按名称查找降级方法，接受两种签名：
 * 与原方法参数列表完全一致，或在末尾追加一个
 * {@link ThrottleBlockedException} 参数；返回类型须可赋值给原方法返回类型，
 * 双方均为原始类型时要求精确一致（避免反射装箱返回拆箱失败）。
 * 两种签名同时存在时优先选择参数完全一致的版本。
 * 降级方法抛出的异常按原始类型向调用方传播（受检异常不做包装），
 * 与镜像原方法 throws 声明的契约保持一致。
 * 定位结果按调用点缓存，仅首次调用承担反射查找开销。本类线程安全。
 *
 * @author dingzihang
 * @since 0.1.0
 */
final class FallbackInvoker {

    private final ConcurrentMap<String, Method> fallbackCache = new ConcurrentHashMap<>();

    /**
     * 调用降级方法。
     *
     * @param target 目标对象（非代理）
     * @param original 被限流的原方法
     * @param args 原调用实参
     * @param fallbackName 降级方法名
     * @param exception 本次限流异常，供追加参数形式的降级方法接收
     * @return 降级方法的返回值
     */
    Object invoke(Object target, Method original, Object[] args,
                  String fallbackName, ThrottleBlockedException exception) {
        String cacheKey = target.getClass().getName() + '#' + fallbackName + '#' + original;
        Method fallback = fallbackCache.computeIfAbsent(cacheKey,
                k -> findFallback(target.getClass(), original, fallbackName));
        Object[] actualArgs = fallback.getParameterCount() == original.getParameterCount()
                ? args
                : appendException(args, exception);
        try {
            return fallback.invoke(target, actualArgs);
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            return sneakyThrow(cause);
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("Fallback method not accessible: " + fallback, ex);
        }
    }

    /**
     * 将受检异常按原始类型重抛（sneaky-throw）。
     *
     * <p>降级方法允许镜像原方法的 throws 声明，受检异常必须以原始类型
     * 传播给调用方，不得包装为 {@link java.lang.reflect.UndeclaredThrowableException}，
     * 否则调用方按原方法 throws 声明捕获将失效。此处借助泛型擦除
     * 绕过编译期受检异常声明检查。
     *
     * @param cause 降级方法抛出的受检异常
     * @param <T> 伪装的非受检异常类型
     * @return 永不返回，仅为满足调用处的 return 语法
     */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> Object sneakyThrow(Throwable cause) throws T {
        throw (T) cause;
    }

    /**
     * 按签名规则定位降级方法，找不到或签名不合法时抛出带明确提示的异常。
     */
    private static Method findFallback(Class<?> targetClass, Method original, String fallbackName) {
        List<Method> candidates = new ArrayList<>();
        ReflectionUtils.doWithMethods(targetClass, method -> {
            if (method.isBridge() || method.isSynthetic() || !method.getName().equals(fallbackName)) {
                return;
            }
            if (!returnTypeCompatible(original.getReturnType(), method.getReturnType())) {
                return;
            }
            Class<?>[] params = method.getParameterTypes();
            Class<?>[] originalParams = original.getParameterTypes();
            boolean exactMatch = Arrays.equals(params, originalParams);
            boolean withException = params.length == originalParams.length + 1
                    && params[params.length - 1] == ThrottleBlockedException.class
                    && Arrays.equals(Arrays.copyOf(params, originalParams.length), originalParams);
            if (exactMatch || withException) {
                candidates.add(method);
            }
        });
        if (candidates.isEmpty()) {
            throw new IllegalStateException("Fallback method '" + fallbackName + "' not found on "
                    + targetClass.getName() + " for " + original
                    + "; expected the same parameter list as the original method,"
                    + " optionally followed by a ThrottleBlockedException parameter");
        }
        // doWithMethods 先遍历子类再遍历父类，首个精确匹配即最具体的实现
        Method chosen = candidates.get(0);
        for (Method candidate : candidates) {
            if (candidate.getParameterCount() == original.getParameterCount()) {
                chosen = candidate;
                break;
            }
        }
        ReflectionUtils.makeAccessible(chosen);
        return chosen;
    }

    /**
     * 返回类型兼容性判定：引用类型按可赋值性（含自动装箱）；
     * 双方均为原始类型时要求精确一致——源码级加宽（如 int 到 long）
     * 虽合法，但反射调用返回装箱值，代理按原签名拆箱时会抛
     * {@link ClassCastException}，故在定位阶段即拒绝。
     */
    private static boolean returnTypeCompatible(Class<?> original, Class<?> fallback) {
        if (original.isPrimitive() && fallback.isPrimitive()) {
            return original == fallback;
        }
        return ClassUtils.isAssignable(original, fallback);
    }

    private static Object[] appendException(Object[] args, ThrottleBlockedException exception) {
        Object[] extended = Arrays.copyOf(args, args.length + 1);
        extended[args.length] = exception;
        return extended;
    }
}