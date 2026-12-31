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
{{- .Values.transcription.model | default (.Values.transcription.server.modelUrl | base | trimSuffix ".bin" | trimPrefix "ggml-") }}
{{- end }}
{{- end }}

{{/*
The language model that this chart runs
*/}}
{{- define "athens.languageModelName" -}}
{{- printf "%s-language-model" (include "athens.fullname" . | trunc 48 | trimSuffix "-") }}
{{- end }}

{{- define "athens.languageModelSelectorLabels" -}}
app.kubernetes.io/name: {{ include "athens.name" . | trunc 48 | trimSuffix "-" }}-language-model
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{/*
Where Athens sends texts: nothing when there is no language model. The server of
this chart takes any name for its model.
*/}}
{{- define "athens.languageModelUrl" -}}
{{- if .Values.languageModel.url }}
{{- .Values.languageModel.url }}
{{- else if .Values.languageModel.server.enabled }}
{{- printf "http://%s:8080/v1" (include "athens.languageModelName" .) }}
{{- end }}
{{- end }}

{{- define "athens.languageModelModel" -}}
{{- if .Values.languageModel.url }}
{{- required "languageModel.model is required when languageModel.url is set" .Values.languageModel.model }}
{{- else }}
{{- .Values.languageModel.model | default (.Values.languageModel.server.modelUrl | base | trimSuffix ".gguf") }}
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
The Fluree server that the chart runs, or nothing when another one is used.
*/}}
{{- define "athens.flureeServer" -}}
{{- if and .Values.fluree.server.enabled (not .Values.fluree.url) (not .Values.configEdn) -}}
{{ include "athens.fullname" . | trunc 45 | trimSuffix "-" }}-fluree
{{- end -}}
{{- end }}

{{- define "athens.flureeSelectorLabels" -}}
app.kubernetes.io/name: {{ include "athens.name" . | trunc 56 | trimSuffix "-" }}-fluree
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{/*
The secret with the private key that Fluree trusts. Athens signs its token with it.
*/}}
{{- define "athens.flureeSecretName" -}}
{{- .Values.fluree.server.existingSecret | default (include "athens.flureeServer" .) }}
{{- end }}

{{/*
What the containers of Fluree have in common. The script is after `command`, so that `args`
are its arguments.
*/}}
{{- define "athens.flureeContainer" -}}
{{- with .Values.fluree.server -}}
image: "{{ .image.repository }}:{{ .image.tag }}"
imagePullPolicy: {{ .image.pullPolicy }}
securityContext:
  allowPrivilegeEscalation: false
  readOnlyRootFilesystem: true
  capabilities:
    drop:
      - ALL
{{- end }}
command:
  - sh
  - -ec
  - |
    {{- .Files.Get "files/fluree-start.sh" | nindent 4 }}
  - fluree-start.sh
{{- end }}

{{/*
The key comes from outside the cluster, into memory: no copy of it stays here.
*/}}
{{- define "athens.encryptionVolume" -}}
{{- with .Values.encryption.secretProviderClass -}}
- name: encryption-key
  csi:
    driver: secrets-store.csi.k8s.io
    readOnly: true
    volumeAttributes:
      secretProviderClass: {{ . }}
{{- end }}
{{- end }}

{{- define "athens.encryptionMount" -}}
{{- if .Values.encryption.secretProviderClass -}}
- name: encryption-key
  mountPath: /var/run/secrets/encryption
  readOnly: true
{{- end }}
{{- end }}

{{- define "athens.encryptionKeyFile" -}}
{{- if .Values.encryption.secretProviderClass -}}
/var/run/secrets/encryption/{{ .Values.encryption.keyFile }}
{{- end }}
{{- end }}

{{/*
Without a key, too: the script then refuses to open an empty graph beside an encrypted one.
*/}}
{{- define "athens.flureeEncryptionKey" -}}
- name: FLUREE_ENCRYPTION_KEY_FILE
  value: {{ include "athens.encryptionKeyFile" . | quote }}
{{- end }}

{{/*
Uploads and index files pass through /tmp as they are. With encryption they stay in memory.
*/}}
{{- define "athens.tmpVolume" -}}
emptyDir:
{{- if .Values.encryption.secretProviderClass }}
  medium: Memory
{{- else }} {}
{{- end }}
{{- end }}

{{/*
The language model, which an admin can also set up in Athens. To answer questions, Athens
looks things up through its MCP server.
*/}}
{{- define "athens.languageModel" -}}
{{- $url := include "athens.languageModelUrl" . }}
{{- with $url }} :url {{ . | quote }} :model {{ include "athens.languageModelModel" $ | quote }}{{ end }}
{{- with .Values.languageModel }} :timeout-ms {{ int64 .timeoutMs }} :text-cleanup? {{ .textCleanup }} :page-suggestions? {{ .pageSuggestions }}{{ end }}
{{- if and $url .Values.languageModel.ask }}
{{- if not .Values.mcp.enabled }}{{ fail "languageModel.ask needs mcp.enabled" }}{{ end }} :ask? true
{{- end }}
{{- with .Values.languageModel }}{{ if not (kindIs "invalid" .providers) }} :providers [{{ range $n, $provider := .providers }}{{ if $n }} {{ end }}{:name {{ $provider.name | quote }} :url {{ $provider.url | quote }} :model {{ $provider.model | quote }}}{{ end }}]{{ end }}{{ end }}
{{- if .Values.mcp.enabled }} :mcp-url {{ printf "http://%s:%v/mcp" (include "athens.mcpFullname" .) .Values.mcp.service.port | quote }}{{ end }}
{{- end }}

{{- define "athens.flureeUrl" -}}
{{- if include "athens.flureeServer" . }}
{{- printf "http://%s:8090" (include "athens.flureeServer" .) }}
{{- else }}
{{- required "fluree.url is required when fluree.server.enabled is false" .Values.fluree.url }}
{{- end }}
{{- end }}

{{/*
CONFIG_EDN, merged by the server over its built-in defaults. Credentials are
never part of it; they are passed as environment variables from Secrets.
*/}}
{{- define "athens.configEdn" -}}
{{- if .Values.configEdn -}}
{{ .Values.configEdn }}
{{- else -}}
{:http {:port {{ .Values.service.port }}} :fluree {:url {{ include "athens.flureeUrl" . | quote }} :ledger {{ .Values.fluree.ledger | quote }}}
{{- if eq .Values.assets.backend "s3" }} :assets {:backend :s3 :s3 {:endpoint {{ .Values.assets.s3.endpoint | quote }} :region {{ .Values.assets.s3.region | quote }} :bucket {{ .Values.assets.s3.bucket | quote }}}}{{ end }}
{{- with include "athens.transcriptionUrl" . }} :transcription {:url {{ . | quote }} :model {{ include "athens.transcriptionModel" $ | quote }} :timeout-ms {{ int64 $.Values.transcription.timeoutMs }}}{{ end }}
{{- if or (include "athens.languageModelUrl" .) .Values.mcp.enabled (not (kindIs "invalid" .Values.languageModel.providers)) }} :language-model {{ printf "{%s}" (include "athens.languageModel" . | trim) }}{{ end }}
{{- $embeddings := .Values.embeddings.url }}
{{- with include "athens.embeddingsServer" . }}{{ $embeddings = printf "http://%s:8080/v1" . }}{{ end }}
{{- if $embeddings }}{{ with .Values.embeddings }} :embeddings {:url {{ $embeddings | quote }} :model {{ .model | quote }} :dimensions {{ with .dimensions }}{{ . | int64 }}{{ else }}nil{{ end }} :min-score {{ if kindIs "invalid" .minScore }}0.25{{ else }}{{ .minScore }}{{ end }} :query-prefix {{ .queryPrefix | quote }} :text-prefix {{ .textPrefix | quote }}}{{ end }}{{ end }}
{{- if .Values.metrics.enabled }} :metrics {:enabled? true :port {{ .Values.metrics.port }}}{{ end }}}
{{- end -}}
{{- end }}
