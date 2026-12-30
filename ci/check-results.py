#!/usr/bin/env python3
"""Checks the emulator walkthrough results. Prints PASS, or FAIL with every wrong line."""
import sys

EXPECT = {
    "first_screen_asks_address": "yes",
    "bad_address_refused": "yes",
    "dead_address_explained": "yes",
    "address_accepted": "yes",
    "wrong_password_explained": "yes",
    "signed_in": "yes",
    "key_made_in_portainer": "1",
    "lists_pasted_stack": "yes",
    "lists_git_stack": "yes",
    "attention_banner": "yes",
    "hold_opens_actions": "yes",
    "stack_page": "yes yes",
    "restart_stack_restarted_container": "yes",
    "restart_left_it_running": "true",
    "variables_listed": "yes",
    "secret_hidden": "yes shown=no",
    "compose_shown": "yes",
    "prune_offered": "yes",
    "pull_offered": "yes",
    "stop_offered": "yes",
    "stop_stack_stopped": "yes",
    "start_stack_started": "yes",
    "redeploy_pasted_finished": "yes",
    "redeploy_pasted_verdict": "yes",
    "redeploy_pasted_reached_portainer": "yes",
    "redeploy_kept_variables": "yes",
    "redeploy_left_it_running": "true",
    "container_page": "yes yes",
    "logs_shown": "yes",
    "restart_container": "yes",
    "redeploy_git_finished": "yes",
    "redeploy_git_verdict": "yes",
    "redeploy_git_reached_portainer": "yes",
    "redeploy_git_left_it_running": "true",
    "containers_tab": "yes yes",
    "attention_lists_failure": "yes",
    "attention_names_container": "yes",
    "deploy_without_repo": "yes",
    "deploy_other_host_refused": "yes",
    "deploy_missing_repo_explained": "yes",
    "deploy_lists_files": "yes",
    "deploy_marks_existing": "yes",
    "deploy_bad_token_explained": "yes",
    "deploy_token_saved": "yes",
    "deploy_env_loaded": "yes yes",
    "deploy_warns_when_missing": "yes",
    "deploy_import_offered": "yes yes",
    "deploy_hint_shown": "yes yes",
    "deploy_nothing_missing": "yes",
    "deploy_finished": "yes",
    "deploy_verdict": "yes",
    "deploy_env_reached_container": "hello there|fancy|typed-secret||",
    "deploy_env_in_portainer": "yes",
    "deploy_back_to_stacks": "yes yes",
    "deploy_then_redeploy": "yes",
    "deploy_then_redeploy_reached": "yes",
    "deploy_then_redeploy_kept_variables": "yes",
    "paste_name_taken": "yes",
    "paste_no_variables": "yes",
    "paste_finished": "yes",
    "paste_running": "true",
    "settings_page": "yes",
    "sign_out_returns_to_sign_in": "yes",
    "key_removed_from_portainer": "0",
    "token_sign_in": "yes",
    "stays_signed_in_after_reopen": "yes",
    "offline_explained": "yes",
    "recovers_when_back": "yes",
    "update_offered": "yes yes",
    "update_asks_first": "yes",
    "update_failure_goes_back": "yes",
    "update_failure_explained": "yes",
    "update_failure_kept_portainer": "yes",
    "update_finished": "yes",
    "update_new_version": "yes",
    "update_restart_policy_kept": "always",
    "update_left_nothing_behind": "0",
    "update_now_current": "yes",
    "update_still_signed_in": "yes yes",
    "crashes": "0",
}


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "out/emulator/results.txt"
    try:
        lines = open(path).read().splitlines()
    except OSError:
        print("FAIL no results file")
        return 1
    got = {}
    for line in lines:
        name, _, detail = line.partition(":")
        got[name.strip()] = detail.strip()
    bad = []
    for name, want in EXPECT.items():
        if name not in got:
            bad.append(f"{name}: missing")
        elif not got[name].startswith(want):
            bad.append(f"{name}: wanted '{want}', got '{got[name]}'")
    if bad:
        print(f"FAIL {len(bad)} of {len(EXPECT)}")
        print("\n".join(bad))
        return 1
    print(f"PASS {len(EXPECT)} checks")
    return 0


if __name__ == "__main__":
    sys.exit(main())
