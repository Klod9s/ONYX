# ONYX Performance Monitor v1.9.0 — Draft release notes

## Optional HYDRA integration

ONYX now includes companion integration with [HYDRA](https://github.com/Klod9s/HYDRA), an independent root kernel manager.

- **Shared session history:** HYDRA's Advisor can read ONYX recordings on demand through a protected read-only provider. ONYX owns the history; no duplicated synchronized database or public storage is required.
- **Shared foreground detection:** When HYDRA automatic profiles and eligible ONYX monitoring are active, ONYX can consume authenticated foreground observations instead of running redundant local foreground lookups.
- **Automatic handoff and fallback:** ONYX returns to independent detection when HYDRA stops, the connection fails, observations are stale, or the display is unsupported.
- **Optimized transitions:** Brief explicitly classified fullscreen task races have a bounded 150 ms ownership grace, avoiding unnecessary detector reactivation. Resolved transitions cancel the expiry callback. Invalid package data is never confirmed.
- **Independent monitoring:** FPS, sensor telemetry, overlay profiles and session recording continue to use their own existing logic. ONYX does not launch HYDRA for sharing. External displays retain independent foreground detection.

## Overlay Builder

- Added an optional **Session duration** text element (MM:SS, expanding to HH:MM:SS after one hour) for app-owned and overlay-owned recordings. It uses the recording's monotonic clock, resets to zero when idle, and shares the existing visible overlay refresh scheduler. No new hardware metric is requested. Existing saved and imported layouts keep the element disabled by default. Device regression pending.

## Compatibility and validation

- ONYX remains standalone and supports Root, Shizuku and built-in Wireless ADB. HYDRA requires root; installing it is optional.
- Root-mode shared detection has been tested on the development device, including rapid app switching, automatic subscription and reconnection, profile restoration and force-stop fallback. Screen lock/unlock and session recording were verified by the tester.
- Shizuku and WADB companion sharing, redundant listener release, fallback and reconnection passed development-device testing. Companion features require compatible trusted signing certificates and Android permissions.
- Zero local foreground queries were counted during valid shared leases in development logs. This is not a controlled power benchmark. Combined battery and CPU benchmarks are deferred; no fixed improvement percentage is claimed.

## Existing performance features

The existing hybrid Java/Rust monitoring engine, sensor pruning, rendering-child discovery, offline WADB, custom overlay builder and session analysis remain available. See the [README](README.md) for the full feature guide and historical benchmark context. This draft focuses on the new companion integration rather than relabeling previously shipped features as new.

## Before publishing

Review the release build and signing checks, confirm any remaining device-specific regression coverage, and confirm the signed APK and release assets. This is a draft, not a published GitHub release.
