# throttle

[![Build](https://github.com/dingzihang/throttle/actions/workflows/ci.yml/badge.svg)](https://github.com/dingzihang/throttle/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.dingzihang/throttle-core.svg)](https://central.sonatype.com/artifact/io.github.dingzihang/throttle-core)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-8%2B-orange.svg)](https://adoptium.net/)

A lightweight throttling (rate limiting) library for Java 8+ whose core depends only on the SLF4J logging facade, in the spirit of Guava's `RateLimiter`, with an optional Spring Boot starter for annotation-driven rate limiting and an optional Redis module for distributed limiting.

English | [简体中文](README.zh-CN.md)

## Modules

| Module | Baseline | Description |
|---|---|---|
| `throttle-core` | Java 8, only the SLF4J facade | Algorithms, `Throttle` factory, `ThrottlerFactory` SPI |
| `throttle-spring-boot-starter` | Java 17, Spring Boot 3.x / 4.x | `@Throttle` annotation, AOP, SpEL keys, fallback, auto-configuration |
| `throttle-redis` | Java 8, Lettuce | Distributed limiting: all four algorithms executed atomically in Redis via Lua |
| `throttle-samples` | Java 17 | Runnable usage samples (in-repo only, **not published**) |

## Features

- **Four algorithms**: token bucket, leaky bucket, fixed window, sliding window counter
- **Ultra-light dependencies** — only the SLF4J logging facade (API only), a single small jar, no background threads
- **Thread-safe** instances, safe to share across threads
- **Guava-style API**: static factory + fluent builder, non-blocking and blocking acquisition
- **Testable**: injectable monotonic `Ticker` for deterministic time-based tests
- **Extensible**: `ThrottlerFactory` SPI to plug in custom algorithms (e.g. Redis-based distributed throttling)
- **Spring Boot starter**: `@Throttle` annotation with SpEL keys and fallback, compatible with Boot 3.x and 4.x
- **Distributed limiting**: `throttle-redis` shares quotas across nodes via atomic Lua scripts
- **Java 8+** baseline (core), JPMS-friendly (`Automatic-Module-Name`)

## Installation

Core (Maven):

```xml
<dependency>
    <groupId>io.github.dingzihang</groupId>
    <artifactId>throttle-core</artifactId>
    <version>0.1.0</version>
</dependency>
```

Gradle:

```groovy
implementation 'io.github.dingzihang:throttle-core:0.1.0'
```

Spring Boot starter (see [Spring Boot starter](#spring-boot-starter) below):

```xml
<dependency>
    <groupId>io.github.dingzihang</groupId>
    <artifactId>throttle-spring-boot-starter</artifactId>
    <version>0.1.0</version>
</dependency>
```

Redis distributed limiting (see [Distributed rate limiting](#distributed-rate-limiting-redis) below):

```xml
<dependency>
    <groupId>io.github.dingzihang</groupId>
    <artifactId>throttle-redis</artifactId>
    <version>0.1.0</version>
</dependency>
```

## Quick start

```java
import io.github.dingzihang.throttle.Throttle;
import io.github.dingzihang.throttle.Throttler;

import java.time.Duration;

// Allow 100 requests per second (token bucket, starts full)
Throttler throttler = Throttle.tokenBucket(100, Duration.ofSeconds(1));

if (throttler.tryAcquire()) {
    handleRequest();
} else {
    rejectRequest(); // over the limit, fail fast
}
```

### Acquisition styles

```java
// Non-blocking: returns false immediately when no permit is available
boolean ok = throttler.tryAcquire();

// Multiple permits at once
boolean ok2 = throttler.tryAcquire(5);

// Bounded wait: wait up to 200ms for a permit
boolean ok3 = throttler.tryAcquire(1, Duration.ofMillis(200));

// Blocking: wait until a permit is available
throttler.acquire();
```

### Choosing an algorithm

| Algorithm | Factory | Characteristics |
|---|---|---|
| Token bucket | `Throttle.tokenBucket(limit, period)` | Smooth average rate, allows bursts up to capacity. **Best default.** |
| Leaky bucket | `Throttle.leakyBucket(limit, period)` | Strict capacity bound; excess demand is rejected, bucket starts empty. |
| Fixed window | `Throttle.fixedWindow(limit, period)` | Simplest and cheapest; may allow up to 2× limit around window boundaries. |
| Sliding window | `Throttle.slidingWindow(limit, period)` | No boundary burst; bounded memory (10 sub-buckets per period). |

### Advanced configuration

```java
ThrottleConfig config = ThrottleConfig.builder()
        .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
        .limit(100)                          // sustained permits per period
        .period(Duration.ofSeconds(1))
        .burstCapacity(200)                  // allow bursts up to 200 (token/leaky bucket only)
        .build();

Throttler throttler = Throttle.create(config);
```

For deterministic tests, inject a custom `Ticker`:

```java
ThrottleConfig config = ThrottleConfig.builder()
        .limit(10)
        .ticker(myFakeTicker)
        .build();
```

### Extension: custom implementations (SPI)

Built-in implementations not enough? Implement `ThrottlerFactory` and register
it via the JDK `ServiceLoader` mechanism — no library code changes needed.
The SPI is two-dimensional: `provider()` decides *where* throttling executes,
`supports(algorithm)` decides *how* to count — no concatenated names:

```java
public final class MyStoreThrottlerFactory implements ThrottlerFactory {

    @Override
    public String provider() {
        return "my-store"; // provider dimension
    }

    @Override
    public boolean supports(String algorithm) {
        return "token-bucket".equals(algorithm); // algorithm dimension (plain name)
    }

    @Override
    public Throttler create(String algorithm, ThrottleConfig config, String key) {
        return new MyStoreThrottler(config, key);
    }
}
```

Register it in
`META-INF/services/io.github.dingzihang.throttle.ThrottlerFactory`:

```
com.example.MyStoreThrottlerFactory
```

Then create it by the (provider, algorithm) pair:

```java
Throttler throttler = Throttle.create("my-store", "token-bucket", config, "order-service");
// name-only overloads mean memory provider: Throttle.create("token-bucket", config)
```

Under the `memory` provider, built-in names take precedence over SPI registrations
with the same name; other providers are served entirely by SPI factories.
The `Throttler` interface itself is also public, so you can implement or
decorate it (e.g. add metrics) without the SPI. In the Spring Boot starter,
factories can also be registered as plain Spring beans — see the starter
extension points below.

## Spring Boot starter

`throttle-spring-boot-starter` builds on the core library and provides
annotation-driven rate limiting. **Compatible with Spring Boot 3.x and 4.x**
(verified by a CI matrix); all Spring dependencies are `provided`, so the
runtime versions are decided by your own Boot BOM.

Prerequisite: your application must bring AOP support —
`spring-boot-starter-aop` (Boot 3.x) or `spring-boot-starter-aspectj` (Boot 4.x).
Without AspectJ on the classpath the auto-configuration silently backs off.

```java
import io.github.dingzihang.throttle.spring.annotation.Throttle;

// 100 requests per second, method-wide
@Throttle(limit = 100, period = "1s")
public String handle(String userId) { ... }

// Per-user limiting with a fallback method
@Throttle(limit = 10, period = "1s", key = "#userId", fallback = "onBlock")
public String handle(String userId) { ... }

private String onBlock(String userId) {
    return "busy, try later";
}
```

`@Throttle` can also be placed on a **class**: it then applies to every
method of that class as the default, and a method-level annotation fully
overrides the class-level one (no attribute merging). Individual methods
can opt out of the class-level default with `@ThrottleIgnore`:

```java
@Throttle(limit = 10, period = "1s")   // default for all methods in this class
@RestController
public class OrderController {

    @ThrottleIgnore                     // exempt from the class-level default
    public String list() { ... }

    @Throttle(limit = 100, period = "1s")  // method-level wins
    public String hot() { ... }

    public String create() { ... }      // inherits the class-level 10/s
}
```

`@ThrottleIgnore` only exempts the class-level default; declaring it together
with an explicit method-level `@Throttle` is a contradictory configuration and
fails fast with an `IllegalStateException` on the first invocation.

Annotation attributes:

| Attribute | Default | Description |
|---|---|---|
| `limit` | `1` | Permits per period, must be positive |
| `period` | `"1s"` | `"500ms"`, `"1s"`, `"1h"` or ISO-8601 (`"PT1S"`) |
| `burstCapacity` | `-1` | Burst capacity (token/leaky bucket); `-1` = core default |
| `key` | `""` | SpEL expression (`#userId`, `#p0`); empty = method-wide |
| `fallback` | `""` | Fallback method name; empty = throw `ThrottleBlockedException` |

The fallback method lives in the target class (superclasses included), takes
the same parameter list as the original method — optionally followed by a
`ThrottleBlockedException` parameter — and must have a compatible return type
(primitive return types must match exactly; widening such as `int` → `long`
is not supported).

**Key safety contract**: auto-generated default keys (when `key` is omitted)
contain only `[a-zA-Z0-9._-]`; special characters are escaped with a
**bijective encoding** (literal `_` → `__`, any other unsafe character → `_`
plus 4 hex digits, e.g. `#` → `_0023`), so distinct method signatures never
collide into a shared quota, and the result stays compatible with Redis,
Kafka, RabbitMQ, or any other storage backend.
User-defined keys (SpEL results or custom `ThrottleKeyResolver` return values)
are **never modified** — if the target storage has character restrictions, the
user is responsible for compliance.

Configuration properties:

```yaml
throttle:
  enabled: true        # set false to disable the auto-configuration
  order: 2147483646    # aspect order (defaults to LOWEST_PRECEDENCE - 1: runs before transaction advice, rejected requests never open a transaction)
  algorithm: token-bucket  # global algorithm (plain name), defaults to token-bucket
  provider: memory      # memory (default) | redis — orthogonal to algorithm
  registry-maximum-size: 100000  # throttler cache capacity backstop for dynamic keys
```

`algorithm` and `provider` are two independent dimensions: the algorithm
decides *how* to count, the provider decides *where* throttling executes. The
starter passes both straight to the core's two-dimensional SPI lookup, so
switching between in-memory and Redis is a one-line change — annotations
stay untouched:

```yaml
# application-prod.yml (requires throttle-redis on the classpath and
# RedisThrottlers.configure(...) at startup; missing setup fails fast at startup)
throttle:
  algorithm: sliding-window
  provider: redis
```

`throttle.algorithm` defaults to `token-bucket`, so the starter works out of
the box with zero configuration; explicitly setting it to a blank value fails
fast at startup. Values support `${...}` placeholders resolved by Spring's
Environment (e.g. `algorithm: ${THROTTLE_ALGORITHM:token-bucket}`).

Extension points:

- **`ThrottleKeyResolver` bean** — replace the default SpEL resolver to key by
  tenant, IP or any other context;
- **`fallback` attribute** — per-method degradation instead of an exception;
- **core `ThrottlerFactory` SPI** — custom algorithms plug in via
  `throttle.algorithm` (SPI name) out of the box; providers needing global
  setup can override `checkReady()` so the starter validates readiness at
  startup (fail-fast);
- **`ThrottlerFactory` bean** — bean-as-registration: factories declared as
  Spring beans are adopted **before built-in algorithms and SPI** (sorted by
  `@Order`, first match wins). No `META-INF/services` file is needed and
  dependencies such as connections can be constructor-injected. Starter-only
  — the core `Throttle.create` stays pure `ServiceLoader`. Note: **every**
  `ThrottlerFactory` bean in the container is instantiated at startup and
  participates in matching (even `@Lazy` ones), so keep unrelated factory
  beans free of side effects or construction failures.

`ThrottleKeyResolver` example — composite multi-dimensional key
(user + class + method + argument + IP); registering the bean replaces
the default SpEL resolver:

```java
@Bean
public ThrottleKeyResolver compositeKeyResolver() {
    return (method, args, target) -> {
        String ip = ((ServletRequestAttributes) RequestContextHolder
                .getRequestAttributes()).getRequest().getRemoteAddr();
        String user = SecurityContextHolder.getContext()
                .getAuthentication().getName();
        // key = user:Class.method:arg:IP — each dimension isolated
        return user + ":" + method.getDeclaringClass().getSimpleName()
                + "." + method.getName() + ":" + args[0] + ":" + ip;
    };
}
```

`ThrottlerFactory` bean example:

```java
@Bean
ThrottlerFactory myStoreFactory(MyClient client) { // constructor injection, no SPI file
    return new MyStoreThrottlerFactory(client);
}
// then select it with throttle.provider=my-store (and/or throttle.algorithm)
```

Notes and limitations:

- Like `@Transactional` / `@Cacheable`, **self-invocation is not intercepted**
  (calls within the same class bypass the proxy).
- Dynamic keys (e.g. `key = "#userId"`) create one throttler per distinct value;
  the registry keeps memory bounded with per-entry idle expiration (the quiet
  period is derived from each method's limit/period, so active keys are never
  expired) plus a 100,000-entry capacity backstop (tunable via
  `throttle.registry-maximum-size`).
- Built-in algorithms throttle **in-process**; for cluster-wide quotas add
  `throttle-redis` and set `throttle.provider: redis`.
- Spring Framework 7's `@ConcurrencyLimit` limits *concurrent executions*
  (semaphore semantics); `@Throttle` limits *rate over time* (QPS semantics).
  They are complementary and can be combined.

## Distributed rate limiting (Redis)

`throttle-redis` implements all four algorithms on Redis: each algorithm is a
Lua script whose state transition runs **atomically on the server**, so every
node sharing a key draws from the same quota. The clock is Redis server
`TIME` (immune to application clock skew); state keys carry a TTL and idle
resources clean themselves up.

Programmatic usage:

```java
RedisThrottler throttler = RedisThrottler.builder()
        .algorithm(ThrottleAlgorithm.TOKEN_BUCKET)
        .limit(100)
        .period(Duration.ofSeconds(1))
        .key("throttle:order-service")
        .executor(new LettuceRedisScriptExecutor(connection)) // your Lettuce connection
        .failurePolicy(FailurePolicy.FAIL_OPEN)               // default
        .build();
```

SPI usage — configure once at startup, then the (`redis`, algorithm) pair
works everywhere:

```java
RedisThrottlers.configure(new LettuceRedisScriptExecutor(connection));

Throttler t = Throttle.create("redis", "token-bucket", config, "order-service");
```

```java
// With the starter on the classpath, configuration picks it up too:
// throttle.algorithm=sliding-window + throttle.provider=redis
@Throttle(limit = 100, period = "1s", key = "#userId")
public String handle(String userId) { ... }
```

Available combinations: provider `redis` with any built-in algorithm name
(`token-bucket`, `leaky-bucket`, `fixed-window`, `sliding-window`). Keys are
prefixed with `throttle:` by default (customizable via `RedisThrottlers.configure`).

Notes:

- **Server version**: requires **Redis 5.0+** — the scripts call `TIME` before
  write commands, which relies on effects replication (the default since 5.0).
  On Redis 3.2–4.x the scripts fail and `FAIL_OPEN` would silently pass requests.
- **Failure policy**: when Redis is unreachable, `FAIL_OPEN` (default) lets
  requests through to protect availability; `FAIL_CLOSED` rejects —
  `tryAcquire(timeout)` retries within the timeout, while the unbounded
  `acquire()` never returns for as long as the outage lasts, so prefer the
  bounded acquisition.
- **Timeout precondition**: the failure policy only kicks in *after* a command
  throws, so degradation latency equals the client command timeout (Lettuce
  defaults to 60s — an outage would exhaust your business thread pool). Always
  configure a short timeout: connection-level `ClientOptions.timeoutOptions` /
  `connection.setTimeout(...)`, or per-command via
  `new LettuceRedisScriptExecutor(connection, Duration.ofMillis(200))`
  (100–500ms recommended; a timeout triggers the failure policy immediately).
- **Extension point**: `RedisScriptExecutor` is a functional interface — swap
  in Jedis/Redisson or a metrics-decorated executor without touching the
  algorithms.
- **Dependencies**: `lettuce-core` is an *optional* dependency — the default
  `LettuceRedisScriptExecutor` needs Lettuce on the classpath (Boot's
  `spring-boot-starter-data-redis` ships it); custom Jedis/Redisson executors
  do not pull in Lettuce/Netty transitively.
- **Script caching**: the default executor loads each script once
  (`SCRIPT LOAD`) and then uses `EVALSHA`, falling back to `EVAL` automatically
  on `NOSCRIPT` — only the 40-char digest travels on the hot path.
- Each acquisition is one round trip; for hot paths consider whether
  in-process limiting (or a two-tier setup) fits better.

## Samples

The in-repo `throttle-samples` module (not published to Maven Central) contains
runnable demos:

| Sample | Demonstrates | Run |
|---|---|---|
| `CoreSamples` | Programmatic API: burst & refill, algorithm comparison, bounded waiting | Run its `main` method — no external services needed |
| `StarterSampleApplication` | Minimal Boot web app: global limiting → 429, per-user SpEL key + fallback; custom provider via both SPI and bean registration | `./mvnw -pl throttle-samples -am package -DskipTests`, then `java -jar throttle-samples/target/throttle-samples-0.1.0.jar` and `curl localhost:8080/demo/global` |
| `RedisSamples` | Two "nodes" sharing one global quota, per-key isolation | Needs Redis at `redis://localhost:6379` (or pass a URI as the first argument) |

`StarterSampleApplication` also demonstrates both registration paths for a
custom provider: start it with `--spring.profiles.active=spi-store` (factory
registered via `META-INF/services`) or `bean-store` (factory declared as a
`@Bean` with constructor-injected client, no services file) — limiting
behaviour is identical.

## Logging

The component logs through the **SLF4J facade** without binding any
implementation: Spring Boot applications need no extra setup — logs flow
into the host's Logback/Log4j2 automatically; plain Java applications may
add any SLF4J binding, and without one SLF4J falls back to NOP (functionality
is unaffected).

Log points and levels:

| Level | Content |
|---|---|
| `WARN` | Redis script execution failures and the failure-policy decision (with stack trace and key) |
| `INFO` | One-off startup wiring events: starter auto-configuration activated, `RedisThrottlers.configure` completed |
| `DEBUG` | Per-acquisition decisions (granted/rejected, permits, retry-wait hint), throttler creation source (built-in/SPI/bean factory), aspect interception details |

Decision details are off by default; enable them with a single line when
troubleshooting:

```yaml
logging:
  level:
    io.github.dingzihang.throttle: debug
```

Hot-path logging is guarded by `isDebugEnabled` — zero overhead when disabled.

## Semantics & guarantees

- `permits` must be positive; `permits <= 0` throws `IllegalArgumentException`.
- Requesting more permits than the capacity can never succeed: `tryAcquire` returns `false`, `acquire` throws `IllegalArgumentException`.
- `tryAcquire(permits, timeout)` restores the interrupt status and returns `false` if interrupted; `acquire` throws `InterruptedException`.
- All state is computed lazily under a per-instance lock — no scheduled executors, no daemon threads.
- This is an **in-process** throttler. For distributed rate limiting across nodes, use the `throttle-redis` module or plug in another shared-store algorithm via the SPI.

## Building from source

Requires **JDK 17+** for the full build (the starter targets Java 17);
`throttle-core` alone can still be built on JDK 8. Uses the Maven wrapper:

```bash
./mvnw verify          # build + run all tests
./mvnw -pl throttle-core test                                  # core only (JDK 8+)
./mvnw -pl throttle-spring-boot-starter -am test -Dspring-boot.version=4.0.10  # Boot 4 compat check
./mvnw -pl throttle-redis -am test                             # Redis tests (Docker required)
./mvnw -P release deploy   # maintainers: sign and publish to Maven Central
```

## Contributing

Contributions are welcome! Please read [CONTRIBUTING.md](CONTRIBUTING.md) and our
[Code of Conduct](CODE_OF_CONDUCT.md) before opening an issue or pull request.

## License

Licensed under the [Apache License, Version 2.0](LICENSE). See [NOTICE](NOTICE) for attribution.