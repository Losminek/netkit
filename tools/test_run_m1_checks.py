import json
import socket
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import m1_provision

from run_m1_checks import (
    MAX_TIMEOUT_SECONDS,
    PHASE_MARKERS,
    Runner,
    build_command,
    parse_args,
    parse_output,
    prepare_commands,
    required_markers,
    validate_adb_path,
    validate_run_id,
    validate_serial,
)


RUN_ID = "0123456789abcdef0123456789abcdef"
ADB = "/sdk/android/platform-tools/adb"


def passing_output(phase: str) -> str:
    markers = "\n".join(required_markers(phase, RUN_ID))
    if phase == "cell-detail":
        markers += ("\nCELL:DETAIL:LTE:band=3:earfcn=1300:pci=1:neighbors=0"
                    "\nCELL:DETAIL:LTE:cs:UI_VERIFIED\nCELL:DETAIL:LTE:en:UI_VERIFIED")
    if phase == "lan-tools":
        markers = markers.replace("LAN:DF_SUPPORTED:", "LAN:DF_SUPPORTED:true")
    return (
        markers
        + "\nINSTRUMENTATION_RESULT: netkit.result=PASS"
        + f"\nINSTRUMENTATION_RESULT: netkit.phase={phase}"
        + f"\nINSTRUMENTATION_RESULT: netkit.runId={RUN_ID}"
        + "\nINSTRUMENTATION_CODE: -1\n"
    )


def skipped_wifi_output() -> str:
    return (
        "PHASE:wifi:START\nWIFI:FOREGROUND_ACTIVITY:PASS\nWIFI:CURRENT_CONNECTION:PASS\n"
        "WIFI:SCAN:SKIP:THROTTLED_CONFIRMED\nPHASE:wifi:SKIP\n"
        "INSTRUMENTATION_RESULT: netkit.result=SKIP\n"
        "INSTRUMENTATION_RESULT: netkit.phase=wifi\n"
        f"INSTRUMENTATION_RESULT: netkit.runId={RUN_ID}\n"
        "INSTRUMENTATION_RESULT: netkit.skipReason=THROTTLED_CONFIRMED\n"
        "INSTRUMENTATION_CODE: -1\n"
    )


class InputAndCommandTests(unittest.TestCase):
    def test_requires_absolute_sdk_adb_and_emulator_serial(self) -> None:
        self.assertEqual(validate_adb_path(ADB), ADB)
        self.assertEqual(validate_serial("emulator-5554"), "emulator-5554")
        self.assertEqual(validate_run_id(RUN_ID), RUN_ID)
        for value in ("adb", "relative/platform-tools/adb", "/usr/bin/adb", "", "/tmp/adb"):
            with self.subTest(adb=value), self.assertRaises(ValueError):
                validate_adb_path(value)
        for value in ("0123456789ABCDEF", "localhost:5555", "emulator", "emulator-x", ""):
            with self.subTest(serial=value), self.assertRaises(ValueError):
                validate_serial(value)
        for value in ("f" * 31, "F" * 32, "f" * 33, "g" * 32):
            with self.subTest(run_id=value), self.assertRaises(ValueError):
                validate_run_id(value)

    def test_command_has_explicit_target_and_only_instrumentation_action(self) -> None:
        command = build_command(ADB, "emulator-5554", "lan", RUN_ID)
        self.assertEqual(command[1:3], ["-s", "emulator-5554"])
        self.assertEqual(command[3:7], ["shell", "am", "instrument", "-w"])
        self.assertIn("cz.netkit.app.test/cz.netkit.app.test.M1Instrumentation", command)
        self.assertNotIn("install", command)
        self.assertNotIn("push", command)
        self.assertNotIn("start", command)


class OutputParserTests(unittest.TestCase):
    def test_cell_hero_requires_width_descriptions_and_all_scenes(self) -> None:
        phase = "cell-hero"
        output = passing_output(phase)
        self.assertTrue(parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0).passed)
        for evidence in ("cs:dual:360dp", "en:dual:360dp", "cs:single:360dp", "cs:DESCRIPTION:LTE",
                         "en:DESCRIPTION:LTE", "SINR neuvedeno",
                         "SINR not reported", "cell-hero-dual-cs.png", "cell-hero-dual-en.png", "cell-hero-single-cs.png",
                         "widget-config-ocean-cell.png", "widget-config-ocean-ip.png"):
            with self.subTest(evidence=evidence):
                self.assertFalse(parse_output(output.replace(evidence, "missing"), phase=phase,
                                              run_id=RUN_ID, exit_code=0).passed)

    def test_config_backup_requires_each_ui_check_and_screenshot_in_both_languages(self) -> None:
        phase = "config-backup"
        output = passing_output(phase)
        def passed(log: str) -> bool:
            return parse_output(log, phase=phase, run_id=RUN_ID, exit_code=0).passed
        self.assertTrue(passed(output))
        for lang in ("cs", "en"):
            for evidence in [*(f"backup-{scene}-{lang}.png" for scene in
                               ("export", "warning", "corrupt", "password-error", "preview", "confirm")),
                             *(f"BACKUP:{step}:{lang}:PASS" for step in
                               ("ENCRYPTED", "CORRUPT", "AUTH_ERROR", "KEYLESS_NOTE", "SELECT_CONFIRM_CANCEL"))]:
                with self.subTest(evidence=evidence):
                    self.assertFalse(passed(output.replace(evidence, "missing")))
        for evidence in ("backup-rotated-picker-cs.png", "BACKUP:ROTATED_PICKER:cs:PASS"):
            with self.subTest(evidence=evidence):
                self.assertFalse(passed(output.replace(evidence, "missing")))

    def test_ssh_lock_requires_both_languages_and_all_guard_markers(self) -> None:
        phase = "ssh-lock"
        log = passing_output(phase)
        def passed(output: str) -> bool:
            return parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0).passed
        self.assertTrue(passed(log))
        for lang in ("cs", "en"):
            for evidence in (f"ssh-locked-{lang}.png", f"ssh-groups-{lang}.png", f"ssh-sort-{lang}.png",
                             *(f"SSH_LOCK:{check}:{lang}:PASS" for check in ("SHORTCUT", "SYSTEM_CANCEL", "DENIED", "DIRECTORY", "SORT"))):
                with self.subTest(evidence=evidence):
                    self.assertFalse(passed(log.replace(evidence, "missing")))

    def test_landscape_mlo_requires_every_view_and_language(self) -> None:
        for language in ("cs", "en"):
            command = build_command(ADB, "emulator-5556", "landscape-mlo", RUN_ID, language)
            self.assertIn(["-e", "language", language], [command[i:i + 3] for i in range(len(command))])
            output = passing_output("landscape-mlo").replace("-cs.png", f"-{language}.png").replace(
                "LANGUAGE:cs", f"LANGUAGE:{language}")
            def passes(log: str) -> bool:
                return parse_output(log, phase="landscape-mlo", run_id=RUN_ID, exit_code=0, language=language).passed
            self.assertTrue(passes(output))
            markers = required_markers("landscape-mlo", RUN_ID, language)
            self.assertEqual(sum(m.startswith("SCREENSHOT:") for m in markers), 13)
            for marker in markers:
                self.assertFalse(passes(output.replace(marker, "")), marker)

    def test_landscape_collects_only_run_scoped_pngs(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            runner = Runner(adb=ADB, serial="emulator-5556", phase="landscape-mlo", run_id=RUN_ID,
                            output_dir=str(Path(temp) / "artifacts"), language="en")
            with patch.object(runner, "_adb", return_value=b"\x89PNG\r\n\x1a\n") as adb:
                runner.collect_landscape_screenshots()
                for call in adb.call_args_list:
                    name = Path(call.args[0][-1]).name
                    self.assertEqual(call.args[0], ["exec-out", "run-as", "cz.netkit.app", "cat",
                                                    f"files/m1-data/{RUN_ID}/m1-evidence/{name}"])
                    self.assertTrue((runner.output_dir / name).is_file())
            with patch.object(runner, "_adb", return_value=b""):
                with self.assertRaisesRegex(ValueError, "Missing PNG"):
                    runner.collect_landscape_screenshots()

    def test_wol_vpn_requires_each_scenario(self) -> None:
        phase = "wol-vpn"
        output = passing_output(phase)
        self.assertTrue(parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0).passed)
        for scenario in ("TUNNEL", "NO_ROUTE", "LOCAL_WIFI", "OPT_OUT", "NETWORK_LOST", "NO_VPN"):
            with self.subTest(scenario=scenario):
                partial = output.replace(f"WOL_VPN:{scenario}:PASS", "")
                self.assertFalse(parse_output(partial, phase=phase, run_id=RUN_ID, exit_code=0).passed)

    def test_lan_tool_phases_require_instrumentation_evidence(self) -> None:
        evidence = f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/"
        for phase, markers in (
            ("lan-tools", ("LAN:LANGUAGE:cs", "LAN:SUBNET:PASS", "LAN:SUBNET:MASK_0:PASS",
                           "LAN:SUBNET:WILDCARD_32:PASS", evidence + "lan-subnet-wildcard.png", evidence + "lan-subnet.png",
                           evidence + "lan-ping-advanced.png", "LAN:DF_SUPPORTED:false")),
            ("lan-trace-pause", ("LAN:TRACE:RESUME_CANCEL:PASS",)),
        ):
            with self.subTest(phase=phase):
                args = parse_args(["--adb", ADB, "--serial", "emulator-5556", "--phase", phase,
                                   "--run-id", RUN_ID, "--output-dir", "unused", "--git-sha", "a" * 40])
                self.assertEqual(args.phase, phase)
                output = passing_output(phase).replace("LAN:DF_SUPPORTED:true", "LAN:DF_SUPPORTED:false")
                self.assertTrue(parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0).passed)
                for marker in (f"PHASE:{phase}:START", *markers, f"PHASE:{phase}:PASS"):
                    with self.subTest(marker=marker):
                        partial = output.replace(marker, "")
                        self.assertFalse(parse_output(partial, phase=phase, run_id=RUN_ID, exit_code=0).passed)
        invalid = passing_output("lan-tools").replace("LAN:DF_SUPPORTED:true", "LAN:DF_SUPPORTED:")
        self.assertFalse(parse_output(invalid, phase="lan-tools", run_id=RUN_ID, exit_code=0).passed)

    def test_ssh_background_sftp_phases_require_every_marker_and_screenshot(self) -> None:
        evidence = f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/"
        for phase, markers in (
            ("ssh-background", ("SSH_BG:SERVICE_FOREGROUND:PASS", "SSH_BG:NOTIFICATION_PRIVATE:PASS",
                                "SSH_BG:SESSION_SURVIVES_BACKGROUND:PASS", "SSH_BG:DISCONNECT_ALL_STOPS_SERVICE:PASS",
                                "SSH_BG:PERMISSION_STATE:granted", evidence + "ssh-bg-notification.png")),
            ("ssh-background-denied", ("SSH_BG:PERMISSION_ASKED_AT_CONNECT:PASS", "SSH_BG:NO_SERVICE_WITHOUT_NOTIFICATIONS:PASS",
                                       "SSH_BG:FALLBACK_LIMIT_CLOSES:PASS", evidence + "ssh-bg-limited.png")),
            ("ssh-sftp", ("SFTP:DOTDOT_NORMALIZED_BY_SERVER:PASS", "SFTP:UPLOAD_EXISTING_TARGET_UNTOUCHED:PASS",
                          "SFTP:UPLOAD_CANCEL_REMOVES_TEMP:PASS", "SFTP:PUBLISH_NEVER_OVERWRITES:PASS",
                          "SFTP_UI:SAF_DOWNLOAD:PASS", "SFTP:CANCEL_HANGING_PEER:PASS", "SFTP:IO_TIMEOUT_HANGING_PEER:PASS",
                          "SFTP:CLOSE_DURING_OPEN_RELEASES:PASS", "SFTP:CHANNELS_RELEASED:PASS", evidence + "sftp-browser.png")),
            ("ssh-forwards-panel", ("SSH_FWD_UI:TERMINAL_VISIBLE_WITH_IME:PASS", evidence + "ssh-forwards-ime.png")),
        ):
            output = passing_output(phase)
            self.assertTrue(parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0).passed)
            for marker in (f"PHASE:{phase}:START", *markers, f"PHASE:{phase}:PASS"):
                with self.subTest(phase=phase, marker=marker):
                    self.assertFalse(parse_output(output.replace(marker, ""), phase=phase, run_id=RUN_ID, exit_code=0).passed)
        # The granted phase must never pass on the denied phase's evidence.
        denied = passing_output("ssh-background").replace("SSH_BG:PERMISSION_STATE:granted", "SSH_BG:PERMISSION_STATE:denied")
        self.assertFalse(parse_output(denied, phase="ssh-background", run_id=RUN_ID, exit_code=0).passed)

    def test_lan_rozsireni_phases_require_markers_and_screenshots(self) -> None:
        evidence = f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/"
        for phase, markers in (
            ("lan-list", ("LAN_LIST:FIRST_FRAME_MS:legacy=", "LAN_LIST:SCROLL_END_ROW_254:PASS", "LAN_LIST:ANCHOR_KEPT_ON_INSERT:PASS",
                          evidence + "lan-list-top.png", evidence + "lan-list-middle.png")),
            ("lan-v39", ("LAN_INFO:CARD:PASS", "LAN_IPV6:PING_LOOPBACK_VM:PASS", "LAN_IPV6:TCP_LOOPBACK_OPEN:PASS",
                         "LAN_IPV6:AAAA_LOCALHOST:", evidence + "lan-network-info.png")),
            ("lan-udp", ("LAN_UDP:SNMP:PASS", "LAN_UDP:NTP:PASS", "LAN_UDP:DNS_VERSION:PASS", "LAN_UDP:WRONG_COMMUNITY_SILENT:PASS")),
            ("wol-secureon", ("WOL_SECUREON:STORED_NOT_EXPORTED:PASS", "WOL_SECUREON:SENT_TO_HOST_LISTENER:PASS")),
        ):
            with self.subTest(phase=phase):
                command = build_command(ADB, "emulator-5556", phase, RUN_ID)
                self.assertEqual(command[1:3], ["-s", "emulator-5556"])
                output = passing_output(phase)
                self.assertTrue(parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0).passed)
                for marker in (f"PHASE:{phase}:START", *markers, f"PHASE:{phase}:PASS"):
                    with self.subTest(marker=marker):
                        self.assertFalse(parse_output(output.replace(marker, ""), phase=phase, run_id=RUN_ID, exit_code=0).passed)

    def test_ssh_productivity_phases_require_every_marker_and_screenshot(self) -> None:
        evidence = f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/"
        for phase, markers in (
            ("ssh-forward", ("SSH_FWD:LISTEN_LOOPBACK_ONLY:PASS", "SSH_FWD:LOCAL_ECHO:PASS", "SSH_FWD:SOCKS_CONNECT_ECHO:PASS",
                             "SSH_FWD:SOCKS_BIND_REJECTED:PASS", "SSH_JUMP:PER_HOP_TOFU:PASS", "SSH_JUMP:TARGET_SHELL:PASS",
                             "SSH_JUMP:CYCLE_REJECTED:PASS")),
            ("ssh-snippet-log", ("SSH_SNIPPET:SENT_FROM_BAR:PASS", "SSH_LOG:SAF_FILE_PLAIN_TEXT:PASS",
                                 evidence + "ssh-snippet-bar.png", evidence + "ssh-log-warning.png")),
            ("ssh-xterm", ("SSH_XTERM:COLORS_256:PASS", "SSH_XTERM:ALT_SCREEN:PASS", "SSH_XTERM:TITLE_SHOWN:PASS",
                           "SSH_XTERM:ALT_RESTORED:PASS", evidence + "ssh-xterm-colors.png", evidence + "ssh-xterm-alt.png",
                           evidence + "ssh-xterm-main.png")),
        ):
            output = passing_output(phase)
            self.assertTrue(parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0).passed)
            for marker in (f"PHASE:{phase}:START", *markers, f"PHASE:{phase}:PASS"):
                with self.subTest(phase=phase, marker=marker):
                    self.assertFalse(parse_output(output.replace(marker, ""), phase=phase, run_id=RUN_ID, exit_code=0).passed)

    def test_accessibility_requires_semantics_and_screenshots_in_both_languages(self) -> None:
        output = passing_output("accessibility")
        command = build_command(ADB, "emulator-5556", "accessibility", RUN_ID)
        self.assertEqual(command[1:3], ["-s", "emulator-5556"])
        self.assertTrue(parse_output(output, phase="accessibility", run_id=RUN_ID, exit_code=0).passed)
        for language in ("cs", "en"):
            markers = [f"ACCESSIBILITY:{language}:{name}:PASS" for name in
                       ("HEADING_STATUS_TARGET", "OFFSCREEN", "LAN_RESULTS", "speed", "iperf", "CHARTS", "SPECTRUM")]
            markers += [f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/accessibility-{language}-{scene}.png"
                        for scene in ("ping", "lan", "speed", "iperf", "charts", "spectrum")]
            for marker in markers:
                with self.subTest(marker=marker):
                    partial = parse_output(output.replace(marker, ""), phase="accessibility", run_id=RUN_ID, exit_code=0)
                    self.assertIn(marker, partial.missing_markers)
                    self.assertFalse(partial.passed)

    def test_requires_result_phase_run_id_code_and_every_phase_marker(self) -> None:
        for phase in PHASE_MARKERS:
            with self.subTest(phase=phase):
                result = parse_output(passing_output(phase), phase=phase, run_id=RUN_ID, exit_code=0)
                self.assertTrue(result.passed, result.reason)
                self.assertEqual(result.missing_markers, ())
                self.assertEqual(result.instrumentation_code, -1)

    def test_rejects_missing_markers_even_if_instrumentation_says_pass(self) -> None:
        output = passing_output("lan").replace("LAN:TCP_CLOSED:PASS", "")
        result = parse_output(output, phase="lan", run_id=RUN_ID, exit_code=0)
        self.assertFalse(result.passed)
        self.assertEqual(result.missing_markers, ("LAN:TCP_CLOSED:PASS",))

    def test_rejects_nonzero_adb_exit_bad_result_phase_runid_or_code(self) -> None:
        cases = (
            (passing_output("ui"), 2, RUN_ID, -1, 2),
            (passing_output("ui").replace("netkit.result=PASS", "netkit.result=FAIL"), 0, RUN_ID, -1, 1),
            (passing_output("ui").replace("netkit.phase=ui", "netkit.phase=ssh"), 0, RUN_ID, -1, 1),
            (passing_output("ui").replace(f"netkit.runId={RUN_ID}", f"netkit.runId={'f' * 32}"), 0, RUN_ID, -1, 1),
            (passing_output("ui").replace("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_CODE: 0"), 0, RUN_ID, 0, 1),
        )
        for output, exit_code, run_id, expected_code, expected_exit in cases:
            with self.subTest(exit_code=exit_code, expected_code=expected_code):
                result = parse_output(output, phase="ui", run_id=run_id, exit_code=exit_code)
                self.assertFalse(result.passed)

    def test_rejects_conflicting_duplicate_result_fields(self) -> None:
        output = passing_output("ssh") + "\nINSTRUMENTATION_RESULT: netkit.result=PASS\nINSTRUMENTATION_RESULT: netkit.result=FAIL\n"
        result = parse_output(output, phase="ssh", run_id=RUN_ID, exit_code=0)
        self.assertFalse(result.passed)
        self.assertIn("netkit.result is not an allowed outcome", result.reason)

    def test_wifi_skip_is_a_distinct_valid_nonpass_outcome(self) -> None:
        result = parse_output(skipped_wifi_output(), phase="wifi", run_id=RUN_ID, exit_code=0)
        self.assertFalse(result.passed)
        self.assertTrue(result.skipped)
        self.assertEqual(result.instrumentation_result, "SKIP")

    def test_wifi_skip_without_reason_or_matching_markers_fails_closed(self) -> None:
        output = skipped_wifi_output().replace(
            "netkit.skipReason=THROTTLED_CONFIRMED", "netkit.skipReason=OTHER"
        )
        result = parse_output(output, phase="wifi", run_id=RUN_ID, exit_code=0)
        self.assertFalse(result.passed)
        self.assertFalse(result.skipped)
        self.assertIn("skipReason", result.reason)

    def test_phase_fail_marker_rejects_otherwise_complete_pass(self) -> None:
        for phase in ("wifi", "wifi-denied"):
            with self.subTest(phase=phase):
                output = passing_output(phase) + f"\nPHASE:{phase}:FAIL\n"
                result = parse_output(output, phase=phase, run_id=RUN_ID, exit_code=0)
                self.assertFalse(result.passed)
                self.assertIn("failure marker", result.reason)


class RunnerTests(unittest.TestCase):
    def setUp(self) -> None:
        identity = {"serial": "emulator-5554", "git_sha": "a" * 40,
                    "packages": {"cz.netkit.app": {"sha256": "b" * 64}}}
        patcher = patch.object(Runner, "collect_build_identity", return_value=identity)
        patcher.start()
        self.addCleanup(patcher.stop)

    def test_wol_vpn_requires_three_real_host_datagrams(self) -> None:
        magic = bytes.fromhex("ff" * 6 + "020000123456" * 16)
        for payloads, passes in (([magic] * 3, True), ([magic] * 2, False),
                                 ([magic] * 4, False), ([magic, magic, b"wrong"], False)):
            with self.subTest(passes=passes, payloads=len(payloads)), tempfile.TemporaryDirectory() as root:
                runner = Runner(adb=ADB, serial="emulator-5556", phase="wol-vpn", run_id=RUN_ID,
                                output_dir=str(Path(root) / "run"))

                def simulate(command: list[str], **kwargs: object) -> Mock:
                    port = int(command[command.index("wifiPort") + 1])
                    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sender:
                        for payload in payloads:
                            sender.sendto(payload, ("127.0.0.1", port))
                    client = Mock(returncode=0)
                    client.communicate.return_value = (passing_output("wol-vpn"), "")
                    return client

                with patch("run_m1_checks.subprocess.Popen", side_effect=simulate):
                    self.assertEqual(runner.run().passed, passes)
                self.assertEqual("HOST_WOL_VPN:LOCAL_WIFI:3_PACKETS:PASS" in runner.instrumentation_log.read_text(), passes)

    def test_lan_tools_forwards_language_and_requires_matching_evidence(self) -> None:
        for language in ("cs", "en"):
            with self.subTest(language=language), tempfile.TemporaryDirectory() as temporary:
                options = ["--language", "en"] if language == "en" else []
                args = parse_args(["--adb", ADB, "--serial", "emulator-5556", "--phase", "lan-tools",
                                   "--run-id", RUN_ID, "--output-dir", str(Path(temporary) / "run"),
                                   "--git-sha", "a" * 40, *options])
                output = passing_output("lan-tools").replace("LAN:LANGUAGE:cs", f"LAN:LANGUAGE:{language}")
                client = Mock(returncode=0)
                client.communicate.return_value = (output, "")
                with patch("run_m1_checks.subprocess.Popen", return_value=client) as launch:
                    result = Runner(**vars(args)).run()
                self.assertTrue(result.passed, result.reason)
                self.assertEqual(launch.call_args.args[0][-4:-1], ["-e", "language", language])
                other = "cs" if language == "en" else "en"
                mismatch = parse_output(output, phase="lan-tools", run_id=RUN_ID, exit_code=0, language=other)
                self.assertFalse(mismatch.passed)
                self.assertEqual(mismatch.missing_markers, (f"LAN:LANGUAGE:{other}",))

    def test_system_settings_forwards_language_and_requires_language_evidence(self) -> None:
        evidence = f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/"
        for language, other in (("cs", "en"), ("en", "cs")):
            with self.subTest(language=language), tempfile.TemporaryDirectory() as temporary:
                command = build_command(ADB, "emulator-5556", "system-settings", RUN_ID, language)
                self.assertEqual(command[1:3], ["-s", "emulator-5556"])
                self.assertEqual(command[-4:-1], ["-e", "language", language])
                markers = required_markers("system-settings", RUN_ID, language)
                for marker in (f"SYSTEM:LANGUAGE:{language}", evidence + f"settings-language-{other}.png",
                               evidence + "settings-dark.png", "SYSTEM:BACK:OVERVIEW_LEAVES_APP:PASS",
                               "SYSTEM:KEEP_SCREEN:OVERLAP:ON", "SYSTEM:KEEP_SCREEN:WINDOW_FLAG:VERIFIED",
                               "SYSTEM:CANCELLED_CALLER:LAN_CONSENT:STATE_AND_PREFS_VERIFIED",
                               "SYSTEM:DELETE:TARGET_HISTORY:FAVORITES_PRESERVED", "SYSTEM:LANGUAGE:SSH_CHANNEL:VERIFIED",
                               "SYSTEM:IPERF_TARGET:STORED_NOT_FORM:UI_VERIFIED",
                               "SYSTEM:CANCELLED_CALLER:IPERF_TARGET:STATE_AND_STORE_VERIFIED"):
                    self.assertIn(marker, markers)
                output = (
                    "\n".join(markers)
                    + "\nINSTRUMENTATION_RESULT: netkit.result=PASS"
                    + "\nINSTRUMENTATION_RESULT: netkit.phase=system-settings"
                    + f"\nINSTRUMENTATION_RESULT: netkit.runId={RUN_ID}"
                    + "\nINSTRUMENTATION_CODE: -1\n"
                )
                args = parse_args(["--adb", ADB, "--serial", "emulator-5556", "--phase", "system-settings",
                                   "--language", language, "--run-id", RUN_ID,
                                   "--output-dir", str(Path(temporary) / "run"), "--git-sha", "a" * 40])
                client = Mock(returncode=0)
                client.communicate.return_value = (output, "")
                with patch("run_m1_checks.subprocess.Popen", return_value=client) as launch:
                    result = Runner(**vars(args)).run()
                self.assertTrue(result.passed, result.reason)
                self.assertEqual(launch.call_args.args[0][-4:-1], ["-e", "language", language])
                mismatch = parse_output(output, phase="system-settings", run_id=RUN_ID, exit_code=0, language=other)
                self.assertFalse(mismatch.passed)
                for marker in ("SYSTEM:KEEP_SCREEN:RELEASED:OFF", "SYSTEM:LANGUAGE:UI_SWITCH:PASS", "PHASE:system-settings:PASS"):
                    partial = output.replace(marker, "")
                    self.assertFalse(parse_output(partial, phase="system-settings", run_id=RUN_ID, exit_code=0,
                                                  language=language).passed)
        with self.assertRaises(ValueError):
            build_command(ADB, "emulator-5556", "system-settings", RUN_ID, "de")
    def test_accessibility_collects_png_files_and_rejects_truncation(self) -> None:
        png = b"\x89PNG\r\n\x1a\n" + bytes.fromhex("0000000049454e44ae426082")
        for payload, complete in ((png, True), (png[:-4], False)):
            with self.subTest(complete=complete), tempfile.TemporaryDirectory() as temporary:
                dest = Path(temporary) / "run"
                runner = Runner(adb=ADB, serial="emulator-5556", phase="accessibility", run_id=RUN_ID, output_dir=str(dest))
                client = Mock(returncode=0)
                client.communicate.return_value = (passing_output("accessibility"), "")
                with patch("run_m1_checks.subprocess.Popen", return_value=client), patch.object(runner, "_adb", return_value=payload) as fetch:
                    result = runner.run()
                self.assertEqual(result.passed, complete, result.reason)
                if complete:
                    files = list(dest.glob("*.png"))
                    self.assertEqual(len(files), 12)
                    for path in files:
                        fetch.assert_any_call(["exec-out", "run-as", "cz.netkit.app", "cat",
                                               f"files/m1-data/{RUN_ID}/m1-evidence/{path.name}"])
                        self.assertEqual(path.read_bytes(), payload)
                else:
                    self.assertIn("Incomplete screenshot", result.reason)

    def test_runner_issues_one_scoped_command_and_writes_evidence(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            output_dir = Path(temporary) / "run"
            runner = Runner(adb=ADB, serial="emulator-5554", phase="ui", run_id=RUN_ID,
                            output_dir=str(output_dir))
            client = Mock(returncode=0)
            client.communicate.return_value = (passing_output("ui"), "")
            with patch("run_m1_checks.subprocess.Popen", return_value=client) as run_adb:
                result = runner.run()
            self.assertTrue(result.passed, result.reason)
            run_adb.assert_called_once()
            args, kwargs = run_adb.call_args
            command = args[0]
            self.assertEqual(command[1:3], ["-s", "emulator-5554"])
            client.communicate.assert_called_once_with(timeout=MAX_TIMEOUT_SECONDS)
            self.assertEqual(kwargs["stdout"], subprocess.PIPE)
            self.assertEqual(kwargs["stderr"], subprocess.PIPE)
            self.assertEqual(kwargs["errors"], "replace")
            logged = (output_dir / "adb-commands.log").read_text(encoding="utf-8")
            self.assertIn('"-s", "emulator-5554"', logged)
            self.assertIn('"event": "finish"', logged)
            self.assertEqual((output_dir / "instrumentation.log").read_text(encoding="utf-8"), passing_output("ui"))
            self.assertTrue(json.loads((output_dir / "summary.json").read_text(encoding="utf-8"))["passed"])

    def test_timeout_fails_closed_and_keeps_partial_output_without_retry(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            output_dir = Path(temporary) / "run"
            runner = Runner(adb=ADB, serial="emulator-5554", phase="ssh", run_id=RUN_ID,
                            output_dir=str(output_dir))
            timeout = subprocess.TimeoutExpired([ADB], MAX_TIMEOUT_SECONDS, output="partial", stderr="")
            client = Mock(pid=123, returncode=-15)
            client.poll.side_effect = [None, -15]
            client.communicate.side_effect = [timeout, ("partial", "")]
            with patch("run_m1_checks.subprocess.Popen", return_value=client) as run_adb, \
                    patch.object(runner, "_observe_app_process", return_value=[{"state": "absent"}]):
                result = runner.run()
            client.terminate.assert_called_once()
            client.kill.assert_not_called()
            self.assertFalse(result.passed)
            self.assertIn("timed out", result.reason)
            self.assertEqual(run_adb.call_count, 1)  # no instrumentation retry
            self.assertEqual((output_dir / "instrumentation.log").read_text(encoding="utf-8"), "partial")

    def test_nonzero_exit_is_fail_even_with_all_markers(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            output_dir = Path(temporary) / "run"
            runner = Runner(adb=ADB, serial="emulator-5554", phase="lan", run_id=RUN_ID,
                            output_dir=str(output_dir))
            client = Mock(returncode=1)
            client.communicate.return_value = (passing_output("lan"), "")
            with patch("run_m1_checks.subprocess.Popen", return_value=client):
                result = runner.run()
            self.assertFalse(result.passed)
            self.assertIn("exited 1", result.reason)

    def test_interrupt_drains_partial_output_and_records_process_observation(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            runner = Runner(adb=ADB, serial="emulator-5554", phase="ssh", run_id=RUN_ID,
                            output_dir=str(Path(temporary) / "run"))
            client = Mock(pid=123, returncode=-15)
            client.poll.side_effect = [None, -15]
            client.communicate.side_effect = [KeyboardInterrupt(), (b"prefix\xfftail", b"diagnostic")]
            absent = subprocess.CompletedProcess([], 1, b"", b"")
            with patch("run_m1_checks.subprocess.Popen", return_value=client) as launch, \
                    patch("run_m1_checks.subprocess.run", return_value=absent) as observe:
                result = runner.run()
            self.assertEqual(result.reason, "interrupted")
            self.assertFalse(result.passed)
            launch.assert_called_once()
            client.terminate.assert_called_once()
            self.assertEqual(runner.instrumentation_log.read_text(), "prefix\ufffdtaildiagnostic")
            summary = json.loads(runner.summary_path.read_text())
            self.assertEqual(summary["build"]["process_after_abort"][0]["state"], "absent")
            self.assertEqual(observe.call_args.args[0],
                             [ADB, "-s", "emulator-5554", "shell", "pidof", "cz.netkit.app"])
            self.assertNotIn("force-stop", runner.command_log.read_text())

    def test_timeout_drains_complete_output_without_duplicate_prefix(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            runner = Runner(adb=ADB, serial="emulator-5554", phase="ssh", run_id=RUN_ID,
                            output_dir=str(Path(temporary) / "run"))
            client = Mock(pid=123, returncode=-9)
            client.poll.side_effect = [None, -9]
            client.communicate.side_effect = [
                subprocess.TimeoutExpired([], 125, output=b"prefix"),
                subprocess.TimeoutExpired([], 2, output=b"prefix-more"),
                ("prefix-more-final", "stderr"),
            ]
            with patch("run_m1_checks.subprocess.Popen", return_value=client), \
                    patch.object(runner, "_observe_app_process", return_value=[]):
                result = runner.run()
            self.assertFalse(result.passed)
            client.terminate.assert_called_once()
            client.kill.assert_called_once()  # only the owned client PID
            self.assertEqual(runner.instrumentation_log.read_text(), "prefix-more-finalstderr")

    def test_pidof_polls_until_absent_and_records_each_explicit_command(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            runner = Runner(adb=ADB, serial="emulator-5554", phase="lan", run_id=RUN_ID,
                            output_dir=str(Path(temporary) / "run"))
            with patch("run_m1_checks.subprocess.run", side_effect=[
                subprocess.CompletedProcess([], 0, b"451\n", b""),
                subprocess.CompletedProcess([], 1, b"", b""),
            ]) as execute, patch("run_m1_checks.time.sleep"):
                observations = runner._observe_app_process()
            self.assertEqual([item["state"] for item in observations], ["running", "absent"])
            self.assertEqual(execute.call_count, 2)
            for call in execute.call_args_list:
                self.assertEqual(call.args[0][1:3], ["-s", "emulator-5554"])
                self.assertGreater(call.kwargs["timeout"], 0)
                self.assertLessEqual(call.kwargs["timeout"], 5)
            records = [json.loads(line) for line in runner.command_log.read_text().splitlines()]
            self.assertEqual(sum(item["event"] == "process_observation" for item in records), 2)

    def test_pidof_stops_at_five_seconds_even_if_app_remains(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            runner = Runner(adb=ADB, serial="emulator-5554", phase="lan", run_id=RUN_ID,
                            output_dir=str(Path(temporary) / "run"))
            with patch("run_m1_checks.subprocess.run", return_value=
                       subprocess.CompletedProcess([], 0, b"451", b"")) as execute, \
                    patch("run_m1_checks.time.monotonic", side_effect=[0, 0, 4.9, 5, 5]), \
                    patch("run_m1_checks.time.sleep"):
                observations = runner._observe_app_process()
            self.assertEqual(len(observations), 1)
            execute.assert_called_once()
            self.assertEqual(observations[0]["state"], "running")

    def test_output_directory_must_be_new(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            with self.assertRaises(FileExistsError):
                Runner(adb=ADB, serial="emulator-5554", phase="lan", run_id=RUN_ID,
                       output_dir=temporary)


class WifiExtensionsPhaseTests(unittest.TestCase):
    """Zadání 38: the wifi-extensions phase needs every UI marker and both SAF file read-backs."""

    def test_wifi_extensions_requires_saf_and_ui_markers(self) -> None:
        args = parse_args(["--adb", ADB, "--serial", "emulator-5556", "--phase", "wifi-extensions",
                           "--run-id", RUN_ID, "--output-dir", "unused", "--git-sha", "a" * 40])
        self.assertEqual(args.phase, "wifi-extensions")
        command = build_command(ADB, "emulator-5556", "wifi-extensions", RUN_ID)
        self.assertEqual(command[1:3], ["-s", "emulator-5556"])
        self.assertNotIn("language", command)
        output = passing_output("wifi-extensions")
        self.assertTrue(parse_output(output, phase="wifi-extensions", run_id=RUN_ID, exit_code=0).passed)
        for marker in ("WIFI:EXPORT:CSV:SAF_FILE_VERIFIED", "WIFI:EXPORT:JSON:SAF_FILE_VERIFIED", "WIFI:PIN:ORDER:UI_VERIFIED",
                       "WIFI:ESS_GROUPS:UI_VERIFIED", "WIFI:WALK:SUMMARY:UI_VERIFIED", "WIFI:PIN:MISSING_UNPIN:UI_VERIFIED",
                       "PHASE:wifi-extensions:PASS"):
            with self.subTest(marker=marker):
                self.assertIn(marker, PHASE_MARKERS["wifi-extensions"])
                partial = output.replace(marker + "\n", "\n")
                result = parse_output(partial, phase="wifi-extensions", run_id=RUN_ID, exit_code=0)
                self.assertFalse(result.passed)
                self.assertIn(marker, result.missing_markers)


class ToolsTargetsPhaseTests(unittest.TestCase):
    """Zadání 48: tools-targets needs every CS/EN marker and all eight screenshots."""

    def test_markers_and_screenshots_are_required(self) -> None:
        command = build_command(ADB, "emulator-5556", "tools-targets", RUN_ID)
        self.assertEqual(command[1:3], ["-s", "emulator-5556"])
        self.assertNotIn("language", command)
        output = passing_output("tools-targets")
        self.assertTrue(parse_output(output, phase="tools-targets", run_id=RUN_ID, exit_code=0).passed)
        required = required_markers("tools-targets", RUN_ID)
        for language in ("cs", "en"):
            for name in ("tools-targets-menu", "tools-targets-star", "tools-tcp-ping", "tools-mac"):
                self.assertIn(f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/{name}-{language}.png", required)
        for marker in ("TARGETS:MENU_FILTERED:en:UI_VERIFIED", "TARGETS:CLEAR_KEEPS_FAVORITES:cs:PASS",
                       "TCP_PING:LOOPBACK:cs:sent=4;received=4;rtt=", "TCP_PING:REFUSED_IS_LOSS:PASS",
                       "TCP_PING:ONE_CONNECTION_AT_A_TIME:PASS:max=", "MAC_VENDOR:TABLE:PASS", "MAC_VENDOR:en:UI_VERIFIED", "MAC_VENDOR:EXPORT_ERROR_VISIBLE:cs:PASS",
                       f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/tools-mac-en.png", "PHASE:tools-targets:PASS"):
            with self.subTest(marker=marker):
                partial = "\n".join(line for line in output.splitlines() if not line.startswith(marker))
                result = parse_output(partial, phase="tools-targets", run_id=RUN_ID, exit_code=0)
                self.assertFalse(result.passed)
                self.assertIn(marker, result.missing_markers)

    def test_three_lost_samples_do_not_pass_as_four_replies(self) -> None:
        output = passing_output("tools-targets").replace("TCP_PING:LOOPBACK:en:sent=4;received=4;rtt=",
                                                         "TCP_PING:LOOPBACK:en:sent=4;received=1;rtt=")
        result = parse_output(output, phase="tools-targets", run_id=RUN_ID, exit_code=0)
        self.assertFalse(result.passed)


class NetStatusWidgetPhaseTests(unittest.TestCase):
    """Zadání 37: the netstatus-widget phase needs both positive controls, every refresh check and all drawings."""

    def test_netstatus_widget_requires_controls_refresh_and_renders(self) -> None:
        args = parse_args(["--adb", ADB, "--serial", "emulator-5556", "--phase", "netstatus-widget",
                           "--run-id", RUN_ID, "--output-dir", "unused", "--git-sha", "a" * 40])
        self.assertEqual(args.phase, "netstatus-widget")
        command = build_command(ADB, "emulator-5556", "netstatus-widget", RUN_ID)
        self.assertEqual(command[1:3], ["-s", "emulator-5556"])
        output = passing_output("netstatus-widget")
        self.assertTrue(parse_output(output, phase="netstatus-widget", run_id=RUN_ID, exit_code=0).passed)
        for marker in ("NETSTATUS:LOCATION_CONTROL_NOTED:PASS", "NETSTATUS:REFRESH_NO_LOCATION_OP:PASS",
                       "NETSTATUS:TRAFFIC_CONTROL_COUNTED:PASS", "NETSTATUS:REFRESH_NO_TRAFFIC:PASS",
                       "NETSTATUS:REFRESH_UNDER_10S:PASS", "NETSTATUS:REFRESH_RADIO_UPDATED_SSID_KEPT:PASS",
                       "NETSTATUS:RENDER:lockscreen-medium:PASS", "NETSTATUS:RENDER:stale-small:PASS",
                       f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/netstatus-fresh-medium-ssid.png",
                       "PHASE:netstatus-widget:PASS"):
            with self.subTest(marker=marker):
                partial = output.replace(marker + "\n", "\n")
                result = parse_output(partial, phase="netstatus-widget", run_id=RUN_ID, exit_code=0)
                self.assertFalse(result.passed)
                self.assertIn(marker, result.missing_markers)


class CellDetailPhaseTests(unittest.TestCase):
    """Zadání 53: cell-detail revokes the permissions first and needs every marker and screenshot."""

    def setUp(self) -> None:
        identity = {"serial": "emulator-5556", "git_sha": "a" * 40,
                    "packages": {"cz.netkit.app": {"sha256": "b" * 64}}}
        patcher = patch.object(Runner, "collect_build_identity", return_value=identity)
        patcher.start()
        self.addCleanup(patcher.stop)

    def test_markers_and_screenshots_are_required(self) -> None:
        output = passing_output("cell-detail")
        self.assertTrue(parse_output(output, phase="cell-detail", run_id=RUN_ID, exit_code=0).passed)
        required = required_markers("cell-detail", RUN_ID)
        for name in ("cell-detail-permission-cs", "cell-detail-cs", "cell-detail-en"):
            self.assertIn(f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/{name}.png", required)
        for marker in ("CELL:DETAIL:NO_REQUEST_WITHOUT_PERMISSION:PASS", "CELL:DETAIL:PERMISSION:UI_VERIFIED",
                       "CELL:DETAIL:LTE:band=", "CELL:DETAIL:LTE:cs:UI_VERIFIED", "CELL:DETAIL:LTE:en:UI_VERIFIED",
                       "CELL:DETAIL:FORGET_ON_COLLAPSE:PASS", f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/cell-detail-en.png"):
            with self.subTest(marker=marker):
                partial = "\n".join(line for line in output.splitlines() if not line.startswith(marker))
                result = parse_output(partial, phase="cell-detail", run_id=RUN_ID, exit_code=0)
                self.assertFalse(result.passed)
                self.assertIn(marker, result.missing_markers)

    def test_complete_nr_markers_pass(self) -> None:
        output = passing_output("cell-detail").replace("LTE:", "NR:").replace("earfcn=", "nrarfcn=")
        self.assertTrue(parse_output(output, phase="cell-detail", run_id=RUN_ID, exit_code=0).passed)

    def test_mixed_technologies_fail_even_alongside_a_complete_set(self) -> None:
        lte = passing_output("cell-detail")
        en_marker = "CELL:DETAIL:LTE:en:UI_VERIFIED"
        nr_marker = "CELL:DETAIL:NR:en:UI_VERIFIED"
        for output in (lte.replace(en_marker, nr_marker), lte + nr_marker):
            with self.subTest(output=output):
                self.assertFalse(parse_output(output, phase="cell-detail", run_id=RUN_ID, exit_code=0).passed)

    def test_incomplete_nr_and_absent_technology_fail(self) -> None:
        nr = passing_output("cell-detail").replace("LTE:", "NR:").replace("earfcn=", "nrarfcn=")
        for prefix in ("CELL:DETAIL:NR:band=", "CELL:DETAIL:NR:cs:", "CELL:DETAIL:NR:en:", "CELL:DETAIL:NR:"):
            with self.subTest(prefix=prefix):
                output = "\n".join(line for line in nr.splitlines() if not line.startswith(prefix))
                self.assertFalse(parse_output(output, phase="cell-detail", run_id=RUN_ID, exit_code=0).passed)

    def test_only_cell_detail_prepares_revokes(self) -> None:
        self.assertEqual(prepare_commands("cell-detail"), [
            ["shell", "pm", "revoke", "cz.netkit.app", "android.permission.READ_PHONE_STATE"],
            ["shell", "pm", "revoke", "cz.netkit.app", "android.permission.ACCESS_FINE_LOCATION"],
            ["shell", "pm", "revoke", "cz.netkit.app", "android.permission.ACCESS_COARSE_LOCATION"],
        ])
        for phase in PHASE_MARKERS:
            if phase != "cell-detail":
                with self.subTest(phase=phase):
                    self.assertEqual(prepare_commands(phase), [])

    def test_runner_revokes_on_the_explicit_emulator_before_instrumentation(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            runner = Runner(adb=ADB, serial="emulator-5556", phase="cell-detail", run_id=RUN_ID,
                            output_dir=str(Path(temporary) / "run"))
            output = passing_output("cell-detail")
            client = Mock(returncode=0)
            client.communicate.return_value = (output, "")
            order: list[str] = []
            revoke = subprocess.CompletedProcess([], 0, b"", b"")
            def run(command, **_kwargs):
                order.append("revoke:" + command[-1])
                return revoke
            def popen(command, **_kwargs):
                order.append("instrument")
                return client
            with patch("run_m1_checks.subprocess.run", side_effect=run) as execute, \
                    patch("run_m1_checks.subprocess.Popen", side_effect=popen):
                result = runner.run()
            self.assertTrue(result.passed, result.reason)
            self.assertEqual(order, ["revoke:android.permission.READ_PHONE_STATE", "revoke:android.permission.ACCESS_FINE_LOCATION",
                                     "revoke:android.permission.ACCESS_COARSE_LOCATION", "instrument"])
            for call in execute.call_args_list:
                self.assertEqual(call.args[0][:3], [ADB, "-s", "emulator-5556"])

    def test_failed_revoke_stops_before_instrumentation(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            runner = Runner(adb=ADB, serial="emulator-5556", phase="cell-detail", run_id=RUN_ID,
                            output_dir=str(Path(temporary) / "run"))
            with patch("run_m1_checks.subprocess.run", return_value=subprocess.CompletedProcess([], 1, b"", b"")), \
                    patch("run_m1_checks.subprocess.Popen") as launch:
                result = runner.run()
            self.assertFalse(result.passed)
            launch.assert_not_called()


class ProvisionRepeatTests(unittest.TestCase):
    def test_each_lifecycle_repeat_owns_a_new_bounded_fixture_and_log(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            provisioner = m1_provision.Provisioner(ADB, "emulator-5554", root / "state")
            clients = []
            def launch(command, *, stdout, stderr):
                self.assertEqual(command[-2:], ["--duration", "600"])
                self.assertIs(stdout, stderr)
                stdout.write(b'{"event": "started"}\n')
                stdout.flush()
                client = Mock()
                client.poll.return_value = None
                clients.append(client)
                return client
            def make_runner(**kwargs):
                output = Path(kwargs["output_dir"])
                output.mkdir()
                run = Mock()
                run.summary_path = output / "summary.json"
                run.summary_path.write_text(json.dumps({"passed": True, "reason": "fixture test"}))
                run.run.return_value = Mock(passed=True, skipped=False, reason="fixture test")
                return run
            with patch.object(provisioner, "guard"), \
                    patch.object(provisioner, "directory", return_value=root / "fixture"), \
                    patch.object(provisioner, "command"), \
                    patch("m1_provision.subprocess.Popen", side_effect=launch), \
                    patch.object(m1_provision.runner_module, "Runner", side_effect=make_runner), \
                    patch("m1_provision.fixture_evidence", return_value=(True, [])):
                self.assertTrue(provisioner.run_all(["ssh-lifecycle"], 3, "a" * 40, "b" * 64))
            self.assertEqual(len(clients), 3)
            for client in clients:
                client.terminate.assert_called_once()
                client.wait.assert_called_once_with(timeout=10)
                client.kill.assert_not_called()
            self.assertEqual(sorted(path.name for path in provisioner.state.glob("fixture-*.log")),
                             [f"fixture-ssh-lifecycle-{number}.log" for number in range(1, 4)])
            summaries = [json.loads(path.read_text()) for path in provisioner.state.glob("ssh-lifecycle-*/summary.json")]
            self.assertEqual(len({summary["fixture_cross_check"]["log"] for summary in summaries}), 3)


class ShareResultsPhaseTests(unittest.TestCase):
    """Zadání 47: share-results needs every marker and all eight CS/EN screenshots."""

    def test_markers_and_screenshots_are_required(self) -> None:
        output = passing_output("share-results")
        self.assertTrue(parse_output(output, phase="share-results", run_id=RUN_ID, exit_code=0).passed)
        required = required_markers("share-results", RUN_ID)
        for language in ("cs", "en"):
            for kind in ("copy", "report", "devices", "speed"):
                self.assertIn(f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/share-{kind}-{language}.png", required)
        for marker in ("SHARE:COPY:BSSID_SENSITIVE:PASS", "SHARE:REPORT:DEFAULTS_OFF:PASS", "SHARE:REPORT:SAF_JSON:PASS",
                       "SHARE:DEVICES:CSV:SAF_FILE_VERIFIED:rows=", "SHARE:SPEED:en:UI_VERIFIED",
                       f"SCREENSHOT:files/m1-data/{RUN_ID}/m1-evidence/share-report-en.png"):
            with self.subTest(marker=marker):
                partial = "\n".join(line for line in output.splitlines() if not line.startswith(marker))
                result = parse_output(partial, phase="share-results", run_id=RUN_ID, exit_code=0)
                self.assertFalse(result.passed)
                self.assertIn(marker, result.missing_markers)
        self.assertEqual(prepare_commands("share-results"), [])


if __name__ == "__main__":
    unittest.main()
