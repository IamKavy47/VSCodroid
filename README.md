# VSCodroid Chroot

A fork of [VSCodroid](https://github.com/rmyndharis/VSCodroid) for **rooted** Android devices
that already run a real Linux chroot (Debian under
`chroot-distro`).

Instead of bundling Node, Python, Git and toolchains, this app bundles **nothing**. It starts a
VS Code server inside your chroot as root and shows it in a full-screen WebView, with the
touch-friendly extra key row (Esc, Tab, Ctrl, arrows, brackets, trackpad) from the original.
The editor, terminal and explorer work directly on the Debian filesystem. You install the tools
you want (Python, uv, git, and so on) in Debian yourself.

- No bundled runtimes, no on-device toolchain downloads
- No Android storage permissions; the filesystem is the chroot
- Launch command, container name, port, folder and stop pattern are all editable

**Setup: [docs/CHROOT.md](docs/CHROOT.md)**

## Build

```sh
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17+ and the Android SDK (platform 37). The GitHub Actions workflow in
`.github/workflows/build.yml` builds the debug APK on every push.

## Status

The launch and stop shell logic has been exercised against a stand-in `chroot-distro`. The app
itself has not been run on a device by its author yet. Please report what breaks, with the
*Server log* output.

## Credits and licence

The key row, trackpad and WebView input handling come from VSCodroid (MIT). See `LICENSE` and `NOTICE.md`.
