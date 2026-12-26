# Export an old Athens graph

Until December 2026 Athens kept its event log in a Fluree 2.0.3 ledger, which
Fluree 5 cannot open. This tool writes the events to a file that Athens loads.

Work on a copy of the old `fluree` directory, never on the only one.

```sh
docker run --rm -p 127.0.0.1:8090:8090 -v /path/to/copy:/var/lib/fluree fluree/ledger:2.0.3

cd tools/fluree-v2-export
JAVA_HOME=/path/to/jdk17 clojure -M:export http://localhost:8090 /tmp/events.edn

cd ../..
CONFIG_EDN='{:fluree {:url "http://localhost:8091" :ledger "athens"}}' \
  scripts/athens-cli.sh load --file /tmp/events.edn
```

The last command needs a Fluree 5 server (here on port 8091) and an empty ledger.

For Docker Compose, put the file in `./athens-data/datascript/` instead, and load it
before Athens first starts:

```sh
docker compose run --rm athens athens-cli load --file /srv/athens/datascript/events.edn
```

Run the export with Java 17: Fluree's client stops working on later versions. If the
ledger's index is damaged, add `blocks` as a third argument to read the events
from the chain of blocks instead.

A ledger written by Fluree 1 has to be read with a Fluree 1 server and client:
2.0.3 does not open its files.
