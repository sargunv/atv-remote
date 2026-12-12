# ATV Remote

**A native Material 3 Expressive Android remote for Apple TV, powered by a Rust
Companion Link and AirPlay 2 / MRP bridge.**

- **Eyes-free navigation.** Full-surface relative trackpad with momentum glide,
  tap-to-select, press-and-hold, and hardware volume-button passthrough.
- **Siri push-to-talk.** Streams live Opus voice audio directly to Apple TV's
  Companion Siri endpoint with real-time waveform feedback and end-of-speech
  detection.
- **Live Now Playing & Up Next.** Artwork, title/episode metadata, scrubbing,
  skip/transport controls, and your Apple TV Up Next queue.
- **Apps, profiles & controls.** Searchable app launcher with native tvOS app
  icons, user account switching, Reduce Loud Sounds, Light/Dark appearance,
  Control Center, Screensaver, and physical Siri Remote battery status.
- **Android-native text entry.** Bridges tvOS Remote Text Input (RTI) to a real
  Android text field with Autofill / password-manager support (including Proton
  Pass), plus a Quick Settings tile and lockscreen `MediaSession` controls.

## Download

Get the APK from [Releases](https://github.com/sargunv/atv-remote/releases).
`v*` tags publish stable releases, and `snapshot` is a floating prerelease
replaced on every push to `main`.

To receive automatic updates:

- **F-Droid client:** open
  [ATV Remote's repo](https://code.sargunv.dev/atv-remote/repo) on your
  device, or scan its QR code with F-Droid:

  <a href="https://code.sargunv.dev/atv-remote/repo"><img src="https://code.sargunv.dev/atv-remote/repo/index.png" width="160" alt="QR code that adds ATV Remote's F-Droid repo"></a>

- **Obtainium (releases):**
  [add ATV Remote](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.sargunv.atvremote%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fsargunv%2Fatv-remote%22%2C%22author%22%3A%22sargunv%22%2C%22name%22%3A%22ATV%20Remote%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Afalse%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22releaseTitleAsVersion%5C%22%3Atrue%2C%5C%22versionDetection%5C%22%3Atrue%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22%5EATV-Remote-.%2A%5C%5C%5C%5C.apk%24%5C%22%2C%5C%22autoApkFilterByArch%5C%22%3Atrue%2C%5C%22trackOnly%5C%22%3Afalse%7D%22%2C%22overrideSource%22%3Anull%7D).
- **Obtainium (snapshots):**
  [add ATV Remote (snapshots)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.sargunv.atvremote%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fsargunv%2Fatv-remote%22%2C%22author%22%3A%22sargunv%22%2C%22name%22%3A%22ATV%20Remote%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22releaseTitleAsVersion%5C%22%3Atrue%2C%5C%22versionDetection%5C%22%3Atrue%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22%5EATV-Remote-.%2A%5C%5C%5C%5C.apk%24%5C%22%2C%5C%22autoApkFilterByArch%5C%22%3Atrue%2C%5C%22trackOnly%5C%22%3Afalse%7D%22%2C%22overrideSource%22%3Anull%7D).

## Quick Start

Requires [mise](https://mise.jdx.dev), Android SDK/NDK, and `cargo-ndk`:

```sh
mise install
rustup target add aarch64-linux-android x86_64-linux-android

# Cross-compile Rust UniFFI libraries and generate Kotlin bindings
mise run rust-android

# Run lints, formatting, and unit tests
mise run check
mise run test

# Build or install debug APK
mise run assemble
mise run install
```

## Releases

Signing keystores and passwords are encrypted in [`fnox.toml`](./fnox.toml) with
`age` and synced to GitHub Actions via `mise run secrets:push`.

- Push a `vX.Y.Z` tag to build a signed APK, publish a GitHub Release, and
  update the F-Droid repository.
- Run `mise run build:android:release` to build a locally signed release APK.

## License

Licensed under the [GNU Affero General Public License v3.0 or later](./LICENSE)
(`AGPL-3.0-or-later`).
