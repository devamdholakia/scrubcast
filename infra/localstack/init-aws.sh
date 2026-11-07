#!/bin/bash
# Creates the SQS queues (each with a DLQ) and the raw archive bucket
set -euo pipefail

MAX_RECEIVES=5

for queue in launch-updates forecast-pdfs weather-obs; do
  dlq_url=$(awslocal sqs create-queue --queue-name "${queue}-dlq" --query QueueUrl --output text)
  dlq_arn=$(awslocal sqs get-queue-attributes --queue-url "$dlq_url" \
    --attribute-names QueueArn --query Attributes.QueueArn --output text)

  awslocal sqs create-queue --queue-name "$queue" --attributes "{
    \"RedrivePolicy\": \"{\\\"deadLetterTargetArn\\\":\\\"${dlq_arn}\\\",\\\"maxReceiveCount\\\":\\\"${MAX_RECEIVES}\\\"}\",
    \"VisibilityTimeout\": \"60\"
  }" > /dev/null

  echo "queue ready: $queue (dlq: ${queue}-dlq)"
done

awslocal s3 mb s3://scrubcast-raw > /dev/null
echo "bucket ready: scrubcast-raw"
