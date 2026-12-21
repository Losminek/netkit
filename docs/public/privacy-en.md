# NetKit — privacy policy

**English translation for convenience. The binding Czech text is published at
<https://www.daniel.losak.cz/netkit/privacy>. Effective date for version 2.2.0: 20 December 2026.**
Controller and contact: Daniel Lošák, info@losak.cz.

Technical source for the Android 2.2.0 policy published on the website on 20 December 2026.
A sentence about the custom DNS server address in exports (section 3) was added here and on the website later that day.
Numbered D references link to technical evidence and are omitted on the website.
If the texts differ, the Czech website prevails.

## 1. Why NetKit uses data

NetKit is a tool for diagnosing and managing networks you own or have permission
to use. It has no user account or server for storing your profiles. It contains
no advertising, usage analytics or automatic crash reporting to the author.
Some features communicate with devices on your network or with the internet
services described below. A connection's recipient sees its source IP address,
time and traffic metadata.
[D01](data-toky.md#d01), [D09–D17](data-toky.md#d09)

## 2. What is stored in the app

The app's private storage contains Wake-on-LAN devices (including MAC and target),
SSH profiles (name, address, username, startup command), public keys and SSH
server trust records. The app does not encrypt this metadata. Do not put
passwords in names, notes or startup commands.
[D02](data-toky.md#d02), [D03](data-toky.md#d03)

A password is saved if you choose to remember it. Saved SSH passwords and private
keys are stored in files encrypted with AES-GCM; Android Keystore protects the
encryption key. Hardware protection depends on the phone. Secrets are also
held temporarily in memory while in use. The app does not delete the original
file when you import a key.
[D04](data-toky.md#d04), [D18](data-toky.md#d18)

Speed history retains the latest 20 results, time, server, network type and available
Wi-Fi details including network name (SSID), frequency, signal and link rate.
The custom LibreSpeed URL, the last iperf3 host and port, acknowledgement of the M-Lab notice and app settings
are also stored. Automatic LAN discovery consent is associated with a network
using a local HMAC fingerprint; the SSID itself is not readable in that consent record.
[D05](data-toky.md#d05), [D06](data-toky.md#d06)

Single-target tools share a local history of up to 10 recent targets (IP addresses,
hostnames, DNS names, ASNs or URLs) and up to 30 favourites with optional labels on the phone.
URL history includes the path. Saving a full URL as a favourite also keeps its query and fragment.
You can clear the history in Settings or from the menu next to the target field, and remove
individual favourites. The tool directory separately remembers the names of the three most recently opened tools. This list is excluded from backups. [D29](data-toky.md#d29)

Speed history also includes iperf3 measurements with the name or address and port
of your server. In Settings you can separately forget the last iperf3 server and delete
both histories. SSH profiles also store snippets (named text to send to
the terminal), port forwarding rules (`-L`), the SOCKS proxy option (`-D`) and the jump
host choice (ProxyJump). The app does not encrypt these either, so do not put passwords
in snippets.
[D28](data-toky.md#d28), [D30](data-toky.md#d30)

Lists of devices found by Wi-Fi and LAN scans, live charts, public IP, and cellular card data
are normally held in memory. Only these exceptions are stored persistently: optional LAN inventories, selected Wi-Fi
details with speed measurements (see above), local snapshots of the Network status, Mobile
network, Public IP, Speed, and Target reachability widgets (see below), exports you create, and
Wake-on-LAN devices you create from the detail of a device found in a LAN scan (the name,
address, and MAC are saved only after you confirm the form). No other cellular card data is
stored (section 7). NetKit reads byte counters for the traffic chart, not the contents of other
people's packets.
[D07](data-toky.md#d07), [D08](data-toky.md#d08), [D15](data-toky.md#d15)

You can enable a LAN inventory for an individual network when its SSID and gateway are known.
A private file on your phone then retains the network label (usually its SSID), IPv4 addresses,
MAC addresses available from NetBIOS, discovered names and their sources, first and last sightings,
and your labels and notes. The file is not separately encrypted. The inventory is updated after a completed scan. Enabling it does not start a scan or background monitoring. When you stop recording, you can keep or delete the inventory.
Forget one device in its detail view, or delete one or all inventories in Settings.
[D35](data-toky.md#d35)

The network status widget shows the latest signal and link readings, gateway latency,
speed test result and, without Wi-Fi, the mobile operator, network type and signal
strength on your home screen. It saves the Wi-Fi name and the public IP with its
provider to its snapshot only if you enable the respective options. It hides both on
the lock screen. Refreshing the widget reads radio information without sending network
requests. Only when both the widget's public IP option and public IP lookup in Overview
are on, tapping refresh or saving the widget settings looks up the public IP the same
way Overview does; with the Wi-Fi name option on, the app reads the name at that moment,
which the system records as location access. Widget picker previews contain sample
data only. People who can see your home screen can see the names you chose for your
Wake-on-LAN widget and pinned device or profile shortcuts. The signal tile opens Overview.
The Mobile network widget reads its data while Overview is open, when you tap refresh or
when you save the widget settings. Your phone makes no network request for this. For each SIM it keeps the local slot index, operator, network type,
signal strength and quality, and measurement time on your phone. If the system supplies the
channel and its radio technology, the widget also saves the serving cell band (such as B3),
when it was observed and whether it is an estimate. The widget does not request location for
this. It does not store channel numbers, cell identifiers or SIM numbers. The Public IP widget shows the public IPv4/IPv6 and provider looked up by Overview
or by a tap on the widget, and only while public IP lookup is on; turning the lookup off
deletes its copy. It shows neither the address nor the provider on the lock screen. Its copy
button puts the address on the clipboard.
[D15](data-toky.md#d15), [D26](data-toky.md#d26)

The Wake-on-LAN (multiple devices), SSH, Speed and Target reachability widgets show the device, profile
and target names you chose and the latest results on your home screen. The SSH widget stores no address,
user or key, and you always confirm the connection in the app (including the SSH lock). The speed test
button opens the app and starts the test with the same prompts and consents as in the app. On tap, and
about every 30 minutes if you turn it on, the Target reachability widget pings or opens a TCP connection
to the chosen targets and resolves their names through the active network's DNS. Check only your own
networks and devices.
[D32](data-toky.md#d32)

## 3. Network diagnostics, Wake-on-LAN and SSH

DNS queries contain the name or IP being looked up and go to the relevant network's
resolver (and potentially further DNS servers). Ping, traceroute and port tests
send probes to selected targets. Device discovery also uses mDNS, SSDP and NetBIOS.
Automatic LAN discovery starts only after your consent for that network; you can
also search manually. UPnP descriptions are fetched using unencrypted HTTP only
from a validated address of a discovered device in your own subnet. These probes
and local discovery protocols are not encrypted; DNS encryption depends on the
resolver and route used.
[D09](data-toky.md#d09), [D10](data-toky.md#d10)

The live Overview automatically measures gateway and internet latency (default
target `1.1.1.1`, Cloudflare) and DNS latency (default name `one.one.one.one`).
Probes run while the live Overview is active and stop when you leave it or put
the app in the background. You can change the targets. Disabling public IP lookup
does not disable these probes.
[D16](data-toky.md#d16)

On your request, connection diagnostics sends a DNS query for the name configured in Overview and pings the selected target on the active network. On Wi-Fi it also pings the gateway. Android supplies the captive portal status. The result stays in memory. If you share it, the selected app receives the conclusion, step outcomes and any local interface and gateway addresses.
[D34](data-toky.md#d34)

When you start Neighbours, the app sends unencrypted MNDP and Ubiquiti broadcasts on the connected Wi-Fi network. Replies may contain device IP and MAC addresses, names, models, system versions, interfaces and uptime. Results stay in memory. You can copy an address to the clipboard.
[D33](data-toky.md#d33)

Wake-on-LAN sends an unencrypted packet containing the target device's MAC address
to your selected destination or broadcast address. It can optionally check for
a response. By default, the packet and target DNS lookup use Wi-Fi outside the VPN. If you enable
Allow VPN for a custom target, the active VPN resolves the name, or Wi-Fi does when no VPN is connected.
Addresses in the connected Wi-Fi subnet receive the packet via Wi-Fi, even on another network using
the same address range. Other addresses require an active VPN with a route to the target. The VPN
may run over mobile data. Response checks use the same network as the packet. Wake-on-LAN JSON exports and configuration backups include the VPN option. CSV exports omit it.
[D11](data-toky.md#d11)

Tapping Wake in the widget sends the same Wake-on-LAN packet. If the device uses
SecureOn, its password is stored encrypted using Android Keystore. The packet carries
the password in cleartext and device exports omit it. Manual service identification
sends unencrypted NTP, DNS or SNMPv2c probes to the local device you select. An SNMP
community is sent in cleartext only if you enter one. The app does not save it.

SSH sends the username, authentication data required by the selected method,
commands and terminal input to the selected server over an encrypted SSH
connection with server key verification. The private key is used locally for
authentication and is not sent to the server as a file. SSH uses the system
network route, including a VPN if present. The server operator may keep its own
session records. When changing the host, port or username, you choose whether to keep the saved password for the new destination or delete it. For older devices you can allow weaker algorithms locally for an individual profile. Imports and restores do not transfer this permission. Tunnel-only mode opens the configured forwards without opening a shell or sending the startup command.
[D12](data-toky.md#d12)

With ProxyJump, you also choose the intermediate (jump) SSH servers; each of them sees the
address and port of the next hop. Local port forwarding (`-L`) and SOCKS5 (`-D`) listen only on
the phone's `127.0.0.1` for the duration of the session, and their traffic is carried encrypted
to the SSH server, which then connects to the selected destination. Other apps on the phone can
connect to the local port. Encryption from the SSH server to the destination depends on the destination service.

Saved commands (snippets) are readable in
the app and in SSH profile exports. Optional session logging writes server output, including
any input echoed by the terminal, to a file you select. When you paste multiple lines from the clipboard, the preview stays in memory. After confirmation, the remote device receives the text. The optional log can capture it if the device echoes it back. The log may contain sensitive data. [D30](data-toky.md#d30)

SFTP transfers only files you select. File names and contents travel over an encrypted connection
between your phone and your SSH server.
For uploads and downloads, you select the file or storage provider in the system file picker.
The provider may be a cloud service. [D12](data-toky.md#d12)

Telnet sends all terminal input, including passwords and commands, to the selected server in clear text.
The profile stores its name, destination, port and warning preference. You enter credentials in the live session.
For serial consoles, the device on the selected USB port receives the input. Android controls access to the selected USB adapter. [D31](data-toky.md#d31)

By default, DNS records sends the name and record type to the active network’s resolver. If you enter the IP of another DNS server, that server receives the unencrypted query on port 53 over UDP and, for a truncated response, over TCP. The route depends on the server address. Queries to a local server can use Wi-Fi outside the VPN. The resolver address you enter is excluded from history, preferences and backups. It is part of the result, so it is included when you export, copy or share that result.
Choosing to compare sends the same query to the Wi-Fi resolver outside the VPN and may
disclose an internal name to that resolver. Comparison is available only when no custom DNS server is entered. In Web/TLS the chosen server and redirect
destinations receive your source IP, request time, the client identifier `NetKit/<version>` and the requested path including query
parameters. HTTP sends these details in cleartext. Starting RDAP sends the public IP
or ASN you entered to rdap.org and the regional registry over HTTPS. Both also receive the client identifier `NetKit/<version>`.
A private individual operates rdap.org. The operator says the service does not log individual
queries. It aggregates statistics by source network (/24 for IPv4, /48 for IPv6), user agent,
HTTP response code and HTTP origin. NetKit does not verify how long regional registries
retain data. [Operator’s privacy information](https://about.rdap.org/)

Disabling public IP
lookup also disables RDAP. Results stay in memory. You can export DNS records yourself.
[D23](data-toky.md#d23), [D24](data-toky.md#d24), [D25](data-toky.md#d25)

## 4. Speed tests

When you start an iperf3 test, the server you select sees the source IP, test
parameters and results. Parameters, test traffic and results travel over unencrypted
TCP. The app saves the last host and port for your next test. The result and its
destination also appear in local measurement history. A diagnostic report includes a public
address or name of the server only with your consent. The server operator determines
what it retains. [D28](data-toky.md#d28)

A test starts on your action and may transfer large amounts of data, including
over a mobile network. The selected LibreSpeed server (the `rychlost.zelina.eu`
preset or your own HTTPS URL) sees the public source IP, test time and traffic,
and client/version identification. The app uses HTTPS, does not upload stored
history or a list of Wi-Fi networks, and does not call LibreSpeed's telemetry
endpoint. Its `getIP.php` lookup does not request ISP lookup using `isp=true`.
This does not guarantee that the server operator keeps no access logs.
[D05](data-toky.md#d05), [D13](data-toky.md#d13)

NDT7 uses HTTPS to locate an M-Lab server and encrypted WSS for measurement.
M-Lab receives the public IP, results and connection metadata including the
client/version and time. **M-Lab publishes results including the public IP and
retains them long term.** NetKit requires acknowledgement of a notice before
the first test. See [M-Lab's privacy policy](https://www.measurementlab.net/privacy/)
for details and a contact for requests.
[D14](data-toky.md#d14)

## 5. Public IP and provider

Public IP lookup is enabled by default while Overview is open. NetKit calls
Cloudflare over HTTPS at `1.1.1.1/cdn-cgi/trace` and
`[2606:4700:4700::1111]/cdn-cgi/trace`. Cloudflare sees the public IP, time and
User-Agent `NetKit/<version> (Android)`. The request adds no cookies or installation identifier.

To identify the provider, NetKit sends DNS TXT queries to `asn.cymru.com`.
The query contains the public IP in reverse notation and then the autonomous
system number (ASN). The active network's resolver and Team Cymru therefore
receive those details. Overview can reuse an in-memory result on the same network for up to 10 minutes. If the provider lookup gets no answer in time, Overview and the widget show the available IP. A subsequent lookup can retry sooner. “Look up public IP” in the Connection card menu disables the feature,
cancels ongoing queries, clears the result from memory and deletes any copies of the
public IP kept for the widgets. It does not delete
records held by recipients.
[D15](data-toky.md#d15)

## 6. Update checks and opening websites

When checks are enabled, NetKit automatically fetches a `latest.json` file over HTTPS
in the foreground at process startup, at most once per 60 minutes, and on later foreground returns at most once per 24 hours: first from
`https://www.daniel.losak.cz/netkit/latest.json` and only after an error or invalid answer from
GitHub Releases (`https://github.com/Losminek/netkit/releases/latest/download/latest.json`;
GitHub redirects to its storage `release-assets.githubusercontent.com`). Checks are enabled
by default; About provides a “Check for updates” toggle and a manual “Check now” action.
The request carries no cookies, device identifier or network details. The author's website,
its Cloudflare hosting and, if used, GitHub see the public source IP, time, requested path
and User-Agent `NetKit/<version>`. Stored locally: the setting, time of the last attempt and
success, which source answered last, the last valid `latest.json` and a hidden version.
GitHub's [privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement) applies to GitHub.
[D17](data-toky.md#d17)

The app does not download or install APKs itself. A selected update link opens
the author's website or GitHub in a browser. Opening a device's web administration
page also uses a browser. Browser settings and the visited website's policies
apply to these visits. The open-source licences screen in About works offline.
[D22](data-toky.md#d22)

## 7. Permissions and mobile networks

Network and Wi-Fi access support diagnostics and connections. Precise and
approximate location permissions are requested for Wi-Fi scanning and access
point details; NetKit does not obtain GPS coordinates or track background location.
An already granted location permission may also expose the operator name in the
system's mobile network service state.
Manual neighbour discovery uses the `CHANGE_WIFI_MULTICAST_STATE` permission to receive local discovery packets over Wi-Fi for the duration of the search.
[D20](data-toky.md#d20), [D33](data-toky.md#d33)

On supported Android versions, NetKit requests notification permission on the first
connection. A foreground service keeps SSH, Telnet and USB serial sessions connected.
You can disconnect them all from the notification. The private notification shows the
count and profile names, including a server address if you used it as a profile name.
The public lock screen notification only indicates a running session. Without the service,
a five-minute background limit applies.
[D20](data-toky.md#d20)

The optional SSH lock (since version 2.0.0, off by default) uses system authentication with
biometrics or your screen lock. NetKit receives only the result, never biometric data, and
nothing is sent anywhere for it. [D20](data-toky.md#d20)

`READ_PHONE_STATE` supports displaying both SIMs and the network type; it is
requested from the mobile card. `READ_BASIC_PHONE_STATE` supports basic network
type information without a separate dialog. The mobile card uses the operator
name, local SIM index/slot, network type, signal strength, roaming and service
state. **It does not read phone numbers, IMEI, IMSI or ICCID**, or call contents
or history. Cellular card data is not sent externally. The local snapshots of the Network status
and Mobile network widgets keep the local SIM index, operator, network type, and signal strength
and quality. Mobile network can also keep the serving cell band (section 2).
[D08](data-toky.md#d08), [D20](data-toky.md#d20), [D26](data-toky.md#d26)

The expanded "Cell detail" (from version 2.0.0) uses the already granted precise
location and phone permissions to read the serving and neighbour cells: band,
channel (EARFCN/NR-ARFCN), PCI, cell ID, TAC, channel bandwidth, timing advance and
signal strength. A cell ID with its TAC can reveal an approximate location, so this
data is **processed on the device only**: it is shown, kept in memory only while the
detail is open and never stored, exported, shared, sent out or included in the
diagnostic report.
[D08](data-toky.md#d08)

## 8. Exports and backups

Data is passed to a file, clipboard or another app when you export, copy or share.
The selected storage provider may be a cloud service. WoL and LAN exports can
contain device addresses and names; Wi-Fi scan and walk log exports contain names
and identifiers (SSID, BSSID) of nearby networks, signal levels and your place marks; SSH profile exports contain no saved passwords
or private keys, but do include profile details, startup commands, readable command snippets,
forwarding rules and the jump host choice. Shared
terminal contents may include sensitive information. You choose the destination.
[D18](data-toky.md#d18)

The diagnostic report in Overview includes connection details and recent measurements.
Only when you choose to copy, share or save the report does NetKit send it to the
clipboard, the app you select or a text or JSON file. The options to include the SSID,
BSSID and public addresses are off by default. The public IP/ASN, publicly routable
addresses, the private DNS hostname and the address of your own iperf3 server outside the
local network are included only when you turn on "Include public addresses". [D27](data-toky.md#d27)

You can create a configuration backup in Settings, only on your request, in a file you select.
By default it is encrypted with a password you enter. It contains connection profiles, snippets,
forwarding rules, trusted server keys, WoL devices, tool presets and favourite targets, speed test
servers and appearance settings. Saved SSH passwords, private keys, SecureOn passwords, SOCKS
credentials, measurement history and consents are not included. If you turn encryption off,
anyone who gets the file can read it. [D18](data-toky.md#d18)

Device inventories are selected by default for encrypted backups. You can opt in for a plaintext
backup. Selecting inventories includes all saved networks and their labels and notes. The local
network fingerprint and consent to recording stay on the phone. Shared results, widgets, the diagnostic report and live scan exports do not read inventories. On another phone you manually attach the restored inventory
to the network. Delete exported backup copies at the storage provider you chose.
[D35](data-toky.md#d35)

NetKit's Android configuration disables system backup and transfer of the app's
private data to another device. This does not cover files you export to other storage.
[D19](data-toky.md#d19)

## 9. Your controls and deletion

You can revoke permissions in Android settings, revoke automatic LAN discovery
consent, disable public IP lookup and update checks.
You can delete saved WoL devices, SSH profiles and snippets, unused SSH keys and speed history
in the app. In Settings you can separately clear iperf3 results, forget the last host
and port and clear the tool target history; the target field menu clears it too. Remove favourites individually
by unchecking their stars. To remove all local data including settings and archives, clear the
app's storage in Android or uninstall it.
[D21](data-toky.md#d21), [D17](data-toky.md#d17)

In Settings you can delete one network’s inventory or all inventories. You can forget an individual device in its detail view. Automatic discovery consents are managed separately.
[D35](data-toky.md#d35)

Delete exports and original imported keys separately where you saved them.
Deleting local history does not remove data already received by a remote server
or published by M-Lab. Send requests about that data to the relevant operator.
[D18](data-toky.md#d18), [D14](data-toky.md#d14)

## 10. Controller, legal basis, rights and changes

Controller: Daniel Lošák, contact info@losak.cz. You can send data protection requests and
confidential vulnerability reports to the same address. Do not put secrets or personal data
into public reports.

The author is a controller only for data received by his website (update checks and website
visits). The controller cannot see local data on your phone and has no remote access to it;
connections to other services (LibreSpeed, M-Lab, Cloudflare trace, Team Cymru, GitHub, your
own servers) are processed by their operators under their own policies.
[D01](data-toky.md#d01), [D02–D06](data-toky.md#d02)

### Website and update checks

The website is hosted on Cloudflare Workers. Requests to the website, including
`/netkit/latest.json`, expose the public source IP, time, requested path and User-Agent to
the hosting. The app fetches this file automatically only in the foreground, at most once
per 60 minutes at process startup and once per 24 hours on later foreground returns; you start a manual check yourself. The legal basis is the controller's
legitimate interest in operating and securing the website and the update check
(Art. 6(1)(f) GDPR).
[D17](data-toky.md#d17)

Records of individual requests (Workers Logs) are disabled. Aggregate traffic metrics are
available in the account for at most three months back. Requests that Cloudflare's protection
blocks or challenges appear in the account as security events (IP address, country,
User-Agent, requested address) for at most 31 days. Data Cloudflare processes to secure its
own network is kept under its own policies. This text makes no promise about deletion or
retention by third-party services the app contacts directly.

NetKit pages load neither Turnstile nor an analytics script. With suspicious traffic,
Cloudflare may show a security challenge on any page of the website and, once it is passed,
store a strictly necessary cookie; the Cookies and storage page describes it. The website uses
only aggregate statistics on Cloudflare's side (edge), without an analytics script in the
browser. Cloudflare Turnstile protects only the website's contact form and loads only when you
use it; Resend only sends messages from that form. The app does not use these services for
update checks. The website's privacy policy and the Cookies and storage page describe the
contact form and storage in detail.

### Transfers to the USA

The controller's transfers to the USA concern only the website hosting: Cloudflare, Inc. (USA)
processes requests to the website, including `/netkit/latest.json`, as the controller's
processor. The transfer relies on Commission Implementing Decision (EU) 2023/1795 on the
EU-US Data Privacy Framework, under which Cloudflare is certified; should the framework not
apply, the data processing agreement provides standard contractual clauses. The app contacts
GitHub, Inc. (USA) directly and only after an error or invalid answer from the website during
an update check; you open links to GitHub yourself in a browser. GitHub is not the
controller's recipient or processor here; it is a separate controller certified under the
same framework and processes data under its own policies.
[D22](data-toky.md#d22)

### Your rights

You have the right of access, rectification, erasure and restriction of processing
(Art. 15–18 GDPR). You can lodge a complaint with the Czech Office for Personal Data
Protection. The website's privacy policy lists all rights and how to exercise them.

### Objection under Art. 21 GDPR

On grounds relating to your particular situation, you have the right to object at any time
to processing based on the controller's legitimate interest (Art. 21(1) GDPR), that is, to
processing for operating and securing the website and for update checks. Send the objection
by e-mail to info@losak.cz.

After an objection, the controller no longer processes the data unless it demonstrates
compelling legitimate grounds that override your interests, rights and freedoms, or needs the
data for the establishment, exercise or defence of legal claims.

Changes to this text will be published at the address above with a new effective date.
