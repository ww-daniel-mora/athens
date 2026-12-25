{{/*
Expand the name of the chart.
*/}}
{{- define "athens.name" -}}
{{- default .Chart.Name .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Create a default fully qualified app name.
We truncate at 63 chars because some Kubernetes name fields are limited to this (by the DNS naming spec).
If release name contains chart name it will be used as a full name.
*/}}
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

{{/*
Create chart name and version as used by the chart label.
*/}}
{{- define "athens.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{/*
Common labels
*/}}
{{- define "athens.labels" -}}
helm.sh/chart: {{ include "athens.chart" . }}
{{ include "athens.selectorLabels" . }}
{{- if .Chart.AppVersion }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
{{- end }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{/*
Selector labels
*/}}
{{- define "athens.selectorLabels" -}}
app.kubernetes.io/name: {{ include "athens.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{/*
Create the name of the service account to use
*/}}
{{- define "athens.serviceAccountName" -}}
{{- if .Values.serviceAccount.create }}
{{- default (include "athens.fullname" .) .Values.serviceAccount.name }}
{{- else }}
{{- default "default" .Values.serviceAccount.name }}
{{- end }}
{{- end }}

{{/*
Fluree, the bundled ledger: the same names and labels with a component.
*/}}
{{- define "athens.fluree.fullname" -}}
{{- printf "%s-fluree" (include "athens.fullname" . | trunc 56 | trimSuffix "-") }}
{{- end }}

{{- define "athens.fluree.labels" -}}
helm.sh/chart: {{ include "athens.chart" . }}
{{ include "athens.fluree.selectorLabels" . }}
app.kubernetes.io/version: {{ .Values.fluree.image.tag | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{- define "athens.fluree.selectorLabels" -}}
app.kubernetes.io/name: {{ include "athens.name" . }}-fluree
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/component: fluree
{{- end }}

{{/*
CONFIG_EDN, merged by the server over its built-in defaults. Credentials are
never part of it; they are passed as environment variables from Secrets.
*/}}
{{- define "athens.configEdn" -}}
{{- if .Values.configEdn -}}
{{ .Values.configEdn }}
{{- else -}}
{{- $fluree := .Values.fluree.externalUrl -}}
{{- if .Values.fluree.enabled -}}
{{- $fluree = printf "http://%s:%d" (include "athens.fluree.fullname" .) (int .Values.fluree.service.port) -}}
{{- end -}}
{:http {:port {{ .Values.service.port }}} :fluree {:servers [{{ required "fluree.externalUrl is required when fluree.enabled is false" $fluree | quote }}]}
{{- if eq .Values.assets.backend "s3" }} :assets {:backend :s3 :s3 {:endpoint {{ .Values.assets.s3.endpoint | quote }} :region {{ .Values.assets.s3.region | quote }} :bucket {{ .Values.assets.s3.bucket | quote }}}}{{ end }}
{{- if .Values.metrics.enabled }} :metrics {:enabled? true :port {{ .Values.metrics.port }}}{{ end }}}
{{- end -}}
{{- end }}
