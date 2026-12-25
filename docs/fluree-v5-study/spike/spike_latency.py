"""Commit latency, typing-burst throughput, and how a reader learns of a commit.
Fluree v5.0.3 on 127.0.0.1:58090, file storage. Python http.client keep-alive.
"""
import http.client
import json
import socket
import statistics as st
import threading
import time
import sys

HOST, PORT = "127.0.0.1", 58090
BASE = "/v1/fluree"
NS = "https://athens.example/ns/"
LEDGER = sys.argv[1] if len(sys.argv) > 1 else "lat2"
OUT = {}


def conn():
    c = http.client.HTTPConnection(HOST, PORT, timeout=60)
    c.connect()
    c.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    return c


def req(c, method, path, body=None, ctype="application/json", headers=None):
    h = {"Content-Type": ctype, "Accept": "application/json"}
    if headers:
        h.update(headers)
    t0 = time.perf_counter()
    c.request(method, BASE + path, body=body, headers=h)
    r = c.getresponse()
    data = r.read()
    return r.status, data, (time.perf_counter() - t0) * 1000


def pct(xs):
    xs = sorted(xs)
    q = lambda p: xs[min(len(xs) - 1, int(p * len(xs)))]
    return {"n": len(xs), "p50": round(q(.5), 2), "p95": round(q(.95), 2), "p99": round(q(.99), 2),
            "max": round(xs[-1], 2), "mean": round(st.mean(xs), 2)}


c = conn()
s, d, _ = req(c, "POST", "/create", json.dumps({"ledger": LEDGER}))
print("create", s, d[:120])
L = f"{LEDGER}:main"

# seed 200 blocks with 120-char strings
seed = "".join(
    f'<{NS}b/s{i}> a <{NS}Block> ; <{NS}string> "{"x" * 120}" ; <{NS}parent> <{NS}p/pg0> ; <{NS}order> "a{i:04d}" .\n'
    for i in range(200))
s, d, ms = req(c, "POST", f"/insert?ledger={L}", seed, "text/turtle")
print("seed", s, d[:200], round(ms, 1))

# 1. one-triple INSERT DATA
lat = []
for i in range(300):
    q = f'INSERT DATA {{ <{NS}b/one{i}> <{NS}open> true }}'
    s, d, ms = req(c, "POST", f"/update?ledger={L}", q, "application/sparql-update")
    assert s == 200, d
    lat.append(ms)
OUT["one_triple_insert_ms"] = pct(lat)

# 2. block save: replace the string of an existing block (delete old, insert new) = what :block/save is
lat = []
for i in range(300):
    b = f"<{NS}b/s{i % 200}>"
    new = ("typing some text into a block " * 5)[: 60 + (i % 90)] + str(i)
    q = f'DELETE {{ {b} <{NS}string> ?o }} INSERT {{ {b} <{NS}string> "{new}" }} WHERE {{ OPTIONAL {{ {b} <{NS}string> ?o }} }}'
    s, d, ms = req(c, "POST", f"/update?ledger={L}", q, "application/sparql-update")
    assert s == 200, d
    lat.append(ms)
OUT["block_save_ms"] = pct(lat)
OUT["block_save_receipt_example"] = json.loads(d)

# 2b. same via JSON-LD where/delete/insert
lat = []
for i in range(200):
    b = f"{NS}b/s{i % 200}"
    doc = {"where": [{"@id": b, f"{NS}string": "?o"}], "delete": [{"@id": b, f"{NS}string": "?o"}],
           "insert": [{"@id": b, f"{NS}string": "jsonld save %d" % i}]}
    s, d, ms = req(c, "POST", f"/update?ledger={L}", json.dumps(doc))
    assert s == 200, d
    lat.append(ms)
OUT["block_save_jsonld_ms"] = pct(lat)

# 2c. composite-sized transaction: new block + move (reorder) + save, ~12 triples
lat = []
for i in range(200):
    nb = f"<{NS}b/n{i}>"
    q = (f'INSERT DATA {{ {nb} a <{NS}Block> ; <{NS}string> "" ; <{NS}open> true ; <{NS}parent> <{NS}b/s{i % 200}> ; '
         f'<{NS}order> "a0" ; <{NS}page> <{NS}p/pg0> ; <{NS}createdBy> "uid-1" ; <{NS}refs> <{NS}p/pg1> , <{NS}p/pg2> }}')
    s, d, ms = req(c, "POST", f"/update?ledger={L}", q, "application/sparql-update")
    assert s == 200, d
    lat.append(ms)
OUT["block_new_10_triples_ms"] = pct(lat)

# 3. typing burst: 1000 sequential saves on one block, as fast as the server acks
t0 = time.perf_counter()
N = 1000
b = f"<{NS}b/s1>"
for i in range(N):
    q = f'DELETE {{ {b} <{NS}string> ?o }} INSERT {{ {b} <{NS}string> "burst {"k" * (i % 80)}" }} WHERE {{ OPTIONAL {{ {b} <{NS}string> ?o }} }}'
    s, d, ms = req(c, "POST", f"/update?ledger={L}", q, "application/sparql-update")
    assert s == 200, d
el = time.perf_counter() - t0
OUT["burst_sequential"] = {"n": N, "seconds": round(el, 3), "commits_per_s": round(N / el, 1)}

# 3b. 8 concurrent writers, 150 saves each, different blocks
def writer(k, res):
    cc = conn()
    ls = []
    for i in range(150):
        bb = f"<{NS}b/s{10 + k}>"
        q = f'DELETE {{ {bb} <{NS}string> ?o }} INSERT {{ {bb} <{NS}string> "w{k} {i}" }} WHERE {{ OPTIONAL {{ {bb} <{NS}string> ?o }} }}'
        s, d, ms = req(cc, "POST", f"/update?ledger={L}", q, "application/sparql-update")
        ls.append((s, ms))
    res[k] = ls


res = {}
ths = [threading.Thread(target=writer, args=(k, res)) for k in range(8)]
t0 = time.perf_counter()
[t.start() for t in ths]
[t.join() for t in ths]
el = time.perf_counter() - t0
allms = [ms for v in res.values() for (s, ms) in v if s == 200]
fails = [s for v in res.values() for (s, ms) in v if s != 200]
OUT["burst_8_writers"] = {"commits": len(allms), "failed": len(fails), "fail_codes": sorted(set(fails)),
                          "seconds": round(el, 3), "commits_per_s": round(len(allms) / el, 1), "latency_ms": pct(allms)}

# 4. How a reader learns of a commit: SSE /events, then /show for contents
events = []
ready = threading.Event()


def sse():
    cc = http.client.HTTPConnection(HOST, PORT, timeout=30)
    cc.request("GET", BASE + f"/events?ledger={L}", headers={"Accept": "text/event-stream"})
    r = cc.getresponse()
    ev = {}
    while True:
        line = r.fp.readline()
        if not line:
            break
        line = line.decode().rstrip("\n")
        if line.startswith("event:"):
            ev["event"] = line[6:].strip()
        elif line.startswith("data:"):
            ev["data"] = line[5:].strip()
        elif line == "":
            if ev:
                ev["at"] = time.perf_counter()
                events.append(ev)
                if ev.get("event") == "snapshot-complete":
                    ready.set()
                ev = {}
        if len(events) > 80:
            break


th = threading.Thread(target=sse, daemon=True)
th.start()
ready.wait(10)
OUT["sse_snapshot_events"] = [dict(event=e["event"], data=e.get("data", "")[:600]) for e in events]
n0 = len(events)
deltas, show_ms, show_sizes = [], [], []
for i in range(50):
    q = f'DELETE {{ {b} <{NS}string> ?o }} INSERT {{ {b} <{NS}string> "sse {i}" }} WHERE {{ OPTIONAL {{ {b} <{NS}string> ?o }} }}'
    t_send = time.perf_counter()
    s, d, ms = req(c, "POST", f"/update?ledger={L}", q, "application/sparql-update")
    t_ack = time.perf_counter()
    t = json.loads(d)["t"]
    # wait for the event that carries commit_t == t
    deadline = time.time() + 3
    got = None
    while time.time() < deadline and got is None:
        for e in events[n0:]:
            try:
                rec = json.loads(e["data"])
            except Exception:
                continue
            ct = (rec.get("record") or {}).get("commit_t")
            if ct == t:
                got = e
                break
        if got is None:
            time.sleep(0.0005)
    if got:
        deltas.append((got["at"] - t_send) * 1000)
    s, d2, ms2 = req(c, "GET", f"/show/{L}?commit=t:{t}")
    show_ms.append(ms2)
    show_sizes.append(len(d2))
    time.sleep(0.01)
OUT["sse_event_after_send_ms"] = pct(deltas) if deltas else "no events matched"
OUT["sse_live_event_example"] = events[-1].get("data", "")[:900] if events else None
OUT["show_commit_ms"] = pct(show_ms)
OUT["show_commit_bytes"] = pct(show_sizes)
OUT["show_commit_example"] = json.loads(d2)

# 4b. catch-up: reader was at t0, head is t0+50: fetch 50 commits one by one (only documented way w/o storage scope)
s, d, _ = req(c, "GET", f"/info/{L}")
head = json.loads(d)["ledger"]["t"]
t0 = time.perf_counter()
for t in range(head - 49, head + 1):
    req(c, "GET", f"/show/{L}?commit=t:{t}")
OUT["catch_up_50_commits_via_show_ms"] = round((time.perf_counter() - t0) * 1000, 1)
# history query alternative: one call for a t range
hq = {"from": {"@id": L, "t": {"from": head - 49, "to": head}} if False else f"{L}",
      "select": ["?s", "?p", "?o"], "where": [{"@id": "?s", "?p": "?o"}], "limit": 5}
OUT["head_t"] = head
OUT["info_after"] = json.loads(d)["ledger"]

json.dump(OUT, open(sys.argv[2] if len(sys.argv) > 2 else "/dev/stdout", "w"), indent=1)
print(json.dumps({k: v for k, v in OUT.items() if "example" not in k and "snapshot" not in k and k != "info_after"}, indent=1))
