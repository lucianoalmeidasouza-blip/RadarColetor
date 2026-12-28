package br.com.radarcoletor

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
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
    private lateinit var uberCheck: CheckBox
    private lateinit var ninetyNineCheck: CheckBox
    private var stateReceiverRegistered = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            val active = intent?.getBooleanExtra(CaptureService.EXTRA_ACTIVE, false) ?: false
            status.text = if (active) "Coleta ativa para os aplicativos selecionados." else "Pronto. Nenhuma coleta está ativa."
            refreshDiagnostics()
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val selected = selectedPlatforms()
            val serviceIntent = Intent(this, CaptureService::class.java).apply {
                action = CaptureService.ACTION_START
                putExtra(CaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, result.data)
                putStringArrayListExtra(CaptureService.EXTRA_SELECTED_PLATFORMS, ArrayList(selected))
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            status.text = "Iniciando coleta: ${selected.joinToString(" + ")}..."
        } else {
            status.text = "Captura não autorizada. Nenhuma coleta iniciada."
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { requestScreenCapture() }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/x-ndjson")
    ) { uri: Uri? -> if (uri != null) exportLog(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("radar_settings", MODE_PRIVATE)
        status = TextView(this).apply {
            text = "Pronto. Nenhuma coleta está ativa."
            textSize = 18f
            setPadding(24, 32, 24, 24)
        }
        val selectionTitle = TextView(this).apply {
            text = "APLICATIVOS PARA MONITORAR"
            textSize = 16f
            setPadding(24, 16, 24, 4)
        }
        uberCheck = CheckBox(this).apply {
            text = "Uber"
            isChecked = prefs.getBoolean("collect_uber", true)
        }
        ninetyNineCheck = CheckBox(this).apply {
            text = "99"
            isChecked = prefs.getBoolean("collect_99", true)
        }
        val saveSelection = Button(this).apply {
            text = "SALVAR SELEÇÃO"
            setOnClickListener {
                if (!uberCheck.isChecked && !ninetyNineCheck.isChecked) {
                    status.text = "Selecione pelo menos um aplicativo."
                } else {
                    prefs.edit()
                        .putBoolean("collect_uber", uberCheck.isChecked)
                        .putBoolean("collect_99", ninetyNineCheck.isChecked)
                        .apply()
                    status.text = "Seleção salva: ${selectedPlatforms().joinToString(" + ")}."
                }
            }
        }
        val start = Button(this).apply {
            text = "INICIAR COLETA AUTORIZADA"
            setOnClickListener {
                if (selectedPlatforms().isEmpty()) status.text = "Selecione Uber, 99 ou ambos."
                else requestPermissionsThenCapture()
            }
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
        val export = Button(this).apply {
            text = "EXPORTAR HISTÓRICO JSONL"
            setOnClickListener {
                val file = File(filesDir, "radar_coleta.jsonl")
                if (!file.exists() || file.length() == 0L) {
                    status.text = "Ainda não há registros para exportar."
                } else {
                    exportLauncher.launch("radar_coleta.jsonl")
                }
            }
        }
        val note = TextView(this).apply {
            text = "A coleta exige autorização explícita do Android. Marque Uber, 99 ou ambos; durante uma sessão, o app reconhece as categorias quando cada aplicativo aparece na tela. O Android não permite que esta captura MediaProjection leia simultaneamente duas telas independentes. O arquivo exportado contém eventos e métricas aproximadas das ofertas, sem endereços ou identificadores de passageiros; nenhuma imagem ou texto OCR bruto é salvo. A classificação pode errar. Encerre a captura ao terminar."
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
            addView(TextView(this@MainActivity).apply { text = "RADAR / COLETOR  0.4.2"; textSize = 26f; setPadding(24, 40, 24, 12) })
            addView(status)
            addView(selectionTitle)
            addView(uberCheck)
            addView(ninetyNineCheck)
            addView(saveSelection)
            addView(start)
            addView(stop)
            addView(export)
            addView(note)
            addView(refresh)
            addView(diagnostics)
        }
        content.setBackgroundColor(android.graphics.Color.rgb(12, 15, 19))
        for (i in 0 until content.childCount) {
            val view = content.getChildAt(i)
            if (view is TextView) view.setTextColor(android.graphics.Color.WHITE)
            if (view is Button && view !is CheckBox) {
                val shape = android.graphics.drawable.GradientDrawable()
                shape.cornerRadius = 18f
                shape.setColor(android.graphics.Color.rgb(34, 49, 64))
                view.background = shape
                val params = LinearLayout.LayoutParams(-1, -2)
                params.setMargins(0, 8, 0, 8)
                view.layoutParams = params
                view.setPadding(16, 20, 16, 20)
            }
        }
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        setContentView(ScrollView(this).apply { setBackgroundColor(android.graphics.Color.BLACK); addView(content) })
        refreshDiagnostics()
    }

    private fun selectedPlatforms(): List<String> = buildList {
        if (uberCheck.isChecked) add("uber")
        if (ninetyNineCheck.isChecked) add("99")
    }

    private fun exportLog(uri: Uri) {
        val source = File(filesDir, "radar_coleta.jsonl")
        if (!source.exists()) {
            status.text = "Arquivo local não encontrado."
            return
        }
        try {
            val copied = contentResolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Não foi possível abrir o destino escolhido.")
            val exportedBytes = contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            if (exportedBytes >= 0 && exportedBytes != source.length()) {
                throw IllegalStateException("A conferência do tamanho da cópia falhou.")
            }
            status.text = "Exportação concluída. ${source.length()} bytes copiados. O original foi preservado."
        } catch (e: Exception) {
            status.text = "Falha ao exportar: ${e.localizedMessage ?: "erro desconhecido"}. O original foi preservado."
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this, stateReceiver, IntentFilter(CaptureService.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        stateReceiverRegistered = true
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
        val events = file.readLines().mapNotNull { line -> runCatching { JSONObject(line) }.getOrNull() }
        val starts = events.count { it.optString("type") == "session_started" }
        val stops = events.count { it.optString("type") == "session_stopped" }
        val uber = events.count { it.optString("type") == "platform_screen_detected" && it.optString("platform") == "uber" }
        val ninetyNine = events.count { it.optString("type") == "platform_screen_detected" && it.optString("platform") == "99" }
        val offers = events.filter { it.optString("type") == "offer_candidate" }
        val offerSummary = listOf("uber", "99").joinToString("\n") { platform ->
            val group = offers.filter { it.optString("platform") == platform }
            "$platform: ${group.size} ofertas | diretas: ${group.count { it.optString("offer_mode") == "direct" }} | coletivas: ${group.count { it.optString("offer_mode") == "collective" }} | incertas: ${group.count { it.optString("offer_mode") == "unknown" }}"
        }
        val recent = events.takeLast(8).asReversed().joinToString("\n") { event ->
            val at = event.optString("at").replace("T", " ").take(19)
            val label = when (event.optString("type")) {
                "offer_candidate" -> "Oferta ${event.optString("platform")} — ${event.optString("offer_mode")}"
                "capture_health" -> "OCR: ${event.optInt("frames")} quadros"
                "session_started" -> "Coleta iniciada"
                "session_stopped" -> "Coleta encerrada"
                "platform_screen_detected" -> if (event.optString("platform") == "uber") "Categoria reconhecida: Uber" else "Categoria reconhecida: 99"
                else -> "Evento"
            }
            "$at — $label"
        }
        diagnostics.text = buildString {
            append("OFERTAS DETECTADAS (candidatas)\n$offerSummary\n\n")
            append("DIAGNÓSTICO LOCAL\nInícios: $starts\nEncerramentos: $stops\nReconhecimentos Uber: $uber\nReconhecimentos 99: $ninetyNine\nTotal de eventos: ${events.size}\n\nÚLTIMOS REGISTROS\n")
            append(if (recent.isBlank()) "Nenhum evento." else recent)
            append("\n\nMétricas experimentais, sujeitas a erros de OCR.")
        }
    }

    private fun requestPermissionsThenCapture() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        else requestScreenCapture()
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }
}
