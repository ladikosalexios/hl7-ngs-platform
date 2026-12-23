# HL7 v2 / NGS Genetic Test Order Platform

Two-service Java 21 / Spring Boot 3 system for ingesting HL7 v2 patient and NGS genetic test order messages over MLLP into PostgreSQL behind a GraphQL API.

## Architecture Overview

- **`core-service/`** *(Slice 1)*: Spring Boot 3.4, Java 21, Spring for GraphQL (`/graphql`), Spring Data JPA (`open-in-view=false` + `@BatchMapping`), Flyway (`V1__init.sql`), and PostgreSQL 16.
- **`hl7-gateway/`** *(Slice 2)*: Spring Boot 3.4, Java 21, HAPI HL7v2 MLLP TCP listener (port `2575`, HTTP health port `8081`), parsing `ADT^A04`, `ADT^A08`, `OML^O21`, and `ORM^O01` (including `ORC-1=CA` cancellations), deduplicating `MSH-10` replays, enforcing zero-PHI logging, and calling `core-service` over HTTP GraphQL.
- **`k8s/` & `Dockerfile`s** *(Slice 3)*: Multi-stage non-root Java 21 container builds and Kustomize Kubernetes manifests (`hl7-ngs` namespace, Postgres `StatefulSet` + PVC, `core-service` and `hl7-gateway` `Deployment`s, probes, and graceful shutdown).
- **`samples/` & `scripts/send_hl7.py`** *(Slice 4)*: Synthetic HL7 v2 fixtures (`AA`, `AE`, and `AR` scenarios) and a zero-dependency Python 3 MLLP simulator CLI.
- **Hardening Pass** *(Slice 5)*: GraphQL/HL7 `AE` vs. `AR` error classification (`INTERNAL_ERROR` → `AR`), `COALESCE` protection for sparse demographic upserts, `ORC-1=CA` patient-ownership and `COMPLETED` order guards (`@Version` optimistic locking), defense-in-depth PHI sanitization, `AA` audit receipt immutability, and a custom `mllp` readiness `HealthIndicator`.

---

## 5-Minute End-to-End Demo Walkthrough (Local Kubernetes)

### Step 1 — Build Container Images

```bash
docker build -t hl7-ngs/core-service:0.1.0 ./core-service
docker build -t hl7-ngs/hl7-gateway:0.1.0 ./hl7-gateway
```

### Step 2 — Load Images into Your Local Kubernetes Cluster

- **`kind`**:
  ```bash
  kind create cluster --name hl7-ngs
  kind load docker-image hl7-ngs/core-service:0.1.0 hl7-ngs/hl7-gateway:0.1.0 --name hl7-ngs
  ```
- **`minikube`**:
  ```bash
  minikube start
  minikube image load hl7-ngs/core-service:0.1.0
  minikube image load hl7-ngs/hl7-gateway:0.1.0
  ```
- **Docker Desktop Kubernetes**:
  - **`kubeadm` mode**: No image-load step required (shares your local Docker image store).
  - **Built-in `kind` mode**: Import the images into the `desktop-control-plane` node containerd store so pods don't hit `ImagePullBackOff`:
    ```bash
    docker save hl7-ngs/core-service:0.1.0 hl7-ngs/hl7-gateway:0.1.0 | docker exec -i desktop-control-plane ctr -n k8s.io images import -
    ```

### Step 3 — Deploy the Stack & Port-Forward

```bash
kubectl apply -k k8s/
kubectl rollout status statefulset/postgres deployment/core-service deployment/hl7-gateway -n hl7-ngs --timeout=180s
```

In two separate terminals, expose GraphQL (`8080`) and MLLP (`2575`) locally:

```bash
# Terminal 1 — core-service GraphQL & GraphiQL
kubectl port-forward -n hl7-ngs svc/core-service 8080:8080

# Terminal 2 — hl7-gateway MLLP TCP socket
kubectl port-forward -n hl7-ngs svc/hl7-gateway 2575:2575
```

### Step 4 — Run the End-to-End HL7 MLLP Simulator

Send all 6 synthetic fixtures (`ADT^A04`, `OML^O21` + duplicate `MSH-10` replay, `ORM^O01`, `ORC-1=CA` cancel, missing-MRN `AE`, and malformed `AR`) and automatically verify the resulting GraphQL state:

```bash
python3 scripts/send_hl7.py --replay --verify-graphql
```

You can also send any individual `.hl7` file (or inspect the raw HL7 `ACK`):

```bash
python3 scripts/send_hl7.py samples/oml_o21_ngs_order.hl7 --print-raw-ack
```

*(Note: `samples/*.hl7` use standard `\n` line endings on disk for readability; `send_hl7.py` automatically converts segment endings to HL7's required `\r` (`0x0D`) before MLLP framing.)*

### Step 5 — Inspect Persisted Patient & NGS Orders via `curl` (or GraphiQL)

Open `http://localhost:8080/graphiql` in a browser, or query directly via `curl`:

```bash
curl -s http://localhost:8080/graphql \
  -H 'Content-Type: application/json' \
  -d '{
    "query": "query { patientByMrn(mrn: \"SYNTH-MRN-1001\", issuingAuthority: \"METRO_GENOMICS\") { id mrn givenName familyName dateOfBirth sex orders { placerOrderNumber fillerOrderNumber testCode testName specimenType clinicalIndicationIcd10 status } } }"
  }' | python3 -m json.tool
```

Expected result:
- `SYNTH-MRN-1001` (`Elena Samplepatient`) with **2 orders**:
  - `PLC-BRCA-1001` (`NGS-BRCA12`, `WHOLE_BLOOD`, `Z15.01`) → **`ORDERED`** *(not duplicated despite `--replay`)*
  - `PLC-SOMATIC-1002` (`NGS-SOLID-500`, `FFPE_TISSUE`, `C50.919`) → **`CANCELLED`**

### Step 6 — Clean Up

```bash
pkill -f "kubectl port-forward -n hl7-ngs" 2>/dev/null || true
kubectl delete namespace hl7-ngs
```

---

## Run Automated Test Suites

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
4. `python3 scripts/send_hl7.py --replay --verify-graphql`
