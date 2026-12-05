data "aws_caller_identity" "current" {}
data "archive_file" "ingest" { type = "zip"
  source_file = "${path.module}/ingest.py"
  output_path = "${path.module}/ingest.zip"
}
resource "aws_s3_bucket" "claims" { bucket = var.bucket_name }
resource "aws_s3_bucket_public_access_block" "claims" { bucket = aws_s3_bucket.claims.id
  block_public_acls = true
  block_public_policy = true
  ignore_public_acls = true
  restrict_public_buckets = true
}
resource "aws_s3_bucket_server_side_encryption_configuration" "claims" { bucket = aws_s3_bucket.claims.id
  rule { apply_server_side_encryption_by_default { sse_algorithm = "AES256" } }
}
resource "aws_sqs_queue" "dlq" { name = "claims-demo-dlq"
  message_retention_seconds = 1209600
  sqs_managed_sse_enabled = true
}
resource "aws_sqs_queue" "ingest_dlq" { name = "claims-demo-ingest-failures"
  message_retention_seconds = 1209600
  sqs_managed_sse_enabled = true
}
resource "aws_sqs_queue" "claims" { name = "claims-demo-queue"
  visibility_timeout_seconds = 90
  sqs_managed_sse_enabled = true
  redrive_policy = jsonencode({deadLetterTargetArn=aws_sqs_queue.dlq.arn,maxReceiveCount=5})
}
resource "aws_dynamodb_table" "claims" { name = "claims-demo-idempotency"
  billing_mode = "PAY_PER_REQUEST"
  hash_key = "claimId"
  attribute { name = "claimId"
    type = "S"
  }
  point_in_time_recovery { enabled = true }
}
data "aws_iam_policy_document" "lambda_assume" { statement { actions = ["sts:AssumeRole"]
    principals { type = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }
  }
}
resource "aws_iam_role" "ingest" { name_prefix = "claims-demo-ingest-"
  assume_role_policy = data.aws_iam_policy_document.lambda_assume.json
}
resource "aws_iam_role_policy_attachment" "logs" { role = aws_iam_role.ingest.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"
}
resource "aws_iam_role_policy" "send" { role = aws_iam_role.ingest.id
  policy = jsonencode({Version="2012-10-17",Statement=[{Effect="Allow",Action=["sqs:SendMessage"],Resource=[aws_sqs_queue.claims.arn,aws_sqs_queue.ingest_dlq.arn]}]})
}
resource "aws_lambda_function" "ingest" { function_name = "claims-demo-ingest"
  role = aws_iam_role.ingest.arn
  handler = "ingest.handler"
  runtime = "python3.12"
  filename = data.archive_file.ingest.output_path
  source_code_hash = data.archive_file.ingest.output_base64sha256
  timeout = 30
  environment { variables = { QUEUE_URL = aws_sqs_queue.claims.url } }
}
resource "aws_lambda_permission" "s3" { statement_id = "AllowS3Invoke"
  action = "lambda:InvokeFunction"
  function_name = aws_lambda_function.ingest.function_name
  principal = "s3.amazonaws.com"
  source_arn = aws_s3_bucket.claims.arn
  source_account = data.aws_caller_identity.current.account_id
}
resource "aws_s3_bucket_notification" "claims" { bucket = aws_s3_bucket.claims.id
  lambda_function { lambda_function_arn = aws_lambda_function.ingest.arn
    events = ["s3:ObjectCreated:*"]
    filter_prefix = "incoming/"
    filter_suffix = ".json"
  }
  depends_on = [aws_lambda_permission.s3]
}
output "bucket_name" { value = aws_s3_bucket.claims.id }
output "queue_url" { value = aws_sqs_queue.claims.url }
output "table_name" { value = aws_dynamodb_table.claims.name }
output "dlq_url" { value = aws_sqs_queue.dlq.url }

resource "aws_lambda_function_event_invoke_config" "failure" {
  function_name = aws_lambda_function.ingest.function_name
  maximum_retry_attempts = 2
  destination_config { on_failure { destination = aws_sqs_queue.ingest_dlq.arn } }
  depends_on = [aws_iam_role_policy.send]
}
output "ingest_failure_queue_url" { value = aws_sqs_queue.ingest_dlq.url }
