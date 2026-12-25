# Helm chart review

The chart is `helm/athens`. The bar: someone who has read a thousand charts
opens this one and guesses correctly where everything is. That means the
chart follows the layout `helm create` produces and the rules in Helm's own
best-practices guide, and departs from them only where the app has
something the scaffold does not.

## Method: run the tools, do not reason about what they would say

1. `scripts/review-helm.sh` is the whole deterministic pass. It exits
   non-zero on any finding or any missing tool. There is no baseline file.
2. Generate a fresh scaffold (`helm create athens` in a scratch directory,
   with the installed Helm) and diff the chart against it. The scaffold is
   the reference for names and layout, not memory of what charts look like.
   Every difference needs a reason that comes from the app.
3. Only then read the templates for the judgement items below.

When adding to the chart, start from what `helm create` emits for that
resource and change the minimum. Do not invent a values key, helper name or
file name when the scaffold or the best-practices guide already has one.

## Rules the script checks

Source for each is the Helm documentation page named in brackets.

- `helm lint --strict` passes, with `--kube-version` set. [helm_lint]
- `helm template` renders with default values and with every file in `ci/`.
- `helm unittest` passes.
- One resource per template file; file named for the kind, dashed
  lower case. [templates]
- Every `define` is prefixed with the chart name. [templates]
- No `namespace:` in rendered metadata; the namespace comes from the
  release. [conventions]
- Every rendered resource carries `app.kubernetes.io/name`,
  `helm.sh/chart`, `app.kubernetes.io/managed-by`,
  `app.kubernetes.io/instance`. [labels]
- No floating image tag (`latest`, `head`, `canary`) in rendered output;
  the default tag is `.Chart.AppVersion`, as in the scaffold. [pods]
- Every workload has a `selector.matchLabels`. [pods]
- `serviceAccount.create` / `serviceAccount.name` and the
  `<chart>.serviceAccountName` helper exist. [rbac]
- Value keys are camelCase; no dashes or underscores. [values]
- Every top-level key in `values.yaml` has a comment starting with its
  name. [values]
- `values.schema.json` exists (it is enforced by install, upgrade, lint
  and template). [charts]
- `templates/tests/` holds at least one `helm.sh/hook: test` pod. [chart_tests]
- `README.md` exists and `helm-docs --check` reports it current.
- `Chart.yaml` `appVersion` equals `package.json` `version`.
- Rendered manifests pass `kubeconform -strict` for the target
  Kubernetes version.
- `ct lint` passes (chart version bumped when the chart changed,
  maintainers, YAML lint).

## Scaffold values keys to keep

A reader looks for these names first. Per workload, use the same shape the
scaffold uses at top level: `image.repository`, `image.pullPolicy`,
`image.tag`, `imagePullSecrets`, `nameOverride`, `fullnameOverride`,
`serviceAccount`, `podAnnotations`, `podLabels`, `podSecurityContext`,
`securityContext`, `service.type`, `service.port`, `ingress`, `resources`,
`livenessProbe`, `readinessProbe`, `volumes`, `volumeMounts`,
`nodeSelector`, `tolerations`, `affinity`. For a second workload, nest the
same keys under its name (`fluree.image.tag`), do not rename them.

## Judgement items (not scriptable)

- Secrets: values take `existingSecret` plus a key name; no secret value
  is ever a default in `values.yaml` or inlined into a ConfigMap or env.
- A bundled dependency (object store, database) is a subchart in
  `Chart.yaml` `dependencies` with `condition: <name>.enabled`, not
  hand-written templates, when an upstream chart exists.
- Config changes roll the pods (`checksum/config` annotation).
- A single-replica workload on a ReadWriteOnce volume uses the
  `Recreate` strategy or a StatefulSet.
- `NOTES.txt` tells the reader how to reach the app.
- Releases go through `helm/chart-releaser-action`; CI lint and install
  through `helm/chart-testing-action`. No hand-written packaging steps.

## Sources

helm.sh/docs/chart_best_practices/{conventions,values,templates,dependencies,labels,pods,custom_resource_definitions,rbac},
helm.sh/docs/topics/{charts,chart_tests}, helm.sh/docs/helm/helm_lint, and
the READMEs of helm/chart-testing, helm-unittest/helm-unittest,
yannh/kubeconform, norwoodj/helm-docs, helm/chart-releaser-action
(all read 2026-12-25).
