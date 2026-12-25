"""Load an Athens-shaped synthetic graph into Fluree v5 and time queries.
Usage: spike_graph.py <ledger> <data_dir> <out.json> [fulltext]
"""
import glob
import http.client
import json
import os
import socket
import subprocess
import sys
import time

HOST, PORT, BASE = "127.0.0.1", 58090, "/v1/fluree"
NS = "https://athens.example/ns/"
LEDGER, DATA, OUTF = sys.argv[1], sys.argv[2], sys.argv[3]
FULLTEXT = len(sys.argv) > 4
L = f"{LEDGER}:main"
OUT = {"ledger": L}
PID = int(open(os.path.join(os.path.dirname(__file__), "..", "run", "server.pid")).read())


def conn():
    c = http.client.HTTPConnection(HOST, PORT, timeout=600)
    c.connect()
    c.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    return c


def req(c, method, path, body=None, ctype="application/json", accept="application/json"):
    t0 = time.perf_counter()
    c.request(method, BASE + path, body=body, headers={"Content-Type": ctype, "Accept": accept})
    r = c.getresponse()
    data = r.read()
    return r.status, data, (time.perf_counter() - t0) * 1000


def rss_mb():
    return int(open(f"/proc/{PID}/status").read().split("VmRSS:")[1].split()[0]) // 1024


def du_mb(path):
    return int(subprocess.run(["du", "-sm", path], capture_output=True, text=True).stdout.split()[0])


PFX = f"PREFIX a: <{NS}> PREFIX b: <{NS}b/> PREFIX p: <{NS}p/> "


def sparql(c, q, reps=7, label=None):
    times, n, size = [], None, 0
    status = None
    for _ in range(reps):
        s, d, ms = req(c, "POST", f"/query/{L}", PFX + q, "application/sparql-query",
                       "application/sparql-results+json")
        status = s
        if s != 200:
            return {"status": s, "error": d[:300].decode(errors="replace")}
        times.append(ms)
        size = len(d)
        try:
            n = len(json.loads(d)["results"]["bindings"])
        except Exception:
            n = None
    times.sort()
    return {"rows": n, "bytes": size, "first_ms": None, "min_ms": round(times[0], 2),
            "median_ms": round(times[len(times) // 2], 2), "max_ms": round(times[-1], 2)}


c = conn()
s, d, _ = req(c, "POST", "/create", json.dumps({"ledger": LEDGER}))
print("create", s, d[:100])
if FULLTEXT:
    cfg = {"@context": {"f": "https://ns.flur.ee/db#", "a": NS},
           "@graph": [{"@id": f"urn:fluree:{L}:config:ledger", "@type": "f:LedgerConfig",
                       "@graph": f"urn:fluree:{L}#config",
                       "f:fullTextDefaults": {"@type": "f:FullTextDefaults", "f:defaultLanguage": "en",
                                              "f:property": [{"@type": "f:FullTextProperty",
                                                              "f:target": {"@id": "a:string"}}]}}]}
    s, d, ms = req(c, "POST", f"/insert?ledger={L}", json.dumps(cfg))
    OUT["fulltext_config"] = {"status": s, "resp": d[:200].decode()}

files = sorted(glob.glob(os.path.join(DATA, "chunk-*.ttl")))
rss0 = rss_mb()
t0 = time.perf_counter()
per = []
total_bytes = 0
for f in files:
    body = open(f, "rb").read()
    total_bytes += len(body)
    s, d, ms = req(c, "POST", f"/insert?ledger={L}", body, "text/turtle")
    if s != 200:
        print("LOAD FAIL", s, d[:400])
        OUT["load_error"] = {"status": s, "body": d[:400].decode(errors="replace"), "file": f}
        break
    per.append(round(ms))
load_s = time.perf_counter() - t0
s, d, _ = req(c, "GET", f"/info/{L}")
info = json.loads(d)
OUT["load"] = {"files": len(files), "turtle_mb": round(total_bytes / 1e6, 1), "seconds": round(load_s, 1),
               "per_chunk_ms": per[:40], "flakes": info["ledger"]["flakes"], "t": info["ledger"]["t"],
               "index_t_right_after": info["ledger"]["index-t"], "rss_before_mb": rss0, "rss_after_mb": rss_mb()}
print(json.dumps(OUT["load"]))

# wait for background indexing to catch up (max 180 s), record how long
t0 = time.perf_counter()
while time.perf_counter() - t0 < 180:
    s, d, _ = req(c, "GET", f"/info/{L}")
    li = json.loads(d)["ledger"]
    if li["index-t"] >= li["t"]:
        break
    time.sleep(1)
OUT["index_catch_up_s"] = round(time.perf_counter() - t0, 1)
OUT["index_t"] = li["index-t"]
OUT["rss_after_index_mb"] = rss_mb()
OUT["disk_mb"] = du_mb(os.path.join(os.path.dirname(__file__), "..", "run", ".fluree", "storage", LEDGER))

Q = {}
Q["count_blocks"] = sparql(c, "SELECT (COUNT(?b) AS ?n) WHERE { ?b a a:Block }")
Q["backlinks_page"] = sparql(c, "SELECT ?b ?s WHERE { ?b a:refs p:pg7 ; a:string ?s }")
Q["backlinks_with_parent_page"] = sparql(
    c, "SELECT ?b ?s ?pg ?t WHERE { ?b a:refs p:pg7 ; a:string ?s ; a:page ?pg . ?pg a:title ?t }")
Q["page_tree_one_page"] = sparql(
    c, "SELECT ?b ?parent ?o ?s WHERE { ?b a:page p:pg7 . ?b a:string ?s . OPTIONAL { ?b a:parent ?parent ; a:order ?o } }")
Q["typed_property_query_status_todo"] = sparql(
    c, 'SELECT ?b ?s WHERE { ?b a:type p:Task ; a:string ?s . ?pb a:propOf ?b ; a:key p:status ; a:string "todo" }')
Q["typed_query_sorted_by_priority"] = sparql(
    c, 'SELECT ?b ?s ?prio WHERE { ?b a:type p:Task ; a:string ?s . ?pb a:propOf ?b ; a:key p:status ; a:string "todo" . '
       '?pp a:propOf ?b ; a:key p:priority ; a:string ?prio } ORDER BY ?prio LIMIT 100')
Q["typed_group_count_by_status"] = sparql(
    c, 'SELECT ?st (COUNT(?b) AS ?n) WHERE { ?b a:type p:Task . ?pb a:propOf ?b ; a:key p:status ; a:string ?st } GROUP BY ?st')
Q["substring_search_contains"] = sparql(
    c, 'SELECT ?b ?s WHERE { ?b a:string ?s . FILTER(CONTAINS(?s, "latency stream sync")) } LIMIT 20', reps=3)
Q["title_prefix_search"] = sparql(
    c, 'SELECT ?p ?t WHERE { ?p a a:Page ; a:title ?t . FILTER(STRSTARTS(?t, "Page 12")) } LIMIT 20', reps=3)
if FULLTEXT:
    Q["fulltext_bm25_top20"] = sparql(
        c, 'SELECT ?b ?s ?score WHERE { ?b a:string ?s . BIND(fulltext(?s, "latency stream sync") AS ?score) '
           'FILTER(?score > 0) } ORDER BY DESC(?score) LIMIT 20', reps=3)
Q["block_by_uid_all_props"] = sparql(c, "SELECT ?p ?o WHERE { <%sb/%s> ?p ?o }" % (NS, "nonexistent"))
Q["graph_view_page_to_page_edges"] = sparql(
    c, "SELECT DISTINCT ?from ?to WHERE { ?b a:refs ?to ; a:page ?from . ?to a a:Page }", reps=3)
OUT["queries"] = Q
for k, v in Q.items():
    print(k, v)

# The "boot dump" equivalent: every triple of the default graph, one request
t0 = time.perf_counter()
s, d, ms = req(c, "POST", f"/query/{L}", "SELECT ?s ?p ?o WHERE { ?s ?p ?o }", "application/sparql-query",
               "application/sparql-results+json")
OUT["full_dump_sparql_json"] = {"status": s, "mb": round(len(d) / 1e6, 1), "ms": round(ms)}
del d
s, d, ms = req(c, "POST", f"/export/{L}", json.dumps({"format": "nquads"}))
OUT["export_endpoint"] = {"status": s, "mb": round(len(d) / 1e6, 2), "ms": round(ms), "head": d[:160].decode(errors="replace")}
print(OUT["full_dump_sparql_json"], OUT["export_endpoint"])

# write latency on the loaded ledger (does commit latency depend on graph size?)
lat = []
for i in range(200):
    q = (f'DELETE {{ <{NS}b/zz{i % 5}> <{NS}string> ?o }} INSERT {{ <{NS}b/zz{i % 5}> <{NS}string> "edit {i}" }} '
         f'WHERE {{ OPTIONAL {{ <{NS}b/zz{i % 5}> <{NS}string> ?o }} }}')
    s, d, ms = req(c, "POST", f"/update?ledger={L}", q, "application/sparql-update")
    assert s == 200, d
    lat.append(ms)
lat.sort()
OUT["block_save_on_loaded_ledger_ms"] = {"p50": round(lat[100], 2), "p95": round(lat[190], 2), "max": round(lat[-1], 2)}
# query right after writes (novelty overlay path)
OUT["backlinks_after_200_unindexed_commits"] = sparql(c, "SELECT ?b ?s WHERE { ?b a:refs p:pg7 ; a:string ?s }")
OUT["rss_end_mb"] = rss_mb()
print(OUT["block_save_on_loaded_ledger_ms"], OUT["rss_end_mb"])
json.dump(OUT, open(OUTF, "w"), indent=1)
