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
package io.github.dingzihang.throttle.samples;

import io.github.dingzihang.throttle.AbstractThrottler;
import io.github.dingzihang.throttle.ThrottleConfig;
import io.github.dingzihang.throttle.Throttler;
import io.github.dingzihang.throttle.ThrottlerFactory;

/**
 * 自定义提供者示例工厂：同时演示两种注册路径。
 *
 * <ul>
 *   <li><b>SPI 路径</b>：通过 META-INF/services 文件注册，ServiceLoader
 *       经公开无参构造实例化，得到提供者 {@code spi-store}；</li>
 *   <li><b>Bean 路径</b>：在 {@link StarterSampleApplication} 中声明为
 *       {@code @Bean}，提供商标识与客户端由构造器注入，得到提供者
 *       {@code bean-store}（完全没有 services 注册）。</li>
 * </ul>
 *
 * <p>算法维度仅支持 {@code fixed-window}；计数委托给
 * {@link DemoStoreClient}，获取语义复用核心库的 {@link AbstractThrottler}。
 *
 * <p>注意：ServiceLoader 每次发现都会新建工厂实例，真实存储实现应
 * 读取全局预先配置的连接（参考 throttle-redis 的
 * {@code RedisThrottlers.configure} 模式），而不是像本示例这样
 * 在无参构造里自建客户端。
 *
 * @author dingzihang
 */
public final class DemoStoreThrottlerFactory implements ThrottlerFactory {

    private final String provider;

    private final DemoStoreClient client;

    /** SPI 路径：ServiceLoader 要求公开无参构造。 */
    public DemoStoreThrottlerFactory() {
        this("spi-store", new DemoStoreClient());
    }

    /**
     * Bean 路径：依赖由容器注入。
     *
     * @param provider 提供商标识
     * @param client 存储客户端
     */
    public DemoStoreThrottlerFactory(String provider, DemoStoreClient client) {
        this.provider = provider;
        this.client = client;
    }

    @Override
    public String provider() {
        return provider;
    }

    @Override
    public boolean supports(String algorithm) {
        return "fixed-window".equals(algorithm);
    }

    @Override
    public Throttler create(String algorithm, ThrottleConfig config, String key) {
        String storeKey = provider + ':' + key;
        return new AbstractThrottler(config.getTicker(), config.getLimit()) {
            @Override
            protected long tryReserve(int permits) {
                return client.tryAcquire(storeKey, config.getLimit(), config.getPeriod(), ticker, permits);
            }
        };
    }
}