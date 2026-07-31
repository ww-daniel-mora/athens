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

{{- define "athens.athens.image" -}}
{{ .Values.athens.image.repository }}:{{ .Values.athens.image.tag | default .Chart.AppVersion }}
{{- end }}

{{- define "athens.fluree.image" -}}
{{ .Values.fluree.image.repository }}:{{ .Values.fluree.image.tag }}
{{- end }}

{{/*
CONFIG_EDN is a raw EDN string (see docker-compose.yml's own
`CONFIG_EDN=${CONFIG_EDN:-{}}` - it's always been a plain string env var, not
a structured value athens.configEdn tries to deep-merge from YAML), so this
chart follows the same pattern rather than attempting a generic YAML->EDN
serializer in Go templates (fragile, and EDN's keyword keys don't round-trip
through YAML/JSON cleanly anyway). .Values.athens.configEdn is used verbatim
if set; otherwise a sensible default is computed here (http port + the
in-cluster fluree Service DNS name), matching the same fields docker-compose.yml
sets by default.
*/}}
{{- define "athens.configEdn" -}}
{{- if .Values.athens.configEdn -}}
{{ .Values.athens.configEdn }}
{{- else -}}
{{- $flureeURL := printf "http://%s:%d" (include "athens.fluree.fullname" .) (int .Values.fluree.service.port) -}}
{{- printf "{:http {:port %d} :fluree {:servers [\"%s\"]}%s}" (int .Values.athens.service.port) $flureeURL (ternary " :password \"$(ATHENS_PASSWORD)\"" "" (ne .Values.athens.existingSecret "")) -}}
{{- end -}}
{{- end }}
