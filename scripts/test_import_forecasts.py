import json
import subprocess
from datetime import datetime, timezone

import pytest

import import_forecasts as imp

NOW = datetime(2026, 12, 17, 21, 18, tzinfo=timezone.utc)


class FakeAws:
    """Records calls instead of talking to AWS"""

    def __init__(self, existing=(), fail_send=False):
        self.objects = set(existing)
        self.sent = []
        self.fail_send = fail_send

    def account_id(self):
        return "123456789012"

    def object_exists(self, bucket, key):
        return key in self.objects

    def upload(self, bucket, key, path):
        self.objects.add(key)

    def delete(self, bucket, key):
        self.objects.discard(key)

    def queue_url(self, name):
        return f"https://sqs.example/{name}"

    def send(self, queue_url, body):
        if self.fail_send:
            raise RuntimeError("sqs down")
        self.sent.append(json.loads(body))


@pytest.fixture
def downloads(tmp_path):
    (tmp_path / "Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf").write_bytes(b"%PDF-1 forecast")
    (tmp_path / "Atlas V Weather Briefing.pdf").write_bytes(b"%PDF-1 briefing")
    (tmp_path / "receipt.pdf").write_bytes(b"%PDF-1 not ours")
    (tmp_path / "Forecast notes.txt").write_text("not a pdf")
    return tmp_path


def test_finds_only_forecast_and_briefing_pdfs(downloads):
    names = [p.name for p in imp.find_pdfs(downloads)]
    assert names == ["Atlas V Weather Briefing.pdf", "Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf"]


def test_archives_new_pdf_and_sends_message(downloads):
    aws = FakeAws()
    path = downloads / "Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf"

    assert imp.import_pdf(path, aws, "bucket", "url", NOW) == "archived"

    sha = imp.sha256_of(path)
    assert aws.objects == {f"raw/forecasts/{sha}.pdf"}
    assert aws.sent == [{
        "sha256": sha,
        "s3Key": f"raw/forecasts/{sha}.pdf",
        "fileName": path.name,
        "source": "manual",
        "archivedAt": "2026-12-17T21:18:00Z",
    }]


def test_skips_pdf_already_in_s3(downloads):
    path = downloads / "Atlas V Weather Briefing.pdf"
    aws = FakeAws(existing={imp.s3_key(imp.sha256_of(path))})

    assert imp.import_pdf(path, aws, "bucket", "url", NOW) == "skipped"
    assert aws.sent == []


def test_failed_send_removes_the_upload_so_next_run_retries(downloads):
    aws = FakeAws(fail_send=True)
    path = downloads / "Atlas V Weather Briefing.pdf"

    with pytest.raises(RuntimeError):
        imp.import_pdf(path, aws, "bucket", "url", NOW)
    assert aws.objects == set()


def test_dry_run_uploads_nothing(downloads):
    aws = FakeAws()

    assert imp.main(["--dir", str(downloads), "--dry-run"], aws=aws) == 0
    assert aws.objects == set() and aws.sent == []


def test_main_uses_account_bucket_and_reports_failures(downloads, capsys):
    aws = FakeAws(fail_send=True)

    assert imp.main(["--dir", str(downloads)], aws=aws) == 1
    out = capsys.readouterr().out
    assert "scrubcast-raw-123456789012" in out
    assert "2 FAILED" in out


def test_head_object_404_means_missing():
    aws = imp.Aws(run=lambda args: subprocess.CompletedProcess(args, 254, "", "An error occurred (404) when calling the HeadObject operation: Not Found"))
    assert aws.object_exists("b", "k") is False


def test_head_object_other_errors_stop_the_import():
    aws = imp.Aws(run=lambda args: subprocess.CompletedProcess(args, 254, "", "An error occurred (403) Forbidden"))
    with pytest.raises(RuntimeError):
        aws.object_exists("b", "k")


def test_local_settings_point_at_localstack(tmp_path, monkeypatch):
    monkeypatch.setenv("AWS_PROFILE", "scrubcast")
    env_file = tmp_path / ".env"
    env_file.write_text("# LocalStack\nAWS_REGION=us-east-1\nAWS_ACCESS_KEY_ID=test\nAWS_SECRET_ACCESS_KEY=test\n"
                        "AWS_ENDPOINT_URL=http://localhost:4566\nS3_RAW_BUCKET=scrubcast-raw-local\n")

    env, bucket = imp.local_settings(env_file)

    assert bucket == "scrubcast-raw-local"
    assert env["AWS_ENDPOINT_URL"] == "http://localhost:4566"
    # A profile would send the import to the real account instead
    assert "AWS_PROFILE" not in env

