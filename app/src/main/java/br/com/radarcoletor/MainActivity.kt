package br.com.radarcoletor

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var diagnostics: TextView
    private var stateReceiverRegistered = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            val active = intent?.getBooleanExtra(CaptureService.EXTRA_ACTIVE, false) ?: false
            status.text = if (active) {
                "Coleta ativa. Encerre quando terminar."
            } else {
                "Pronto. Nenhuma coleta está ativa."
            }
            refreshDiagnostics()
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, CaptureService::class.java).apply {
                action = CaptureService.ACTION_START
                putExtra(CaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            status.text = "Iniciando coleta autorizada..."
        } else {
            status.text = "Captura não autorizada. Nenhuma coleta iniciada."
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { requestScreenCapture() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            text = "Pronto. Nenhuma coleta está ativa."
            textSize = 18f
            setPadding(24, 32, 24, 24)
        }
        val start = Button(this).apply {
            text = "INICIAR COLETA AUTORIZADA"
            setOnClickListener { requestPermissionsThenCapture() }
        }
        val stop = Button(this).apply {
            text = "ENCERRAR COLETA"
            setOnClickListener {
                status.text = "Encerrando coleta..."
                startService(Intent(this@MainActivity, CaptureService::class.java).apply {
                    action = CaptureService.ACTION_STOP
                })
            }
        }
        val note = TextView(this).apply {
            text = "Protótipo experimental. A captura só começa após sua autorização no Android. O app não salva imagens, texto OCR, GPS, endereços, valores de corridas, ganhos, saldos, dívidas, mensagens ou dados de passageiros. Registra apenas categoria aproximada da plataforma e horário, no armazenamento privado do aparelho. A classificação pode errar. Use somente em sessões autorizadas e encerre a captura ao terminar."
            textSize = 14f
            setPadding(24, 16, 24, 16)
        }
        diagnostics = TextView(this).apply {
            textSize = 14f
            setPadding(24, 20, 24, 20)
        }
        val refresh = Button(this).apply {
            text = "ATUALIZAR DIAGNÓSTICO"
            setOnClickListener { refreshDiagnostics() }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 30, 20, 20)
            addView(status)
            addView(start)
            addView(stop)
            addView(note)
            addView(refresh)
            addView(diagnostics)
        }
        setContentView(ScrollView(this).apply { addView(content) })
        refreshDiagnostics()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            IntentFilter(CaptureService.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        stateReceiverRegistered = true

        // The capture service may have started while this Activity was stopped
        // by Android's screen-sharing chooser. Ask for its current state now.
        startService(Intent(this, CaptureService::class.java).apply {
            action = CaptureService.ACTION_QUERY_STATE
        })
    }

    override fun onResume() {
        super.onResume()
        refreshDiagnostics()
    }

    override fun onStop() {
        if (stateReceiverRegistered) {
            unregisterReceiver(stateReceiver)
            stateReceiverRegistered = false
        }
        super.onStop()
    }

    private fun refreshDiagnostics() {
        if (!::diagnostics.isInitialized) return
        val file = File(filesDir, "radar_coleta.jsonl")
        if (!file.exists()) {
            diagnostics.text = "DIAGNÓSTICO LOCAL\nNenhum registro encontrado ainda."
            return
        }

        val events = file.readLines().mapNotNull { line ->
            runCatching { JSONObject(line) }.getOrNull()
        }
        val starts = events.count { it.optString("type") == "session_started" }
        val stops = events.count { it.optString("type") == "session_stopped" }
        val uber = events.count {
            it.optString("type") == "platform_screen_detected" && it.optString("platform") == "uber"
        }
        val ninetyNine = events.count {
            it.optString("type") == "platform_screen_detected" && it.optString("platform") == "99"
        }
        val recent = events.takeLast(8).asReversed().joinToString("\n") { event ->
            val at = event.optString("at").replace("T", " ").take(19)
            val label = when (event.optString("type")) {
                "session_started" -> "Coleta iniciada"
                "session_stopped" -> "Coleta encerrada"
                "platform_screen_detected" -> when (event.optString("platform")) {
                    "uber" -> "Categoria reconhecida: Uber"
                    "99" -> "Categoria reconhecida: 99"
                    else -> "Categoria não identificada"
                }
                else -> "Evento"
            }
            "$at — $label"
        }
        diagnostics.text = buildString {
            append("DIAGNÓSTICO LOCAL\n")
            append("Inícios de coleta: $starts\n")
            append("Encerramentos: $stops\n")
            append("Reconhecimentos Uber: $uber\n")
            append("Reconhecimentos 99: $ninetyNine\n")
            append("Total de eventos: ${events.size}\n\n")
            append("ÚLTIMOS REGISTROS\n")
            append(if (recent.isBlank()) "Nenhum evento." else recent)
            append("\n\nSomente categorias aproximadas e horários. Nenhuma imagem ou texto OCR é exibido.")
        }
    }

    private fun requestPermissionsThenCapture() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestScreenCapture()
        }
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }
}
