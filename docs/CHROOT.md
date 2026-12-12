# Setup guide

This app is a thin shell. It does not bundle Node, Python, Git or any toolchain.
It runs a VS Code server **inside your own chroot Debian** (as root, through
`chroot-distro`) and shows it in a WebView. The editor, its terminal and its file
explorer all work on the Debian filesystem directly.

```
[ app: WebView + key row ] --http://127.0.0.1:3000--> [ openvscode-server in Debian chroot ]
        |  su -c "chroot-distro command debian 'exec <server command>'"    ^
        +------------------------------------------------------------------+
```

## Requirements

- A rooted device (Magisk or KernelSU) that already runs `chroot-distro` with a Debian container.
- `chroot-distro` reachable from a root shell. If it is installed under Termux, the default
  host setup line adds Termux's `bin` directory to `PATH`. Change it in Settings if yours lives elsewhere.
- An arm64 Debian container (the default tarball below is arm64).

## 1. Check chroot-distro from a root shell

```sh
su
chroot-distro login debian        # should drop you into Debian
```

If that fails, fix it first. The app runs the same thing.

## 2. Install the editor server inside Debian

Inside the container (you install everything yourself; nothing is bundled):

```sh
apt update && apt install -y curl ca-certificates tar git procps
cd /opt
V=1.109.5   # check https://github.com/gitpod-io/openvscode-server/releases for newer
curl -fLO https://github.com/gitpod-io/openvscode-server/releases/download/openvscode-server-v$V/openvscode-server-v$V-linux-arm64.tar.gz
tar xzf openvscode-server-v$V-linux-arm64.tar.gz
mv openvscode-server-v$V-linux-arm64 openvscode-server
```

The release already contains the Node it needs, so you do not install Node. `procps`
provides `pkill`/`pgrep`, which the Stop button uses. Your own tools
(`python3`, `python3-venv`, `pip`, `uv`, CUDA-less ML libraries, vector databases,
and so on) are installed with `apt`/`pip` in the container as usual, and they are
what the editor's terminal and extensions see.

Using **code-server** instead? Install it, then in Settings set the server command to
`code-server --bind-addr 127.0.0.1:{port} --auth none` and the stop pattern to
`code-server.*{port}`. (`--auth none` is acceptable here only because it listens on
127.0.0.1.)

## 3. Open the app

1. Grant root when Magisk/KernelSU asks.
2. Tap **Start server and open editor**. The first start can take a minute.
3. The WebView opens `http://127.0.0.1:<port>/?tkn=<token>&folder=<folder>`.

Leaving the editor does not stop the server (Back twice leaves; the notification has a
Stop button). If the app is killed, the server usually keeps running and the next
start adopts it.

## Settings

| Field | Default | Meaning |
|---|---|---|
| Container name | `debian` | `{distro}` |
| Port | `3000` | `{port}` |
| Folder | `/root` | `{folder}`, a path **inside** the chroot |
| Launch command | `chroot-distro command {distro} {command}` | runs as root on the host; `{command}` is the server command, quoted as one argument |
| Host shell setup | `export PATH=/data/data/com.termux/files/usr/bin:$PATH` | runs right before the prefix |
| Server command | `/opt/openvscode-server/bin/openvscode-server --host 127.0.0.1 --port {port} --connection-token {token}` | runs inside the chroot |
| Stop pattern | `server-main.js.*--port {port}` | regex used by `pkill -f` |

This targets chroot-distro 2.x (the Magisk module by YasserNull), whose `command` takes exactly
two arguments: the container and **one quoted command string**, run with `su - root -c` inside
the chroot. It has no `--` separator, and `login` takes no command. The launch line the app runs is:

```
<host setup>; chroot-distro command debian 'exec <server command>'
```

`{token}` is a random 64-character hex string generated on first run and kept in the
app's private storage. It is passed to the server as `--connection-token` and put in the
WebView URL, and it is masked in the log.

## Security notes

- The server listens on `127.0.0.1` only, and requires the token. Other apps on the
  device can still reach loopback ports, which is why the token matters; do not switch the
  server to `--without-connection-token`.
- The editor runs as **root inside the chroot**, and the chroot-distro container is
  not a security boundary against root. Anything in the editor's terminal can do what
  root can do on that container.
- Settings are commands that run as root. They are only editable inside the app.

## Troubleshooting

- **"Could not run su"**: the app has not been granted root.
- **"unknonwn parameters" or "busybox: invalid option -- c"**: the launch command is in the wrong
  shape for your chroot-distro. Use `chroot-distro command {distro} {command}` (the default).
  `login` cannot run a command, and `--` is not accepted.
- **Exits with code 127**: `chroot-distro` is not on the root `PATH`. Fix *Host shell setup*.
- **Times out after 180 s**: open *Server log*. Usually the server path is wrong, or
  `procps`/the tarball architecture does not match.
- **Stop does nothing**: install `procps` in the container, or adjust the stop pattern.
- **Page loads but is blank/401**: the server was started with another token. Press Stop,
  then Start again.
