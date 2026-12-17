# Scrubcast AWS infrastructure

One t4g.small box in us-east-1 running docker-compose, plus an S3 bucket, 6 SQS queues and an IAM role.
No SSH, no open ports: you get in with SSM Session Manager.

## Apply

The box clones the repo from GitHub on first boot, so push first.

```sh
cd infra/terraform
terraform init
terraform plan -out=scrubcast.tfplan   # check the resource list
terraform apply scrubcast.tfplan
```

Then copy `terraform.tfstate` somewhere outside the repo. It is gitignored and is the only record of what Terraform made.

First boot takes about 10 minutes (Docker install, image build). Progress is in `/var/log/scrubcast-setup.log` on the box.

## Get onto the box

Needs the Session Manager plugin: `winget install -e --id Amazon.SessionManagerPlugin`

```sh
aws ssm start-session --target <instance_id>        # shell, then: sudo -i
```

Metrics from your browser (leave this running, then open http://localhost:18081/actuator/prometheus):

```sh
terraform output -raw metrics_tunnel
```

Grafana dashboard (leave this running, then open http://localhost:3000):

```sh
terraform output -raw grafana_tunnel
```

## Deploy new code

Push to GitHub, then on the box:

```sh
sudo bash /opt/scrubcast/infra/server/deploy.sh
```

## Backups

A systemd timer runs `infra/server/backup.sh` at 08:00 UTC and streams a `pg_dump` to `s3://<bucket>/backups/`. S3 deletes them after 14 days.

```sh
systemctl list-timers scrubcast-backup.timer             # next run
sudo systemctl start scrubcast-backup.service             # run one now
journalctl -u scrubcast-backup.service -n 20              # last result
```

## Shut everything down

1. Download anything worth keeping from the bucket and take a final backup
2. Empty the bucket (`aws s3 rm s3://<bucket> --recursive`). Destroy refuses while it has objects, on purpose
3. `terraform destroy`
4. Check EC2 Global View shows nothing left, and next month's bill is $0
