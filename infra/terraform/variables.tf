variable "region" {
  type    = string
  default = "us-east-1"
}

variable "instance_type" {
  type    = string
  default = "t4g.small"
}

variable "root_volume_gb" {
  type    = number
  default = 20
}

variable "repo_url" {
  description = "Public git repo the box clones and deploys from"
  type        = string
  default     = "https://github.com/devamdholakia/scrubcast.git"
}

variable "queue_names" {
  description = "Each one also gets a -dlq"
  type        = list(string)
  default     = ["launch-updates", "forecast-pdfs", "weather-obs"]
}

variable "backup_retention_days" {
  type    = number
  default = 14
}
