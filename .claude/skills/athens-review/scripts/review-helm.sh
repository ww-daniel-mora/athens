#!/usr/bin/env bash
# Deterministic Helm chart review. Exits 1 on any finding or missing tool.
# Usage: review-helm.sh [chart-dir] [kube-version]
set -u
ROOT="$(git rev-parse --show-toplevel)"
CHART="${1:-$ROOT/helm/athens}"
KUBE="${2:-1.33.0}"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
fail=0
bad() { echo "FAIL  $*"; fail=1; }
ok()  { echo "ok    $*"; }
need() { command -v "$1" >/dev/null 2>&1 || { bad "tool missing: $1"; return 1; }; }

need helm || exit 1
helm lint --strict --kube-version "$KUBE" "$CHART" >"$OUT/lint" 2>&1 && ok "helm lint --strict" || { bad "helm lint --strict"; cat "$OUT/lint"; }

render() { helm template review "$CHART" --kube-version "$KUBE" "$@"; }
render -f "$CHART/ci/default-values.yaml" >"$OUT/default.yaml" 2>"$OUT/err" && ok "helm template" || { bad "helm template"; cat "$OUT/err"; }
for v in "$CHART"/ci/*-values.yaml; do
  [ -e "$v" ] || continue
  render -f "$v" >"$OUT/$(basename "$v")" 2>"$OUT/err" && ok "helm template ($(basename "$v"))" || { bad "helm template ($(basename "$v"))"; cat "$OUT/err"; }
done

if helm plugin list 2>/dev/null | grep -q '^unittest'; then
  helm unittest "$CHART" >"$OUT/ut" 2>&1 && ok "helm unittest" || { bad "helm unittest"; tail -20 "$OUT/ut"; }
else bad "tool missing: helm unittest plugin"; fi

for f in "$CHART"/templates/*.yaml; do
  n=$(grep -c '^kind:' "$f"); b=$(basename "$f")
  [ "$n" -le 1 ] || bad "$b: $n resources in one file (one per file)"
  echo "$b" | grep -qE '^[a-z0-9]+(-[a-z0-9]+)*\.yaml$' || bad "$b: file name is not dashed lower case"
done
name=$(awk '/^name:/{print $2}' "$CHART/Chart.yaml")
grep -ho 'define "[^"]*"' "$CHART"/templates/*.tpl | grep -v "define \"$name\." && bad "define without chart-name prefix"
grep -q "define \"$name.serviceAccountName\"" "$CHART"/templates/_helpers.tpl || bad "no $name.serviceAccountName helper / serviceAccount values"

R="$OUT/default.yaml"
grep -qE '^  namespace:' "$R" && bad "rendered metadata sets namespace"
kinds=$(grep -c '^kind:' "$R")
for l in app.kubernetes.io/name helm.sh/chart app.kubernetes.io/managed-by app.kubernetes.io/instance; do
  c=$(grep -cE "^    $l:" "$R"); [ "$c" -ge "$kinds" ] || bad "label $l on $c of $kinds resources"
done
grep -nE 'image: .*:(latest|head|canary)"?$' "$R" | sed 's/^/      /' | grep . && bad "floating image tag"
grep -nE 'image: "?[^:"]+"?$' "$R" | grep . && bad "image without a tag"
w=$(grep -cE '^kind: (Deployment|StatefulSet|DaemonSet)' "$R"); m=$(grep -c 'matchLabels:' "$R")
[ "$m" -ge "$w" ] || bad "workload without selector.matchLabels"

grep -nE '^\s*[A-Za-z0-9]*[-_][A-Za-z0-9_-]*:' "$CHART/values.yaml" | grep . && bad "values key is not camelCase"
for k in $(grep -oE '^[A-Za-z][A-Za-z0-9]*:' "$CHART/values.yaml" | tr -d :); do
  grep -B1 -E "^$k:" "$CHART/values.yaml" | head -1 | grep -qE "^# (-- )?$k\b|^# -- " || bad "values.yaml: '$k' has no comment"
done
for f in values.schema.json README.md; do [ -e "$CHART/$f" ] || bad "missing $f"; done
grep -rqs 'helm.sh/hook.*test' "$CHART/templates/tests" || bad "no helm test pod in templates/tests/"

app=$(awk -F'"' '/^appVersion:/{print $2}' "$CHART/Chart.yaml")
pkg=$(node -p "require('$ROOT/package.json').version")
[ "$app" = "$pkg" ] || bad "appVersion $app != package.json version $pkg"

need kubeconform && { kubeconform -strict -summary -kubernetes-version "$KUBE" -ignore-missing-schemas "$R" >"$OUT/kc" 2>&1 && ok "kubeconform -strict" || { bad "kubeconform"; cat "$OUT/kc"; }; }
need helm-docs && {
  # helm-docs has no check mode and exits 0 even when it renders nothing.
  helm-docs --dry-run --log-level warning -c "$CHART" >"$OUT/readme" 2>"$OUT/hd"
  if [ ! -s "$OUT/readme" ]; then bad "helm-docs rendered nothing"; head -c 400 "$OUT/hd"
  elif ! cmp -s "$CHART/README.md" "$OUT/readme"; then bad "README.md out of date"; diff "$CHART/README.md" "$OUT/readme" | head -10
  elif grep -E '\| *\|$' "$OUT/readme"; then bad "value without a description"
  else ok "helm-docs README current, every value described"; fi; }
need ct && { ct lint --charts "$CHART" >"$OUT/ct" 2>&1 && ok "ct lint" || { bad "ct lint"; tail -20 "$OUT/ct"; }; }

[ $fail -eq 0 ] && echo "PASS" || echo "FAILED"
exit $fail
