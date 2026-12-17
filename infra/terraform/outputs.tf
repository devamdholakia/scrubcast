output "instance_id" {
  value = aws_instance.box.id
}

output "public_ip" {
  value = aws_instance.box.public_ip
}

output "bucket" {
  value = aws_s3_bucket.raw.bucket
}

output "queue_urls" {
  value = { for name, q in aws_sqs_queue.main : name => q.url }
}

output "connect" {
  value = "aws ssm start-session --target ${aws_instance.box.id}"
}

output "grafana_tunnel" {
  description = "Then open http://localhost:3000"
  value       = "aws ssm start-session --target ${aws_instance.box.id} --document-name AWS-StartPortForwardingSession --parameters portNumber=3000,localPortNumber=3000"
}

output "metrics_tunnel" {
  description = "Then open http://localhost:18081/actuator/prometheus"
  value       = "aws ssm start-session --target ${aws_instance.box.id} --document-name AWS-StartPortForwardingSession --parameters portNumber=8081,localPortNumber=18081"
}
