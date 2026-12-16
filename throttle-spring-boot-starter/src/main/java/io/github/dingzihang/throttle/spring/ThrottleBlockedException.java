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

/**
 * 调用被限流且未配置降级方法时抛出的异常。
 *
 * <p>携带本次限流的 key，便于在全局异常处理器中定位被限流的资源；
 * 配置了 {@code fallback} 的方法不会抛出本异常，
 * 但降级方法可通过追加参数接收它。
 *
 * @author dingzihang
 * @since 0.1.0
 */
public class ThrottleBlockedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String key;

    /**
     * 构造限流异常。
     *
     * @param key 本次限流的 key，不可为 {@code null}
     */
    public ThrottleBlockedException(String key) {
        super("Request blocked by throttle, key: " + key);
        this.key = key;
    }

    /**
     * 返回本次限流的 key。
     *
     * @return 限流 key，永不为 {@code null}
     */
    public String getKey() {
        return key;
    }
}