# Desktop reference

Zulix follows the Zulip web app, which is also what the desktop app shows. This file records
which version of it Zulix is checked against.

| | |
|---|---|
| Version | Zulip Server 13.5 |
| Tag | `13.5` |
| Commit | `64fa112d55f151116fdddbfc2d11c62925195c46` ("Release Zulip Server 13.5.") |
| Date | 2026-12-11 |
| Feature level | 517 |
| Repository | https://github.com/zulip/zulip |

When a code comment in Zulix gives a value from the web app (a color, a size, a CSS rule, the
way something is sorted or counted), it means the value at this commit.

## What it is used for

It is a design and behavior reference: replicate desktop's intent, not its exact pixels. Zulix
is laid out for a phone, so it keeps what a value is for (which text is smaller, which color
marks what, what counts as unread) and adapts the rest.

Text sizes: Zulix's base text is 16 sp, like the web app's default of 16 px. Some of the web
app's styles, mostly in `rendered_markdown.css`, still give pixel sizes written for its old
14 px base. Zulix treats such a pixel as 1/14 of the text size, so at 16 sp they come out
16/14 as large, and they grow with the phone's font size the way the web app's em sizes do.

Zulix's code and design are its own. Only the web app (and the server's behavior behind it) is
used as reference. The official Zulip mobile apps are deliberately not a design or behavior
reference; the one exception is the push setup values in
`app/src/main/kotlin/dev/ondt/zulix/push/PushConfig.kt`, which come from the official app
(zulip-flutter) because they are public identifiers for Zulip's push service that only work
as a set.

## Files referred to

Styles, in `web/styles/`:

- `rendered_markdown.css`: message bodies (text, code, quotes, lists, mentions, links)
- `app_variables.css`: colors and sizes shared across the app
- `message_row.css`, `message_header.css`: message rows, recipient bars, date dividers
- `left_sidebar.css`: channels, folders and topics
- `inbox.css`, `recent_view.css`: the Inbox and Recent conversations views
- `app_components.css`, `buttons.css`, `modal.css`: unread counts, buttons, dialogs
- `user_circles.css`: presence circles
- `pygments.css`: code highlighting
- `widgets.css`: polls and to-do lists

Code, in `web/src/`:

- `filter.ts`: narrows and what each view shows
- `unread.ts`: unread counts
- `user_groups.ts`, `user_group_edit.ts`: user groups and who is in them
- `rendered_markdown.ts`: which mentions in a message are of you
- `recent_view_ui.ts`, `recent_view_data.ts`, `recent_senders.ts`: Recent conversations
- `message_fetch.ts`, `message_store.ts`: how much history is fetched and kept
- `stream_color.ts`: channel colors in recipient bars
- `internal_url.ts`: links between messages
- `typeahead.ts`: autocomplete
- `emoji_picker.ts`, `emoji_frequency_data.ts`: the emoji picker and "Frequently used"
- `folder_dropdown_widget.ts`: the folder filter
- `submessage.ts`, `widgetize.ts`, `poll_data.ts`, `poll_widget.ts`, `todo_data.ts`, `todo_widget.ts`,
  `widget_schema.ts` and `templates/widgets/`: polls and to-do lists

Math: the server renders it with KaTeX (`zerver/lib/tex.py`, `web/server/katex_server.ts`), at the
version in `package.json` and `pnpm-lock.yaml` (0.17.0 at this commit). Zulix draws KaTeX's HTML
following that version's `dist/katex.css` (core's `KatexLayout.kt`) and bundles its `dist/fonts`.

Server, in `zerver/`: `lib/narrow.py`, `lib/emoji.py`, `lib/thumbnail.py`,
`actions/realm_emoji.py`, `lib/widget.py`, `views/submessage.py` and `lib/validator.py`
(validate_poll_data, validate_todo_data) for polls and to-do lists, and `lib/mobile_auth_otp.py`
for login.

## Updating the reference

1. Pick the new server release and change the table above (version, tag, full commit hash,
   date, feature level).
2. Look at what changed in the files listed here between the old and new commits.
3. Re-check the values cited in Zulix's code comments against the new commit, and change the
   code where the web app changed its intent.
