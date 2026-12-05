# atv-remote

Native Android Apple TV remote built with Kotlin, Jetpack Compose (Material 3
Expressive), and a Rust UniFFI bridge over the `ratv` crate.

## Project map

- `rust/atv-ffi/` — Thin UniFFI wrapper around `ratv` (Companion Link, RTI
  keyboard, AirPlay 2 / tunneled MRP) compiled for Android ABIs via `cargo-ndk`.
- `app/` — Android application (`dev.sargunv.atvremote`):
  - `data/` — Native `NsdManager` mDNS discovery, encrypted credential storage,
    and the Apple TV connection over the UniFFI client. `AtvSessionManager`
    derives one connection flow per selected device and credentials
    (`flatMapLatest`), and publishes state derived from it. `DeviceSession` owns
    everything tied to one connection (handles, loaded data, its coroutines).
    JVM tests drive both with fakes in `app/src/test/.../data/SessionFakes.kt`.
  - `service/` — Foreground media & keyboard-focus bridge (`MediaSession`,
    lockscreen controls, keyboard notification, Quick Settings `TileService`).
  - `ui/` — Material 3 Expressive Compose UI: tactile trackpad & D-pad, Now
    Playing with artwork and live scrubber, native Android Autofill/Proton Pass
    keyboard sheet, Apps & User Profiles sheet, pairing flow.
- `scripts/build-rust-android.sh` — Cross-compiles `libatv_ffi.so` and generates
  UniFFI Kotlin bindings.
- `mise.toml`, `hk.pkl`, `dprint.jsonc` — Pinned toolchain, lint hooks, and
  formatting config.

## Dev tool commands

- `mise install` — Install pinned Java, Rust, hk, dprint, jactionlint, and git
  hooks.
- `mise run check` — Run all `hk` checks (`dprint`, `cargo-clippy`,
  `jactionlint`).
- `mise run fix` — Auto-fix formatting and lint issues.
- `mise run rust-android` — Build Android `.so` libs and regenerate UniFFI
  Kotlin bindings.
- `mise run assemble` — Build debug APK (runs `rust-android` first).
- `mise run install` — Build and install debug APK onto a connected Android
  device.
- `mise run test` — Run Rust and Android JVM unit tests.
- `mise run build:android:release` — Build a signed Android release APK using
  the key from `fnox.toml`.
- `mise run secrets:push` — Sync encrypted signing secrets from `fnox.toml` to
  GitHub Actions repository secrets.

## Project invariants

- Never commit personal home details (Apple TV credentials, LAN IPs, device IDs,
  or names).
- Keep `unsafe_code = "forbid"` in `rust/atv-ffi` (except where UniFFI macro
  expansion requires default safety).
- All formatting is owned by `dprint` (`ktfmt` Google style 100ch for Kotlin,
  `rustfmt` 2024 for Rust, `oxc` for JSON/TOML/YAML/Markdown).
