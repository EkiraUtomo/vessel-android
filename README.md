# Vessel

Android Material 3 front-end for a line-delimited command-line tool.

## CLI Supply

This project does **not** include `app/src/main/assets/core/core.sh`. The developer supplies `assets/core/core.sh` before building the APK.

On first launch, `EngineProcess` copies `assets/core/core.sh` into:

```text
<filesDir>/core/core.sh
```

## How the CLI Is Launched

The app runs the tool inside `EngineService` (foreground service type `dataSync`) using `ProcessBuilder`:

```text
<nativeLibDir>/libbash.so <filesDir>/core/core.sh <subcommand> [flags]
```

Subcommands:

- `run --target <value> --instances <n> --profile <1-5> --metric-dir <dir>`
- `watch --metric-dir <dir>`
- `auto --instances <n> --profile <1-5> --metric-dir <dir>`
- `resolve --text <text>`

Environment variables:

- `HOME`: `<filesDir>`
- `PATH`: `<nativeLibDir>:/system/bin:/system/xbin`
- `TMPDIR`: `<cacheDir>`

Stdout lines prefixed with `EVENT|` are parsed by `split('|')` into `CliEvent` and dispatched into `StateFlow<CliState>`. Stderr is drained and dropped. Unknown `EVENT|` entries are silently ignored.

Stopping sends `SIGTERM` (`Process.destroy()`) and falls back to `SIGKILL` (`Process.destroyForcibly()`) after 2 seconds.

## Native Binaries

Place arm64-v8a binaries in:

```text
app/src/main/jniLibs/arm64-v8a/libbash.so
app/src/main/jniLibs/arm64-v8a/libbusybox.so
```

These binaries are **not** bundled here. To rebuild them for `arm64-v8a`:

1. **libbash.so** (statically linked `bash`):
   - Install Android NDK (r26+ recommended) and set `ANDROID_NDK_HOME`.
   - Set `CC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"`.
   - Configure GNU Bash with `--host=aarch64-linux-android LDFLAGS="-static" --without-bash-malloc`.
   - Run `make` and copy the resulting `bash` binary to `app/src/main/jniLibs/arm64-v8a/libbash.so`.

2. **libbusybox.so** (for `wget`, `nslookup`):
   - Use the same NDK `aarch64-linux-android26-clang` toolchain (or a static musl/aarch64 build).
   - Enable `CONFIG_STATIC=y` along with required applets (`wget`, `nslookup`).
   - Run `make` and copy the resulting binary to `app/src/main/jniLibs/arm64-v8a/libbusybox.so`.

`packaging.jniLibs.useLegacyPackaging = true` and `android:extractNativeLibs="true"` are configured so both binaries are extracted into `nativeLibraryDir` and executable.

## Saved Values Storage

Saved values are read and written directly by `SavedValuesStore` at:

```text
<filesDir>/.vessel/saved_values.conf
```

Line format:

```text
name|value|yyyy-MM-dd HH:mm:ss
```

Duplicates are prevented by checking existing `value` entries before appending.

## Metric Polling

Per-stream counter files written into `<cacheDir>/metrics` follow the naming pattern:

```text
count_<instance>_<stream>
```

`EngineService` polls this directory every 2 seconds while a session is active and computes total count, rate/s, elapsed seconds, and per-instance rows.
