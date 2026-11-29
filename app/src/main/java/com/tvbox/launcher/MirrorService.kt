package com.tvbox.launcher

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * ForegroundService (tipo mediaProjection) que mantém:
 *  - a captura de tela (ScreenCapturer)
 *  - o servidor HTTP/WebSocket na porta 8080 (MirrorWebServer)
 */
class MirrorService : Service(), MirrorWebServer.Listener {

    companion object {
        const val PORT = 8080
        const val ACTION_START = "com.tvbox.launcher.action.START_MIRROR"
        const val ACTION_STOP = "com.tvbox.launcher.action.STOP_MIRROR"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "tvbox_mirror"
        private const val NOTIFICATION_ID = 8080
        private const val TAG = "MirrorService"

        @Volatile
        var isRunning = false
            private set

        @Volatile
        var clientCount = 0
            private set

        @Volatile
        var lastError: String? = null
            private set

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, MirrorService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MirrorService::class.java))
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val commandExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var projection: MediaProjection? = null
    private var capturer: ScreenCapturer? = null
    private var server: MirrorWebServer? = null
    private lateinit var commandHandler: CommandHandler
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post { stopSelf() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        commandHandler = CommandHandler(this) { capturer }
        // Trava de paisagem global (overlay 0x0) enquanto o Modo TV estiver ativo.
        LandscapeLock.ensure(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(), foregroundType()
            )
        } catch (t: Throwable) {
            lastError = "Falha ao iniciar serviço em primeiro plano: ${t.message}"
            Log.e(TAG, lastError, t)
            stopSelf()
            return START_NOT_STICKY
        }

        if (projection == null) {
            val code = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
            val data = intent?.let {
                IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java)
            }
            if (data == null || !startProjection(code, data)) {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        if (server == null && !startServer()) {
            stopSelf()
            return START_NOT_STICKY
        }

        acquireLocks()
        lastError = null
        isRunning = true
        updateNotification()
        return START_NOT_STICKY
    }

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }

    private fun startProjection(code: Int, data: Intent): Boolean {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p: MediaProjection? = try {
            mpm.getMediaProjection(code, data)
        } catch (t: Throwable) {
            Log.e(TAG, "getMediaProjection falhou", t)
            null
        }
        if (p == null) {
            lastError = "MediaProjection indisponível"
            return false
        }
        p.registerCallback(projectionCallback, mainHandler)
        projection = p
        capturer = ScreenCapturer(
            this,
            p,
            hasClients = { server?.hasClients() == true },
            onFrame = { bytes -> server?.broadcast(bytes) }
        ).also { it.start() }
        return true
    }

    private fun startServer(): Boolean = try {
        server = MirrorWebServer(this, PORT, this).also { it.start(0, true) }
        Log.i(TAG, "Servidor iniciado na porta $PORT")
        true
    } catch (e: Exception) {
        lastError = "Não foi possível abrir a porta $PORT: ${e.message}"
        Log.e(TAG, lastError, e)
        server = null
        false
    }

    // ------------------------------------------------------ MirrorWebServer.Listener

    override fun onClientOpen(client: MirrorWebServer.Client) {
        clientCount = server?.clientCount ?: 0
        client.safeSend(commandHandler.info().put("type", "hello").toString())
        capturer?.lastJpeg?.let { client.safeSend(it) }
        mainHandler.post { updateNotification() }
    }

    override fun onClientClose(client: MirrorWebServer.Client) {
        clientCount = server?.clientCount ?: 0
        mainHandler.post { updateNotification() }
    }

    override fun onClientText(client: MirrorWebServer.Client, text: String) {
        // Reinicia o temporizador do protetor de tela (e o fecha) a cada comando remoto.
        RemoteActivityBus.onRemoteCommand(text)
        try {
            commandExecutor.execute {
                val reply = commandHandler.handle(text)
                if (reply != null) client.safeSend(reply.toString())
            }
        } catch (_: Exception) {
        }
    }

    override fun statusJson(): String {
        val ip = NetworkUtils.localIpv4(this)
        return JSONObject()
            .put("running", isRunning)
            .put("url", if (ip != null) "http://$ip:$PORT" else JSONObject.NULL)
            .put("clients", clientCount)
            .put("accessibility", RemoteControlAccessibilityService.instance != null)
            .put("info", commandHandler.info())
            .toString()
    }

    // ------------------------------------------------------ Notificação

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Espelhamento Web", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Servidor de espelhamento e controle remoto"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val ip = NetworkUtils.localIpv4(this)
        val url = if (ip != null) "http://$ip:$PORT" else "sem Wi-Fi"
        val openPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this, 1,
            Intent(this, MirrorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Espelhamento Web ativo")
            .setContentText("$url • $clientCount cliente(s)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPi)
            .addAction(0, "Parar", stopPi)
            .build()
    }

    private fun updateNotification() {
        if (!isRunning) return
        try {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------ Wake/Wi-Fi locks

    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TvBox:Mirror")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "TvBox:Mirror").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    override fun onDestroy() {
        isRunning = false
        clientCount = 0
        try {
            server?.stop()
        } catch (_: Exception) {
        }
        server = null
        capturer?.release()
        capturer = null
        projection?.let {
            try {
                it.unregisterCallback(projectionCallback)
                it.stop()
            } catch (_: Exception) {
            }
        }
        projection = null
        commandExecutor.shutdownNow()
        releaseLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
