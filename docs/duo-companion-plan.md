# Duo Companion Screen — MVP Plan

Status: draft v2 (2026-12-21), branch `mitchellkager/duo-companion`.
Direction (owner, 2026-12-21): **content-agnostic companion display** — give every game on the Retroid Pocket Duo a useful bottom screen, DroidDeck-style (performance, touchpad, quick actions). Not dual-screen mod support; game-content adapters are a later phase.

Reference: DroidDeck's bottom-screen system (`docs/bottom-screen-companions.md`, `BottomSessionPanels.kt`, `BottomPages.kt` in Droid-Deck/DroidDeck).

## 1. Goal

Give the Duo's **bottom screen** a live companion surface while any GameNative game session runs, with zero per-game setup:

1. **Performance** — FPS/frame-time, CPU/GPU, thermals, battery (DroidDeck's IN_GAME_STATS analogue).
2. **Touchpad** — the bottom screen acts as a mouse for the game (DroidDeck's most-used feature).
3. **Data panel** — a generic panel that renders whatever a (future) game-side client pushes over loopback; the protocol ships in the MVP as the foundation, no mod adapters yet.

This mirrors how DroidDeck uses the bottom screen (stats, touchpad) rather than its companion-package ecosystem, which is the explicit later phase.

Owner decisions (2026-12-21): companion **on by default** on the Duo; **macro/quick-action editor out of the MVP** (phase 2); four-finger tap = **no-op**; port follows **DroidDeck's model** (no fixed port — the port is part of the companion's link declaration; 8987 is only the v1 default for `GN_COMPANION_URL`).

## 2. Codebase facts (verified against this repo)

- **Guest stack**: GameNative (Winlator lineage) runs `libproot.so` + Wine + gamescope in the guest; the Android side renders the guest framebuffer. The main screen is fully occupied by that surface, so the companion must live on a `Presentation` on the second display.
- **Second-display pattern exists**: `externaldisplay/ExternalDisplaySwapController.kt` already does `DisplayManager.DisplayListener` + `Presentation` (finds the non-default display, presents, dismisses on removal). The companion reuses this shape.
- **A full touchpad widget already exists**: `com.winlator.widget.TouchpadView` — multi-finger touch → mouse with cursor acceleration, left/right click buttons, two-finger scroll, four-finger tap, simulated-touchscreen mode. It injects straight into the session `XServer` (`pointerMove`/`pointerButton`), so hosting it on the bottom display is integration work, not input-stack work. (It is currently used as an optional overlay on the main screen.)
- **Input injection available for phase 2**: `XServer` exposes `keyPress`/`keyRelease`, `pointerMove`/`pointerButton`; `WinHandler.sendVirtualGamepadState` feeds virtual gamepads.
- **Session telemetry exists**: `powercontrol/metrics/PerformanceMetricsCollector` samples every 500 ms (FPS, frame-time ring, CPU/GPU, thermals, bottleneck classification), started/stopped per session; `PerformanceQuickMenuState` + `PowerManager` hold the richer stats. The System panel is mostly plumbing.
- **Session actions exist**: the in-session QuickMenu already does FPS cap, suspend, brightness, screenshot, controller binding — Quick-Actions can call the same code paths.
- **Shared loopback (for the data panel)**: proot creates no network namespace, so guest `127.0.0.1` is the app's `127.0.0.1` — a future game-side client can reach the companion server directly. Guest launch env vars are already assembled (`WineUtils`/`GuestProgramLauncherComponent`), so `GN_COMPANION_*` discovery slots in the same path.
- **UI**: Jetpack Compose throughout; `PrefManager` for settings; per-game profiles already a pattern (`ControlsProfile`).

### DroidDeck lessons that shape the design

- Render the companion **inside the host app's own `Presentation`** — a separate bottom-screen app steals focus and can get the game killed (Thor Pip-Boy's warning). Here GameNative owns the session, so this is the only sane answer.
- **Panel bar at the top of the bottom screen** (DroidDeck's `BarRow`): tab-style panel picker + settings + close. Cheap, proven, better than swipe-only.
- **No fixed companion port** (DroidDeck): the port is part of each companion's link declaration (`CompanionLink(port, path)`), not a constant — avoids the documented port-collision crowd by construction. Our v1 server takes the same shape: it binds exactly the port carried in `GN_COMPANION_URL` (default 8987).
- **Stats refresh at ~1 Hz with a sparkline** (their `GameTelemetry` does exactly this: FPS history ring, CPU/GPU rows, thermals, bottleneck line).
- For the data-panel protocol: **hello with token (loopback is reachable by any app), complete state per topic (never diffs), commands with ids and results, visibility gating, stale-after-3s**. Adopt their protocol shape even though no mod targets it yet — it costs little now and avoids re-litigating it later.

## 3. MVP feature set

### F1 — Bottom-screen surface & lifecycle
- Compose `Presentation` on the Duo's bottom display; opened at session start (when enabled), closed at session end — same call sites that start/stop `PerformanceMetricsCollector`.
- `DisplayManager.DisplayListener` for display removed/changed (mirror `ExternalDisplaySwapController`).
- Device gating: feature is a no-op on devices without a built-in second display. Detection heuristic: non-default display that is not the external-presentation display, on supported models (Duo) — otherwise off in settings.
- **On by default** on the Duo: opens at session start (System panel first); global + per-game off switch.
- Top panel bar (Compose): **System · Touchpad · Data** + settings gear + close. Last panel + per-app default remembered (`PrefManager`).
- Never touches main-display focus/IME; game keeps its window.

### F2 — System panel (value on day one, every game)
- Game name + app id, FPS + frame-time sparkline (existing frame-time ring), 1% lows.
- CPU / GPU utilization, thermals, battery + charge state.
- Bottleneck hint (reuse `BottleneckClassifier` output).
- Subscribe to `PerformanceMetricsCollector` snapshots (expose an observable if it currently only logs). Refresh ~1 Hz like DroidDeck.

### F3 — Touchpad panel
- Host the existing `TouchpadView` (via `AndroidView`) on the bottom display, bound to the session `XServer`.
- Settings exposed on the panel / in settings: sensitivity, click behaviour (click / hold), two-finger scroll, simulated-touchscreen mode toggle (for games that want raw touch instead of a mouse cursor).
- **Four-finger tap: no-op** in the MVP (owner decision); its callback is already a hook, so phase 2 can map it to a macro without touching the widget.
- Verify `TouchpadView`'s init surface (screen info/rotation/scale) when integrating — it was built for the main-screen overlay, so a screen-info hook for the bottom display geometry is the main integration task.
- Non-goal for MVP: stick/virtual-gamepad mode (DroidDeck's PAD_MOUSE) — needs `sendVirtualGamepadState` integration; phase 2.

### F4 — Companion protocol v1 + generic Data panel (foundation)
- Transport: **WebSocket** at `ws://127.0.0.1:<port>/gncompanion/v1` + newline-delimited JSON over raw TCP on the same port (raw TCP is trivial for future Wine-side clients; WS *servers* inside Wine are not).
- Discovery: guest launch sets `GN_COMPANION_URL` (default `ws://127.0.0.1:8987/gncompanion/v1`), `GN_COMPANION_TOKEN` (random per launch), `GN_COMPANION_APPID`; same values written to a known prefix file. The server binds exactly the port in `GN_COMPANION_URL` — DroidDeck's per-companion link model, not a hardcoded constant.
- Security: token required in `hello` within ~2 s; loopback-only bind; size caps on frames/assets.
- Envelope `{"v":1,"type":…,"seq":n,…}`; game→host: `hello`, `declare{states{key:{type,unit,min,max}}}`, `state{topic,data}` (complete values), `asset{id:sha256,…}`, `event{toast}`, `result`; host→game: `welcome`, `visibility{visible,topics,hz}`, `command{id,name,args}`, `ping`.
- Generic Data panel renders declared keys (value/bar/list/image + buttons for commands), replays latest state on open, marks **stale after 3 s**; no connection → "no companion connected" + discovery env values (useful when authors write the first client).
- Ship a ~100-line C reference client so future SKSE/F4SE/ASI/BepInEx/SMAPI authors can adopt it in an afternoon. **No game adapters in the MVP** — those are phase 2, chosen per the Duo library.

### Non-goals for the MVP (phase 2+)
- **Quick actions / macros panel** — 8 programmable buttons firing input sequences (key/mouse via `XServer`) or session commands (screenshot, suspend, FPS cap), per-game profiles like `ControlsProfile`. Owner: skip the macro editor for the MVP; the panel bar leaves room for an **Actions** tab when it lands.
- Game-specific companion adapters (client mode to existing mod servers, DroidDeck `CompanionLink`-style per-manifest ports) — phase 2.
- Companion **packages** (`.gncompanion` zips, catalog, WebView) — phase 3.
- Stick/virtual-gamepad mode for the touchpad — phase 2.
- "Run on bottom" (guest programs on the bottom display).
- Screen mirroring of the game onto the bottom display.
- External-display-swap interplay (game out to a monitor → companion onto the main screen) — design around it, don't build it.

## 4. Implementation plan

New package: `app/src/main/java/app/gamenative/companion/`

| # | Task | Notes / files |
| --- | --- | --- |
| T1 | Surface & lifecycle | `CompanionPresentation.kt` (Compose `Presentation`), `CompanionDisplayController.kt` (DisplayListener + lifecycle, mirrors `ExternalDisplaySwapController`), panel bar. Hook the session start/stop call sites that drive `PerformanceMetricsCollector.start()/stop()`. `PrefManager` keys: enabled, default panel, per-appid panel, Duo model gating. |
| T2 | System panel | `SystemPanel.kt` + metrics subscription (add a snapshot Flow/observer to `PerformanceMetricsCollector` if it only logs). Sparkline from the existing frame-time ring; 1 Hz refresh. |
| T3 | Touchpad panel | `TouchpadPanel.kt` hosting `TouchpadView` via `AndroidView`; wire `XServer` + bottom-display screen info; settings plumbing (four-finger tap left as no-op hook). Integration test on the Duo early (this is the riskiest task). |
| T4 | Protocol v1 + Data panel | `CompanionServer.kt` (WS + NDJSON-on-TCP, token auth, size caps; reuse okio/OkHttp — verify deps), `CompanionEnv.kt` (per-launch token + `GN_COMPANION_*` at guest launch), `CompanionStateStore.kt` (per-topic latest state, seq, stale timer, asset cache), `DataPanel.kt` (generic renderer), C reference client. |
| T6 | Settings + docs | Game-settings toggles (companion on/off, per-panel on/off, per-mod command toggle), `docs/companion-protocol.md`, Python dev harness (in-guest) for authors. |

**Verification**
- Unit tests (JVM): protocol framing (WS + NDJSON detection), token handshake, state store replay/stale, `ActionExecutor` event sequencing, per-app profile selection.
- Manual on Duo: touchpad drives a game's mouse (cursor, click, scroll); System panel matches the QuickMenu numbers; session end closes the presentation and stops the server; session on a non-Duo device is unaffected.
- Regression: main display unaffected (frame times vs. no companion), external-display swap still works, QuickMenu still works with the companion open.

## 5. Decisions (owner, 2026-12-21)

1. Companion **on by default** on the Duo (System panel first); global + per-game off switch.
2. **Macro/quick-action editor skipped** for the MVP — phase 2 (see Non-goals).
3. Four-finger tap: **no-op** (hook kept for phase 2).
4. Port: follow **DroidDeck's model** — no fixed port; port travels with the companion link declaration. v1 default `GN_COMPANION_URL` is `ws://127.0.0.1:8987/gncompanion/v1`.
