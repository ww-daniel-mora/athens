{{- define "athens.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "athens.fullname" -}}
{{- if .Values.fullnameOverride }}
{{- .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := default .Chart.Name .Values.nameOverride }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{- define "athens.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Shared labels/selector labels take an explicit "component" (athens|fluree)
since this chart runs two independent Deployments under one release, not
two subcharts.
*/}}
{{- define "athens.labels" -}}
helm.sh/chart: {{ include "athens.chart" . }}
{{ include "athens.selectorLabels" . }}
{{- if .Chart.AppVersion }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
{{- end }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- with .Values.commonLabels }}
{{ toYaml . }}
{{- end }}
{{- end }}

{{- define "athens.selectorLabels" -}}
app.kubernetes.io/name: {{ include "athens.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/component: {{ .component }}
{{- end }}

{{- define "athens.athens.fullname" -}}
{{- printf "%s-athens" (include "athens.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "athens.fluree.fullname" -}}
{{- printf "%s-fluree" (include "athens.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "athens.garage.fullname" -}}
{{- printf "%s-garage" (include "athens.fullname" .) | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "athens.athens.image" -}}
{{ .Values.athens.image.repository }}:{{ .Values.athens.image.tag | default .Chart.AppVersion }}
{{- end }}

{{- define "athens.fluree.image" -}}
{{ .Values.fluree.image.repository }}:{{ .Values.fluree.image.tag }}
{{- end }}

{{- define "athens.garage.image" -}}
{{ .Values.garage.image.repository }}:{{ .Values.garage.image.tag }}
{{- end }}

{{/*
Name of the Secret holding S3 access-key-id/secret-access-key for the
athens container's ASSETS_S3_ACCESS_KEY_ID/ASSETS_S3_SECRET_ACCESS_KEY
env vars (see web/assets.clj's make-s3-client and templates/deployment.yaml).
assets.s3.existingSecret wins when set (pointing at an external
S3-compatible service you manage yourself); otherwise, when the bundled
Garage is enabled, its own auto-generated credentials Secret
(templates/garage.yaml) is used - "just works" with no manual credential
copying between the two.
*/}}
{{- define "athens.assets.credentialsSecretName" -}}
{{- if .Values.assets.s3.existingSecret -}}
{{ .Values.assets.s3.existingSecret }}
{{- else -}}
{{ printf "%s-credentials" (include "athens.garage.fullname" .) }}
{{- end -}}
{{- end }}

{{/*
CONFIG_EDN is a raw EDN string (see docker-compose.yml's own
`CONFIG_EDN=${CONFIG_EDN:-{}}` - it's always been a plain string env var, not
a structured value athens.configEdn tries to deep-merge from YAML), so this
chart follows the same pattern rather than attempting a generic YAML->EDN
serializer in Go templates (fragile, and EDN's keyword keys don't round-trip
through YAML/JSON cleanly anyway). .Values.athens.configEdn is used verbatim
if set; otherwise a sensible default is computed here (http port + the
in-cluster fluree Service DNS name, plus :assets when assets.backend is
"s3" - see below), matching the same fields docker-compose.yml sets by
default. Credentials are deliberately never part of this string - see
athens.assets.credentialsSecretName and deployment.yaml's env vars instead,
the same reasoning make-s3-client's own docstring gives for using env vars
over CONFIG_EDN for secrets generally.
*/}}
{{- define "athens.assetsEdn" -}}
{{- if eq .Values.assets.backend "s3" -}}
{{- $endpoint := .Values.assets.s3.endpoint -}}
{{- if .Values.garage.enabled -}}
{{- $endpoint = printf "http://%s:%d" (include "athens.garage.fullname" .) (int .Values.garage.service.port) -}}
{{- end -}}
{{- printf " :assets {:backend :s3 :s3 {:endpoint \"%s\" :region \"%s\" :bucket \"%s\"}}" $endpoint .Values.assets.s3.region .Values.assets.s3.bucket -}}
{{- end -}}
{{- end }}

{{/*
:token is deliberately never part of this - see METRICS_TOKEN's own
comment in deployment.yaml and make-metrics-handler's docstring for why
(same reasoning as athens.assetsEdn's own credentials-via-env-var-not-
CONFIG_EDN choice above).
*/}}
{{- define "athens.metricsEdn" -}}
{{- if .Values.metrics.enabled -}}
{{- printf " :metrics {:enabled? true :port %d}" (int .Values.metrics.port) -}}
{{- end -}}
{{- end }}

{{- define "athens.configEdn" -}}
{{- if .Values.athens.configEdn -}}
{{ .Values.athens.configEdn }}
{{- else -}}
{{- $flureeURL := printf "http://%s:%d" (include "athens.fluree.fullname" .) (int .Values.fluree.service.port) -}}
{{- printf "{:http {:port %d} :fluree {:servers [\"%s\"]}%s%s}" (int .Values.athens.service.port) $flureeURL (include "athens.assetsEdn" .) (include "athens.metricsEdn" .) -}}
{{- end -}}
{{- end }}
