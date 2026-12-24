package dev.ondt.zulix.push

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.ondt.zulix.R

/** Told once a shortcut is on the home screen ([MessageNotifications.requestPin]): Android's question only closes then. */
class PinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        Toast.makeText(context, R.string.added_to_home_screen, Toast.LENGTH_SHORT).show()

    companion object {
        fun pendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(context, 0, Intent(context, PinnedReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
    }
}
