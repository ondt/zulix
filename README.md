# Zulix

Zulix is a native Android client for [Zulip](https://zulip.com), built with Kotlin and Jetpack Compose. It
combines a modern *Material 3 Expressive* design with the familiar way Zulip works on the desktop. **It has
feature parity with the Zulip desktop app**, except for admin settings.

Zulix is an independent project, not affiliated with Zulip.\
Needs Android 8 and Zulip Server 12, or newer.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/inbox-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/inbox-light.webp">
    <img src="docs/images/inbox-dark.webp" width="32%" alt="The Inbox: unread direct messages, then channels with their unread topics, one with a mention">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/conversation-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/conversation-light.webp">
    <img src="docs/images/conversation-dark.webp" width="32%" alt="A conversation with a photo, a mention of the whole channel, reactions and a message of only emoji">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/topics-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/topics-light.webp">
    <img src="docs/images/topics-dark.webp" width="32%" alt="The topics of a channel, unread ones first, the others by day">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/menu-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/menu-light.webp">
    <img src="docs/images/menu-dark.webp" width="32%" alt="A message's menu: quick reactions, then quoting, copying, starring, marking as unread, forwarding, moving and reminders">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/tray-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/tray-light.webp">
    <img src="docs/images/tray-dark.webp" width="32%" alt="The message box with its tray open: photos, the camera, files, video and voice calls, a time, snippets, a poll and a to-do list">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/more-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/more-light.webp">
    <img src="docs/images/more-dark.webp" width="32%" alt="More: your status, search, the combined feed, mentions, reactions, starred messages, drafts, scheduled messages, reminders, people and settings">
  </picture>
</p>

## Features

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/features-dark.svg">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/features-light.svg">
    <img src="docs/images/features-dark.svg" width="100%" alt="Venn diagram comparing the features of Zulix, the official mobile app (Flutter) and the Zulip desktop app">
  </picture>
</p>

Compared with version 30.0.275 of the official mobile app and version 5.14.3 of the Zulip desktop app.

## Message rendering comparison

Some messages look different in the official mobile app than on the desktop. Zulix keeps them close to the
desktop, but not identical. Where they differ, it's on purpose, so that messages fit in with the app's Material
design.

Mentions of you and of everyone, one of your alert words, and a message of only emoji. The reactions look much
the same in all three:

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/mentions-web-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/mentions-web-light.webp">
    <img src="docs/images/mentions-web-dark.webp" width="270" align="top" alt="Zulip web and desktop app: messages with a mention are tinted, your name is bold, the alert word is orange, emoji alone are large, reactions are pills with your own outlined">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/mentions-official-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/mentions-official-light.webp">
    <img src="docs/images/mentions-official-dark.webp" width="270" align="top" alt="Official mobile app: no tint, your name like any other mention, the alert word as plain text, emoji as small as text, reactions as in the web app">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/mentions-zulix-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/mentions-zulix-light.webp">
    <img src="docs/images/mentions-zulix-dark.webp" width="270" align="top" alt="Zulix: the same as in the web app, with the alert word in amber and your own reactions filled">
  </picture>
</p>

Formulas:

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/formulas-web-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/formulas-web-light.webp">
    <img src="docs/images/formulas-web-dark.webp" width="270" align="top" alt="Zulip web and desktop app: fractions and cases, drawn">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/formulas-official-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/formulas-official-light.webp">
    <img src="docs/images/formulas-official-dark.webp" width="270" align="top" alt="Official mobile app: the source of most formulas as text, only the two simplest are drawn">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/formulas-zulix-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/formulas-zulix-light.webp">
    <img src="docs/images/formulas-zulix-dark.webp" width="270" align="top" alt="Zulix: the same formulas, drawn">
  </picture>
</p>

A table with longer texts, a quote inside a quote and a poll:

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/text-web-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/text-web-light.webp">
    <img src="docs/images/text-web-dark.webp" width="270" align="top" alt="Zulip web and desktop app: a table whose texts wrap to fit, room between a quote's line and its text, a poll with a field for a new option">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/text-official-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/text-official-light.webp">
    <img src="docs/images/text-official-dark.webp" width="270" align="top" alt="Official mobile app: a table that continues past the edge, a quote's text right next to its line, a poll with large boxes and no field for a new option">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/text-zulix-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/text-zulix-light.webp">
    <img src="docs/images/text-zulix-dark.webp" width="270" align="top" alt="Zulix: the same as in the web app, with your own vote shaded">
  </picture>
</p>

A /me message, a sound and a video:

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/media-web-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/media-web-light.webp">
    <img src="docs/images/media-web-dark.webp" width="270" align="top" alt="Zulip web and desktop app: the action with the sender's name in front, an audio player, a video with its first frame">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/media-official-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/media-official-light.webp">
    <img src="docs/images/media-official-dark.webp" width="270" align="top" alt="Official mobile app: the action with /me as text, a link to the sound, a video as a black area with a play button">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/media-zulix-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/media-zulix-light.webp">
    <img src="docs/images/media-zulix-dark.webp" width="270" align="top" alt="Zulix: the same as in the web app">
  </picture>
</p>

A to-do list and a bot's buttons. Below them is an unsent message: in Zulix, the emoji you
pick show up as emoji, not as their names.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/widgets-web-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/widgets-web-light.webp">
    <img src="docs/images/widgets-web-dark.webp" width="270" align="top" alt="Zulip web and desktop app: a to-do list with checkboxes, a bot's question with two buttons, emoji names in the message box">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/widgets-official-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/widgets-official-light.webp">
    <img src="docs/images/widgets-official-dark.webp" width="270" align="top" alt="Official mobile app: the list as text, the bot's question without buttons, emoji names in the message box">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/widgets-zulix-dark.webp">
    <source media="(prefers-color-scheme: light)" srcset="docs/images/widgets-zulix-light.webp">
    <img src="docs/images/widgets-zulix-dark.webp" width="270" align="top" alt="Zulix: the list with checkboxes and the two buttons, emoji in the message box">
  </picture>
</p>

The screenshots show Zulix 0.164.0, the official mobile app 30.0.275 and the web app of Zulip Server 13.5. The
desktop app displays that same web app.

The official mobile app does draw simpler formulas, and emoji typed on the phone's keyboard appear as emoji in
its message box too.

## Build and install

Everything builds through [Nix](https://nixos.org). There are two builds:
the debug build (`dev.ondt.zulix.debug`, quick to build, no R8) and the release build (`dev.ondt.zulix`, R8 and
Baseline Profile, what you'd use every day). They install side by side.

Clone this repository, connect a phone over USB or wireless debugging, then run in the checkout:

    nix run             # release build: build, install, start, follow its log (or nix run .#release)
    nix build           # release build: only build it, into result/ (or nix build .#release)
    nix run .#debug     # debug build: build, install, start, follow its log
    nix build .#fdroid  # release build without Google's closed libraries, into result/

`nix run .#test-server -- start` runs a local Zulip 13.5 server in podman with seeded channels,
topics and messages; it prints the URL, users and password. To try the app against it, start an emulator with the
debug build (`nix run .#emulator`, needs KVM) and allow the app to reach local addresses:

    adb shell pm grant dev.ondt.zulix.debug android.permission.ACCESS_LOCAL_NETWORK

All builds are signed with the [dev key](keystore/), which is committed in this repository.
For an APK signed with a prod key, run `nix run .#release-prod -- <key file>`.

## LLM use

LLMs were used to write code and to automate manual labor. What the app does, how it looks, how it behaves
and when it's good enough was decided by a human, one screen at a time, with great care for design, UX,
consistency, performance and the smallest details. The hard part is 100% organic human slop.

## License

Zulix is licensed under the [Apache License 2.0](LICENSE). Icons, fonts and emoji made by others have
their own licenses, and [NOTICE](NOTICE) says where they're listed.
