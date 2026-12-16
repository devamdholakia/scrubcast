data "aws_caller_identity" "current" {}

# Account id in the name keeps it globally unique
resource "aws_s3_bucket" "raw" {
  bucket = "scrubcast-raw-${data.aws_caller_identity.current.account_id}"

  # The archive can't be recreated, so destroy fails while it has objects
  force_destroy = false
}

resource "aws_s3_bucket_public_access_block" "raw" {
  bucket                  = aws_s3_bucket.raw.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "raw" {
  bucket = aws_s3_bucket.raw.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# raw/ is kept forever, backups/ only for a couple of weeks
resource "aws_s3_bucket_lifecycle_configuration" "raw" {
  bucket = aws_s3_bucket.raw.id

  rule {
    id     = "expire-backups"
    status = "Enabled"

    filter {
      prefix = "backups/"
    }

    expiration {
      days = var.backup_retention_days
    }
  }

  # Streamed backups use multipart uploads, clean up any that die halfway
  rule {
    id     = "abort-stuck-uploads"
    status = "Enabled"

    filter {}

    abort_incomplete_multipart_upload {
      days_after_initiation = 7
    }
  }
}
