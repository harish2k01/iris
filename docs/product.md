# Product experience

Iris (formerly Olympus) is an always-on display: an old phone beside the server, read from across the room. The core flow is **glance → walk up → act**.

Design canvas (all screens): https://claude.ai/artifact/CCCRNeenwimTcfMFzc8ZVs · Plan: [revamp-plan.md](revamp-plan.md)

## Glance

- Clock, date and one verdict: **All clear**, **N need you** or **Unknown**, each with its own shape so state never relies on colour alone.
- The Iris ring round the clock has one arc each for nodes, apps, workloads, services, storage and certificates. All clear shows a figure for each. Otherwise up to three incident cards with their age.
- Stale data fades, uses dashed outlines and states its age. A missing source never reads as healthy.
- Pixel shift every minute; night view 23:00–07:00 at minimum backlight, ended by a critical incident.
- The bottom line shows live status, CPU, memory and how many chores wait for later.

## Walk-up screens

- **Attention:** Now (firing, not snoozed), Later (certificates, full volumes, Talos upgrades, Dependabot PRs), Snoozed and History.
- **Incident:** facts, the Argo CD sync that came shortly before, timeline and evidence, with the actions beside them: logs, snooze 1 h / 8 h and, when the backend allows actions, restart, delete pod and sync. Each write asks first and says what it won't fix.
- **Navigation:** a rail in landscape, a bottom bar in portrait. After five minutes without a touch the phone returns to the glance.
- **Cluster:** CPU and memory history with syncs and restarts marked, a card per node, the Argo CD summary (opens all apps), and upkeep. A node opens its conditions, allocations and pods, problems first. An app opens its resources beside the logs of its worst pod.
- **Services:** monitors with problems first, then slowest (amber above 500 ms), then a card per media tool.
- **Storage:** every Longhorn volume with its use, 7-day growth, writes per day and state, problems first. Heavy writes and volumes about to fill wait in Later.
- **Changes:** the last 7 days of Argo CD syncs, rollouts and container restarts, by day, with chart and image versions and a link to the commit. An incident shows what changed near it in the two hours before.
- **Brightness:** follows the room on every screen, drops to the minimum for the night view and rises for incidents.
- **Settings:** display, this phone, notifications and the backend's own health: version, history size and how much it wrote in the last day, amber above 200 MB.
- **Widgets:** the ring with a tick, a count or a question mark. A widget says Unknown once its figures are more than 45 minutes old.

## Boundaries

- The only cluster write is a rollout restart: off unless `ACTIONS_ENABLED=true`, never in system namespaces, once per target per minute, audit logged.
- Snoozes live on the device.
- Background alerts use a foreground service, not cloud push; MIUI and Android power management can interrupt them.
- Chores never change the verdict.
