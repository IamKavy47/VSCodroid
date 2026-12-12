# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [2.0.0-chroot]

### Changed

- Forked for rooted devices with a chroot Linux. The editor server now runs inside the user's
  `chroot-distro` Debian, started as root; the app is a launcher, a WebView and the extra key row.

### Removed

- Everything bundled or downloaded: Node, Python, Git, SSH, tmux, the patched VS Code server, the
  Ruby, Java, C++ and Codex toolchain packs, the Termux bridge, Android storage access and all
  build scripts for them. Install what you need in Debian.
