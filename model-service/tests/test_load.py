from dataset.load import COLUMNS, load


class FakeConnection:
    """Records what would be sent to Postgres"""

    def __init__(self):
        self.sent = []

    def cursor(self):
        return self

    def execute(self, sql):
        self.sent.append(sql)

    def executemany(self, sql, rows):
        self.sent.append((sql, rows))

    def commit(self):
        self.sent.append("commit")


def test_replaces_the_table_with_every_row():
    db = FakeConnection()
    load(db, [dict.fromkeys(COLUMNS, n) | {"comment": "not loaded"} for n in (1, 2)])
    assert db.sent[0] == "DELETE FROM launch_attempt"
    sql, rows = db.sent[1]
    assert sql.count("%s") == len(COLUMNS)
    assert rows == [[1] * len(COLUMNS), [2] * len(COLUMNS)]
    assert db.sent[2] == "commit"
