package br.com.radarcoletor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class CaptureService : Service() {
    companion object {
        const val ACTION_START = "br.com.radarcoletor.START"
        const val ACTION_STOP = "br.com.radarcoletor.STOP"
        const val ACTION_QUERY_STATE = "br.com.radarcoletor.QUERY_STATE"
        const val ACTION_STATE_CHANGED = "br.com.radarcoletor.STATE_CHANGED"
        const val EXTRA_ACTIVE = "captureActive"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        const val EXTRA_SELECTED_PLATFORMS = "selectedPlatforms"
        private const val CHANNEL = "radar_capture"
        private const val NOTIFICATION_ID = 410
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private val busy = AtomicBoolean(false)
    private var lastCaptureMs = 0L
    private var lastOfferKey = ""
    private var lastOfferMs = 0L
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var stopping = false
    private var lastDetectedPlatform: String? = null
    private var selectedPlatforms: Set<String> = setOf("uber", "99")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_QUERY_STATE -> {
                publishState(active = projection != null && virtualDisplay != null)
                if (projection == null) stopSelf(startId)
            }
            ACTION_STOP -> stopCollection()
            ACTION_START -> {
                if (projection != null) return START_NOT_STICKY
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data == null) {
                    publishState(active = false)
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                selectedPlatforms = intent.getStringArrayListExtra(EXTRA_SELECTED_PLATFORMS)
                    ?.filter { it == "uber" || it == "99" }?.toSet()
                    ?.takeIf { it.isNotEmpty() } ?: setOf("uber", "99")
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                beginCapture(code, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun beginCapture(resultCode: Int, data: Intent) {
        try {
            stopping = false
            lastDetectedPlatform = null
            worker = HandlerThread("RadarOCR").also { it.start() }
            handler = Handler(worker!!.looper)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            imageReader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastCaptureMs < 750L) image.close()
                else {
                    lastCaptureMs = nowMs
                    processImage(image)
                }
            }, handler)
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopCollection(fromProjectionCallback = true) }
            }, handler)
            virtualDisplay = projection?.createVirtualDisplay("RadarColetorDisplay",
                metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, handler)
            if (virtualDisplay == null) throw IllegalStateException("Não foi possível iniciar a captura da tela.")
            saveEvent(JSONObject().put("type", "session_started").put("at", now())
                .put("platforms_selected", JSONArray(selectedPlatforms.sorted())))
            publishState(active = true)
        } catch (_: Exception) {
            stopCollection()
        }
    }

    private fun processImage(image: Image) {
        if (!busy.compareAndSet(false, true)) {
            image.close()
            return
        }
        var bitmap: android.graphics.Bitmap? = null
        try {
            val frameBitmap = ImageUtils.imageToBitmap(image)
            bitmap = frameBitmap
            image.close()
            recognizer.process(InputImage.fromBitmap(frameBitmap, 0))
                .addOnSuccessListener { result ->
                    val text = result.text.lowercase(Locale.ROOT)
                    val platform = when {
                        text.contains("uber") -> "uber"
                        Regex("\\b99\\b").containsMatchIn(text) -> "99"
                        else -> "unknown"
                    }
                    if (projection != null && platform in selectedPlatforms && platform != lastDetectedPlatform) {
                        lastDetectedPlatform = platform
                        saveEvent(JSONObject().put("type", "platform_screen_detected")
                            .put("platform", platform).put("at", now()))
                    }
                    if (projection != null && platform in selectedPlatforms) recordOffer(platform, text)
                }
                .addOnCompleteListener {
                    frameBitmap.recycle()
                    busy.set(false)
                }
        } catch (_: Exception) {
            try { image.close() } catch (_: Exception) {}
            bitmap?.recycle()
            busy.set(false)
        }
    }

    private fun recordOffer(platform: String, text: String) {
        if (!Regex("\\b(aceitar|recusar|solicitação|nova corrida|nova viagem)\\b").containsMatchIn(text)) return
        val prices = Regex("r\\$\\s*(\\d{1,4},\\d{2})").findAll(text).mapNotNull { it.groupValues[1].replace(',', '.').toDoubleOrNull() }.toList()
        if (prices.size != 1 || prices[0] <= 0) return
        val distances = Regex("(\\d+(?:[,.]\\d+)?)\\s*km\\b").findAll(text).mapNotNull { it.groupValues[1].replace(',', '.').toDoubleOrNull() }.toList()
        val minutes = Regex("(\\d+)\\s*min\\b").findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        if (distances.size != 2 || minutes.size != 2) return
        val km = distances.sum()
        val duration = minutes.sum()
        if (km <= 0 || duration <= 0) return
        val key = listOf(platform, prices[0], distances, minutes).toString()
        val elapsed = SystemClock.elapsedRealtime()
        if (key == lastOfferKey && elapsed - lastOfferMs < 90_000L) return
        saveEvent(JSONObject().put("type", "offer_candidate").put("schema_version", 2)
            .put("platform", platform).put("at", now()).put("fare_brl", prices[0])
            .put("distance_candidates_km", JSONArray(distances)).put("duration_candidates_min", JSONArray(minutes))
            .put("total_candidate_km", km).put("total_candidate_min", duration)
            .put("estimated_brl_per_km", prices[0] / km)
            .put("estimated_brl_per_hour", prices[0] * 60 / duration)
            .put("confidence", "unverified_layout"))
        lastOfferKey = key
        lastOfferMs = elapsed
    }

    @Synchronized
    private fun saveEvent(event: JSONObject) {
        try { File(filesDir, "radar_coleta.jsonl").appendText(event.toString() + "\n") }
        catch (e: Exception) { android.util.Log.e("RadarCollect", "Falha na gravação local", e) }
    }

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date())

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Coleta do Radar", NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Radar Motorista está ativo")
            .setContentText("Captura autorizada: ${selectedPlatforms.joinToString(" + ")}. Encerre pelo aplicativo ou Android.")
            .setOngoing(true).build()
    }

    private fun stopCollection(fromProjectionCallback: Boolean = false) {
        if (stopping) return
        stopping = true
        if (projection != null) saveEvent(JSONObject().put("type", "session_stopped").put("at", now()))
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        val activeProjection = projection
        projection = null
        lastDetectedPlatform = null
        if (!fromProjectionCallback) try { activeProjection?.stop() } catch (_: Exception) {}
        worker?.quitSafely()
        worker = null
        handler = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        publishState(active = false)
        stopSelf()
    }

    private fun publishState(active: Boolean) {
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName).putExtra(EXTRA_ACTIVE, active))
    }

    override fun onDestroy() {
        if (!stopping) stopCollection()
        recognizer.close()
        super.onDestroy()
    }
}
