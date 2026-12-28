# Product experience

Iris (formerly Olympus) is a small always-on display: an old phone beside the server, read from across the room. It answers one question, "does anything need me?", and helps with the first step when something does. Everything deeper opens in Grafana or Argo CD.

Design canvas (page v3): https://claude.ai/artifact/CCCRNeenwimTcfMFzc8ZVs · Plan: [revamp-v2-plan.md](revamp-v2-plan.md)

There is no menu. The ring opens Cluster, a problem opens itself, and one small button opens Settings. After five minutes without a touch the phone returns to the glance.

## Glance

- Clock, date and one verdict: **Healthy**, **N need you** or **Unknown**, each with its own shape so state never relies on colour alone.
- The Iris ring round the clock has one arc each for nodes, apps, workloads, services, storage and certificates.
- When clear, one line says what can wait. Otherwise the problems are listed, worst first.
- When data is old or a source is missing, the glance turns grey and says why. A missing source never reads as healthy.
- An application that Argo CD and Prometheus both report counts once. A deploy gets five minutes before it counts.
- Night view (23:00 to 07:00 by default): black, a dim ring and clock at the lowest brightness. A touch brings back the day view for a minute; a critical problem ends the night.
- The picture shifts slightly every minute against burn-in.

### Movement

Movement always means something. It plays once and then holds still, so a real change stands out.

- The digits that changed roll up each minute.
- While all is well the ring glows softly and the heart beats once, about every ten seconds. A still ring means Iris isn't sure.
- A problem swells its part of the ring, dims the rest, and then its card slides in.
- A fixed problem gets one sweep of light round the ring. A snoozed one doesn't.
- At the night hours the picture and the brightness change over a minute. A touch or a critical problem is immediate.
- The ring shrinks into the corner to open Cluster, and grows back.

Nothing moves at night, and Android's "Remove animations" setting turns all of it off.

## Problem

What is wrong in plain words, where, since when, and what changed there in the two hours before. At most three buttons:

1. Where to look: the pod's logs in Grafana, the app in Argo CD, the alert's own dashboard, or the node.
2. Restart or Sync, only when the backend allows actions. It asks first and says what it won't fix. An alert that merely names the pod that reported it never offers a restart.
3. Snooze for an hour.

## Cluster

Each node with CPU, memory and pods, beside every service with problems first, then the slowest (amber above 500 ms). A node opens its CPU and memory over 1, 6 or 24 hours, with disk, pods and network. Gaps in the data stay gaps.

## Settings

Backend, background alerts, night hours, waking for critical problems, and brightness. Which alerts make a sound is up to Android's own notification settings.

## Widgets

The ring with a heart, a count or a question mark. A widget says Unknown once its figures are more than 45 minutes old.

## Boundaries

- The app can restart a workload or sync an application: off unless `ACTIONS_ENABLED=true`, never in system namespaces, once per target per minute, audit logged.
- Snoozes are shared through the backend.
- Background alerts use a foreground service, not cloud push; MIUI and Android power management can interrupt them.
- Chores never change the verdict.
