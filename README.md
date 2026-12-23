# HL7 v2 / NGS Genetic Test Order Platform

Two-service Java 21 / Spring Boot 3 system for ingesting HL7 v2 patient and NGS genetic test order messages over MLLP into PostgreSQL behind a GraphQL API.

## Architecture & Slices

- **`core-service/`** *(Slice 1)*: Spring Boot 3.4, Java 21, Spring for GraphQL (`/graphql`), Spring Data JPA (`open-in-view=false` + `@BatchMapping`), Flyway (`V1__init.sql`), and PostgreSQL 16.
- **`hl7-gateway/`** *(Slice 2)*: Spring Boot 3.4, Java 21, HAPI HL7v2 MLLP TCP listener (port `2575`, HTTP health port `8081`), parsing `ADT^A04`, `ADT^A08`, `OML^O21`, and `ORM^O01` (including `ORC-1=CA` cancellations), deduplicating `MSH-10` replays, enforcing zero-PHI logging, and calling `core-service` over HTTP GraphQL.
- **`k8s/`** *(Slice 3)*: Kustomize + Kubernetes manifests (`hl7-ngs` namespace, PostgreSQL `StatefulSet` + PVC + `Secret`, `core-service` and `hl7-gateway` `Deployment`s, `ConfigMap`s, `ClusterIP` `Service`s, startup/readiness/liveness probes, and non-root container security defaults).
- **`docker-compose.yml`**: Local PostgreSQL 16 instance for non-Kubernetes local runs.

---

## Run on Local Kubernetes (`kind`, `minikube`, or Docker Desktop)

### 1. Build Both Container Images

From the repository root:

```bash
docker build -t hl7-ngs/core-service:0.1.0 ./core-service
docker build -t hl7-ngs/hl7-gateway:0.1.0 ./hl7-gateway
```

### 2. Start / Load Images into Your Local Cluster

**Option A — `kind`:**
```bash
kind create cluster --name hl7-ngs
kind load docker-image hl7-ngs/core-service:0.1.0 hl7-ngs/hl7-gateway:0.1.0 --name hl7-ngs
```

**Option B — `minikube`:**
```bash
minikube start
minikube image load hl7-ngs/core-service:0.1.0
minikube image load hl7-ngs/hl7-gateway:0.1.0
```

**Option C — Docker Desktop Kubernetes:**
No image-load command needed (Docker Desktop's cluster shares your local Docker image store).

### 3. Deploy the Stack

```bash
# Preview rendered manifests (optional)
kubectl kustomize k8s/

# Apply Namespace, Secret, ConfigMaps, Postgres StatefulSet, and both Deployments
kubectl apply -k k8s/

# Watch pods become Ready (1/1)
kubectl get pods -n hl7-ngs -w
```

### 4. Port-Forward GraphQL (`8080`) & MLLP (`2575`) to `localhost`

Open two terminals (or background one):

```bash
# Forward core-service GraphQL & GraphiQL (http://localhost:8080/graphiql)
kubectl port-forward -n hl7-ngs svc/core-service 8080:8080

# Forward hl7-gateway MLLP TCP socket (localhost:2575)
kubectl port-forward -n hl7-ngs svc/hl7-gateway 2575:2575
```

Quick health / GraphQL verification after port-forwarding `core-service`:
```bash
curl -s http://localhost:8080/actuator/health
```

### 5. Tear Down

```bash
kubectl delete namespace hl7-ngs
```

*(Note: if you edit Java code and rebuild under the same `:0.1.0` tag, re-run the `kind load` / `minikube image load` command above and run `kubectl rollout restart deployment/core-service deployment/hl7-gateway -n hl7-ngs`.)*

---

## Run Tests

### `hl7-gateway` (Unit + Real TCP MLLP Socket Integration Tests)

With local JDK 21:
```bash
cd hl7-gateway && ./mvnw test
```

Without local JDK 21:
```bash
docker run --rm \
  -v "$(pwd)/hl7-gateway:/workspace" \
  -v hl7-m2-cache:/root/.m2 \
  -w /workspace \
  maven:3.9.9-eclipse-temurin-21 \
  ./mvnw test
```

### `core-service` (Unit + Testcontainers PostgreSQL 16 Integration Tests)

With local JDK 21:
```bash
cd core-service && ./mvnw test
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

---

## Run Locally Without Kubernetes

1. `docker compose up -d` (starts PostgreSQL on `localhost:5432`)
2. `cd core-service && ./mvnw spring-boot:run` (HTTP GraphQL on `8080`)
3. `cd hl7-gateway && ./mvnw spring-boot:run` (MLLP TCP on `2575`, HTTP health on `8081`)
