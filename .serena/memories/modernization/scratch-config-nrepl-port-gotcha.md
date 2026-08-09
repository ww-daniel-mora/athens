# Scratch/isolated backend CONFIG_EDN must always set an explicit :nrepl port

`dev/clj/config.edn` hardcodes `:nrepl {:port 8877}`, and is merged in
automatically whenever the `:repl` (or `:athens`) alias's `:extra-paths
["dev/clj"]` is on the classpath - i.e. every `clojure -M:repl -e ...`
scratch/isolated-backend invocation used throughout this project's sessions.

If a scratch `CONFIG_EDN` env var doesn't explicitly include its own
`:nrepl {:port <unique>}`, this default leaks through and the isolated
instance tries to bind port 8877 - which collides with the user's own
real, long-running dev instance if it's also up (it normally is, and it's
ALSO on the `:repl`/`:athens` alias, so it ALSO holds 8877).

**Symptom is misleading**: the resulting `BindException: Address already
in use` looks like it's about whatever `:http {:port ...}` you set, since
that's the port you're consciously varying - but changing the `:http` port
alone does nothing, since the real collision is on the *nrepl* port you
forgot to override. Confirmed by checking `lsof -ti :8877` and seeing it's
held by the user's own real instance's PID, not by the http port you
picked.

**Always do this** for any scratch CONFIG_EDN: `{:http {:port N} :nrepl
{:port M} :in-memory? true :datascript {:persist-base-path "..."}}`, both
N and M unique/unused, `ATHENS_DEBUG=true` in the env alongside it (needed
for `:in-memory?` to actually take effect at all - see the earlier
Stage 1-5 session's separate finding on this).