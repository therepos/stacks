## Usage

An Android app for running Portainer from a phone: stacks, containers, restart, redeploy, logs and what needs attention.

## Structure

```
stacks
├── .github
│   └── workflows
├── app
├── ci
│   └── fixtures
├── AGENTS.md
└── PRIVACY.md
```

- **workflows** - every change is built and walked through on Android 14 and 16 against a real Portainer; `main` publishes a pre-release when both pass.
- **app** - the app itself.
- **ci** - starts the test Portainer, walks the app through it and gives the pass or fail.
- **fixtures** - the compose files the tests deploy.
- **PRIVACY.md** - what is kept on the phone and what is never kept.

## App

- **Early** - not ready for general use: it is being proven on one server first.
- **Sign in** - with the Portainer address and login already in use. No extra server to host.
- **Password** - never stored. Portainer gives the app its own key, kept encrypted on the phone; sign out removes it from Portainer too.
- **Uninstall** - sign out first, or delete the key "Stacks on <phone>" in Portainer under My account, Access tokens.
- **Network** - talks only to that Portainer, and to GitHub once a repo of compose files is added. No ads, no analytics.
- **Update Portainer** - from Settings: its data is copied first, and the old version comes back if the new one does not start.
- **Compose repo** - lists every `<app>-compose.yml`; the `<app>.env` beside it fills in the variables.
- **Results** - each build's screenshots and test results are on the `ci-build-output` branch.
- **Portainer** - Stacks is not made by, endorsed by or connected with Portainer.

## References

- [Releases](https://github.com/therepos/stacks/releases)
- [Privacy policy](PRIVACY.md)
