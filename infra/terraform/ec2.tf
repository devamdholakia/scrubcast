# One small box in the default VPC. A public IP gives it internet access without a NAT gateway

data "aws_vpc" "default" {
  default = true
}

# Not every us-east-1 zone offers every instance type (1e has no t4g)
data "aws_ec2_instance_type_offerings" "box" {
  location_type = "availability-zone"

  filter {
    name   = "instance-type"
    values = [var.instance_type]
  }
}

data "aws_subnets" "default" {
  filter {
    name   = "vpc-id"
    values = [data.aws_vpc.default.id]
  }

  filter {
    name   = "default-for-az"
    values = ["true"]
  }

  filter {
    name   = "availability-zone"
    values = data.aws_ec2_instance_type_offerings.box.locations
  }
}

# Latest Amazon Linux 2023 for ARM, published by AWS itself
data "aws_ssm_parameter" "al2023_arm" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-arm64"
}

# No inbound rules at all. Session Manager works over outbound HTTPS
resource "aws_security_group" "box" {
  name        = "scrubcast-box"
  description = "Scrubcast box, outbound only"
  vpc_id      = data.aws_vpc.default.id
}

resource "aws_vpc_security_group_egress_rule" "all_ipv4" {
  security_group_id = aws_security_group.box.id
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_instance" "box" {
  ami                         = data.aws_ssm_parameter.al2023_arm.value
  instance_type               = var.instance_type
  subnet_id                   = sort(data.aws_subnets.default.ids)[0]
  vpc_security_group_ids      = [aws_security_group.box.id]
  iam_instance_profile        = aws_iam_instance_profile.box.name
  associate_public_ip_address = true
  monitoring                  = false

  # Standard credits: the box gets throttled instead of billed if it runs hot
  credit_specification {
    cpu_credits = "standard"
  }

  metadata_options {
    http_endpoint = "enabled"
    http_tokens   = "required"
    # 2 hops so containers can reach the instance role through the docker bridge
    http_put_response_hop_limit = 2
  }

  root_block_device {
    volume_type = "gp3"
    volume_size = var.root_volume_gb
    encrypted   = true
  }

  user_data = templatefile("${path.module}/user_data.sh.tftpl", {
    repo_url = var.repo_url
    bucket   = aws_s3_bucket.raw.bucket
    region   = var.region
  })

  # A newer AMI or edited setup script shouldn't replace the box and its data
  lifecycle {
    ignore_changes = [ami, user_data]
  }

  tags = {
    Name = "scrubcast-box"
  }
}
