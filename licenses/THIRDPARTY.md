# Third-party files in Zulix

Zulix bundles the files below, made by others. Each entry gives where the file came from, its
copyright and its license, in the format of Zulip's `docs/THIRDPARTY` (the Debian copyright format,
https://www.debian.org/doc/packaging-manuals/copyright-format/1.0/). The license texts are in this
folder, and each `License` field names its file.

Most icons are Google's. Those in messages and those of channels come from the Zulip web app,
`web/icons/` in zulip/zulip at tag 13.5. Zulip itself took many of them from Lucide, Feather and
Ionicons, so their copyright and license are the ones Zulip 13.5's `docs/THIRDPARTY` gives for the
original file, copied as written there. Zulip files it doesn't list fall under its `Files: *` entry:
Apache-2.0, copyright Dropbox, Kandra Labs and contributors.

## Summary

| From | Files in the app | License |
| --- | --- | --- |
| Zulip's own icons, play button and Z logo | 7 drawables, one in 5 sizes | Apache-2.0 |
| Lucide, through Zulip | 9 drawables, one of them also as a font | ISC (some icons derived from Feather, MIT) |
| Feather, through Zulip | 5 drawables | MIT (Expat) |
| Ionicons, through Zulip | 1 drawable | MIT (Expat) |
| Material Icons and Symbols by Google | 163 drawables | Apache-2.0 |
| Source Code Pro by Adobe | 1 font | OFL-1.1 |
| Roboto by Google | 2 fonts | OFL-1.1 |
| KaTeX fonts | 20 fonts | OFL-1.1 |
| Noto Color Emoji by Google | 1620 pictures | OFL-1.1 |
| Flags from Noto Emoji by Google | 262 pictures | Public domain, shading by an Apache-2.0 program |
| Octopus from Noto Emoji by Google | 1 picture, 3 app icons | Apache-2.0 |
| Twemoji | 1882 pictures | CC-BY-4.0 |
| emoji-datasource, through Zulip | the emoji picker's catalog | MIT |
| Pygments styles, through Zulip | code colors | BSD-3-Clause as Zulip lists it |
| Pygments and jsx-lexer, through Zulip | the names of code languages | BSD-2-Clause and MIT, popularity from Zulip Apache-2.0 |
| tlds | the list of top-level domains | MIT |
| katex.css rules | math layout code | MIT |
| marked, through Zulip | the block rules of the app's own Markdown | MIT |
| Compose Material 3 by Google | the loading indicator | Apache-2.0 |
| Firebase for Android by Google, and UnifiedPush | requests for push tokens, in the version for F-Droid | Apache-2.0 |
| A frame from Seinfeld | 1 picture | None, all rights with its owners |

All drawables in `app/src/main/res` come from the sources below; none is Zulix's own
drawing. In `app/src/main/res/mipmap-anydpi`, `ic_launcher.xml` only puts the Z on a violet background
and `ic_launcher_octopus_*.xml` the octopus on a plain color.

## Icons from Zulip
```text
Files: app/src/main/res/drawable/ic_archive.xml
Source: Zulip 13.5, web/icons/archive.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/archive)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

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

Files: app/src/main/res/drawable/ic_download.xml
Source: Zulip 13.5, web/icons/download.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_external_link.xml
Source: Zulip 13.5, web/icons/external-link.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/external-link)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_globe.xml
Source: Zulip 13.5, web/icons/globe.svg
Upstream: https://github.com/ionic-team/ionicons/blob/v5.5.2/src/svg/earth.svg, modified to increase
 the width of the globe outline.
Copyright: 2015-present Ionic (http://ionic.io/)
License: Expat (MIT, Ionicons-MIT.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_hashtag.xml
Source: Zulip 13.5, web/icons/hashtag.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_lock.xml
Source: Zulip 13.5, web/icons/lock.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable.

Files: app/src/main/res/drawable/ic_follow.xml
Source: Zulip 13.5, web/icons/follow.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/rss)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable, with room around it, paths unchanged.

Files: app/src/main/res/drawable/ic_inherit.xml
Source: Zulip 13.5, web/icons/inherit.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/bell)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable, with room around it, paths unchanged.

Files: app/src/main/res/drawable/ic_mute.xml
Source: Zulip 13.5, web/icons/mute.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/bell-off)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable, with room around it, paths unchanged.

Files: app/src/main/res/drawable/ic_pencil.xml
Source: Zulip 13.5, web/icons/pencil.svg
Copyright: 2013-2023 Cole Bemis, Lucide Contributors 2025 (https://lucide.dev/icons/pencil)
License: ISC (Lucide-ISC.txt)
Comment: Converted to an Android vector drawable.

Files: app/src/main/res/drawable/ic_star_filled.xml
Source: Zulip 13.5, web/icons/star-filled.svg
Copyright: 2013-2023 Cole Bemis (https://feathericons.com)
License: Expat (MIT, Feather-MIT.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_unmute.xml
Source: Zulip 13.5, web/icons/unmute.svg
Copyright: 2013-2023 Cole Bemis (https://lucide.dev/icons/bell-ring)
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable, with room around it, paths unchanged.

Files: app/src/main/res/drawable/ic_user.xml
Source: Zulip 13.5, web/icons/user.svg
Upstream: https://lucide.dev/icons/users
Copyright: 2013-2022 Cole Bemis
License: ISC (Lucide-ISC.txt)
Comment: Zulip's note: "Icon has been modified by Vlad Koborov". Converted to an Android vector
 drawable.

Files: app/src/main/res/drawable/ic_media_play_button.xml
Source: Zulip 13.5, web/images/play_button.svg
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Not listed separately in Zulip's docs/THIRDPARTY, so under its "Files: *" entry. Converted
 to an Android vector drawable; the circle is written as two arcs.

Files: app/src/main/res/drawable/ic_launcher_foreground.xml
       app/src/main/res/drawable/splash_z.xml
       app/src/main/res/drawable-*/ic_notification.webp
Source: Zulip 13.5, static/images/logo/zulip-icon-square.svg (the white Z)
Copyright: 2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors
License: Apache-2.0 (Apache-2.0.txt)
Comment: Zulip's logo mark. Zulip's docs/THIRDPARTY doesn't list the logo files separately, so they
 fall under its "Files: *" entry, Apache-2.0. The launcher icon only scales and centers the
 path, and draws it in white on #6847E5. The splash screen does the same with nothing behind
 it, in #6847E5 or white. The notification icon is drawn from it by
 tools/generate-notification-icon.py, with its flat edges moved by at most 0.02 dp onto whole
 pixels. Apache-2.0 grants no trademark rights (section 6), and "Zulip" is a trademark of Kandra
 Labs.
```

## Icons from Material Icons

Google's Material Icons, https://github.com/google/material-design-icons, under Apache-2.0
(the same text as Zulip's, in Apache-2.0.txt).
```text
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

Files: app/src/main/res/drawable/ic_symbol_*.xml, without _selected or _filled
Source: Material Symbols Rounded (https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<name>/default/24px.svg)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Paths unchanged. The file is named after the symbol: add, add_circle, add_reaction,
 add_to_home_screen, alarm, alternate_email, arrow_back, arrow_downward, arrow_drop_down, arrow_forward, arrow_upward,
 attach_file, auto_awesome, backspace, bar_chart, bug_report, calendar_clock, calendar_month, calendar_today, call, campaign, cancel,
 chat, chat_bubble, chat_paste_go, check, checklist, chevron_right, close, close_fullscreen,
 cloud_alert, cloud_off, code, colorize, content_copy, contract, dark_mode, database, dataset_linked, delete, description,
 directions_car, dns, do_not_disturb_on, done_all, download, drag_indicator, drive_file_move, eco, edit, edit_calendar,
 edit_note, edit_square, error, file_export, file_open, filter_alt, flag, folder, format_align_left, format_bold,
 format_indent_decrease, format_indent_increase, format_italic, format_list_bulleted,
 format_list_numbered, format_quote, forum, forward, function, gif_box, group, group_off, help, history,
 history_toggle_off, image, inbox, info, inventory_2, keep, key, keyboard, keyboard_arrow_down,
 keyboard_double_arrow_down, keyboard_return, light_mode,
 lightbulb, link, lock, logout, mail, manage_accounts, manage_search, mark_chat_read, mark_chat_unread, match_case,
 memory, menu, monitor, more_horiz, more_vert, movie, music_note, notifications, notifications_off,
  open_in_full, open_in_new, person, person_add, person_edit, person_off, photo_camera, picture_in_picture_alt, public, question_mark, refresh, remove_done,
  reply, restart_alt, restaurant, schedule, screen_rotation, search, select_check_box, send, sentiment_satisfied,
 settings, share, shield, shield_person, short_text, smartphone, sports_soccer, star, strikethrough_s, sync_alt, tag, task,
 text_select_start, thumb_up, timer, top_panel_open, topic, tune, unfold_less, unfold_more,
 videocam, visibility, visibility_off, waving_hand, zoom_in_map.

Files: app/src/main/res/drawable/ic_symbol_*_selected.xml, ic_symbol_*_filled.xml
Source: Material Symbols Rounded (https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/<name>/fill1/24px.svg, or wght600 in place of fill1)
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Paths unchanged. Filled: add_reaction, alarm, calendar_month, filter_alt, group, inbox, keep, pause,
  person, play_arrow, schedule, send, star.
  Weight 600: alternate_email, edit_note, format_align_left, menu, search, tag.
```

## Fonts
```text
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
Comment: Reduced by tools/generate-roboto.py to the characters, the width and the weights Zulix uses.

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

Files: app/src/main/res/drawable/ic_launcher_octopus_foreground.xml
       app/src/main/res/drawable/ic_launcher_octopus_monochrome.xml
Source: https://github.com/googlefonts/noto-emoji at tag v2017-05-18-cook-color-fix,
 svg/emoji_u1f419.svg
Copyright: 2014 Google Inc.
License: Apache-2.0 (Apache-2.0.txt)
Comment: The octopus app icons. Converted to Android vector drawables, scaled and centered. The second is
 one shape in one color, with the eyes, the ring around the mouth and the suckers cut out and the
 shadow beside the mouth left out.

Files: app/src/main/assets/emoji/twitter/*
Source: Twemoji 16.0.1, https://github.com/jdecked/twemoji
Copyright: 2014-2021 Twitter, Inc and other contributors
           2022-present Jason Sofonia & Justine De Caires and other contributors
License: CC-BY-4.0 (Twemoji-CC-BY-4.0.md)
Comment: Drawn at 160 px from the SVGs by tools/generate-bundled-emoji.py, reduced to at most 256
 colors and saved as WebP.
```

## Picture of the made-up person
```text
Files: app/src/main/res/drawable-nodpi/art_vandelay.webp
Source: a frame from the television series Seinfeld, where the name Art Vandelay comes from
Copyright: the owners of the series, all rights reserved
License: none. It's not covered by Zulix's Apache-2.0 license, and that license gives no right to use it.
Comment: Cropped to a square, scaled to 224 px and saved as WebP. It's only the profile picture of the made-up
 person in the message formatting examples. To remove it, delete the file and this entry, its lines in the
 summary above, index.txt, NOTICE and README.md, and set the person's avatarUrl in FormattingExamples.kt to null.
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

Files: core/src/main/resources/code/languages.txt
Source: Pygments 2.21.0, https://pygments.org, jsx-lexer 2.0.1, https://github.com/fcurella/jsx-lexer,
 and Zulip 13.5, tools/setup/lang.json
Copyright: 2006-2022 by the respective authors (Pygments)
           2017 Flavio Curella (jsx-lexer)
           2012-2015 Dropbox, Inc., 2015-2023 Kandra Labs, Inc., and contributors (Zulip)
License: BSD-2-Clause (Pygments-BSD-2-Clause.txt), Expat (MIT, jsx-lexer-MIT.txt) and
 Apache-2.0 (Apache-2.0.txt)
Comment: The names of the languages for code blocks, and how popular they are according to Zulip, made
 by tools/generate-code-languages.py.

Files: core/src/main/resources/links/top-level-domains.txt
Source: tlds 2026093003, https://github.com/kichik/tlds
Copyright: 2017 Amir Szekely
License: Expat (MIT, tlds-MIT.txt)
Comment: Made by tools/generate-top-level-domains.py, without a few that are mostly file name extensions, as
 in Zulip.

Files: core/src/main/kotlin/dev/ondt/zulix/core/content/KatexLayout.kt
Source: katex.css of KaTeX 0.17.0, https://katex.org
Copyright: 2013-2020 Khan Academy and other contributors
License: Expat (MIT, KaTeX-MIT.txt)
Comment: Lays out the server's KaTeX HTML by rules quoted from katex.css.

Files: core/src/main/kotlin/dev/ondt/zulix/core/content/LocalMarkdown.kt
Source: Zulip 13.5, web/third/marked/lib/marked.cjs, https://github.com/markedjs/marked
Copyright: 2011-2013 Christopher Jeffrey
License: Expat (MIT, marked-MIT.txt)
Comment: Regular expressions for blocks, in new code in Kotlin. What's in a line follows Zulip's
 zerver/lib/markdown.

Files: app/src/main/kotlin/dev/ondt/zulix/ui/components/CenteredLoadingIndicator.kt
Source: LoadingIndicator.kt of Compose Material 3 1.5.0,
 https://android.googlesource.com/platform/frameworks/support
Copyright: 2024 The Android Open Source Project
License: Apache-2.0 (Apache-2.0.txt)
Comment: Only the indeterminate indicator without a container. Changed so that shapes rotate around their
 centroid and a morph doesn't end with a jump.

Files: app/src/fdroid/kotlin/dev/ondt/zulix/push/Installations.kt, PlayServicesTokenSource.kt and
 PlayServicesReceiver.kt
Source: firebase-installations and firebase-messaging of the Firebase Android SDK,
 https://github.com/firebase/firebase-android-sdk
Copyright: Google LLC
License: Apache-2.0 (Apache-2.0.txt)
Comment: Only in the version for F-Droid. New code in Kotlin, with the form of the requests, the names of
 their fields and the way an installation's name is made taken from the library.

Files: app/src/fdroid/kotlin/dev/ondt/zulix/push/PlayServices.kt
Source: Embedded FCM distributor 3.1.0 by UnifiedPush, https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor
Copyright: the authors of UnifiedPush (the source names none)
License: Apache-2.0 (Apache-2.0.txt)
Comment: Only in the version for F-Droid. New code, with the form of the messages to Google Play services
 and their numbers taken from the library.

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

Two pictures by others appear in the README's screenshots:

```text
Files: docs/images/media-*.webp (the video with three marshmallows)
Source: "Habitable Zone Marshmallows Reel", https://svs.gsfc.nasa.gov/14800/, from the copy at
 https://commons.wikimedia.org/wiki/File:Astrophysics_Holiday_Vertical_Video_(SVS14800_-_toasted_marshmallows_cropped).webm
Copyright: none stated. Credit: NASA's Goddard Space Flight Center, Sara Mitchell
License: Wikimedia Commons lists it as public domain, as a work of NASA. NASA's media usage guidelines
 (https://www.nasa.gov/nasa-brand-center/images-and-media/) say that its content generally isn't
 subject to copyright in the United States, and ask to name NASA as the source.
Comment: Cropped and shortened. The screenshots show its first frame. NASA doesn't endorse Zulix.

Files: docs/images/conversation-*.webp and docs/images/menu-*.webp (the photo of burnt toast)
Source: "Two pieces of burnt toast", https://commons.wikimedia.org/wiki/File:Two_pieces_of_burnt_toast.jpg,
 first published at https://www.flickr.com/photos/sheeppurple/3512658421/
Copyright: Sheep purple
License: CC-BY-2.0 (https://creativecommons.org/licenses/by/2.0/)
Comment: Cropped and scaled down.
```
