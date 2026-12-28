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
    private val recentOffers = linkedMapOf<String, Long>()
    private var frames = 0
    private var offers = 0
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
                        Regex("\\b(uberx|comfort|exclusivo|tenho interesse|priority)\\b").containsMatchIn(text) -> "uber"
                        Regex("\\b(99|taxa99|prioritário|prioritario|pop nova|perfil premium|perfil essencial|solicitações)\\b").containsMatchIn(text) -> "99"
                        Regex("\\buber\\b").containsMatchIn(text) -> "uber"
                        else -> "unknown"
                    }
                    if (projection != null && platform in selectedPlatforms && platform != lastDetectedPlatform) {
                        lastDetectedPlatform = platform
                        saveEvent(JSONObject().put("type", "platform_screen_detected")
                            .put("platform", platform).put("at", now()))
                    }
                    if (projection != null && platform in selectedPlatforms) recordOffer(platform, text)
                    frames++
                    if (projection != null && frames % 30 == 0) saveEvent(JSONObject().put("type", "capture_health").put("at", now()).put("frames", frames).put("offers", offers))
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
        val money = Regex("r\\$\\s*(\\d{1,4}[,.]\\d{2})")
        val legs = Regex("(\\d+)\\s*min(?:utos?)?\\s*\\(?\\s*(\\d+(?:[,.]\\d+)?)\\s*(km|m)\\b")
        val anchors = money.findAll(text).filter { m ->
            val lineStart = text.lastIndexOf('\n', m.range.first - 1) + 1
            val prefix = text.substring(lineStart, m.range.first).trim()
            val tail = text.substring(m.range.last + 1).trimStart()
            prefix.isEmpty() && !tail.startsWith("/km")
        }.toList()
        for ((i, anchor) in anchors.withIndex()) {
            val finish = anchors.getOrNull(i + 1)?.range?.first ?: text.length
            val begin = if (i == 0) 0 else anchor.range.first
            val block = text.substring(begin, finish)
            val fare = anchor.groupValues[1].replace(',', '.').toDoubleOrNull() ?: continue
            val matches = legs.findAll(block).toList()
            if (matches.size != 2 || fare <= 0) continue
            val distances = matches.map { m -> m.groupValues[2].replace(',', '.').toDouble() / if (m.groupValues[3] == "m") 1000.0 else 1.0 }
            val minutes = matches.map { it.groupValues[1].toInt() }
            val km = distances.sum()
            val duration = minutes.sum()
            if (km <= 0 || duration <= 0) continue
            val mode = when {
                platform == "uber" && block.contains("exclusivo") -> "direct"
                platform == "uber" && block.contains("tenho interesse") -> "collective"
                platform == "99" && (block.contains("prioritário") || block.contains("prioritario")) -> "direct"
                platform == "99" && (text.contains("solicitações") || block.contains("escolher") || block.contains("taxa99")) -> "collective"
                else -> "unknown"
            }
            val elapsed = SystemClock.elapsedRealtime()
            val key = listOf(platform, fare, distances[1], minutes[1], block.substring(matches[0].range.last + 1, matches[1].range.first).trim().hashCode()).toString()
            recentOffers.entries.removeAll { elapsed - it.value > 90_000L }
            if (recentOffers.containsKey(key)) continue
            val event = JSONObject().put("type", "offer_candidate").put("schema_version", 3)
                .put("platform", platform).put("at", now()).put("fare_brl", fare)
                .put("offer_mode", mode).put("distance_candidates_km", JSONArray(distances))
                .put("duration_candidates_min", JSONArray(minutes))
                .put("total_candidate_km", km).put("total_candidate_min", duration)
                .put("estimated_brl_per_km", fare / km)
                .put("estimated_brl_per_hour", fare * 60 / duration)
                .put("confidence", "unverified_layout")
            Regex("(\\d+)\\s*parada").find(block)?.let { event.put("stops", it.groupValues[1].toInt()) }
            Regex("(\\d+[,.]\\d+)\\s*x|x\\s*(\\d+[,.]\\d+)").find(block)?.let {
                event.put("multiplier", it.groupValues.drop(1).first { v -> v.isNotEmpty() }.replace(',', '.').toDouble())
            }
            saveEvent(event)
            recentOffers[key] = elapsed
            offers++
        }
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
