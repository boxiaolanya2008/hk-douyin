#!/usr/bin/env python3
"""PC-side packet capture helper for Douyin (device-side root tcpdump via adb).

Usage:
    python tools/capture/douyin_capture.py [--out DIR] [--iface any] [--filter EXPR]
                                           [--logcat] [--open] [--serial SERIAL]

How it works / anti-detection:
  * Packets are captured ON THE PHONE by root tcpdump (usually /system/bin/tcpdump).
    No VPN service and no HTTP proxy is created, so Douyin's VPN / proxy checks
    (NetworkCapabilities.hasTransport(VPN), getDefaultProxy, tun0 interfaces)
    see a completely normal network -> nothing to detect.
  * The LSPosed module's "Hide VPN / proxy detection" switch is still recommended
    (default ON) in case you also use a VPN/proxy capture app at the same time.
  * Traffic stays on the device; only the finished .pcap is pulled to the PC.
  * HTTPS payload remains TLS-encrypted in the pcap. Use the module's log window
    / logcat for app-level HTTP info, or a MITM proxy (which needs the module's
    VPN/proxy hiding) when you need decrypted HTTPS.

Press Ctrl+C to stop the capture; the .pcap is then pulled to --out.
"""
import argparse
import datetime as dt
import os
import shutil
import signal
import subprocess
import sys
import time

REMOTE_DIR = "/data/local/tmp"
TMPDUMP_CANDIDATES = [
    "tcpdump",
    "/system/bin/tcpdump",
    "/system/xbin/tcpdump",
    "/vendor/bin/tcpdump",
    "/data/local/tmp/tcpdump",
    "/data/adb/ksu/bin/tcpdump",
]


def run(cmd, timeout=30, capture=True):
    try:
        return subprocess.run(
            cmd,
            stdout=subprocess.PIPE if capture else None,
            stderr=subprocess.STDOUT if capture else None,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=timeout,
        )
    except FileNotFoundError:
        die("adb not found in PATH. Install Android platform-tools and add adb to PATH.")
    except subprocess.TimeoutExpired:
        return None


def die(msg):
    print("[ERROR] " + msg)
    sys.exit(1)


def find_adb():
    adb = shutil.which("adb")
    if adb:
        return adb
    # Fallbacks on Windows
    for p in [
        r"D:\31702\DevTool\platform-tools\adb.exe",
        r"D:\31702\devtool\platform-tools\adb.exe",
        os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"),
    ]:
        if os.path.exists(p):
            return p
    die("adb not found. Install platform-tools or add adb to PATH.")


def adb_args(adb, serial, *args):
    cmd = [adb]
    if serial:
        cmd += ["-s", serial]
    cmd += list(args)
    return cmd


def sh(adb, serial, *args, timeout=30):
    return run(adb_args(adb, serial, *args), timeout=timeout)


def su_sh(adb, serial, script, timeout=30):
    # adb shell joins args with spaces; su -c takes ONE string, so quote the whole script.
    quoted = "su -c '" + script.replace("'", "'\''") + "'"
    return run(adb_args(adb, serial, "shell", quoted), timeout=timeout)


def pick_device(adb, serial):
    out = run([adb, "devices"])
    lines = [l.strip() for l in (out.stdout or "").splitlines()[1:] if l.strip()]
    devices = [l.split()[0] for l in lines if l.endswith("\tdevice") or " device" in l]
    if serial:
        if serial not in devices:
            die("device %s not found (connected: %s)" % (serial, devices or "none"))
        return serial
    if not devices:
        die("no adb device connected. Plug the phone in and enable USB debugging.")
    if len(devices) > 1:
        print("[i] multiple devices connected, using first: %s (use --serial to pick)" % devices[0])
    return devices[0]


def find_tcpdump(adb, serial):
    result = su_sh(adb, serial, "for p in " + " ".join(TMPDUMP_CANDIDATES) + "; do [ -x \"$p\" ] && echo $p && break; done")
    path = (result.stdout or "").strip().splitlines()
    path = [p.strip() for p in path if p.strip() and "[ERROR]" not in p]
    return path[-1] if path else None


def check_module(adb, serial):
    out = sh(adb, serial, "shell", "pm", "path", "com.boxiaolanya2008.douyin")
    installed = "package:" in (out.stdout or "")
    print("[i] hkDouyin module installed: %s" % ("yes" if installed else "no"))
    if installed:
        print("    Recommended switches (default ON): Hide VPN / proxy detection, Account probe (optional).")
    else:
        print("    Install app-debug.apk and enable the module in LSPosed, scope: com.ss.android.ugc.aweme")
    return installed


def check_vpn(adb, serial):
    out = run(adb_args(adb, serial, "shell", "ip", "-o", "link", "show"))
    vpn_ifaces = []
    for line in (out.stdout or "").splitlines():
        parts = line.split(":")
        if len(parts) >= 2:
            name = parts[1].strip().split("@")[0]
            if name.startswith(("tun", "ppp", "wg")) and name != "tunl0":
                vpn_ifaces.append(name)
    if vpn_ifaces:
        print("[i] VPN interfaces currently active: %s (device-side tcpdump still works; module hide-VPN keeps Douyin happy)" % ", ".join(vpn_ifaces))
    else:
        print("[i] no VPN interface active: Douyin cannot see any VPN/proxy while capturing.")


def main():
    ap = argparse.ArgumentParser(description="Capture Douyin traffic on a USB-connected rooted phone without VPN/proxy detection.")
    ap.add_argument("--out", default="captures", help="local output directory (default: captures)")
    ap.add_argument("--iface", default="any", help="tcpdump interface (default: any)")
    ap.add_argument("--filter", default="", help="optional pcap filter expression, e.g. \"tcp port 443\"")
    ap.add_argument("--logcat", action="store_true", help="also save HkDouyin module logs next to the pcap")
    ap.add_argument("--open", action="store_true", help="open the pcap with Wireshark when finished")
    ap.add_argument("--serial", default="", help="adb serial (when multiple devices)")
    ap.add_argument("--duration", type=float, default=0, help="auto-stop after N seconds (0 = until Ctrl+C)")
    args = ap.parse_args()

    adb = find_adb()
    serial = pick_device(adb, args.serial)
    print("[i] using device: %s" % serial)

    # root check
    id_out = su_sh(adb, serial, "id")
    if not id_out or "uid=0" not in (id_out.stdout or ""):
        die("root (su) is required for tcpdump. Grant root to shell/ADB in your root manager.")
    print("[i] root: OK")

    tcpdump = find_tcpdump(adb, serial)
    if not tcpdump:
        die("tcpdump binary not found on device (checked %s). Push a static arm64 tcpdump to /data/local/tmp/tcpdump first." % ", ".join(TMPDUMP_CANDIDATES))
    print("[i] tcpdump: %s" % tcpdump)

    check_module(adb, serial)
    check_vpn(adb, serial)

    os.makedirs(args.out, exist_ok=True)
    ts = dt.datetime.now().strftime("%Y%m%d_%H%M%S")
    remote_pcap = "%s/douyin_%s.pcap" % (REMOTE_DIR, ts)
    local_pcap = os.path.join(args.out, "douyin_%s.pcap" % ts)
    local_log = os.path.join(args.out, "hk_douyin_%s.log" % ts)

    # clean old capture files on device to avoid filling storage
    su_sh(adb, serial, "rm -f %s/douyin_*.pcap 2>/dev/null" % REMOTE_DIR)

    inner = "%s -i %s -s 0 -U -w %s" % (tcpdump, args.iface, remote_pcap)
    if args.filter:
        inner += " '%s'" % args.filter.replace("'", "'\\''")
    cmd = adb_args(adb, serial, "shell", "su -c '" + inner.replace("'", "'\''") + "'")
    print("[*] starting device-side capture (no VPN / no proxy -> undetectable by Douyin):")
    print("    " + " ".join(cmd))
    print("[*] Now open Douyin and perform the actions you want to capture.")
    print("[*] Press Ctrl+C here to stop and pull the pcap to PC.")

    cap_proc = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    log_proc = None
    log_file = None
    if args.logcat:
        sh(adb, serial, "logcat", "-c")
        log_proc = subprocess.Popen(adb_args(adb, serial, "logcat", "-s", "HkDouyin"), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
        log_file = open(local_log, "w", encoding="utf-8")

    stopped = {"v": False}

    def stop(_sig=None, _frame=None):
        if stopped["v"]:
            return
        stopped["v"] = True
        print("\n[*] stopping capture...")
        su_sh(adb, serial, "pkill -INT tcpdump 2>/dev/null; sleep 1; pkill -INT tcpdump 2>/dev/null")
        time.sleep(1.5)

    try:
        signal.signal(signal.SIGINT, stop)
        if hasattr(signal, "SIGTERM"):
            signal.signal(signal.SIGTERM, stop)
        t0 = time.time()
        while cap_proc.poll() is None and not stopped["v"]:
            if args.duration > 0 and time.time() - t0 >= args.duration:
                stop()
                break
            time.sleep(0.5)
        if not stopped["v"]:
            print("[!] tcpdump exited unexpectedly (check root / interface).")
    except KeyboardInterrupt:
        stop()
    finally:
        stop()
        try:
            cap_proc.wait(timeout=5)
        except Exception:
            cap_proc.kill()

    # stop logcat
    if log_proc is not None:
        try:
            log_proc.terminate()
            out, _ = log_proc.communicate(timeout=3)
            if log_file and out:
                log_file.write(out)
        except Exception:
            pass
        if log_file:
            log_file.close()
        print("[i] module log saved: %s" % local_log)

    # pull pcap
    size_out = su_sh(adb, serial, "ls -l %s 2>/dev/null || true" % remote_pcap)
    print("[i] device file: %s" % (size_out.stdout or "").strip())
    pull = run(adb_args(adb, serial, "pull", remote_pcap, local_pcap), timeout=180)
    if pull and os.path.exists(local_pcap):
        kb = os.path.getsize(local_pcap) / 1024.0
        print("[OK] capture saved: %s (%.1f KB)" % (local_pcap, kb))
        su_sh(adb, serial, "rm -f %s" % remote_pcap)
        if args.open:
            ws = shutil.which("wireshark") or (
                r"C:\Program Files\Wireshark\Wireshark.exe" if os.path.exists(r"C:\Program Files\Wireshark\Wireshark.exe") else None
            )
            if ws:
                subprocess.Popen([ws, local_pcap])
            else:
                print("[i] Wireshark not found; open the pcap manually.")
    else:
        print("[ERROR] failed to pull pcap from device:")
        print((pull.stdout if pull else "") or "")


if __name__ == "__main__":
    main()
