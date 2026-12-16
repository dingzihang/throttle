# throttle

[![Build](https://github.com/dingzihang/throttle/actions/workflows/ci.yml/badge.svg)](https://github.com/dingzihang/throttle/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.dingzihang/throttle-core.svg)](https://central.sonatype.com/artifact/io.github.dingzihang/throttle-core)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-8%2B-orange.svg)](https://adoptium.net/)

一个轻量级的 Java 节流（限流）组件，支持 Java 8+，核心仅依赖 SLF4J 日志门面，API 风格借鉴 Guava `RateLimiter`；另提供可选的 Spring Boot starter（注解式声明限流）与可选的 Redis 模块（分布式限流）。

[English](README.md) | 简体中文

## 模块结构

| 模块 | 基线 | 说明 |
|---|---|---|
| `throttle-core` | Java 8，仅依赖 SLF4J 门面 | 四种算法、`Throttle` 工厂、`ThrottlerFactory` SPI |
| `throttle-spring-boot-starter` | Java 17，Spring Boot 3.x / 4.x | `@Throttle` 注解、AOP 切面、SpEL key、fallback 降级、自动配置 |
| `throttle-redis` | Java 8，Lettuce | 分布式限流：四种算法均以 Lua 脚本在 Redis 中原子执行 |
| `throttle-samples` | Java 17 | 可运行使用示例（仅仓库内，**不发布**） |

## 特性

- **四种算法**：令牌桶、漏桶、固定窗口、滑动窗口计数
- **超轻依赖**——仅依赖 SLF4J 日志门面（仅 API），单个小型 jar，无后台线程
- **线程安全**：实例可在多线程间共享
- **Guava 风格 API**：静态工厂 + 流式建造者，支持非阻塞与阻塞获取
- **可测试性**：可注入单调时钟 `Ticker`，时间相关测试完全确定性
- **可扩展**：`ThrottlerFactory` SPI 支持接入自定义算法（如基于 Redis 的分布式限流）
- **Spring Boot starter**：`@Throttle` 注解 + SpEL key + fallback，兼容 Boot 3.x 与 4.x
- **分布式限流**：`throttle-redis` 通过原子 Lua 脚本在多节点间共享额度
- **Java 8+** 基线（核心模块），对 JPMS 友好（`Automatic-Module-Name`）

## 安装

核心模块（Maven）：

```xml
<dependency>
    <groupId>io.github.dingzihang</groupId>
    <artifactId>throttle-core</artifactId>
    <version>0.1.0</version>
</dependency>
```

Gradle：

```groovy
implementation 'io.github.dingzihang:throttle-core:0.1.0'
```

Spring Boot starter（用法见下方 [Spring Boot starter](#spring-boot-starter) 章节）：

```xml
<dependency>
    <groupId>io.github.dingzihang</groupId>
    <artifactId>throttle-spring-boot-starter</artifactId>
    <version>0.1.0</version>
</dependency>
```

Redis 分布式限流（用法见下方 [分布式限流](#分布式限流redis) 章节）：

```xml
<dependency>
    <groupId>io.github.dingzihang</groupId>
    <artifactId>throttle-redis</artifactId>
    <version>0.1.0</version>
</dependency>
```

## 快速开始

```java
import io.github.dingzihang.throttle.Throttle;
import io.github.dingzihang.throttle.Throttler;

import java.time.Duration;

// 每秒允许 100 个请求（令牌桶，初始满桶）
Throttler throttler = Throttle.tokenBucket(100, Duration.ofSeconds(1));

if (throttler.tryAcquire()) {
    handleRequest();
} else {
    rejectRequest(); // 超过限额，快速失败
}
```

### 获取许可的方式

```java
// 非阻塞：无可用许可时立即返回 false
boolean ok = throttler.tryAcquire();

// 一次获取多个许可
boolean ok2 = throttler.tryAcquire(5);

// 限时等待：最多等待 200ms
boolean ok3 = throttler.tryAcquire(1, Duration.ofMillis(200));

// 阻塞：直到获取到许可为止
throttler.acquire();
```

### 算法选型

| 算法 | 工厂方法 | 特点 |
|---|---|---|
| 令牌桶 | `Throttle.tokenBucket(limit, period)` | 平均速率平滑，允许突发至桶容量。**默认首选。** |
| 漏桶 | `Throttle.leakyBucket(limit, period)` | 严格容量约束，超出即拒绝，初始空桶。 |
| 固定窗口 | `Throttle.fixedWindow(limit, period)` | 最简单、开销最低；窗口边界处可能通过 2 倍限额。 |
| 滑动窗口 | `Throttle.slidingWindow(limit, period)` | 无边界突发；内存有界（每周期 10 个子桶）。 |

### 高级配置

```java
ThrottleConfig config = ThrottleConfig.builder()
        .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
        .limit(100)                          // 每周期持续速率
        .period(Duration.ofSeconds(1))
        .burstCapacity(200)                  // 允许突发至 200（仅令牌桶/漏桶生效）
        .build();

Throttler throttler = Throttle.create(config);
```

确定性测试可注入自定义 `Ticker`：

```java
ThrottleConfig config = ThrottleConfig.builder()
        .limit(10)
        .ticker(myFakeTicker)
        .build();
```

### 扩展：自定义实现（SPI）

内置实现不够用？实现 `ThrottlerFactory` 并通过 JDK `ServiceLoader`
机制注册，无需修改库代码。SPI 是二维的：`provider()` 管"限流在哪执行"，
`supports(algorithm)` 管"怎么计数"，不做拼接命名：

```java
public final class MyStoreThrottlerFactory implements ThrottlerFactory {

    @Override
    public String provider() {
        return "my-store"; // 提供者维度
    }

    @Override
    public boolean supports(String algorithm) {
        return "token-bucket".equals(algorithm); // 算法维度（纯算法名）
    }

    @Override
    public Throttler create(String algorithm, ThrottleConfig config, String key) {
        return new MyStoreThrottler(config, key);
    }
}
```

在 `META-INF/services/io.github.dingzihang.throttle.ThrottlerFactory`
文件中注册：

```
com.example.MyStoreThrottlerFactory
```

然后按（提供者，算法）二元组创建：

```java
Throttler throttler = Throttle.create("my-store", "token-bucket", config, "order-service");
// 按名称创建的重载等价于 memory 提供者：Throttle.create("token-bucket", config)
```

memory 提供者下内置名称优先于 SPI 中的同名注册；其他提供者完全由
SPI 工厂提供。`Throttler` 接口本身也是公开的，
不走 SPI 也可以自行实现或装饰（如叠加监控指标）。在 Spring Boot
starter 中，工厂还可以直接声明为 Spring Bean 完成注册——见下文
starter 扩展点。

## Spring Boot starter

`throttle-spring-boot-starter` 以核心库为底座，提供注解驱动的声明式限流。
**兼容 Spring Boot 3.x 与 4.x**（CI 双版本矩阵验证）；Spring 依赖全部
`provided`，运行时版本由你工程自己的 Boot BOM 决定。

前置条件：应用需自带 AOP 支持——Boot 3.x 引入 `spring-boot-starter-aop`，
Boot 4.x 引入 `spring-boot-starter-aspectj`。classpath 缺少 AspectJ 时
自动配置会静默退避，不报错。

```java
import io.github.dingzihang.throttle.spring.annotation.Throttle;

// 每秒 100 次，方法级全局限流
@Throttle(limit = 100, period = "1s")
public String handle(String userId) { ... }

// 按用户维度限流，并配置降级方法
@Throttle(limit = 10, period = "1s", key = "#userId", fallback = "onBlock")
public String handle(String userId) { ... }

private String onBlock(String userId) {
    return "系统繁忙，请稍后重试";
}
```

`@Throttle` 也可以声明在**类**上：作为本类所有方法的默认限流配置；
方法上也有声明时，方法级完整覆盖类级（不做属性合并）；
个别方法可用 `@ThrottleIgnore` 豁免类级默认配置：

```java
@Throttle(limit = 10, period = "1s")   // 本类所有方法的默认限流
@RestController
public class OrderController {

    @ThrottleIgnore                     // 豁免类级默认，不限流
    public String list() { ... }

    @Throttle(limit = 100, period = "1s")  // 方法级优先
    public String hot() { ... }

    public String create() { ... }      // 继承类级，按 10 次/秒限流
}
```

`@ThrottleIgnore` 仅用于豁免类级默认配置；与显式的方法级 `@Throttle`
同时声明属于矛盾配置，首次调用即抛出 `IllegalStateException`（fail-fast）。

注解属性：

| 属性 | 默认值 | 说明 |
|---|---|---|
| `limit` | `1` | 每周期许可数，必须为正数 |
| `period` | `"1s"` | 支持 `"500ms"`、`"1s"`、`"1h"` 及 ISO-8601（`"PT1S"`） |
| `burstCapacity` | `-1` | 突发容量（仅令牌桶/漏桶）；`-1` 表示沿用核心默认 |
| `key` | `""` | SpEL 表达式（`#userId`、`#p0`）；空串表示方法级全局限流 |
| `fallback` | `""` | 降级方法名；空串表示被限流时抛 `ThrottleBlockedException` |

降级方法位于目标类（含父类）中，参数列表与原方法一致，或在末尾追加一个
`ThrottleBlockedException` 参数；返回类型须兼容（双方均为原始类型时须精确一致，
不支持 `int` → `long` 这类加宽）。

**Key 安全字符契约**：未指定 `key` 时自动生成的默认 key（类名 + 方法签名）
仅包含 `[a-zA-Z0-9._-]`，特殊字符经**双射编码**转义（字面 `_` → `__`，
其余不安全字符 → `_` + 4 位十六进制，如 `#` → `_0023`），不同方法签名
不会因归一化碰撞共享额度，且对 Redis、Kafka、RabbitMQ 等任意存储后端均合法。
用户自定义的 key（SpEL 求值结果或自定义
`ThrottleKeyResolver` 返回值）**不做任何修改**，原样透传——若目标存储有
字符限制，由用户自行保证。

配置项：

```yaml
throttle:
  enabled: true        # 设为 false 可整体关闭自动配置
  order: 2147483646    # 切面优先级（默认略高于最低，先于事务等切面执行，被拒请求不开事务）
  algorithm: token-bucket  # 全局算法（纯算法名），默认 token-bucket，可省略
  provider: memory      # memory（默认）| redis —— 与算法正交的提供者维度
  registry-maximum-size: 100000  # 节流器缓存容量上限（动态 key 兜底），可省略
```

`algorithm` 与 `provider` 是两个独立维度：算法管"怎么计数"，提供者管
"限流在哪执行"。starter 将二者原样透传给核心库的二维 SPI 查找，
因此**不改注解，一行配置在内存与 Redis 之间切换**：

```yaml
# application-prod.yml（需 classpath 上有 throttle-redis，
# 且启动时已调用 RedisThrottlers.configure(...)；漏配时应用启动即快速失败）
throttle:
  algorithm: sliding-window
  provider: redis
```

`throttle.algorithm` 默认 `token-bucket`，零配置即可开箱即用；
显式设为空白值时应用启动快速失败。配置值支持
Spring Environment 解析的 `${...}` 占位符（如
`algorithm: ${THROTTLE_ALGORITHM:token-bucket}`）。

扩展点：

- **`ThrottleKeyResolver` Bean**——替换默认 SpEL 解析器，按租户、IP 等上下文维度限流；
- **`fallback` 属性**——方法级降级，代替抛异常；
- **核心库 `ThrottlerFactory` SPI**——自定义算法通过 `throttle.algorithm`
  （SPI 名）直接接入；需要全局预配置的提供者可覆写 `checkReady()`，
  starter 启动时即校验就绪状态（快速失败）；
- **`ThrottlerFactory` Bean**——Bean 即注册：容器内声明的工厂 Bean
  **优先于内置算法与 SPI** 被采用（按 `@Order` 排序，首个匹配者生效）。
  无需 `META-INF/services` 文件，且可通过构造器注入连接等依赖。
  仅 starter 提供——核心库 `Throttle.create` 保持纯 `ServiceLoader`。
  注意：容器内**所有** `ThrottlerFactory` Bean 都会在启动时被实例化
  并参与匹配（含 `@Lazy` 声明的），请确保无关工厂 Bean 无副作用、
  不会构造失败。

`ThrottleKeyResolver` 示例——组合多维度限流（用户 + 类 + 方法 + 参数 + IP），
注册 Bean 即替换默认 SpEL 解析器：

```java
@Bean
public ThrottleKeyResolver compositeKeyResolver() {
    return (method, args, target) -> {
        String ip = ((ServletRequestAttributes) RequestContextHolder
                .getRequestAttributes()).getRequest().getRemoteAddr();
        String user = SecurityContextHolder.getContext()
                .getAuthentication().getName();
        // key = 用户:类.方法:参数:IP，各维度独立隔离
        return user + ":" + method.getDeclaringClass().getSimpleName()
                + "." + method.getName() + ":" + args[0] + ":" + ip;
    };
}
```

`ThrottlerFactory` Bean 示例：

```java
@Bean
ThrottlerFactory myStoreFactory(MyClient client) { // 构造器注入，无需 SPI 文件
    return new MyStoreThrottlerFactory(client);
}
// 再通过 throttle.provider=my-store（与/或 throttle.algorithm）选用
```

注意事项：

- 与 `@Transactional`、`@Cacheable` 相同，**同类内部自调用不会被拦截**（不走代理）；
- 动态 key（如 `key = "#userId"`）每个不同取值对应一个节流器实例；
  注册表按条目空闲过期（静默期由注解的 limit/period 推导，活跃 key 不会被过期淘汰）
  并设默认 10 万条目容量上限兜底（`throttle.registry-maximum-size` 可调），内存有界；
- 内置算法是**进程内**限流；集群级额度请引入 `throttle-redis` 并设
  `throttle.provider: redis`；
- Spring Framework 7 内置的 `@ConcurrencyLimit` 限制的是**并发数**（信号量语义），
  `@Throttle` 限制的是**时间维度速率**（QPS 语义），两者互补可叠加使用。

## 分布式限流（Redis）

`throttle-redis` 在 Redis 上实现全部四种算法：每种算法对应一个 Lua 脚本，
状态转移在**服务端原子执行**，共享同一键的所有节点从同一份额度中扣减。
时钟取 Redis 服务器 `TIME`（不受应用节点时钟漂移影响）；状态键带 TTL，
空闲资源自动清理。

编程式用法：

```java
RedisThrottler throttler = RedisThrottler.builder()
        .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
        .limit(100)
        .period(Duration.ofSeconds(1))
        .key("throttle:order-service")
        .executor(new LettuceRedisScriptExecutor(connection)) // 你的 Lettuce 连接
        .failurePolicy(FailurePolicy.FAIL_OPEN)               // 默认值
        .build();
```

SPI 用法——启动时配置一次，此后（`redis`，算法名）组合处处可用：

```java
RedisThrottlers.configure(new LettuceRedisScriptExecutor(connection));

Throttler t = Throttle.create("redis", "token-bucket", config, "order-service");
```

```java
// classpath 上有 starter 时，配置也能直接用：
// throttle.algorithm=sliding-window + throttle.provider=redis
@Throttle(limit = 100, period = "1s", key = "#userId")
public String handle(String userId) { ... }
```

可用组合：提供者 `redis` 搭配任意内置算法名（`token-bucket`、`leaky-bucket`、
`fixed-window`、`sliding-window`）。键默认带 `throttle:` 前缀（可通过
`RedisThrottlers.configure` 自定义）。

注意事项：

- **服务端版本**：要求 **Redis 5.0+**——脚本在写命令前调用 `TIME`，
  依赖效果复制（5.0 起默认开启）；Redis 3.2–4.x 下脚本会报错，
  且被 `FAIL_OPEN` 静默放行；
- **失败策略**：Redis 不可用时，`FAIL_OPEN`（默认）放行请求保业务可用性；
  `FAIL_CLOSED` 拒绝，限时获取 `tryAcquire(timeout)` 在超时范围内重试，
  无超时的 `acquire()` 在故障持续期间不会返回，请优先使用限时获取；
- **超时前提**：失败策略在命令抛异常**之后**才生效，降级时延等于客户端
  命令超时（Lettuce 默认 60 秒，故障时会拖垮业务线程池）。务必配置短超时：
  连接级 `ClientOptions.timeoutOptions` / `connection.setTimeout(...)`，或使用
  `new LettuceRedisScriptExecutor(connection, Duration.ofMillis(200))`
  按命令限时（推荐 100–500ms，超时即按失败策略降级）；
- **扩展点**：`RedisScriptExecutor` 是函数式接口——可换成 Jedis/Redisson
  实现或叠加监控装饰，算法代码无需改动；
- **依赖说明**：`lettuce-core` 为 *optional* 依赖——默认执行器
  `LettuceRedisScriptExecutor` 需 classpath 上有 Lettuce（Boot 的
  `spring-boot-starter-data-redis` 默认包含）；换用 Jedis/Redisson
  执行器时不会被传递引入 Lettuce/Netty；
- **脚本缓存**：默认执行器对每段脚本仅首次 `SCRIPT LOAD`，后续走
  `EVALSHA`，NOSCRIPT 时自动回退 `EVAL`——热路径仅传输 40 字符摘要；
- 每次获取是一次 Redis 往返；热点路径请评估进程内限流（或两级限流）是否更合适。

## 使用示例

仓库内的 `throttle-samples` 模块（不发布到 Maven Central）提供三个可运行示例：

| 示例 | 演示内容 | 运行方式 |
|---|---|---|
| `CoreSamples` | 编程式 API：突发与补充、四种算法对比、限时等待 | 直接运行 `main` 方法，无需外部服务 |
| `StarterSampleApplication` | 最小 Boot Web 应用：全局限流返回 429、按用户 SpEL key + fallback 降级；自定义提供者的 SPI 与 Bean 双注册路径 | `./mvnw -pl throttle-samples -am package -DskipTests` 后 `java -jar throttle-samples/target/throttle-samples-0.1.0.jar`，再 `curl localhost:8080/demo/global` |
| `RedisSamples` | 两个“节点”共享全局额度、按资源键隔离 | 需要 `redis://localhost:6379`（或第一个参数传入 URI） |

`StarterSampleApplication` 还演示了自定义提供者的两种注册路径：启动时追加
`--spring.profiles.active=spi-store`（工厂经 `META-INF/services` 注册）或
`bean-store`（工厂声明为 `@Bean` 并构造器注入客户端，无需 services 文件），
两者限流行为一致。

## 日志

组件通过 **SLF4J 门面**输出日志，不绑定任何实现：Spring Boot 应用无需
额外配置，日志自动接入宿主的 Logback/Log4j2；纯 Java 应用可按需引入
任意 SLF4J 绑定，无绑定时自动退化为 NOP（不影响功能）。

日志点位与级别：

| 级别 | 内容 |
|---|---|
| `WARN` | Redis 脚本执行失败及失败策略决策（含异常堆栈与 key） |
| `INFO` | 启动期一次性装配事件：starter 自动配置生效、`RedisThrottlers.configure` 完成 |
| `DEBUG` | 每次限流判定结果（通过/拒绝、许可数、重试等待建议）、节流器创建来源（内置/SPI/Bean 工厂）、切面拦截明细 |

判定明细默认不输出，需要排查时开启一行配置即可：

```yaml
logging:
  level:
    io.github.dingzihang.throttle: debug
```

热路径日志均经 `isDebugEnabled` 保护，关闭时零开销。

## 语义与保证

- `permits` 必须为正数；`permits <= 0` 抛出 `IllegalArgumentException`。
- 请求超过容量的许可数永远无法成功：`tryAcquire` 返回 `false`，`acquire` 抛出 `IllegalArgumentException`。
- `tryAcquire(permits, timeout)` 被中断时恢复中断标记并返回 `false`；`acquire` 抛出 `InterruptedException`。
- 所有状态在实例锁内惰性计算——没有定时任务、没有守护线程。
- 这是**进程内**限流器。跨节点分布式限流请使用 `throttle-redis` 模块，或通过 SPI 接入其他共享存储算法。

## 本地构建

全量构建需要 **JDK 17+**（starter 目标为 Java 17）；单独构建 `throttle-core`
仍可使用 JDK 8。使用 Maven Wrapper：

```bash
./mvnw verify              # 构建并运行全部测试
./mvnw -pl throttle-core test                                  # 仅核心模块（JDK 8+）
./mvnw -pl throttle-spring-boot-starter -am test -Dspring-boot.version=4.0.10  # Boot 4 兼容性验证
./mvnw -pl throttle-redis -am test                             # Redis 测试（需 Docker）
./mvnw -P release deploy   # 维护者：签名并发布到 Maven Central
```

## 参与贡献

欢迎贡献！提交 Issue 或 PR 前请阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 与
[行为准则](CODE_OF_CONDUCT.md)。

## 许可证

基于 [Apache License 2.0](LICENSE) 开源，归属声明见 [NOTICE](NOTICE)。