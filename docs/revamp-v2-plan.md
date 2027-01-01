# Revamp v2 plan: Olympus → Iris

Design canvas, page **v2 · Iris**: https://claude.ai/artifact/CCCRNeenwimTcfMFzc8ZVs (v1 stays on its own page for comparison).

v1 delivered the glance → walk up → act flow. v2 does four things:
fixes the history write churn properly, renames the app, gives it its own visual identity, and adds
the two screens that would have caught the write bug: **Storage** and **Changes**.

## 0. Name

**Iris** (working name). In myth, Iris carries messages from Olympus. That is exactly what the app does:
the cluster stays *olympus* and the app relays its state. The name is short, readable on a launcher, and
gives the identity its motif: an iris ring, one segment per domain, wrapped round the clock.

Alternatives considered: *Argus* (the hundred-eyed watchman; too close to Argo CD on the same screen),
*Hestia* (the hearth, always on; less obvious), *Pythia* (oracle; suggests prediction, which the app doesn't do).

What changes with the name:
- Launcher label, icon, in-app strings, widget names, notification channels, README and docs.
- `applicationId` stays `dev.olympus.desk`. Changing it would install a second app and force re-pairing; nobody sees it.
- The backend runs in Kubernetes as `iris`: namespace `iris`, `iris-backend`, PVC `iris-history`. Its Helm chart is `charts/iris` in homelab-ops.
- The GitHub repo is renamed `olympus` → `iris` (GitHub redirects the old URL). homelab-ops deploys the backend from `argocd-apps/iris.yaml`. The Go module path is `github.com/harish2k01/iris/backend`.

## 1. Fix the write churn first (blocks everything else)

The backend is scaled to zero (#11). The fix is in #12. The first commit skipped identical rewrites; reading the code showed more paths that still rewrote the whole file:

| # | Write path | Why it still churns | Fix |
|---|---|---|---|
| 1 | `feed()` merges Kubernetes Warning events every collection | Each event's `Time` (LastTimestamp) and message move on every repeat (BackOff, probe failures). They count as meaningful changes, so a crash-looping pod rewrites the file every cycle | Treat those fields, alert summaries and `LastSeen` as volatile: appended at most every 30 min |
| 2 | `watch()` calls `signal()` for every line of every watch stream | A busy cluster wakes collection every ~2 s instead of 15 s, so path 1 fires ~7× as often | Collections start at least 10 s apart |
| 3 | `saveHistory()` runs twice per collection (`collectIncidents` and `feed`) | Twice the writes for the same cycle | Harmless now: a save with nothing new writes nothing |
| 4 | Every save rewrites all ≤2,000 records (~1–2 MB) | Write size grows with history, not with what changed | Append-only JSONL journal plus compaction once a day and on start. A write becomes one line |
| 5 | Snooze file uses `os.WriteFile` (not atomic) | Torn file on crash | tmp + rename, as history does |

Guard rails so it can't come back silently:
- Done in #12: `history_write_summary` is logged hourly with writes and bytes.
- Phase 6: Settings shows backend writes today; the **Storage** screen shows writes/day per volume and raises a *Write churn* chore; a PrometheusRule in homelab-ops alerts when a Longhorn volume writes more than 20× its size per day.

Rollout: merge #12 → image builds → deploy PR sets the image and `replicas: 1` → watch `history_write_summary` and Longhorn write throughput for 24 h.
Target: under 50 MB/day on `olympus-history`, compared with ~38 GB/day per replica before.

## 2. Identity

| Token | Value | Use |
|---|---|---|
| Ground | `#0B0D10` graphite | Always-on background (OLED-friendly) |
| Surface / raised | `#14181D` / `#1B2027` | Cards, rail |
| Text / muted | `#ECEEF1` / `#9BA3AE` | Body, labels (≥ 4.5:1 on surfaces) |
| Iris | `#9D8CFF` | Brand, selection, navigation only. Never a state |
| OK / warning / critical / unknown | `#3DD68C` / `#F5A524` / `#FF6B5E` / `#8A939E` dashed | State, always paired with shape + word |
| Type | Geist (headings, numerals, tabular), Geist Mono (resource names, namespaces, logs) | Replaces Inter + Space Grotesk |

Iris ring: six arcs in a fixed order: Nodes, Apps, Workloads, Services, Storage, Certificates. A healthy arc
is thin; a problem arc is thick, coloured, and carries its shape glyph. An unknown arc is dashed grey. The clock sits inside.

## 3. Screens (all on the canvas)

| Screen | v2 change |
|---|---|
| Glance · All clear | Iris ring with the clock inside, verdict, six domain tiles matching the ring order |
| Glance · Needs you | Problem arcs light up; up to 3 incident cards; one Later line |
| Glance · Night | Dim ring outline, dim clock; a critical wakes it |
| Glance · Stale | Dashed ring, Unknown verdict, data age, retry countdown |
| Glance · Portrait | Same content stacked |
| Attention | Now / Later / Snoozed / History, grouped by domain; snooze + open inline |
| Incident | Severity hero, **What changed before this** (from Changes), evidence chart, actions |
| Action confirm | Bottom sheet with what will happen, target, cooldown and audit note |
| Changes *(new)* | Timeline of Argo syncs, image bumps, restarts, Renovate merges and config changes, filterable by app |
| Cluster | Nodes and apps overview with CPU/memory history |
| Node | Conditions, allocation, workloads, events |
| App | Resource map, pods, logs |
| Services | Problems first, then slowest; *arr counters |
| Storage *(new)* | Volumes: used, 7-day growth, writes/day, replicas, backup state; *Write churn* and *Filling up* flags |
| Connect | First run: backend address + token, checked before saving. No QR codes |
| Settings | Display, night, actions, notifications, plus **Backend health**: version, history size, writes today |
| Widgets | Home-screen verdict widget and overview widget in the new identity |

## 4. Backend additions

1. `storage` collector: Longhorn volumes (size, actual size, robustness, replicas), 7-day growth from Prometheus, write throughput (`longhorn_volume_write_throughput`, or node disk write bytes per PVC), backup state.
2. Chores: *Heavy writes* when a volume writes more than 20 GB a day, or more than 20× its size once past 5 GB a day; *fills within 30 days* from a 7-day trend, once the volume has kept one size for that week.
3. `changes` feed: Argo CD `status.history` (chart versions, commits), Deployment rollouts with their image changes (from ReplicaSets), and each container's latest restart. Read live, nothing stored. `GET /v1/changes?since=&until=`.
4. Incident ↔ changes: an incident's detail lists changes to the same app or node in the 2 h before it fired.
5. `GET /v1/self`: version, uptime, history records and bytes, writes today, last save.

## 5. Phases

| Phase | Scope | State |
|---|---|---|
| 0 | Write churn fix (journal, volatile fields, collection gap, atomic snoozes, hourly summary); scale back to 1; 24 h watch | Deployed 22 Dec (#12, #16). First hour: 38.6 KB appended to the journal; 24 h watch running |
| 1 | Rename to Iris: label, icon, strings, widgets, docs, repo | Done (#13; homelab-ops #485) |
| 2 | Theme tokens + Geist; Iris ring component | Done (colours #15; fonts and ring with phase 3) |
| 3 | Glance v2: all clear, needs you, night, stale, portrait | Done (#18) |
| 4 | Navigation rail, Attention, Incident, action sheet | Done (#19). Storage and Changes join the rail in phases 6 and 7 |
| 5 | Cluster, Node, App, Services restyle | Done (#20) |
| 6 | Storage screen + collector + churn/filling chores | Done (#21), backend deployed. PrometheusRule in homelab-ops still to do |
| 7 | Changes screen + feed + incident link | Done (#23), backend deployed |
| 1b | Simple connect: address + token, verified before saving; QR pairing removed | Done (#14) |
| 8 | Settings with backend health, widgets | Done (#25), backend deployed |
| 8b | Fixes from the first run on the phone: brightness rules, plain alert names, settling time for deploys, Back returns to the glance | Merged (#27) |
| 8c | Small Iris: Glance, Problem, Cluster and Settings, no side rail. Cluster opens from the ring and holds nodes (CPU, memory, pods) and services; a node opens its charts. Storage and Changes keep feeding the ring but lose their screens; logs become links. Needs per-node CPU and memory history (1, 6 and 24 h) from the backend | Merged (#28) |
| 8d | Movement on the glance: rolling digits, a breathing ring with a heart, problems arriving and clearing, a slow change to night, and the ring opening Cluster | Merged (#32) |
| 8f | Keep the phone's Wi-Fi awake while Iris is on screen, against the connection stalls of 29 and 31 December | Merged (#36) |
| 8g | Backend renamed from olympus to iris in Kubernetes: namespace, workload, secrets, history volume, image and address; the chart now lives in homelab-ops | Done (#37) |
| 8h | Volumes resized this week no longer count as filling up. The keyboard no longer covers Connect, and Iris no longer restarts when the phone turns dark | Done |
| 8i | Incidents for deleted applications and monitors now close, instead of leaving the glance on Unknown | Done |
| 9 | 72 h soak on the Redmi Note 7, signed release | Not started (signing key still needed) |

## Brightness rules

Strongest first. Iris sets only its own window; other apps keep the phone's brightness.

| When | Brightness |
|---|---|
| Glance during the night hours | 1% |
| Critical incident | at least 60%, and it ends the night view |
| Any screen other than the glance | at least 30%, so it stays readable |
| Something needs you | the room's level + 10% |
| Otherwise | follows the room: 10% in the dark, 35% at 50 lux, 60% at 300, 100% from 3,000 |

Settings offers Dimmer, Normal and Brighter, or leaving it to the phone.

## Decisions

- Name: Iris. The GitHub repo is renamed; the container image is `iris-backend` and the Kubernetes names are `iris`.
- Connecting stays simple: type the backend address and the `API_TOKEN` once. No QR codes or pairing exchange.

- Changes links each sync to its Git commit instead of listing merged Renovate PRs, so it needs no GitHub token.
