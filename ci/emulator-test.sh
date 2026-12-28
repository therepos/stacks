#!/usr/bin/env bash
# Runs the debug build in an emulator against the real Portainer that ci/portainer_up.py started
# on this machine, walks through every phase 1 screen, and saves screenshots, screen dumps,
# results and the crash log to $OUT_DIR. The emulator reaches this machine as 10.0.2.2.
set -u
PKG=io.github.therepos.stacks
OUT=${OUT_DIR:-out/emulator}
export OUT_DIR="$OUT"
mkdir -p "$OUT"
P=http://localhost:9000
APP_ADDRESS=http://10.0.2.2:9000
PASSWORD=stacks-test-password
# A fresh admin sign-in for this script's own checks: Portainer forgets earlier ones when it restarts.
JWT=$(curl -s -m 30 -X POST -H "Content-Type: application/json" -d "{\"Username\":\"admin\",\"Password\":\"$PASSWORD\"}" "$P/api/auth" | python3 -c "import json,sys; print(json.load(sys.stdin).get('jwt',''))")
ENV=$(cat out/portainer/env.txt 2>/dev/null)

log() { echo "[$(date +%H:%M:%S)] $*" | tee -a "$OUT/steps.txt"; }
api() { curl -s -m 60 -H "Authorization: Bearer $JWT" "$P$1"; }
settle() {
  local i xy
  for i in 1 2 3 4; do
    if xy=$(python3 ci/ui.py center "isn't responding"); then
      log "dismissing a 'not responding' dialog"
      if xy=$(python3 ci/ui.py center "Wait"); then adb shell input tap $xy; fi
      sleep 3
    else
      return 0
    fi
  done
}
shot() { settle; adb exec-out screencap -p > "$OUT/$1.png" 2>/dev/null; python3 ci/ui.py dump "$1" >> "$OUT/steps.txt" 2>&1; log "captured $1"; }
tap_on() {
  local xy
  if xy=$(python3 ci/ui.py center "$1"); then log "tap '$1' at $xy"; adb shell input tap $xy; sleep "${2:-2}"; return 0; fi
  log "could not find '$1' on screen"; return 1
}
tap_exact() {
  local xy
  if xy=$(python3 ci/ui.py exact "$1"); then log "tap '$1' at $xy"; adb shell input tap $xy; sleep "${2:-2}"; return 0; fi
  log "could not find '$1' on screen"; return 1
}
hold_exact() {
  local xy
  if xy=$(python3 ci/ui.py exact "$1"); then log "hold '$1' at $xy"; adb shell input swipe $xy $xy 1300; sleep 2; return 0; fi
  log "could not find '$1' on screen"; return 1
}
on_screen() { if python3 ci/ui.py center "$1" > /dev/null; then echo yes; else echo no; fi; }
# wait_for "<text>" <seconds>: yes as soon as the text is on screen, no after the time is up.
wait_for() {
  local i n=$(( ${2:-20} / 2 ))
  for i in $(seq 1 $n); do
    if python3 ci/ui.py center "$1" > /dev/null; then echo yes; return 0; fi
    sleep 2
  done
  echo no; return 1
}
# type_into "<field name>" "<text>": empties the field, then types.
type_into() {
  local xy
  if xy=$(python3 ci/ui.py field "$1"); then log "type into '$1' at $xy"; adb shell input tap $xy; sleep 1; else log "could not find the field '$1'"; return 1; fi
  adb shell input keyevent KEYCODE_MOVE_END
  adb shell input keyevent $(printf '67 %.0s' $(seq 1 80))
  adb shell input text "$2"
  sleep 1
}
back() { adb shell input keyevent KEYCODE_BACK; sleep 2; }
result() { echo "$1" | tee -a "$OUT/results.txt"; }
stack_id() { api /api/stacks | python3 -c "import json,sys; print(next(s['Id'] for s in json.load(sys.stdin) if s['Name']=='$1'))"; }
stack_field() { api "/api/stacks/$1" | python3 -c "import json,sys; print(json.load(sys.stdin).get('$2'))"; }
keys_named_stacks() { api /api/users/1/tokens | python3 -c "import json,sys; print(sum(1 for t in json.load(sys.stdin) if t.get('description','').startswith('Stacks on')))"; }

sleep 30
adb logcat -c
adb uninstall $PKG > /dev/null 2>&1
adb install -r app/build/outputs/apk/debug/app-debug.apk 2>&1 | tee -a "$OUT/steps.txt"
adb shell settings put system screen_off_timeout 1800000
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put global hide_error_dialogs 1
# Keep the on-screen keyboard away so it cannot cover the buttons being tapped.
adb shell settings put secure show_ime_with_hard_keyboard 0
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
sleep 2
settle
log "android $(adb shell getprop ro.build.version.release) api $(adb shell getprop ro.build.version.sdk)"
log "portainer $(cat out/portainer/status.json 2>/dev/null | tr -d '\n')"

# 1. First run: the address
adb shell am start -W -n $PKG/.MainActivity >> "$OUT/steps.txt" 2>&1
sleep 5
shot 01_address
result "first_screen_asks_address: $(on_screen "Portainer address")"
type_into "Portainer address" "not%sa%sserver"
tap_exact "Continue" 2
result "bad_address_refused: $(on_screen "Enter the Portainer address")"
type_into "Portainer address" "http://10.0.2.2:9"
tap_exact "Continue" 2
result "dead_address_explained: $(wait_for "not answering" 30)"
shot 02_address_not_answering
type_into "Portainer address" "$APP_ADDRESS"
tap_exact "Continue" 2
result "address_accepted: $(wait_for "Use the Portainer username" 30)"
shot 03_sign_in

# 2. Sign in with the Portainer login
type_into "Username" "admin"
type_into "Password" "wrong-password-here"
tap_exact "Sign in" 2
result "wrong_password_explained: $(wait_for "Wrong username or password" 20)"
shot 04_wrong_password
type_into "Password" "$PASSWORD"
tap_exact "Sign in" 2
result "signed_in: $(wait_for "Search stacks" 40)"
sleep 3
shot 05_stacks
result "key_made_in_portainer: $(keys_named_stacks)"
result "lists_pasted_stack: $(on_screen "demo")"
result "lists_git_stack: $(on_screen "fromgit")"
result "attention_banner: $(on_screen "Needs attention")"

# 3. Press and hold a stack
hold_exact "demo"
# The list redraws every 20 seconds, which can cancel a hold in progress: try once more.
[ "$(on_screen "About 10 seconds")" = yes ] || hold_exact "demo"
result "hold_opens_actions: $(on_screen "About 10 seconds")"
shot 06_quick_actions
tap_on "Close" 2

# 4. One stack: restart
tap_exact "demo" 3
result "stack_page: $(on_screen "Redeploy") $(on_screen "demo-web-1")"
shot 07_stack
BEFORE=$(docker inspect -f '{{.State.StartedAt}}' demo-web-1)
tap_exact "Restart" 2
shot 08_restart_sheet
tap_exact "Restart" 2
sleep 25
AFTER=$(docker inspect -f '{{.State.StartedAt}}' demo-web-1)
result "restart_stack_restarted_container: $([ -n "$AFTER" ] && [ "$BEFORE" != "$AFTER" ] && echo yes || echo no)"
result "restart_left_it_running: $(docker inspect -f '{{.State.Running}}' demo-web-1)"

# 4b. Stop and start the stack from its page
result "stop_offered: $(on_screen "Stop")"
tap_exact "Stop" 2
shot 08b_stop_sheet
tap_exact "Stop" 2
sleep 25
result "stop_stack_stopped: $([ -z "$(docker ps -q --filter name=demo-web-1)" ] && echo yes || echo no)"
shot 08c_stopped
tap_exact "Start" 2
sleep 30
result "start_stack_started: $([ -n "$(docker ps -q --filter name=demo-web-1)" ] && echo yes || echo no)"
shot 08d_started

# 5. Variables and compose file
tap_exact "Variables" 3
result "variables_listed: $(on_screen "GREETING")"
result "secret_hidden: $(on_screen "tap to show") shown=$(on_screen "s3cret")"
shot 09_variables
back
tap_exact "Compose file" 2
result "compose_shown: $(wait_for "busybox" 20)"
shot 10_compose
back

# 6. Redeploy a stack whose file was pasted into Portainer
DEMO=$(stack_id demo)
U1=$(stack_field "$DEMO" UpdateDate)
tap_exact "Redeploy" 2
result "prune_offered: $(on_screen "Prune")"
result "pull_offered: $(on_screen "Pull newest images")"
shot 11_redeploy_sheet
tap_exact "Redeploy" 2
shot 12_redeploying
result "redeploy_pasted_finished: $(wait_for "Redeployed" 180)"
# demo has a container that fails on purpose, so the check must say so.
result "redeploy_pasted_verdict: $(on_screen "1 of 2 running")"
shot 13_redeployed_check_it
U2=$(stack_field "$DEMO" UpdateDate)
result "redeploy_pasted_reached_portainer: $([ "$U1" != "$U2" ] && echo yes || echo no) before=$U1 after=$U2"
result "redeploy_kept_variables: $(api "/api/stacks/$DEMO" | python3 -c "import json,sys; e={v['name']:v['value'] for v in json.load(sys.stdin).get('Env') or []}; print('yes' if e=={'GREETING':'hello','SECRET_TOKEN':'s3cret'} else 'no', e)")"
result "redeploy_left_it_running: $(docker inspect -f '{{.State.Running}}' demo-web-1)"
back

# 7. One container and its logs
tap_exact "demo-web-1" 6
result "container_page: $(on_screen "Logs") $(on_screen "Restarts by itself")"
shot 14_container
tap_exact "Logs" 2
result "logs_shown: $(wait_for "tick" 20)"
shot 15_logs
back
C1=$(docker inspect -f '{{.State.StartedAt}}' demo-web-1)
tap_exact "Restart" 2
tap_exact "Restart" 2
sleep 20
C2=$(docker inspect -f '{{.State.StartedAt}}' demo-web-1)
result "restart_container: $([ -n "$C2" ] && [ "$C1" != "$C2" ] && echo yes || echo no)"
back
back

# 8. Redeploy a stack that comes from a Git repository
tap_exact "fromgit" 3
GIT=$(stack_id fromgit)
G1=$(stack_field "$GIT" UpdateDate)
tap_exact "Redeploy" 2
tap_exact "Redeploy" 2
result "redeploy_git_finished: $(wait_for "Redeployed" 240)"
result "redeploy_git_verdict: $(on_screen "1 running")"
shot 16_redeployed_git
G2=$(stack_field "$GIT" UpdateDate)
result "redeploy_git_reached_portainer: $([ "$G1" != "$G2" ] && echo yes || echo no) before=$G1 after=$G2"
result "redeploy_git_left_it_running: $(docker inspect -f '{{.State.Running}}' fromgit-hello-1)"
back
back

# 9. Containers and Attention
tap_exact "Containers" 3
result "containers_tab: $(on_screen "Not in a stack") $(on_screen "loose")"
shot 17_containers
tap_exact "Attention" 3
result "attention_lists_failure: $(on_screen "Stopped with an error")"
result "attention_names_container: $(on_screen "demo-bad-1")"
shot 18_attention
tap_exact "Stacks" 2

# 10. Settings, dark, sign out
tap_on "Settings" 2
result "settings_page: $(on_screen "Portainer account")"
shot 19_settings
tap_exact "Dark" 2
shot 20_settings_dark
back
shot 21_stacks_dark
tap_on "Settings" 2
tap_exact "Device" 2
tap_exact "Sign out" 2
result "sign_out_returns_to_sign_in: $(wait_for "Use the Portainer username" 20)"
sleep 4
result "key_removed_from_portainer: $(keys_named_stacks)"

# 11. Sign in with an access token instead, then reopen the app
TOKEN=$(curl -s -X POST -H "Authorization: Bearer $JWT" -H "Content-Type: application/json" -d "{\"password\":\"$PASSWORD\",\"description\":\"ci\"}" "$P/api/users/1/tokens" | python3 -c "import json,sys; print(json.load(sys.stdin).get('rawAPIKey',''))")
tap_on "Use an access token instead" 2
shot 22_token_sign_in
type_into "Access token" "$TOKEN"
tap_exact "Sign in" 2
result "token_sign_in: $(wait_for "Search stacks" 40)"
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity >> "$OUT/steps.txt" 2>&1
result "stays_signed_in_after_reopen: $(wait_for "Search stacks" 30)"
shot 23_reopened

# 12. Portainer goes away
docker stop portainer > /dev/null
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity >> "$OUT/steps.txt" 2>&1
result "offline_explained: $(wait_for "Portainer is not answering" 40)"
shot 24_offline
docker start portainer > /dev/null
sleep 15
tap_exact "Try again" 2
result "recovers_when_back: $(wait_for "demo" 40)"

adb logcat -d > "$OUT/logcat.txt" 2>/dev/null
result "crashes: $(grep -c "Process: $PKG" "$OUT/logcat.txt")"
grep -B2 -A30 "Process: $PKG" "$OUT/logcat.txt" > "$OUT/crashes.txt" 2>/dev/null
python3 ci/check-results.py "$OUT/results.txt" | tee "$OUT/verdict.txt"
