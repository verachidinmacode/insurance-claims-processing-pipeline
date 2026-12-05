# Architecture and implementation plan

```mermaid
flowchart LR
  C[Claim uploader] --> API[Spring Boot API]
  API --> S3[(S3 incoming objects)]
  S3 --> L[Lambda event adapter]
  L --> Q[SQS processing queue]
  L -->|exhausted Lambda retries| IDLQ[Ingestion failure queue]
  Q --> W[Spring worker]
  W --> D[(DynamoDB lease and result)]
  W --> S3
  W --> G[LangGraph extraction and demo rules]
  Q -->|receive limit exceeded| DLQ[Processing DLQ]
```

## Delivery and consistency

S3 and SQS are at-least-once systems; processing must tolerate repeated events. Each object has a server-generated claim ID. The worker acquires a conditional lease and only the lease owner may persist a result. Once complete, repeated deliveries are deleted without reprocessing. A 90-second queue visibility timeout exceeds the 60-second lease and the 20-second agent HTTP timeout; production should add visibility extension for variable-duration work. These controls provide duplicate-resistant result persistence, not exactly-once execution or end-to-end client request idempotency. There are no downstream financial side effects in this prototype.

Lambda retries asynchronous S3 notifications and sends exhausted events to a dedicated failure queue. Processing retries and a separate DLQ cover failures after enqueue. Both queues need alerts and controlled replay. An accepted upload may take time to appear in DynamoDB. A permanently failing claim can remain in PROCESSING after DLQ delivery; a reconciler is required.

## Implementation plan

1. Validate Terraform with `terraform fmt`, `validate` and `plan` in a sandbox; run integration tests against isolated AWS resources. Verify IAM permissions, event delivery, the two failure queues, lease expiration, duplicate deliveries, concurrent workers, stale completion and DLQ replay.
2. Build a proper claims contract, client-supplied idempotency keys, upload validation and explicit states for accepted, pending, processing, review, failed and complete. Add reconciliation for stuck work and operational replay with audit events.
3. Replace demo rule with versioned policy retrieval, typed extraction, explainable source references, confidence thresholds, and human review. Evaluate model quality on synthetic or appropriately approved data; do not let an agent approve or pay a claim.
4. Add authentication, tenant isolation, encryption, private networking, malware scanning, secrets management, least-privilege execution roles, data retention, immutable audit trails and regulatory review before processing sensitive claims.
5. Deploy Java and agent services with managed compute and autoscaling. Add infrastructure for CI/CD, metrics, alarms, dashboards, tracing, dead-letter monitoring, backups and recovery. Define SLOs and cost controls.
6. Run repeatable load and failure-injection tests, reporting completed claims per second, p50/p95/p99 end-to-end latency, queue age, retry rate and cost. Document workload, payloads, concurrency, environment, measured results and bottlenecks.
