# Java DDD - Clean Architecture - EDA - OWASP - API RESTful — Microservices

A Spring Boot microservices project built with Domain-Driven Design (DDD) and Clean Architecture principles, Event-Driven Architecture (EDA) over RabbitMQ, OWASP security controls and RESTful APIs, running on Java 25.

More documentation:

- [SECURITY.md](SECURITY.md): how to report a vulnerability, and the OWASP Top 10 fixes applied to this project.
- [PRODUCTS.md](PRODUCTS.md): the GS1, GxP and GAMP 5 rules behind product-catalog-service and order-service, traced to their tests.
- [SQA.md](SQA.md): software quality assurance across the SDLC: test strategy, quality gates, SOLID review and known gaps.

## Table of Contents

- [Architecture Overview](#architecture-overview)
- [Prerequisites](#prerequisites)
- [Project Structure](#project-structure)
- [Configuration](#configuration)
- [Option A — Run Locally (Development)](#option-a--run-locally-development)
- [Option B — Run Individual Docker Containers](#option-b--run-individual-docker-containers)
- [Option C — Run with Docker Compose (Production)](#option-c--run-with-docker-compose-production)
  - [1. Fill in secrets](#1-fill-in-secrets)
  - [2. Start the databases and RabbitMQ on the external Docker network](#2-start-the-databases-and-rabbitmq-on-the-external-docker-network)
  - [3. Build and start](#3-build-and-start)
  - [4. Check status](#4-check-status)
  - [5. Verify all services registered with Eureka](#5-verify-all-services-registered-with-eureka)
  - [6. Obtain a JWT token](#6-obtain-a-jwt-token)
  - [7. Dev override — MinIO file storage (optional)](#7-dev-override--minio-file-storage-optional)
  - [8. Stop](#8-stop)
  - [9. Rebuild a single service](#9-rebuild-a-single-service)
- [Observability](#observability)
- [Service Reference](#service-reference)
- [API Reference](#api-reference)
- [Swagger UI](#swagger-ui)
- [Security](#security)
  - [Invoice File Integrity (SHA-256)](#invoice-file-integrity-sha-256)
- [Transactions — begin, commit and rollback](#transactions--begin-commit-and-rollback)
- [Event-Driven Architecture (EDA)](#event-driven-architecture-eda)
  - [How EDA maps onto DDD and clean architecture](#how-eda-maps-onto-ddd-and-clean-architecture)
  - [EDA in each service](#eda-in-each-service)
  - [The order stock saga](#the-order-stock-saga)
  - [Example: deactivating a medical sales rep](#example-deactivating-a-medical-sales-rep)
  - [Adding EDA to another service](#adding-eda-to-another-service)
  - [Testing EDA](#testing-eda)
  - [Security of the messaging layer (OWASP)](#security-of-the-messaging-layer-owasp)
- [RabbitMQ — Event-Driven Messaging](#rabbitmq--event-driven-messaging)
- [Redis — Caching Layer](#redis--caching-layer)
- [CI with Jenkins](#ci-with-jenkins)
  - [1. Install required plugins](#1-install-required-plugins)
  - [2. Configure tools](#2-configure-tools)
  - [3. Create a Pipeline job for each service](#3-create-a-pipeline-job-for-each-service)
  - [4. Pipeline stages](#4-pipeline-stages)
  - [5. OWASP controls summary](#5-owasp-controls-summary)
  - [6. Push to a container registry (optional)](#6-push-to-a-container-registry-optional)
  - [7. Docker image scan with Trivy (optional)](#7-docker-image-scan-with-trivy-optional)
- [Running Tests](#running-tests)
- [Troubleshooting](#troubleshooting)

---

## Architecture Overview

```
                        ┌─────────────────────────┐
  Browser / Client ────▶│   API Gateway (:8080)   │
                        │  Spring Cloud Gateway   │
                        │  JWT auth · CircuitBreaker│
                        └──────────┬──────────────┘
                                   │ lb:// (Eureka)
          ┌──────────────┬─────────┴────┬──────────────────┐
          │              │              │                  │
┌─────────▼──────┐  ┌────▼────────┐  ┌─▼──────────────┐  ┌▼────────────────────┐
│  MSR Service   │  │ HCP Service │  │  Visit Service │  │  Settlement Service │
│   (:8086)      │  │  (:8087)    │  │   (:8088)      │  │   (:8089)           │
│  PostgreSQL    │  │  PostgreSQL │  │  SQL Server    │  │  MySQL              │
└────────────────┘  └─────────────┘  └────────────────┘  └─────────────────────┘
          ┌──────────────────────┐   stock saga    ┌──────────────────────┐
          │  Product Catalog     │◀─ order.events ─│    Order Service     │
          │  Service (:8091)     │                 │    (:8092)           │
          │  PostgreSQL          │─ catalog.events▶│    PostgreSQL        │
          └──────────────────────┘   (RabbitMQ)    └──────────────────────┘
                        ┌─────────────────────────┐
                        │  Identity Service(:8090) │
                        │  JWT issuance · BCrypt   │
                        └─────────────────────────┘
                        ┌─────────────────────────┐
                        │  Eureka Server (:8761)  │
                        └─────────────────────────┘
```

Each microservice follows a three-layer Clean Architecture:

| Layer | Module | Responsibility |
|---|---|---|
| Application | `*-application` | HTTP controllers, security config, Spring Boot entry point |
| Domain | `*-domain` | Entities, use-cases, repository interfaces, domain events |
| Infrastructure | `*-infra` | JPA repositories, HTTP clients, RabbitMQ publishers |

The `domain-commons` module provides shared DDD building blocks (`AggregateRoot`, `ValueObject`, `Criteria`, exception hierarchy) used by all domain modules.

---

## Prerequisites

| Tool | Version |
|---|---|
| Java (JDK) | 25 |
| Maven | 3.9+ |
| Docker & Docker Compose | 24+ (for Option C or local databases) |
| Git | any |

Verify:

```bash
java -version    # openjdk 25
mvn -version     # Apache Maven 3.9.x
docker --version # Docker 24.x
```

---

## Project Structure

```
.
├── domain-commons/             # Shared DDD building blocks
├── eureka-server/              # Service registry (Spring Cloud Netflix Eureka)
├── api-gateway/                # Reactive gateway (Spring Cloud Gateway)
├── identity-service/           # Centralised authentication & JWT issuance
│   ├── identity-application/   # Spring Boot app, AuthController, security config
│   ├── identity-domain/        # User entity, ports, LoginUseCase, DTOs
│   └── identity-infra/         # BCrypt adapter, JWT adapter, in-memory user store
├── medical-sales-rep-service/
│   ├── msr-application/        # Spring Boot app, controllers, security
│   ├── msr-domain/             # Entities, use-cases, interfaces
│   └── msr-infra/              # JPA repos, HTTP clients
├── healthcare-prof-service/
│   ├── hcp-application/        # Spring Boot app, controllers, security
│   ├── hcp-domain/             # Entities, use-cases, interfaces
│   └── hcp-infra/              # JPA repos, HTTP clients
├── visit-service/
│   ├── visit-application/      # Spring Boot app, controllers, security
│   ├── visit-domain/           # Entities, use-cases, interfaces
│   └── visit-infra/            # JPA repos, HTTP clients
├── settlement-service/
│   ├── settlement-application/ # Spring Boot app, controllers, security
│   ├── settlement-domain/      # Entities, use-cases, interfaces
│   └── settlement-infra/       # JPA repos, HTTP clients
├── product-catalog-service/
│   ├── catalog-application/    # Spring Boot app, ProductController, security
│   ├── catalog-domain/         # Product, StockReservation (saga), use-cases
│   └── catalog-infra/          # JPA repos, outbox, order.events consumer
├── order-service/
│   ├── order-application/      # Spring Boot app, OrderController, security
│   ├── order-domain/           # Order (approval workflow), use-cases
│   └── order-infra/            # JPA repos, outbox, catalog.events consumer
├── mobile-android/             # Kotlin/Compose MVVM client (see mobile-android/README.md)
├── backoffice-ui/              # Next.js back office: BFF + SSR/SSG/ISR (see backoffice-ui/README.md)
├── pwa/                        # React PWA, MVVM + OWASP hardening (see pwa/README.md)
├── docker-compose.yml          # Full stack (prod profile)
├── .env.example                # Environment variable template
└── pom.xml                     # Parent POM
```

---

## Configuration

Each service reads configuration from `application.properties` (dev defaults) or `application-prod.properties` (all values required via environment variables, no fallbacks).

### Environment Variables

Copy `.env.example` to `.env` and fill in your values before running Docker Compose:

```bash
cp .env.example .env
```

| Variable | Used by | Description |
|---|---|---|
| `JWT_SECRET` | Gateway, all services | Shared JWT signing secret (≥ 32 chars) |
| `EUREKA_USER` | Eureka, all services | Eureka basic-auth username |
| `EUREKA_PASSWORD` | Eureka, all services | Eureka basic-auth password |
| `EUREKA_URL` | All services (prod) | Full Eureka URL with credentials |
| `CORS_ALLOWED_ORIGINS` | Gateway | Comma-separated allowed origins |
| `MSR_DB_URL` | MSR service | PostgreSQL JDBC URL for `medicalsalesrep_db` |
| `MSR_PG_USERNAME` | MSR service | DB username |
| `MSR_PG_PASSWORD` | MSR service | DB password |
| `HCP_DB_URL` | HCP service | PostgreSQL JDBC URL for `healthcare_db` |
| `HCP_PG_USERNAME` | HCP service | DB username |
| `HCP_PG_PASSWORD` | HCP service | DB password |
| `VISIT_DB_URL` | Visit service | SQL Server JDBC URL for `visitdb` (e.g. `jdbc:sqlserver://localhost:1433;databaseName=visitdb;encrypt=false;trustServerCertificate=true`) |
| `VISIT_DB_USERNAME` | Visit service | DB username |
| `VISIT_DB_PASSWORD` | Visit service | DB password |
| `SETTLEMENT_DB_URL` | Settlement service | MySQL JDBC URL for `settlementdb` |
| `SETTLEMENT_DB_USERNAME` | Settlement service | DB username |
| `SETTLEMENT_DB_PASSWORD` | Settlement service | DB password |
| `CATALOG_DB_URL` | Product Catalog service | PostgreSQL JDBC URL for `productcatalog_db` |
| `CATALOG_PG_USERNAME` | Product Catalog service | DB username |
| `CATALOG_PG_PASSWORD` | Product Catalog service | DB password |
| `ORDER_DB_URL` | Order service | PostgreSQL JDBC URL for `order_db` |
| `ORDER_PG_USERNAME` | Order service | DB username |
| `ORDER_PG_PASSWORD` | Order service | DB password |
| `RABBITMQ_HOST` | All services | RabbitMQ hostname |
| `RABBITMQ_USERNAME` | All services | RabbitMQ username |
| `RABBITMQ_PASSWORD` | All services | RabbitMQ password |
| `REDIS_PASSWORD` | Visit, Order, Product Catalog services | Password for the internal-only `redis` container (see [Redis — Caching Layer](#redis--caching-layer)) |
| `INVOICE_FILE_STORAGE_PATH` | Settlement service | Absolute path where digital invoice files are stored on disk (default: `/var/settlement-service/invoice-files`) |
| `MINIO_ENDPOINT` | Settlement service (`minio` profile) | MinIO / S3 endpoint URL (e.g. `http://localhost:9000`) |
| `MINIO_ACCESS_KEY` | Settlement service (`minio` profile) | MinIO access key (default dev: `minioadmin`) |
| `MINIO_SECRET_KEY` | Settlement service (`minio` profile) | MinIO secret key (default dev: `minioadmin`) |
| `MINIO_BUCKET` | Settlement service (`minio` profile) | Bucket name for invoice files (default: `invoice-files`) |

### Dev defaults (no `.env` needed)

The `application.properties` files ship with working dev defaults so services start without a `.env`:

| Service | Database | Dev credentials |
|---|---|---|
| MSR | PostgreSQL `localhost:5433/medicalsalesrep_db` | `root` / `river` |
| HCP | PostgreSQL `localhost:5433/healthcare_db` | `root` / `river` |
| Visit | SQL Server `localhost:1433/visitdb` | `sa` / (set via `DB_PASSWORD` env var, e.g. `Riverplate1!`) |
| Settlement | MySQL `localhost:3306/settlementdb` | `root` / (your MySQL root password) |
| Product Catalog | PostgreSQL `postgres-ddd-clean:5432/productcatalog_db` | `root` / `river` |
| Order | PostgreSQL `postgres-ddd-clean:5432/order_db` | `root` / `river` |

---

## Option A — Run Locally (Development)

### 1. Start the databases

**PostgreSQL** (shared container for MSR and HCP):

```bash
# Create and start
docker run -d --name postgres-ddd-clean \
  -p 5433:5432 \
  -e POSTGRES_USER=root \
  -e POSTGRES_PASSWORD=river \
  -e POSTGRES_DB=healthcare_db \
  -v postgres_data:/var/lib/postgresql/data \
  postgres:latest

# Create the second database inside the same container
docker exec -it postgres-ddd-clean \
  psql -U root -d postgres -c "CREATE DATABASE medicalsalesrep_db;"

# To restart later
docker start postgres-ddd-clean

# To check Databases
docker exec -it postgres-ddd-clean psql -U root -l
# To check Tables into database
docker exec -it postgres-ddd-clean psql -U root -d healthcare_db -c "\dt"
docker exec -it postgres-ddd-clean psql -U root -d medicalsalesrep_db -c "\dt"
# To check records into table
docker exec -it postgres-ddd-clean psql -U root -d healthcare_db -c "SELECT * FROM health_care_profs LIMIT 10;"
docker exec -it postgres-ddd-clean psql -U root -d medicalsalesrep_db -c "SELECT * FROM medical_sales_reps LIMIT 10;"


```

**Microsoft SQL Server** (Visit Service):

```bash
docker run -u 0 \
  -e 'ACCEPT_EULA=Y' \
  -e 'MSSQL_SA_PASSWORD=Riverplate1!' \
  -p 1433:1433 \
  --name sqlserver-ddd-clean \
  -v sqlvolume:/var/opt/mssql/data \
  -d mcr.microsoft.com/mssql/server:2022-latest

# Wait for SQL Server to be ready (can take 30-60 s; loop retries every 5 s)
# (-No suppresses the TLS certificate warning on the 2022 image)
until docker exec sqlserver-ddd-clean /opt/mssql-tools18/bin/sqlcmd \
  -S localhost -U sa -P "Riverplate1!" -No -Q "SELECT 1" &>/dev/null; do
  echo "Waiting for SQL Server to be ready..."; sleep 5
done

# Create the database
docker exec sqlserver-ddd-clean /opt/mssql-tools18/bin/sqlcmd \
  -S localhost -U sa -P "Riverplate1!" -No \
  -Q "CREATE DATABASE visitdb"

docker exec sqlserver-ddd-clean /opt/mssql-tools18/bin/sqlcmd \
  -S localhost -U sa -P "Riverplate1!" -No \
  -Q "SELECT * FROM visitdb.dbo.visits"

# To restart later
docker start sqlserver-ddd-clean
```

**MySQL** (Settlement Service only):

```bash
docker run -d --name mysql-ddd-clean \
  -p 3308:3306 \
  -e MYSQL_ROOT_PASSWORD=riverplate \
  -e MYSQL_DATABASE=settlementdb \
  -v mysql_data:/var/lib/mysql \
  mysql:latest

# To restart later
docker start mysql-ddd-clean

# To check databases
docker exec -it mysql-ddd-clean mysql -u root -p -e "SHOW DATABASES;"
# To check tables in database
docker exec -it mysql-ddd-clean mysql -u root -p -e "SHOW TABLES FROM settlementdb;"


```

**RabbitMQ**:

```bash
docker run -d --name rabbitmq-ddd-clean \
  -p 5672:5672 \
  -p 15672:15672 \
  rabbitmq:3-management



# Management UI: http://localhost:15672  (guest / guest)
```

**Redis** (Visit, Order, Product Catalog services — optional, see [Redis — Caching Layer](#redis--caching-layer)):

> Not required to start these services — Spring Data Redis connects lazily, and a missing/unreachable Redis just means every `@Cacheable` lookup falls through to its uncached path (logged as a warning). Run it if you want to exercise the caching behavior locally.

```bash
docker run -d --name redis-ddd-clean \
  -p 6379:6379 \
  redis:7-alpine

# To restart later
docker start redis-ddd-clean

# Inspect cached keys
docker exec -it redis-ddd-clean redis-cli keys '*'
```

No password is set here since the dev `application.properties` default (`spring.data.redis.password=${REDIS_PASSWORD:}`) is blank — matching plaintext RabbitMQ dev credentials elsewhere in this section. Docker Compose (Option C) requires `REDIS_PASSWORD` via `.env` instead.

**MinIO** (Settlement Service — S3-compatible invoice file storage, optional):

> Required only when you activate the `minio` Spring profile. Without it the Settlement Service uses the built-in local-disk adapter and writes files to `INVOICE_FILE_STORAGE_PATH` on the host — no extra container needed.

```bash
# 1. Start MinIO
docker run -d \
  --name minio-ddd-clean \
  -p 9000:9000 \
  -p 9001:9001 \
  -e MINIO_ROOT_USER=minioadmin \
  -e MINIO_ROOT_PASSWORD=minioadmin \
  -v minio-data:/data \
  --restart unless-stopped \
  minio/minio server /data --console-address ":9001"

# 2. Create the invoice-files bucket (run after MinIO is healthy)
docker run --rm --network host minio/mc mc alias set local http://localhost:9000 minioadmin minioadmin && \
docker run --rm --network host minio/mc mc mb --ignore-existing local/invoice-files && \
docker run --rm --network host minio/mc mc anonymous set none local/invoice-files && \
echo 'Bucket invoice-files ready.'

# To restart later
docker start minio-ddd-clean

# Management console: http://localhost:9001  (minioadmin / minioadmin)
# S3 API:            http://localhost:9000
```

> **Dev container note:** if running inside a VS Code Dev Container, connect `minio-ddd-clean` to the shared network (see [Troubleshooting](#dev-container-connection-refused-to-database-containers)):
> ```bash
> docker network connect ddd-clean-net minio-ddd-clean
> ```
> Then set `MINIO_ENDPOINT=http://minio-ddd-clean:9000` when starting the Settlement Service.

#### Verify it's running

```bash
# MinIO web console (browser)
open http://localhost:9001        # user: minioadmin / minioadmin

# List buckets via mc client
docker run --rm --network host minio/mc mc alias set local http://localhost:9000 minioadmin minioadmin && \
docker run --rm --network host minio/mc mc ls local
```

#### To activate `MinioInvoiceFileStorage` in the Spring Boot app instead of local disk

Set the `minio` Spring profile alongside the existing profile when starting the Settlement Service:

```bash
SPRING_PROFILES_ACTIVE=dev,minio \
MINIO_ENDPOINT=http://localhost:9000 \
MINIO_ACCESS_KEY=minioadmin \
MINIO_SECRET_KEY=minioadmin \
MINIO_BUCKET=invoice-files \
mvn -pl settlement-service/settlement-application -am spring-boot:run

SPRING_PROFILES_ACTIVE=dev,minio \
MINIO_ENDPOINT=http://172.17.0.1:9000 \
MINIO_ACCESS_KEY=minioadmin \
MINIO_SECRET_KEY=minioadmin \
MINIO_BUCKET=invoice-files \
java -jar settlement-service/settlement-application/target/settlement-application-*.jar
```

Without `minio` in the active profiles, `LocalDiskInvoiceFileStorage` is used and MinIO is not needed.

### 1b. Create databases (if they don't exist)

If your containers are already running but the databases were never created, use the commands below. Each block is idempotent — safe to run even if the database already exists.

**PostgreSQL — `healthcare_db`, `medicalsalesrep_db`, `productcatalog_db` and `order_db`**

```bash
# Create healthcare_db (skip if it already exists)
docker exec -it postgres-ddd-clean \
  psql -U root -d postgres \
  -c "SELECT 1 FROM pg_database WHERE datname='healthcare_db'" | grep -q 1 \
  || docker exec -it postgres-ddd-clean psql -U root -d postgres \
     -c "CREATE DATABASE healthcare_db;"

# Create medicalsalesrep_db (skip if it already exists)
docker exec -it postgres-ddd-clean \
  psql -U root -d postgres \
  -c "SELECT 1 FROM pg_database WHERE datname='medicalsalesrep_db'" | grep -q 1 \
  || docker exec -it postgres-ddd-clean psql -U root -d postgres \
     -c "CREATE DATABASE medicalsalesrep_db;"

# Create productcatalog_db and order_db (skip any that already exist)
for db in productcatalog_db order_db; do
  docker exec postgres-ddd-clean psql -U root -d postgres -tAc \
    "SELECT 1 FROM pg_database WHERE datname='$db'" | grep -q 1 \
    || docker exec postgres-ddd-clean psql -U root -d postgres -c "CREATE DATABASE $db;"
done

# Verify
docker exec -it postgres-ddd-clean psql -U root -l
```

**SQL Server — `visitdb`**

```bash
# Create visitdb if it doesn't exist
docker exec sqlserver_ddd_clean /opt/mssql-tools18/bin/sqlcmd \
  -S localhost -U sa -P "Riverplate1!" -No \
  -Q "IF NOT EXISTS (SELECT name FROM sys.databases WHERE name = 'visitdb') CREATE DATABASE visitdb"

# Verify
docker exec sqlserver_ddd_clean /opt/mssql-tools18/bin/sqlcmd \
  -S localhost -U sa -P "Riverplate1!" -No \
  -Q "SELECT name FROM sys.databases WHERE name = 'visitdb'"
```

**MySQL — `settlementdb`**

```bash
# Create settlementdb if it doesn't exist
docker exec mysql-ddd-clean mysql -u root -p"yourpassword" \
  -e "CREATE DATABASE IF NOT EXISTS settlementdb CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

# Verify
docker exec mysql-ddd-clean mysql -u root -p"yourpassword" \
  -e "SHOW DATABASES LIKE 'settlementdb';"
```

> **Tip:** Replace `yourpassword` with the password you set in `MYSQL_ROOT_PASSWORD` when you created the MySQL container.

** Start SQL Server if not already running **
docker start sqlserver_ddd_clean

### 2. Build all modules

Run once from the repo root to install shared modules (`domain-commons`, etc.) into your local Maven repository:

```bash
mvn clean install -DskipTests
```

### 3. Start the services

Open a separate terminal for each service. Start in this order:

**Terminal 1 — Eureka Server**

```bash
mvn -pl eureka-server -am spring-boot:run
# Ready when: "Started EurekaServerApplication" appears
# Dashboard: http://localhost:8761 (eureka, eureka)
```

**Terminal 2 — API Gateway**

```bash
mvn -pl api-gateway -am spring-boot:run
# Ready when: "Started GatewayApplication" appears
# Listens on: http://localhost:8080
```

**Terminal 3 — Identity Service**

```bash
mvn -pl identity-service/identity-application -am spring-boot:run
# Ready when: "Started IdentityApplication" appears
# Auth endpoint: POST http://localhost:8090/auth/login
```

**Terminal 4 — Medical Sales Rep Service**

```bash
mvn -pl medical-sales-rep-service/msr-application -am spring-boot:run
# Ready when: "Started MsrApplication" appears
# Listens on: http://localhost:8086
```

**Terminal 5 — Healthcare Prof Service**

```bash
mvn -pl healthcare-prof-service/hcp-application -am spring-boot:run
# Ready when: "Started HcpApplication" appears
# Listens on: http://localhost:8087
```

**Terminal 6 — Visit Service**

> **Preparation:** Ensure the SQL Server container is running and `visitdb` exists (see step 1).
> The `DB_PASSWORD` environment variable passes the SQL Server SA password.

```bash
# Run the Visit Service
DB_PASSWORD='Riverplate1!' mvn -pl visit-service/visit-application -am spring-boot:run --no-transfer-progress
# Ready when: "Started VisitApplication" appears
# Listens on: http://localhost:8088
```

**Terminal 7 — Settlement Service**

```bash
# Default — local-disk file storage (no extra container needed)
mvn -pl settlement-service/settlement-application -am spring-boot:run


DB_URL='jdbc:mysql://172.17.0.1:3308/settlementdb?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&createDatabaseIfNotExist=true' \
DB_PASSWORD='riverplate' \
mvn -pl settlement-service/settlement-application -am spring-boot:run

# Ready when: "Started SettlementApplication" appears
# Listens on: http://localhost:8089
```

**Terminal 8 — Product Catalog Service**

> **Preparation:** `productcatalog_db` exists (see step 1b). RabbitMQ is needed for the order stock saga, Redis is optional (the cache fails open).

```bash
mvn -pl product-catalog-service/catalog-application -am spring-boot:run
# Ready when: "Started CatalogApplication" appears
# Listens on: http://localhost:8091
```

**Terminal 9 — Order Service**

> **Preparation:** `order_db` exists (see step 1b). Order creation also needs the MSR Service (rep check over HTTP) and, to leave `AWAITING_STOCK`, the Product Catalog Service and RabbitMQ (see [The order stock saga](#the-order-stock-saga)).

```bash
mvn -pl order-service/order-application -am spring-boot:run
# Ready when: "Started OrderApplication" appears
# Listens on: http://localhost:8092
```

**Terminal 10 — Assistant Service (optional)**

> **Off by default.** With `ASSISTANT_ENABLED` unset no model is called, no API key is needed and
> `/api/v1/assistant/**` answers `404`. When on, its tools call the Healthcare Prof, Visit, Product Catalog and
> Order services through Eureka, with the caller's own token. Calls need a token with an `msr_id` claim: a per-rep
> account or the regular user linked to an MSR (`IDENTITY_SEED_MSR_ID`). See [assistant-service/README.md](assistant-service/README.md).

```bash
# Switched off (default)
mvn -pl assistant-service/assistant-application -am spring-boot:run

# Switched on: drafts orders with Claude (dev only; it refuses to start enabled under the prod profile)
ASSISTANT_ENABLED=true ANTHROPIC_API_KEY='sk-ant-...' \
mvn -pl assistant-service/assistant-application -am spring-boot:run

# Ready when: "Started AssistantApplication" appears
# Listens on: http://localhost:8093 (gateway route: /api/v1/assistant/**)
```

Try it once it is on (through the gateway, with a rep's token):

```bash
curl -s -X POST http://localhost:8080/api/v1/assistant/messages \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"text": "Prepare an order for my last visit to Dr. Perez"}'
# → {"conversationId": "...", "text": "...", "draftId": "..."}
# Review it with GET /api/v1/assistant/drafts/{draftId}, then POST .../confirm or .../discard
```

> If the gateway answers `500` and its log shows `Connection refused: /<ip>:8093`, the service registered its
> network IP with Eureka but listens only on `127.0.0.1`. Start it with `SERVER_ADDRESS=0.0.0.0` in front of the
> command (the same applies to the other services).

> **Optional — activate MinIO file storage** (requires `minio-ddd-clean` container running, see step 1):
> ```bash
> SPRING_PROFILES_ACTIVE=dev,minio \
> MINIO_ENDPOINT=http://localhost:9000 \
> MINIO_ACCESS_KEY=minioadmin \
> MINIO_SECRET_KEY=minioadmin \
> MINIO_BUCKET=invoice-files \
> mvn -pl settlement-service/settlement-application -am spring-boot:run
> ```

All commands run from the repo root.

> **Shortcut — start everything with one command**
>
> Instead of opening ten terminals, you can use the provided shell script which handles ordering and health-checks automatically:
>
> ```bash
> # Make executable (first time only)
> chmod +x start-all-services.sh
>
> # Run from the repo root
> ./start-all-services.sh
> ```
>
> The script starts Eureka Server first, waits for it to become healthy, then starts the API Gateway, waits for it, and finally launches all remaining microservices in parallel. Per-service output is written to `logs/<service-name>.log`.
>
> Alternatively, use the **VS Code task**: open the Command Palette (`Ctrl+Shift+P`) → **Tasks: Run Task** → **Run All Microservices (script)**.

### 4. Verify all services are registered

Open the Eureka dashboard at `http://localhost:8761`. You should see the gateway, the identity service and all six business services (MSR, HCP, Visit, Settlement, Product Catalog, Order) listed as `UP`.

### 5. Obtain a JWT token

Authentication is centralised in the **Identity Service** (`identity-service/identity-application`). Obtain a token directly or via the gateway — both routes resolve to the same service:

```bash
# Via API Gateway (recommended)
curl -s -X POST http://localhost:8080/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"user","password":"Apatehia65$"}'

# Directly against the Identity Service
curl -s -X POST http://localhost:8090/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"user","password":"Apatehia65$"}'
```

Use the returned token in subsequent requests:

```bash
curl -s "http://localhost:8080/api/v1/medicalsalesrep/get?id=<uuid>" \
  -H "Authorization: Bearer <token>"
```

---

## Option B — Run Individual Docker Containers

Use this option to build and run each service as a standalone Docker container on a shared network.
All services must be on the same Docker network (`ddd-clean-net`) and use `SPRING_PROFILES_ACTIVE=prod`
so that `server.address=0.0.0.0` and Eureka IP auto-detection are activated.

### 0. Prerequisites — shared network and dependency containers

```bash
# Create the shared network (once)
docker network create ddd-clean-net

# Connect existing dependency containers to ddd-clean-net
docker network connect ddd-clean-net postgres-ddd-clean   # MSR, HCP, Product Catalog, Order (PostgreSQL)
docker network connect ddd-clean-net sqlserver-ddd-clean  # Visit (SQL Server)
docker network connect ddd-clean-net mysql-ddd-clean      # Settlement (MySQL)
docker network connect ddd-clean-net rabbitmq-ddd-clean   # RabbitMQ
docker network connect ddd-clean-net redis-ddd-clean      # Redis (Visit, Product Catalog, Order)

# RabbitMQ's built-in guest user may only connect from inside its own container, so give the
# services a user they can use from theirs (once):
docker exec rabbitmq-ddd-clean rabbitmqctl add_user ddd ddd-dev-password
docker exec rabbitmq-ddd-clean rabbitmqctl set_permissions -p / ddd ".*" ".*" ".*"
```

> If a container is already on `ddd-clean-net` the command returns an error you can safely ignore.
>
> **First run against empty databases:** the `prod` profile only validates the schema
> (`ddl-auto=validate`) and refuses to start if a table is missing. The commands below pass
> `-e SPRING_JPA_HIBERNATE_DDL_AUTO=update` so tables are created on the first run; drop it on later
> runs. All PostgreSQL databases must exist first — see the idempotent creation commands above.
> Use **one** `JWT_SECRET` of at least 32 characters for every service.

---

Each service's build command is also captured in a `<service>/build.sh` script —
`./eureka-server/build.sh`, `./visit-service/build.sh`, etc. — so the correct
context and `--build-context` flags never have to be reconstructed by hand.
Every Dockerfile also carries a header comment stating its own required
build context. The commands below are what those scripts run.

> **Build context matters.** Every Dockerfile does `COPY . .` expecting the
> service's *own* directory as the build context — not the repo root. Passing
> `.` instead sends the whole monorepo in, and the build fails, either at
> `COPY --from=<name>` (Docker tries to pull `<name>` as a registry image
> instead of using the named context you meant) or later at `mvn -pl
> <module>` (`Could not find the selected project in the reactor` — the
> module lives two directories deeper than Maven is looking).

### 1. Eureka Server

```bash
# Build
./eureka-server/build.sh
# equivalent to:
docker build -f eureka-server/Dockerfile -t eureka-server:local eureka-server

# Run
docker run -d --name eureka-server --network ddd-clean-net -p 8761:8761 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e EUREKA_USER=eureka \
  -e EUREKA_PASSWORD=eureka \
  -e EUREKA_HOSTNAME=eureka-server \
  eureka-server:local
```

Dashboard: `http://localhost:8761` (eureka / eureka)

---

### 2. API Gateway

```bash
# Build
./api-gateway/build.sh
# equivalent to:
docker build -f api-gateway/Dockerfile -t api-gateway:local api-gateway

# Run
docker run -d --name api-gateway --network ddd-clean-net -p 8080:8080 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e CORS_ALLOWED_ORIGINS=http://localhost:5173 \
  api-gateway:local
```

---

### 3. Identity Service

```bash
# Build
./identity-service/build.sh
# equivalent to:
docker build -f identity-service/identity-application/Dockerfile \
  -t identity-service:local identity-service

# Run
docker run -d --name identity-service --network ddd-clean-net -p 8090:8090 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e IDENTITY_SEED_USERNAME=user \
  -e IDENTITY_SEED_PASSWORD_HASH='$2a$12$oxidnedWihAzJbsAXyZH5OX3caBTkilYZ5Zn0pqpUt.Fv/CiYUH26' \
  -e IDENTITY_ADMIN_USERNAME=admin \
  -e IDENTITY_ADMIN_PASSWORD_HASH='$2a$12$2gd5VIxy7iE6hAshjep7p.S0dcSKefWpZ/pX1caLRtWEEtF5O6PzS' \
  -e IDENTITY_AGENT_USERNAME=agent \
  -e IDENTITY_AGENT_PASSWORD_HASH='$2a$12$9tqyPISRSdf.xmNH0nTCSu7hYaK3T5ed2ahKUzzyfSZrp4dlyssFO' \
  -e IDENTITY_SEED_MSR_ID= \
  identity-service:local
```

> **Link `user` to an MSR before creating visits or orders.** `IDENTITY_SEED_MSR_ID` is the MSR that `user` acts
> as (the token's `msr_id` claim). Visits, visit plans and orders always belong to the caller's MSR, so with it
> empty `user` gets `403 Access denied` on `/api/v1/visit/create`, `/api/v1/visitplan/create` and
> `/api/v1/orders/create`. It can stay empty on the first run, since no MSR exists yet. Once you have created an
> MSR (the Medical Sales Rep Service step below), re-run this command with its id, e.g. `-e IDENTITY_SEED_MSR_ID=0cd948b6-8ceb-42cb-9647-1bc6e72a3ade`,
> and log in again: accounts are read at startup and old tokens keep their old claims.

> **One account per rep.** Linking `user` is the quick way to try things. With more than one rep, give each its
> own account instead — `ROLE_USER` plus that rep's `msr_id`, so each rep can only act as themselves:
>
> ```bash
>   -e IDENTITY_MSRUSERS_0_USERNAME=ana \
>   -e IDENTITY_MSRUSERS_0_PASSWORDHASH='$2a$12$...' \
>   -e IDENTITY_MSRUSERS_0_MEDICALSALESREPID=0cd948b6-8ceb-42cb-9647-1bc6e72a3ade \
> ```
>
> Add `_1_`, `_2_`, ... for more reps (with compose, set `IDENTITY_MSR_<n>_USERNAME` / `_PASSWORD_HASH` / `_ID` in
> `.env`; slots 0–2 are wired). identity-service refuses to start on a duplicate username, an MSR linked to two
> accounts, a rep account without its MSR id, or an agent/admin linked to an MSR — that would let a privileged
> account also act as a rep. Keep the account the back office and Settlement UI use (`IDENTITY_CLIENT_USERNAME`)
> unlinked.

> Under the `prod` profile identity-service refuses to start without `IDENTITY_SEED_USERNAME` and a BCrypt
> `IDENTITY_SEED_PASSWORD_HASH`. The hashes above are dev credentials only — `user` / `Apatehia65$`, the admin
> `admin` / `Admin-dev-2026!` and the AI Agent Service account `agent` / `Agent-dev-2026!` — so use your own anywhere else
> (`docker run --rm httpd:2.4-alpine htpasswd -bnBC 12 "" 'your-password' | tr -d ':\n'`). Keep the single quotes so
> the shell leaves the `$`s alone.
>
> Who can do what: `user` (`ROLE_USER`) reads and works with its own records. The admin (`ROLE_ADMIN`) is needed to
> create/update products and to activate/deactivate MSRs, HCPs and products — `user` gets `403` there. Approving
> orders and changing stock need the AI Agent Service account (`agent`, `ROLE_AGENT`). Placing orders and visits
> needs an account linked to an MSR (`IDENTITY_SEED_MSR_ID` or a per-rep account, see the notes above).

Auth endpoint: `POST http://localhost:8090/auth/login`

---

### 4. Medical Sales Rep Service

```bash
# Build
./medical-sales-rep-service/build.sh
# equivalent to:
DOCKER_BUILDKIT=1 docker build \
  --build-context domain-commons=domain-commons \
  -f medical-sales-rep-service/msr-application/Dockerfile \
  -t medical-sales-rep-service:local \
  medical-sales-rep-service

# Run
docker run -d --name medical-sales-rep-service --network ddd-clean-net -p 8086:8086 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e SPRING_JPA_HIBERNATE_DDL_AUTO=update \
  -e DB_URL=jdbc:postgresql://postgres-ddd-clean:5432/medicalsalesrep_db \
  -e PG_USERNAME=root \
  -e PG_PASSWORD=river \
  -e RABBITMQ_HOST=rabbitmq-ddd-clean \
  -e RABBITMQ_USERNAME=ddd \
  -e RABBITMQ_PASSWORD=ddd-dev-password \
  medical-sales-rep-service:local
```

---

### 5. Healthcare Prof Service

```bash
# Build
./healthcare-prof-service/build.sh
# equivalent to:
DOCKER_BUILDKIT=1 docker build \
  --build-context domain-commons=domain-commons \
  -f healthcare-prof-service/hcp-application/Dockerfile \
  -t healthcare-prof-service:local \
  healthcare-prof-service

# Run
docker run -d --name healthcare-prof-service --network ddd-clean-net -p 8087:8087 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e SPRING_JPA_HIBERNATE_DDL_AUTO=update \
  -e DB_URL=jdbc:postgresql://postgres-ddd-clean:5432/healthcare_db \
  -e PG_USERNAME=root \
  -e PG_PASSWORD=river \
  -e RABBITMQ_HOST=rabbitmq-ddd-clean \
  -e RABBITMQ_USERNAME=ddd \
  -e RABBITMQ_PASSWORD=ddd-dev-password \
  healthcare-prof-service:local
```

---

### 6. Visit Service

> **Requires:** `sqlserver-ddd-clean` container on `ddd-clean-net` with `visitdb` created.

```bash
# Build
./visit-service/build.sh
# equivalent to:
DOCKER_BUILDKIT=1 docker build \
  --build-context domain-commons=domain-commons \
  -f visit-service/visit-application/Dockerfile \
  -t visit-service:local \
  visit-service

# Run
docker run -d --name visit-service --network ddd-clean-net -p 8088:8088 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e DB_URL="jdbc:sqlserver://sqlserver-ddd-clean:1433;databaseName=visitdb;encrypt=false;trustServerCertificate=true" \
  -e DB_USERNAME=sa \
  -e DB_PASSWORD=Riverplate1! \
  -e SPRING_JPA_HIBERNATE_DDL_AUTO=update \
  -e RABBITMQ_HOST=rabbitmq-ddd-clean \
  -e RABBITMQ_USERNAME=ddd \
  -e RABBITMQ_PASSWORD=ddd-dev-password \
  -e REDIS_HOST=redis-ddd-clean -e REDIS_PORT=6379 -e REDIS_PASSWORD= \
  visit-service:local
```

> `SPRING_JPA_HIBERNATE_DDL_AUTO=update` creates tables on first run. Remove it on subsequent runs.
>
> visit-service reaches MSR and HCP through Eureka client-side load balancing
> (their base URLs are hardcoded to the Eureka service ids
> `medical-sales-rep-service` / `healthcare-prof-service`, resolved by the
> `@LoadBalanced` `RestTemplate` — not by container DNS), so it only needs
> `EUREKA_URL` here, not `MSR_BASE_URL` / `HCP_BASE_URL`. Both services must
> be registered and healthy in Eureka before visit-service starts handling
> requests that call them.

---

### 7. Settlement Service

> **Requires:** `mysql-ddd-clean` container on `ddd-clean-net` with `settlementdb` created.

```bash
# Build
./settlement-service/build.sh
# equivalent to:
DOCKER_BUILDKIT=1 docker build \
  --build-context domain-commons=domain-commons \
  -f settlement-service/settlement-application/Dockerfile \
  -t settlement-service:local \
  settlement-service

# Run
docker run -d --name settlement-service --network ddd-clean-net -p 8089:8089 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e DB_URL="jdbc:mysql://mysql-ddd-clean:3306/settlementdb?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC" \
  -e DB_USERNAME=root \
  -e DB_PASSWORD=riverplate \
  -e SPRING_JPA_HIBERNATE_DDL_AUTO=update \
  -e MSR_SERVICE_BASE_URL=http://medical-sales-rep-service \
  -e RABBITMQ_HOST=rabbitmq-ddd-clean \
  -e RABBITMQ_USERNAME=ddd \
  -e RABBITMQ_PASSWORD=ddd-dev-password \
  -e INVOICE_FILE_STORAGE_PATH=/var/settlement-service/invoice-files \
  -v settlement-invoice-files:/var/settlement-service/invoice-files \
  settlement-service:local
```

> `SPRING_JPA_HIBERNATE_DDL_AUTO=update` creates tables on first run. Remove it on subsequent runs.
>
> Unlike MSR/HCP's hardcoded lookup, settlement-service's `msr.service.base-url`
> **is** read from `MSR_SERVICE_BASE_URL` (see `SettlementController`'s
> dependency on `MedicalSalesRepHttpAdapter`) and is also `@LoadBalanced`, so
> the value must be the Eureka service id — `http://medical-sales-rep-service`
> — not a container hostname.

---

### 8. Product Catalog Service

> **Requires:** `postgres-ddd-clean` on `ddd-clean-net` with `productcatalog_db` created, and RabbitMQ.

```bash
# Build
./product-catalog-service/build.sh
# equivalent to:
DOCKER_BUILDKIT=1 docker build \
  --build-context domain-commons=domain-commons \
  -f product-catalog-service/catalog-application/Dockerfile \
  -t product-catalog-service:local \
  product-catalog-service

# Run
docker run -d --name product-catalog-service --network ddd-clean-net -p 8091:8091 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e SPRING_JPA_HIBERNATE_DDL_AUTO=update \
  -e DB_URL=jdbc:postgresql://postgres-ddd-clean:5432/productcatalog_db \
  -e PG_USERNAME=root \
  -e PG_PASSWORD=river \
  -e RABBITMQ_HOST=rabbitmq-ddd-clean \
  -e RABBITMQ_USERNAME=ddd \
  -e RABBITMQ_PASSWORD=ddd-dev-password \
  -e REDIS_HOST=redis-ddd-clean -e REDIS_PORT=6379 -e REDIS_PASSWORD= \
  product-catalog-service:local
```

> Stock is held in lots (see [Stock lots and GS1](#stock-lots-and-gs1)). If `productcatalog_db` already has products
> with stock from an earlier version, move that stock into lots once:
> ```bash
> docker exec -i postgres-ddd-clean psql -U root -d productcatalog_db \
>   < product-catalog-service/catalog-infra/src/main/resources/db/stock-lots-postgresql.sql
> ```
> Run it before receiving stock with this version, and again after upgrading (it is idempotent).
> Add `-e CATALOG_MIN_REMAINING_SHELF_LIFE_DAYS=<days>` to keep lots that are about to expire from being delivered.

---

### 9. Order Service

> **Requires:** `postgres-ddd-clean` on `ddd-clean-net` with `order_db` created, RabbitMQ, and the MSR and Product Catalog services registered in Eureka.

```bash
# Build
./order-service/build.sh
# equivalent to:
DOCKER_BUILDKIT=1 docker build \
  --build-context domain-commons=domain-commons \
  -f order-service/order-application/Dockerfile \
  -t order-service:local \
  order-service

# Run
docker run -d --name order-service --network ddd-clean-net -p 8092:8092 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e JWT_SECRET=change-me-to-a-random-secret-of-32-chars-or-more \
  -e EUREKA_URL=http://eureka:eureka@eureka-server:8761/eureka/ \
  -e SPRING_JPA_HIBERNATE_DDL_AUTO=update \
  -e DB_URL=jdbc:postgresql://postgres-ddd-clean:5432/order_db \
  -e PG_USERNAME=root \
  -e PG_PASSWORD=river \
  -e RABBITMQ_HOST=rabbitmq-ddd-clean \
  -e RABBITMQ_USERNAME=ddd \
  -e RABBITMQ_PASSWORD=ddd-dev-password \
  -e REDIS_HOST=redis-ddd-clean -e REDIS_PORT=6379 -e REDIS_PASSWORD= \
  order-service:local
```

> `SPRING_JPA_HIBERNATE_DDL_AUTO=update` creates tables on first run (as for MSR, HCP, Catalog, Visit and Settlement); drop it later. For a real environment, apply each service's `*-infra/src/main/resources/db/*.sql` instead (see [Upgrading an existing environment](#upgrading-an-existing-environment)).
>
> Like visit-service, order-service reaches the MSR Service through Eureka (`@LoadBalanced` `RestTemplate`, service id `medical-sales-rep-service`). It never calls product-catalog-service directly: stock goes through the broker.

---

### Start-up order

Always start in this order: **Eureka → API Gateway → Identity → MSR → HCP → Visit → Settlement → Product Catalog → Order**

### Check logs

```bash
docker logs -f <container-name>
# e.g.
docker logs -f visit-service
```

### Rebuild a single service after code changes

```bash
./<service>/build.sh          # e.g. ./visit-service/build.sh
docker rm -f <container-name>
docker run -d ... <service>:local   # reuse the run command above
```

---

## Option C — Run with Docker Compose (Production)

All services run as Docker containers on an internal network. Only the API Gateway port is published to the host.

### 1. Fill in secrets

```bash
cp .env.example .env
# Edit .env — replace every "change-me" value with a real secret
```

### 2. Start the databases and RabbitMQ on the external Docker network

The databases and RabbitMQ live outside Compose. The services reach them on a pre-existing network called `ddd-clean-net`, by the container names in the `*_DB_URL` values of `.env`:

| Container | Used by | Databases |
|---|---|---|
| `postgres-ddd-clean` | MSR, HCP, Product Catalog, Order | `medicalsalesrep_db`, `healthcare_db`, `productcatalog_db`, `order_db` |
| `sqlserver-ddd-clean` | Visit | `visitdb` |
| `mysql-ddd-clean` | Settlement | `settlementdb` |
| `rabbitmq-ddd-clean` | all services that publish or consume events | — |

1. Create the network once on the Docker host:

   ```bash
   docker network create ddd-clean-net
   ```

2. Start the four containers as in [Option A, step 1](#1-start-the-databases), then create any missing database with [step 1b](#1b-create-databases-if-they-dont-exist).

3. Attach them to the network:

   ```bash
   for c in postgres-ddd-clean sqlserver-ddd-clean mysql-ddd-clean rabbitmq-ddd-clean; do
     docker network connect ddd-clean-net "$c"
   done
   ```

> Either command returns an error you can safely ignore if the network already exists or the container is already on it.

Don't start Redis yourself: Compose runs its own, with a password, as `redis-ddd-clean`. If one from Option A is still there, remove it first (`docker rm -f redis-ddd-clean`), or Compose fails on the name.

### 3. Build and start

```bash
docker compose up -d --build
```

The `--build` flag compiles every service JAR inside Docker (multi-stage build) — required on first run and after any code change.

This starts:

| Container | Published port | Profile |
|---|---|---|
| `eureka-server` | none (internal only) | `prod` |
| `api-gateway` | `8080` | `prod` |
| `identity-service` | none | `prod` |
| `medical-sales-rep-service` | none | `prod` |
| `healthcare-prof-service` | none | `prod` |
| `visit-service` | none | `prod` |
| `settlement-service` | none | `prod` |
| `product-catalog-service` (2 replicas) | none | `prod` |
| `order-service` (2 replicas) | none | `prod` |
| `assistant-service` | none | `prod` (assistant switched off) |
| `redis` | none | internal cache for Visit, Order and Product Catalog |
| `pwa` | `8082` (http://localhost:8082) | nginx, proxies `/api` + `/auth` to the gateway |
| `backoffice-ui` | `8083` (http://localhost:8083) | Next.js BFF, calls the gateway |

> In prod mode Swagger UI is disabled on all services. All secrets are required — missing env vars will cause the service to fail to start.
>
> Services with `depends_on: service_healthy` wait for Eureka to pass its healthcheck before starting, so the stack comes up in the correct order automatically.

### 4. Check status

```bash
# Show running containers and their state
docker compose ps

# Follow logs for all services
docker compose logs -f

# Follow logs for a single service
docker compose logs -f api-gateway
docker compose logs -f identity-service
```

### 5. Verify all services registered with Eureka

Eureka is on the internal network and has no published port. Query it through the gateway:

```bash
curl -s -u ${EUREKA_USER}:${EUREKA_PASSWORD} \
  http://localhost:8080/eureka/apps | grep '<app>'
```

Or exec into any container:

```bash
docker compose exec api-gateway \
  curl -s http://eureka-server:8761/actuator/health
```

### 6. Obtain a JWT token

```bash
curl -s -X POST http://localhost:8080/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"user","password":"Apatehia65$"}'
```

### 7. Dev override — MinIO file storage (optional)

To activate MinIO instead of local-disk storage for the Settlement Service, merge the dev override file:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build
```

### 8. Stop

```bash
# Stop and remove containers (keeps volumes)
docker compose down

# Stop, remove containers AND volumes (destructive — deletes invoice-files volume)
docker compose down -v
```

### 9. Rebuild a single service

After changing code in one service only:

```bash
docker compose up -d --build <service-name>
# e.g.
docker compose up -d --build settlement-service
```

---

## Observability

Every service image ships the OpenTelemetry Java agent, which records traces, metrics and logs without any code
changes. The agent sends them to an OpenTelemetry Collector, which passes each kind to its own backend; Grafana
reads all three.

```
each service ──(OpenTelemetry agent, OTLP)──► otel-collector ─┬─► Jaeger      traces
                                                              ├─► Prometheus  metrics
                                                              └─► Loki        logs
                                                      Grafana reads all three
```

The configuration lives in [observability/](observability/): the collector pipelines
([otel-collector-config.yaml](observability/otel-collector-config.yaml)), the Prometheus scrape of the collector
([prometheus.yml](observability/prometheus.yml)) and Grafana's pre-wired datasources
([datasources.yml](observability/grafana/provisioning/datasources/datasources.yml)).

| Tool | URL | What it shows |
|---|---|---|
| Jaeger | `http://localhost:16686` | Traces: pick a service, then *Find Traces*. A request through the gateway shows every service it touched |
| Grafana | `http://localhost:3000` (`admin` / `GRAFANA_ADMIN_PASSWORD`, default `admin`) | *Explore* → **Loki** for logs (e.g. `{service_name="visit-service"}`), **Prometheus** for metrics, **Jaeger** for traces |
| Prometheus | `http://localhost:9090` | Raw metrics, e.g. `http_server_request_duration_seconds_count` |

### With services run locally (Option A)

`mvn spring-boot:run` does not load the agent, so services started that way send nothing. To trace one, start the
stack shown under Option B below with `-p 4317:4317` added to the `otel-collector` command, and run the service from its jar with
`-javaagent:<path>/opentelemetry-javaagent.jar` and the same `OTEL_*` variables, using
`OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4317`.

### With individual containers (Option B)

**1. Start the observability stack** on `ddd-clean-net`. Run from the repo root, since the commands mount files from
`observability/`. Keep the container names: the configuration files reach each other by them.

```bash
docker run -d --name loki --network ddd-clean-net -p 3100:3100 \
  -v loki-data:/loki \
  grafana/loki:3.1.1 -config.file=/etc/loki/local-config.yaml

docker run -d --name jaeger --network ddd-clean-net -p 16686:16686 \
  -e COLLECTOR_OTLP_ENABLED=true \
  jaegertracing/all-in-one:1.76.0

docker run -d --name otel-collector --network ddd-clean-net \
  -v "$(pwd)/observability/otel-collector-config.yaml:/etc/otel-collector-config.yaml:ro" \
  otel/opentelemetry-collector-contrib:0.111.0 --config=/etc/otel-collector-config.yaml

docker run -d --name prometheus --network ddd-clean-net -p 9090:9090 \
  -v "$(pwd)/observability/prometheus.yml:/etc/prometheus/prometheus.yml:ro" \
  -v prometheus-data:/prometheus \
  prom/prometheus:v2.55.0

docker run -d --name grafana --network ddd-clean-net -p 3000:3000 \
  -e GF_SECURITY_ADMIN_PASSWORD=admin \
  -v "$(pwd)/observability/grafana/provisioning:/etc/grafana/provisioning:ro" \
  -v grafana-data:/var/lib/grafana \
  grafana/grafana:11.2.0

# The collector is ready when its log ends with "Everything is ready"
docker logs otel-collector 2>&1 | tail -5
```

**2. Point each service at the collector.** Add these lines to the service's `docker run` command (shown for MSR —
set `OTEL_SERVICE_NAME` to the container name: `eureka-server`, `api-gateway`, `identity-service`,
`medical-sales-rep-service`, `healthcare-prof-service`, `visit-service`, `settlement-service`,
`product-catalog-service`, `order-service`), then `docker rm -f` the container and run it again:

```bash
  -e OTEL_SERVICE_NAME=medical-sales-rep-service \
  -e OTEL_EXPORTER_OTLP_ENDPOINT=http://otel-collector:4317 \
  -e OTEL_EXPORTER_OTLP_PROTOCOL=grpc \
  -e OTEL_TRACES_EXPORTER=otlp \
  -e OTEL_METRICS_EXPORTER=otlp \
  -e OTEL_LOGS_EXPORTER=otlp \
  -e OTEL_RESOURCE_ATTRIBUTES=service.namespace=ddd-clean-architecture \
```

> **Without the stack**, the agent still tries to send to its default `localhost:4318` and logs repeated
> `Failed to export ... localhost:4318` errors. They are harmless; to silence them, add
> `-e OTEL_JAVAAGENT_ENABLED=false` instead of the lines above.

**3. Make a few calls** (log in, create a visit) and refresh Jaeger; data appears within 5–15 seconds.

If nothing shows up:

- `docker logs otel-collector` reports it when it cannot reach `jaeger` or `loki` — all five containers must be on
  `ddd-clean-net`.
- A service started with `OTEL_JAVAAGENT_ENABLED=false` sends nothing: check with
  `docker inspect <container> | grep OTEL`.
- On Git Bash for Windows, if the `-v "$(pwd)/..."` mounts fail, run the commands from WSL or replace `$(pwd)` with
  the full path (e.g. `//c/Users/<you>/.../vscode-remote-java-ddd-clean-architecture`).

### With Docker Compose (Option C)

Nothing to do: `docker compose up -d` starts the collector, Jaeger, Prometheus, Loki and Grafana, and every service
is already configured to send to the collector.

---

## Service Reference

| Service | Port (dev) | Module path | Database |
|---|---|---|---|
| Eureka Server | 8761 | `eureka-server` | — |
| API Gateway | 8080 | `api-gateway` | — |
| Identity Service | 8090 | `identity-service/identity-application` | — (in-memory) |
| Medical Sales Rep | 8086 | `medical-sales-rep-service/msr-application` | PostgreSQL `medicalsalesrep_db` |
| Healthcare Prof | 8087 | `healthcare-prof-service/hcp-application` | PostgreSQL `healthcare_db` |
| Visit | 8088 | `visit-service/visit-application` | SQL Server `visitdb` |
| Settlement | 8089 | `settlement-service/settlement-application` | MySQL `settlementdb` |
| Product Catalog | 8091 | `product-catalog-service/catalog-application` | PostgreSQL `productcatalog_db` |
| Order | 8092 | `order-service/order-application` | PostgreSQL `order_db` |
| Assistant (optional) | 8093 | `assistant-service/assistant-application` | — (in-memory) |
| RabbitMQ | 5672 / 15672 | external (user-managed) | — |
| MedRep PWA | 5174 (`npm run dev`) / 8082 (compose) | `pwa` | — |
| Back office | 5175 (`npm run dev`) / 8083 (compose) | `backoffice-ui` | — |
| Android app | — (emulator → gateway `10.0.2.2:8080`) | `mobile-android` | — |

---

## API Reference

All endpoints are accessible via the **API Gateway** at `http://localhost:8080`. Direct service ports are bound to `127.0.0.1` in dev (loopback only).

### Authentication — Identity Service (`/auth`)

All authentication is handled by the **Identity Service**. The endpoint is exposed directly on port `8090` and proxied through the API Gateway at `http://localhost:8080/auth/login`.

Dev credential: `user` / `Apatehia65$` (dev profile only — under `prod`, set `IDENTITY_SEED_USERNAME` and a BCrypt `IDENTITY_SEED_PASSWORD_HASH`; see `.env.example`). Approving/rejecting orders and changing stock need the AI Agent Service account (`ROLE_AGENT`), which exists only when `IDENTITY_AGENT_USERNAME` / `IDENTITY_AGENT_PASSWORD_HASH` are set. Managing the catalog and activating/deactivating HCPs, MSRs and products need the admin account (`ROLE_ADMIN`, `IDENTITY_ADMIN_USERNAME` / `IDENTITY_ADMIN_PASSWORD_HASH`). Set `IDENTITY_SEED_MSR_ID` to an existing MSR's id to let the regular user create visits, visit plans and orders for that MSR and confirm delivery of its orders — without it they get `403`. With several reps, give each its own account instead (`IDENTITY_MSRUSERS_<n>_USERNAME` / `_PASSWORDHASH` / `_MEDICALSALESREPID`).

| Method | Path | Description |
|---|---|---|
| `POST` | `/auth/login` | Returns a JWT bearer token |

Request body:
```json
{ "username": "user", "password": "Apatehia65$" }
```

Example response:
```json
{
  "token": "eyJhbGciOiJIUzI1NiJ9...",
  "username": "user",
  "roles": ["ROLE_USER"]
}
```

Include the token in all subsequent requests:
```
Authorization: Bearer <token>
```

---

### Medical Sales Rep Service — `/api/v1/medicalsalesrep`

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/medicalsalesrep/create` | Create a new medical sales rep |
| `PUT` | `/api/v1/medicalsalesrep/update` | Update an existing rep. Requires `reason` (why the record is changed, at most 500 characters; kept in the audit trail), otherwise `400`. |
| `GET` | `/api/v1/medicalsalesrep/{id}/history` | The rep's audit trail, oldest first — `ROLE_ADMIN` only (see [Audit trail](#audit-trail-alcoa)) |
| `POST` | `/api/v1/medicalsalesrep/{id}/activate` | Activate a rep — `ROLE_ADMIN` only |
| `POST` | `/api/v1/medicalsalesrep/{id}/deactivate` | Deactivate a rep — `ROLE_ADMIN` only |
| `GET` | `/api/v1/medicalsalesrep/get?id=<uuid>` | Get a rep by ID |
| `POST` | `/api/v1/medicalsalesrep/list` | List reps (with criteria filter) |

---

### Healthcare Prof Service — `/api/v1/healthcareprof`

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/healthcareprof/create` | Create a new healthcare professional |
| `PUT` | `/api/v1/healthcareprof/update` | Update an existing HCP. Requires `reason` (why the record is changed, at most 500 characters; kept in the audit trail), otherwise `400`. |
| `GET` | `/api/v1/healthcareprof/{id}/history` | The HCP's audit trail, oldest first — `ROLE_ADMIN` only |
| `POST` | `/api/v1/healthcareprof/{id}/activate` | Activate an HCP — `ROLE_ADMIN` only |
| `POST` | `/api/v1/healthcareprof/{id}/deactivate` | Deactivate an HCP — `ROLE_ADMIN` only |
| `GET` | `/api/v1/healthcareprof/get?id=<uuid>` | Get an HCP by ID |
| `POST` | `/api/v1/healthcareprof/list` | List HCPs (with criteria filter) |
| `GET` | `/api/v1/healthcareprof/specialties` | List available specialties |

---

### Visit Service — `/api/v1/visit` and `/api/v1/visitplan`

Sequence diagrams: [Create Visit](docs/diagrams/create-visit.md) · [Create VisitPlan](docs/diagrams/create-visit-plan.md).

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/visit/create` | Create a visit for the caller's own MSR (token `msr_id`; a body `medicalSalesRepId` must match or the call gets `403`); optional `items: [{productId, quantity}]` — the products handed out (1–1000 units each, at most 50 products; repeated products are added up) |
| `PUT` | `/api/v1/visit/update` | Update one of the caller's own visits (another MSR's visit answers as not found); `items` replaces the list, `[]` clears it, omitting it keeps the current items. Requires `reason` (why the record is changed, at most 500 characters; kept in the audit trail), otherwise `400`. |
| `GET` | `/api/v1/visit/{id}/history` | The visit's audit trail, oldest first — `ROLE_ADMIN` only |
| `GET` | `/api/v1/visit/get?id=<uuid>` | Get a visit by ID |
| `POST` | `/api/v1/visit/list` | List visits (with criteria filter) |
| `POST` | `/api/v1/visitplan/create` | Create a visit plan for the caller's own MSR (token `msr_id`; a body `medicalSalesRepId` must match or the call gets `403`); optional `items` — the products to bring, same rules as visits |
| `PUT` | `/api/v1/visitplan/update` | Update one of the caller's own visit plans (another MSR's plan answers as not found); `items` replaces the list, `[]` clears it, omitting it keeps the current items. Requires `reason` (why the record is changed, at most 500 characters; kept in the audit trail), otherwise `400`. |
| `GET` | `/api/v1/visitplan/{id}/history` | The visit plan's audit trail, oldest first — `ROLE_ADMIN` only |
| `GET` | `/api/v1/visitplan/suggestions?month=YYYY-MM` | **Read-only** draft of a month of visit plans (default: next month) from the MSR's own visit history: active HCPs that are due, most overdue first, on weekdays in hourly slots from 09:00 (max 6/day) around existing plans, each with a `reason`. Nothing is saved — accept a suggestion by creating it. A rep gets their own; the AI Agent Service (`ROLE_AGENT`) must pass `medicalSalesRepId`. Each suggestion lists `items` to bring: per product, the average quantity over the HCP's last 3 visits that recorded products, with `inStock` — whether product-catalog-service has enough for that product's total across the month (`null` if the catalog can't be reached) |
| `GET` | `/api/v1/visitplan/order-draft?month=YYYY-MM` | **Read-only** draft of the month's product order (default: next month): the `items` of the MSR's active visit plans that month added up per product (`lines`, each with `plannedVisits` and `inStock`), plus `orderRequests` — bodies ready for `POST /api/v1/orders/create`, at most 20 lines each, leaving out products the catalog reports as short. Nothing is ordered. Samples the rep already holds are not tracked, so nothing is subtracted. Same caller rules as suggestions |
| `GET` | `/api/v1/visitplan/get?id=<uuid>` | Get a visit plan by ID |
| `POST` | `/api/v1/visitplan/list` | List visit plans (with criteria filter) |

---

### Settlement Service — `/api/v1/settlement`

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/settlement/create` | Create a settlement |
| `PUT` | `/api/v1/settlement/update` | Update a settlement |
| `GET` | `/api/v1/settlement/get?id=<uuid>` | Get a settlement by ID |
| `POST` | `/api/v1/settlement/list` | List settlements (with criteria filter) |
| `POST` | `/api/v1/settlement/invoice/upload` | Upload invoice file (`multipart/form-data`) — params: `settlementId`, `invoiceId`, part: `file` |

---

### Product Catalog Service — `/api/v1/products`

Why each product rule exists (GS1, GxP/GDP, GAMP 5), with requirements traced to their tests: [PRODUCTS.md](PRODUCTS.md).

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/products/create` | Create a product (`name`, `description`, `price`, `unit`, optional `gtin`, `lotTracked` (default `true`; `false` for promotional material), `storageCondition` (required when lot-tracked, see [Storage and transport conditions](#storage-and-transport-conditions)), and `initialStock` with the first lot's `batchNumber` and `expirationDate`). New products are **inactive** — `ROLE_ADMIN` only |
| `PUT` | `/api/v1/products/update` | Update name, description, price, unit, `storageCondition` (left out: kept; a medicine's cannot be removed), and set the GTIN once (never stock). Requires `reason` (why the record is changed, at most 500 characters; kept in the audit trail), otherwise `400`. — `ROLE_ADMIN` only |
| `GET` | `/api/v1/products/{id}/history` | The product's audit trail (details, lots, stock), oldest first — `ROLE_ADMIN` only |
| `GET` | `/api/v1/products/reservations/{orderId}/history` | An order's stock reservation audit trail — `ROLE_ADMIN` only |
| `POST` | `/api/v1/products/{id}/activate` | Activate a product (only active products can be ordered) — `ROLE_ADMIN` only |
| `POST` | `/api/v1/products/{id}/deactivate` | Deactivate a product — `ROLE_ADMIN` only |
| `GET` | `/api/v1/products/{id}` | Get a product by ID (cached in Redis); `stock` is the units on hand across its lots |
| `POST` | `/api/v1/products/list` | List products by name |
| `GET` | `/api/v1/products/{id}/availability?quantity=<n>` | Active, and its deliverable lots hold at least `n`? (internal, unauthenticated) |
| `POST` | `/api/v1/products/{id}/restock` | Goods receipt of one batch: `quantity` with `batchNumber` + `expirationDate`, or the pack's GS1 code in `gs1`; only `quantity` for a product that is not lot-tracked — `ROLE_AGENT` only (AI Agent Service) |
| `GET` | `/api/v1/products/{id}/lots` | The product's lots, first expiry first out, with `expired` / `allocatable` as of today |
| `POST` | `/api/v1/products/{id}/lots/quarantine` | Block a lot (`batchNumber`, `reason`): its units are no longer delivered — `ROLE_ADMIN` only |
| `POST` | `/api/v1/products/{id}/lots/lift-quarantine` | Release a lot from quarantine (`batchNumber`, `reason`) — `ROLE_ADMIN` only |
| `GET` | `/api/v1/products/{id}/lots/recipients?batchNumber=<b>` | Recall: the orders that received units of the lot — `ROLE_ADMIN` only |
| `POST` | `/api/v1/products/{id}/lots/excursions` | Record a data logger's readings for a lot (`batchNumber`, `source`, `observedFrom`, `observedTo`, `minTemperatureC`, `maxTemperatureC`, `maxHumidityPercent`, `lightExposed`, `note`); a breach of the product's storage conditions quarantines the lot — `ROLE_ADMIN` or `ROLE_AGENT` |
| `POST` | `/api/v1/products/{id}/lots/reject` | Quality rejects a quarantined lot (`batchNumber`, `reason`): its units leave the stock on hand for good — `ROLE_ADMIN` only |
| `POST` | `/api/v1/products/{id}/reserve-stock` | Reserve stock manually, first expiry first out; the answer lists the lots — `ROLE_AGENT` only (orders reserve through the saga) |
| `POST` | `/api/v1/products/{id}/release-stock` | Give manually reserved units back to a batch (`quantity`, `batchNumber`) — `ROLE_AGENT` only |

#### Stock lots and GS1

A product is one trade item, identified by its **GTIN**. Its stock is held in **lots**: units of one manufacturing
batch, each with its own expiration date, quantity and status. A product's stock on hand is the sum of its lots.
This follows GS1 (the identifiers printed on medicine packs) and Good Distribution Practice, so what reaches Medical
Sales Reps and Healthcare Professionals can be traced and recalled.

| Identifier | Where | Rule | GS1 |
|---|---|---|---|
| `gtin` | product | 8, 12, 13 or 14 digits with a valid mod-10 check digit; stored as 14 digits (GTIN-13 `9506000134352` is stored as `09506000134352`); one product per GTIN | AI 01 |
| `batchNumber` | lot | 1–20 characters of GS1 character set 82 (letters, digits, `!"%&'()*+,-./:;<=>?_`; no spaces); unique per product | AI 10 |
| `expirationDate` | lot | ISO `yyyy-MM-dd`; one per batch | AI 17 |

```bash
# Create a product with its GTIN and a first lot (admin)
curl -X POST http://localhost:8091/api/v1/products/create \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"Insulin 100IU","price":20.00,"unit":"VIAL","gtin":"9506000134352",
       "initialStock":50,"batchNumber":"L2026-07A","expirationDate":"2027-03-31",
       "storageCondition":{"minTemperatureC":2,"maxTemperatureC":8}}'

# Receive another batch by scanning the pack (AI Agent Service)
curl -X POST http://localhost:8091/api/v1/products/<id>/restock \
  -H "Authorization: Bearer $AGENT_TOKEN" -H "Content-Type: application/json" \
  -d '{"quantity":100,"gs1":"(01)09506000134352(17)270630(10)L2026-09B(21)SN000124"}'

# Recall: quarantine the batch, then list who received it (admin)
curl -X POST http://localhost:8091/api/v1/products/<id>/lots/quarantine \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"batchNumber":"L2026-07A","reason":"Recall R-2026-17"}'
curl "http://localhost:8091/api/v1/products/<id>/lots/recipients?batchNumber=L2026-07A" \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

**GS1 codes.** `restock` reads the GS1 element string of the pack's DataMatrix:

- Both forms are accepted: the human-readable one with each AI in parentheses, as above, and raw scanner output.
  Raw output has a leading symbology identifier such as `]d2`, and each variable-length field ends with the GS
  separator (ASCII 29). In the human-readable form a batch number cannot contain `(` or `)`; use the raw form.
- Supported AIs: 01 GTIN, 10 batch, 17 expiration date, 11 production date and 21 serial. Anything else, a repeated AI
  or malformed data is refused with `400` rather than guessed.
- Dates are YYMMDD, and day `00` means the last day of the month. The century follows the GS1 rule: the one placing
  the year between 49 years before and 50 years after the current year.
- When `batchNumber` / `expirationDate` are also typed they must agree with the code. The code's GTIN must be the
  product's GTIN, so the wrong item cannot be booked in.
- A serial number (AI 21) is read but not stored: stock is tracked per lot, not per pack.

**Business rules.**

- **No stock without a lot.** Stock only enters through a goods receipt (or `initialStock` on create), which needs a
  batch number and an expiration date for a lot-tracked product. Receiving a batch already on file adds to that lot,
  and only with the same expiration date. Expired goods are refused.
- **First expiry, first out (FEFO).** Orders take units from the lot that expires first, then the next. One order
  line may span several lots, and the lots used are stored with the reservation. Releasing an order (rejected or
  cancelled) gives the units back to those same lots.
- **What is never delivered:**
  - quarantined lots;
  - expired lots (a lot is usable through its expiration day, UTC);
  - lots expiring within `catalog.stock.min-remaining-shelf-life-days` (env `CATALOG_MIN_REMAINING_SHELF_LIFE_DAYS`;
    default `0`). This is the GDP minimum remaining shelf life at dispatch.

  Their units stay on hand (`stock`) but don't count for `availability`. An order that can't be covered by deliverable
  lots is rejected with `Insufficient stock for product <id>`.
- **Quarantine and recall.** Quarantining a lot blocks it at once; units already allocated to orders are not taken
  back. `lots/recipients` lists every order that received units of the lot, with its reservation status, and
  order-service resolves each order to its MSR. Both quarantine changes need a reason.
- **Promotional material** (brochures, leaflets, samples' literature): create the product with `"lotTracked":false`.
  Batch numbers and expiration dates are medicine traceability rules (EU FMD, DSCSA, GDP) and GS1 does not require
  them, so such a product may receive stock with only a `quantity`. Those units go into its `UNBATCHED` lot, which has
  no expiration date; `release-stock`, `lots/quarantine`, `lots/lift-quarantine` and `lots/recipients` reach it when
  `batchNumber` is left out. To withdraw a version of the material, receive it under its approval code as
  `batchNumber` with the date its approval ends as `expirationDate` (EFPIA / PhRMA codes): it is delivered before
  undated units and never after that date. An expiration date needs a batch number. `UNBATCHED` is reserved, and
  `lotTracked` is fixed at creation.

  ```bash
  curl -X POST http://localhost:8091/api/v1/products/create \
    -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
    -d '{"name":"Insulin patient brochure","price":0.00,"unit":"UNIT","lotTracked":false,"initialStock":500}'
  curl -X POST http://localhost:8091/api/v1/products/<id>/restock \
    -H "Authorization: Bearer $AGENT_TOKEN" -H "Content-Type: application/json" \
    -d '{"quantity":200,"batchNumber":"PP-INS-0042","expirationDate":"2027-06-30"}'
  ```
- **GTIN.** A GTIN stays with its trade item (GS1 GTIN Management Standard). It can be set once, on create or on a
  later update, and then neither changed nor removed. A different item gets a new product.
- **Kept exactly as entered, or refused** (GAMP 5 data integrity, ALCOA+). Codes are never trimmed, re-cased or
  shortened.
- **Every change is attributable.** These events carry the authenticated `actor`, `correlationId` and `occurredAt` in
  their envelope:
  - `catalog.product.created` / `.updated` (with `gtin`);
  - `.restocked` (with `batchNumber`, `expirationDate`, `stockDelta`);
  - `.lot-quarantined` / `.lot-quarantine-lifted` (with `batchNumber`, `reason`);
  - `.lot-excursion-recorded` (with `batchNumber`, and in `reason` what was read and how it breached the conditions);
  - `.lot-rejected` (with `batchNumber`, the units written off as `stockDelta`, `remainingStock`, `reason`).

  The fields are additive, so the event schema version stays `1`.

#### Storage and transport conditions

Good Distribution Practice requires medicines to be stored and transported as their label says (EU GDP Guidelines
2013/C 343/01 chapters 3 and 9; 21 CFR 211.142; for drug samples 21 CFR 203.32), excursions to be recorded and
investigated, and affected stock to be kept from use until Quality decides. GS1 GDSN carries the same range as the
trade item's minimum and maximum storage and handling temperature.

| Field of `storageCondition` | Rule |
|---|---|
| `minTemperatureC`, `maxTemperatureC` | Required; °C with at most one decimal, −90 to 60; minimum not above maximum |
| `maxHumidityPercent` | Optional relative humidity limit, 1–100 |
| `protectFromLight` | Optional, default `false` |
| `coldChain`, `description` | Returned only: `coldChain` is true when the product must stay at or below 8 °C |

- **Required for medicines.** Creating a lot-tracked product without `storageCondition` is refused with `400`.
  Promotional material may have none. Products created before this version have none until an update adds them;
  readings cannot be recorded for them until then. A change of conditions is in the audit trail like any other edit.
- **Excursions.** A data logger or monitoring system (with the agent's service token) or Quality sends the readings
  for a lot over a period. Every record is kept, whether within the conditions or not. A breach puts an available lot
  in quarantine at once, giving what was read and the conditions as the reason. Building the monitoring itself
  (sensors, mapping, alarms) is out of scope; it belongs in a validated monitoring system that calls this endpoint.
- **Quality's decision.** Lift the quarantine (`lots/lift-quarantine`) to release the lot, or reject it
  (`lots/reject`). Only a quarantined lot can be rejected, and rejection is final: the lot can no longer be
  delivered, released or received into, and its units no longer count as `stock` (they are kept on the lot for
  reconciliation with the destruction record). Units given back to a rejected lot by a cancelled order stay rejected.
- **On the way to the MSR.** Each reservation line records the product's conditions, and `catalog.reservation.confirmed`
  carries them to order-service, which keeps them on the order line. See the order service's delivery rules.

```bash
# Conditions on a new medicine (admin)
curl -X POST http://localhost:8091/api/v1/products/create \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"Insulin 100IU","price":20.00,"unit":"VIAL","initialStock":50,"batchNumber":"L2026-07A",
       "expirationDate":"2027-03-31","storageCondition":{"minTemperatureC":2,"maxTemperatureC":8,"protectFromLight":true}}'

# A fridge logger read 12.4 °C overnight: the lot is quarantined
curl -X POST http://localhost:8091/api/v1/products/<id>/lots/excursions \
  -H "Authorization: Bearer $AGENT_TOKEN" -H "Content-Type: application/json" \
  -d '{"batchNumber":"L2026-07A","source":"Fridge 3 logger","observedFrom":"2026-10-23T22:00:00Z",
       "observedTo":"2026-10-24T06:00:00Z","minTemperatureC":3.1,"maxTemperatureC":12.4}'
# {"lot":{"status":"QUARANTINED",…},"withinConditions":false,"quarantined":true,
#  "breaches":["Highest temperature 12.4 °C is above 8.0 °C."],…}

# Quality rejects it (or lifts the quarantine)
curl -X POST http://localhost:8091/api/v1/products/<id>/lots/reject \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"batchNumber":"L2026-07A","reason":"Stability data do not cover 12.4 °C"}'
```

Upgrading an existing database: run `product-catalog-service/catalog-infra/src/main/resources/db/storage-conditions-postgresql.sql`
after `stock-lots-postgresql.sql`, and `order-service/order-infra/src/main/resources/db/transport-conditions-postgresql.sql`.
Both are idempotent; dev databases get the columns from `ddl-auto=update`.

---

### Order Service — `/api/v1/orders`

Sequence diagram: [Order stock saga](docs/diagrams/order-saga.md) — create, reserve, approve or reject (compensation), deliver.

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/orders/create` | Place an order for the caller's own MSR (token `msr_id`; a body `medicalSalesRepId` must match or the call gets `403`) — **asynchronous**: `202 Accepted`, `Location: /api/v1/orders/{id}`, status `AWAITING_STOCK` |
| `GET` | `/api/v1/orders/{id}` | Get an order; poll it after creating |
| `GET` | `/api/v1/orders/{id}/history` | The order's audit trail (status changes, approver), oldest first — `ROLE_ADMIN` only |
| `POST` | `/api/v1/orders/list` | List orders, optionally for one rep |
| `POST` | `/api/v1/orders/{id}/approve` | Approve a `PENDING_APPROVAL` order — `ROLE_AGENT` only (approver = JWT subject) |
| `POST` | `/api/v1/orders/{id}/reject` | Reject a `PENDING_APPROVAL` order, body `{"reason": "..."}`; the catalog releases its stock — `ROLE_AGENT` only |
| `POST` | `/api/v1/orders/{id}/confirm-delivery` | Idempotent `APPROVED` → `DELIVERED` — the AI Agent Service, or the MSR the order was placed for (token `msr_id`). Body: the transport report, required when `transportCheckRequired` is true; a break gives `DELIVERY_QUARANTINED` instead |
| `POST` | `/api/v1/orders/{id}/delivery/release` | Quality releases a quarantined delivery, body `{"reason": "..."}` → `DELIVERED` — `ROLE_ADMIN` only |
| `POST` | `/api/v1/orders/{id}/delivery/reject` | Quality rejects a quarantined delivery, body `{"reason": "..."}` → `DELIVERY_REJECTED` (goods await destruction) — `ROLE_ADMIN` only |
| `GET` | `/api/v1/orders/{id}/approval-status` | Is the order approved? (internal, unauthenticated) |

Statuses: `AWAITING_STOCK` → `PENDING_APPROVAL` (stock reserved, priced) or `STOCK_REJECTED` → `APPROVED` / `REJECTED` → `DELIVERED`, or `DELIVERY_QUARANTINED` → `DELIVERED` / `DELIVERY_REJECTED`. An order has 1–20 lines; prices come from the catalog when the stock is reserved.

**Transport (GDP).** Each line carries its product's `storageCondition` from the catalog, and the order shows
`transportCheckRequired` when any line has one. Confirming delivery of such an order needs the receiver's report:

| Field | Rule |
|---|---|
| `conditionsMaintained` | Required: did transport keep the conditions? |
| `minTemperatureC`, `maxTemperatureC`, `maxHumidityPercent`, `lightExposed` | Optional: the shipment logger's readings, compared with every line's conditions |
| `note` | Optional, at most 500 characters |

- `conditionsMaintained: false`, or any reading outside a line's conditions (even with `true`), quarantines the
  delivery: `DELIVERY_QUARANTINED`, with each breach in `deliveryCheck.breaches`. The goods arrived but must not be
  used.
- Quality then releases it (`DELIVERED`, and the catalog fulfils the reservation) or rejects it (`DELIVERY_REJECTED`;
  the reservation is fulfilled too, since the units left stock). Both need a reason; who decided and why are kept in
  `deliveryCheck` and in the audit trail.
- Events: `order.delivery-quarantined` (with `breaches`, `reason` = the note), `order.delivery-released` followed by
  `order.delivered`, and `order.delivery-rejected`.

```bash
# The rep confirms delivery; the cool box logger read 11 °C
curl -X POST http://localhost:8080/api/v1/orders/<order uuid>/confirm-delivery \
  -H "Authorization: Bearer <rep token>" -H "Content-Type: application/json" \
  -d '{"conditionsMaintained":true,"minTemperatureC":3.0,"maxTemperatureC":11.0}'
# {"status":"DELIVERY_QUARANTINED","transportCheckRequired":true,
#  "deliveryCheck":{"breaches":["Insulin 100IU: Highest temperature 11.0 °C is above 8.0 °C."],…},…}
```

```bash
# Place an order (the rep must exist and be active; products must be active)
curl -si -X POST http://localhost:8080/api/v1/orders/create \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -d '{"medicalSalesRepId":"<msr uuid>","lines":[{"productId":"<product uuid>","quantity":4}]}'
# HTTP/1.1 202
# Location: /api/v1/orders/<order uuid>
# {"id":"<order uuid>","status":"AWAITING_STOCK","lines":[{"productId":"…","productName":null,"quantity":4,"unitPrice":null,…}],"totalAmount":null,…}

# Poll until the saga has answered (usually within ~2 s)
curl -s http://localhost:8080/api/v1/orders/<order uuid> -H "Authorization: Bearer <token>"
# {"status":"PENDING_APPROVAL","lines":[{"productName":"Amoxicillin 500mg","quantity":4,"unitPrice":12.50,"lineTotal":50.00}],"totalAmount":50.00,…}
# or {"status":"STOCK_REJECTED","rejectionReason":"Insufficient stock for product <uuid>",…}
```

---

## Swagger UI

Each microservice exposes an interactive Swagger UI (powered by **springdoc-openapi**) when running in `dev` mode. Use it to explore endpoints, read request/response schemas, and execute calls directly from the browser.

> **Dev only:** Swagger UI is disabled when `SPRING_PROFILES_ACTIVE=prod` (Docker Compose / production deployments).

### Direct access (per service)

| Service | Swagger UI | OpenAPI JSON |
|---|---|---|
| Identity Service | http://localhost:8090/swagger-ui/index.html | http://localhost:8090/v3/api-docs |
| Medical Sales Rep | http://localhost:8086/swagger-ui/index.html | http://localhost:8086/v3/api-docs |
| Healthcare Prof | http://localhost:8087/swagger-ui/index.html | http://localhost:8087/v3/api-docs |
| Visit | http://localhost:8088/swagger-ui/index.html | http://localhost:8088/v3/api-docs |
| Settlement | http://localhost:8089/swagger-ui/index.html | http://localhost:8089/v3/api-docs |
| Product Catalog | http://localhost:8091/swagger-ui/index.html | http://localhost:8091/v3/api-docs |
| Order | http://localhost:8092/swagger-ui/index.html | http://localhost:8092/v3/api-docs |
| Assistant | http://localhost:8093/swagger-ui/index.html | http://localhost:8093/v3/api-docs |

### How to authenticate in Swagger UI

1. Obtain a JWT token from the Identity Service (see [Authentication](#authentication--identity-service-auth) above).
2. Open the Swagger UI of the target service.
3. Click **Authorize** (lock icon, top right).
4. Enter `Bearer <your-token>` in the **bearerAuth** field and click **Authorize**.
5. All subsequent requests from the UI will include the token automatically.

### API Gateway proxy

The API Gateway does **not** proxy Swagger UI paths. Access each service's Swagger UI directly on its own port as shown in the table above.

---

## Security

To report a vulnerability, and for each OWASP Top 10 finding with its fix, see [SECURITY.md](SECURITY.md).

### Authentication & Authorization

- **Token issuance** is centralised in `identity-service` (`POST /auth/login`, port `8090`).
- JWT bearer tokens are validated by the API Gateway before routing to any downstream service.
- Each microservice also validates the token independently (defence in depth).
- Tokens are signed with a shared `JWT_SECRET` (≥ 32 chars, HS256). **Rotate this secret in production.**
- The `/auth/**` and `/error` paths are public; all other paths require a valid token.
- Passwords are hashed with BCrypt (cost factor 12) — OWASP A02 compliant.
- All login attempts (success and failure) are written to `AUDIT` level logs with the sanitized username.

### CORS

The gateway allows only the origins listed in `CORS_ALLOWED_ORIGINS` (defaults to `http://localhost:5173` and `http://localhost:3000` in dev). Set a specific production origin in `.env`.

### Security Headers

All responses include:
- `X-Content-Type-Options: nosniff`
- `X-Frame-Options: DENY`
- `Strict-Transport-Security` (HSTS)
- `Referrer-Policy: no-referrer`

### Network Isolation

- In dev, services bind to `127.0.0.1` only — they are not reachable from outside the host.
- In Docker Compose, only the API Gateway publishes a port (`8080`). All other services are on an internal Docker network with no published ports.

### Audit Logging

All `/auth/login` attempts (success and failure) are logged at the `AUDIT` level with the sanitized username and resolved client IP.

#### Audit trail (ALCOA+)

HCP, MSR, Product Catalog, Order and Visit keep a permanent audit trail in their own database, in the `audit_event`
table. Every change is written there in the **same transaction** as the change itself, and the audit row is never
purged:

- **HCP, MSR, Product Catalog, Order:** every integration event the service raises, next to its outbox row. The outbox
  row is purged a few days after it is published (`*.outbox.retention`, default `P7D`).
- **Visit** (SQL Server): `visit.created`, `visit.updated`, `visit.attachment-added` (file name, type, size and
  SHA-256 of the stored file), `visit-plan.created`, `visit-plan.updated` and `visit-plan.deactivated` (when its HCP
  or MSR is deactivated). These are written for the audit trail only; visit-service publishes nothing.

| Column | ALCOA+ | Content |
|---|---|---|
| `actor` | Attributable | The authenticated principal (JWT subject). `NULL` for steps a service takes on its own, such as the stock saga; `producer` and `correlation_id` attribute those. |
| `occurred_at` | Contemporaneous | When the change committed (UTC), taken in the same transaction |
| `payload` | Original, Legible | The event envelope as published (JSON), never re-serialized |
| `aggregate_type`, `aggregate_id`, `aggregate_version` | Complete, Consistent | Which record changed, and its change number. The number is unique per record, so a gap shows a missing entry |
| `event_type` | | What happened, e.g. `catalog.product.lot-quarantined` |
| `reason` | Attributable, Complete | For an edit: why it was made, as entered by the person (required on every update) |
| `changes` | Original, Complete | For an edit (`hcp.updated`, `msr.updated`, `catalog.product.updated`, `visit.updated`, `visit-plan.updated`): each changed field with its previous and new value, `[{"field":"email","from":"…","to":"…"}]`. Covers fields the published event leaves out, such as e-mail, specialties and addresses. `NULL` for other events |

- **Append-only, at three levels:**
  - The application can only insert and read: the entity is `@Immutable`, and its repository has no update or delete
    methods.
  - `audit-postgresql.sql` (and, for Visit, `audit-sqlserver.sql`) makes the database refuse `UPDATE`, `DELETE` and
    `TRUNCATE`, whoever runs them.
  - `app-user-postgresql.sql` (Visit: `app-user-sqlserver.sql`) creates the service's own database user (`hcp_user`,
    `msr_user`, `catalog_user`, `order_user`, `visit_user`). That user owns nothing and has only `SELECT, INSERT` on
    `audit_event`, so the service can't change its trail or remove the guard. See
    [Least-privilege database users](#least-privilege-database-users).
- **A record's history,** oldest first, for admins (`ROLE_ADMIN`):

  | Service | Endpoint |
  |---|---|
  | HCP | `GET /api/v1/healthcareprof/{id}/history` |
  | MSR | `GET /api/v1/medicalsalesrep/{id}/history` |
  | Product Catalog | `GET /api/v1/products/{id}/history`, `GET /api/v1/products/reservations/{orderId}/history` |
  | Order | `GET /api/v1/orders/{id}/history` |
  | Visit | `GET /api/v1/visit/{id}/history`, `GET /api/v1/visitplan/{id}/history` |

  Each entry has `version`, `eventType`, `occurredAt`, `actor`, `correlationId`, `reason`, `changes` (`field`, `from`,
  `to`) and `data`. An unknown id answers `[]`. Or in SQL:
  ```sql
  SELECT aggregate_version, occurred_at, actor, event_type, payload
  FROM audit_event WHERE aggregate_type = 'product' AND aggregate_id = '<id>' ORDER BY aggregate_version;
  ```
  The aggregate types are `hcp`, `msr`, `product`, `reservation` (catalog stock reservations), `order`, `visit` and
  `visit-plan`. Who created a visit and who last changed it, and when, are its first and last entries.
- **Reason for change.** Every update (HCP, MSR, product, visit, visit plan) needs a `reason`; without one the
  update is refused with `400 A reason for the change is required.` The web app (`application-ui`), the PWA and the
  Android app ask for it on their edit forms. The AI Agent Service must send it too when it updates products.
- **Not covered yet:**
  - Status changes (activate, deactivate, approve) don't ask for a reason; reject and quarantine already take one of
    their own.
  - Status changes (activate, approve, quarantine, …) record the new state only. The previous state follows from the
    rules (e.g. only `PENDING_APPROVAL` can be approved). Stock events record the quantity moved and what was left.
  - Backups and the retention period are set up outside this repository.
  - Under the `dev` profile HCP, MSR, Product Catalog and Order write no events, so nothing is audited either. Visit
    audits under every profile.
  - Visits made before this version have no `visit.created` entry; their trail starts at their next change.

#### Least-privilege database users

By default the services connect as `root`, which owns every table and can drop the audit guard. In production,
connect each PostgreSQL service as its own user. Create the users once, after the other scripts, as `root`.
Run this from the repository folder:

```bash
for pair in \
  "healthcare_db:healthcare-prof-service/hcp-infra:hcp_user" \
  "medicalsalesrep_db:medical-sales-rep-service/msr-infra:msr_user" \
  "productcatalog_db:product-catalog-service/catalog-infra:catalog_user" \
  "order_db:order-service/order-infra:order_user"; do
  IFS=: read -r db dir user <<< "$pair"
  read -rsp "Password for $user: " pw; echo
  docker exec -i postgres-ddd-clean psql -U root -d "$db" -v ON_ERROR_STOP=1 \
    -v app_user="$user" -v app_password="$pw" < "$dir/src/main/resources/db/app-user-postgresql.sql" || break
done
```

Then start each service with its user: `PG_USERNAME=hcp_user` and `PG_PASSWORD=<its password>` (in `.env`:
`HCP_PG_USERNAME`, `HCP_PG_PASSWORD`, and so on). Use `ddl-auto=validate`, the `prod` profile's default. Drop any
`SPRING_JPA_HIBERNATE_DDL_AUTO=update`: these users can't create or alter tables. Schema changes are made with
the scripts, as `root`.

- The user can read and change the service's tables, but only `SELECT` and `INSERT` on `audit_event`. It owns
  nothing, so it can't drop the guard triggers, alter tables or truncate.
- Run the script again to change a password, and after any script that adds tables.
- **Visit (SQL Server):** create `visit_user` with `app-user-sqlserver.sql`, then start the service with
  `DB_USERNAME=visit_user` (`.env`: `VISIT_DB_USERNAME`, `VISIT_DB_PASSWORD`). The password must not contain `'`:
  ```bash
  docker cp visit-service/visit-infra/src/main/resources/db/app-user-sqlserver.sql sqlserver-ddd-clean:/tmp/
  read -rsp "Password for visit_user: " pw; echo
  docker exec sqlserver-ddd-clean /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P 'Riverplate1!' -No -b \
    -d visitdb -v APP_LOGIN=visit_user APP_PASSWORD="$pw" -i /tmp/app-user-sqlserver.sql
  ```
- Check it: as the service's user, a `DELETE` must fail with `permission denied for table audit_event`:
  ```bash
  docker exec -e PGPASSWORD='<password>' postgres-ddd-clean psql -h localhost -U order_user -d order_db -c "DELETE FROM audit_event;"
  ```

### Production Checklist

- [ ] Replace all `change-me` values in `.env`
- [ ] Use a random JWT secret of at least 32 characters (`openssl rand -base64 32`)
- [ ] Run behind TLS (reverse proxy such as nginx or a load balancer)
- [ ] Set `CORS_ALLOWED_ORIGINS` to your frontend domain only
- [ ] Confirm `SPRING_PROFILES_ACTIVE=prod` is set in your deployment

### Dependency Vulnerability Scan

```bash
mvn org.owasp:dependency-check-maven:check
```

### Invoice File Integrity (SHA-256)

The **Settlement Service** stores each invoice's digital file (e.g. a PDF) in two places:

| What | Where |
|---|---|
| File metadata (`fileName`, `contentType`, `sizeInBytes`, `sha256Hash`) | MySQL — `invoices` table |
| Binary content | Local file system — `$INVOICE_FILE_STORAGE_PATH/<invoiceId>/<fileName>` |

A **SHA-256 digest** of the binary content is computed eagerly when an `InvoiceFile` value object is constructed and is persisted to MySQL alongside the other metadata.  When the file is later loaded from disk, the digest is recomputed and compared against the stored value.  A mismatch raises a `FileIntegrityException` immediately, before the bytes are returned to the domain.

**Why SHA-256 instead of MD5 or SHA-1?**  MD5 and SHA-1 are broken for collision resistance and must not be used for integrity checks.  SHA-256 is mandated by NIST SP 800-107 and is available as a standard JVM algorithm with no extra dependencies.

**Benefits:**

- **Data integrity** — silent disk corruption or partial writes are detected on the next read.
- **Tamper detection** — if someone modifies the file directly on the file system, the hash mismatch is caught before the corrupted bytes reach the domain layer (OWASP A08 — Software and Data Integrity).
- **Idempotency signal** — callers can compare `sha256Hash()` values to detect whether two `InvoiceFile` instances carry identical content without reading all bytes.
- **Audit trail** — the stored hash in MySQL provides a permanent, queryable fingerprint of the original file independent of the file system.

**Architecture layering:**

```
domain-commons  FileValueObject      ← computes SHA-256 eagerly at construction
                                        (generic — available to any bounded context)
settlement-domain  InvoiceFile       ← extends FileValueObject; adds settlement-
                                        specific rules (10 MB cap, extension, MIME)
settlement-domain  IInvoiceFileStorage  ← output port; loadContent() accepts
                                           expectedHash — verification is a
                                           first-class contract obligation
settlement-infra  LocalDiskInvoiceFileStorage  ← recomputes hash after reading
                                                  bytes; throws FileIntegrityException
                                                  on mismatch
settlement-infra  InvoiceEntity      ← invoiceFileHash column (VARCHAR 64) in MySQL
```

The domain layer knows nothing about disk or hashing algorithms — it only defines the abstraction (`IInvoiceFileStorage`) and the exception type (`FileIntegrityException`).  All cryptographic I/O lives in the infrastructure layer.

---

## Transactions — begin, commit and rollback

No code in the project calls "begin", "commit" or "rollback" by hand. A use case wraps its work in one call to the
`UnitOfWork` port, and Spring does the rest:

- the transaction **begins** when the work starts;
- it **commits** when the work returns normally;
- it **rolls back** when the work throws any exception, including the domain's checked `DomainException`.

The domain only sees the port; Spring and JPA stay in the infrastructure layer.

### The port and its Spring adapter

[UnitOfWork](domain-commons/src/main/java/com/das/cleanddd/domain/shared/UnitOfWork.java) (shared kernel, `domain-commons`):

```java
public interface UnitOfWork {
    <T> T execute(Work<T> work) throws DomainException;   // returns a value
    default void run(VoidWork work) throws DomainException // no return value
    static UnitOfWork immediate()                          // no transaction: for unit tests
}
```

`SpringUnitOfWork` implements it in each service's infra module, e.g.
[hcp-infra/SpringUnitOfWork](healthcare-prof-service/hcp-infra/src/main/java/com/das/infra/service/healthcareprof/SpringUnitOfWork.java)
(the same class exists in MSR, Product Catalog and Order):

```java
return transactionTemplate.execute(status -> {        // BEGIN
    try {
        return work.run();                             // the use case's code
    } catch (DomainException e) {
        throw new DomainExceptionCarrier(e);           // → ROLLBACK
    }
});                                                    // returned normally → COMMIT
```

Spring rolls back automatically only on unchecked exceptions, and `DomainException` is checked. The adapter wraps it in
an unchecked carrier so the rollback happens, then unwraps it so the caller still receives the original
`DomainException`.

### Using it in a use case

From [ActivateHealthCareProfUseCase](healthcare-prof-service/hcp-domain/src/main/java/com/das/cleanddd/domain/healthcareprof/usecases/services/ActivateHealthCareProfUseCase.java):

```java
public void execute(HealthCareProfIDDto in) throws DomainException {
    unitOfWork.run(() -> doExecute(in));                      // BEGIN … COMMIT / ROLLBACK
}

private void doExecute(HealthCareProfIDDto in) throws DomainException {
    HealthCareProf hcp = repository.findById(id)...;          // read
    HealthCareProf activated = hcp.setActivate();
    repository.save(activated);                               // write 1: the HCP row
    activated.pullDomainEvents().forEach(publisher::publish); // write 2: the outbox row
}
```

[ActivateHealthCareProfUseCaseTest](healthcare-prof-service/hcp-domain/src/test/java/com/das/cleanddd/domain/healthcareprof/usecases/services/ActivateHealthCareProfUseCaseTest.java)
checks that find, save and publish all run inside the unit of work. The other unit tests pass
`UnitOfWork.immediate()` and need no database.

### Why the change and its event share one transaction (transactional outbox)

`publisher.publish(...)` does not send to RabbitMQ. The outbox publisher, e.g.
[OutboxHcpEventPublisher](healthcare-prof-service/hcp-infra/src/main/java/com/das/infra/service/healthcareprof/outbox/OutboxHcpEventPublisher.java),
**writes the event as a row in `outbox_event`**, in the same transaction as the aggregate change:

| Outcome | Aggregate row | Outbox row | Event sent? |
|---|---|---|---|
| Commit | saved | saved | yes, shortly after |
| Rollback (any exception) | not saved | not saved | no |

A change is never saved without its event, and no event goes out for a change that was rolled back.

- `publish` is `@Transactional(propagation = MANDATORY)`: called outside a unit of work, it fails at once instead of
  writing an outbox row on its own.
- The relay, e.g. [HcpOutboxRelay](healthcare-prof-service/hcp-infra/src/main/java/com/das/infra/service/healthcareprof/outbox/HcpOutboxRelay.java),
  runs every second in **its own** transaction. It locks a batch of pending rows (`FOR UPDATE SKIP LOCKED`), sends
  each to RabbitMQ, waits for the broker's confirm and marks the row published. A failed send is recorded and
  retried on the next run. Several replicas of a service never send the same row twice.
- In the `dev` profile a no-op publisher discards events and no relay runs.

### Service by service

| Service | Writes from use cases | Incoming events (consumers) | Extra protection |
|---|---|---|---|
| **HCP** | `UnitOfWork` in Create, Update, Activate, Deactivate, plus the outbox | none | event version numbers taken under a row lock (`AggregateVersion`, `PESSIMISTIC_WRITE`) |
| **MSR** | same as HCP | none | same as HCP |
| **Product Catalog** | `UnitOfWork` in the product use cases, Restock/Reserve/Release and the order-stock steps (reserve, release, fulfil), plus the outbox | [OrderEventHandler](product-catalog-service/catalog-infra/src/main/java/com/das/infra/service/catalog/events/OrderEventHandler.java) `@Transactional` | stock changes are one conditional update per lot, `quantity = quantity - :qty WHERE status = 'AVAILABLE' AND quantity >= :qty` ([ProductJpaRepository](product-catalog-service/catalog-infra/src/main/java/com/das/infra/service/catalog/ProductJpaRepository.java)), so stock cannot go below zero; `@Version` on products and reservations |
| **Order** | `UnitOfWork` in Create, Approve, Reject, ConfirmDelivery, ConfirmStock, RejectForStock, plus the outbox | [CatalogEventHandler](order-service/order-infra/src/main/java/com/das/infra/service/order/events/CatalogEventHandler.java) `@Transactional` | reads are `@Transactional(readOnly = true)` |
| **Visit** | **no `UnitOfWork`** (see below) | [MsrEventHandler](visit-service/visit-infra/src/main/java/com/das/infra/service/visit/events/MsrEventHandler.java) and [HcpEventHandler](visit-service/visit-infra/src/main/java/com/das/infra/service/visit/events/HcpEventHandler.java) `@Transactional` | bulk deactivations are `@Transactional @Modifying` queries |

**Why Visit differs.** visit-service publishes no events, so it has no outbox and no `UnitOfWork`. Each use case writes
**a single aggregate with one `repository.save(...)`**, and Spring Data's `save` already runs in its own transaction.
With one write there is nothing to keep in step. Its multi-row changes live in the consumers: when an MSR or HCP is
deactivated, the handler records the event as processed, updates its local snapshot and deactivates the future visit
plans, all in **one `@Transactional` method**. If a Visit use case ever writes two things (e.g. a visit plus an
event), add a `SpringUnitOfWork` to visit-infra the same way the other services do.

### Consumers: how a rollback ties in with RabbitMQ

Every consumer follows the same pattern, here
[CatalogEventHandler](order-service/order-infra/src/main/java/com/das/infra/service/order/events/CatalogEventHandler.java):

```java
@Transactional                                              // BEGIN
public Outcome handle(StockReservationReply reply) {
    if (processedEvents.existsById(id)) return DUPLICATE;   // seen before → do nothing
    processedEvents.save(new ProcessedEventEntity(id, ...)); // write 1: "I processed this"
    try {
        useCases.getConfirmOrderStockUseCase().execute(...); // write 2: the order + its outbox row
    } catch (DomainException e) {
        throw new IllegalStateException(..., e);             // → ROLLBACK of write 1 and write 2
    }
}                                                           // COMMIT
```

- **Nested transactions join.** The use case inside calls `unitOfWork.run(...)`; `TransactionTemplate` defaults to
  `PROPAGATION_REQUIRED`, so it joins the consumer's transaction instead of opening a second one. The processed-event
  row, the order change and the new outbox row commit together.
- **Rollback means redelivery.** A rollback also undoes the processed-event row, so RabbitMQ redelivers the message
  and it is retried. After the retry limit it goes to the dead-letter queue for a person to inspect.
- **Duplicates are skipped.** An already-processed message does nothing. If two copies arrive at once, the second
  fails on the `processed_event` primary key at commit and is skipped on retry.

This is how the [order stock saga](#the-order-stock-saga) holds together across two databases (Order's outbox →
Catalog's consumer and outbox → Order's consumer). No single transaction spans both: each step is atomic in its own
database, and a compensating event (`Rejected` → release the stock) undoes earlier steps. There is no distributed
two-phase commit.

### Rules for a new use case

1. **Put every write inside one `unitOfWork.run(...)` / `unitOfWork.execute(...)`**, including `publisher.publish(...)`.
   Calling `publish` outside one throws (`MANDATORY`).
2. **Make remote calls before the unit of work, not inside it.**
   [CreateOrderUseCase](order-service/order-domain/src/main/java/com/das/cleanddd/domain/order/usecases/services/CreateOrderUseCase.java)
   validates the MSR over HTTP first and opens the transaction afterwards, so a slow service never holds a database
   transaction open.
3. **To roll back, throw.** A `DomainException` or any runtime exception inside the work undoes everything. Never catch
   an exception there and carry on, or half the work is committed.
4. **No `@Transactional` in the domain.** Domain classes stay free of Spring; use `@Transactional` only in infra
   classes such as repositories and consumers.
5. **In unit tests pass `UnitOfWork.immediate()`.** To check that the work runs inside the boundary, use a recording
   `UnitOfWork` like the one in `ActivateHealthCareProfUseCaseTest`.

---

## Event-Driven Architecture (EDA)

Services that own reference data (HCPs, medical sales reps) **publish integration events** when that data changes. Services that need it **keep a local snapshot** current from those events. This means a request like "create a visit plan" or "create a settlement" doesn't depend on the owning service being up at that moment. The trade-off is **eventual consistency**: a change reaches the consumers within about a second, not instantly.

Events also drive a workflow across two services: **order creation** is a choreographed saga in which product-catalog-service reserves stock from `order.created` and order-service reacts to the answer (see [The order stock saga](#the-order-stock-saga)).

Topology, delivery guarantees and upgrade steps are in [RabbitMQ — Event-Driven Messaging](#rabbitmq--event-driven-messaging). This section explains how EDA is applied in each service and how to add it to another one.

### How EDA maps onto DDD and clean architecture

```
 PRODUCER (e.g. healthcare-prof-service)                     CONSUMER (e.g. visit-service)
 ┌───────────────────────────────────────────┐               ┌──────────────────────────────────────────┐
 │ domain  Aggregate.record(DomainEvent)     │               │ infra   Listener (raw AMQP message)      │
 │         UseCase: UnitOfWork {             │               │           │                              │
 │           repo.save(aggregate)            │               │           ▼                              │
 │           events → IHcpEventPublisher     │               │         Translator (anti-corruption:     │
 │         }                                 │               │           validate envelope → Change)    │
 │ infra   Outbox publisher ─┐ same DB       │   RabbitMQ    │           │                              │
 │         (writes outbox)   │ transaction   │  exchange     │           ▼                              │
 │         Outbox relay ─────┴──────────────▶│──────────────▶│         Handler @Transactional:          │
 │         (publisher confirms)              │  <ctx>.events │           dedup (processed_event)        │
 │ app     EventContext (trace id, actor)    │               │           version check → snapshot       │
 └───────────────────────────────────────────┘               │           side effects via domain svc    │
                                                             └──────────────────────────────────────────┘
```

| Layer | Responsibility | Framework-free? |
|---|---|---|
| **Shared kernel** (`domain-commons`) | `EventEnvelope` (the cross-context contract), `UnitOfWork` (transaction-boundary port), `AggregateRoot` (records domain events) | Yes |
| **Domain** | Aggregates record *domain events* (`HcpDeactivatedEvent`, `MsrCreatedEvent`, …); use cases run "load → change → save → publish" inside a `UnitOfWork`; they only see the publisher **port** (`IHcpEventPublisher`, `IMsrEventPublisher`) | Yes |
| **Application** | Wiring and request context: `RequestEventContext` adds the trace id and the JWT subject (`actor`) to events; `SchedulingConfig` runs the relay | — |
| **Infrastructure** | Adapters: the outbox publisher and relay on the producer side; listener, translator, handler and snapshot tables on the consumer side; `SpringUnitOfWork` implements the port with a Spring transaction | — |

Domain events stay private to their bounded context. Only the **integration event**, a versioned `EventEnvelope`, crosses the broker. The mapping happens in infrastructure (`HcpIntegrationEvents`, `MsrIntegrationEvents`), so the domain model can change without breaking consumers.

### EDA in each service

| Service | Role | Publishes | Consumes | Pattern |
|---|---|---|---|---|
| healthcare-prof-service | Producer | `hcp.events` | — | Transactional outbox |
| medical-sales-rep-service | Producer | `msr.events` | — | Transactional outbox |
| visit-service | Consumer | — | `hcp.events`, `msr.events` | Idempotent, ordered consumer → local HCP and MSR snapshots |
| settlement-service | Consumer | — | `msr.events` | Idempotent, ordered consumer → local MSR status snapshot |
| order-service | Producer + consumer | `order.events` | `catalog.events` | Transactional outbox; stock saga (choreography) |
| product-catalog-service | Producer + consumer | `catalog.events` | `order.events` | Transactional outbox (stock changes and their events commit together); stock saga |
| identity-service, api-gateway | — | — | — | Synchronous by design (authentication, routing) |

#### healthcare-prof-service: producer (`hcp.events`)

- **Events:** `hcp.created`, `hcp.updated`, `hcp.activated`, `hcp.deactivated`. Payload `data`: `name`, `surname`, `active`. The e-mail address stays in this service.
- **Domain** (`hcp-domain`): `HealthCareProf` records the domain events. `Create/Update/Activate/DeactivateHealthCareProfUseCase` wrap their work in `unitOfWork.execute(...)` and publish through `IHcpEventPublisher`.
- **Infrastructure** (`hcp-infra/.../outbox`):
  - `OutboxHcpEventPublisher` is the port adapter. It writes the envelope to `outbox_event` (`@Transactional(MANDATORY)`, so it can't run outside a unit of work).
  - `AggregateVersionEntity` hands out the per-HCP `aggregateVersion`.
  - `HcpOutboxRelay` publishes pending rows with publisher confirms and returns. It stops at the first failure to keep per-aggregate order, and deletes published rows after `hcp.outbox.retention`.
  - `HcpRabbitMqConfig` declares the exchange.
- **Application:** `RequestEventContext` (trace id, actor) and `SchedulingConfig`.
- **Profiles:** in `dev`, `NoOpHcpEventPublisher` discards events and no relay runs. Any other profile uses the outbox.
- **Config:** `hcp.outbox.relay.{enabled,initial-delay-ms,interval-ms,batch-size,confirm-timeout-ms}`, `hcp.outbox.retention`, `spring.rabbitmq.publisher-confirm-type=correlated`, `spring.rabbitmq.publisher-returns=true`.
- **Schema:** `hcp-infra/src/main/resources/db/outbox-postgresql.sql`.

#### medical-sales-rep-service: producer (`msr.events`)

The same design as HCP, class for class: `MedicalSalesRep` records events; the `*MedicalSalesRepUseCase`s run in a `UnitOfWork`; `OutboxMsrEventPublisher`, `MsrOutboxRelay`, `MsrRabbitMqConfig`, `RequestEventContext` and `SchedulingConfig` do the rest.

- **Events:** `msr.created`, `msr.updated`, `msr.activated`, `msr.deactivated`. Payload `data`: `name`, `surname`, `active` (no e-mail).
- **Config:** `msr.outbox.*`.
- **Schema:** `msr-infra/src/main/resources/db/outbox-postgresql.sql`.

#### visit-service: consumer (`hcp.events`, `msr.events`)

- **Why:** creating a visit or visit plan needs "is this HCP / rep active?". Deactivating either must deactivate their future visit plans.
- **Infrastructure** (`visit-infra/.../events`):
  - `HcpEventListener` / `MsrEventListener` receive the **raw** message; no type headers are trusted.
  - `HcpEventTranslator` / `MsrEventTranslator` are the anti-corruption layer. They delegate envelope validation to the shared `EnvelopeParser`: schema version, event type, UUID ids, field sizes, duplicate keys, 16 KB size limit.
  - `HcpEventHandler` / `MsrEventHandler` run in one transaction:
    - deduplicate by `eventId` (`processed_event`);
    - ignore events whose `aggregateVersion` isn't newer than the snapshot's `event_version`;
    - update `hcp_snapshot` / `msr_snapshot`;
    - call the domain's `DeactivateVisitPlanService` on deactivation;
    - evict the `hcpActiveStatus` / `msrActiveStatus` Redis cache entry.
- **Topology** (`VisitRabbitMqConfig`):
  - `visit-service.hcp.v2.queue` and `visit-service.msr.v2.queue` are quorum queues, bounded with `reject-publish`, each dead-lettered to `visit-service.*.dlq`.
  - Transient failures are retried 3 times with backoff; invalid messages are never retried; nothing is requeued forever.
- **Reads:** `HealthCareProfValidatorAdapter` / `MedicalSalesRepValidatorAdapter` call the owning service over HTTP and fall back to the snapshot when it's unavailable. `SnapshotBootstrapService` seeds the snapshots at startup.
- **Config:** `visit.events.retry.max-attempts`, `visit.events.prefetch`.
- **Schema:** `visit-infra/src/main/resources/db/inbox-sqlserver.sql`.

#### settlement-service: consumer (`msr.events`)

- **Why:** a settlement may only be created for an active rep. Before this change, every creation called msr-service over HTTP, so settlement creation failed whenever msr-service was down.
- **Domain:** unchanged. `CreateSettlementUseCase` still asks the port `IMedicalSalesRepPort.existsAndIsActive(...)`. Only the adapter behind the port changed, which is the point of ports and adapters.
- **Infrastructure:**
  - `events/MsrEventListener` → `MsrEventTranslator` → `MsrEventHandler` (same validation, dedup and ordering as visit-service). It keeps `msr_snapshot` with **only** the rep id, active status and version.
  - `MedicalSalesRepStatusAdapter` (`@Primary`, implements the port) answers from the snapshot. For a rep it hasn't seen yet, it asks `MedicalSalesRepHttpAdapter` once and records the answer with no version, so the next event wins. Ids msr-service doesn't know are never stored, and if neither source can answer, the result is `false` (fail closed).
- **Topology** (`SettlementRabbitMqConfig`): `settlement-service.msr.queue` (quorum, bounded) with `settlement-service.msr.dlq`. A refused broker login is **not** fatal: the service starts, keeps reconnecting, and relies on the HTTP fallback meanwhile.
- **Config:** `settlement.events.retry.max-attempts`, `settlement.events.prefetch`.
- **Schema:** `settlement-infra/src/main/resources/db/msr-snapshot-mysql.sql`.

#### order-service: producer (`order.events`) and saga consumer (`catalog.events`)

- **Order creation is asynchronous.** `POST /api/v1/orders/create` checks the rep, stores the order as `AWAITING_STOCK` and answers **202 Accepted** with `Location: /api/v1/orders/{id}`. Clients poll that URL until the status is `PENDING_APPROVAL` (stock reserved, lines priced) or `STOCK_REJECTED` (with `rejectionReason`). See [the stock saga](#the-order-stock-saga).
- **Events:** `order.created`, `order.submitted-for-approval`, `order.stock-rejected`, `order.approved`, `order.rejected`, `order.delivered`. Payload `data` (fields that don't apply are left out):
  - `order.created`: `medicalSalesRepId`, `lineCount`, `lines` (`productId`, `quantity`) — no prices yet;
  - `order.submitted-for-approval`: `totalAmount`;
  - `order.stock-rejected`: `reason`;
  - `order.approved` / `order.rejected`: `decidedBy`, plus `reason` on rejection.
- **Domain:** `Order` is immutable, so each transition returns a new instance and calls `carryOverEventsFrom(previous)` (in `AggregateRoot`).
  - Workflow: `AWAITING_STOCK` → `confirmStock(prices)` → `PENDING_APPROVAL` → `APPROVED`/`REJECTED` → `DELIVERED`, or `AWAITING_STOCK` → `rejectForStock(reason)` → `STOCK_REJECTED`. Lines are unpriced until the catalog answers; an order has at most 20 lines (`Order.MAX_LINES`).
  - Every write use case runs in a `UnitOfWork`, including the saga steps `ConfirmOrderStockUseCase` and `RejectOrderForStockUseCase` (both ignore an order that has already left `AWAITING_STOCK`).
  - Order no longer calls product-catalog over REST: `IProductStockPort` and its adapter are gone.
- **Infrastructure:**
  - `outbox/`: `OutboxOrderEventPublisher`, `OrderOutboxRelay`, `OrderIntegrationEvents`.
  - `events/`: `CatalogEventListener` → `CatalogEventTranslator` (anti-corruption layer; prices must be non-negative with at most 4 decimals, names are bounded) → `CatalogEventHandler` (`@Transactional`, dedup via `processed_event`).
  - `OrderRabbitMqConfig`: the `order.events` exchange, plus `order-service.catalog.queue` bound to `catalog.events` with `catalog.#` and its DLQ `order-service.catalog.dlq`.
  - `SQLOrderRepository` reads in a read-only transaction, because `lines` is lazy and open-in-view is off.
- **Config:** `order.outbox.*`, `order.events.{retry.max-attempts,prefetch,listener.auto-startup}`.
- **Schema:** `order-infra/src/main/resources/db/outbox-postgresql.sql` (outbox and `processed_event`).

#### product-catalog-service: producer (`catalog.events`) and saga consumer (`order.events`)

- **Events:** `catalog.product.created`, `.updated`, `.activated`, `.deactivated`, `.stock-reserved`, `.stock-released`, `.restocked`, `.lot-quarantined`, `.lot-quarantine-lifted`, and the saga's answers `catalog.reservation.confirmed`, `.rejected`, `.released`.
  - Product events carry `name`, `description`, `price`, `unit`, `active`, `gtin` (and `lotTracked` on `.created`); stock events carry `stockDelta` and `remainingStock`; lot events carry `batchNumber` (and `expirationDate` or `reason`).
  - Reservation events have aggregate type `reservation`, and their `aggregateId` is the order id. `confirmed` carries `lines` (`productId`, `quantity`, `productName`, `unitPrice`); `rejected` carries `reason`.
- **Domain:**
  - All product write use cases run in a `UnitOfWork`. Stock lives in `lot/` (`StockLot`, one per product and batch). `StockAllocator` takes units first expiry first out with atomic per-lot SQL (`tryTake`, `give`), and each change records its event in the same transaction.
  - `reservation/`: the `StockReservation` aggregate (one per order: `RESERVED`, `REJECTED`, `RELEASED`, `FULFILLED`) and the saga steps `ReserveStockForOrderUseCase` (all or nothing), `ReleaseStockForOrderUseCase` (compensation) and `FulfilStockReservationUseCase`. All three are idempotent per order.
- **Infrastructure:**
  - `outbox/`: `OutboxProductEventPublisher` and `OutboxStockReservationEventPublisher` write to the same outbox; `ProductOutboxRelay` publishes both.
  - `reservation/`: `stock_reservation`, `stock_reservation_line` and `stock_reservation_allocation` (the lots each line came from) tables.
  - `lot/`: the `stock_lot` table and `SQLStockLotRepository`; every lot change evicts the cached product.
  - `events/`: `OrderEventListener` → `OrderEventTranslator` → `OrderEventHandler` (same validation and dedup as order-service).
  - `ProductRabbitMqConfig`: the `catalog.events` exchange, plus `catalog-service.order.queue` bound to `order.events` with `order.#` and its DLQ `catalog-service.order.dlq`.
  - The stock `@Modifying` queries flush before they clear the persistence context, so rows written earlier in the same transaction (outbox, `processed_event`) are kept.
- **Config:** `catalog.outbox.*`, `catalog.events.{retry.max-attempts,prefetch,listener.auto-startup}`.
- **Schema:** `catalog-infra/src/main/resources/db/outbox-postgresql.sql` (outbox, reservations and `processed_event`).
- The REST endpoints `/{id}/reserve-stock` and `/{id}/release-stock` remain for manual operations; order-service no longer calls them.

### The order stock saga

Order creation is a choreographed saga between order-service and product-catalog-service. Nobody calls anybody: each service reacts to the other's events, and each step commits its state change and its next event together (transactional outbox).

```
client            POST /api/v1/orders/create ──► 202 Accepted, Location: /api/v1/orders/{id}   (AWAITING_STOCK)
order-service     one transaction: INSERT orders ; INSERT outbox_event (order.created + lines)
catalog-service   OrderEventHandler, one transaction:
                    INSERT processed_event
                    every line: atomic conditional UPDATE products SET stock = stock - qty
                      ├─ all reserved → INSERT stock_reservation (RESERVED, name + price snapshot)
                      │                 outbox: catalog.product.stock-reserved ×n, catalog.reservation.confirmed
                      └─ a line short → give back the lines already taken (same transaction)
                                        INSERT stock_reservation (REJECTED) ; outbox: catalog.reservation.rejected
order-service     CatalogEventHandler, one transaction:
                    confirmed → lines priced, PENDING_APPROVAL ; outbox: order.submitted-for-approval
                    rejected  → STOCK_REJECTED (rejectionReason)  ; outbox: order.stock-rejected
client            GET /api/v1/orders/{id} → PENDING_APPROVAL with prices, or STOCK_REJECTED

later             POST /{id}/reject  → order.rejected  → catalog releases the stock (RELEASED, catalog.reservation.released)
                  POST /{id}/confirm-delivery → order.delivered → catalog closes the reservation (FULFILLED)
```

- **All or nothing.** A reservation is never partial. Unknown or inactive products and short stock reject the whole order, and nothing stays held.
- **Prices come from the catalog** at reservation time and are stored as a snapshot on the order lines, so a later price change never reprices an order.
- **Resilient.** If catalog-service is down, orders wait in `AWAITING_STOCK` and `order.created` waits in `catalog-service.order.queue`. Once the catalog is back, the saga finishes. If the broker is down, events wait in the outboxes.
- **Idempotent at every step.** Each consumer deduplicates by `eventId`; a second `order.created` for an order returns the stored reservation; releases and fulfilments happen once; a late answer for an order that has moved on changes nothing.
- **Why bind the whole namespace.** Both relays publish with `mandatory` and stop at an unroutable event, to keep per-aggregate order. If an event type nobody consumes yet (say `order.approved`) were unroutable, it would hold back every event queued behind it, saga answers included. So each saga queue binds `order.#` / `catalog.#`, and the translators acknowledge and skip valid events they don't act on. Malformed messages are still dead-lettered.
- **dev profile.** The saga needs the broker, so it doesn't run in `dev` (listeners, outbox publishers and relays are `@Profile("!dev")`). There, orders stay `AWAITING_STOCK`.

#### identity-service and api-gateway

No events. Logging in and routing need an immediate answer, so they stay synchronous.

### Example: deactivating a medical sales rep

```
1. POST /api/v1/medicalsalesrep/{id}/deactivate
2. msr-service    DeactivateMedicalSalesRepUseCase, in one transaction:
                    UPDATE medical_sales_reps ... ; INSERT outbox_event (msr.deactivated, v3)
3. msr-service    MsrOutboxRelay (≤1 s later) → msr.events, broker confirms → published_at set
4. visit-service  MsrEventListener → translator → MsrEventHandler, in one transaction:
                    INSERT processed_event ; UPDATE msr_snapshot (active=false, v3)
                    DeactivateVisitPlanService → future visit plans inactive ; evict msrActiveStatus
5. settlement     MsrEventListener → translator → MsrEventHandler:
                    INSERT processed_event ; UPDATE msr_snapshot (active=false, v3)
6. POST /api/v1/settlement/create for that rep → 400 "not found or is not active" (answered locally)
```

If the broker is down at step 3, the event waits in `outbox_event` and is published once the broker is back. If a message reaches a consumer twice, the second copy is skipped. If an older event arrives after a newer one, it's ignored.

### Adding EDA to another service

**Producer** (as done for HCP, MSR, Order and Product Catalog):

1. **Domain:** have the aggregate `record(...)` a domain event for each state change and publish through a port (`I<Context>EventPublisher`). If transitions return new instances, call `carryOverEventsFrom(previous)`. Wrap each write use case's persistence in `unitOfWork.execute(...)`, keeping remote calls outside it, and pass `UnitOfWork` in through the use-case factory.
2. **Contract:** define the integration events (past tense, `<context>.<fact>`), schema version 1, and a `data` payload that carries only what consumers need. Map domain → integration in infrastructure (e.g. `OrderIntegrationEvents`).
3. **Infrastructure:** copy the `outbox` package from `hcp-infra` or `msr-infra` and rename the types. Add `SpringUnitOfWork` and the RabbitMQ config with `template.setMandatory(true)`.
4. **Application:**
   - add `RequestEventContext` and `SchedulingConfig`;
   - set `spring.rabbitmq.publisher-confirm-type=correlated` and `publisher-returns=true`;
   - add the `<context>.outbox.*` properties.
5. **Schema:** ship an idempotent DDL script for the prod profile (`ddl-auto=validate`).

**Consumer:**

1. Declare a quorum queue bound to the exchange, with a dead-letter exchange and queue, `x-max-length` and `reject-publish`. If you are the only consumer of a producer that publishes with `mandatory`, bind its whole namespace (`<context>.#`) and skip the types you don't need, or an event nobody routes will stall its outbox. Set up a listener container factory with `setDefaultRequeueRejected(false)` and a retry policy that never retries `InvalidIntegrationEventException`.
2. Write the **listener** (raw `Message`), the **translator** (reuse `EnvelopeParser`; read only the fields you need) and the **handler** (`@Transactional`: dedup via `processed_event`, version check, update the snapshot, call domain services for side effects).
3. Keep the snapshot minimal (data minimization), and decide what to do for ids the snapshot hasn't seen: bootstrap, an HTTP fallback, or reject.
4. Ship the DDL script and deploy the consumer **before** the producer, so the outbox has a queue to route to.

### Testing EDA

| Level | What | Where |
|---|---|---|
| Domain | Aggregates record the right events; use cases save and publish inside the `UnitOfWork` | `*-domain` tests |
| Producer infra (H2) | Envelope contract, per-aggregate versions, atomic rollback, relay on ack/nack/unroutable/timeout, DDL script matches the entities | `*-infra/.../outbox/*Test` |
| Consumer infra (H2) | Translator rules, dedup, stale versions, out-of-order arrival, fallback behaviour | `visit-infra/.../events`, `settlement-infra` |
| Stock saga | Order workflow and pricing, all-or-nothing reservation, compensation, idempotency, handlers on a real schema, DDL scripts | `order-domain`, `catalog-domain/.../reservation`, `order-infra/.../events`, `catalog-infra/.../events` |
| Real broker | Confirms, returns, quorum/DLQ topology, retry then dead-letter | `*BrokerTest` (Testcontainers, CI) and `*ExternalBrokerTest` |

The `*ExternalBrokerTest` variants run against an existing RabbitMQ, for example when developing in a container without Docker. Use a dedicated vhost:

```bash
EDA_TEST_RABBITMQ_HOST=172.17.0.1 EDA_TEST_RABBITMQ_VHOST=eda-test \
EDA_TEST_RABBITMQ_USERNAME=<user> EDA_TEST_RABBITMQ_PASSWORD=<password> \
./mvnw test -Dtest='*ExternalBrokerTest' -Dsurefire.failIfNoSpecifiedTests=false
```

### Security of the messaging layer (OWASP)

- **Untrusted input (A03/A08):** consumers parse raw JSON with strict validation and never let message headers choose a Java class.
- **Data minimization (A02):** no e-mail addresses or secrets in events, and snapshots keep only what's needed. `actor` is a principal name, never a credential.
- **No poison loops (A04):** dead-letter queues, bounded queues and no infinite requeueing. The outbox gives back-pressure instead of losing data.
- **Least privilege (A01/A05):** use one RabbitMQ user per service with only the permissions it needs, never `guest`. Keep the management UI internal.
- **Audit (A09):** logs carry `eventId`, type and aggregate id, never payloads. The OpenTelemetry agent propagates traces across the broker.

---

## RabbitMQ — Event-Driven Messaging

RabbitMQ provides an optional **asynchronous messaging layer** between microservices. It decouples the Medical Sales Rep and Healthcare Prof services from the Visit Service, allowing the Visit Service to maintain local read-model snapshots of MSR and HCP data without making synchronous HTTP calls at query time.

> **Note:** Publishing is disabled in the `dev` Spring profile for the producer services (HCP, MSR, Order, Product Catalog) (their outbox publishers and relays are `@Profile("!dev")`), and so is the order stock saga: in `dev`, new orders stay `AWAITING_STOCK`. To publish events, run with a profile other than `dev` (e.g. `prod`) and a reachable RabbitMQ with non-guest credentials.

### Message Topology

**Publishers**

| Exchange | Type | Published by | Routing keys |
|---|---|---|---|
| `msr.events` | Topic | MSR Service via its **transactional outbox** (`msr-infra/outbox/MsrOutboxRelay`) | `msr.created`, `msr.updated`, `msr.activated`, `msr.deactivated` |
| `hcp.events` | Topic | HCP Service via its **transactional outbox** (`hcp-infra/outbox/HcpOutboxRelay`) | `hcp.created`, `hcp.updated`, `hcp.activated`, `hcp.deactivated` |
| `order.events` | Topic | Order Service via its **transactional outbox** (`order-infra/outbox/OrderOutboxRelay`) | `order.created`, `order.submitted-for-approval`, `order.stock-rejected`, `order.approved`, `order.rejected`, `order.delivered` |
| `catalog.events` | Topic | Product Catalog Service via its **transactional outbox** (`catalog-infra/outbox/ProductOutboxRelay`) | `catalog.product.created`, `.updated`, `.activated`, `.deactivated`, `.stock-reserved`, `.stock-released`, `.restocked`; `catalog.reservation.confirmed`, `.rejected`, `.released` |

**Consumers**

| Queue | Bound exchange | Routing pattern | Consumed by | Dead-letter queue |
|---|---|---|---|---|
| `visit-service.msr.v2.queue` | `msr.events` | `msr.#` | Visit — `events/MsrEventListener` → `MsrEventHandler` | `visit-service.msr.dlq` |
| `visit-service.hcp.v2.queue` | `hcp.events` | `hcp.#` | Visit — `events/HcpEventListener` → `HcpEventHandler` | `visit-service.hcp.dlq` |
| `settlement-service.msr.queue` | `msr.events` | `msr.#` | Settlement — `events/MsrEventListener` → `MsrEventHandler` | `settlement-service.msr.dlq` |
| `catalog-service.order.queue` | `order.events` | `order.#` | Product Catalog — `events/OrderEventListener` → `OrderEventHandler` (acts on `order.created`, `.rejected`, `.delivered`; skips the rest) | `catalog-service.order.dlq` |
| `order-service.catalog.queue` | `catalog.events` | `catalog.#` | Order — `events/CatalogEventListener` → `CatalogEventHandler` (acts on `catalog.reservation.confirmed`, `.rejected`; skips the rest) | `order-service.catalog.dlq` |

Consumer queues are **quorum** queues, bounded (`x-max-length` 100 000, `reject-publish`) and dead-lettered through each service's `<service>.dlx` direct exchange.

### HCP and MSR events: contract and delivery guarantees

`hcp.*` and `msr.*` messages are **integration events** wrapped in a versioned envelope (`domain-commons/.../bus/event/EventEnvelope`):

```json
{
  "eventId": "3f1c2b9e-…",            "eventType": "hcp.deactivated",  "schemaVersion": 1,
  "aggregateId": "8a6e0804-…",        "aggregateVersion": 4,
  "occurredAt": "2026-10-08T10:00:00Z", "producer": "healthcare-prof-service",
  "correlationId": "<trace id>",      "actor": "<JWT subject>",
  "data": { "name": "Ana", "surname": "Gómez", "active": false }
}
```

- **No lost events (transactional outbox).** The write use cases of every producer (HCP, MSR, Order, Product Catalog) run inside a `UnitOfWork`. The aggregate row and an `outbox_event` row commit in the same database transaction. Each service's relay (`HcpOutboxRelay`, `MsrOutboxRelay`, `OrderOutboxRelay`, `ProductOutboxRelay`) publishes pending rows every second with **publisher confirms**, and marks a row published only when the broker acked it and routed it to a queue. If the broker is down or nothing is bound to the exchange yet, events wait in the outbox. Published rows are deleted after 7 days.
- **At-least-once, applied once.** Consumers record every `eventId` in their own `processed_event` table, in the same transaction as the snapshot update, so redeliveries are skipped.
- **Ordered per aggregate.** `aggregateVersion` increases by one per change. Events not newer than the snapshot's `event_version` are ignored; a late `created` event can still fill in a missing name.
- **Poison messages don't loop.** Invalid messages (wrong schema version, unknown type, non-UUID ids, oversized fields, malformed JSON) go straight to the consumer's dead-letter queue. The saga consumers acknowledge and skip valid events of their bound namespace they don't act on (see [why](#the-order-stock-saga)). Processing failures are retried 3 times with backoff and then dead-lettered.
- **Data minimization.** E-mail addresses are not part of either contract; they stay inside the owning service. Settlement stores only each rep's active status.

Configuration: `hcp.outbox.*` / `msr.outbox.*` / `order.outbox.*` / `catalog.outbox.*` (producers), `visit.events.*`, `settlement.events.*`, `order.events.*` and `catalog.events.*` (consumers).

### What the consumers do

- **Visit Service — `HcpEventHandler` / `MsrEventHandler`** apply events to the local `hcp_snapshot` / `msr_snapshot` tables (idempotent and ordered, as above). Deactivating an HCP or a rep deactivates their future visit plans, and the cached active status is evicted.
- **Settlement Service — `MsrEventHandler`** keeps `msr_snapshot` (rep id + active status only). `MedicalSalesRepStatusAdapter` answers the "is this rep active?" rule from it. For a rep the snapshot has never seen, it asks msr-service over HTTP once and records the answer. If neither can answer, the rule fails closed. Broker problems, including refused credentials, never stop settlement from starting.

- **Product Catalog — `OrderEventHandler`** and **Order — `CatalogEventHandler`** run the [order stock saga](#the-order-stock-saga): reserve or reject, price the order, release on rejection, fulfil on delivery.

These local snapshots remove the synchronous HTTP dependency on MSR/HCP services when the Visit Service creates or queries visits.

### Upgrading an existing environment

1. **Database (prod profile uses `ddl-auto=validate`).** Run the idempotent scripts before deploying:
   - HCP (PostgreSQL): `healthcare-prof-service/hcp-infra/src/main/resources/db/outbox-postgresql.sql`
   - MSR (PostgreSQL): `medical-sales-rep-service/msr-infra/src/main/resources/db/outbox-postgresql.sql`
   - Order (PostgreSQL): `order-service/order-infra/src/main/resources/db/outbox-postgresql.sql` (adds `processed_event` for the saga)
   - Product Catalog (PostgreSQL): `product-catalog-service/catalog-infra/src/main/resources/db/outbox-postgresql.sql` (adds `stock_reservation`, `stock_reservation_line`, `processed_event`)
     and then `stock-lots-postgresql.sql` next to it. It adds `products.gtin`, `products.lot_tracked` (existing products are lot-tracked), the `stock_lot` and `stock_reservation_allocation` tables, and moves each product's existing stock into one lot. That lot takes the product's batch and expiry if the previous release recorded them; otherwise its batch is `LEGACY` and its expiry unknown. Review those lots and quarantine any that can't be identified. Run it before receiving stock with this version; it is idempotent, so if you ran it before `lot_tracked` existed, run it again. It also replaces the previous release's `product-traceability-postgresql.sql`.
   - **Storage and transport conditions** (Product Catalog, Order): `storage-conditions-postgresql.sql` after `stock-lots-postgresql.sql`, and `order-service/order-infra/src/main/resources/db/transport-conditions-postgresql.sql`. Then add the storage conditions of every existing medicine with `PUT /api/v1/products/update`. See [Storage and transport conditions](#storage-and-transport-conditions).
   - **Audit trail** (HCP, MSR, Order, Product Catalog): the `outbox-postgresql.sql` scripts above now also create `audit_event` and its `changes` and `reason` columns, so run them again. Then run `audit-postgresql.sql` next to each one. It copies the events still in the outbox into the trail and makes the table append-only. Finally, create each service's own database user with `app-user-postgresql.sql` and switch the service to it. See [Audit trail (ALCOA+)](#audit-trail-alcoa) and [Least-privilege database users](#least-privilege-database-users).
   - Visit (SQL Server): `visit-service/visit-infra/src/main/resources/db/inbox-sqlserver.sql`, and `visit-items-sqlserver.sql` next to it (`visit_item`, `visit_plan_item`), then `audit-sqlserver.sql` (audit trail and its guard; run it again after upgrading, it adds the `reason` column; run it on dev databases too, since `ddl-auto=update` doesn't create the guard) and `app-user-sqlserver.sql` (see [Least-privilege database users](#least-privilege-database-users))
   - Settlement (MySQL): `settlement-service/settlement-infra/src/main/resources/db/msr-snapshot-mysql.sql`
2. **Deploy the consumers first (Visit, Settlement), then the producers (HCP, MSR).**
   - The consumers declare their queues; the outboxes then have somewhere to route to.
   - Messages in the old flat format that reach the new queues are dead-lettered. Old HCP events were unusable anyway: they carried `HealthCareProfId@…` instead of the UUID.
3. **Delete the old queues once drained.** RabbitMQ can't change a queue's arguments in place, hence the `v2` names:
   ```bash
   rabbitmqctl delete_queue visit-service.hcp.queue
   rabbitmqctl delete_queue visit-service.msr.queue
   ```
4. **Stock saga (order + catalog).**
   - Deploy product-catalog-service before order-service, so `order.created` has a queue to route to. Either order works, though: unroutable events wait in the outbox.
   - Clients of `POST /api/v1/orders/create` must accept **202** and poll `Location` (it used to answer 201 with a priced order). No UI or script in this repository calls it.
   - Orders created before the upgrade reserved their stock over REST and have no `stock_reservation` row, so rejecting one later won't give its stock back. Release it manually with `POST /api/v1/products/{id}/release-stock` for each line, naming the batch to return the units to (`batchNumber`, e.g. `LEGACY`). The same applies to orders reserved before stock lots existed.
5. **Watch:**
   - The `visit-service.*.dlq`, `catalog-service.order.dlq` and `order-service.catalog.dlq` depth; anything there needs attention.
   - Orders stuck in `AWAITING_STOCK`: `SELECT count(*), min(created_at) FROM orders WHERE status = 'AWAITING_STOCK'`.
   - Outbox lag: `SELECT count(*), min(occurred_at) FROM outbox_event WHERE published_at IS NULL`.

### Running RabbitMQ locally (Option A)

The `docker run` command is shown in the [Option A — Run Locally](#option-a--run-locally-development) section. The management console is available at:

```
http://localhost:15672   (default credentials: guest / guest)
```

### RabbitMQ in Docker Compose (Option C)

RabbitMQ is **not** bundled in `docker-compose.yml` — it is expected to be an externally managed service (e.g. a managed CloudAMQP instance or a dedicated Docker container on the same network). Set the three required env vars in `.env`:

```
RABBITMQ_HOST=<hostname>
RABBITMQ_USERNAME=<username>
RABBITMQ_PASSWORD=<password>
```

The MSR, HCP, and Visit services read these variables. The Settlement Service does not use RabbitMQ.

---

## Redis — Caching Layer

Redis backs a small set of read-heavy, cross-service lookups to cut down on repeated HTTP round trips and DB reads. It is purely a performance optimization — every cached path already has an uncached fallback, so a missing or unreachable Redis degrades performance, never correctness or availability (see [Fail-open behavior](#fail-open-behavior) below).

### What's cached

| Cache name | Service | Backs | TTL | Eviction |
|---|---|---|---|---|
| `hcpActiveStatus` | Visit Service | `HealthCareProfValidatorAdapter.existsAndActive` — the HTTP call to HCP's `GET /{id}/active-status`, made on every visit/visit-plan creation | 60s | `HcpEventHandler` evicts on every applied HCP event (create/update/activate/deactivate) |
| `msrActiveStatus` | Visit Service | `MedicalSalesRepValidatorAdapter.existsAndActive` — same pattern for MSR | 60s | `MsrEventHandler` evicts on every applied MSR event |
| `msrActiveStatus` | Order Service | `MedicalSalesRepValidatorAdapter.existsAndActive` — same HTTP call, made on every order creation | 30s (shorter — this service has no snapshot table or event listener, so TTL is the only staleness bound) | TTL only |
| `productById` | Product Catalog Service | `SQLProductRepository.findById`, through `ProductSnapshotLookup`. The cache stores a `ProductSnapshot` (an infra-layer copy of the row, not the domain aggregate) as **typed JSON**: no Java serialization and no class names, so reading it back can't instantiate arbitrary types (OWASP A08) | 5 min | Evicted on every write path: the product's `save`, and every lot change (`SQLStockLotRepository.save`, `tryTake`, `give`), since those change its stock |

**Deliberately not cached:**
- `GET /{id}/availability` (Product Catalog) — reflects live stock quantity; caching it risks overselling.
- `POST /list` / name-search endpoints — filter/page-shaped results are hard to evict precisely, and combined with write-triggered eviction the hit rate isn't worth the added cache traffic.
- `GET /specialties` (Healthcare Prof) — already an in-memory static list with zero I/O.

### Only confirmed results are cached

Every `@Cacheable` active-status lookup uses `unless = "#result == false"`. A `false` here can mean a genuine "inactive" HCP/MSR, a stale local-snapshot fallback (visit-service, after an HTTP failure), or a fail-closed default (order-service, on any error) — none of those should be memoized as if they were a confirmed check, since that would let a transient network blip get amplified into "confirmed inactive" for the whole TTL window. Only an HTTP-verified `true` is ever cached.

### Fail-open behavior

Each service that uses caching (`visit-application`, `order-application`, `catalog-application`) registers a custom `CacheErrorHandler` (in its `CacheConfig`) that logs and swallows Redis connectivity failures instead of the Spring default, which rethrows. Without this, a Redis outage would break visit/order creation and RabbitMQ message processing — paths that were already designed to tolerate the *origin service* being unavailable (visit-service's HTTP → local-snapshot fallback), but not designed to tolerate the *cache* being unavailable. With it, losing Redis just means every annotated method runs as if caching were never added.

The flip side: the handler also swallows *non-connectivity* failures, such as a value that can't be serialized, so a broken cache looks exactly like a working one with a 0% hit rate. That's how `productById` once never stored anything. `SQLProductRepositoryCachingTest` therefore stores values through the production serializer, and a warning-free log with `KEYS productById::*` populated is the quick check against a real Redis.

### Running locally

See the **Redis** block under [Option A — Run Locally](#option-a--run-locally-development). Not required for these services to start.

### In Docker Compose (Option C)

Unlike RabbitMQ, Redis **is** bundled in `docker-compose.yml` as an internal-only `redis` service — no published host port, `--requirepass` sourced from `REDIS_PASSWORD` in `.env`, and `--maxmemory 256mb --maxmemory-policy allkeys-lru` so an unexpectedly large key space self-evicts (LRU) instead of growing unbounded. `visit-service`, `order-service`, and `product-catalog-service` depend on it (`service_healthy`) and are wired with `REDIS_HOST=redis`, `REDIS_PORT=6379`, `REDIS_PASSWORD=${REDIS_PASSWORD}`.

```bash
# Inspect cached keys after generating some traffic
docker compose exec redis redis-cli -a $REDIS_PASSWORD keys '*'

# Verify the fail-open behavior
docker compose stop redis
# retry a visit/order-creating request — should still succeed; check service
# logs for "Cache GET/PUT failed, falling through to source"
docker compose start redis
```

---

## CI with Jenkins

To run Jenkins itself in Docker, see [jenkins/README.md](jenkins/README.md) (it serves on http://localhost:9696).

Each microservice has a `Jenkinsfile` at its service root. The DDD services (domain/infra/application split) define a **10-stage declarative pipeline** aligned with DDD Clean Architecture layers and OWASP Top 10 security controls; the single-module infrastructure services (API Gateway, Eureka Server) use a shorter 8-stage variant without the per-layer test split. The back-office web app has its own Node.js pipeline, which runs entirely in Docker (see [below](#back-office-pipeline)).

| Service | Jenkinsfile path |
|---|---|
| Medical Sales Rep | `medical-sales-rep-service/Jenkinsfile` |
| Healthcare Prof | `healthcare-prof-service/Jenkinsfile` |
| Visit | `visit-service/Jenkinsfile` |
| Product Catalog | `product-catalog-service/Jenkinsfile` |
| Order | `order-service/Jenkinsfile` |
| Settlement | `settlement-service/Jenkinsfile` |
| Identity | `identity-service/Jenkinsfile` |
| API Gateway | `api-gateway/Jenkinsfile` |
| Eureka Server | `eureka-server/Jenkinsfile` |
| Back office (Next.js) | `backoffice-ui/Jenkinsfile` |

### 1. Install required plugins

In Jenkins: **Manage Jenkins → Plugins → Available plugins**

| Plugin | Purpose |
|---|---|
| **Pipeline** | Declarative pipeline support (usually pre-installed) |
| **Git** | SCM checkout |
| **JUnit** | Publish per-layer test results |
| **Warnings Next Generation** | `recordIssues` — publishes SpotBugs SAST reports |
| **OWASP Dependency-Check** | `dependencyCheckPublisher` — publishes CVE scan reports |
| **Docker Pipeline** | Docker build/push steps |
| **GitHub** | `githubPush()` trigger declared in every Jenkinsfile (the pipeline fails to start without it) |

### 2. Configure tools

In Jenkins: **Manage Jenkins → Tools**

Add entries with these exact names (they match the `tools {}` block in each Jenkinsfile):

| Tool type | Name | Version |
|---|---|---|
| JDK | `JDK-25` | Java 25 — with the `jenkins/` image, untick *Install automatically* and set JAVA_HOME to `/opt/java/openjdk` |
| Maven | `Maven-3.9` | 3.9.x — tick *Install automatically* (from Apache) |

> If Java 25 and Maven 3.9 are already on the agent's `PATH`, you can remove the `tools {}` block from a Jenkinsfile and they will be used automatically.

### 3. Create a Pipeline job for each service

Repeat these steps for each service:

1. **New Item** → enter the service name → select **Pipeline** → **OK**
2. Under the **Pipeline** section:
   - Definition: **Pipeline script from SCM**
   - SCM: **Git**
   - Repository URL: `https://github.com/diegoarielsanchez/vscode-remote-java-ddd-clean-architecture`
   - Branch: `*/main` (or your target branch)
   - Script Path: see table above
3. **Save** → **Build Now**

Jenkins builds what is on GitHub, so push first. The `githubPush()` trigger needs a Jenkins URL GitHub can reach; on `localhost` use **Build Now**, or set **Build Triggers → Poll SCM** to `H/5 * * * *`.

Without an `nvd-api-key` credential (Secret text, free key at https://nvd.nist.gov/developers/request-an-api-key) the OWASP Dependency-Check stage is rate-limited, and the first build can spend 30 minutes or more downloading the CVE database.

### 4. Pipeline stages

```
Checkout → Domain Tests → Infra Tests → Application Tests
         → SAST (SpotBugs) → OWASP Dependency-Check → Package
         → Build Docker Image → [Docker Image Scan*] → [Push*]
```

> The OWASP Dependency-Check stage applies the false-positive suppressions in `owasp-suppressions.xml` at the repo
> root. See [SQA.md, Quality gates](SQA.md#quality-gates) for what each stage blocks.

Each stage maps to a specific DDD layer and OWASP control:

| Stage | DDD layer | OWASP Top 10 control |
|---|---|---|
| **Domain Tests** | `*-domain` | A04 — entity invariants, use-case business rules, SHA-256 integrity (Settlement) |
| **Infra Tests** | `*-infra` | — JPA adapters + file storage adapters tested in isolation with H2 |
| **Application Tests** | `*-application` | A01 Broken Access Control, A07 Auth Failures — security filters, JWT, Bean Validation |
| **SAST — SpotBugs** | all layers | A03 Injection, path traversal, insecure deserialization (Find Security Bugs plugin) |
| **OWASP Dependency-Check** | all layers | A06 Vulnerable & Outdated Components — fails build on CVSS ≥ 7 |
| **Build Docker Image** | — | Multi-stage build, minimal JRE runtime image |
| **Docker Image Scan (Trivy)** | — | A06 — OS-level CVEs in the final image *(commented out, optional)* |

**Stage details:**

- **Domain Tests** — pure JUnit 5 + Mockito, zero Spring context. Business rule regressions are caught before any infrastructure or HTTP test runs.
- **Infra Tests** — validates JPA mappings and repository queries against H2 in-memory; no live database required in CI.
- **Application Tests** — Spring Boot test slice (`@WebMvcTest` / `@SpringBootTest`): verifies security filter chain, JWT token validation, rate limiting, and input validation.
- **SAST — SpotBugs + Find Security Bugs** (`findsecbugs-plugin:1.13.0`) — static analysis at compile time. Detects SQL injection, command injection, XSS, path traversal, and insecure cryptography patterns. Build fails on any finding (`-Dspotbugs.failOnError=true`).
- **OWASP Dependency-Check** — queries the NVD CVE database against every declared Maven dependency. Build fails if any dependency has a CVSS score ≥ 7 (`-DfailBuildOnCVSS=7`). HTML + XML reports are archived and published via the Jenkins plugin.
- **Package** — assembles the final JAR (`-DskipTests`) only after all security gates pass.
- **Build Docker Image** — uses `context: .` (repo root) so the multi-stage Dockerfile can resolve cross-module dependencies.

### Back-office pipeline

`backoffice-ui/Jenkinsfile` needs only the Docker CLI on the controller ([jenkins/README.md](jenkins/README.md)): no Node.js, browser, `tools {}` entry or extra plugin. Each gate is a `docker build` target in `backoffice-ui/Dockerfile` that exports its log, JUnit XML and exit code, so a failing gate still publishes its results.

```
Checkout → Prepare → Install & Check → Type Check → Unit Tests → Dependency Audit
         → Smoke → Build Docker Image → [Docker Image Scan*] → [Push*]
```

| Stage | What fails it |
|---|---|
| **Type Check** | Any TypeScript error |
| **Unit Tests** | Session cookie crypto, cache allow-list, CSP, redirect and rate-limit rules, SSE back-off |
| **Dependency Audit** | `npm audit` advisory of HIGH or CRITICAL in shipped dependencies (A06) |
| **Smoke** | The production build in headless Chromium against a mock gateway: access control, cookie flags, CSP nonces, ISR isolation, CSRF (A01, A05, A07) |

The Smoke stage pulls `mcr.microsoft.com/playwright`, whose version must match `playwright` in `backoffice-ui/package-lock.json` (`PLAYWRIGHT_IMAGE` in the Dockerfile).

### 5. OWASP controls summary

| OWASP Top 10 | Pipeline enforcement |
|---|---|
| A01 Broken Access Control | Spring Security integration tests in Application Tests stage |
| A03 Injection | SpotBugs + Find Security Bugs SAST (fails build) |
| A04 Insecure Design | Domain Tests validate business invariants and SHA-256 integrity |
| A05 Security Misconfiguration | Prod profile disables Swagger, enforces `server.address=0.0.0.0` only in Docker |
| A06 Vulnerable Components | OWASP Dependency-Check (fails on CVSS ≥ 7) + optional Trivy image scan |
| A07 Identification & Auth Failures | JWT filter + BCrypt wiring covered by Application Tests |
| A09 Security Logging Failures | Log configuration assertions in application integration tests |

### 6. Push to a container registry (optional)

Each Jenkinsfile contains a commented-out `Push Docker Image` stage. To activate it:

1. Add a Jenkins credential (**Manage Jenkins → Credentials**) of type **Username with password**, ID: `docker-registry-credentials`.
2. Uncomment the `Push Docker Image` stage in the Jenkinsfile.
3. Replace `<your-registry>` with your registry URL (e.g. `docker.io/myorg`, `123456789.dkr.ecr.us-east-1.amazonaws.com`, `ghcr.io/myorg`).

### 7. Docker image scan with Trivy (optional)

Each Jenkinsfile also contains a commented-out `Docker Image Scan — Trivy` stage. To activate it:

1. Install Trivy on the Jenkins agent:
   ```bash
   curl -sfL https://raw.githubusercontent.com/aquasecurity/trivy/main/contrib/install.sh | sh -s -- -b /usr/local/bin
   ```
2. Uncomment the `Docker Image Scan — Trivy` stage in the Jenkinsfile.
3. The stage fails the build on any `HIGH` or `CRITICAL` OS/library CVE in the final image.

---

## Running Tests

```bash
# All modules
mvn test

# Single module
mvn -pl medical-sales-rep-service/msr-domain test
mvn -pl healthcare-prof-service/hcp-domain test
mvn -pl visit-service/visit-domain test
mvn -pl settlement-service/settlement-domain test
```

Test reports are written to `<module>/target/surefire-reports/`.

---

## Troubleshooting

### Dev Container: "Connection refused" to database containers

When running inside a **VS Code Dev Container**, the Spring Boot services run inside a container themselves. Docker assigns dynamic IPs to sibling containers (SQL Server, MySQL, PostgreSQL) which change on every restart, so hardcoded IPs like `172.17.0.x` stop working.

#### Permanent fix — user-defined Docker network

Create a shared network once and connect all relevant containers to it. Docker then resolves container names as hostnames, no IPs needed.

**Step 1 — Create the network**

```bash
docker network create ddd-clean-net
```

**Step 2 — Connect the database containers**

```bash
docker network connect ddd-clean-net sqlserver_ddd_clean
docker network connect ddd-clean-net mysql-ddd-clean
docker network connect ddd-clean-net postgres-ddd-clean   # if running
docker network connect ddd-clean-net minio-ddd-clean      # if using MinIO profile
```

**Step 3 — Find and connect the dev container**

```bash
# Find your dev container name
docker ps --format '{{.Names}}' | grep -i vscode

# Connect it to the shared network
docker network connect ddd-clean-net <your-devcontainer-name>
```

**Step 4 — Use container names in `application.properties`**

Update each service's `spring.datasource.url` default to use the container name instead of an IP:

| Service | Updated URL |
|---|---|
| Visit Service | `jdbc:sqlserver://sqlserver_ddd_clean:1433;databaseName=visitdb;encrypt=false;trustServerCertificate=true` |
| Settlement Service | `jdbc:mysql://mysql-ddd-clean:3306/settlementdb?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&createDatabaseIfNotExist=true` |
| MSR / HCP Services | `jdbc:postgresql://postgres-ddd-clean:5432/medicalsalesrep_db` / `healthcare_db` |

> The `docker network connect` commands survive container restarts — you only need to run them once per network. If you recreate a container (not just restart it), re-run the `connect` command for that container.

#### Quick workaround — pass `DB_URL` explicitly at startup

If you don't want to change `application.properties`, override the URL at runtime:

```bash
# Visit Service — find the current SQL Server IP first
docker inspect sqlserver_ddd_clean --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}'

DB_URL='jdbc:sqlserver://<ip>:1433;databaseName=visitdb;encrypt=false;trustServerCertificate=true' \
DB_PASSWORD='Riverplate1!' \
mvn -pl visit-service/visit-application -am spring-boot:run --no-transfer-progress

# 1. Create shared network (once)
docker network create ddd-clean-net

# 2. Connect SQL Server (and other DB containers) to it
docker network connect ddd-clean-net sqlserver_ddd_clean

# 3. Find your dev container name and connect it
docker ps --format '{{.Names}}' | grep -i vscode
docker network connect ddd-clean-net <your-devcontainer-name>


# Settlement Service — find the current MySQL IP first
docker inspect mysql-ddd-clean --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}'

DB_URL='jdbc:mysql://<ip>:3306/settlementdb?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&createDatabaseIfNotExist=true' \
mvn -pl settlement-service/settlement-application -am spring-boot:run --no-transfer-progress
```

---

## License

Licensed under the MIT License. See [LICENSE](LICENSE) for details.
