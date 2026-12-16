# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- `throttle-core` (Java 8+, only depends on SLF4J API facade):
  - `Throttle` static factory, `Throttler` interface, `ThrottleConfig` builder,
    `ThrottleAlgorithm` enum and injectable `Ticker`;
  - four built-in algorithms: token bucket (configurable burst), leaky bucket
    (meter style), fixed window, sliding window counter (10 sub-buckets);
  - non-blocking, bounded-waiting and blocking permit acquisition;
  - `ThrottlerFactory` SPI (provider × algorithm, JDK `ServiceLoader`) and
    `AbstractThrottler` as public extension points; optional `checkReady()`
    startup readiness hook for providers requiring global configuration;
  - thread-safe; SLF4J logging (DEBUG decisions, guarded by `isDebugEnabled`).
- `throttle-spring-boot-starter` (Java 17, Spring deps `provided`,
  Boot 3.x / 4.x compatible):
  - `@Throttle` annotation (limit, period, burstCapacity, SpEL key, fallback)
    with class-level default and method-level full override;
  - `ThrottleKeyResolver` extension point (SpEL default, replaceable via bean);
  - fallback methods or `ThrottleBlockedException`;
  - orthogonal `throttle.algorithm` (default `token-bucket`) + `throttle.provider`
    (default `memory`) configuration — one-line switch between in-memory
    and Redis;
  - bean-as-registration: `ThrottlerFactory` beans adopted before SPI,
    sorted by `@Order`, constructor injection supported;
  - auto-configuration with `throttle.enabled` / `throttle.order`
    (default `Ordered.LOWEST_PRECEDENCE - 1`, so throttling rejects before
    transaction advice opens a transaction).
- `throttle-redis` (Java 8, Lettuce):
  - all four algorithms executed atomically on Redis via Lua scripts;
  - Redis server `TIME` as clock, TTL-based idle cleanup;
  - `RedisThrottler.builder()` programmatic API +
    `RedisThrottlers.configure` global SPI setup;
  - `FailurePolicy` (FAIL_OPEN / FAIL_CLOSED) for Redis outages;
  - `RedisScriptExecutor` extension point (swap client or add metrics);
    default Lettuce executor supports an optional per-command timeout so
    failure-policy degradation latency is decoupled from the connection timeout.
- `throttle-samples` (in-repo, not published): core programmatic demos,
  Boot web app with annotation limiting + custom provider dual registration,
  Redis distributed limiting across simulated nodes.
- SLF4J logging across all modules: WARN on Redis failures, INFO on startup
  wiring, DEBUG on per-acquisition decisions and creation source.
- GitHub Actions CI matrix: core JDK 8/17/21, starter Boot 3.5/4.0/4.1,
  redis JDK 8/17 with Testcontainers.
- Maven Central release pipeline (sources/javadoc jars, GPG signing,
  central-publishing-maven-plugin).

[Unreleased]: https://github.com/dingzihang/throttle/commits/main