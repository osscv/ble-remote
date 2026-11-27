package com.example.bleremote.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.bleremote.R
import com.example.bleremote.data.Prefs
import com.example.bleremote.ui.SettingsActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Progress of the model download, observed by Settings. */
object ModelDownloads {
    sealed interface State {
        data object Idle : State
        data class Running(val option: ModelOption, val downloaded: Long, val total: Long) : State
        data class Verifying(val option: ModelOption) : State
        data class Done(val option: ModelOption) : State
        data class Failed(val option: ModelOption, val message: String) : State
    }

    internal val mutable = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutable.asStateFlow()

    val isBusy: Boolean get() = state.value is State.Running || state.value is State.Verifying

    fun start(context: Context, option: ModelOption) {
        ContextCompat.startForegroundService(
            context,
            Intent(context, ModelDownloadService::class.java)
                .setAction(ModelDownloadService.ACTION_START)
                .putExtra(ModelDownloadService.EXTRA_ID, option.id),
        )
    }

    fun cancel(context: Context) {
        context.startService(Intent(context, ModelDownloadService::class.java).setAction(ModelDownloadService.ACTION_CANCEL))
    }

    /** Forgets a finished or failed result once it has been shown. */
    fun acknowledge() {
        if (!isBusy) mutable.value = State.Idle
    }
}

/**
 * Downloads a model from Hugging Face in the foreground (so it continues when the app is
 * left), resumes partial downloads, checks size and hash, and installs it. This is the
 * only place the app uses the network, and only when the user asks for it.
 */
class ModelDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var lastNotify = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val option = ModelCatalog.byId(intent.getStringExtra(EXTRA_ID))
                if (!goForeground(option) || option == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (job?.isActive != true) job = scope.launch { run(option) }
            }
            ACTION_CANCEL -> {
                job?.cancel()
                if (job == null) stopSelf()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 limits data-sync work; keep the partial file so it can resume later.
        job?.cancel(CancellationException(TIMEOUT))
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun run(option: ModelOption) {
        val prefs = Prefs(this)
        val part = File(noBackupFilesDir, PART_NAME)
        try {
            if (prefs.aiPartialId != option.id) part.delete()
            prefs.aiPartialId = option.id
            val needed = option.sizeBytes - part.length() + SPACE_MARGIN
            check(LocalAi.freeBytes(this@ModelDownloadService) > needed) {
                getString(R.string.ai_dl_no_space, (needed / 1_000_000).toInt())
            }
            val token = if (option.needsToken) prefs.hfToken?.takeIf { it.isNotBlank() } else null
            report(ModelDownloads.State.Running(option, part.length(), option.sizeBytes))
            download(option, token, part)

            report(ModelDownloads.State.Verifying(option))
            if (part.length() != option.sizeBytes) {
                part.delete()
                error(getString(R.string.ai_dl_bad_size))
            }
            option.sha256?.let { expected ->
                if (sha256(part) != expected) {
                    part.delete()
                    error(getString(R.string.ai_dl_bad_hash))
                }
            }
            val target = LocalAi.modelFile(this)
            target.delete()
            check(part.renameTo(target)) { getString(R.string.ai_dl_cannot_store) }
            prefs.aiPartialId = null
            try {
                LocalAi(this).use { it.verify() }
            } catch (e: Exception) {
                target.delete()
                throw IllegalStateException(getString(R.string.ai_dl_cannot_load, e.message ?: e.javaClass.simpleName))
            }
            prefs.aiModelName = option.title
            report(ModelDownloads.State.Done(option))
            notifyResult(getString(R.string.ai_dl_done_title), getString(R.string.ai_dl_done_text, option.title))
        } catch (e: CancellationException) {
            if (e.message != TIMEOUT) {
                part.delete()
                prefs.aiPartialId = null
            }
            ModelDownloads.mutable.value = ModelDownloads.State.Idle
            throw e
        } catch (e: Exception) {
            val message = e.message ?: getString(R.string.ai_dl_failed_generic)
            report(ModelDownloads.State.Failed(option, message))
            notifyResult(getString(R.string.ai_dl_failed_title), message)
        } finally {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Streams [option] into [part], resuming if it already holds data. */
    private suspend fun download(option: ModelOption, token: String?, part: File) {
        var url = URL(option.url)
        var redirects = 0
        var retriedRange = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val existing = part.length()
            if (existing == option.sizeBytes) return
            val conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty("User-Agent", "BLE-Remote")
            // The token is only for Hugging Face itself, never for the storage it redirects to.
            if (token != null && url.host == HF_HOST) conn.setRequestProperty("Authorization", "Bearer $token")
            if (existing > 0) conn.setRequestProperty("Range", "bytes=$existing-")
            try {
                when (val code = conn.responseCode) {
                    in 300..399 -> {
                        val location = conn.getHeaderField("Location") ?: error(getString(R.string.ai_dl_failed_generic))
                        url = URL(url, location)
                        check(++redirects <= MAX_REDIRECTS) { getString(R.string.ai_dl_failed_generic) }
                    }
                    HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL -> {
                        val append = code == HttpURLConnection.HTTP_PARTIAL
                        if (!append) part.delete()
                        val start = if (append) existing else 0L
                        conn.inputStream.use { input ->
                            FileOutputStream(part, append).use { output ->
                                val buffer = ByteArray(BUFFER_SIZE)
                                var done = start
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    output.write(buffer, 0, n)
                                    done += n
                                    report(ModelDownloads.State.Running(option, done, option.sizeBytes))
                                }
                            }
                        }
                        return
                    }
                    401, 403 -> error(
                        getString(if (token == null) R.string.ai_dl_needs_token else R.string.ai_dl_token_refused),
                    )
                    404 -> error(getString(R.string.ai_dl_not_found))
                    416 -> {
                        // The partial file does not match the server any more: start over once.
                        check(!retriedRange) { getString(R.string.ai_dl_failed_generic) }
                        retriedRange = true
                        part.delete()
                    }
                    else -> error(getString(R.string.ai_dl_http, code))
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun report(state: ModelDownloads.State) {
        ModelDownloads.mutable.value = state
        val now = SystemClock.elapsedRealtime()
        if (state is ModelDownloads.State.Running && now - lastNotify < NOTIFY_INTERVAL_MS) return
        lastNotify = now
        val option = when (state) {
            is ModelDownloads.State.Running -> state.option
            is ModelDownloads.State.Verifying -> state.option
            else -> return
        }
        getSystemService(NotificationManager::class.java).notify(ID, progressNotification(option, state))
    }

    private fun goForeground(option: ModelOption?): Boolean = try {
        createChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, ID, progressNotification(option, null), type)
        true
    } catch (e: Exception) {
        option?.let { ModelDownloads.mutable.value = ModelDownloads.State.Failed(it, e.message ?: "") }
        false
    }

    private fun progressNotification(option: ModelOption?, state: ModelDownloads.State?): Notification {
        val cancel = PendingIntent.getService(
            this,
            0,
            Intent(this, ModelDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.ai_dl_notification_title))
            .setContentText(option?.title.orEmpty())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openSettings())
            .addAction(0, getString(android.R.string.cancel), cancel)
        when (state) {
            is ModelDownloads.State.Running -> {
                val percent = if (state.total > 0) (state.downloaded * 100 / state.total).toInt() else 0
                builder.setProgress(100, percent, state.total <= 0)
                    .setSubText("$percent%")
            }
            is ModelDownloads.State.Verifying -> builder.setProgress(0, 0, true)
                .setContentText(getString(R.string.ai_dl_verifying))
            else -> builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun notifyResult(title: String, text: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openSettings())
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(RESULT_ID, notification)
        } catch (_: SecurityException) {
            // Notifications are off; Settings shows the result too.
        }
    }

    private fun openSettings(): PendingIntent = PendingIntent.getActivity(
        this,
        1,
        Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.ai_dl_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "com.example.bleremote.action.MODEL_DOWNLOAD"
        const val ACTION_CANCEL = "com.example.bleremote.action.MODEL_CANCEL"
        const val EXTRA_ID = "model_id"

        private const val CHANNEL_ID = "model_download"
        private const val ID = 2
        private const val RESULT_ID = 3
        private const val PART_NAME = "assistant-model.task.part"
        private const val HF_HOST = "huggingface.co"
        private const val MAX_REDIRECTS = 8
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val BUFFER_SIZE = 256 * 1024
        private const val NOTIFY_INTERVAL_MS = 1_000L
        private const val SPACE_MARGIN = 100L * 1024 * 1024
        private const val TIMEOUT = "timeout"
    }
}
