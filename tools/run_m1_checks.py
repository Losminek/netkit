#!/usr/bin/env python3
"""Run one explicit NetKit M1 instrumentation phase on a selected emulator."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import shlex
import socket
import subprocess
import sys
import time
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

TEST_COMPONENT = "cz.netkit.app.test/cz.netkit.app.test.M1Instrumentation"
MAX_TIMEOUT_SECONDS = 125
SERIAL_RE = re.compile(r"^emulator-[0-9]+$")
RUN_ID_RE = re.compile(r"^[0-9a-f]{32}$")
ADB_SUFFIX = Path("platform-tools") / "adb"

PHASE_MARKERS: dict[str, tuple[str, ...]] = {
    "wifi-denied": (
        "PHASE:wifi-denied:START",
        "WIFI:FOREGROUND_ACTIVITY:PASS",
        "WIFI:DENIED_GUARD:PASS",
        "PHASE:wifi-denied:PASS",
    ),
    "wifi": (
        "PHASE:wifi:START",
        "WIFI:FOREGROUND_ACTIVITY:PASS",
        "WIFI:CURRENT_CONNECTION:PASS",
    ),
    "lan-confirm": (
        "PHASE:lan-confirm:START",
        "LAN_CONFIRM:PINNED_PENDING:PASS",
        "LAN_CONFIRM:STALE_REJECTED:PASS",
        "LAN_CONFIRM:ACTUAL_RESULT_PUBLISHED:PASS",
        "PHASE:lan-confirm:PASS",
    ),
    "lan-tools": (
        "PHASE:lan-tools:START",
        "LAN:SUBNET:PASS",
        "LAN:SUBNET:MASK_0:PASS",
        "LAN:SUBNET:WILDCARD_32:PASS",
        "LAN:DF_SUPPORTED:",
        "PHASE:lan-tools:PASS",
    ),
    "lan-trace-pause": (
        "PHASE:lan-trace-pause:START",
        "LAN:TRACE:RESUME_CANCEL:PASS",
        "PHASE:lan-trace-pause:PASS",
    ),
    "ssh-rotated": (
        "PHASE:ssh-rotated:START",
        "SSH:SERVER_ROTATION_REJECTED:PASS",
        "PHASE:ssh-rotated:PASS",
    ),
    "ssh-ui": (
        "PHASE:ssh-ui:START",
        "SSH_UI:PROFILE_VISIBLE:PASS",
        "SSH_UI:TOFU_CLICKED",
        "SSH_UI:HOST_TRUSTED:PASS",
        "SSH_UI:IME_PRIVACY_FLAGS:PASS",
        "SSH_UI:FLAG_SECURE_ON:PASS",
        "SSH_UI:FLAG_SECURE_OFF:PASS",
        "SSH_UI:INPUT_FOCUSED_IME_VISIBLE:PASS",
        "SSH_UI:INPUT_TYPED_FROM_KEYBOARD:PASS",
        "SSH_UI:DIRECT_REMOTE_ECHO:PASS",
        "SSH_UI:TERMINAL_READY:PASS",
        "SSH_UI:COMMAND_RESULT:PASS",
        "SSH_UI:CLOSED:PASS",
        "PHASE:ssh-ui:PASS",
    ),
    "ui": (
        "PHASE:ui:START",
        "UI:tab_wifi:CONTROLS:PASS",
        "UI:tab_lan:CONTROLS:PASS",
        "UI:tab_ssh:CONTROLS:PASS",
        "UI:tab_wol:CONTROLS:PASS",
        "PHASE:ui:PASS",
    ),
    "lan": (
        "PHASE:lan:START",
        "LAN:TCP_OPEN_BANNER:PASS",
        "LAN:TCP_CLOSED:PASS",
        "LAN:TCP_REFUSED_ERRNO:PASS",
        "LAN:CANCEL_CONNECTED:PASS",
        "LAN:CANCEL_UNDER_1S:PASS",
        "LAN:PING_HOST_REPLY:PASS",
        "PHASE:lan:PASS",
    ),
    "ssh": (
        "PHASE:ssh:START",
        "SSH:KEYSTORE_ROUNDTRIP_CIPHERTEXT:PASS",
        "SSH:TAMPER_FAILS_CLOSED:PASS",
        "SSH:PASSWORD_TOFU:PASS",
        "SSH:SHELL_MARKER:PASS",
        "SSH:CTRL_C:PASS",
        "SSH:RESIZE:PASS",
        "SSH:CLOSE:PASS",
        "SSH:WRONG_PASSWORD_REJECTED:PASS",
        "SSH:UNKNOWN_REJECTED_BEFORE_AUTH:PASS",
        "SSH:CHANGED_REJECTED_DESPITE_ACCEPT:PASS",
        "SSH:ED25519_KEY_AUTH:PASS",
        "SSH:KEYBOARD_INTERACTIVE:PASS",
        "PHASE:ssh:PASS",
    ),
}
PHASE_MARKERS["ssh-lifecycle"] = tuple(
    marker.replace("PHASE:ssh-ui:", "PHASE:ssh-lifecycle:")
    for marker in PHASE_MARKERS["ssh-ui"] if marker != "SSH_UI:CLOSED:PASS"
) + ("SSH_LIFECYCLE:HOME_RETURN_CONNECTED:PASS", "SSH_LIFECYCLE:BACKGROUND_EXPIRED:PASS")

PHASE_MARKERS["ssh-reconnect"] = tuple(
    marker.replace("PHASE:ssh-ui:", "PHASE:ssh-reconnect:") for marker in PHASE_MARKERS["ssh-ui"]
) + ("SSH_UI:PENDING_PROMPT_BANNER:PASS", "SSH_UI:RECONNECT_CANCEL_RETAINS_BUFFER:PASS", "SSH_UI:RECONNECT_CONFIRMED:PASS")

PHASE_MARKERS["ssh-legacy"] = ("PHASE:ssh-legacy:START", "SSH:LEGACY_ALGORITHMS_REJECTED:PASS", "PHASE:ssh-legacy:PASS")

PHASE_MARKERS["wol-vpn"] = (
    "PHASE:wol-vpn:START", "WOL_VPN:TUNNEL:PASS", "WOL_VPN:NO_ROUTE:PASS", "WOL_VPN:LOCAL_WIFI:PASS",
    "WOL_VPN:OPT_OUT:PASS", "WOL_VPN:NETWORK_LOST:PASS", "WOL_VPN:NO_VPN:PASS", "PHASE:wol-vpn:PASS",
)

PHASE_MARKERS["wol-e2e"] = ("WOL:E2E:PASS",)
PHASE_MARKERS["wol-ime-matrix"] = ("WOL:MATRIX:COMPLETE",)

PHASE_MARKERS["lan-discovery"] = ("PHASE:lan-discovery:START", "LAN_DISCOVERY:LOOPBACK_24_UNDER_20S:PASS", "PHASE:lan-discovery:PASS")

PHASE_MARKERS["lan-icmp-rtt"] = ("PHASE:lan-icmp-rtt:START", "LAN_ICMP_RTT:20_REPLIES:PASS", "PHASE:lan-icmp-rtt:PASS")

PHASE_MARKERS["wifi-freshness"] = ("PHASE:wifi-freshness:START", *("WIFI:FRESHNESS:" + name + ":UI_VERIFIED" for name in ("fresh", "aging", "within-five-minutes", "expired", "cache")), "WIFI:CHART:SYNTHETIC_SIX_STYLES:UI_VERIFIED", "WIFI:VENDOR:list:UI_VERIFIED", "WIFI:VENDOR:detail:UI_VERIFIED", "PHASE:wifi-freshness:PASS")

PHASE_MARKERS["wol-widget-intent"] = ("PHASE:wol-widget-intent:START", "WOL_WIDGET:PLACED_WIDGET:PASS", "WOL_WIDGET:STALE_INTENT_REFUSED:PASS", "WOL_WIDGET:CURRENT_INTENT_SENT:PASS", "PHASE:wol-widget-intent:PASS")

NETSTATUS_RENDER_CASES = ("fresh-small", "fresh-wide", "fresh-square", "fresh-medium-ssid", "fresh-tall", "fresh-medium-no-ssid",
                          "lockscreen-medium", "cell-medium", "stale-small", "stale-medium", "nodata-small", "nodata-medium",
                          "refresh-old-ssid-ip-medium", "refresh-old-ssid-ip-tall", "refresh-old-ssid-ip-wide", "refresh-old-cell-tall", "cell-gsm-medium",
                          "cell-umts-medium")
# Zadání 55: style gallery of both widgets and the two static picker images.
WIDGET_GALLERY = (
    *(f"widget-netstatus-{style}-{size}" for style in ("system", "dark", "light", "glass40")
      for size in ("small", "wide", "square", "medium", "tall")),
    *(f"widget-wol-{style}-{size}" for style in ("system", "dark", "light", "glass40") for size in ("row", "small", "block")),
    "widget-netstatus-glass0-medium", "widget-netstatus-glass100-medium", "widget-preview-netstatus", "widget-preview-wol",
)
PHASE_MARKERS["netstatus-widget"] = ("PHASE:netstatus-widget:START", "NETSTATUS:LOCATION_CONTROL_NOTED:PASS",
                                     "NETSTATUS:REFRESH_UNDER_10S:PASS", "NETSTATUS:REFRESH_NO_LOCATION_OP:PASS",
                                     "NETSTATUS:REFRESH_NO_TRAFFIC:PASS", "NETSTATUS:TRAFFIC_CONTROL_COUNTED:PASS",
                                     "NETSTATUS:REFRESH_RADIO_UPDATED_SSID_KEPT:PASS",
                                     *(f"NETSTATUS:RENDER:{name}:PASS" for name in NETSTATUS_RENDER_CASES),
                                     *(f"WIDGET:GALLERY:{name}:PASS" for name in WIDGET_GALLERY), "WIDGET:GALLERY:PASS",
                                     "PHASE:netstatus-widget:PASS")

# Zadání 55 S4: the four action widgets (styles × sizes), their static picker images and one reachability check.
ACTION_WIDGET_GALLERY = (
    *(f"widget-{w}-{style}-{size}" for w, sizes in (("wolmulti", ("square", "medium", "list3", "tall")),
                                                     ("ssh", ("small", "wide", "square", "medium", "tall")),
                                                     ("speed", ("small", "wide", "square", "medium", "tall")),
                                                     ("reach", ("small", "wide", "square", "medium", "tall")))
      for style in ("system", "dark", "light", "glass40") for size in sizes),
    "widget-preview-wol_multi", "widget-preview-ssh", "widget-preview-speed", "widget-preview-reach",
)
PHASE_MARKERS["action-widgets"] = ("PHASE:action-widgets:START",
                                   *(f"ACTION_WIDGET:GALLERY:{name}:PASS" for name in ACTION_WIDGET_GALLERY), "ACTION_WIDGET:GALLERY:PASS",
                                   "ACTION_WIDGET:REACH_OPEN_REFUSED_DNS:PASS", "ACTION_WIDGET:REACH_BUDGET:PASS",
                                   "PHASE:action-widgets:PASS")

PHASE_MARKERS["wifi-spectrum"] = ("PHASE:wifi-spectrum:START", "WIFI:SPECTRUM:AXIS24:UI_VERIFIED", "WIFI:SPECTRUM:CENTER_UNKNOWN:UI_VERIFIED", "WIFI:SPECTRUM:LEGEND_LONG_SSID_FONT_1_3:UI_VERIFIED", "PHASE:wifi-spectrum:PASS")

# Zadání 39. Prefix markers (ending in ':') accept the measured value or a documented NOT_POSSIBLE.
PHASE_MARKERS["lan-list"] = ("PHASE:lan-list:START", "LAN_LIST:FIRST_FRAME_MS:legacy=", "LAN_LIST:LAZY_VISIBLE_ITEMS:",
                             "LAN_LIST:SCROLL_END_ROW_254:PASS", "LAN_LIST:ANCHOR_KEPT_ON_INSERT:PASS",
                             "LAN_LIST:254_ROWS_TESTTAGS:PASS", "PHASE:lan-list:PASS")
PHASE_MARKERS["lan-v39"] = ("PHASE:lan-v39:START", "LAN_INFO:SDK:", "LAN_INFO:CARD:PASS", "LAN_IPV6:PING_LOOPBACK_VM:PASS",
                            "LAN_IPV6:TRACE_REFUSED:PASS", "LAN_IPV6:PING_OWN_LINK_LOCAL:", "LAN_IPV6:TCP_LOOPBACK_OPEN:PASS",
                            "LAN_IPV6:AAAA_LOCALHOST:", "PHASE:lan-v39:PASS")
PHASE_MARKERS["lan-udp"] = ("PHASE:lan-udp:START", "LAN_UDP:SNMP:PASS", "LAN_UDP:NTP:PASS", "LAN_UDP:DNS_VERSION:PASS",
                            "LAN_UDP:WRONG_COMMUNITY_SILENT:PASS", "PHASE:lan-udp:PASS")
PHASE_MARKERS["wol-secureon"] = ("PHASE:wol-secureon:START", "WOL_SECUREON:STORED_NOT_EXPORTED:PASS",
                                 "WOL_SECUREON:SENT_TO_HOST_LISTENER:PASS", "PHASE:wol-secureon:PASS")
ACCESSIBILITY_LANGUAGES = ("cs", "en")
ACCESSIBILITY_SCREENSHOTS = tuple(
    f"accessibility-{language}-{scene}.png" for language in ACCESSIBILITY_LANGUAGES
    for scene in ("ping", "lan", "speed", "iperf", "charts", "spectrum")
)
PHASE_MARKERS["accessibility"] = (
    "PHASE:accessibility:START",
    *(f"ACCESSIBILITY:{language}:{check}:PASS" for language in ACCESSIBILITY_LANGUAGES
      for check in ("HEADING_STATUS_TARGET", "OFFSCREEN", "LAN_RESULTS", "speed", "iperf", "CHARTS", "SPECTRUM")),
    "PHASE:accessibility:PASS",
)
PHASE_SCREENSHOTS: dict[str, tuple[str, ...]] = {
    "accessibility": ACCESSIBILITY_SCREENSHOTS,
    "lan-list": ("lan-list-top.png", "lan-list-middle.png"),
    "lan-v39": ("lan-network-info.png",),
}

PHASE_MARKERS["ssh-forward"] = (
    "PHASE:ssh-forward:START",
    "SSH_FWD:FORWARDS_STATUS:PASS",
    "SSH_FWD:LISTEN_LOOPBACK_ONLY:PASS",
    "SSH_FWD:LOCAL_ECHO:PASS",
    "SSH_FWD:HALF_CLOSE_REPLY:PASS",
    "SSH_FWD:SOCKS_AUTH_REQUIRED:PASS",
    "SSH_FWD:PORT_IN_USE_REPORTED:PASS",
    "SSH_FWD:SOCKS_CONNECT_ECHO:PASS",
    "SSH_FWD:SOCKS_DOMAIN_ECHO:PASS",
    "SSH_FWD:SOCKS_BIND_REJECTED:PASS",
    "SSH_FWD:SOCKS_DENIED_TARGET:PASS",
    "SSH_FWD:CLOSE_RELEASES_PORTS:PASS",
    "SSH_JUMP:PER_HOP_TOFU:PASS",
    "SSH_JUMP:TARGET_SHELL:PASS",
    "SSH_JUMP:TARGET_CHANGED_KEY_REJECTED:PASS",
    "SSH_JUMP:CYCLE_REJECTED:PASS",
    "PHASE:ssh-forward:PASS",
)

PHASE_MARKERS["ssh-snippet-log"] = (
    "PHASE:ssh-snippet-log:START",
    "SSH_SNIPPET:BAR_VISIBLE:PASS",
    "SSH_LOG:WARNING_SHOWN:PASS",
    "SSH_LOG:SAF_DESTINATION:PASS",
    "SSH_SNIPPET:SENT_FROM_BAR:PASS",
    "SSH_LOG:SAF_FILE_PLAIN_TEXT:PASS",
    "PHASE:ssh-snippet-log:PASS",
)

# Zadání 42: SSH session foreground service (AC-001), SFTP against the fixture (AC-003) and the
# review-of-41 tunnel panel with the keyboard open.
PHASE_MARKERS["ssh-background"] = (
    "PHASE:ssh-background:START",
    "SSH_BG:GRACE_MS:3000",
    "SSH_BG:PERMISSION_STATE:granted",
    "SSH_BG:SERVICE_FOREGROUND:PASS",
    "SSH_BG:NOTIFICATION_PRIVATE:PASS",
    "SSH_BG:SESSION_SURVIVES_BACKGROUND:PASS",
    "SSH_BG:DISCONNECT_ALL_STOPS_SERVICE:PASS",
    "PHASE:ssh-background:PASS",
)
PHASE_MARKERS["ssh-background-denied"] = (
    "PHASE:ssh-background-denied:START",
    "SSH_BG:GRACE_MS:3000",
    "SSH_BG:PERMISSION_STATE:denied",
    "SSH_BG:PERMISSION_ASKED_AT_CONNECT:PASS",
    "SSH_BG:LIMIT_BANNER:PASS",
    "SSH_BG:NO_SERVICE_WITHOUT_NOTIFICATIONS:PASS",
    "SSH_BG:FALLBACK_LIMIT_CLOSES:PASS",
    "PHASE:ssh-background-denied:PASS",
)
PHASE_MARKERS["ssh-sftp"] = (
    "PHASE:ssh-sftp:START",
    "SFTP:HOME_REALPATH:PASS",
    "SFTP:LIST:PASS",
    "SFTP:DOTDOT_NORMALIZED_BY_SERVER:PASS",
    "SFTP:SYMLINKS_RESOLVED_IN_SANDBOX:PASS",
    "SFTP:DOWNLOAD_SHA256:PASS",
    "SFTP:DOWNLOAD_CANCEL:PASS",
    "SFTP:UPLOAD_ROUNDTRIP:PASS",
    "SFTP:UPLOAD_EXISTING_TARGET_UNTOUCHED:PASS",
    "SFTP:UPLOAD_CANCEL_REMOVES_TEMP:PASS",
    "SFTP:PUBLISH_NEVER_OVERWRITES:PASS",
    "SFTP:RENAME_NO_OVERWRITE:PASS",
    "SFTP:MKDIR_AND_NAMES:PASS",
    "SFTP:DELETE_EXACT_ENTRY:PASS",
    "SFTP:CHANNELS_RELEASED:PASS",
    "SFTP:CANCEL_HANGING_PEER:PASS",
    "SFTP:IO_TIMEOUT_HANGING_PEER:PASS",
    "SFTP:CLOSE_DURING_OPEN_RELEASES:PASS",
    "SFTP_UI:BROWSER_LISTED:PASS",
    "SFTP_UI:NAVIGATE_LINK_AND_UP:PASS",
    "SFTP_UI:SAF_DOWNLOAD:PASS",
    "SFTP_UI:DELETE_CONFIRMED:PASS",
    "PHASE:ssh-sftp:PASS",
)
PHASE_MARKERS["ssh-forwards-panel"] = (
    "PHASE:ssh-forwards-panel:START",
    "SSH_FWD_UI:TERMINAL_VISIBLE_WITH_IME:PASS",
    "SSH_FWD_UI:DETAILS_BOUNDED_SCROLLED:PASS",
    "PHASE:ssh-forwards-panel:PASS",
)
# Separate from main's PHASE_SCREENSHOTS (zadání 39; names with .png): a merged second definition overrode it.
SSH42_SCREENSHOTS: dict[str, tuple[str, ...]] = {
    "ssh-background": ("ssh-bg-notification",),
    "ssh-background-denied": ("ssh-bg-permission", "ssh-bg-limited"),
    "ssh-sftp": ("sftp-browser", "sftp-delete-confirm"),
    "ssh-forwards-panel": ("ssh-forwards-ime", "ssh-forwards-expanded"),
}
# Zadání 43: xterm output over the real SSH session (256 colours, alternate screen, title, restore).
PHASE_MARKERS["ssh-xterm"] = (
    "PHASE:ssh-xterm:START",
    "SSH_XTERM:COLORS_256:PASS",
    "SSH_XTERM:ALT_SCREEN:PASS",
    "SSH_XTERM:TITLE_SHOWN:PASS",
    "SSH_XTERM:ALT_RESTORED:PASS",
    "PHASE:ssh-xterm:PASS",
)

# Zadání 38: pins, ESS groups, scan export through SAF (file read back), walk card, regional note.
PHASE_MARKERS["wifi-extensions"] = ("PHASE:wifi-extensions:START", "WIFI:PIN:ORDER:UI_VERIFIED", "WIFI:PIN:MISSING:UI_VERIFIED",
                                    "WIFI:PIN:DETAIL:UI_VERIFIED", "WIFI:PIN:MISSING_UNPIN:UI_VERIFIED", "WIFI:REGION:NOTE:UI_VERIFIED", "WIFI:ESS_GROUPS:UI_VERIFIED",
                                    "WIFI:EXPORT:CSV:SAF_FILE_VERIFIED", "WIFI:EXPORT:JSON:SAF_FILE_VERIFIED",
                                    "WIFI:WALK:MARK:UI_VERIFIED", "WIFI:WALK:SUMMARY:UI_VERIFIED", "PHASE:wifi-extensions:PASS")

# Zadání 46: predictive back, Settings (theme, consents, histories, updates, language) and KeepScreenOn.
PHASE_MARKERS["system-settings"] = (
    "PHASE:system-settings:START",
    "SYSTEM:BACK:TAB_TO_OVERVIEW:PASS", "SYSTEM:BACK:WOL_EDITOR:PASS", "SYSTEM:BACK:SSH_EDITOR:PASS",
    "SYSTEM:BACK:ABOUT_LICENSES:PASS", "SYSTEM:BACK:SETTINGS:PASS", "SYSTEM:BACK:OVERVIEW_LEAVES_APP:PASS",
    "SYSTEM:SETTINGS:OPENED:UI_VERIFIED", "SYSTEM:THEME:DARK:PIXEL_AND_STORE_VERIFIED", "SYSTEM:THEME:LIGHT:PIXEL_VERIFIED",
    "SYSTEM:THEME:SYSTEM:RESTORED", "SYSTEM:KEEP_SCREEN:SWITCH:STORE_VERIFIED", "SYSTEM:ONLINE:TOGGLE:PREFS_VERIFIED",
    "SYSTEM:RESET:LAN_CONSENT:PREFS_VERIFIED", "SYSTEM:RESET:NDT7_CONSENT:STORE_VERIFIED",
    "SYSTEM:CANCELLED_CALLER:LAN_CONSENT:STATE_AND_PREFS_VERIFIED",
    "SYSTEM:IPERF_TARGET:STORED_NOT_FORM:UI_VERIFIED", "SYSTEM:CANCELLED_CALLER:IPERF_TARGET:STATE_AND_STORE_VERIFIED",
    "SYSTEM:DELETE:TARGET_HISTORY:FAVORITES_PRESERVED", "SYSTEM:LANGUAGE:SSH_CHANNEL:VERIFIED",
    "SYSTEM:DELETE:SPEED_HISTORY:STORE_VERIFIED", "SYSTEM:DELETE:IPERF_HISTORY:STORE_VERIFIED",
    "SYSTEM:FORGET:IPERF_TARGET:STORE_VERIFIED", "SYSTEM:UPDATES:IN_SETTINGS:UI_VERIFIED",
    "SYSTEM:ABOUT:SETTINGS_LINK:UI_VERIFIED", "SYSTEM:LANGUAGE:UI_SWITCH:PASS",
    "SYSTEM:KEEP_SCREEN:IDLE:OFF", "SYSTEM:KEEP_SCREEN:RUNNING:ON", "SYSTEM:KEEP_SCREEN:SETTING_OFF:OFF",
    "SYSTEM:KEEP_SCREEN:SETTING_ON:ON", "SYSTEM:KEEP_SCREEN:OVERLAP:ON", "SYSTEM:KEEP_SCREEN:RELEASED:OFF",
    "SYSTEM:KEEP_SCREEN:WINDOW_FLAG:VERIFIED",
    "PHASE:system-settings:PASS",
)
SYSTEM_SETTINGS_SCREENSHOTS = ("settings-menu", "settings-top", "settings-dark", "settings-privacy", "settings-confirm-lan",
                               "settings-data", "settings-confirm-delete", "settings-data-cleared", "settings-updates",
                               "about-settings-link")
# Phases that take the app language (cs/en) as an instrumentation argument.
LANGUAGE_PHASES = ("lan-tools", "system-settings", "landscape-mlo")
PHASE_MARKERS["landscape-mlo"] = ("PHASE:landscape-mlo:START", "LAYOUT:landscape:TABS:PASS", "LAYOUT:tablet:TABS:PASS",
                                  "LAYOUT:TERMINAL:PASS", "MLO:SYNTHETIC:PASS", "PHASE:landscape-mlo:PASS")
LANDSCAPE_SHOTS = ("portrait", *(f"{layout}-{tab}" for layout in ("landscape", "tablet")
                                 for tab in ("signal", "wifi", "lan", "ssh", "wol")), "landscape-terminal", "mlo-synthetic")


def landscape_shots(language: str) -> tuple[str, ...]:
    return tuple(f"{name}-{language}.png" for name in LANDSCAPE_SHOTS)


# Zadání 53: cell detail on the emulator's synthetic LTE cell; the runner revokes the permissions first
# (revoking inside the instrumentation would kill its own process).
PHASE_MARKERS["cell-detail"] = ("PHASE:cell-detail:START", "CELL:DETAIL:NO_REQUEST_WITHOUT_PERMISSION:PASS",
                                "CELL:DETAIL:PERMISSION:UI_VERIFIED",
                                "CELL:DETAIL:FORGET_ON_COLLAPSE:PASS", "PHASE:cell-detail:PASS")
CELL_DETAIL_SCREENSHOTS = ("cell-detail-permission-cs", "cell-detail-cs", "cell-detail-en")
CELL_DETAIL_REVOKED = ("android.permission.READ_PHONE_STATE", "android.permission.ACCESS_FINE_LOCATION",
                       "android.permission.ACCESS_COARSE_LOCATION")

# Zadání 47: long-press copy, diagnostic report (share + SAF text/JSON), device export, speed share; CS and EN.
PHASE_MARKERS["share-results"] = ("PHASE:share-results:START", "SHARE:COPY:IPV4:PASS", "SHARE:COPY:BSSID_SENSITIVE:PASS",
                                  "SHARE:COPY:cs:UI_VERIFIED", "SHARE:REPORT:DEFAULTS_OFF:PASS", "SHARE:REPORT:SHARE_INTENT:bytes=",
                                  "SHARE:REPORT:SAF_TEXT:PASS", "SHARE:REPORT:SAF_JSON:PASS", "SHARE:REPORT:SSID_OPT_IN:PASS",
                                  "SHARE:REPORT:cs:UI_VERIFIED", "SHARE:DEVICES:CSV:SAF_FILE_VERIFIED:rows=", "SHARE:DEVICES:cs:UI_VERIFIED",
                                  "SHARE:SPEED:SHARE_INTENT:PASS", "SHARE:SPEED:cs:UI_VERIFIED", "SHARE:COPY:en:UI_VERIFIED",
                                  "SHARE:REPORT:en:UI_VERIFIED", "SHARE:DEVICES:en:UI_VERIFIED", "SHARE:SPEED:en:UI_VERIFIED",
                                  "PHASE:share-results:PASS")
PHASE_SCREENSHOTS["share-results"] = tuple(f"share-{kind}-{language}.png" for language in ("cs", "en")
                                           for kind in ("copy", "report", "devices", "speed"))
# Zadání 48: shared target history/favourites, TCP ping to a loopback listener, MAC → vendor; CS and EN in one run.
TOOLS_TARGETS_LANGUAGES = ("cs", "en")
PHASE_MARKERS["tools-targets"] = (
    "PHASE:tools-targets:START",
    *(marker for language in TOOLS_TARGETS_LANGUAGES for marker in (
        f"TARGETS:MENU_FILTERED:{language}:UI_VERIFIED", f"TARGETS:CHOOSE:{language}:PASS",
        f"TARGETS:WEB_URL_ONLY:{language}:PASS", f"TARGETS:STAR_LABEL:{language}:PASS",
        f"TARGETS:CLEAR_KEEPS_FAVORITES:{language}:PASS", f"TCP_PING:LOOPBACK:{language}:sent=4;received=4;rtt=",
        f"TARGETS:REMEMBERED_ON_START:{language}:PASS", f"TCP_PING:{language}:UI_VERIFIED", f"MAC_VENDOR:{language}:UI_VERIFIED",
        f"MAC_VENDOR:EXPORT_ERROR_VISIBLE:{language}:PASS")),
    "TCP_PING:REFUSED_IS_LOSS:PASS", "MAC_VENDOR:TABLE:PASS", "TCP_PING:ONE_CONNECTION_AT_A_TIME:PASS:max=",
    "PHASE:tools-targets:PASS",
)
PHASE_SCREENSHOTS["tools-targets"] = tuple(f"{name}-{language}.png" for language in TOOLS_TARGETS_LANGUAGES
                                           for name in ("tools-targets-menu", "tools-targets-star", "tools-tcp-ping", "tools-mac"))
PHASE_MARKERS["config-backup"] = (
    "PHASE:config-backup:START",
    *(f"BACKUP:{step}:{lang}:PASS" for lang in ("cs", "en")
      for step in ("ENCRYPTED", "CORRUPT", "AUTH_ERROR", "KEYLESS_NOTE", "SELECT_CONFIRM_CANCEL")),
    "BACKUP:ROTATED_PICKER:cs:PASS",
    "PHASE:config-backup:PASS",
)
PHASE_SCREENSHOTS["config-backup"] = tuple(
    f"backup-{scene}-{lang}.png" for lang in ("cs", "en")
    for scene in ("export", "warning", "corrupt", "password-error", "preview", "confirm")
) + ("backup-rotated-picker-cs.png",)
PHASE_MARKERS["ssh-lock"] = (
    "PHASE:ssh-lock:START",
    *(f"SSH_LOCK:{check}:{lang}:PASS" for lang in ("cs", "en") for check in ("SHORTCUT", "SYSTEM_CANCEL", "DENIED", "DIRECTORY", "SORT")),
    "PHASE:ssh-lock:PASS",
)
PHASE_SCREENSHOTS["ssh-lock"] = tuple(f"ssh-{scene}-{lang}.png" for lang in ("cs", "en") for scene in ("locked", "groups", "sort"))
PHASE_MARKERS["cell-hero"] = (
    "PHASE:cell-hero:START", "CELL_HERO:cs:dual:360dp:PASS", "CELL_HERO:en:dual:360dp:PASS",
    "CELL_HERO:cs:single:360dp:PASS", "PHASE:cell-hero:PASS",
    *(f"CELL_HERO:{language}:DESCRIPTION:{description}"
      for language, missing in (("cs", "neuvedeno"), ("en", "not reported"))
      for description in ("LTE, RSRP −103 dBm, RSRQ −11 dB, SINR 17 dB",
                          f"5G NR, RSRP −109 dBm, RSRQ −12 dB, SINR {missing}")),
)
PHASE_SCREENSHOTS["cell-hero"] = (
    "cell-hero-dual-cs.png", "cell-hero-dual-en.png", "cell-hero-single-cs.png",
    "widget-config-ocean-cell.png", "widget-config-ocean-ip.png",
)
# Zadání 55, S3: Mobilní síť and Veřejná IP widgets (renders, style gallery, previewImage PNGs, refresh rules).
NET_WIDGETS_CELL_CASES = ("fresh-small", "fresh-wide", "fresh-square", "single-medium", "single-tall", "dual-medium", "estimated-medium", "dual-tall",
                          "dual-mixed-medium", "gsm-square", "lockscreen-medium", "airplane-medium", "nosim-wide", "nodata-small", "stale-square")
NET_WIDGETS_IP_CASES = ("fresh-small", "fresh-wide", "fresh-square", "fresh-medium", "fresh-tall", "v6only-square", "failed-tall",
                        "lockscreen-medium", "nodata-wide", "failed-only-square", "off-medium")
NET_WIDGETS_GALLERY = (
    *(f"widget-{kind}-{style}-{size}" for style in ("system", "dark", "light", "glass40")
      for size in ("small", "wide", "square", "medium", "tall") for kind in ("cell", "publicip")),
    "widget-preview-cell", "widget-preview-publicip",
)
PHASE_MARKERS["net-widgets"] = (
    "PHASE:net-widgets:START", "NETWIDGETS:CELL_REFRESH_NO_TRAFFIC:PASS", "NETWIDGETS:CELL_REFRESH:PASS", "NETWIDGETS:IP_LOOKUP_OFF_NOTHING_SENT_COPY_DELETED:PASS",
    "NETWIDGETS:IP_SESSION_CLEARED:PASS",
    *(f"NETWIDGETS:RENDER:cell-{name}:PASS" for name in NET_WIDGETS_CELL_CASES),
    *(f"NETWIDGETS:RENDER:ip-{name}:PASS" for name in NET_WIDGETS_IP_CASES),
    *(f"WIDGET:GALLERY:{name}:PASS" for name in NET_WIDGETS_GALLERY), "NETWIDGETS:GALLERY:PASS",
    "PHASE:net-widgets:PASS",
)
PHASE_SCREENSHOTS["net-widgets"] = (
    *(f"cell-{name}.png" for name in NET_WIDGETS_CELL_CASES), *(f"ip-{name}.png" for name in NET_WIDGETS_IP_CASES),
    *(f"{name}.png" for name in NET_WIDGETS_GALLERY),
)


UI_SCREENSHOTS = ("wifi", "lan", "ssh", "wol")
WIFI_PASS_MARKERS = ("WIFI:VIRTUAL_AP_RESULTS:PASS", "PHASE:wifi:PASS")
WIFI_SKIP_MARKERS = ("WIFI:SCAN:SKIP:THROTTLED_CONFIRMED", "PHASE:wifi:SKIP")


@dataclass(frozen=True)
class PhaseResult:
    passed: bool
    skipped: bool
    phase: str
    run_id: str
    adb_exit_code: int | None
    instrumentation_code: int | None
    instrumentation_result: str | None
    missing_markers: tuple[str, ...]
    reason: str


def validate_adb_path(value: str) -> str:
    path = Path(value)
    if not path.is_absolute() or path.name != ADB_SUFFIX.name or path.parent.name != ADB_SUFFIX.parent.name:
        raise ValueError("--adb must be an absolute SDK path ending in platform-tools/adb")
    return str(path)


def validate_serial(value: str) -> str:
    if not SERIAL_RE.fullmatch(value):
        raise ValueError("--serial must be an emulator serial such as emulator-5554")
    return value


def validate_run_id(value: str) -> str:
    if not RUN_ID_RE.fullmatch(value):
        raise ValueError("--run-id must be exactly 32 lowercase hexadecimal characters")
    return value


def build_command(adb: str, serial: str, phase: str, run_id: str, language: str = "cs") -> list[str]:
    adb_path = validate_adb_path(adb)
    target = validate_serial(serial)
    if phase not in PHASE_MARKERS:
        raise ValueError(f"unsupported phase: {phase}")
    run = validate_run_id(run_id)
    command = [adb_path, "-s", target, "shell", "am", "instrument", "-w", "-r",
               "-e", "phase", phase, "-e", "runId", run]
    if phase in LANGUAGE_PHASES:
        if language not in ("cs", "en"):
            raise ValueError(f"{phase} language must be cs or en")
        command.extend(["-e", "language", language])
    command.append(TEST_COMPONENT)
    if command[1:3] != ["-s", target]:
        raise ValueError("internal error: adb command is missing its explicit emulator target")
    return command


def prepare_commands(phase: str) -> list[list[str]]:
    """ADB arguments (without `adb -s <serial>`) run before the instrumentation of [phase]."""
    if phase == "cell-detail":
        return [["shell", "pm", "revoke", "cz.netkit.app", permission] for permission in CELL_DETAIL_REVOKED]
    return []


def required_markers(phase: str, run_id: str, language: str = "cs") -> tuple[str, ...]:
    if phase not in PHASE_MARKERS:
        raise ValueError(f"unsupported phase: {phase}")
    markers = PHASE_MARKERS[phase]
    if phase == "wifi":
        return markers + WIFI_PASS_MARKERS
    if phase == "ui":
        screenshots = tuple(
            f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/ui-{name}.png" for name in UI_SCREENSHOTS
        )
        return markers + screenshots
    if phase == "landscape-mlo":
        return markers + (f"LAYOUT:LANGUAGE:{language}",) + tuple(
            f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}" for name in landscape_shots(language))
    if phase == "ssh-ui":
        return markers + (f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/ssh-ui-terminal.png",)
    if phase == "netstatus-widget":
        return markers + tuple(
            f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/netstatus-{name}.png" for name in NETSTATUS_RENDER_CASES
        ) + tuple(f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png" for name in WIDGET_GALLERY)
    if phase == "action-widgets":
        return markers + tuple(f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png" for name in ACTION_WIDGET_GALLERY)
    if phase == "ssh-xterm":
        return markers + tuple(f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png"
                               for name in ("ssh-xterm-colors", "ssh-xterm-alt", "ssh-xterm-main"))
    if phase in PHASE_SCREENSHOTS:
        return markers + tuple(f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}" for name in PHASE_SCREENSHOTS[phase])
    if phase == "cell-detail":
        return markers + tuple(
            f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png" for name in CELL_DETAIL_SCREENSHOTS
        )
    if phase == "ssh-snippet-log":
        return markers + tuple(f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png"
                               for name in ("ssh-log-warning", "ssh-snippet-bar", "ssh-snippet-sent"))
    if phase == "system-settings":
        other = "en" if language == "cs" else "cs"
        return markers + (f"SYSTEM:LANGUAGE:{language}",) + tuple(
            f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png"
            for name in (*SYSTEM_SETTINGS_SCREENSHOTS, f"settings-language-{other}")
        )
    if phase in SSH42_SCREENSHOTS:
        return markers + tuple(f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png"
                               for name in SSH42_SCREENSHOTS[phase])
    if phase == "lan-tools":
        return markers + (f"LAN:LANGUAGE:{language}",) + tuple(
            f"SCREENSHOT:files/m1-data/{run_id}/m1-evidence/{name}.png"
            for name in ("lan-subnet", "lan-subnet-wildcard", "lan-ping-advanced")
        )
    return markers


def _instrumentation_fields(output: str) -> tuple[dict[str, list[str]], list[int]]:
    fields: dict[str, list[str]] = {}
    for match in re.finditer(r"INSTRUMENTATION_RESULT:\s*([^=\r\n]+)=([^\r\n]*)", output):
        fields.setdefault(match.group(1).strip(), []).append(match.group(2).strip())
    codes = [int(match.group(1)) for match in re.finditer(r"INSTRUMENTATION_CODE:\s*(-?[0-9]+)", output)]
    return fields, codes


def parse_output(output: str, *, phase: str, run_id: str, exit_code: int, language: str = "cs") -> PhaseResult:
    if phase not in PHASE_MARKERS:
        raise ValueError(f"unsupported phase: {phase}")
    fields, codes = _instrumentation_fields(output)
    def unique_field(name: str) -> str | None:
        values = fields.get(name, [])
        if not values or len(set(values)) != 1:
            return None
        return values[0]

    result = unique_field("netkit.result")
    result_phase = unique_field("netkit.phase")
    result_run_id = unique_field("netkit.runId")
    instrumentation_code = codes[0] if len(codes) == 1 else None
    required = required_markers(phase, run_id, language)
    if phase == "wifi" and result == "SKIP":
        required = PHASE_MARKERS[phase] + WIFI_SKIP_MARKERS
    reasons: list[str] = []
    if phase == "cell-detail":
        technologies = [tech for tech in ("LTE", "NR") if f"CELL:DETAIL:{tech}:" in output]
        if len(technologies) == 1:
            required += tuple(f"CELL:DETAIL:{technologies[0]}:{step}"
                              for step in ("band=", "cs:UI_VERIFIED", "en:UI_VERIFIED"))
        else:
            reasons.append("expected cell-detail markers for exactly one technology (LTE or NR)")
    missing = tuple(marker for marker in required if marker not in output)
    if exit_code != 0:
        reasons.append(f"adb instrument exited {exit_code}")
    if result not in ("PASS", "SKIP") or (result == "SKIP" and phase != "wifi"):
        reasons.append(f"netkit.result is not an allowed outcome ({result!r})")
    if result_phase != phase:
        reasons.append(f"netkit.phase does not match ({result_phase!r})")
    if result_run_id != run_id:
        reasons.append("netkit.runId does not match the requested run ID")
    if len(codes) != 1 or instrumentation_code != -1:
        reasons.append(f"expected one instrumentation code RESULT_OK (-1), got {codes!r}")
    if missing:
        reasons.append("missing required phase markers: " + "; ".join(missing))
    if phase == "lan-tools" and not re.search(r"LAN:DF_SUPPORTED:(?:true|false)\s*$", output, re.MULTILINE):
        reasons.append("expected boolean LAN:DF_SUPPORTED marker")
    if phase == "wifi":
        has_pass_branch = all(marker in output for marker in WIFI_PASS_MARKERS)
        has_skip_branch = all(marker in output for marker in WIFI_SKIP_MARKERS)
        if result == "PASS" and (not has_pass_branch or has_skip_branch):
            reasons.append("wifi PASS result does not match its terminal phase markers")
        if result == "SKIP" and (not has_skip_branch or has_pass_branch):
            reasons.append("wifi SKIP result does not match its terminal phase markers")
        skip_reason = unique_field("netkit.skipReason")
        if result == "SKIP" and skip_reason != "THROTTLED_CONFIRMED":
            reasons.append("wifi SKIP requires netkit.skipReason=THROTTLED_CONFIRMED")
    if (f"PHASE:{phase}:FAIL" in output or result == "FAIL"
            or "INSTRUMENTATION_FAILED:" in output or "INSTRUMENTATION_ABORTED:" in output):
        reasons.append("instrumentation failure marker is present")
    skipped = not reasons and result == "SKIP"
    passed = not reasons and result == "PASS"
    success_reason = ("phase was explicitly skipped: confirmed Wi-Fi throttling"
                      if skipped else "all required signals and phase markers passed")
    return PhaseResult(passed, skipped, phase, run_id, exit_code, instrumentation_code, result,
                       missing, "; ".join(reasons) if reasons else success_reason)


def _text(value: str | bytes | None) -> str:
    if value is None:
        return ""
    return value.decode("utf-8", errors="replace") if isinstance(value, bytes) else value


def verify_wol_wifi(listener: socket.socket) -> None:
    """The host queue spans the whole instrumentation run, including the final VPN teardown."""
    expected = b"\xff" * 6 + bytes.fromhex("020000123456") * 16
    listener.setblocking(False)
    count = 0
    while count <= 3:
        try:
            packet, peer = listener.recvfrom(2048)
        except BlockingIOError:
            break
        if packet != expected or peer[0] != "127.0.0.1":
            raise ValueError("Invalid Wi-Fi WoL datagram at emulator host")
        count += 1
    if count != 3:
        raise ValueError(f"Expected 3 Wi-Fi WoL datagrams at emulator host, received {count}")


class Runner:
    def __init__(self, *, adb: str, serial: str, phase: str, run_id: str, output_dir: str,
                 git_sha: str = "unknown", expect_apk_sha256: str | None = None,
                 expect_test_apk_sha256: str | None = None, language: str = "cs") -> None:
        self.adb = validate_adb_path(adb)
        self.serial = validate_serial(serial)
        if phase not in PHASE_MARKERS:
            raise ValueError(f"unsupported phase: {phase}")
        if git_sha != "unknown" and not re.fullmatch(r"[0-9a-f]{40}", git_sha):
            raise ValueError("--git-sha must be a full commit SHA")
        if expect_apk_sha256 is not None and not re.fullmatch(r"[0-9a-f]{64}", expect_apk_sha256):
            raise ValueError("--expect-apk-sha256 must be a lowercase SHA-256")
        if expect_test_apk_sha256 is not None and not re.fullmatch(r"[0-9a-f]{64}", expect_test_apk_sha256):
            raise ValueError("--expect-test-apk-sha256 must be a lowercase SHA-256")
        self.expect_test_apk_sha256 = expect_test_apk_sha256
        self.aborted = False
        self.git_sha = git_sha
        self.expect_apk_sha256 = expect_apk_sha256
        self.timeout = 395 if phase in ("ssh-lifecycle", "wol-e2e", "wol-ime-matrix", "share-results") else 215 if phase == "ssh-sftp" else MAX_TIMEOUT_SECONDS
        self.command_count = 0
        self.phase = phase
        self.language = language
        self.run_id = validate_run_id(run_id)
        self.output_dir = Path(output_dir).resolve()
        self.output_dir.mkdir(parents=True, exist_ok=False, mode=0o700)
        self.output_dir.chmod(0o700)
        self.command_log = self.output_dir / "adb-commands.log"
        self.instrumentation_log = self.output_dir / "instrumentation.log"
        self.summary_path = self.output_dir / "summary.json"

    def _log_command(self, record: dict[str, Any]) -> None:
        with self.command_log.open("a", encoding="utf-8") as stream:
            stream.write(json.dumps(record, ensure_ascii=False, sort_keys=True) + "\n")
        self.command_log.chmod(0o600)

    def _adb(self, arguments: list[str], *, timeout: int = 20) -> bytes:
        command = [self.adb, "-s", self.serial, *arguments]
        self.command_count += 1
        self._log_command({"event": "start", "argv": command, "timeout_seconds": timeout})
        completed = subprocess.run(command, check=False, capture_output=True, timeout=timeout)
        self._log_command({"event": "finish", "argv": command, "adb_exit_code": completed.returncode})
        if completed.returncode != 0:
            raise ValueError("ADB evidence command failed")
        return completed.stdout

    def collect_build_identity(self) -> dict[str, Any]:
        packages: dict[str, Any] = {}
        for package in ("cz.netkit.app", "cz.netkit.app.test"):
            paths = _text(self._adb(["shell", "pm", "path", package])).splitlines()
            apk_paths = [line.removeprefix("package:").strip() for line in paths if line.startswith("package:")]
            if len(apk_paths) != 1 or not re.fullmatch(r"/data/app/[A-Za-z0-9_./=+~-]+\.apk", apk_paths[0]):
                raise ValueError("Expected one installed APK for " + package)
            apk_bytes = self._adb(["exec-out", "cat", apk_paths[0]])
            if not apk_bytes.startswith(b"PK"):
                raise ValueError("Installed APK is not a ZIP for " + package)
            digest = hashlib.sha256(apk_bytes).hexdigest()
            details = _text(self._adb(["shell", "dumpsys", "package", package]))
            version = re.search(r"\bversionCode=(\d+)", details)
            updated = re.search(r"\blastUpdateTime=([^\r\n]+)", details)
            if version is None or updated is None:
                raise ValueError("Missing package version/update evidence for " + package)
            packages[package] = {"sha256": digest, "versionCode": int(version.group(1)),
                                 "lastUpdateTime": updated.group(1).strip()}
        return {"git_sha": self.git_sha, "serial": self.serial, "packages": packages}

    def collect_landscape_screenshots(self) -> None:
        for name in landscape_shots(self.language):
            data = self._adb(["exec-out", "run-as", "cz.netkit.app", "cat",
                              f"files/m1-data/{self.run_id}/m1-evidence/{name}"])
            if not data.startswith(b"\x89PNG\r\n\x1a\n"):
                raise ValueError(f"Missing PNG evidence: {name}")
            (self.output_dir / name).write_bytes(data)

    def _write_summary(self, summary: dict[str, Any]) -> None:
        self.summary_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        self.summary_path.chmod(0o600)

    def _stop_client(self, process: subprocess.Popen[str], partial: str = "") -> str:
        """Drain only the client created by this runner; never stop an Android app."""
        try:
            if process.poll() is None:
                process.terminate()
            try:
                stdout, stderr = process.communicate(timeout=60 if self.phase in ("wol-e2e", "wol-ime-matrix") else 2)
            except subprocess.TimeoutExpired as error:
                partial = _text(error.stdout) + _text(error.stderr) or partial
                process.kill()
                stdout, stderr = process.communicate(timeout=2)
            # communicate() after timeout/interruption returns all buffered output,
            # including the prefix already attached to TimeoutExpired. Do not duplicate it.
            return _text(stdout) + _text(stderr) or partial
        except (OSError, subprocess.TimeoutExpired) as error:
            if isinstance(error, subprocess.TimeoutExpired):
                partial = _text(error.stdout) + _text(error.stderr) or partial
            self._log_command({"event": "client_cleanup_error", "reason": type(error).__name__})
            return partial
        finally:
            self._log_command({"event": "client_stopped", "client_pid": process.pid,
                               "client_exit_code": process.poll()})

    def _observe_app_process(self) -> list[dict[str, Any]]:
        """Observe for at most five seconds; pidof is not a session-state oracle."""
        observations: list[dict[str, Any]] = []
        started = time.monotonic()
        deadline = started + 5
        while (remaining := deadline - time.monotonic()) > 0:
            command = [self.adb, "-s", self.serial, "shell", "pidof", "cz.netkit.app"]
            self.command_count += 1
            self._log_command({"event": "start", "argv": command, "timeout_seconds": remaining})
            try:
                completed = subprocess.run(command, check=False, capture_output=True, timeout=remaining)
                pids = _text(completed.stdout).strip()
                state = "running" if completed.returncode == 0 and pids else (
                    "absent" if completed.returncode == 1 and not pids else "unavailable")
                observation = {"elapsed_seconds": round(time.monotonic() - started, 3),
                               "state": state, "pids": pids, "adb_exit_code": completed.returncode}
            except (OSError, subprocess.TimeoutExpired) as error:
                observation = {"elapsed_seconds": round(time.monotonic() - started, 3),
                               "state": "unavailable", "reason": type(error).__name__}
            observations.append(observation)
            self._log_command({"event": "process_observation", "argv": command, **observation})
            if observation["state"] == "absent":
                break
            time.sleep(max(0, min(0.25, deadline - time.monotonic())))
        return observations

    def run(self) -> PhaseResult:
        command = build_command(self.adb, self.serial, self.phase, self.run_id, self.language)
        markers = required_markers(self.phase, self.run_id, self.language)
        if self.phase in ("wol-e2e", "wol-ime-matrix"):
            command = [sys.executable, "-I", str(Path(__file__).with_name("run_wol_e2e.py")),
                       "--adb", self.adb, "--serial", self.serial, "--run-id", self.run_id,
                       "--artifacts-dir", str(self.output_dir / "wol")]
            if self.phase == "wol-ime-matrix":
                command.append("--matrix")
        started = time.monotonic()
        output = ""
        process: subprocess.Popen[str] | None = None
        wifi_listener: socket.socket | None = None
        identity: dict[str, Any] = {"git_sha": self.git_sha, "serial": self.serial}
        result = PhaseResult(False, False, self.phase, self.run_id, None, None, None,
                             markers, "run interrupted before completion")
        self._write_summary({**asdict(result), "build": identity})
        try:
            identity = self.collect_build_identity()
            self._write_summary({**asdict(result), "build": identity, "state": "READY"})
            if (self.expect_apk_sha256 is not None and
                    identity["packages"]["cz.netkit.app"]["sha256"] != self.expect_apk_sha256):
                raise ValueError("Installed application APK SHA-256 does not match expected build")
            if (self.expect_test_apk_sha256 is not None and
                    identity["packages"]["cz.netkit.app.test"]["sha256"] != self.expect_test_apk_sha256):
                raise ValueError("Installed test APK SHA-256 does not match expected build")
            if self.phase == "wol-vpn":
                wifi_listener = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                wifi_listener.bind(("127.0.0.1", 0))
                command[-1:-1] = ["-e", "wifiPort", str(wifi_listener.getsockname()[1])]
            for arguments in prepare_commands(self.phase):
                self._adb(arguments)
            self.command_count += 1
            self._log_command({"event": "start", "argv": command, "timeout_seconds": self.timeout})
            process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                       text=True, errors="replace")
            stdout, stderr = process.communicate(timeout=self.timeout)
            output = _text(stdout) + _text(stderr)
            completed = subprocess.CompletedProcess(command, process.returncode, stdout, stderr)
            if self.phase == "wol-ime-matrix":
                child = json.loads((self.output_dir / "wol" / self.run_id / "summary.json").read_text())
                passed = (completed.returncode == 0 and child.get("result") == "PASS"
                          and child.get("run_id") == self.run_id and child.get("serial") == self.serial
                          and child.get("matrix_completed") is True and child.get("matrix", {}).get("passed") is True)
                result = PhaseResult(passed, False, self.phase, self.run_id, completed.returncode,
                                     -1 if passed else None, "PASS" if passed else "FAIL", () if passed else ("WOL:MATRIX:COMPLETE",),
                                     "Diagnostic matrix completed; focus/IME results are in child log, not feature acceptance" if passed else "Matrix incomplete; see child evidence")
            elif self.phase == "wol-e2e":
                child = json.loads((self.output_dir / "wol" / self.run_id / "summary.json").read_text())
                passed = (completed.returncode == 0 and child.get("result") == "PASS"
                          and child.get("run_id") == self.run_id and child.get("serial") == self.serial
                          and child.get("write", {}).get("passed") is True and child.get("read", {}).get("passed") is True)
                result = PhaseResult(passed, False, self.phase, self.run_id, completed.returncode,
                                     -1 if passed else None, "PASS" if passed else "FAIL", () if passed else ("WOL:E2E:PASS",),
                                     "WoL UI, listener and external restart passed" if passed else "WoL nested runner failed; see wol evidence")
            else:
                result = parse_output(output, phase=self.phase, run_id=self.run_id,
                                      exit_code=completed.returncode, language=self.language)
                if result.passed and wifi_listener is not None:
                    verify_wol_wifi(wifi_listener)
                    output += "\nHOST_WOL_VPN:LOCAL_WIFI:3_PACKETS:PASS\n"
                if result.passed and self.phase in ("accessibility", "ssh-lock", "config-backup", "cell-hero"):
                    for name in PHASE_SCREENSHOTS[self.phase]:
                        path = f"files/m1-data/{self.run_id}/m1-evidence/{name}"
                        try:
                            png = self._adb(["exec-out", "run-as", "cz.netkit.app", "cat", path])
                        except subprocess.TimeoutExpired as error:
                            raise ValueError(f"Timed out collecting screenshot: {name}") from error
                        if not png.startswith(b"\x89PNG\r\n\x1a\n") or not png.endswith(b"IEND\xaeB`\x82"):
                            raise ValueError(f"Incomplete screenshot: {name}")
                        (self.output_dir / name).write_bytes(png)
                if self.phase == "landscape-mlo" and result.passed:
                    self.collect_landscape_screenshots()
        except subprocess.TimeoutExpired as error:
            self.aborted = True
            output = _text(error.stdout) + _text(error.stderr)
            result = PhaseResult(False, False, self.phase, self.run_id, None, None, None,
                                 markers, "ADB timed out; instrumentation may still be running")
            if process is not None:
                output = self._stop_client(process, output)
                identity["process_after_abort"] = self._observe_app_process()
        except (OSError, ValueError) as error:
            result = PhaseResult(False, False, self.phase, self.run_id, None, None, None,
                                 markers, str(error))
        except KeyboardInterrupt:
            self.aborted = True
            if process is not None:
                output = self._stop_client(process, output)
                identity["process_after_abort"] = self._observe_app_process()
            result = PhaseResult(False, False, self.phase, self.run_id, None, None, None,
                                 markers, "interrupted")
        finally:
            if wifi_listener is not None:
                wifi_listener.close()
            self.instrumentation_log.write_text(output, encoding="utf-8")
            self.instrumentation_log.chmod(0o600)
            self._log_command({"event": "finish", "argv": command, "adb_exit_code": result.adb_exit_code,
                               "duration_seconds": round(time.monotonic() - started, 3)})
            self._write_summary({**asdict(result), "build": identity, "command_count": self.command_count,
                                 "output_dir": str(self.output_dir), "instrumentation_may_be_running": self.aborted})
        return result


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True, help="absolute SDK path ending in platform-tools/adb")
    parser.add_argument("--serial", required=True, help="explicit emulator serial only")
    parser.add_argument("--phase", required=True, choices=tuple(PHASE_MARKERS))
    parser.add_argument("--language", choices=("cs", "en"), default="cs", help="app language for lan-tools, system-settings and landscape-mlo (default: cs)")
    parser.add_argument("--run-id", required=True, help="32 lowercase hex characters")
    parser.add_argument("--output-dir", required=True, help="new output directory for this run")
    parser.add_argument("--git-sha", required=True, help="full source commit SHA")
    parser.add_argument("--expect-apk-sha256", help="require installed application APK digest")
    parser.add_argument("--expect-test-apk-sha256", help="require installed test APK digest")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    try:
        runner = Runner(**vars(parse_args(argv)))
        result = runner.run()
    except (OSError, ValueError) as error:
        print(json.dumps({"passed": False, "reason": str(error)}, ensure_ascii=False))
        return 1
    print(json.dumps(asdict(result), ensure_ascii=False))
    return 0 if result.passed else 3 if result.skipped else 1


if __name__ == "__main__":
    raise SystemExit(main())
