terraform {
  required_version = ">= 1.6"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  # Local state for now. Never commit it, back it up outside the repo after each apply
}

provider "aws" {
  region = var.region

  # Every resource gets these, so Cost Explorer can filter by project
  default_tags {
    tags = {
      Project   = "scrubcast"
      ManagedBy = "terraform"
    }
  }
}
