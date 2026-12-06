---
name: reflex-cli
description: Drive the DeepLink Launcher app headlessly through its ViewModels (no emulator, no UI) with the Reflex CLI, and write behavior tests. Use when changing screen logic, reproducing a bug, or verifying a feature end to end.
---

# Reflex CLI

The app's ViewModels run on the JVM with fixtures at the OS edges (device bridge, clipboard, analytics,
in-memory database). You see what a user sees (`state`) and do what a user does (`actions`).

## Loop: ls → do → ls

Start one persistent session (Gradle startup costs ~3 s; commands inside the session take milliseconds):

```bash
./gradlew -q :tools:reflex-cli:run
```

Then write one JSON command per line on stdin; each line gets one JSON response:

| Command | Effect |
|---|---|
| `{"cmd":"ls"}` | focused screen: `name`, `stack`, `state` (JSON), `actions` (name → params) |
| `{"cmd":"do","action":"InputChanged","args":{"text":"myapp://x"}}` | run an action listed by `ls` |
| `{"cmd":"fixture","launchable":["myapp://x"],"clipboard":"myapp://y"}` | links the fixture device can open; clipboard content |
| `{"cmd":"guard"}` | process/network access attempted since the last call (must be empty) |

Rules:
- Only send actions that the last `ls` listed. `back` belongs to the navigation container and shows up on any screen above the root.
- Entities are referenced by `id` (read it from `state`), never by object.
- After an action, `ls` again before deciding the next step. State updates are asynchronous: if the
  change is not there yet, `ls` again rather than assuming it failed.
- A link is only "launchable" if you registered it with `fixture`; otherwise launching fails like a device with no handler.

## Behavior tests

Journeys live in `tools/reflex-cli/src/jvmTest` and use the same vocabulary (`act`, `expect`, `type`, `launchNew`
in `ReflexTestDsl.kt`). Run them with:

```bash
./gradlew :tools:reflex-cli:jvmTest
```

Write a journey for every behavior change. Expect on state, never on timing: `expect` polls for up to 2 s.

## Adding a screen

A screen becomes visible to the CLI when its feature impl contributes a `ReflexNodeFactory`
(see `feature/home/impl/src/jvmMain/.../reflex/HomeReflexNodeFactory.kt`):
- the node lives inside the feature `impl`, next to the ViewModel (it may use `internal` types);
- `state()` exposes everything the screen shows; `actions` map JSON to ViewModel actions with no extra logic;
- call `scope.keepSubscribed(vm.uiState)` so `stateIn(WhileSubscribed)` state stays live;
- bind it in the jvm DI module: `single { MyReflexNodeFactory() } bind ReflexNodeFactory::class`.

Screens without a factory appear as opaque nodes (name and route arguments, no actions).

Design and roadmap: `docs/reviews/2026-11-07-reflex-study.md`, `docs/reviews/2026-11-07-reflex-modularization-at-scale.md`.
