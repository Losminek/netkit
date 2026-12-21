# NetKit

**English** · [Česky](README.cs.md)

Network toolkit for Android 10+: Wi-Fi analyzer, LAN scanner, SSH client and Wake-on-LAN
in one app. Kotlin and Jetpack Compose, Czech and English UI, no account, ads or analytics.

## Features

- Overview of the active network, Wi-Fi signal and mobile connection (dual SIM), with guided connection diagnostics and shareable results.
- Wi-Fi spectrum, channels, security and live signal charts.
- LAN device discovery, ping, DNS records, TCP ports, traceroute, subnet calculator, Web/TLS and RDAP.
- Query a DNS server of your choice, discover MikroTik and Ubiquiti neighbours and keep a per-network inventory with names, notes and new or missing devices.
- SSH profiles with host key verification, cleartext Telnet, and USB serial consoles share a terminal. USB adapters include FTDI, CP210x, CH34x, PL2303 and CDC-ACM.
- SSH sessions in the background, SFTP, snippets, local and SOCKS5 forwarding, ProxyJump, tunnel-only profiles and an optional lock. Preview multiline pastes and set a delay between lines.
- Wake-on-LAN from the app or widget, with optional VPN routing for custom targets and JSON/CSV import and export. Device shortcuts and a signal Quick Settings tile.
- Home screen widgets for network status, mobile network, public IP, reachability, speed, SSH and Wake-on-LAN, in system, dark, light or transparent style.
- Recent tools in the tool directory, two-column Overview and Spectrum in landscape, and Settings accessible from every main tab.
- Colour schemes including dynamic colours (Android 12+) and pure black for the dark theme.
- Speed tests via LibreSpeed, M-Lab NDT7 or your own iperf3 server, with history.
- Configuration backup to a single file, password-encrypted by default.
- Optional public IP and provider lookup (Cloudflare, Team Cymru).

**Scan only networks you own or are explicitly allowed to test.** External services see your
public IP address; a speed test can transfer a lot of data.

## Download

Signed APK from [GitHub Releases](https://github.com/Losminek/netkit/releases/latest) or the
[project page](https://www.daniel.losak.cz/netkit) (checksums and install steps). Automatic update checks can be turned off. You choose when to install an update.

Signing certificate SHA-256, check with `apksigner verify --print-certs netkit-X.Y.Z.apk`:
`74:F3:95:FD:D9:FC:58:98:BF:20:0E:C4:23:5B:66:67:05:D1:35:9D:66:0C:84:5C:04:29:70:EF:08:D5:CB:8C`

Privacy policy: <https://www.daniel.losak.cz/netkit/privacy>.

## Build

Requires JDK 21, Android SDK Platform 37.1 and Build Tools 36.0.0.

```bash
export JAVA_HOME="<path-to-jdk-21>" ANDROID_HOME="<path-to-android-sdk>"
./gradlew --no-daemon --dependency-verification strict testDebugUnitTest :shared:allTests lintDebug assembleDebug
```

`assembleDev` builds `cz.netkit.app.dev`, which installs next to the release app.
Project documentation in [`docs/`](docs/) is in Czech ([toolchain](docs/toolchain.md),
[architecture](docs/architektura.md), [security](docs/bezpecnost.md)).

## License

NetKit is licensed under the [Apache License 2.0](LICENSE). Third-party components keep their
own licences: [NOTICE](NOTICE) and [licence inventory](docs/project-license-inventory.tsv).
Report vulnerabilities privately as described in [SECURITY.md](SECURITY.md).
