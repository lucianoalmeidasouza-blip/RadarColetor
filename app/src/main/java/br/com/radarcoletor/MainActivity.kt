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
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private var stateReceiverRegistered = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            val active = intent?.getBooleanExtra(CaptureService.EXTRA_ACTIVE, false) ?: false
            status.text = if (active) {
                "Coleta ativa. Encerre quando terminar."
            } else {
                "Pronto. Nenhuma coleta está ativa."
            }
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
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 30, 20, 20)
            addView(status)
            addView(start)
            addView(stop)
            addView(note)
        })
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

    override fun onStop() {
        if (stateReceiverRegistered) {
            unregisterReceiver(stateReceiver)
            stateReceiverRegistered = false
        }
        super.onStop()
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
