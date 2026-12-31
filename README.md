# Iris

Iris (formerly Olympus) is a small always-on Android display for a Kubernetes homelab, built with Kotlin and Jetpack Compose. A phone propped beside the server shows a clock and one verdict, readable from across the room: Healthy, N need you, or Unknown. The clock sits inside the Iris ring: six arcs, clockwise from the top, for nodes, apps, workloads, services, storage and certificates. A healthy arc is thin, a problem arc is thick with a triangle (critical) or square (warning), and an unconfirmed arc is dashed.

Tap a problem to see what changed before it and what to do, or tap the ring for CPU, memory and services. How it behaves: [docs/product.md](docs/product.md). Plan: [docs/revamp-v2-plan.md](docs/revamp-v2-plan.md). Design (page v3): https://claude.ai/artifact/CCCRNeenwimTcfMFzc8ZVs

The cluster it watches is called olympus. In Kubernetes the backend is `iris-backend`, in the namespace `iris`. The Android package keeps its original ID, `dev.olympus.desk`, because changing it would install Iris as a second app.

## Current status

The app receives live state over one authenticated Server-Sent Events connection while visible. The Go backend shares collectors between clients, samples metrics every 15 seconds, and receives Kubernetes watch changes and authenticated webhooks. CPU is a five-minute rate; freshness is bounded by the upstream scrape interval. Reconnection uses exponential backoff and a fresh full snapshot. Missing readings remain unavailable; cached readings are marked when disconnected. Restart and sync are available only when the backend sets `ACTIONS_ENABLED=true`.

Webhook history persists on a 128 MiB volume and is bounded to 2,000 records and 30 days when compacted. A save appends only the records that changed to a journal beside the history file; the file itself is rewritten when the journal passes 2 MiB, every 6 hours, and on start. Fields that change on every collection (last seen, alert summaries, repeat timestamps of Kubernetes warnings) are appended at most every 30 minutes. The backend logs `history_write_summary` once an hour with the bytes written. Collections start at least 10 seconds apart however busy the watch streams are. Active incidents are prioritized and exempt from the age limit. Firing, pending, and unconfirmed are distinct states. Recovery requires a successful observation from the owning source. A missing source or resource cannot confirm recovery. History separates resolved incidents from notifications and observed warnings. The live feed returns the latest 100 items, combining received webhooks with current Kubernetes warnings and Prometheus alerts. Observed Kubernetes warnings and Prometheus alerts are retained alongside webhooks. Events that occurred before collection started cannot be reconstructed from this store. Older records load in pages of 100. Source webhook destinations must be configured separately; installation does not automatically connect Uptime Kuma, Robusta, or Arr applications. Optional background live alerts use an ongoing connection and visible Android service notification; device battery restrictions can interrupt delivery.

## Development

Requires Android Studio, its compatible JDK, Android SDK Platform 37, and Build Tools 36.0.0. Android 10 (API 29) or later is supported. Open this directory in Android Studio or run `gradlew.bat assembleDebug testDebugUnitTest lintDebug` on Windows. Connect a device with USB debugging enabled for installation. Android CI builds the debug and optimized unsigned release APKs, runs unit tests, and checks release lint.

### Release build

Keep the production keystore outside the repository. Set these environment variables through your local secret store or release runner before invoking Gradle.

- `OLYMPUS_KEYSTORE` is the absolute path to the production keystore.
- `OLYMPUS_STORE_PASSWORD` is the keystore password.
- `OLYMPUS_KEY_ALIAS` is the release key alias.
- `OLYMPUS_KEY_PASSWORD` is the release key password.

Run `gradlew.bat assembleRelease testDebugUnitTest lintRelease` on Windows. The APK is under `app/build/outputs/apk/release/`. Without signing variables, Gradle produces an unsigned APK for CI verification. Upgrades require the same signing certificate as the installed release. Keep the preceding signed APK available for rollback and verify the upgrade, pairing, and Desk soak on the target device before publishing.

## Deployment and pairing

The Helm chart in [homelab-ops](https://github.com/harish2k01/homelab-ops/tree/main/charts/iris) defines the service and its cluster permissions, and Argo CD deploys it. Adapt the hostname and gateway to your environment. Create the `iris-auth` Secret in the `iris` namespace with independently generated `API_TOKEN` and `HOOK_TOKEN` values of at least 32 characters before deploying. Never commit this Secret unencrypted.

The API exposes authenticated `GET /v1/snapshot`, `GET /v1/events`, `GET /v1/events/history?offset=0`, `GET /v1/stream`, `GET /v1/nodes/{name}`, and `GET /v1/apps/{name}`, `GET /v1/metrics/history`, `GET /v1/events/sources`, `GET /v1/events/item?id=...`, `GET /v1/self`, `GET /v1/storage`, `GET /v1/changes?since=&until=`, `GET /v1/workload`, and `GET /v1/workload/logs`. Webhooks use `POST /hooks/{source}` with the hook token as a Bearer token or Basic authentication password. Publish the mobile API through HTTPS and keep webhook routes within a trusted network. A proxy must allow long-lived streaming responses without buffering.

The development build also accepts `backendUrl` and `pairToken` intent extras, which skip the connect screen. Kubernetes credentials remain inside the backend pod.

### Rack feed

With `RACK_ADDR` set (for example `:8081`), a second port serves `GET /rack` and nothing else. It needs no token because it holds only what the public portfolio shows: machine name, role, up or down, cores, memory size, CPU and memory rounded to 5%, uptime in days and pod count. It never contains addresses, application names, alerts, versions or logs; `backend/rack.go` copies each field by hand. Reach it only through the in-cluster `iris-rack` Service.

- Kubernetes nodes appear and disappear by themselves. Describe a node's hardware with `kubectl annotate node <name> rack.harish2k01.xyz/model="..."`.
- A node that is a Proxmox guest is placed inside its host when the guest's name contains the node's name.
- Other Proxmox guests stay hidden unless named in `RACK_GUESTS` (default `truenas,jellyfin`).

## Backend debugging

The backend writes structured JSON logs to stdout. `LOG_LEVEL` accepts `DEBUG`, `INFO`, `WARN`, or `ERROR` (default `INFO`). Request logs include a generated request ID, route class, method, status, and elapsed milliseconds. Collection logs include a collection ID, duration, resource counts, and partial-data status. Upstream errors carry the corresponding request/collection ID; debug logging adds upstream response timing. Stream connections, webhook acceptance, and history failures have distinct event names.

Request headers, query strings, request bodies, credentials, and webhook message text are excluded from logs. `X-Request-ID` is returned to clients. Health checks are omitted from access logs.

```sh
kubectl logs -n iris deployment/iris-backend --since=10m
kubectl logs -n iris deployment/iris-backend --previous
kubectl get pods,pvc -n iris
```

Backend checks: run `go test ./...` and `go vet ./...` from `backend/`. Tests cover authentication, stream delivery, log redaction, persistent-history recovery, resource ownership, and resource-quantity allocation calculations.

### Service widget integrations

The optional `iris-integrations` Secret supplies `INTEGRATIONS_JSON`, an array of objects with `name`, `kind`, `url`, and `token`. Supported kinds are `sonarr`, `radarr`, and `prowlarr`. Use internal service addresses and upstream API keys; never commit the Secret. The backend reads queue, wanted, series/movie, indexer, and health counters through read-only upstream requests on a shared 30-second cache. The phone receives selected counters and availability state; it never receives API keys. Missing counters remain unavailable rather than becoming zero.

### Activity and incident meaning

Repeated updates to one Kubernetes Event UID remain one record. History is retained for 30 days or 2,000 records, while active incidents are retained separately.

Firing alerts are current Prometheus or integration conditions, not a count of delivered Robusta/Alertmanager notifications. Informational conditions are separated from actionable warnings and failures. An alert clears when its authoritative source confirms recovery, rather than after an app timer; pending and unconfirmed states remain explicit. Alert details retain namespace, pod, container, and selected reporting labels. Nodes come from an explicit alert node label or observed pod placement, never by assuming that an exporter instance is the affected node. CPU throttling details include the observed CPU limit and the fraction of scheduling periods throttled when available.

### Investigation metric history

A node opens its CPU and memory over 1, 6 or 24 hours. Missing samples remain gaps.

The authenticated history endpoint accepts cluster CPU or memory, CPU and memory for one node (`kind=node&node=<name>`), monitor history by ID, and throttling or memory against limit for a specified container. Supported ranges are 1, 6, and 24 hours. Queries are bounded and cached. Cluster history marks the samples where Argo CD syncs and container restarts were detected.

### Logs and alerts

The app links to Grafana for logs. The backend also serves bounded current and previous logs. The backend role includes `get` on `pods/log`; it does not grant exec or write access. Log endpoints require the existing API authentication and never accept arbitrary URLs or commands.

`GET /v1/events/sources` indexes retained source counts and last delivery times. `GET /v1/events/history?source=Robusta&offset=0` filters before paging, so older integration notifications remain discoverable during busy Kubernetes activity.

Background live alerts are opt-in in Settings. An ongoing notification provides connection state and Stop. Android's notification settings decide what makes a sound. Existing records establish the initial baseline; unchanged incident states, pending conditions and informational alerts do not generate incident pages. This is a direct live connection, not a cloud push service; delivery depends on network access and device background restrictions. Special-use foreground-service declarations require review before Play distribution, and Android 13+ requires notification permission.

### Connecting the app

On first start, Iris asks for the backend address and a token. Use the `API_TOKEN` from the `iris-auth` Secret:

```sh
kubectl -n iris get secret iris-auth -o jsonpath="{.data.API_TOKEN}" | base64 -d
```

Iris checks both with one request to `/v1/snapshot` before saving, and says whether the address could not be reached or the token was rejected. The token is stored encrypted with an Android Keystore key. Change it later under Settings → Change backend. Phones connected earlier with a QR device credential keep working; the backend still accepts those.
