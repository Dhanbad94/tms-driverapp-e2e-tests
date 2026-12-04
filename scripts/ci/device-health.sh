#!/usr/bin/env bash
# Prints the device-log lines that explain a broken emulator, with long numbers, e-mail addresses, links and tokens
# masked (the artifact of a public repository can be read by anyone).
#   usage: scripts/ci/device-health.sh <raw-logcat> [memory-samples]
set -uo pipefail
raw="${1:?raw logcat file}"
mem="${2:-}"
pattern='FATAL EXCEPTION IN SYSTEM PROCESS|DeadSystemException| Watchdog *:|WATCHDOG KILLING|lowmemorykiller|lmkd *:|Out of memory|oom_reaper|Fatal signal|system_server.*(died|crash|exit|restart)|Zygote.*(exited|died|signal)|am_proc_died.*(system|uiautomator|appium)|am_low_memory|boot_progress_start|ANR in (system|com\.android|io\.appium)|Process (system|io\.appium[^ ]*) .*has died'
echo "== device log: lines about crashes, restarts and low memory (last 400)"
grep -aE "$pattern" "$raw" | tail -n 400 |
  sed -E 's#https?://[^ ]+#<url>#g; s#[[:alnum:]._%+-]+@[[:alnum:].-]+\.[[:alpha:]]{2,}#<email>#g; s#(Bearer|Basic) +[A-Za-z0-9._~+/=-]+#\1 <token>#g; s#[0-9]{7,}#<number>#g'
if [ -n "$mem" ] && [ -f "$mem" ]; then
  echo "== free memory on the device, every 30 s (UTC)"
  cat "$mem"
fi
exit 0
