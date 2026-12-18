package dev.ondt.zulix.push

/**
 * Public identifiers for Zulip's push service, which delivers for every
 * self-hosted server. They only work as a set, so they come from upstream:
 * https://github.com/zulip/zulip-flutter, lib/firebase_options.dart for the
 * Firebase values and lib/model/push_device.dart for the bouncer key. If
 * notifications stop working, check there for new ones first.
 */
object PushConfig {
    const val FIREBASE_PROJECT_NUMBER = "835904834568"
    const val FIREBASE_PROJECT_ID = "zulip-android"
    const val FIREBASE_APP_ID = "1:835904834568:android:6ae61ae43a7c3410"
    const val FIREBASE_API_KEY = "AIzaSyC6kw5sqCYjxQl2Lbd_8MDmc1lu2EG0pY4"
    const val BOUNCER_PUBLIC_KEY = "mm4F/3WLqECY637NulC5j/ZeHkmpwmtlfIxwt8MfREM="
}
