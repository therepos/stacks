# Stacks

Portainer, made for the phone. An Android app for the everyday jobs: see your stacks and
containers, restart, redeploy, read logs, and spot what needs attention.

**Early: not ready for general use.** It is being built in phases and proven on one server first.

- Signs in with your own Portainer address and login. No extra server to host.
- Your password is never stored. Portainer gives the app its own key, kept encrypted on the phone,
  and sign out removes that key from Portainer again.
- Talks only to your Portainer, and to GitHub if you add a repo of compose files. No ads, no
  analytics, no other servers.
- Updates Portainer itself from Settings: its data is copied first, and the old version comes back if the
  new one does not start.
- Deploys from that repo: `app-compose.yml` is listed, and `app.env` next to it fills in the variables.

Stacks is not made by, endorsed by or connected with Portainer.

## Phases

1. Sign in, stacks, containers, attention, restart, redeploy, logs. *(done)*
2. New deployments from a compose repository *(done)*, editing variables of a running stack.
3. Alerts when something stops.

by therepos
