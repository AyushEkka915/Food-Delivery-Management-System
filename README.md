# MEALISTA

**Good Food. Great Moments.**

MEALISTA is a food delivery application with a Spring Boot backend and a browser frontend served by the same application. The current frontend uses HTML, CSS and Vanilla JavaScript; it does not use React or Vite.

## Current application

### Stack

- Java 21 and Maven
- Spring Boot 3.5, Spring MVC, Spring Data JPA and Spring Security
- MySQL 8 and Flyway
- HTML, CSS and Vanilla JavaScript in `backend/src/main/resources/static/`
- JUnit 5, Mockito and Spring Security test support

### Roles and workflows

- **Customers:** public restaurant and dish discovery, search and categories, account registration and sign-in, cart, address selection, checkout, order history and order tracking.
- **Restaurant owners:** self-registration pending Admin review, menu and food-image management, restaurant operations and order workflow.
- **Delivery partners:** account approval, availability and location controls, delivery offers and lifecycle actions. The demo-only simulated GPS mode is profile-gated and is not real GPS.
- **Admins:** restaurant and delivery-partner onboarding/approval, restaurant directory, food-category management and existing Admin operations.

The project source contains these workflows, but this README does not claim production or end-to-end verification. The Maven repository lock previously prevented focused tests from running; check test status before release.

## Repository layout

```text
backend/                         Spring Boot app, static frontend, migrations and tests
backend/src/main/resources/static/  Browser app served by Spring Boot
backend/src/main/resources/db/migration/  Standard migration lineage
backend/src/main/resources/db/migration/seedless-install/  Seedless lineage
backend/src/test/                Unit, MVC-slice and guarded integration tests
docs/                            Project and operational documentation
tools/legacy-data-transfer/      Separate operator-run data transfer utility
```

There is no separate React/Vite frontend build. Railway should build and run the Spring Boot project from `backend/`.

## Local development

Use JDK 21 and Maven. Set `DB_URL`, `DB_USERNAME` and `DB_PASSWORD` for a local MySQL database, plus a valid `JWT_SECRET`. For ordinary local development, `SPRING_PROFILES_ACTIVE` defaults to `dev` and the application listens on port 8080 unless `PORT` or `SERVER_PORT` is supplied.

From the repository root:

```powershell
Set-Location backend
mvn test
mvn spring-boot:run
```

Do not run database-dependent integration tests against a shared or production database. Review each test's isolation guard and configure a disposable database where required.

## Database migration lineages

MEALISTA has separate, intentionally incompatible Flyway V2 histories:

- `fresh-install` activates the standard `db/migration` lineage. Its V2 contains seeded account data, including a preconfigured Admin. **Do not use this lineage for production.** Do not edit or repair migration history to change that behavior.
- `seedless-install` activates `db/migration/seedless-install`. Its V2 creates the role catalog without seeded user accounts. Use this lineage for a new production database and continue using it for that database on future starts.
- `admin-bootstrap` is a separate, non-web, explicitly enabled one-shot profile. It uses the seedless migration location and strict database-target checks to provision the first Admin. It must be the only active profile for that process.
- `seedless-demo` enables demo checkout and exposes the optional simulated-delivery feature. **Do not use it in production.**

For a new production database, prepare an empty dedicated schema, run the controlled `admin-bootstrap` process once, remove all bootstrap-only variables, and then start normal MEALISTA with `SPRING_PROFILES_ACTIVE=seedless-install`. The bootstrap and normal service must target the same approved schema, and the DB URL must not contain credentials. Never point the bootstrap at `food_delivery`, `food_delivery_demo` or `food_delivery_test`. Do not apply the standard seeded V2 to a seedless database.

Bootstrap variables (MEALISTA names preferred) are only for the one-shot process:

- `MEALISTA_ADMIN_BOOTSTRAP_ENABLED`
- `MEALISTA_ADMIN_BOOTSTRAP_DB_URL`
- `MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_URL`
- `MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_NAME`
- `MEALISTA_ADMIN_BOOTSTRAP_DB_USERNAME` and `MEALISTA_ADMIN_BOOTSTRAP_DB_PASSWORD`
- `MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_USERNAME` and `MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_PASSWORD`
- `MEALISTA_ADMIN_NAME`, `MEALISTA_ADMIN_EMAIL`, `MEALISTA_ADMIN_PHONE`, `MEALISTA_ADMIN_PASSWORD`

The validator rejects the bootstrap opt-in outside the exclusive `admin-bootstrap` profile. Legacy `MEALORA_` names remain accepted for compatibility; conflicting old and new values are rejected. Never place credentials in source, migration files, URLs, shell history or this repository.

## Railway deployment

Railway can detect Java/Spring Boot through Railpack. Configure the service root directory as `/backend`; the POM targets Java 21. A straightforward build is:

```text
mvn -B -DskipTests package
```

The packaged artifact name is `food-delivery-backend-0.0.1-SNAPSHOT.jar`. A normal web start command is:

```text
java -jar target/food-delivery-backend-0.0.1-SNAPSHOT.jar
```

Configure a Railway MySQL service and use its private service connection values. `DB_URL` must be a JDBC URL, for example `jdbc:mysql://<private-host>:<port>/<database>?serverTimezone=UTC`; do not assume a provider's generic `MYSQL_URL` value is already a JDBC URL.

### Normal production variables

Set these in the Railway application service's Variables/secrets, not in Git:

| Variable | Purpose |
|---|---|
| `SPRING_PROFILES_ACTIVE=seedless-install` | Selects `prod` plus the seedless Flyway lineage; no demo profile |
| `DB_URL` | JDBC URL for the dedicated production schema |
| `DB_USERNAME`, `DB_PASSWORD` | Runtime application database account |
| `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD` | Recommended separate migration account with schema migration privileges |
| `JWT_SECRET` | Base64-encoded signing key that decodes to at least 32 bytes |
| `CORS_ALLOWED_ORIGINS` | The deployed browser origin if cross-origin access is needed |
| `MEALISTA_FOOD_IMAGE_UPLOAD_DIR` | Persistent image directory described below |

Railway injects `PORT`; the app now gives `PORT` precedence, then supports `SERVER_PORT`, with 8080 as the local fallback. No `SERVER_PORT` variable is needed on Railway. Configure the Railway health check at `/api/v1/health`.

Optional settings include `MEALISTA_OSRM_BASE_URL`, `MEALISTA_ROUTING_CONNECT_TIMEOUT` and `MEALISTA_ROUTING_READ_TIMEOUT`. Routing, map tiles and the Leaflet browser library require their configured external services to be reachable. Review provider availability and terms before production traffic.

### Persistent food-image uploads

The default `./uploads/food-images` path is convenient for local development and is relative to the process working directory. A container's ordinary filesystem must not be treated as durable. Attach a Railway Volume to the application service, mount it at:

```text
/data/mealista/food-images
```

Set:

```text
MEALISTA_FOOD_IMAGE_UPLOAD_DIR=/data/mealista/food-images
```

The configured directory must be writable by the application. Back up the volume and retain it when replacing or redeploying the service. The app stores image files there and persists only their relative URL in the existing menu `imageUrl` field; no schema migration is required for uploads.

### One-shot first Admin setup

Do not leave `admin-bootstrap` as the continuously running Railway web-service profile. Run the packaged application as a controlled one-shot operator process/job with `SPRING_PROFILES_ACTIVE=admin-bootstrap`, `MEALISTA_ADMIN_BOOTSTRAP_ENABLED=true`, matching application/Flyway URLs and the exact approved schema name. Supply the remaining bootstrap variables securely through the platform's secret facility. Confirm the chosen Railway one-off process method and database grants before running it. After success, stop that process, remove every bootstrap-only variable, and deploy/restart the application with `SPRING_PROFILES_ACTIVE=seedless-install`.

Do not use the sandbox database as the production target unless it has been separately approved and prepared for production.

## Verification before release

Run syntax and focused offline checks after confirming Maven repository access:

```powershell
node --check backend/src/main/resources/static/app.js
Set-Location backend
mvn -o "-Dtest=AdminBootstrapEnvironmentPostProcessorTest,FoodImageStorageServiceTest,MenuServiceTest,MenuControllerTest" test
```

The focused command is not a substitute for the full release test plan. Do not claim a test passed unless it actually ran and reported success. Do not use a demo or production database for tests.
