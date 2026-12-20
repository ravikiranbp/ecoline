# Project Engineering Rules — Kuwait Electronics E-Commerce

## Stack and versions (strict)

### Backend

- Use Java 25 LTS, Spring Boot 4.2.x (Spring Framework 7, Jackson 3 `tools.jackson.*`, Jakarta EE 11), Spring Modulith 2.0, and Spring Security 7.
- Use PostgreSQL and Flyway with per-module migrations.
- Use `RestClient` / `@HttpExchange` declarative HTTP clients.
- Never generate deprecated Spring Boot 3.x APIs or Jackson 2 (`com.fasterxml.jackson.*`) imports where Jackson 3 applies.

### Frontend

- Use Angular 22 standalone components, Signals (`signal`, `computed`, `effect`), and new control flow (`@if`, `@for`, `@defer`).
- Use TypeScript strict mode.
- Use SCSS with CSS logical properties (e.g., `margin-inline-start`, `padding-inline-end`) for Arabic RTL readiness.

## Architecture

- Use a modular monolith (`com.store.<module>`), not distributed microservices.
- Enforce module boundaries with `ApplicationModules.verify()`.
- Communicate across modules using Spring Modulith `@ApplicationModuleListener` (persisted event publication registry / transactional outbox) where async decoupling is needed.

## Domain and money invariants

- Store currency values in `NUMERIC(12,3)` using `BigDecimal` scale 3 (e.g., KWD fils precision); never use `double` or `float`.
- Inventory math must be delta-based and atomic. Check and update stock inside a transaction using pessimistic locking (`FOR UPDATE`) or atomic conditional SQL:

  ```sql
  UPDATE ... SET qty_on_hand = qty_on_hand - :qty
  WHERE ... AND qty_on_hand >= :qty
  ```

- Never overwrite stock blindly without checking reserved/available quantity.

## External integrations

- Every external call to Manager.io (`/api2`) or WhatsApp Business Cloud API must be idempotent, logged in an integration ledger/outbox table with retry and dead-letter status, and executed outside the main HTTP request thread.
- Never hardcode API keys, tokens, WhatsApp numbers, or credentials; use environment variables via `@ConfigurationProperties`.

## API and logging

- Use explicit DTOs (Java records), Bean Validation, and `ProblemDetail` (RFC 9457) global error responses.
- Use structured SLF4J logging.
