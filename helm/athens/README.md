# athens

A self-hosted, multiplayer knowledge graph

![Version: 1.0.0](https://img.shields.io/badge/Version-1.0.0-informational?style=flat-square)  ![AppVersion: 2.1.0-beta.71](https://img.shields.io/badge/AppVersion-2.1.0--beta.71-informational?style=flat-square)

## Install

```sh
helm install athens ./helm/athens --namespace athens --create-namespace
```

On a new installation, open Athens and create the first administrator with the
token from the `athens-bootstrap` secret; the install notes show the command.

Athens runs as one replica: the graph lives in its memory and one process
writes its files. The volume claims are kept when the release is uninstalled.

Passwords and keys are read from existing secrets, never from values.

## Requirements

Kubernetes: `>=1.29.0-0`

## Values

| Key | Type | Default | Description |
|-----|------|---------|-------------|
| affinity | object | `{}` | affinity for scheduling |
| assets.backend | string | `"disk"` | `disk` (the persistent volume) or `s3` |
| assets.s3.accessKeyIdKey | string | `"access-key-id"` | key of the access key ID in the secret |
| assets.s3.bucket | string | `"athens-assets"` | bucket name |
| assets.s3.endpoint | string | `""` | endpoint of an S3-compatible service |
| assets.s3.existingSecret | string | `""` | secret that holds the credentials |
| assets.s3.region | string | `"us-east-1"` | region |
| assets.s3.secretAccessKeyKey | string | `"secret-access-key"` | key of the secret access key in the secret |
| bootstrap.existingSecret | string | `""` | secret holding the token; one is generated when empty |
| bootstrap.tokenKey | string | `"token"` | key of the token in the secret |
| configEdn | string | `""` | replaces the generated CONFIG_EDN |
| extraEnv | list | `[]` | extra environment variables for the Athens container |
| fluree.enabled | bool | `true` | run the bundled ledger |
| fluree.externalUrl | string | `""` | address of a ledger to use when the bundled one is off |
| fluree.image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| fluree.image.repository | string | `"fluree/ledger"` | image repository |
| fluree.image.tag | string | `"2.0.3"` | image tag |
| fluree.livenessProbe | object | `{"failureThreshold":5,"httpGet":{"path":"/fdb/health","port":"http"},"initialDelaySeconds":30,"periodSeconds":15,"timeoutSeconds":10}` | restarts the ledger when it stops answering |
| fluree.persistence.accessModes | list | `["ReadWriteOnce"]` | access modes |
| fluree.persistence.annotations | object | `{}` | annotations for the claim |
| fluree.persistence.enabled | bool | `true` | keep the ledger on a persistent volume |
| fluree.persistence.existingClaim | string | `""` | use this claim instead of creating one |
| fluree.persistence.size | string | `"20Gi"` | volume size |
| fluree.persistence.storageClassName | string | `""` | storage class; the cluster default when empty |
| fluree.podAnnotations | object | `{}` | annotations for the ledger pod |
| fluree.podSecurityContext | object | `{"fsGroup":1000,"fsGroupChangePolicy":"OnRootMismatch","runAsGroup":1000,"runAsNonRoot":true,"runAsUser":1000,"seccompProfile":{"type":"RuntimeDefault"}}` | security context for the ledger pod |
| fluree.readinessProbe | object | `{"httpGet":{"path":"/fdb/health","port":"http"},"periodSeconds":15,"timeoutSeconds":10}` | keeps traffic away until the ledger answers |
| fluree.resources | object | `{"limits":{"memory":"3Gi"},"requests":{"cpu":"100m","memory":"1Gi"}}` | requests and limits for the ledger |
| fluree.securityContext | object | `{"allowPrivilegeEscalation":false,"capabilities":{"drop":["ALL"]}}` | security context for the ledger container |
| fluree.service.port | int | `8090` | service and container port |
| fluree.service.type | string | `"ClusterIP"` | service type |
| fullnameOverride | string | `""` | replaces the full resource name |
| image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| image.repository | string | `"ghcr.io/ww-daniel-mora/athens"` | image repository |
| image.tag | string | `""` | image tag; the chart's appVersion when empty |
| imagePullSecrets | list | `[]` | secrets for pulling images from a private registry |
| ingress.annotations | object | `{}` | annotations for the ingress |
| ingress.className | string | `""` | ingress class |
| ingress.enabled | bool | `false` | create an ingress |
| ingress.hosts | list | `[{"host":"chart-example.local","paths":[{"path":"/","pathType":"Prefix"}]}]` | hosts and paths |
| ingress.tls | list | `[]` | TLS secrets and hosts |
| livenessProbe | object | `{"httpGet":{"path":"/","port":"http"},"periodSeconds":15,"timeoutSeconds":5}` | checks Athens alone, so that a ledger outage does not restart it |
| metrics.enabled | bool | `false` | serve metrics |
| metrics.existingSecret | string | `""` | secret that holds a bearer token required for scraping; none when empty |
| metrics.port | int | `9091` | metrics port |
| metrics.serviceMonitor.enabled | bool | `false` | create a ServiceMonitor; needs the Prometheus Operator |
| metrics.serviceMonitor.interval | string | `"30s"` | scrape interval |
| metrics.serviceMonitor.labels | object | `{}` | labels that the Prometheus Operator selects on |
| metrics.tokenKey | string | `"token"` | key of the token in the secret |
| nameOverride | string | `""` | replaces the chart name in resource names |
| nodeSelector | object | `{}` | node labels for scheduling |
| opentelemetry.enabled | bool | `false` | send traces; metrics and logs have their own routes |
| opentelemetry.endpoint | string | `""` | OTLP over HTTP endpoint, for example `http://alloy.monitoring:4318` |
| opentelemetry.serviceName | string | `""` | service name in the traces; the full name when empty |
| persistence.accessModes | list | `["ReadWriteOnce"]` | access modes |
| persistence.annotations | object | `{}` | annotations for the claim |
| persistence.enabled | bool | `true` | keep data on a persistent volume |
| persistence.existingClaim | string | `""` | use this claim instead of creating one |
| persistence.size | string | `"10Gi"` | volume size |
| persistence.storageClassName | string | `""` | storage class; the cluster default when empty |
| podAnnotations | object | `{}` | annotations for the Athens pod |
| podLabels | object | `{}` | labels for the Athens pod |
| podSecurityContext | object | `{"fsGroup":1000,"fsGroupChangePolicy":"OnRootMismatch","runAsGroup":1000,"runAsNonRoot":true,"runAsUser":1000,"seccompProfile":{"type":"RuntimeDefault"}}` | security context for the Athens pod |
| readinessProbe | object | `{"httpGet":{"path":"/health-check","port":"http"},"periodSeconds":15,"timeoutSeconds":10}` | checks Athens and the stores it depends on |
| resources | object | `{"limits":{"memory":"3584Mi"},"requests":{"cpu":"250m","memory":"1Gi"}}` | requests and limits; the JVM heap is capped at 2560 MiB |
| securityContext | object | `{"allowPrivilegeEscalation":false,"capabilities":{"drop":["ALL"]},"readOnlyRootFilesystem":true}` | security context for the Athens container |
| service.port | int | `3010` | service and container port |
| service.type | string | `"ClusterIP"` | service type |
| serviceAccount.annotations | object | `{}` | annotations for the service account |
| serviceAccount.automount | bool | `false` | mount the API token; Athens does not use the Kubernetes API |
| serviceAccount.create | bool | `true` | create a service account |
| serviceAccount.name | string | `""` | name to use; generated from the full name when empty |
| smtp.address | string | `""` | server, for example `submissions://smtp.example.com:465` |
| smtp.enabled | bool | `false` | send invitations by mail |
| smtp.existingSecret | string | `""` | secret that holds the password |
| smtp.maxAttempts | int | `3` | attempts per message |
| smtp.passwordKey | string | `"password"` | key of the password in the secret |
| smtp.publicUrl | string | `""` | address of this installation, used in links |
| smtp.requireTls | bool | `true` | refuse to send without TLS |
| smtp.retryInitialMs | int | `250` | wait before the first retry |
| smtp.sender | string | `""` | sender of the messages |
| smtp.starttls | bool | `true` | upgrade the connection with STARTTLS |
| smtp.timeoutMs | int | `5000` | timeout per attempt |
| smtp.username | string | `""` | user name |
| startupProbe | object | `{"failureThreshold":120,"httpGet":{"path":"/","port":"http"},"periodSeconds":5}` | allows time to replay the graph before the other probes start |
| tolerations | list | `[]` | tolerations for scheduling |
| volumeMounts | list | `[]` | extra volume mounts for the Athens container |
| volumes | list | `[]` | extra volumes for the Athens pod |
