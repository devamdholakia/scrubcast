"""Archive 45th WS forecast PDFs from a local folder to S3 and queue them for recording

Run on the owner's PC after downloading forecasts by hand (the 45 WS site blocks bots).
Uses the AWS CLI, so `aws login` first. No Python packages needed.

    python scripts/import_forecasts.py            # reads ~/Downloads
    python scripts/import_forecasts.py --dry-run  # shows what it would do

Each PDF goes to s3://<bucket>/raw/forecasts/<sha256>.pdf. A PDF already there is skipped,
so running it again is safe. After an upload it sends a message on forecast-pdfs, and the
server records the PDF in weather_forecast.
"""

import argparse
import hashlib
import json
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import quote

NAME_MARKERS = ("forecast", "weather briefing")


def find_pdfs(folder):
    return sorted(
        p for p in Path(folder).iterdir()
        if p.is_file() and p.suffix.lower() == ".pdf" and any(m in p.name.lower() for m in NAME_MARKERS)
    )


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            digest.update(chunk)
    return digest.hexdigest()


def s3_key(sha256):
    return f"raw/forecasts/{sha256}.pdf"


def run_cli(args):
    return subprocess.run(["aws", *args], capture_output=True, text=True)


class Aws:
    """The few AWS CLI calls the import needs. Tests pass a fake runner"""

    def __init__(self, run=run_cli):
        self.run = run

    def _ok(self, args):
        result = self.run(args)
        if result.returncode != 0:
            raise RuntimeError(f"aws {' '.join(args[:2])} failed: {result.stderr.strip()}")
        return result.stdout

    def account_id(self):
        return self._ok(["sts", "get-caller-identity", "--query", "Account", "--output", "text"]).strip()

    def object_exists(self, bucket, key):
        result = self.run(["s3api", "head-object", "--bucket", bucket, "--key", key])
        if result.returncode == 0:
            return True
        if "404" in result.stderr or "Not Found" in result.stderr:
            return False
        raise RuntimeError(f"could not check s3://{bucket}/{key}: {result.stderr.strip()}")

    def upload(self, bucket, key, path):
        self._ok([
            "s3api", "put-object", "--bucket", bucket, "--key", key, "--body", str(path),
            "--content-type", "application/pdf",
            "--metadata", f"original-name={quote(path.name)},source=manual",
        ])

    def delete(self, bucket, key):
        self._ok(["s3api", "delete-object", "--bucket", bucket, "--key", key])

    def queue_url(self, name):
        return self._ok(["sqs", "get-queue-url", "--queue-name", name, "--query", "QueueUrl", "--output", "text"]).strip()

    def send(self, queue_url, body):
        self._ok(["sqs", "send-message", "--queue-url", queue_url, "--message-body", body])


def import_pdf(path, aws, bucket, queue_url, now, dry_run=False):
    sha = sha256_of(path)
    key = s3_key(sha)
    if aws.object_exists(bucket, key):
        return "skipped"
    if dry_run:
        return "would archive"

    aws.upload(bucket, key, path)
    message = json.dumps({
        "sha256": sha,
        "s3Key": key,
        "fileName": path.name,
        "source": "manual",
        "archivedAt": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
    })
    try:
        aws.send(queue_url, message)
    except Exception:
        # Without the message the server never records it, so undo the upload and let the next run retry
        aws.delete(bucket, key)
        raise
    return "archived"


def main(argv=None, aws=None):
    parser = argparse.ArgumentParser(description="Archive downloaded 45th WS forecast PDFs to S3")
    parser.add_argument("--dir", default=str(Path.home() / "Downloads"), help="folder to scan (default ~/Downloads)")
    parser.add_argument("--bucket", help="default scrubcast-raw-<account id>")
    parser.add_argument("--queue", default="forecast-pdfs")
    parser.add_argument("--dry-run", action="store_true", help="check S3 but upload and send nothing")
    args = parser.parse_args(argv)

    aws = aws or Aws()
    pdfs = find_pdfs(args.dir)
    if not pdfs:
        print(f"No forecast PDFs in {args.dir}")
        return 0

    bucket = args.bucket or f"scrubcast-raw-{aws.account_id()}"
    queue_url = None if args.dry_run else aws.queue_url(args.queue)
    now = datetime.now(timezone.utc)

    counts, failed = {}, 0
    for path in pdfs:
        try:
            outcome = import_pdf(path, aws, bucket, queue_url, now, args.dry_run)
        except Exception as e:
            outcome, failed = f"FAILED: {e}", failed + 1
        counts[outcome.split(":")[0]] = counts.get(outcome.split(":")[0], 0) + 1
        print(f"{outcome:14} {path.name}")

    print("\n" + ", ".join(f"{n} {k}" for k, n in counts.items()) + f" (bucket {bucket})")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
