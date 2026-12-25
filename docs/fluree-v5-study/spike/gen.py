"""Synthetic Athens-shaped graph generator (no real data is read).

Shape mirrors athens.common-db schema: pages (node/title), blocks (block/uid,
block/string, block/open, order, parent), block refs to pages ([[link]]),
block refs to blocks (((uid))), property blocks (property-of + key page),
typed blocks (entity/type property + status/priority properties) and query
blocks. Emitted as Turtle for Fluree /insert, in chunks.

Usage: gen.py <n_blocks> <out_dir> [chunk_blocks]
"""
import os
import random
import sys

NS = "https://athens.example/ns/"
WORDS = ("graph block page link note idea task draft review plan meeting query "
         "outline daily project reading design system latency stream sync merge "
         "commit index policy agent type property status people search").split()
STATUS = ["todo", "doing", "blocked", "done"]
PRIO = ["low", "medium", "high"]
ALPH = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"


def uid(i):
    # 9-char uid like Athens' gen-block-uid
    r = random.Random(i * 2654435761 % 2**32)
    return "".join(r.choice(ALPH) for _ in range(9))


def order_key(i):
    # fixed-width base62 fractional-index-like key
    s = ""
    for _ in range(3):
        s = ALPH[i % 62] + s
        i //= 62
    return "a" + s


def esc(s):
    return s.replace("\\", "\\\\").replace('"', '\\"')


def gen(n_blocks, out_dir, chunk=20000, seed=7):
    rnd = random.Random(seed)
    os.makedirs(out_dir, exist_ok=True)
    n_pages = max(20, n_blocks // 25)          # ~25 blocks per page
    prefix = (f"@prefix a: <{NS}> .\n@prefix b: <{NS}b/> .\n@prefix p: <{NS}p/> .\n"
              "@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .\n")
    files = []
    buf = [prefix]
    nfile = 0
    count_in_chunk = 0

    def flush():
        nonlocal buf, nfile, count_in_chunk
        if count_in_chunk == 0:
            return
        fn = os.path.join(out_dir, f"chunk-{nfile:04d}.ttl")
        with open(fn, "w") as f:
            f.write("".join(buf))
        files.append(fn)
        nfile += 1
        buf = [prefix]
        count_in_chunk = 0

    # system pages used as property keys / types
    for key in ["entity-type", "status", "priority", "Task", "athens-query-select"]:
        buf.append(f'p:{key} a a:Page ; a:title "{key}" .\n')
    for i in range(n_pages):
        buf.append(f'p:pg{i} a a:Page ; a:title "Page {i} {rnd.choice(WORDS)}" .\n')

    made = 0
    page = 0
    stack = []  # (uid, depth) candidates for parent within current page
    per_page = 0
    sib_counter = {}
    manifest = {"blocks": 0, "typed": 0, "props": 0, "refs": 0, "block_refs": 0, "queries": 0}
    while made < n_blocks:
        if per_page >= 25 or not stack:
            page = (page + 1) % n_pages if made else 0
            stack = []
            per_page = 0
        u = uid(made)
        if stack and rnd.random() < 0.6:
            parent_uid, depth = rnd.choice(stack[-6:])
            parent = f"b:{parent_uid}"
        else:
            parent, depth = f"p:pg{page}", -1
        k = sib_counter.get(parent, 0)
        sib_counter[parent] = k + 1
        nwords = rnd.choice([3, 6, 9, 14, 30])
        text = " ".join(rnd.choice(WORDS) for _ in range(nwords))
        triples = [f'a a:Block', f'a:page p:pg{page}', f'a:parent {parent}',
                   f'a:order "{order_key(k)}"', 'a:open true']
        r = rnd.random()
        if r < 0.30:  # page link
            tgt = rnd.randrange(n_pages)
            text += f" [[Page {tgt}]]"
            triples.append(f"a:refs p:pg{tgt}")
            manifest["refs"] += 1
        elif r < 0.34 and made > 10:  # block ref
            tgt = uid(rnd.randrange(made))
            text += f" (({tgt}))"
            triples.append(f"a:refs b:{tgt}")
            manifest["block_refs"] += 1
        triples.append(f'a:string "{esc(text)}"')
        buf.append(f"b:{u} " + " ;\n  ".join(triples) + " .\n")
        made += 1
        per_page += 1
        count_in_chunk += 1
        manifest["blocks"] += 1
        stack.append((u, depth + 1))
        # 4% typed blocks: three property blocks each (entity/type, status, priority)
        if r > 0.96 and made + 3 <= n_blocks:
            vals = [("entity-type", "[[Task]]"), ("status", rnd.choice(STATUS)), ("priority", rnd.choice(PRIO))]
            for key, val in vals:
                pu = uid(made)
                extra = " ;\n  a:refs p:Task" if key == "entity-type" else ""
                buf.append(f'b:{pu} a a:Block ;\n  a:page p:pg{page} ;\n  a:propOf b:{u} ;\n  a:key p:{key} ;\n'
                           f'  a:open true ;\n  a:string "{val}"{extra} .\n')
                made += 1
                count_in_chunk += 1
                manifest["props"] += 1
                manifest["blocks"] += 1
            # denormalised, queryable projection of the same facts
            buf.append(f"b:{u} a:type p:Task .\n")
            manifest["typed"] += 1
        if count_in_chunk >= chunk:
            flush()
    flush()
    manifest["pages"] = n_pages + 5
    manifest["files"] = len(files)
    return files, manifest


if __name__ == "__main__":
    n = int(sys.argv[1])
    out = sys.argv[2]
    chunk = int(sys.argv[3]) if len(sys.argv) > 3 else 20000
    files, m = gen(n, out, chunk)
    print(m)
