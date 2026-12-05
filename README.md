# Insurance claims processing pipeline

A reference prototype for asynchronous claims ingestion using Java and Spring Boot, Amazon S3, Lambda, SQS, DynamoDB, Terraform, and a small LangGraph service. It uses synthetic structured claims only. It is not an insurance adjudication system and has not been deployed or load-tested in this workspace.

## How it works

1. The Spring endpoint accepts a small JSON document and writes it to `incoming/<UUID>.json` in S3. It returns a claim ID and HTTP 202 after S3 accepts the object.
2. An S3 creation event invokes a Lambda function, which places the ID and object key in SQS. Failed asynchronous Lambda invocations have a separate failure destination queue.
3. The Java worker long-polls SQS. A conditional DynamoDB update acquires a 60-second lease; completed claims are deduplicated, active leases delay processing, and expired leases can be acquired by a retry.
4. The worker reads the claim from S3, calls a LangGraph service, saves the result only if it still holds the lease, then deletes the SQS message. Failed messages are retried and eventually sent to the processing DLQ.
5. `GET /claims/{id}` returns the recorded state. `UPLOADED_OR_NOT_FOUND` deliberately means either the event has not reached the worker or the ID does not exist.

The LangGraph example validates and extracts fields from **already structured JSON**, then runs a fixed demo rule. It does not use an LLM, read policy documents, or make coverage decisions. Both rule outcomes require further review before any real decision.

## Prerequisites

Java 21+, Maven 3.9+, Terraform 1.5+, Python 3.10+, AWS credentials and a region. Provisioning AWS services can incur charges. Use an isolated test account and synthetic data only. Maven, Terraform and Docker were not available in the build environment, so the Java application, Terraform configuration and dependency-backed agent have not been run or validated end to end.

## Deploy and run in a test account

1. Review `infra/main.tf` and the security limitations below. Choose a globally unique bucket name.

```sh
cd infra
terraform init
terraform plan -var='aws_region=us-east-1' -var='bucket_name=YOUR-UNIQUE-TEST-BUCKET'
terraform apply -var='aws_region=us-east-1' -var='bucket_name=YOUR-UNIQUE-TEST-BUCKET'
export CLAIMS_BUCKET="$(terraform output -raw bucket_name)"
export CLAIMS_QUEUE_URL="$(terraform output -raw queue_url)"
export CLAIMS_TABLE="$(terraform output -raw table_name)"
export AWS_REGION=us-east-1
cd ..
```

2. Use a separate local execution identity with least-privilege access to put/get objects under the bucket's `incoming/` prefix, receive/delete messages on the main queue, and get/update items on the table. The Terraform-managed Lambda role only sends to the queues. No worker compute, service identity, or API hosting is provisioned by Terraform.
3. Start the agent in a separate terminal, then start the Spring application in the terminal with the exports above:

```sh
python3 -m venv .venv
. .venv/bin/activate
pip install -r agent/requirements.txt
uvicorn agent.app:app --host 127.0.0.1 --port 8000
```

```sh
mvn spring-boot:run
curl -X POST http://127.0.0.1:8080/claims -H 'Content-Type: application/json' -d '{"policy_id":"DEMO-001","amount":250,"service_code":"CONSULT"}'
curl http://127.0.0.1:8080/claims/CLAIM_ID
```

Malformed claims are accepted into S3 and fail agent validation; repeated failures reach the processing DLQ. The sample stores the agent result as a JSON string in DynamoDB. Inspect both failure queues and CloudWatch when troubleshooting. Remove test data before `terraform destroy`; S3 buckets with objects cannot be deleted by Terraform without first emptying them.

## Load test

With the services running against a dedicated demo account:

```sh
python3 load/load_test.py --count 100 --workers 10
```

The script reports successful HTTP submissions per second and request latency; this is **ingress throughput, not completed-claim throughput**. The test creates billable AWS traffic and persistent test records. For end-to-end throughput measure completion timestamps and queue depth, age, DLQ counts and errors; increase worker concurrency and repeat under controlled conditions. No performance results are claimed here.

## Important boundaries

- No authentication, authorization, tenancy, TLS, CSRF protection or rate limiting is implemented. Bind only to localhost and use synthetic data. Do not deploy this prototype as a public API or process real insurance data.
- DynamoDB idempotency is keyed by the server-generated upload ID. Duplicate S3/SQS events for that object do not produce duplicate committed results, but repeated client uploads receive different IDs. External side effects would need their own idempotency keys and transactional/outbox design. Leases can expire during slow processing; conditional completion prevents stale workers overwriting a later result, but the agent can be called more than once.
- A processing failure can leave a claim in `PROCESSING` after its message enters the DLQ; operational reconciliation and replay tooling are required. Queue delivery and S3 event processing are eventually consistent. The agent is a local unauthenticated demo endpoint.
- Terraform provisions the data and event infrastructure, not a production deployment, networking, worker execution role, alarms, dashboards, lifecycle policies, audit pipeline, or secrets. Production requires least-privilege identities, network controls, privacy safeguards, retention, observability, backups and recovery, policy governance, and security review.
