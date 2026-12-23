# Third-party files in Zulix

Zulix bundles the files below, made by others. Each entry gives where the file came from, its
copyright and its license, in the format of Zulip's `docs/THIRDPARTY` (the Debian copyright format,
https://www.debian.org/doc/packaging-manuals/copyright-format/1.0/). The license texts are in this
folder, and each `License` field names its file.

Most icons come from the Zulip web app, `web/icons/` in zulip/zulip at tag 13.5. Zulip itself took
many of them from Lucide, Feather and Ionicons, so their copyright and license are the ones Zulip
13.5's `docs/THIRDPARTY` gives for the original file, copied as written there. Zulip files it doesn't
list fall under its `Files: *` entry: Apache-2.0, copyright Dropbox, Kandra Labs and contributors.

## Summary

| From | Files in the app | License |
| --- | --- | --- |
| Zulip's own icons (one of them Remix Icon's), play button and Z logo | 11 drawables, one in 5 sizes | Apache-2.0 |
| Lucide, through Zulip | 32 drawables, one of them also as a font | ISC (some icons derived from Feather, MIT) |
| Feather, through Zulip | 19 drawables | MIT (Expat) |
| Ionicons, through Zulip | 2 drawables | MIT (Expat) |
| Material Icons and Symbols by Google | 48 drawables | Apache-2.0 |
| Font Awesome 4.7 | 14 drawables | OFL-1.1 |
| Source Sans 3 and Source Code Pro by Adobe | 3 fonts | OFL-1.1 |
| Roboto by Google | 2 fonts | OFL-1.1 |
| KaTeX fonts | 20 fonts | OFL-1.1 |
| Noto Color Emoji by Google | 1620 pictures | OFL-1.1 |
| Flags from Noto Emoji by Google | 262 pictures | Public domain, shading by an Apache-2.0 program |
| Octopus from Noto Emoji by Google | 1 picture | Apache-2.0 |
| Twemoji | 1882 pictures | CC-BY-4.0 |
| emoji-datasource, through Zulip | the emoji picker's catalog | MIT |
| Pygments styles, through Zulip | code colors | BSD-3-Clause as Zulip lists it |
| katex.css rules | math layout code | MIT |

All 88 drawables in `app/src/main/res` come from the sources below; none is Zulix's own
drawing. `app/src/main/res/mipmap-anydpi/ic_launcher.xml` only puts the Z on the button color.

## Icons from Zulip

```text
Files: app/src/main/res/drawable/ic_alarm_clock.xml
Source: Zulip 13.5, web/icons/alarm-clock.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/alarm-clock)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_all_messages.xml
Source: Zulip 13.5, web/icons/all-messages.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_archive.xml
Source: Zulip 13.5, web/icons/archive.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/archive)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_arrow_left.xml
Source: Zulip 13.5, web/icons/arrow-left.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/arrow-left)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_at_sign.xml
Source: Zulip 13.5, web/icons/at-sign.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_bot.xml
Source: Zulip 13.5, web/icons/bot.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_check.xml
Source: Zulip 13.5, web/icons/check.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/check)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/font/resolved_check.ttf
Source: Zulip 13.5, web/icons/check.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/check)
License: ISC (Lucide-ISC.txt)
Comment: Converted to a font with this one character, U+2714 (tools/generate-check-font.py).

Files: app/src/main/res/drawable/ic_chevron_down.xml
Source: Zulip 13.5, web/icons/chevron-down.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/chevron-down)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_chevron_right.xml
Source: Zulip 13.5, web/icons/chevron-right.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/chevron-right)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Zulip lists this file twice, with
 and without that note. Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_clock.xml
Source: Zulip 13.5, web/icons/clock.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_close.xml
Source: Zulip 13.5, web/icons/close.svg
Copyright: 2013-2017 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_collapse.xml
Source: Zulip 13.5, web/icons/collapse.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/chevrons-down-up)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_copy.xml
Source: Zulip 13.5, web/icons/copy.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_dm_groups_3.xml
Source: Zulip 13.5, web/icons/dm-groups-3.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable and moved 0.53 left to look centered.

Files: app/src/main/res/drawable/ic_download.xml
Source: Zulip 13.5, web/icons/download.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_drafts.xml
Source: Zulip 13.5, web/icons/drafts.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_edit.xml
Source: Zulip 13.5, web/icons/edit.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_exclamation_circle.xml
Source: Zulip 13.5, web/icons/exclamation-circle.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Its path
 is the same as Remix Icon's error-warning-line (https://remixicon.com, Remix Design, then under
 Apache-2.0), which Zulip added in May 2023 without naming it. Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_expand.xml
Source: Zulip 13.5, web/icons/expand.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/expand)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_external_link.xml
Source: Zulip 13.5, web/icons/external-link.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/external-link)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_eye.xml
Source: Zulip 13.5, web/icons/eye.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/eye)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_file_check.xml
Source: Zulip 13.5, web/icons/file-check.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/file-check)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_flag.xml
Source: Zulip 13.5, web/icons/flag.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/flag)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_follow.xml
Source: Zulip 13.5, web/icons/follow.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/rss)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_forward_message.xml
Source: Zulip 13.5, web/icons/forward-message.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/message-square-share)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_gear.xml
Source: Zulip 13.5, web/icons/gear.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_globe.xml
Source: Zulip 13.5, web/icons/globe.svg
Upstream: https://github.com/ionic-team/ionicons/blob/v5.5.2/src/svg/earth.svg, modified to increase
 the width of the globe outline.
Copyright: 2015-present Ionic (http://ionic.io/)
License: Expat (MIT, Ionicons-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_grip_vertical.xml
Source: Zulip 13.5, web/icons/grip-vertical.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/grip-vertical)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_hash.xml
Source: Zulip 13.5, web/icons/hash.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Converted to an Android vector drawable, moved 0.34 right and 0.5 down in a 17 x 17
 viewport.

Files: app/src/main/res/drawable/ic_hashtag.xml
Source: Zulip 13.5, web/icons/hashtag.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_hide.xml
Source: Zulip 13.5, web/icons/hide.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/eye-off)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_inbox.xml
Source: Zulip 13.5, web/icons/inbox.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/inbox)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_info.xml
Source: Zulip 13.5, web/icons/info.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_inherit.xml
Source: Zulip 13.5, web/icons/inherit.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/bell)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_link_alt.xml
Source: Zulip 13.5, web/icons/link-alt.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/link)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_lock.xml
Source: Zulip 13.5, web/icons/lock.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_mark_as_read.xml
Source: Zulip 13.5, web/icons/mark-as-read.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_mark_as_unread.xml
Source: Zulip 13.5, web/icons/mark-as-unread.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025
 (https://lucide.dev/icons/message-square-dot)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_minus.xml
Source: Zulip 13.5, web/icons/minus.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/minus)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_more_vertical.xml
Source: Zulip 13.5, web/icons/more-vertical.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_move_alt.xml
Source: Zulip 13.5, web/icons/move-alt.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_mute.xml
Source: Zulip 13.5, web/icons/mute.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/bell-off)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_past_time.xml
Source: Zulip 13.5, web/icons/past-time.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_pencil.xml
Source: Zulip 13.5, web/icons/pencil.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/pencil)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_play_circle.xml
Source: Zulip 13.5, web/icons/play-circle.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_plus.xml
Source: Zulip 13.5, web/icons/plus.svg
Upstream: https://lucide.dev/icons/plus
Copyright: 2013-2022 Cole Bemis
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable, without the 0.7 opacity of the original.

Files: app/src/main/res/drawable/ic_quote_message.xml
Source: Zulip 13.5, web/icons/quote-message.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_readreceipts.xml
Source: Zulip 13.5, web/icons/readreceipts.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/check-check)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_recent.xml
Source: Zulip 13.5, web/icons/recent.svg
Upstream: https://lucide.dev/icons/clock-10
Copyright: 2013-2022 Cole Bemis
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_reply.xml
Source: Zulip 13.5, web/icons/reply.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/corner-up-left)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_search.xml
Source: Zulip 13.5, web/icons/search.svg
Copyright: 2015-present Ionic (http://ionic.io/)
License: Expat (MIT, Ionicons-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_send.xml
Source: Zulip 13.5, web/icons/send.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_message_square.xml
Source: Zulip 13.5, web/icons/message-square.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_send_dm.xml
Source: Zulip 13.5, web/icons/send-dm.svg
Copyright: 2013-2024 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_smile.xml
Source: Zulip 13.5, web/icons/smile.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_star.xml
Source: Zulip 13.5, web/icons/star.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_star_filled.xml
Source: Zulip 13.5, web/icons/star-filled.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_topic_list.xml
Source: Zulip 13.5, web/icons/topic-list.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/list-minus)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_trash.xml
Source: Zulip 13.5, web/icons/trash.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_unmute.xml
Source: Zulip 13.5, web/icons/unmute.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/bell-ring)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_user.xml
Source: Zulip 13.5, web/icons/user.svg
Upstream: https://lucide.dev/icons/users
Copyright: 2013-2022 Cole Bemis
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_users.xml
Source: Zulip 13.5, web/icons/users.svg
Upstream: https://lucide.dev/icons/users
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/alarm-clock)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.
Files: app/src/main/res/drawable/ic_media_play_button.xml
Source: Zulip 13.5, web/images/play_button.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable; the circle is written as two arcs.

Files: app/src/main/res/drawable/ic_view_source.xml
Source: Zulip 13.5, web/icons/source.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/scroll-text)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_launcher_foreground.xml
       app/src/main/res/drawable-*/ic_notification.webp
Source: Zulip 13.5, static/images/logo/zulip-icon-square.svg (the white Z)
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Zulip's logo mark. Zulip's docs/THIRDPARTY doesn't list the logo files separately, so they
 fall under its "Files: *" entry, Apache-2.0. The launcher icon only scales and centers the
 path. The notification icon is drawn from it by tools/generate-notification-icon.py, with its flat
 edges moved by at most 0.02 dp onto whole pixels. The launcher icon puts the Z on the web app's
 button color, #6363EE. Apache-2.0 grants no trademark rights (section 6), and "Zulip" is a
 trademark of Kandra Labs.
```

## Icons from Material Icons

Google's Material Icons, https://github.com/google/material-design-icons, under Apache-2.0
(the same text as Zulip's, in Apache-2.0.txt).

```text
Files: app/src/main/res/drawable/ic_bug_report.xml
Source: Material Icons Outlined, bug_report (src/action/bug_report/materialiconsoutlined/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Path unchanged.

Files: app/src/main/res/drawable/ic_filter_alt.xml
Source: Material Icons Outlined, filter_alt (src/action/filter_alt/materialiconsoutlined/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Path unchanged, drawn 1.125 times as large around the center.

Files: app/src/main/res/drawable/ic_filter_alt_off.xml
Source: Material Icons Outlined, filter_alt_off (src/action/filter_alt_off/materialiconsoutlined/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Paths unchanged, drawn 1.125 times as large around the center.

Files: app/src/main/res/drawable/ic_memory.xml
Source: Material Icons Outlined, memory (src/hardware/memory/materialiconsoutlined/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Path unchanged.

Files: app/src/main/res/drawable/ic_pause.xml
Source: Material Icons Round, pause (src/av/pause/materialiconsround/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Path unchanged.

Files: app/src/main/res/drawable/ic_play.xml
Source: Material Icons Round, play_arrow (src/av/play_arrow/materialiconsround/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Modified by Zulix: the triangle is made taller and wider (y 5.14 to 18.86 instead of 6.82
 to 17.18), with the same rounded corners, so it matches the pause icon's height.

Files: app/src/main/res/drawable/ic_screen_rotation.xml
Source: Material Icons, screen_rotation (src/device/screen_rotation/materialicons/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Path unchanged.

Files: app/src/main/res/drawable/ic_symbol_*.xml, without _selected
Source: Material Symbols Rounded (https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<name>/default/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Paths unchanged. The file is named after the symbol: add_reaction, alternate_email,
 arrow_back, chat, check, close, done_all, edit_note, edit_square, folder, group, inbox,
 inventory_2, lock, mark_chat_unread, menu, notifications, notifications_off, person, public,
 schedule, search, smart_toy, star, swap_vert, tag, tune, view_agenda, visibility_off.

Files: app/src/main/res/drawable/ic_symbol_*_selected.xml
Source: Material Symbols Rounded (https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<name>/fill1/24px.svg, or wght600 in place of fill1)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Paths unchanged. Filled: add_reaction, group, inbox, schedule, star, view_agenda.
  Weight 600: alternate_email, edit_note, menu, tag.

Files: app/src/main/res/drawable/ic_text_select.xml
Source: Material Symbols Outlined, text_select_start
 (symbols/android/text_select_start/materialsymbolsoutlined/text_select_start_24px.xml)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Path unchanged.

Files: app/src/main/res/drawable/ic_zoom_in_map.xml
Source: Material Icons Outlined, zoom_in_map (src/maps/zoom_in_map/materialiconsoutlined/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Path unchanged.
```

## Icons from Font Awesome 4.7

Glyphs of the Font Awesome 4.7.0 font (fonts/fontawesome-webfont.svg in the font-awesome 4.7.0
package), converted to Android vector drawables, in font units. The font is under the SIL Open Font
License 1.1; Font Awesome's CSS, which Zulix doesn't use, is under MIT.

```text
Files: app/src/main/res/drawable/ic_account.xml (fa-user-circle-o)
       app/src/main/res/drawable/ic_bell.xml (fa-bell-o)
       app/src/main/res/drawable/ic_phone.xml (fa-mobile)
       app/src/main/res/drawable/ic_emoji_activities.xml (fa-futbol-o)
       app/src/main/res/drawable/ic_emoji_animals.xml (fa-leaf)
       app/src/main/res/drawable/ic_emoji_custom.xml (fa-cog)
       app/src/main/res/drawable/ic_emoji_flags.xml (fa-flag)
       app/src/main/res/drawable/ic_emoji_food.xml (fa-cutlery)
       app/src/main/res/drawable/ic_emoji_frequent.xml (fa-star-o)
       app/src/main/res/drawable/ic_emoji_objects.xml (fa-lightbulb-o)
       app/src/main/res/drawable/ic_emoji_people.xml (fa-thumbs-o-up)
       app/src/main/res/drawable/ic_emoji_smileys.xml (fa-smile-o)
       app/src/main/res/drawable/ic_emoji_symbols.xml (fa-hashtag)
       app/src/main/res/drawable/ic_emoji_travel.xml (fa-car)
Source: Font Awesome 4.7.0 by Dave Gandy, https://fontawesome.com/v4.7.0/
Copyright: Dave Gandy 2016
License: OFL-1.1 (FontAwesome-OFL.md)
```

## Fonts

```text
Files: app/src/main/res/font/source_sans.ttf
       app/src/main/res/font/source_sans_italic.ttf
Source: Source Sans 3, version 3.052, variable fonts, https://github.com/adobe-fonts/source-sans
Copyright: 2010-2024 Adobe (http://www.adobe.com/), with Reserved Font Name 'Source'
License: OFL-1.1 (SourceSans-OFL.md)

Files: app/src/main/res/font/source_code.ttf
Source: Source Code Pro, variable font (version 1.026 of its upright style),
 https://github.com/adobe-fonts/source-code-pro
Copyright: 2023 Adobe (http://www.adobe.com/), with Reserved Font Name 'Source'
License: OFL-1.1 (SourceCodePro-OFL.md)

Files: app/src/main/res/font/roboto.ttf
       app/src/main/res/font/roboto_italic.ttf
Source: Roboto, version 3.016, variable fonts, https://github.com/googlefonts/roboto-3-classic
Copyright: 2011 The Roboto Project Authors (https://github.com/googlefonts/roboto-classic)
License: OFL-1.1 (Roboto-OFL.md)
Comment: Reduced by tools/generate-roboto.py to the characters Source Sans 3 has too, the normal
 width and the weights from 400 to 700.

Files: app/src/main/assets/katex/*.ttf
Source: KaTeX 0.17.0, https://katex.org
Copyright: 2009-2010 Design Science, Inc. (<www.mathjax.org>)
           2014-2018 Khan Academy (<www.khanacademy.org>)
License: OFL-1.1 (KaTeX-fonts-OFL.md)
Comment: The 20 fonts unchanged.
```

## Emoji pictures

```text
Files: app/src/main/assets/emoji/google/*
Source: Noto Color Emoji 2.047, https://github.com/googlefonts/noto-emoji
Copyright: 2022 Google Inc.
License: OFL-1.1 (NotoColorEmoji-OFL.md)
Comment: The font's bitmaps, taken out of it by tools/generate-bundled-emoji.py and saved as WebP
 at 128 px. The flags and the octopus are not from the font, see the next two entries.

Files: app/src/main/assets/emoji/google/1f1e*.webp
       app/src/main/assets/emoji/google/1f1f*.webp
       app/src/main/assets/emoji/google/1f3f4-e00*.webp
Source: https://github.com/googlefonts/noto-emoji at commit b3e3051a0880,
 third_party/region-flags/png and waveflag.c
Copyright: none on the flags; waveflag.c is 2014 Google Inc.
License: the flags are in the public domain or otherwise exempt from copyright, says
 third_party/region-flags/LICENSE there; waveflag.c is under Apache-2.0 (Apache-2.0.txt)
Comment: Waved and shaded by Noto's waveflag.c, changed to give pictures twice as large, scaled to
 160 px, reduced to at most 256 colors and saved as WebP by tools/generate-bundled-emoji.py.

Files: app/src/main/assets/emoji/google/1f419.webp
Source: https://github.com/googlefonts/noto-emoji at tag v2017-05-18-cook-color-fix,
 svg/emoji_u1f419.svg
Copyright: 2014 Google Inc.
License: Apache-2.0 (Apache-2.0.txt)
Comment: The octopus Zulip uses in every emoji set. Drawn at 160 px from the SVG by
 tools/generate-bundled-emoji.py, reduced to at most 256 colors and saved as WebP.

Files: app/src/main/assets/emoji/twitter/*
Source: Twemoji 16.0.1, https://github.com/jdecked/twemoji
Copyright: 2014-2021 Twitter, Inc and other contributors
           2022-present Jason Sofonia & Justine De Caires and other contributors
License: CC-BY-4.0 (Twemoji-CC-BY-4.0.md)
Comment: Drawn at 160 px from the SVGs by tools/generate-bundled-emoji.py, reduced to at most 256
 colors and saved as WebP.
```

## Data and code

```text
Files: core/src/main/resources/emoji/catalog.txt
Source: Zulip's static/generated/emoji/emoji_codes.json, which Zulip builds from the
 emoji-datasource-google package, https://github.com/iamcal/emoji-data
Copyright: 2013 Cal Henderson
License: Expat (MIT, emoji-datasource-MIT.txt)
Comment: The emoji picker's categories and order, as lists of code points, made by
 tools/generate-emoji-catalog.py.

Files: app/src/main/kotlin/dev/ondt/zulix/ui/theme/CodeColors.kt
Source: Zulip 13.5, web/styles/pygments.css
Copyright: 2022, Quansight Labs
License: BSD-3-Clause (Quansight-BSD-3-Clause.txt)
Comment: The syntax colors of code blocks. Zulip lists the file this way ("GitHub theme (light and
 dark); Selectors have been modified for use with Zulip"). The file itself marks its light colors as
 Pygments' default colors and its dark ones as Pygments' Monokai style; Pygments is under
 BSD-2-Clause, copyright 2006-2022 by the respective authors (Pygments-BSD-2-Clause.txt).

Files: core/src/main/kotlin/dev/ondt/zulix/core/content/KatexLayout.kt
Source: katex.css of KaTeX 0.17.0, https://katex.org
Copyright: 2013-2020 Khan Academy and other contributors
License: Expat (MIT, KaTeX-MIT.txt)
Comment: Lays out the server's KaTeX HTML by rules quoted from katex.css.

Files: app/src/main/res/values/colors.xml and other colors and sizes in the Kotlin code
Source: Zulip 13.5, the web app's CSS and TypeScript
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Values copied from the web app, so that Zulix looks like it.
```

## In the repository only

These aren't in the app. `core/src/test/resources/markdown_test_cases.json` is a copy of Zulip's
`zerver/tests/fixtures/markdown_test_cases.json` (Apache-2.0). The KaTeX HTML in
`core/src/test/resources/katex_*.json` and `app/src/androidTest` was made by KaTeX (MIT).
