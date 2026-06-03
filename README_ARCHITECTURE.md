# Nature@Cloud — CNV Checkpoint README

**Group:** ist1116047 ist1116051 ist1103368
**Course:** Cloud Computing and Virtualization (CNV) — IST 2025/26

---

## 1. System Architecture Overview

The Nature@Cloud system runs on AWS and consists of four main components:

**VM Workers** run the Nature@Cloud WebServer (fractals, grayscott, dna), instrumented with Javassist to collect per-request execution metrics. Each worker is a `t3.micro` EC2 instance launched from a custom AMI.

**Load Balancer** is, at this checkpoint stage, the AWS Elastic Load Balancer (ELB), configured to distribute HTTP traffic across all healthy worker instances in the Auto Scaling Group. Our own programmatic LB (`loadbalancer/`) is implemented and partially functional — it reads DynamoDB metrics and uses LASSO-based complexity estimates to pick the least-loaded worker — but is not yet deployed in AWS for this checkpoint.

**Auto Scaler** is, at this checkpoint stage, the AWS Auto Scaling Group (ASG), configured with CloudWatch CPU alarms. Our own `AutoScaler.java` is scaffolded but not yet deployed.

**Metrics Storage System (MSS)** uses three DynamoDB tables (`CNV-Metrics-Fractals`, `CNV-Metrics-GrayScott`, `CNV-Metrics-DNA`). Workers write metrics there asynchronously after each request. Additionally, each worker saves metrics locally to CSV files (`metrics_fractals.csv`, `metrics_grayscott.csv`, `metrics_dna.csv`).

---

## 2. What Is Already Developed and Running

### 2.1 Javassist Instrumentation

We use a custom Javassist agent (`WorkloadICount`, which extends `ICountAWS`) to instrument only the core computation methods, avoiding unnecessary overhead on handler and server infrastructure code:

- `JuliaFractal.generate(...)` — instrumented for branch counts
- `GrayScott.generate(...)` — instrumented for array reads and branch counts
- All methods in the `Dna` class — instrumented for array reads/writes and branch counts

The `ICount` tool (thread-safe via `ConcurrentHashMap<Long, long[]>`) records six counters **per thread**:

| Index | Metric | Description |
|-------|--------|-------------|
| 0 | `blocks` | Number of basic blocks executed |
| 1 | `methods` | Number of method invocations |
| 2 | `insts` | Number of bytecode instructions executed |
| 3 | `reads` | Number of array read operations |
| 4 | `writes` | Number of array write operations |
| 5 | `branches` | Number of branch instructions executed |

Thread isolation is ensured by keying all counters on `Thread.currentThread().getId()`. Each handler calls `ICount.reset()` before the workload and `ICount.getAndReset()` after, so counters are per-request and never accumulate across concurrent requests or across successive requests in the same thread.

The webserver JAR is launched with:

```bash
java -cp webserver-1.0.0-SNAPSHOT-jar-with-dependencies.jar \
     -Xbootclasspath/a:JavassistWrapper-1.0-jar-with-dependencies.jar \
     -javaagent:JavassistWrapper-1.0-jar-with-dependencies.jar=WorkloadICount:\
pt.ulisboa.tecnico.cnv.fractals,pt.ulisboa.tecnico.cnv.grayscott,pt.ulisboa.tecnico.cnv.dna:output \
     pt.ulisboa.tecnico.cnv.webserver.WebServer
```

### 2.2 Metrics Output

After each request, the handler:

1. Prints a CSV line to stdout.
2. Appends the same line to a local CSV file on the worker VM.
3. Asynchronously calls `MetricsRepository.update(tableName, bucketKey, complexity)` to update DynamoDB with an incrementally averaged complexity estimate.

### 2.3 Complexity Estimation Models

We trained LASSO regression models locally using `local/lasso.py`. Two types of models exist for each workload:

**Model 1 (Javassist → complexity):** Takes the six Javassist counters as input and predicts execution complexity. These run on workers after each request and update DynamoDB.

**Model 2 (HTTP inputs → complexity):** Takes only the request parameters (e.g., `w`, `h`, `iterations` for fractals) and predicts complexity before the request is executed. These are loaded by the Load Balancer to estimate complexity at dispatch time.

Both model types are exported as JSON files (e.g., `fractals_model1.json`, `dna_model2.json`) loaded at startup via `ModelLoader`. The models use log-transformed targets and polynomial + interaction features, selected by LassoCV.

Cross-validation R² values achieved:
- Fractals Model 1: ~0.99 (Javassist metrics → time)
- GrayScott Model 1: ~0.99
- DNA Model 1: ~0.86

### 2.4 DynamoDB Bucketing

To avoid creating one DynamoDB entry per unique request, we bucket similar requests together. The bucket key for each workload groups nearby parameter values:

- **Fractals:** `W=<w_rounded_50>#H=<h_rounded_50>#I=<iters_rounded_50>`
- **GrayScott:** `S=<size_rounded_32>#I=<maxIter_rounded_500>#F=<f_rounded_0.005>#K=<k_rounded_0.005>#E=<stopOnExtinction>#SM=<seedModeNum>`
- **DNA:** bucketed across 10 features (sequence lengths, GC content, Shannon entropy, length product, GC difference, minLength, stopOnFirst)

DynamoDB stores `complexity` (incrementally averaged, capped at 200 samples), `nRequests`, and `avgError` per bucket key.

### 2.5 AWS Deployment

The AMI is created via `scripts/create-image.sh`:
1. A fresh Amazon Linux 2023 `t3.micro` is launched.
2. Java 11 (`amazon-corretto`) is installed.
3. Both JARs are copied to `/home/ec2-user/cnv/`.
4. A `systemd` service (`webserver.service`) is configured to auto-start the instrumented WebServer on boot.
5. An AMI is snapshotted from the configured instance.

Workers are launched from this AMI by the Auto Scaling Group.

---

## 3. AWS Configuration (Load Balancer and Auto Scaler)

### 3.1 Elastic Load Balancer (ELB — Classic)

| Parameter | Value |
|-----------|-------|
| Name | `CNV-LoadBalancer` |
| Protocol | HTTP |
| LB Port | 80 |
| Instance Port | 8000 |
| Health Check Target | `HTTP:8000/test` |
| Health Check Interval | 30 s |
| Unhealthy Threshold | 2 consecutive failures |
| Healthy Threshold | 10 consecutive successes |
| Health Check Timeout | 5 s |
| Idle Connection Timeout | 300 s |

The ELB uses round-robin across all healthy instances. Since we have not yet deployed our custom LB, all routing decisions at checkpoint are made by the ELB.

### 3.2 Launch Configuration

| Parameter | Value |
|-----------|-------|
| AMI | Custom AMI (see `scripts/image.id`) |
| Instance Type | `t3.micro` |
| Security Group | `sg-0154a339642ad4da0` |
| Key Pair | `mykeypair` |
| Monitoring | Detailed (CloudWatch) enabled |

### 3.3 Auto Scaling Group (ASG)

| Parameter | Value |
|-----------|-------|
| Name | `CNV-AutoScalingGroup` |
| Min Size | 1 |
| Max Size | 5 |
| Desired Capacity | 1 |
| Health Check Type | ELB |
| Health Check Grace Period | 60 s |
| Availability Zone | `us-east-1a` |


---

## 4. Metrics Collected and Stored

Each CSV row logged per request:

**Fractals:** `workload, w, h, iterations, blocks, methods, insts, reads, writes, branches, time_ms`

**GrayScott:** `workload, size, maxIterations, F, K, stopOnExtinction, seedMode, blocks, methods, insts, reads, writes, branches, timeMs`

**DNA:** `workload, seq1, seq2, minLength, stopOnFirst, blocks, methods, insts, reads, writes, branches, time_ms`

These CSV files can be retrieved from the worker via SSH or displayed during the video demonstration.

---

## 5. Specification of What Remains to Be Implemented

### 5.1 Auto Scaler (final algorithm — pseudocode)

The pseudocode has already been written and is included in the report.

### 5.2 Load Balancer (final algorithm — pseudocode)

The pseudocode has already been written and is included in the report.

### 5.3 MSS Integration

- Workers already push to DynamoDB asynchronously (`CompletableFuture.runAsync`).
- The LB already reads from DynamoDB on every request.
- Remaining work: bulk-load pre-computed baseline metrics from local CSVs (`csv_to_dynamo_format.py` + `MetricsRepository.bulkLoad`) at system startup, so the LB has useful estimates from the first request.

### 5.4 Lambda Workers

Lambda handlers are already implemented in each workload's `handleRequest(Map<String,String> event, Context ctx)` method. Remaining work: package them as Lambda functions, configure IAM roles, and add Lambda invocation logic to `RequestForwarder`.

---

## 6. Source Code Structure

cnv-26-gxx/
├── javassist/          # Javassist agent, ICount, ICountAWS, WorkloadICount, models, MetricsRepository
├── webserver/          # WebServer entry point, RootHandler
├── fractals/           # JuliaFractal workload + FractalsHandler 
├── grayscott/          # GrayScott workload + GrayScottHandler 
├── dna/                # Dna workload + DnaHandler 
├── loadbalancer/       # LoadBalancer, RequestForwarder, InstanceManager, AutoScaler (in progress)
├── scripts/            # AWS CLI scripts: launch-vm, install-vm, create-image, deploy, terminate
├── local/              # lasso.py, lasso_semlog.py, csv_to_dynamo_format.py (local training)
├── run_curls/          # Test scripts to generate metric datasets
└── tests-checkpoint/   # Checkpoint test scripts and FASTA genome files