"""What a Fluree v5 policy can and cannot hide, for per-page visibility.
Model: a:Page with a:private true is visible only to identities listed by a:member
on the page. Blocks carry a:page. Policies are passed INLINE per request (nothing
security-related is stored in the content graph except the page's member list,
which this test keeps in a separate named graph to see whether that works).
"""
import http.client
import json
import sys
import time

HOST, PORT, BASE = "127.0.0.1", 58090, "/v1/fluree"
NS = "https://athens.example/ns/"
LEDGER = sys.argv[1]
L = f"{LEDGER}:main"
OUT = {}
c = http.client.HTTPConnection(HOST, PORT, timeout=60)


def req(method, path, body=None, ctype="application/json", headers=None):
    h = {"Content-Type": ctype, "Accept": "application/json"}
    h.update(headers or {})
    t0 = time.perf_counter()
    c.request(method, BASE + path, body=body, headers=h)
    r = c.getresponse()
    d = r.read()
    return r.status, d.decode(errors="replace"), round((time.perf_counter() - t0) * 1000, 2)


print(req("POST", "/create", json.dumps({"ledger": LEDGER})))
ctx = {"a": NS, "b": NS + "b/", "p": NS + "p/", "u": NS + "u/"}
data = {"@context": ctx, "@graph": [
    {"@id": "p:public", "@type": "a:Page", "a:title": "Public page"},
    {"@id": "p:secret", "@type": "a:Page", "a:title": "Secret plans", "a:private": True,
     "a:member": [{"@id": "u:alice"}]},
    {"@id": "b:pub1", "@type": "a:Block", "a:page": {"@id": "p:public"}, "a:string": "hello world"},
    {"@id": "b:sec1", "@type": "a:Block", "a:page": {"@id": "p:secret"},
     "a:string": "the secret text links to [[Public page]]", "a:refs": {"@id": "p:public"}},
    {"@id": "b:sec2", "@type": "a:Block", "a:page": {"@id": "p:secret"}, "a:parent": {"@id": "b:sec1"},
     "a:string": "nested secret"},
]}
OUT["insert"] = req("POST", f"/insert?ledger={L}", json.dumps(data))

# Policy set, inline. Blocks: visible if their page is not private, or identity is a member.
block_q = json.dumps({"where": [
    {"@id": "?$this", NS + "page": "?pg"},
    ["union",
     [["filter", "(not (bound ?x))"], ["optional", {"@id": "?pg", NS + "private": "?x"}]],
     [{"@id": "?pg", NS + "member": {"@id": "?$identity"}}]]]})
# simpler, two policies OR-ed: (1) page has no private flag  (2) identity is a member of the page
pol_public = {"@id": NS + "pol/block-public", "@type": "f:AccessPolicy", "f:action": [{"@id": "f:view"}, {"@id": "f:modify"}],
              "f:onClass": [{"@id": NS + "Block"}],
              "f:query": json.dumps({"where": [{"@id": "?$this", NS + "page": "?pg"},
                                               ["not-exists", {"@id": "?pg", NS + "private": True}]]})}
pol_member = {"@id": NS + "pol/block-member", "@type": "f:AccessPolicy", "f:action": [{"@id": "f:view"}, {"@id": "f:modify"}],
              "f:onClass": [{"@id": NS + "Block"}],
              "f:query": json.dumps({"where": [{"@id": "?$this", NS + "page": "?pg"},
                                               {"@id": "?pg", NS + "member": {"@id": "?$identity"}}]})}
pol_page_public = {"@id": NS + "pol/page-public", "@type": "f:AccessPolicy", "f:action": [{"@id": "f:view"}],
                   "f:onClass": [{"@id": NS + "Page"}],
                   "f:query": json.dumps({"where": [["not-exists", {"@id": "?$this", NS + "private": True}]]})}
pol_page_member = {"@id": NS + "pol/page-member", "@type": "f:AccessPolicy", "f:action": [{"@id": "f:view"}],
                   "f:onClass": [{"@id": NS + "Page"}],
                   "f:query": json.dumps({"where": [{"@id": "?$this", NS + "member": {"@id": "?$identity"}}]})}
POL = [pol_public, pol_member, pol_page_public, pol_page_member]


def q(select, where, identity, extra=None):
    body = {"@context": dict(ctx, f="https://ns.flur.ee/db#"), "select": select, "where": where,
            "opts": {"policy": POL, "policy-values": {"?$identity": {"@id": NS + "u/" + identity}}, "default-allow": False}}
    body.update(extra or {})
    s, d, ms = req("POST", f"/query/{L}", json.dumps(body))
    try:
        d = json.loads(d)
    except Exception:
        pass
    return {"status": s, "ms": ms, "result": d}


for who in ["alice", "bob"]:
    R = {}
    R["all_block_strings"] = q(["?b", "?s"], [{"@id": "?b", "a:string": "?s"}], who)
    R["page_titles"] = q(["?p", "?t"], [{"@id": "?p", "a:title": "?t"}], who)
    R["backlinks_to_public"] = q(["?b"], [{"@id": "?b", "a:refs": {"@id": "p:public"}}], who)
    R["count_blocks"] = q(["(count ?b)"], [{"@id": "?b", "@type": "a:Block"}], who)
    R["children_of_secret_block"] = q(["?c"], [{"@id": "?c", "a:parent": {"@id": "b:sec1"}}], who)
    R["direct_subject_lookup"] = q({"b:sec1": ["*"]}, [], who)
    R["members_of_secret"] = q(["?m"], [{"@id": "p:secret", "a:member": "?m"}], who)
    OUT[who] = R

# no policy at all (what the Athens server itself would see)
s, d, ms = req("POST", f"/query/{L}", json.dumps({"@context": ctx, "select": ["?b", "?s"], "where": [{"@id": "?b", "a:string": "?s"}]}))
OUT["root_all_block_strings"] = json.loads(d)

# commit contents via /show with policy headers (documented: headers carry policy for commit show)
hdr = lambda who: {"fluree-policy": json.dumps(POL), "fluree-policy-values": json.dumps({"?$identity": {"@id": NS + "u/" + who}}),
                   "fluree-default-allow": "false"}
for who in ["alice", "bob"]:
    s, d, ms = req("GET", f"/show/{L}?commit=t:1", headers=hdr(who))
    try:
        j = json.loads(d)
        OUT[f"show_as_{who}"] = {"status": s, "asserts": j.get("asserts"), "flakes_returned": len(j.get("flakes", [])),
                                 "subjects": sorted({f[0].split('/')[-1] for f in j.get("flakes", [])})}
    except Exception:
        OUT[f"show_as_{who}"] = {"status": s, "body": d[:300]}

# modify policy: bob tries to write into a secret block and a public block
def upd(who, block, text):
    body = {"@context": ctx, "where": [{"@id": block, "a:string": "?o"}], "delete": [{"@id": block, "a:string": "?o"}],
            "insert": [{"@id": block, "a:string": text}],
            "opts": {"policy": POL, "policy-values": {"?$identity": {"@id": NS + "u/" + who}}, "default-allow": False}}
    s, d, ms = req("POST", f"/update?ledger={L}", json.dumps(body))
    return {"status": s, "ms": ms, "body": d[:260]}


OUT["bob_writes_secret"] = upd("bob", "b:sec1", "bob was here")
OUT["bob_writes_public"] = upd("bob", "b:pub1", "bob edits public")
OUT["alice_writes_secret"] = upd("alice", "b:sec1", "alice edits secret, still links [[Public page]]")
# bob creates a block claiming to be on the secret page (blind write)
body = {"@context": ctx, "insert": [{"@id": "b:bobnew", "@type": "a:Block", "a:page": {"@id": "p:secret"}, "a:string": "planted"}],
        "opts": {"policy": POL, "policy-values": {"?$identity": {"@id": NS + "u/bob"}}, "default-allow": False}}
s, d, ms = req("POST", f"/update?ledger={L}", json.dumps(body))
OUT["bob_creates_block_on_secret_page"] = {"status": s, "body": d[:260]}
s, d, ms = req("POST", f"/query/{L}", json.dumps({"@context": ctx, "select": ["?b", "?s"], "where": [{"@id": "?b", "a:string": "?s"}]}))
OUT["root_after_writes"] = json.loads(d)

# policy overhead: same query with and without policy, 50 reps
def bench(with_pol):
    ts = []
    for _ in range(50):
        body = {"@context": ctx, "select": ["?b", "?s"], "where": [{"@id": "?b", "a:string": "?s"}]}
        if with_pol:
            body["opts"] = {"policy": POL, "policy-values": {"?$identity": {"@id": NS + "u/alice"}}, "default-allow": False}
        s, d, ms = req("POST", f"/query/{L}", json.dumps(body))
        ts.append(ms)
    ts.sort()
    return ts[25]


OUT["tiny_query_median_ms_no_policy"] = bench(False)
OUT["tiny_query_median_ms_with_policy"] = bench(True)
json.dump(OUT, open(sys.argv[2], "w"), indent=1)
print(json.dumps(OUT, indent=1)[:9000])
