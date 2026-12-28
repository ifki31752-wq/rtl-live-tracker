package mv.rtltracker.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mv.rtltracker.BuildConfig
import mv.rtltracker.MainActivity
import mv.rtltracker.R
import mv.rtltracker.core.Community

/** Optional anonymous usage counts. Does nothing unless the rider has switched it on. */
class Analytics(context: Context) {
    private val prefs = context.getSharedPreferences("privacy", Context.MODE_PRIVATE)
    private val auth = AuthRepository(SessionStore(context))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sent = mutableSetOf<String>()

    val available get() = auth.configured
    val enabled get() = prefs.getBoolean("analytics", false)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("analytics", on).remove("crashed").apply()
    }

    /** At most once per event each time the app runs. */
    @Synchronized
    fun count(event: String) {
        if (!enabled || !auth.configured || event !in Community.EVENTS || !sent.add(event)) return
        scope.launch { runCatching { auth.countAnonymously(event, BuildConfig.VERSION_NAME) } }
    }

    /** Only the fact that a crash happened is kept, never the stack trace. */
    fun watchCrashes() {
        if (enabled && prefs.getBoolean("crashed", false)) {
            count("crash")
            prefs.edit().remove("crashed").apply()
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (enabled) prefs.edit().putBoolean("crashed", true).commit()
            previous?.uncaughtException(thread, error)
        }
    }
}

/** Local notifications raised by the running app. There is no push service. */
object Notifier {
    private const val CHANNEL = "stop-alerts"

    fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, text: String) {
        if (!allowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Stop alerts", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            1,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle("Bus nearby")
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}
