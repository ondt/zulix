# Zulix

Zulix is a native Android client for [Zulip](https://zulip.com), in Kotlin and Jetpack Compose.
Its look and behavior follow the Zulip web app, laid out for a phone. It's an independent project,
not made by the Zulip team.

It needs Android 8 or newer and a server on Zulip 12 or newer.

## What works

- Logging in through the browser (Google, GitHub, SAML and so on), with a password or with an API key
- Inbox, recent conversations, channels in folders, topics, direct messages
- Combined feed, channel feeds, mentions, starred messages
- Reading and sending live, with typing notices, @ and # autocomplete, and retry for failed sends
- Code highlighting, tables, quotes, spoilers, images, videos, math and custom emoji
- Encrypted push notifications, grouped by conversation and cleared when read elsewhere
- Emoji reactions, polls and to-do lists
- Quote and reply, star, mark as unread, copy text or link
- Tabs you can choose and reorder, and a choice of when messages count as read

Not yet: uploads, scheduled messages, setting your own status, channel management and several
accounts.

## Build and install

Everything builds through [Nix](https://nixos.org). There are two builds:
the debug build (`dev.ondt.zulix.debug`, quick to build, no R8) and the release build
(`dev.ondt.zulix`, R8 and Baseline Profile, what you'd use every day). They install side by side.
Connect a phone over USB or wireless debugging, then:

    nix run             # release build: build it, install it and start it (same as nix run .#release)
    nix build           # release build: only build it, into result/ (same as nix build .#release)
    nix run .#debug     # debug build: build it, install it and start it

`nix flake show` lists the other commands with a line on each.

`nix run .#test-server -- start` runs a local Zulip 13.5 server in podman with seeded channels,
topics and messages to try the app against; it prints the URL, users and password.

Both builds are signed with the dev key, committed to this repository in `keystore/`, so a new build
installs over the old one and keeps your login. Because that key is public, don't hand out APKs
signed with it. `nix run .#release-prod -- <key file>` signs the release build with your own key
instead; `--help` says more.

## License

Zulix is licensed under the [Apache License 2.0](LICENSE); see [NOTICE](NOTICE). Icons, fonts and
emoji come from Zulip, Google, Twitter and others under their own licenses, listed in
[licenses/THIRDPARTY.md](licenses/THIRDPARTY.md) and, in the app, under About Zulix > Open source
licenses. One picture, a frame from the television series Seinfeld, is under no license; NOTICE says which.
