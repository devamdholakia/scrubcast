# The box gets its AWS access from this role, so no keys ever live on it

data "aws_iam_policy_document" "ec2_assume" {
  statement {
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "box" {
  name               = "scrubcast-box"
  assume_role_policy = data.aws_iam_policy_document.ec2_assume.json
}

# Lets Session Manager connect without SSH or open ports
resource "aws_iam_role_policy_attachment" "ssm" {
  role       = aws_iam_role.box.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

data "aws_iam_policy_document" "app" {
  statement {
    sid       = "ListBucket"
    actions   = ["s3:ListBucket"]
    resources = [aws_s3_bucket.raw.arn]
  }

  statement {
    sid       = "ReadWriteObjects"
    actions   = ["s3:GetObject", "s3:PutObject", "s3:AbortMultipartUpload"]
    resources = ["${aws_s3_bucket.raw.arn}/*"]
  }

  statement {
    sid = "UseQueues"
    actions = [
      "sqs:GetQueueUrl",
      "sqs:GetQueueAttributes",
      "sqs:SendMessage",
      "sqs:ReceiveMessage",
      "sqs:DeleteMessage",
      "sqs:ChangeMessageVisibility",
    ]
    resources = concat(
      [for q in aws_sqs_queue.main : q.arn],
      [for q in aws_sqs_queue.dlq : q.arn],
    )
  }
}

resource "aws_iam_role_policy" "app" {
  name   = "scrubcast-app"
  role   = aws_iam_role.box.id
  policy = data.aws_iam_policy_document.app.json
}

resource "aws_iam_instance_profile" "box" {
  name = "scrubcast-box"
  role = aws_iam_role.box.name
}
