#!/bin/bash
# Creates the local messaging topology on the AWS emulator (Floci). Idempotent: safe to run repeatedly.
#
#   account-events  ──┐
#                     ├─(SNS fan-out, raw delivery)─> notification-events ──(after N failed receives)──> ...-dlq
#   transfer-events ──┤
#   customer-events ──┘
#                     └─(SNS fan-out, raw delivery)─> account-customer-events ──(after N failed receives)──> ...-dlq
#                        (account-service keeps a local copy of "is the customer blocked", ADR-0015)
#
# The same names and attributes are what the Terraform modules will create on real AWS (Phase 9).
set -euo pipefail

ENDPOINT="${AWS_ENDPOINT_URL:-http://127.0.0.1:4566}"
export AWS_ACCESS_KEY_ID="${AWS_ACCESS_KEY_ID:-test}" AWS_SECRET_ACCESS_KEY="${AWS_SECRET_ACCESS_KEY:-test}"
export AWS_DEFAULT_REGION="${AWS_DEFAULT_REGION:-eu-west-1}" AWS_PAGER=""
MAX_RECEIVES="${MAX_RECEIVES:-5}"            # failed deliveries before a message is moved to the DLQ
VISIBILITY_SECONDS="${VISIBILITY_SECONDS:-30}"
PREFIX="nextbank"

aws_() { aws --endpoint-url "$ENDPOINT" "$@"; }

queue_url()  { aws_ sqs create-queue --queue-name "$1" ${2:+--attributes "$2"} --query QueueUrl --output text; }
queue_arn()  { aws_ sqs get-queue-attributes --queue-url "$1" --attribute-names QueueArn --query Attributes.QueueArn --output text; }

echo "Emulator: $ENDPOINT"

# --- topics (one per producing bounded context) ---
ACCOUNT_TOPIC=$(aws_ sns create-topic --name "$PREFIX-account-events" --query TopicArn --output text)
TRANSFER_TOPIC=$(aws_ sns create-topic --name "$PREFIX-transfer-events" --query TopicArn --output text)
CUSTOMER_TOPIC=$(aws_ sns create-topic --name "$PREFIX-customer-events" --query TopicArn --output text)

# --- dead-letter queue first (the main queue's redrive policy needs its ARN) ---
DLQ_URL=$(queue_url "$PREFIX-notification-events-dlq" '{"MessageRetentionPeriod":"1209600"}')   # 14 days to investigate
DLQ_ARN=$(queue_arn "$DLQ_URL")

REDRIVE=$(printf '{"deadLetterTargetArn":"%s","maxReceiveCount":"%s"}' "$DLQ_ARN" "$MAX_RECEIVES")
ATTRS=$(python3 -c 'import json,sys; print(json.dumps({"VisibilityTimeout": sys.argv[1], "MessageRetentionPeriod": "345600", "RedrivePolicy": sys.argv[2]}))' "$VISIBILITY_SECONDS" "$REDRIVE")
Q_URL=$(queue_url "$PREFIX-notification-events" "$ATTRS")
Q_ARN=$(queue_arn "$Q_URL")

# Re-apply on every run so a changed MAX_RECEIVES/VISIBILITY takes effect on an existing queue.
aws_ sqs set-queue-attributes --queue-url "$Q_URL" --attributes "$ATTRS"

# --- let the topics deliver into the queue (required on real AWS; the emulator ignores it) ---
POLICY=$(python3 - "$Q_ARN" "$ACCOUNT_TOPIC" "$TRANSFER_TOPIC" "$CUSTOMER_TOPIC" <<'PY'
import json, sys
q, *topics = sys.argv[1:]
policy = {"Version": "2012-10-17", "Statement": [{
    "Sid": "AllowNextBankTopics", "Effect": "Allow", "Principal": {"Service": "sns.amazonaws.com"},
    "Action": "sqs:SendMessage", "Resource": q,
    "Condition": {"ArnEquals": {"aws:SourceArn": topics}}}]}
print(json.dumps({"Policy": json.dumps(policy)}))
PY
)
aws_ sqs set-queue-attributes --queue-url "$Q_URL" --attributes "$POLICY"

# --- subscriptions: raw delivery so the SQS body is exactly the event JSON, not an SNS envelope ---
for topic in "$ACCOUNT_TOPIC" "$TRANSFER_TOPIC" "$CUSTOMER_TOPIC"; do
  aws_ sns subscribe --topic-arn "$topic" --protocol sqs --notification-endpoint "$Q_ARN" \
      --attributes RawMessageDelivery=true --query SubscriptionArn --output text >/dev/null
done

# --- account-service's own queue for customer events (one queue per consumer, so each fails and retries alone) ---
ACC_DLQ_URL=$(queue_url "$PREFIX-account-customer-events-dlq" '{"MessageRetentionPeriod":"1209600"}')
ACC_DLQ_ARN=$(queue_arn "$ACC_DLQ_URL")
ACC_REDRIVE=$(printf '{"deadLetterTargetArn":"%s","maxReceiveCount":"%s"}' "$ACC_DLQ_ARN" "$MAX_RECEIVES")
ACC_ATTRS=$(python3 -c 'import json,sys; print(json.dumps({"VisibilityTimeout": sys.argv[1], "MessageRetentionPeriod": "345600", "RedrivePolicy": sys.argv[2]}))' "$VISIBILITY_SECONDS" "$ACC_REDRIVE")
ACC_Q_URL=$(queue_url "$PREFIX-account-customer-events" "$ACC_ATTRS")
ACC_Q_ARN=$(queue_arn "$ACC_Q_URL")
aws_ sqs set-queue-attributes --queue-url "$ACC_Q_URL" --attributes "$ACC_ATTRS"
ACC_POLICY=$(python3 - "$ACC_Q_ARN" "$CUSTOMER_TOPIC" <<'PY'
import json, sys
q, topic = sys.argv[1:]
policy = {"Version": "2012-10-17", "Statement": [{
    "Sid": "AllowCustomerTopic", "Effect": "Allow", "Principal": {"Service": "sns.amazonaws.com"},
    "Action": "sqs:SendMessage", "Resource": q, "Condition": {"ArnEquals": {"aws:SourceArn": topic}}}]}
print(json.dumps({"Policy": json.dumps(policy)}))
PY
)
aws_ sqs set-queue-attributes --queue-url "$ACC_Q_URL" --attributes "$ACC_POLICY"
aws_ sns subscribe --topic-arn "$CUSTOMER_TOPIC" --protocol sqs --notification-endpoint "$ACC_Q_ARN" \
    --attributes RawMessageDelivery=true --query SubscriptionArn --output text >/dev/null

echo "topics : $ACCOUNT_TOPIC"
echo "         $TRANSFER_TOPIC"
echo "         $CUSTOMER_TOPIC"
echo "queue  : $Q_URL  (visibility ${VISIBILITY_SECONDS}s, DLQ after ${MAX_RECEIVES} receives)"
echo "dlq    : $DLQ_URL"
echo "queue  : $ACC_Q_URL  (account-service, customer events)"
echo "dlq    : $ACC_DLQ_URL"
