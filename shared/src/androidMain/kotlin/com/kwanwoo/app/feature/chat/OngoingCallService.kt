package com.kwanwoo.app.feature.chat

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Rational
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.androidHost
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.UUID

private const val CHANNEL = "ongoing_calls"
private const val NOTIFICATION = 9341
private const val STOP_SHARE = "stop-share"
private const val END = "end"
private const val MUTE = "mute"
private const val UNMUTE = "unmute"
private const val TOKEN = "session"

// Application process owns the call. Keep only a weak reference to the current PiP window.
object AndroidCallHost {
    internal var active: AndroidCall? = null
    private var window = WeakReference<Activity>(null)
    @Volatile var visible = false
        private set

    fun started(activity: Activity) {
        window = WeakReference(activity)
        visible = true
        pictureChanged(activity, Build.VERSION.SDK_INT >= 26 && activity.isInPictureInPictureMode)
        update()
    }

    fun stopped(activity: Activity) {
        if (window.get() !== activity) return
        visible = false
        active?.updateCamera()
    }

    fun pictureChanged(activity: Activity, compact: Boolean) {
        if (window.get() !== activity) return
        androidHost(activity).calls.pictureInPicture = compact
        active?.updateCamera()
    }

    fun leaving(activity: Activity) {
        val call = active ?: return
        if (Build.VERSION.SDK_INT in 26..30 && call.canShowVideo && supportsPip(activity)) {
            runCatching { activity.enterPictureInPictureMode(call.pipParams(activity)) }
        }
    }

    private fun supportsPip(activity: Activity) =
        activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    internal fun canCapture(context: Context): Boolean {
        val displayOn = context.getSystemService(PowerManager::class.java).isInteractive
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        return visible && displayOn && !locked
    }

    internal fun update() {
        val activity = window.get() ?: return
        val call = active
        val enabled = call?.canShowVideo == true
        if (enabled) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 26 && supportsPip(activity)) {
            runCatching {
                val params = if (enabled) call.pipParams(activity) else {
                    val builder = PictureInPictureParams.Builder().setActions(emptyList())
                    if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(false)
                    builder.build()
                }
                activity.setPictureInPictureParams(params)
                if (call == null && activity.isInPictureInPictureMode) activity.moveTaskToBack(true)
            }
        }
    }
}

internal class AndroidCall(
    val context: Context, val video: Boolean, private val incoming: Boolean,
    private val event: (CallEvent) -> Unit, private val isListener: () -> Boolean,
    private val setMic: (Boolean) -> Unit,
    private val setCamera: (Boolean) -> Unit, val stopSharing: () -> Unit,
) {
    val token = UUID.randomUUID().toString()
    val title = callMediaLabel(video)
    val foreground = CompletableDeferred<Boolean>()
    var updateForeground: (() -> Unit)? = null
    var sharing = false
        private set

    fun projection(enabled: Boolean): Boolean {
        if (AndroidCallHost.active !== this) return false
        val update = updateForeground ?: return false
        sharing = enabled
        return try {
            update()
            true
        } catch (_: RuntimeException) {
            sharing = false
            refresh()
            false
        }
    }

    private var telecom: TelecomCall? = null
    private var connected = false
    private var muted = false
    private var systemMuted = false
    private var cameraWanted = video
    val canShowVideo get() = connected && video && AndroidCallHost.canCapture(context)
    val listenOnly get() = isListener()
    private val micOff get() = listenOnly || muted || systemMuted

    suspend fun start(): Boolean {
        AndroidCallHost.active = this
        val intent = Intent(context, OngoingCallService::class.java).putExtra(TOKEN, token)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (_: RuntimeException) {
            throw ApiException("통화 서비스를 시작하지 못했습니다. 앱을 열고 다시 시도해 주세요.")
        }
        if (withTimeoutOrNull(4500) { foreground.await() } != true) {
            throw ApiException("백그라운드 통화 서비스를 시작하지 못했습니다.")
        }
        if (Build.VERSION.SDK_INT >= 26 && (Build.VERSION.SDK_INT < 33 || context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELECOM))) {
            val platform = TelecomCall(context, video, incoming, ::hangup, { mute ->
                systemMuted = mute
                applyMute()
            }, event)
            telecom = platform
            if (platform.start()) return true
            platform.close()
            telecom = null
        }
        return false
    }

    fun connected() {
        if (AndroidCallHost.active !== this) return
        connected = true
        if (Build.VERSION.SDK_INT >= 26) telecom?.connected()
        refresh()
    }

    fun speaker(enabled: Boolean) = Build.VERSION.SDK_INT >= 26 && telecom?.speaker(enabled) == true

    fun outputs() = if (Build.VERSION.SDK_INT >= 26) telecom?.outputs().orEmpty() else emptyList()
    fun output(id: String) = Build.VERSION.SDK_INT >= 26 && telecom?.output(id) == true

    fun camera(enabled: Boolean) {
        cameraWanted = enabled
        updateCamera()
    }

    fun updateCamera() {
        if (video && !listenOnly) setCamera(cameraWanted && AndroidCallHost.canCapture(context))
    }

    fun mute(value: Boolean) {
        if (listenOnly) return
        muted = value
        if (!value && systemMuted) event(CallEvent.Warning("기기의 마이크 음소거를 먼저 해제해 주세요."))
        applyMute()
    }

    fun applyMute() {
        if (AndroidCallHost.active !== this) return
        setMic(!micOff)
        event(CallEvent.SystemMute(micOff))
        refresh()
    }

    fun inputsLost() {
        applyMute()
        runCatching { updateForeground?.invoke() }
    }

    fun hangup() {
        if (AndroidCallHost.active === this) androidHost(context).calls.end()
    }

    private fun refresh() {
        AndroidCallHost.update()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification()) }
    }

    fun close() {
        if (Build.VERSION.SDK_INT >= 26) telecom?.close()
        if (AndroidCallHost.active !== this) return
        updateForeground = null
        AndroidCallHost.active = null
        AndroidCallHost.update()
        context.stopService(Intent(context, OngoingCallService::class.java))
    }

    private fun command(action: String): PendingIntent {
        val intent = Intent(context, CallActionReceiver::class.java)
            .setAction(action).setData(android.net.Uri.parse("kwanwoo-call://action/$token"))
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private val muteTitle get() = if (micOff) "음소거 해제" else "음소거"
    private val muteIcon get() = if (micOff) android.R.drawable.ic_btn_speak_now else android.R.drawable.ic_lock_silent_mode
    private fun muteIntent() = command(if (micOff) UNMUTE else MUTE)

    fun notification(): Notification {
        val state = when {
            listenOnly -> " · 듣기만"
            micOff -> " · 음소거"
            else -> ""
        }
        val name = title + state + (if (sharing) " · 화면 공유 중" else "")
        val person = Person.Builder().setName(name).setImportant(true).build()
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_outgoing)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, command(END)))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentText(if (connected) "통화 중" else "연결 중")
            .setOnlyAlertOnce(true).setOngoing(true).setSilent(true)
        if (!listenOnly) builder.addAction(muteIcon, muteTitle, muteIntent())
        if (sharing) builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "공유 중지", command(STOP_SHARE))
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            builder.setContentIntent(PendingIntent.getActivity(context, NOTIFICATION, intent, PendingIntent.FLAG_IMMUTABLE))
        }
        return builder.build()
    }

    @RequiresApi(26)
    fun pipParams(activity: Activity): PictureInPictureParams {
        fun action(icon: Int, label: String, intent: PendingIntent) =
            RemoteAction(Icon.createWithResource(activity, icon), label, label, intent)
        val end = action(android.R.drawable.sym_call_missed, "통화 종료", command(END))
        val params = PictureInPictureParams.Builder().setAspectRatio(Rational(4, 3))
            .setActions(if (listenOnly) listOf(end) else listOf(action(muteIcon, muteTitle, muteIntent()), end))
        if (Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(true)
        return params.build()
    }
}

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val call = AndroidCallHost.active ?: return
        if (intent.data?.lastPathSegment != call.token) return
        when (intent.action) {
            END -> call.hangup()
            STOP_SHARE -> call.stopSharing()
            MUTE -> call.mute(true)
            UNMUTE -> call.mute(false)
        }
    }
}

class OngoingCallService : Service() {
    private var owner: AndroidCall? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) owner?.stopSharing?.invoke()
            owner?.updateCamera()
            AndroidCallHost.update()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "진행 중인 통화", NotificationManager.IMPORTANCE_LOW),
            )
        }
        ContextCompat.registerReceiver(this, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    // Projection permission is granted separately, after this call service has already started.
    private fun promote(call: AndroidCall) {
        var types = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL else 0
        if (Build.VERSION.SDK_INT >= 30 && !call.listenOnly) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (call.video) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        if (Build.VERSION.SDK_INT >= 29 && call.sharing) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        ServiceCompat.startForeground(this, NOTIFICATION, call.notification(), types)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val call = AndroidCallHost.active
        if (call == null || intent?.getStringExtra(TOKEN) != call.token) {
            if (call == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        owner = call
        try {
            promote(call)
            call.updateForeground = { promote(call) }
            if (wakeLock == null) {
                // Held only for this live call. Keep the signaling heartbeat running while locked.
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Kwanwoo:call").apply { acquire() }
            }
            call.foreground.complete(true)
        } catch (_: RuntimeException) {
            owner = null
            call.foreground.complete(false)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        owner?.updateForeground = null
        unregisterReceiver(screen)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        owner?.takeIf { it.foreground.isCompleted && AndroidCallHost.active === it }?.hangup()
        owner = null
        super.onDestroy()
    }
}
