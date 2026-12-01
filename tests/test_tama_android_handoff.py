# SPDX-License-Identifier: GPL-3.0-or-later
"""Host-only preflight and disposable-guest gate tests. No SDK, Android or network."""

import hashlib
import os
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts/android"
PACKAGE = "ai.tama.assistant.tamav2test"
SHA = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()

ADB = r"""#!/usr/bin/env python3
import hashlib
import os
import sys
from pathlib import Path
state = Path(os.environ['FAKE_ADB_STATE'])
args = sys.argv[1:]
if args[:2] == ['-s', 'emulator-5554']:
    args = args[2:]
pkg = 'ai.tama.assistant.tamav2test'
with (state/'trace').open('a') as trace:
    trace.write(' '.join(args) + '\n')
props = {'ro.kernel.qemu':'1', 'ro.build.version.sdk':'35', 'ro.product.cpu.abi':'x86_64',
         'ro.product.cpu.abilist64':'x86_64,arm64-v8a', 'ro.dalvik.vm.native.bridge':'libndk_translation.so',
         'ro.build.type':'userdebug'}
if args == ['emu','avd','name']:
    print(os.environ['FAKE_ADB_AVD'] + '\nOK')
elif args == ['devices']:
    print('List of devices attached\nemulator-5554\tdevice')
elif args in (['root'], ['reverse','--list'], ['forward','--list']):
    if args[1:] == ['--list'] and (state/'stopped').exists() and os.environ.get('FAKE_ADB_LIST_FAIL') == '1':
        sys.exit(1)
elif args[:2] == ['shell','getprop']:
    print(props[args[2]])
elif args == ['shell','id','-u']:
    print('0')
elif args in (['shell','pm','list','packages','-u'], ['shell','pm','list','packages']):
    assert not (state/'app').exists()
elif args[:3] == ['shell','pm','path']:
    print('package:/data/app/~~fixture/' + args[-1] + '-fixture/base.apk')
elif args[:2] == ['shell','sha256sum']:
    assert any('/'+app+'-fixture/' in args[-1] for app in (pkg, pkg+'.test'))
    probe = '/'+pkg+'.test-fixture/' in args[-1]
    installed = (state/('probe' if probe else 'app')).read_bytes()
    wrong = probe and os.environ.get('FAKE_ADB_PROBE_DRIFT') == '1'
    print(('b'*64 if wrong else hashlib.sha256(installed).hexdigest()) + '  ' + args[-1])
elif args[:3] == ['shell','-T','cat']:
    sys.stdout.buffer.write((state/'app').read_bytes())
elif args[:4] == ['shell','-T','run-as',pkg]:
    if args[-1] == 'cache/tama-reference-evidence/provider-429-stop-steps.log':
        print('RATE_LIMIT_STOP_BEFORE_REDISPATCH START\nRATE_LIMIT_STOP_BEFORE_REDISPATCH PASS')
    else:
        sys.exit(1) # no screenshots retained in this synthetic shell test
elif args == ['shell','dumpsys','package',pkg]:
    print('  primaryCpuAbi=arm64-v8a')
elif args[0] == 'install':
    assert '-r' not in args and '-d' not in args and '-g' not in args
    (state/('probe' if args[1]=='-t' else 'app')).write_bytes(Path(args[-1]).read_bytes())
    print('Success')
elif args[:3] == ['shell','am','start']:
    print('Status: ok')
elif args == ['shell','pidof',pkg]:
    if not (os.environ.get('FAKE_ADB_NO_LIVE_PID') == '1'
            and (state/'steps').exists()):
        print('1234')
elif args == ['shell', 'am', 'force-stop', pkg]:
    (state/'stopped').touch()
elif args == ['shell', f'pidof {pkg} || true']:
    assert (state/'stopped').exists()
elif args[:3] == ['shell','am','instrument']:
    print('OK (1 test)')
    method = args[args.index('class')+1]
    if method.endswith('#qualificationBootstrap'):
        assert 'tama_poco_fenced' in args
    elif method.endswith('#stopDuring429WaitDoesNotReplay'):
        assert 'tama_provider_wire' in args and 'tama_poco_fenced' in args
    elif 'integrationReopens' in method:
        assert args[args.index('tama_integration_qa')+1] == 'true'
        assert (state/'stopped').exists()
        marker = '' if os.environ.get('FAKE_ADB_NO_REOPEN_403') == '1' else 'REOPENED_403_WITHOUT_PHANTOM_REPLY PASS\n'
        (state/'steps').write_text('FRAME REOPENED pass 100x100 low=8 high=220\n' + marker)
    else:
        assert method.endswith('#openChatProfileAvatarSettingsAndHabitat')
        assert args[args.index('tama_integration_qa')+1] == 'true'
        marker = '' if os.environ.get('FAKE_ADB_NO_CLEAN_403') == '1' else 'LOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS\n'
        checkpoints = ('WELCOME DEBUG_RPC_OFF LOCAL_SETUP CHAT EDITOR_TWO_REFERENCES HOME_TABS '
                       'PROFILE_AND_AVATAR SETTINGS HABITAT_PIP HABITAT_EXPAND HABITAT_FEED CHAT_STREAM_STORE')
        frames = 'WELCOME CHAT PROFILE AVATAR SETTINGS HABITAT_PIP HABITAT_FEED CHAT_STREAM_STORE'
        (state/'steps').write_text(''.join(f'{x} {phase}\n' for x in checkpoints.split() for phase in ('START','PASS'))
            + ''.join(f'FRAME {x} pass 100x100 low=8 high=220\n' for x in frames.split())
            + 'LOOPBACK_STREAM_PARTIAL PASS\n' + marker)
elif args[:2] == ['logcat','-d'] and 'TamaPocoSmoke:I' in args:
    print((state/'steps').read_text(), end='')
elif args[0] == 'logcat':
    pass
elif args[0]=='shell' and len(args)==2 and args[1].startswith(('svc wifi','iptables -w -I','iptables -w -C','settings put','input keyevent')):
    pass
else:
    raise AssertionError(args)
"""


def command(script: str, args: list[str], env: dict[str, str]):
    return subprocess.run(
        ["bash", str(SCRIPTS / script), *args],
        cwd=ROOT,
        env=env,
        capture_output=True,
        text=True,
        timeout=35,
        check=False,
    )


@pytest.fixture
def local(tmp_path):
    work, sdk = tmp_path / "run", tmp_path / "sdk"
    work.mkdir(mode=0o700)
    evidence = work / "tama-integration-evidence"
    evidence.mkdir()
    platform = sdk / "platform-tools"
    platform.mkdir(parents=True)
    adb = platform / "adb"
    adb.write_text(ADB)
    adb.chmod(0o700)
    aapt = sdk / "build-tools/35.0.0/aapt"
    aapt.parent.mkdir(parents=True)
    aapt.write_text(
        "#!/bin/bash\n"
        f"name={PACKAGE}\n"
        "[[ $3 != */probe.apk ]] || name+=.test\n"
        "printf \"package: name='%s' versionCode='532' versionName='%s'\\n\" "
        '"$name" "$FAKE_APK_VERSION"\n'
    )
    aapt.chmod(0o700)
    apksigner = aapt.with_name("apksigner")
    apksigner.write_text('#!/bin/sh\ntest "$1" = verify\n')
    apksigner.chmod(0o700)
    candidate, probe = tmp_path / "candidate.apk", tmp_path / "probe.apk"
    candidate.write_bytes(b"synthetic candidate (not an APK)")
    probe.write_bytes(b"synthetic probe (not an APK)")
    env = {
        "PATH": f"{platform}:{os.defpath}",
        "ANDROID_HOME": str(sdk),
        "FAKE_ADB_STATE": str(work),
        "FAKE_ADB_AVD": "tama-reference-disposable-fixture",
        "FAKE_APK_VERSION": "1.0.9-tama.1-teste.9-poco-qa-local",
        "RUNNER_TEMP": str(work),
        "TAMA_LOCAL_QA_ARCH": "x86_64",
        "TAMA_LOCAL_QA_AVD": "tama-reference-disposable-fixture",
        "TAMA_LOCAL_QA_SOURCE": SHA,
        "TAMA_EVAL_APK": str(candidate),
        "TAMA_EVAL_PROBE": str(probe),
        "TAMA_EVAL_SHA256": hashlib.sha256(candidate.read_bytes()).hexdigest(),
        "TAMA_LOCAL_QA_PROBE_SHA256": hashlib.sha256(probe.read_bytes()).hexdigest(),
    }
    return env, evidence


def test_preflight_missing_tool_does_not_contact_adb(local):
    env, evidence = local
    (Path(env["ANDROID_HOME"]) / "build-tools/35.0.0/apksigner").unlink()
    result = command("tama-integration-handoff.sh", ["preflight"], env)
    assert result.returncode == 3
    assert "apksigner=missing" in result.stdout
    assert "preflight_exit=3" in result.stdout
    assert not (evidence.parent / "trace").exists()


@pytest.mark.parametrize("setting", ["CI", "GITHUB_WORKFLOW_REF", "TAMA_TEST_KEYSTORE_BASE64"])
def test_local_lane_rejects_ci_and_delivery_signing_environment(local, setting):
    env, evidence = local
    result = command(
        "tama-integration-handoff.sh", ["preflight"], dict(env, **{setting: "sentinel"})
    )
    assert result.returncode == 3
    assert f"setting={setting}" in result.stderr
    assert "sentinel" not in result.stderr
    assert not (evidence.parent / "trace").exists()


@pytest.mark.parametrize(
    "setting,value",
    [
        ("TAMA_EVAL_SHA256", "a" * 64),
        ("TAMA_LOCAL_QA_PROBE_SHA256", "a" * 64),
        ("FAKE_APK_VERSION", "1.0.9-tama.1-teste.9-poco"),
        ("FAKE_APK_VERSION", "1.0.9-tama.1-teste.9-poco-qa"),
    ],
)
def test_local_guest_rejects_mismatch_or_signed_variants_without_contacting_adb(
    local, setting, value
):
    env, evidence = local
    result = command("tama-poco-smoke.sh", ["local-clean"], dict(env, **{setting: value}))
    assert result.returncode == 3
    assert not (evidence.parent / "trace").exists()


def test_api26_without_installed_image_is_blocked_without_adb_contact(local):
    env, evidence = local
    result = command("start-reference-guest.sh", ["local-api26"], env)
    assert result.returncode == 3
    assert "blocked_no_official_image_install_not_attempted" in (evidence / "api26.txt").read_text()
    assert not (evidence.parent / "trace").exists()


def test_unowned_emulator_stops_before_root_or_install(local):
    env, evidence = local
    result = command("tama-poco-smoke.sh", ["local-clean"], dict(env, FAKE_ADB_AVD="unowned"))
    assert result.returncode != 0
    assert (evidence.parent / "trace").read_text() == "emu avd name\n"


def test_clean_smoke_rejects_probe_readback_drift_before_launch(local):
    env, evidence = local
    result = command("tama-poco-smoke.sh", ["local-clean"], dict(env, FAKE_ADB_PROBE_DRIFT="1"))
    assert result.returncode != 0
    assert not (evidence / "smoke-api35.txt").exists()
    assert "am start" not in (evidence.parent / "trace").read_text()


def test_fake_shell_preserves_receipts_and_does_not_reinstall_after_process_stop(local):
    env, evidence = local
    result = command("tama-poco-smoke.sh", ["local-clean"], env)
    assert result.returncode == 0, result.stdout + result.stderr
    clean = (evidence / "smoke-api35.txt").read_text()
    assert "checkpoints=12/12" in clean and env["TAMA_EVAL_SHA256"] in clean
    assert env["TAMA_LOCAL_QA_PROBE_SHA256"] in (evidence / "clean-probe-api35.txt").read_text()
    reopen = (evidence / "reopen-api35.txt").read_text()
    assert "room_stream_reopened=pass" in reopen and env["TAMA_EVAL_SHA256"] in reopen
    assert "http_403_history_reopened=pass" in reopen
    assert (
        "LOOPBACK_403_PREVIOUS_REPLY_UNCHANGED PASS" in (evidence / "clean-api35.txt").read_text()
    )
    trace = (evidence.parent / "trace").read_text().splitlines()
    assert sum(line.startswith("install ") for line in trace) == 2
    assert f"shell am force-stop {PACKAGE}" in trace
    assert not any("uninstall" in line or "pm clear" in line for line in trace)


@pytest.mark.parametrize(
    "failure",
    [
        "FAKE_ADB_NO_CLEAN_403",
        "FAKE_ADB_NO_REOPEN_403",
        "FAKE_ADB_NO_LIVE_PID",
        "FAKE_ADB_LIST_FAIL",
    ],
)
def test_missing_local_403_or_process_proof_cannot_create_a_pass_receipt(local, failure):
    env, evidence = local
    result = command("tama-poco-smoke.sh", ["local-clean"], dict(env, **{failure: "1"}))
    assert result.returncode != 0
    assert not (evidence / "smoke-api35.txt").exists()
    assert not (evidence / "reopen-api35.txt").exists()


def test_cli_rejects_unlisted_provider_focus_before_guest_preflight(local):
    env, evidence = local
    result = command(
        "tama-integration-handoff.sh", ["run", "/not/a/build", "focus35", "unknown"], env
    )
    assert result.returncode == 2
    assert not (evidence.parent / "trace").exists()


def test_one_provider_focus_never_launches_the_browser_or_claims_full_pass(local):
    env, evidence = local
    result = command(
        "tama-reference-emulator.sh",
        ["local", "provider-429-stop"],
        dict(
            env,
            TAMA_REFERENCE_SUITE="poco-functional",
            APP_SOURCE=SHA,
        ),
    )
    assert result.returncode == 0, result.stdout + result.stderr
    root = evidence.parent / "tama-reference-evidence"
    receipt = (root / "provider-only-receipt.txt").read_text()
    assert "case=provider-429-stop; provider=1/1" in receipt
    assert env["TAMA_EVAL_SHA256"] in receipt and env["TAMA_LOCAL_QA_PROBE_SHA256"] in receipt
    assert not (root / "functional-receipt.txt").exists()
    assert not (root / "p21-receipt.txt").exists()
    assert not (root / "p21-ui-receipt.txt").exists()
    assert not (root / "hub-turn-stop-receipt.txt").exists()
    trace = (evidence.parent / "trace").read_text().splitlines()
    assert not any("reverse --no-rebind" in row for row in trace)
    assert not any("SCHEDULE_EXACT_ALARM" in row or "tama_p21_routines" in row for row in trace)
    assert not any("tama_hub_turn_stop" in row or "force-stop" in row for row in trace)
    selected = [row for row in trace if "am instrument" in row]
    assert len(selected) == 2 and "#qualificationBootstrap" in selected[0]
    assert "ProviderWireInstrumentedTest#stopDuring429WaitDoesNotReplay" in selected[1]
