# Vessel

Android Material 3 front-end for a line-delimited command-line tool running inside a headless `proot-distro` Arch Linux environment.

## First-Run Bootstrap (`proot-distro` + Arch Linux)

On first launch, `BootstrapScreen` runs `BootstrapManager` headlessly:

1. Downloads and extracts the aarch64 bootstrap runtime into `<filesDir>/usr`.
2. Installs `proot` and `proot-distro` inside the prefix.
3. Runs `proot-distro install archlinux`.
4. Verifies `proot-distro login archlinux -- bash -c "exit 0"` and writes `<filesDir>/.vessel/bootstrap_ready`.

No terminal UI, ANSI escapes, or raw logs are shown.

## Uploading `core.sh` Directly

You can upload your `core.sh` directly from the **Upload core** button on the Home screen.

- `CoreManager` copies the selected file to `<filesDir>/core/core.sh`, normalizes CRLF to LF line endings, and marks it executable.
- If `app/src/main/assets/core/core.sh` is bundled at build time and no file has been uploaded yet, it is copied as a fallback.

## How the CLI Is Launched

When Arch Linux is ready, `EngineProcess` executes:

```text
<filesDir>/usr/bin/proot-distro login archlinux \
  --bind <filesDir>/core:/root/core \
  --bind <cacheDir>/metrics:/tmp/metrics \
  -- bash /root/core/core.sh <subcommand> [flags]
```

Subcommands:

- `run --target <value> --instances <n> --profile <1-5> --metric-dir /tmp/metrics`
- `watch --metric-dir /tmp/metrics`
- `auto --instances <n> --profile <1-5> --metric-dir /tmp/metrics`
- `resolve --text <text>`

If Arch Linux is not yet installed, execution falls back to `<nativeLibDir>/libbash.so`, `<filesDir>/usr/bin/bash`, or `/system/bin/sh`.

Stdout lines prefixed with `EVENT|` are parsed by `split('|')` into `CliEvent` and dispatched into `StateFlow<CliState>`. Stderr is drained and dropped.

Stopping sends `SIGTERM` (`Process.destroy()`) and falls back to `SIGKILL` (`Process.destroyForcibly()`) after 2 seconds.

## Native Binaries (Optional / Android 10+ W^X)

On Android 10+ (API 29+), executing downloaded binaries directly from `filesDir` can be blocked by SELinux W^X restrictions on some devices. For full compatibility, place prebuilt `arm64-v8a` binaries in `app/src/main/jniLibs/arm64-v8a/`:

- `libproot.so`
- `libproot-loader.so` (passed automatically as `PROOT_LOADER`)
- `libbash.so` (fallback when Arch Linux is not yet set up)
- `libbusybox.so` (optional)

`packaging.jniLibs.useLegacyPackaging = true` and `android:extractNativeLibs="true"` are configured so any bundled `.so` binaries are extracted into `nativeLibraryDir`.

## Saved Values Storage

```text
<filesDir>/.vessel/saved_values.conf
```

Line format: `name|value|yyyy-MM-dd HH:mm:ss`
