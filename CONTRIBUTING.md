# Contributing to throttle

Thank you for your interest in contributing! This document explains how to
get started and what we expect from contributions.

## Code of Conduct

This project adheres to the [Code of Conduct](CODE_OF_CONDUCT.md). By
participating, you are expected to uphold it.

## How to contribute

### Reporting bugs

Open an issue using the **Bug report** template. Please include:

- throttle version, JDK version and OS
- a minimal reproducible example (ideally a failing test)
- expected vs. actual behaviour

### Suggesting features

Open an issue using the **Feature request** template. Describe the use case
first — not just the proposed API. Keep in mind the project goals:

- zero runtime dependencies (core)
- Java 8 baseline (core); the Spring Boot starter targets Java 17
- in-process throttling (distributed support belongs in separate modules,
  see `throttle-redis`)

### Submitting changes

1. Fork the repository and create a branch from `main`.
2. Make your change. **Every behavioural change needs tests.**
3. Run the full build: `./mvnw verify`
4. Ensure code style matches the surrounding code (4-space indentation,
   Apache license header on every new Java file, Javadoc on public API).
5. Open a pull request using the template and link the related issue.

## Development setup

- JDK 17+ for the full build (the starter targets Java 17);
  `throttle-core` alone can be built on JDK 8
  (CI: core on 8 / 17 / 21, starter against Boot 3.5 / 4.0 / 4.1,
  redis on 8 / 17)
- Docker for `throttle-redis` integration tests (Testcontainers); without
  Docker those tests are skipped, unit tests still run
- No IDE-specific files are committed; `.editorconfig` defines basic formatting
- Build: `./mvnw verify`
- Boot compatibility check:
  `./mvnw -pl throttle-spring-boot-starter -am test -Dspring-boot.version=4.0.10`
- Redis tests: `./mvnw -pl throttle-redis -am test`
- Usage samples live in `throttle-samples` (in-repo only, never published);
  add or update a runnable demo there when introducing user-facing features

## Coding conventions

- Public API changes must be backward compatible within a major version.
- **Code comments and Javadoc must be written in Chinese** (project rule);
  the Apache license header stays in its original English legal text.
- Prefer package-private implementations behind the `Throttle` factory;
  custom algorithms belong in the `ThrottlerFactory` SPI, not the enum.
- No new runtime dependencies without prior discussion in an issue;
  the starter must keep all Spring dependencies `provided` and use only
  stable core APIs (no deprecated Spring/Boot APIs) so one artifact runs
  on both Boot 3.x and 4.x.
- Time-dependent logic must go through `Ticker` so it stays testable.
- Tests use JUnit 5; use `FakeTicker` for deterministic time assertions.

## Commit messages

Use concise imperative summaries, e.g. `Add sliding window bucket count option`.
Reference issues with `#123` when applicable.

## License

By contributing, you agree that your contributions will be licensed under the
[Apache License 2.0](LICENSE).