// Registers this installation for lottery pushes and posts account-scoped win notifications.
// AI Citation [AI-53]
// OpenAI, Codex, US 01.03.01, 2026-11-28. See the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

private const val ACTION_LOTTERY_WIN = "com.example.zephyrcampsites.LOTTERY_WIN"
private const val WIN_CHANNEL_ID = "lottery_wins"
private const val DELIVERY_RETENTION_MS = 24 * 60 * 60 * 1000L
private const val TAG = "LotteryWinPush"

/**
 * Identifies the account and lottery addressed by a push tap.
 *
 * @property accountId Profile the push was delivered to.
 * @property lotteryId Draw whose reservation screen should open.
 */
internal data class LotteryWinDestination(val accountId: String, val lotteryId: String) {
    /** Builds an explicit intent whose identity is unique to this account and lottery. */
    fun toIntent(context: Context): Intent {
        return Intent(context, MainActivity::class.java)
            .setAction(ACTION_LOTTERY_WIN)
            .setData(
                Uri.Builder().scheme("zephyr").authority("lottery-win")
                    .appendPath(accountId).appendPath(lotteryId).build()
            )
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    companion object {
        /** Reads only a lottery win intent addressed to a single account and lottery. */
        fun fromIntent(intent: Intent): LotteryWinDestination? {
            val uri = intent.data ?: return null
            if (intent.action != ACTION_LOTTERY_WIN || uri.scheme != "zephyr" ||
                uri.authority != "lottery-win" || uri.pathSegments.size != 2
            ) {
                return null
            }
            return parse(uri.pathSegments[0], uri.pathSegments[1])
        }

        /** Rejects missing IDs and paths that cannot represent a lottery document. */
        fun parse(accountId: String?, lotteryId: String?): LotteryWinDestination? {
            if (accountId.isNullOrBlank() || lotteryId.isNullOrBlank() ||
                '/' in lotteryId || lotteryId == "." || lotteryId == ".." ||
                lotteryId.toByteArray().size > 1500
            ) {
                return null
            }
            return LotteryWinDestination(accountId, lotteryId)
        }
    }
}

/** Synchronizes the current account's FCM token through its authenticated callable. */
internal object LotteryWinPush {
    /** Records the saved app preference for messages already in flight. */
    fun updatePreference(context: Context, account: Account) {
        preferences(context).edit().putBoolean(account.id, account.notificationsEnabled).apply()
    }

    /** Returns whether the installation currently allows lottery win notifications. */
    fun canPost(context: Context, accountId: String): Boolean {
        if (!preferences(context).getBoolean(accountId, true) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED)
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Gets the current token or registers a new token reported by FCM. */
    // Admin SDK 13 uses registration tokens. FID targeting requires Admin SDK 14.
    @Suppress("DEPRECATION")
    fun register(context: Context, accountId: String, token: String? = null) {
        if (!canPost(context, accountId) || currentAccountId() != accountId) {
            return
        }
        if (token == null) {
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { register(context, accountId, it) }
                .addOnFailureListener { Log.w(TAG, "Could not obtain a notification token.") }
            return
        }
        FirebaseFunctions.getInstance().getHttpsCallable("registerLotteryPushToken")
            .call(mapOf("accountId" to accountId, "token" to token))
            .addOnFailureListener { Log.w(TAG, "Could not register this device for lottery pushes.") }
    }

    /** Resolves the active profile from the authenticated installation identity. */
    fun currentAccountId(): String? {
        return FirebaseAuth.getInstance().currentUser?.uid?.let { "auth_$it" }
    }

    /** Posts a win message addressed to the active, opted-in installation. */
    fun post(context: Context, data: Map<String, String>) {
        if (data["type"] != "lottery_win") {
            return
        }
        val destination = LotteryWinDestination.parse(
            data["accountId"], data["lotteryId"]
        ) ?: return
        val body = data["body"]?.takeIf { it.isNotBlank() } ?: return
        val deliveryId = data["deliveryId"]?.toLongOrNull() ?: return
        val expiresAt = data["expiresAt"]?.toLongOrNull() ?: return
        if (destination.accountId != currentAccountId() ||
            !canPost(context, destination.accountId)
        ) {
            return
        }

        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(WIN_CHANNEL_ID, "Lottery wins", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val tap = PendingIntent.getActivity(
            context, 0, destination.toIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, WIN_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("You won the lottery!")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        val tag = "${destination.accountId}:${destination.lotteryId}"
        if (recordDelivery(context, "$tag:$deliveryId", expiresAt)) {
            manager.notify(tag, 0, notification)
        }
    }

    // AI Citation [AI-53]
    // OpenAI, Codex, 2026-11-28. Persists push delivery IDs across dismissals.
    // See the US 01.03.01 entry in the team AI Documentation Google Doc.
    /**
     * Records the delivery before posting so even a process restart cannot re-show it.
     * Keeps the record until the server's retry window ends.
     */
    @Synchronized
    private fun recordDelivery(context: Context, deliveryKey: String, expiresAt: Long): Boolean {
        val now = System.currentTimeMillis()
        val deliveries = context.getSharedPreferences("lottery_win_deliveries", Context.MODE_PRIVATE)
        if (expiresAt <= now || deliveries.contains(deliveryKey)) {
            return false
        }
        val editor = deliveries.edit()
        for ((key, expiry) in deliveries.all) {
            if (expiry is Long && expiry <= now) {
                editor.remove(key)
            }
        }
        return editor.putLong(deliveryKey, now + DELIVERY_RETENTION_MS).commit()
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences("lottery_win_preferences", Context.MODE_PRIVATE)
}

/** Delivers a win push while Android is running the app in the foreground or background. */
class LotteryWinMessagingService : FirebaseMessagingService() {
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onNewToken(token: String) {
        val accountId = LotteryWinPush.currentAccountId() ?: return
        LotteryWinPush.register(applicationContext, accountId, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        LotteryWinPush.post(applicationContext, message.data)
    }
}
