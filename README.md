# HL7 v2 / NGS Genetic Test Order Platform

Two-service Java 21 / Spring Boot 3 system for ingesting HL7 v2 patient and NGS genetic test order messages into PostgreSQL behind a GraphQL API.

## Current Status — Slice 1 (`core-service`)

- **`core-service/`**: Spring Boot 3.4, Java 21, Spring for GraphQL, Spring Data JPA (`open-in-view=false` + `@BatchMapping`), Flyway (`V1__init.sql`), and PostgreSQL 16.
- **`docker-compose.yml`**: Local PostgreSQL 16 instance for development.

## Prerequisites

- **Docker** (required for local PostgreSQL and Testcontainers integration tests)
- **JDK 21** (optional if running builds/tests via Dockerized Maven shown below)

## Run Tests

### With Local JDK 21

```bash
cd core-service
./mvnw test
```

*(Ensure Docker is running so Testcontainers can spin up `postgres:16-alpine`.)*

### Without Local JDK 21 (Using Dockerized Maven + JDK 21)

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

2. **Start `core-service`**:

   ```bash
   cd core-service
   ./mvnw spring-boot:run
   ```

   - GraphQL HTTP endpoint: `http://localhost:8080/graphql`
   - GraphiQL UI: `http://localhost:8080/graphiql`
   - Health check: `http://localhost:8080/actuator/health`

3. **Example GraphQL Mutation (`curl`)**:

   ```bash
   curl -s http://localhost:8080/graphql \
     -H 'Content-Type: application/json' \
     -d '{
       "query": "mutation($input: UpsertPatientInput!) { upsertPatient(input: $input) { id mrn issuingAuthority givenName familyName } }",
       "variables": {
         "input": {
           "mrn": "MRN-10001",
           "issuingAuthority": "GENOMICS_HOSP",
           "givenName": "Elena",
           "familyName": "Rostova",
           "dateOfBirth": "1988-04-12",
           "sex": "F"
         }
       }
     }'
   ```

## Environment Variables (`core-service`)

- `PORT` (default: `8080`)
- `SPRING_DATASOURCE_URL` (default: `jdbc:postgresql://localhost:5432/hl7_core`)
- `SPRING_DATASOURCE_USERNAME` (default: `hl7_user`)
- `SPRING_DATASOURCE_PASSWORD` (default: `hl7_password`)
- `GRAPHIQL_ENABLED` (default: `true`)
