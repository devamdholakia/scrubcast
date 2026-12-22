"""Starts the frozen database, the prediction service and the agent for an eval run, and stops them after"""

import os
import shutil
import subprocess
import sys
import time
import urllib.request
from contextlib import contextmanager
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ["docker", "compose", "--env-file", ".env", "-f", "infra/docker-compose.yml"]
DATABASE = "scrubcast_eval"
MODEL_PORT = 8090
AGENT_PORT = 8092
MIGRATIONS = ROOT / "ingestion-service/src/main/resources/db/migration"


def env_file():
    """Settings from .env, without overriding what is already set"""
    values = {}
    path = ROOT / ".env"
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    return {**values, **{k: v for k, v in os.environ.items() if k in values or k.startswith("LLM_")}}


def psql(sql):
    out = subprocess.run([*COMPOSE, "exec", "-T", "postgres", "psql", "-U", "scrubcast", "-d", DATABASE, "-At", "-c", sql],
                         cwd=ROOT, check=True, capture_output=True, text=True)
    return out.stdout.strip()


def restore(snapshot):
    run = lambda *args, **kw: subprocess.run([*COMPOSE, "exec", "-T", "postgres", *args], cwd=ROOT, check=True, **kw)
    run("psql", "-U", "scrubcast", "-d", "postgres", "-qc", f"DROP DATABASE IF EXISTS {DATABASE}",
        "-c", f"CREATE DATABASE {DATABASE}", capture_output=True)
    with open(snapshot, "rb") as dump:
        run("pg_restore", "-U", "scrubcast", "-d", DATABASE, "--no-owner", stdin=dump)
    # Migrations newer than the snapshot only add tables, so the frozen data stays the same
    have = int(psql("SELECT max(version::int) FROM flyway_schema_history"))
    for path in sorted(MIGRATIONS.glob("V*__*.sql"), key=lambda p: int(p.name[1:].split("__")[0])):
        if int(path.name[1:].split("__")[0]) > have:
            with open(path, "rb") as sql:
                done = subprocess.run([*COMPOSE, "exec", "-T", "postgres", "psql", "-U", "scrubcast", "-d", DATABASE,
                                       "-q", "-v", "ON_ERROR_STOP=1"], cwd=ROOT, stdin=sql, capture_output=True)
            if done.returncode != 0:
                sys.exit(f"{path.name} failed on the snapshot: {done.stderr.decode(errors='replace')}")


def wait_until_up(url, process, name, seconds=180):
    deadline = time.time() + seconds
    while time.time() < deadline:
        if process.poll() is not None:
            sys.exit(f"{name} stopped while starting, see its log in evals/results/logs")
        try:
            with urllib.request.urlopen(url, timeout=2):
                return
        except OSError:
            time.sleep(1)
    sys.exit(f"{name} did not start within {seconds} s")


def model_python():
    for candidate in (".venv/Scripts/python.exe", ".venv/bin/python"):
        if (ROOT / "model-service" / candidate).exists():
            return str(ROOT / "model-service" / candidate)
    return sys.executable


@contextmanager
def running(snapshot, fixed_time, settings, logs, scheduling=False):
    """Everything an eval needs, on ports that don't clash with a normal local run"""
    restore(snapshot)
    logs.mkdir(parents=True, exist_ok=True)
    jar = ROOT / "agent-service/build/libs/agent-service-0.0.1-SNAPSHOT.jar"
    gradle = ROOT / "agent-service" / ("gradlew.bat" if os.name == "nt" else "gradlew")
    build = subprocess.run([str(gradle), "-q", "bootJar"], cwd=ROOT / "agent-service", capture_output=True, text=True)
    if build.returncode != 0:
        sys.exit("Building agent-service failed:\n" + build.stdout + build.stderr)

    env = {**os.environ, **settings, "POSTGRES_DB": DATABASE, "FIXED_TIME": fixed_time, "LLM_CACHE": "false",
           "SCRUBCAST_SCHEDULING_ENABLED": str(scheduling).lower(), "AGENT_PORT": str(AGENT_PORT),
           "MODEL_SERVICE_URL": f"http://localhost:{MODEL_PORT}"}
    started = []
    try:
        model = subprocess.Popen([model_python(), "-m", "uvicorn", "app.main:app", "--port", str(MODEL_PORT)],
                                 cwd=ROOT / "model-service", env=env, stdout=open(logs / "model.log", "w"),
                                 stderr=subprocess.STDOUT)
        started.append(model)
        agent = subprocess.Popen([shutil.which("java") or "java", "-jar", str(jar)], cwd=ROOT, env=env,
                                 stdout=open(logs / "agent.log", "w"), stderr=subprocess.STDOUT)
        started.append(agent)
        wait_until_up(f"http://localhost:{MODEL_PORT}/model/info", model, "model")
        wait_until_up(f"http://localhost:{AGENT_PORT}/actuator/health", agent, "agent")
        yield f"http://localhost:{AGENT_PORT}"
    finally:
        for process in started:
            process.terminate()
            process.wait(timeout=30)
