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

import io.github.dingzihang.throttle.ThrottlerFactory;
import io.github.dingzihang.throttle.spring.ThrottleBlockedException;
import io.github.dingzihang.throttle.spring.annotation.Throttle;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * Spring Boot starter 注解式限流示例（最小 Web 应用）。
 *
 * <p>运行方式（二选一）：
 * <ul>
 *   <li>IDE 中直接运行本类；</li>
 *   <li>{@code mvn -pl throttle-samples -am package} 后
 *       {@code java -jar throttle-samples/target/throttle-samples-0.1.0.jar}。</li>
 * </ul>
 *
 * <p>启动后用 curl 观察限流效果：
 * <pre>
 * # 方法级全局限流 5 次/秒：快速连续执行，第 6 次起返回 429
 * for i in $(seq 1 8); do curl -s -o /dev/null -w "%{http_code}\n" localhost:8080/demo/global; done
 *
 * # 按用户限流 2 次/秒 + fallback：超限时返回 200 与降级文案，不同用户互不影响
 * curl localhost:8080/demo/user/alice
 * </pre>
 *
 * <p>自定义提供者演示（两种注册路径，限流行为一致，均为 5 次/秒）：
 * <pre>
 * # SPI 路径：工厂经 META-INF/services 注册（提供者 spi-store）
 * java -jar throttle-samples-0.1.0.jar --spring.profiles.active=spi-store
 *
 * # Bean 路径：工厂仅声明为 @Bean，无需 services 文件（提供者 bean-store）
 * java -jar throttle-samples-0.1.0.jar --spring.profiles.active=bean-store
 * </pre>
 *
 * @author dingzihang
 */
@SpringBootApplication
public class StarterSampleApplication {

    /**
     * 应用入口。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(StarterSampleApplication.class, args);
    }

    /**
     * Bean 即注册：存储客户端交给容器管理，再经构造器注入工厂——
     * SPI 的无参构造做不到这一点。
     *
     * @return 演示用存储客户端
     */
    @Bean
    public DemoStoreClient demoStoreClient() {
        return new DemoStoreClient();
    }

    /**
     * Bean 路径的工厂：提供者 bean-store 没有任何 services 注册，
     * 仍可经 throttle.provider=bean-store 选用（Bean 优先于 SPI）。
     *
     * @param client 容器注入的存储客户端
     * @return 自定义提供者工厂
     */
    @Bean
    public ThrottlerFactory beanStoreFactory(DemoStoreClient client) {
        return new DemoStoreThrottlerFactory("bean-store", client);
    }

    /**
     * 业务服务：限流注解打在 Bean 方法上，由代理拦截。
     * 注意同类内部自调用不会生效（与 @Transactional 相同）。
     */
    @Service
    public static class DemoService {

        /** 方法级全局限流：所有调用方共享 5 次/秒。 */
        @Throttle(limit = 5, period = "1s")
        public String global() {
            return "ok";
        }

        /** 按用户维度限流：SpEL key 取参数 userId，超限走 fallback 降级。 */
        @Throttle(limit = 2, period = "1s", key = "#userId", fallback = "onUserBlocked")
        public String perUser(String userId) {
            return "hello, " + userId;
        }

        /** 降级方法：参数列表与原方法一致，返回类型兼容。 */
        private String onUserBlocked(String userId) {
            return "busy for " + userId + ", try later";
        }
    }

    /** 演示接口。 */
    @RestController
    public static class DemoController {

        private final DemoService demoService;

        public DemoController(DemoService demoService) {
            this.demoService = demoService;
        }

        /** 全局限流演示：超限抛 ThrottleBlockedException，由下方处理器转 429。 */
        @GetMapping("/demo/global")
        public String global() {
            return demoService.global();
        }

        /** 按用户限流演示：超限返回 fallback 文案（HTTP 200）。 */
        @GetMapping("/demo/user/{userId}")
        public String perUser(@PathVariable String userId) {
            return demoService.perUser(userId);
        }
    }

    /** 未配置 fallback 的限流异常统一转 429，符合 HTTP 语义。 */
    @RestControllerAdvice
    public static class ThrottleExceptionHandler {

        /**
         * 处理限流拒绝异常。
         *
         * @param e 限流拒绝异常
         * @return 429 与提示信息
         */
        @ExceptionHandler(ThrottleBlockedException.class)
        public ResponseEntity<Map<String, String>> onBlocked(ThrottleBlockedException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("error", "rate limited", "key", e.getKey()));
        }
    }
}
