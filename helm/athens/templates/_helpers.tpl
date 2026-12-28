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
Labels of the MCP server. Its name is another one, so that the service of Athens does
not select it.
*/}}
{{- define "athens.mcpLabels" -}}
helm.sh/chart: {{ include "athens.chart" . }}
{{ include "athens.mcpSelectorLabels" . }}
{{- if .Chart.AppVersion }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
{{- end }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end }}

{{- define "athens.mcpFullname" -}}
{{- include "athens.fullname" . | trunc 59 | trimSuffix "-" }}-mcp
{{- end }}

{{- define "athens.mcpSelectorLabels" -}}
app.kubernetes.io/name: {{ include "athens.name" . | trunc 59 | trimSuffix "-" }}-mcp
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
The speech server of this chart
*/}}
{{- define "athens.transcriptionName" -}}
{{- printf "%s-transcription" (include "athens.fullname" . | trunc 49 | trimSuffix "-") }}
{{- end }}

{{- define "athens.transcriptionSelectorLabels" -}}
app.kubernetes.io/name: {{ include "athens.name" . | trunc 49 | trimSuffix "-" }}-transcription
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{/*
Where Athens sends recordings: nothing when dictation is off. The speech server of
this chart takes any name for its model.
*/}}
{{- define "athens.transcriptionUrl" -}}
{{- if .Values.transcription.url }}
{{- .Values.transcription.url }}
{{- else if .Values.transcription.server.enabled }}
{{- printf "http://%s:8080/v1" (include "athens.transcriptionName" .) }}
{{- end }}
{{- end }}

{{- define "athens.transcriptionModel" -}}
{{- if .Values.transcription.url }}
{{- required "transcription.model is required when transcription.url is set" .Values.transcription.model }}
{{- else }}
{{- .Values.transcription.model | default "whisper" }}
{{- end }}
{{- end }}

{{/*
The embedding service that the chart runs, or nothing when another one is used.
*/}}
{{- define "athens.embeddingsServer" -}}
{{- if and .Values.embeddings.server.enabled (not .Values.embeddings.url) -}}
{{ include "athens.fullname" . | trunc 52 | trimSuffix "-" }}-embeddings
{{- end -}}
{{- end }}

{{/*
CONFIG_EDN, merged by the server over its built-in defaults. Credentials are
never part of it; they are passed as environment variables from Secrets.
*/}}
{{- define "athens.configEdn" -}}
{{- if .Values.configEdn -}}
{{ .Values.configEdn }}
{{- else -}}
{:http {:port {{ .Values.service.port }}} :fluree {:url {{ required "fluree.url is required" .Values.fluree.url | quote }} :ledger {{ .Values.fluree.ledger | quote }}}
{{- if eq .Values.assets.backend "s3" }} :assets {:backend :s3 :s3 {:endpoint {{ .Values.assets.s3.endpoint | quote }} :region {{ .Values.assets.s3.region | quote }} :bucket {{ .Values.assets.s3.bucket | quote }}}}{{ end }}
{{- with include "athens.transcriptionUrl" . }} :transcription {:url {{ . | quote }} :model {{ include "athens.transcriptionModel" $ | quote }} :timeout-ms {{ int64 $.Values.transcription.timeoutMs }}}{{ end }}
{{- with .Values.textCleanup }}{{ if .url }} :text-cleanup {:url {{ .url | quote }} :model {{ required "textCleanup.model is required when textCleanup.url is set" .model | quote }} :timeout-ms {{ int64 .timeoutMs }}}{{ end }}{{ end }}
{{- with .Values.pageSuggestions }}{{ if .url }} :page-suggestions {:url {{ .url | quote }} :model {{ required "pageSuggestions.model is required when pageSuggestions.url is set" .model | quote }} :timeout-ms {{ int64 .timeoutMs }}}{{ end }}{{ end }}
{{- $embeddings := .Values.embeddings.url }}
{{- with include "athens.embeddingsServer" . }}{{ $embeddings = printf "http://%s:8080/v1" . }}{{ end }}
{{- if $embeddings }}{{ with .Values.embeddings }} :embeddings {:url {{ $embeddings | quote }} :model {{ .model | quote }} :dimensions {{ with .dimensions }}{{ . | int64 }}{{ else }}nil{{ end }} :min-score {{ if kindIs "invalid" .minScore }}0.25{{ else }}{{ .minScore }}{{ end }} :query-prefix {{ .queryPrefix | quote }} :text-prefix {{ .textPrefix | quote }}}{{ end }}{{ end }}
{{- if .Values.metrics.enabled }} :metrics {:enabled? true :port {{ .Values.metrics.port }}}{{ end }}}
{{- end -}}
{{- end }}
