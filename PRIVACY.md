# Privacy

Stacks talks to the Portainer address you enter. If you add a repo of compose files, it also talks
to GitHub, to download that repo. It has no ads, no analytics and sends nothing to its makers or
anyone else.

What is kept on your phone:

- Your Portainer address and username.
- A key Portainer makes for this app when you sign in, stored encrypted with Android's secure key
  store. Sign out removes the key from the phone and from Portainer.
- The compose repos you add, with the access token if you enter one, stored encrypted the same way.
  The token goes to GitHub to read the repo, and to your Portainer when you deploy from it, which
  keeps it so it can fetch the files again. Sign out, or Remove in Settings, deletes it from the
  phone; to end its use everywhere, delete the token on GitHub.
- Your display choices and the names of the stacks you opened last.

Variables you type for a deploy go to your Portainer and are not kept on the phone. The app reads
the clipboard or a file only when you open or tap the page or button that says so.

What is never kept: your Portainer password. It is used once to sign in and ask for the key.

Uninstalling the app removes everything above from the phone. If you uninstall without signing
out, delete the key named "Stacks on <your phone>" in Portainer under My account, Access tokens.
