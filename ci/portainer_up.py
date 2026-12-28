#!/usr/bin/env python3
"""Starts a real Portainer on the build machine and fills it for the emulator test.

Leaves in out/portainer/: jwt.txt (an admin sign-in), env.txt (the environment's number) and the
JSON Portainer answered, which shows the exact shape the app has to read.
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

P = "http://localhost:9000"
PASSWORD = "stacks-test-password"
OUT = "out/portainer"
os.makedirs(OUT, exist_ok=True)


def sh(*cmd):
    # The log is public: never print a sign-in token.
    print("$", " ".join("Authorization: Bearer ***" if c.startswith("Authorization:") else c for c in cmd), flush=True)
    return subprocess.run(cmd, capture_output=True, text=True)


def call(method, path, body=None, jwt=None):
    req = urllib.request.Request(P + path, method=method, data=None if body is None else json.dumps(body).encode())
    req.add_header("Content-Type", "application/json")
    if jwt:
        req.add_header("Authorization", "Bearer " + jwt)
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            text = r.read().decode()
            return r.status, (json.loads(text) if text.strip() else None)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()


def main():
    image = os.environ.get("PORTAINER_IMAGE", "portainer/portainer-ce:lts")
    sh("docker", "rm", "-f", "portainer", "loose")
    # The admin account is made at start-up from a password file, as Portainer's own docs describe.
    pw = os.path.abspath(f"{OUT}/admin-password")
    open(pw, "w").write(PASSWORD)
    r = sh("docker", "run", "-d", "--name", "portainer", "-p", "9000:9000",
           "-v", "/var/run/docker.sock:/var/run/docker.sock", "-v", f"{pw}:/tmp/portainer_password:ro",
           image, "--admin-password-file", "/tmp/portainer_password")
    print(r.stdout, r.stderr)
    for _ in range(60):
        try:
            code, status = call("GET", "/api/system/status")
            if code == 200:
                break
        except Exception:
            pass
        time.sleep(2)
    else:
        print("Portainer did not start")
        print(sh("docker", "logs", "portainer").stderr[-3000:])
        return 1
    json.dump(status, open(f"{OUT}/status.json", "w"), indent=1)
    print("Portainer", status)

    code, auth = call("POST", "/api/auth", {"Username": "admin", "Password": PASSWORD})
    print("sign in:", code, auth if code != 200 else "ok")
    if code != 200:
        print(sh("docker", "logs", "portainer").stderr[-3000:])
        return 1
    jwt = auth["jwt"]
    open(f"{OUT}/jwt.txt", "w").write(jwt)

    made = sh("curl", "-s", "-X", "POST", P + "/api/endpoints", "-H", "Authorization: Bearer " + jwt,
              "-F", "Name=primary", "-F", "EndpointCreationType=1")
    print("environment:", made.stdout[:300])
    env = json.loads(made.stdout)["Id"]
    open(f"{OUT}/env.txt", "w").write(str(env))

    code, demo = call("POST", f"/api/stacks/create/standalone/string?endpointId={env}", {
        "name": "demo",
        "stackFileContent": open("ci/fixtures/demo-compose.yml").read(),
        "env": [{"name": "GREETING", "value": "hello"}, {"name": "SECRET_TOKEN", "value": "s3cret"}],
    }, jwt)
    print("demo stack:", code, str(demo)[:300])

    repo = os.environ.get("GITHUB_REPOSITORY", "therepos/stacks")
    ref = os.environ.get("GITHUB_REF_NAME", "main")
    code, git = call("POST", f"/api/stacks/create/standalone/repository?endpointId={env}", {
        "name": "fromgit",
        "repositoryURL": f"https://github.com/{repo}",
        "repositoryReferenceName": f"refs/heads/{ref}",
        "composeFile": "ci/fixtures/git-compose.yml",
        "env": [],
    }, jwt)
    print("git stack:", code, str(git)[:300])

    print(sh("docker", "run", "-d", "--name", "loose", "busybox:1.36", "sleep", "36000").stdout)
    time.sleep(5)
    for name, path in [("stacks", "/api/stacks"), ("endpoints", "/api/endpoints"),
                       ("containers", f"/api/endpoints/{env}/docker/containers/json?all=true")]:
        code, data = call("GET", path, jwt=jwt)
        json.dump(data, open(f"{OUT}/{name}.json", "w"), indent=1)
        print(name, code, len(data) if isinstance(data, list) else data)
    print(sh("docker", "ps", "-a", "--format", "{{.Names}}\t{{.Status}}").stdout)
    return 0


if __name__ == "__main__":
    sys.exit(main())
