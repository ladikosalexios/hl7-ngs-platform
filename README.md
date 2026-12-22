# HL7 v2 / NGS Genetic Test Order Platform

Two-service Java 21 / Spring Boot 3 system for ingesting HL7 v2 patient and NGS genetic test order messages over MLLP into PostgreSQL behind a GraphQL API.

## Services

- **`core-service/`** *(Slice 1)*: Spring Boot 3.4, Java 21, Spring for GraphQL (`/graphql`), Spring Data JPA (`open-in-view=false` + `@BatchMapping`), Flyway (`V1__init.sql`), and PostgreSQL 16.
- **`hl7-gateway/`** *(Slice 2)*: Spring Boot 3.4, Java 21, HAPI HL7v2 MLLP TCP listener (default port `2575`, HTTP health port `8081`), parsing `ADT^A04`, `ADT^A08`, `OML^O21`, and `ORM^O01` (including `ORC-1=CA` cancellations), deduplicating `MSH-10` replays, enforcing zero-PHI logging, and calling `core-service` over HTTP GraphQL.
- **`docker-compose.yml`**: Local PostgreSQL 16 instance for development.

## Prerequisites

- **Docker** (required for local PostgreSQL and `core-service` Testcontainers tests)
- **JDK 21** (optional if running builds/tests via Dockerized Maven shown below)

## Run Tests

### 1. `hl7-gateway` (Unit + Real TCP MLLP Socket Integration Tests)

With local JDK 21:
```bash
cd hl7-gateway
./mvnw test
```

Without local JDK 21 (using Dockerized Maven + JDK 21):
```bash
docker run --rm \
  -v "$(pwd)/hl7-gateway:/workspace" \
  -v hl7-m2-cache:/root/.m2 \
  -w /workspace \
  maven:3.9.9-eclipse-temurin-21 \
  ./mvnw test
```

### 2. `core-service` (Unit + Testcontainers PostgreSQL 16 Integration Tests)

With local JDK 21:
```bash
cd core-service
./mvnw test
```

Without local JDK 21:
```bash
docker run --rm \
  -v "$(pwd)/core-service:/workspace" \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -v hl7-m2-cache:/root/.m2 \
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  -w /workspace \
  maven:3.9.9-eclipse-temurin-21 \
  ./mvnw test
```

## Run Locally

1. **Start PostgreSQL**:
   ```bash
   docker compose up -d
   ```

2. **Start `core-service`** (HTTP port `8080`):
   ```bash
   cd core-service
   ./mvnw spring-boot:run
   ```

3. **Start `hl7-gateway`** (MLLP TCP port `2575`, HTTP health port `8081`):
   ```bash
   cd hl7-gateway
   ./mvnw spring-boot:run
   ```

## Key Environment Variables

### `core-service`
- `PORT` (default: `8080`)
- `SPRING_DATASOURCE_URL` (default: `jdbc:postgresql://localhost:5432/hl7_core`)
- `SPRING_DATASOURCE_USERNAME` (default: `hl7_user`)
- `SPRING_DATASOURCE_PASSWORD` (default: `hl7_password`)

### `hl7-gateway`
- `PORT` (default: `8081` — Actuator health check `/actuator/health`)
- `HL7_MLLP_PORT` (default: `2575`)
- `HL7_DEDUP_CACHE_MAX_SIZE` (default: `10000`)
- `CORE_SERVICE_GRAPHQL_URL` (default: `http://localhost:8080/graphql`)
- `CORE_SERVICE_CONNECT_TIMEOUT` (default: `2s`)
- `CORE_SERVICE_READ_TIMEOUT` (default: `5s`)
