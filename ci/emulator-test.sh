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
# type_secret "<field name>" "<text>": the keyboard drops letters of a long text, so it goes in pieces
# and the dots on screen are counted. Never logs the text.
type_secret() {
  local try i got
  for try in 1 2 3; do
    type_into "$1" "" || return 1
    [ $try -gt 1 ] && adb shell input keyevent $(printf '67 %.0s' $(seq 1 ${#2}))
    for ((i = 0; i < ${#2}; i += 25)); do adb shell input text "${2:i:25}"; sleep 0.5; done
    got=$(python3 ci/ui.py dots "$1")
    log "typed a secret into '$1': $got of ${#2} letters"
    [ "$got" = "${#2}" ] && return 0
  done
  return 1
}
back() { adb shell input keyevent KEYCODE_BACK; sleep 2; }
result() { echo "$1" | tee -a "$OUT/results.txt"; }
stack_id() { api /api/stacks | python3 -c "import json,sys; print(next(s['Id'] for s in json.load(sys.stdin) if s['Name']=='$1'))"; }
stack_field() { api "/api/stacks/$1" | python3 -c "import json,sys; print(json.load(sys.stdin).get('$2'))"; }
keys_named_stacks() { api /api/users/1/tokens | python3 -c "import json,sys; print(sum(1 for t in json.load(sys.stdin) if t.get('description','').startswith('Stacks on')))"; }

# Each walkthrough deploys these itself: remove what an earlier one left.
for s in envdemo pasted; do
  id=$(stack_id $s 2>/dev/null)
  [ -n "$id" ] && curl -s -m 60 -X DELETE -H "Authorization: Bearer $JWT" "$P/api/stacks/$id?endpointId=$ENV" > /dev/null
done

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

# 9b. Deploy: add a repo, choose a compose file, variables filled from its .env
REPO=${GITHUB_REPOSITORY:-therepos/stacks}
BRANCH=${GITHUB_REF_NAME:-main}
stack_env() { api "/api/stacks/$1" | python3 -c "import json,sys; print(json.dumps({v['name']:v['value'] for v in json.load(sys.stdin).get('Env') or []}, sort_keys=True))"; }
tap_exact "Deploy" 3
result "deploy_without_repo: $(on_screen "With a repo, compose files are listed here")"
shot 18b_deploy_no_repo
tap_exact "Add a repo" 2
type_into "Repo address" "https://git.example.com/me/repo"
tap_exact "Connect" 2
result "deploy_other_host_refused: $(on_screen "Only repos on github.com")"
type_into "Repo address" "https://github.com/$REPO-not-there"
type_into "Branch" "$BRANCH"
tap_exact "Connect" 2
result "deploy_missing_repo_explained: $(wait_for "A private repo needs an access token" 30)"
shot 18c_add_repo
type_into "Repo address" "https://github.com/$REPO"
tap_exact "Connect" 2
result "deploy_lists_files: $(wait_for "envdemo.env found" 40)"
result "deploy_marks_existing: $(on_screen "Already deployed")"
shot 18d_choose_file
# The same repo again, now with an access token: the way a private repo is read and deployed.
back
tap_on "Settings" 2
tap_exact "$REPO" 2
type_into "Access token" "not-a-real-token"
tap_exact "Save" 2
result "deploy_bad_token_explained: $(wait_for "did not accept the access token" 30)"
log "GitHub's own answer for this token: $(curl -s -L -m 60 -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $REPO_TOKEN" "https://api.github.com/repos/$REPO/zipball/refs/heads/$BRANCH")"
type_secret "Access token" "$REPO_TOKEN"
tap_exact "Save" 2
SAVED=$(wait_for "Token saved" 40)
result "deploy_token_saved: $SAVED"
shot 18e_settings_repo
# Not saved: leave the page, so the rest still runs with the public repo.
[ "$SAVED" = yes ] || back
back
tap_exact "Deploy" 3
wait_for "envdemo.env found" 40
tap_exact "envdemo" 3
result "deploy_env_loaded: $(on_screen "Filled 2 from envdemo.env") $(on_screen "1 still needed. 1 optional.")"
shot 18f_variables
tap_exact "Deploy envdemo" 2
result "deploy_warns_when_missing: $(on_screen "Not set: APP_SECRET")"
tap_exact "Cancel" 2
tap_exact "Import .env" 2
result "deploy_import_offered: $(on_screen "Pick a .env file") $(on_screen "Copied KEY=value lines")"
shot 18g_import
tap_exact "Close" 2
tap_exact "APP_SECRET" 2
result "deploy_hint_shown: $(on_screen "From envdemo.env: Typed in by the test") $(on_screen "Generate")"
type_into "Value" "typed-secret"
shot 18h_edit_variable
tap_exact "Save" 2
result "deploy_nothing_missing: $(on_screen "Nothing more is needed")"
tap_exact "Deploy envdemo" 2
shot 18i_deploying
result "deploy_finished: $(wait_for "Checked for 20 seconds" 180)"
result "deploy_verdict: $(on_screen "1 running")"
shot 18j_deployed
result "deploy_env_reached_container: $(docker exec envdemo-app-1 sh -c 'echo "$APP_GREETING|$APP_MODE|$APP_SECRET|$APP_NOTE|"')"
ENVDEMO=$(stack_id envdemo)
WANT='{"APP_GREETING": "hello there", "APP_MODE": "fancy", "APP_SECRET": "typed-secret"}'
result "deploy_env_in_portainer: $([ "$(stack_env "$ENVDEMO")" = "$WANT" ] && echo yes || echo no) $(stack_env "$ENVDEMO")"
back
result "deploy_back_to_stacks: $(wait_for "envdemo" 20) $(on_screen "Search stacks")"
# Redeploy uses the access token Portainer kept.
tap_exact "envdemo" 3
E1=$(stack_field "$ENVDEMO" UpdateDate)
tap_exact "Redeploy" 2
tap_exact "Redeploy" 2
result "deploy_then_redeploy: $(wait_for "Redeployed" 180)"
E2=$(stack_field "$ENVDEMO" UpdateDate)
result "deploy_then_redeploy_reached: $([ "$E1" != "$E2" ] && echo yes || echo no)"
result "deploy_then_redeploy_kept_variables: $([ "$(stack_env "$ENVDEMO")" = "$WANT" ] && echo yes || echo no)"
back
back

# 9c. Deploy a pasted compose file
tap_exact "Deploy" 3
tap_exact "Paste a compose file" 2
type_into "Stack name" "demo"
tap_exact "Continue" 2
result "paste_name_taken: $(on_screen "already exists")"
type_into "Stack name" "pasted"
type_into "Compose text" "'{services:%s{one:%s{image:%s\"busybox:1.36\",command:%ssleep%s36000}}}'"
shot 18k_paste
tap_exact "Continue" 2
result "paste_no_variables: $(on_screen "No variables needed")"
tap_exact "Deploy pasted" 2
tap_exact "Deploy" 2
result "paste_finished: $(wait_for "Checked for 20 seconds" 180)"
result "paste_running: $(docker inspect -f '{{.State.Running}}' pasted-one-1)"
shot 18l_pasted
tap_on "Back to stacks" 3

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

# 13. Update Portainer from Settings: first a new version that breaks, then a good one
log "$(bash ci/update-stage.sh begin 2>&1 | tail -3)"
log "$(bash ci/update-stage.sh broken 2>&1 | tail -3)"
adb shell pm clear $PKG > /dev/null
adb shell am start -W -n $PKG/.MainActivity >> "$OUT/steps.txt" 2>&1
sleep 4
type_into "Portainer address" "$APP_ADDRESS"
tap_exact "Continue" 2
wait_for "Use the Portainer username" 30
type_into "Username" "admin"
type_into "Password" "$PASSWORD"
tap_exact "Sign in" 2
wait_for "Search stacks" 40
tap_on "Settings" 2
result "update_offered: $(wait_for "Update available" 40) $(on_screen "2.39.9 now")"
shot 25_update_available
BEFORE=$(docker inspect -f '{{.Id}}' portainer)
tap_exact "Update available" 2
result "update_asks_first: $(on_screen "Copy made first")"
shot 26_update_sheet
tap_exact "Update" 1
shot 27_updating
result "update_failure_goes_back: $(wait_for "Portainer is back on 2.39.9" 240)"
result "update_failure_explained: $(on_screen "cannot open the database")"
shot 28_update_failed
result "update_failure_kept_portainer: $([ "$BEFORE" = "$(docker inspect -f '{{.Id}}' portainer)" ] && echo yes || echo no) $(curl -s $P/api/system/status)"
log "$(bash ci/update-stage.sh good 2>&1 | tail -3)"
tap_exact "Try again" 2
result "update_finished: $(wait_for "is running." 240)"
shot 29_updated
result "update_new_version: $(curl -s $P/api/system/status | python3 -c "import json,sys; v=json.load(sys.stdin)['Version']; print('yes' if v != '2.39.9' else 'no', v)")"
result "update_restart_policy_kept: $(docker inspect -f '{{.HostConfig.RestartPolicy.Name}}' portainer)"
result "update_left_nothing_behind: $(docker ps -a --format '{{.Names}}' | grep -c '^stacks-portainer')"
back
result "update_now_current: $(wait_for "Up to date" 40)"
shot 30_up_to_date
back
result "update_still_signed_in: $(wait_for "Search stacks" 30) $(wait_for "keep" 20)"
log "$(bash ci/update-stage.sh end 2>&1 | tail -3)"

adb logcat -d > "$OUT/logcat.txt" 2>/dev/null
result "crashes: $(grep -c "Process: $PKG" "$OUT/logcat.txt")"
grep -B2 -A30 "Process: $PKG" "$OUT/logcat.txt" > "$OUT/crashes.txt" 2>/dev/null
python3 ci/check-results.py "$OUT/results.txt" | tee "$OUT/verdict.txt"
