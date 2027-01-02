package com.coupleledger.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.coupleledger.app.MainActivity
import com.coupleledger.app.R
import com.coupleledger.app.data.LocalCache
import com.coupleledger.app.data.SupabaseClient
import com.coupleledger.app.parser.NotificationParser
import com.coupleledger.app.ui.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BankNotificationService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var client: SupabaseClient

    override fun onCreate() {
        super.onCreate()
        client = SupabaseClient(LocalCache(applicationContext))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.joinToString("\n")
            .orEmpty()
        val msg = bigText.ifEmpty { text }.ifEmpty { textLines }

        if (!NotificationParser.shouldProcessNotification(pkg, title, msg)) {
            return
        }

        scope.launch {
            val isBrokerage = NotificationParser.isBrokerageNotification(pkg, title, msg)
            try {
                if (isBrokerage) {
                    client.ingestBrokerageNotification(pkg, title, msg)
                } else {
                    val res = client.ingestPushNotification(pkg, title, msg)
                    if (res.startsWith("SUCCESS_OPAQUE:")) {
                        val parts = res.removePrefix("SUCCESS_OPAQUE:").split("|")
                        val txId = parts.getOrNull(0).orEmpty()
                        val merchant = parts.getOrNull(1).orEmpty().ifBlank { "인터넷상거래" }
                        val amt = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                        if (txId.isNotEmpty() && amt > 0L) {
                            showOpaquePgMemoNotification(txId, merchant, amt)
                        }
                    }
                }
                // Opportunistically drain any offline-queued notifications once network is healthy
                runCatching { client.flushPendingNotifQueue() }
            } catch (e: Exception) {
                if (e.message?.contains("UNAUTHORIZED") != true) {
                    LocalCache(applicationContext).enqueuePendingNotif(pkg, title, msg, isBrokerage)
                }
            }
        }
    }

    private fun showOpaquePgMemoNotification(txId: String, merchant: String, amount: Long) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    CHANNEL_OPAQUE_PG,
                    "결제처 빠른 메모",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "인터넷상거래 등 알 수 없는 결제처가 들어올 때만 간단히 메모를 남기도록 안내합니다."
                }
                nm.createNotificationChannel(ch)
            }
            if (!NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) return
            val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_TX_ID, txId)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pi = PendingIntent.getActivity(
                applicationContext,
                txId.hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(applicationContext, CHANNEL_OPAQUE_PG)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("방금 결제한 ${Fmt.won(amount)} ($merchant)")
                .setContentText("어디서 쓰신 건가요? 탭해서 바로 기록하세요")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pi)
                .build()
            nm.notify(txId.hashCode(), notif)
        }
    }

    companion object {
        private const val CHANNEL_OPAQUE_PG = "opaque_pg_memo"

        fun isPermissionGranted(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            val cn = ComponentName(context, BankNotificationService::class.java).flattenToString()
            return flat.contains(cn)
        }
    }
}
