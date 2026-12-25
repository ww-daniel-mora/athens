"""Baseline (option 4): an ordered op log in SQLite. Append latency with real fsync,
range read for resume, and snapshot-free 'changes since seq' fetch."""
import json, os, sqlite3, sys, time, uuid
p = sys.argv[1]
os.makedirs(os.path.dirname(p), exist_ok=True)
out = {}
for mode in ["FULL", "NORMAL"]:
    f = p + mode
    if os.path.exists(f): os.remove(f)
    db = sqlite3.connect(f, isolation_level=None)
    db.execute("PRAGMA journal_mode=WAL"); db.execute(f"PRAGMA synchronous={mode}")
    db.execute("CREATE TABLE op_log(seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE NOT NULL, actor TEXT, ts INTEGER, op TEXT NOT NULL)")
    op = json.dumps({"op/type": "block/save", "op/args": {"block/uid": "abc123xyz", "block/string": "x" * 200}})
    lat = []
    for i in range(2000):
        t0 = time.perf_counter()
        db.execute("BEGIN IMMEDIATE"); db.execute("INSERT INTO op_log(id,actor,ts,op) VALUES(?,?,?,?)", (str(uuid.uuid4()), "u1", i, op)); db.execute("COMMIT")
        lat.append((time.perf_counter() - t0) * 1000)
    lat.sort()
    t0 = time.perf_counter(); rows = db.execute("SELECT seq,id,op FROM op_log WHERE seq > ? ORDER BY seq", (1000,)).fetchall(); rd = (time.perf_counter() - t0) * 1000
    out[f"synchronous={mode}"] = {"append_p50_ms": round(lat[1000], 3), "append_p95_ms": round(lat[1900], 3), "append_max_ms": round(lat[-1], 2),
                                  "appends_per_s": round(2000 / (sum(lat) / 1000)), "read_1000_since_seq_ms": round(rd, 2), "rows": len(rows),
                                  "file_kb": os.path.getsize(f) // 1024}
    db.close()
print(json.dumps(out, indent=1)); json.dump(out, open(sys.argv[2], "w"), indent=1)
