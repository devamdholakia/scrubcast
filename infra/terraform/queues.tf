# Same layout as the LocalStack init script: each queue with a DLQ after 5 failed receives

resource "aws_sqs_queue" "dlq" {
  for_each = toset(var.queue_names)

  name                      = "${each.key}-dlq"
  message_retention_seconds = 1209600 # 14 days, the SQS maximum
}

resource "aws_sqs_queue" "main" {
  for_each = toset(var.queue_names)

  name                       = each.key
  visibility_timeout_seconds = 60
  receive_wait_time_seconds  = 20 # long polling keeps request counts low

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.dlq[each.key].arn
    maxReceiveCount     = 5
  })
}
