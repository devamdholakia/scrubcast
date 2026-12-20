"""Copy the Florida attempts into Postgres for the agent's history tool

    python -m dataset.load

Reads the same POSTGRES_* variables as the services. Run dataset.report first. The table is
replaced in one transaction, so running it again is safe
"""

import os
from contextlib import closing

import pg8000.dbapi
import pyarrow.parquet as pq

from dataset.export import OUT

COLUMNS = ["launch_id", "at", "name", "site", "pad", "provider", "rocket", "kind", "reason", "reason_source", "pov_pct"]


def load(connection, rows):
    cursor = connection.cursor()
    cursor.execute("DELETE FROM launch_attempt")
    cursor.executemany(
        f"INSERT INTO launch_attempt ({', '.join(COLUMNS)}) VALUES ({', '.join(['%s'] * len(COLUMNS))})",
        [[row[c] for c in COLUMNS] for row in rows])
    connection.commit()


if __name__ == "__main__":
    attempts = pq.read_table(OUT, columns=COLUMNS).to_pylist()
    env = os.environ.get
    with closing(pg8000.dbapi.connect(
            host=env("POSTGRES_HOST", "localhost"), port=int(env("POSTGRES_PORT", "5432")),
            database=env("POSTGRES_DB", "scrubcast"), user=env("POSTGRES_USER", "scrubcast"),
            password=env("POSTGRES_PASSWORD", "scrubcast"))) as db:
        load(db, attempts)
    print(f"loaded {len(attempts)} attempts")
