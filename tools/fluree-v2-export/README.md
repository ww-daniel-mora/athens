# Export an old Athens graph

Until December 2026 Athens kept its event log in a Fluree 2.0.3 ledger. It is
now a SQLite file. This tool moves a graph from the one to the other.

Work on a copy of the old `fluree` directory, never on the only one.

```sh
docker run --rm -p 127.0.0.1:8090:8090 -v /path/to/copy:/var/lib/fluree fluree/ledger:2.0.3

cd tools/fluree-v2-export
JAVA_HOME=/path/to/jdk17 clojure -M:export http://localhost:8090 /tmp/events.edn

cd ../..
scripts/athens-cli.sh load --file /tmp/events.edn --log /path/to/new/op-log.sqlite
```

Run it with Java 17: Fluree's client stops working on later versions. Add
`attempted` as a third argument to read the raw transactions instead of the
index. That also finds events whose transaction failed.

A ledger written by Fluree 1 has to be opened by Fluree 1 first; see
`FLUREE_UPGRADE_PLAN.md`.
