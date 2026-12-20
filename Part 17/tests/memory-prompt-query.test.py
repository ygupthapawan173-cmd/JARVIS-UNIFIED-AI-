"""Run the actual Room DAO SQL against synthetic SQLite data; no Android device required."""
import pathlib
import re
import sqlite3

dao = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/java/com/jarvis/assistant/data/memory/MemoryDao.kt"
source = dao.read_text(encoding="utf-8")
def query(name):
    match = re.search(r'@Query\("([^"]+)"\)\s+suspend fun ' + name + r'\(', source)
    assert match, f"missing DAO query {name}"
    return match.group(1)

old_sql = query("getAllMemories")
new_sql = query("getPromptMemories")
db = sqlite3.connect(":memory:")
db.execute('CREATE TABLE memories (id INTEGER PRIMARY KEY, category TEXT NOT NULL, "key" TEXT NOT NULL, "value" TEXT NOT NULL, rawText TEXT NOT NULL, timestamp INTEGER NOT NULL)')
for size in (0, 1, 39, 40, 41, 1000, 10000):
    db.execute('DELETE FROM memories')
    db.executemany('INSERT INTO memories VALUES (?, ?, ?, ?, ?, ?)', (
        (i, "Notes" if i % 2 else "Personal", "k" * 30, "v" * 256, f"తెలుగు memo {i} 😀", i)
        for i in range(1, size + 1)
    ))
    old = db.execute(old_sql).fetchall()
    cursor = db.execute(new_sql)
    assert [d[0] for d in cursor.description] == ["category", "rawText"]
    bounded = cursor.fetchall()
    assert bounded == [(row[1], row[4]) for row in old[:40]], size
    assert len(bounded) == min(40, size)
    assert db.execute('SELECT COUNT(*) FROM memories').fetchone()[0] == size
    print(f"{size} rows: old result {len(old)}, bounded result {len(bounded)}, prompt contents identical")
db.close()
print("PASS: actual DAO queries, 7 synthetic database sizes; no stored memories changed.")
