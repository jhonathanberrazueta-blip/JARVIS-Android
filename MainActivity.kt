package com.example.jarvis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * J.A.R.V.I.S. para Android (Nativo en Kotlin)
 * - Escucha continua en segundo plano (funciona aunque estés en otras apps)
 * - Activación por palabra clave: "Jarvis"
 * - Botón para ACTIVAR / DESACTIVAR la escucha continua
 * - Selección automática de la voz en español más natural disponible
 */
class MainActivity : AppCompatActivity() {

    private lateinit var txtEstado: TextView
    private lateinit var txtHistorial: TextView
    private lateinit var btnHablar: Button
    private lateinit var btnEscuchaContinua: Button
    private lateinit var scrollHistorial: ScrollView

    private val REQUEST_PERMISSIONS = 101

    companion object {
        var onLogCallback: ((String, String) -> Unit)? = null
        var onEstadoCallback: ((String) -> Unit)? = null
        var onServiceStateCallback: ((Boolean) -> Unit)? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        construirInterfaz()

        onLogCallback = { etiqueta, mensaje -> agregarLog(etiqueta, mensaje) }
        onEstadoCallback = { estado -> runOnUiThread { txtEstado.text = estado } }
        onServiceStateCallback = { activo -> actualizarBotonEscucha(activo) }

        solicitarPermisos()
        actualizarBotonEscucha(JarvisVoiceService.isRunning)
    }

    private fun construirInterfaz() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF030712.toInt())
            setPadding(48, 72, 48, 52)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val titulo = TextView(this).apply {
            text = "J.A.R.V.I.S."
            textSize = 32f
            setTextColor(0xFF00F0FF.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }

        txtEstado = TextView(this).apply {
            text = if (JarvisVoiceService.isRunning) {
                "ESCUCHA CONTINUA ACTIVA • DI \"JARVIS\""
            } else {
                "EN LÍNEA • ESCUCHA CONTINUA DESACTIVADA"
            }
            textSize = 13f
            setTextColor(0xFF67E8F9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 28)
        }

        scrollHistorial = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setBackgroundColor(0xFF071526.toInt())
            setPadding(24, 24, 24, 24)
        }

        txtHistorial = TextView(this).apply {
            text = "[SISTEMA] J.A.R.V.I.S. listo.\nDi \"Jarvis\" seguido de tu orden cuando la escucha continua esté activa.\n"
            textSize = 15f
            setTextColor(0xFFE0F7FF.toInt())
            setLineSpacing(6f, 1.15f)
        }
        scrollHistorial.addView(txtHistorial)

        btnEscuchaContinua = Button(this).apply {
            textSize = 15f
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                140
            )
            params.topMargin = 28
            layoutParams = params
            setOnClickListener { alternarEscuchaContinua() }
        }

        btnHablar = Button(this).apply {
            text = "🎤  HABLAR AHORA"
            textSize = 15f
            setTextColor(0xFF030712.toInt())
            setBackgroundColor(0xFF00F0FF.toInt())
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                140
            )
            params.topMargin = 20
            layoutParams = params
            setOnClickListener {
                if (!JarvisVoiceService.isRunning) {
                    iniciarServicioEscucha()
                }
                val intent = Intent(this@MainActivity, JarvisVoiceService::class.java).apply {
                    action = JarvisVoiceService.ACTION_FORCE_LISTEN
                }
                startService(intent)
            }
        }

        layout.addView(titulo)
        layout.addView(txtEstado)
        layout.addView(scrollHistorial)
        layout.addView(btnEscuchaContinua)
        layout.addView(btnHablar)
        setContentView(layout)
    }

    private fun actualizarBotonEscucha(activo: Boolean) {
        runOnUiThread {
            if (activo) {
                btnEscuchaContinua.text = "🛑  DESACTIVAR ESCUCHA CONTINUA"
                btnEscuchaContinua.setTextColor(0xFFFFFFFF.toInt())
                btnEscuchaContinua.setBackgroundColor(0xFFDC2626.toInt())
                txtEstado.text = "ESCUCHA ACTIVA EN SEGUNDO PLANO • DI \"JARVIS\""
            } else {
                btnEscuchaContinua.text = "🟢  ACTIVAR ESCUCHA CONTINUA (\"JARVIS\")"
                btnEscuchaContinua.setTextColor(0xFF030712.toInt())
                btnEscuchaContinua.setBackgroundColor(0xFF10B981.toInt())
                txtEstado.text = "EN LÍNEA • ESCUCHA CONTINUA DESACTIVADA"
            }
        }
    }

    private fun alternarEscuchaContinua() {
        if (JarvisVoiceService.isRunning) {
            val stopIntent = Intent(this, JarvisVoiceService::class.java).apply {
                action = JarvisVoiceService.ACTION_STOP
            }
            startService(stopIntent)
            agregarLog("[SISTEMA]", "Escucha continua desactivada.")
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                solicitarPermisos()
                return
            }
            iniciarServicioEscucha()
        }
    }

    private fun iniciarServicioEscucha() {
        val intent = Intent(this, JarvisVoiceService::class.java).apply {
            action = JarvisVoiceService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        agregarLog("[SISTEMA]", "Escucha continua activada. Puedes salir de la app y decir \"Jarvis\".")
    }

    private fun solicitarPermisos() {
        val permisos = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permisos.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val faltantes = permisos.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (faltantes.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, faltantes.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    private fun agregarLog(etiqueta: String, mensaje: String) {
        runOnUiThread {
            txtHistorial.append("\n$etiqueta: $mensaje\n")
            scrollHistorial.post { scrollHistorial.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    override fun onDestroy() {
        onLogCallback = null
        onEstadoCallback = null
        onServiceStateCallback = null
        super.onDestroy()
    }
}

/**
 * Servicio en primer plano (Foreground Service) que mantiene a J.A.R.V.I.S.
 * escuchando "Jarvis" incluso cuando usas otras aplicaciones.
 */
class JarvisVoiceService : Service(), TextToSpeech.OnInitListener {

    private val groqApiKey = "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"
    private var activeModel = "llama-3.1-8b-instant"

    private lateinit var tts: TextToSpeech
    private var speechRecognizer: SpeechRecognizer? = null
    private lateinit var audioManager: AudioManager
    private lateinit var cameraManager: CameraManager
    private var cameraId: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private var isListening = false
    private var isSpeaking = false
    private var esperaComandoSinWakeWord = false
    private var debeReiniciar = true

    companion object {
        const val CHANNEL_ID = "jarvis_voice_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.jarvis.ACTION_START"
        const val ACTION_STOP = "com.example.jarvis.ACTION_STOP"
        const val ACTION_FORCE_LISTEN = "com.example.jarvis.ACTION_FORCE_LISTEN"
        var isRunning = false
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        debeReiniciar = true

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            cameraId = cameraManager.cameraIdList.firstOrNull()
        } catch (_: Exception) {}

        crearCanalNotificacion()
        startForeground(NOTIFICATION_ID, crearNotificacion("Escuchando en segundo plano • Di \"Jarvis\""))

        tts = TextToSpeech(this, this)
        configurarReconocimientoVoz()
        detectarModeloGroq()

        MainActivity.onServiceStateCallback?.invoke(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                debeReiniciar = false
                detenerServicio()
                return START_NOT_STICKY
            }
            ACTION_FORCE_LISTEN -> {
                esperaComandoSinWakeWord = true
                tts.stop()
                isSpeaking = false
                reiniciarEscucha(150)
            }
            else -> {
                debeReiniciar = true
                reiniciarEscucha(400)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun crearCanalNotificacion() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "J.A.R.V.I.S. Escucha Continua",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun crearNotificacion(texto: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, JarvisVoiceService::class.java).apply { action = ACTION_STOP }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("J.A.R.V.I.S. Activo")
            .setContentText(texto)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingOpen)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Desactivar", pendingStop)
            .setOngoing(true)
            .build()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            configurarVozNatural()
            hablar("Escucha continua activada. Diga Jarvis cuando me necesite, señor.")
        }
    }

    private fun configurarVozNatural() {
        val spanishLocale = Locale("es", "ES")
        tts.language = spanishLocale

        // Seleccionar automáticamente la voz en español de mayor calidad (neural/network/natural)
        try {
            val voces = tts.voices ?: return
            val vocesEs = voces.filter { it.locale.language.equals("es", ignoreCase = true) }

            val mejorVoz: Voice? = vocesEs
                .sortedWith(
                    compareByDescending<Voice> { it.quality }
                        .thenByDescending { it.name.contains("neural", true) || it.name.contains("natural", true) || it.name.contains("wavenet", true) }
                        .thenByDescending { !it.isNetworkConnectionRequired }
                        .thenByDescending { it.name.contains("es-es", true) || it.name.contains("es-mx", true) || it.name.contains("es-us", true) }
                )
                .firstOrNull()

            if (mejorVoz != null) {
                tts.voice = mejorVoz
                MainActivity.onLogCallback?.invoke("[VOZ]", "Voz natural seleccionada: ${mejorVoz.name}")
            }
        } catch (_: Exception) {}

        // Ajuste de tono y velocidad para que suene más fluido y natural
        tts.setPitch(0.95f)
        tts.setSpeechRate(0.98f)
    }

    private fun hablar(texto: String) {
        isSpeaking = true
        MainActivity.onLogCallback?.invoke("[J.A.R.V.I.S.]", texto)
        MainActivity.onEstadoCallback?.invoke("J.A.R.V.I.S. RESPONDIENDO...")

        handler.post {
            try { speechRecognizer?.stopListening() } catch (_: Exception) {}
        }

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "jarvis_tts")
        }
        tts.speak(texto, TextToSpeech.QUEUE_FLUSH, params, "jarvis_tts")

        // Estimación segura para reactivar la escucha tras hablar
        val duracionMs = (texto.length * 65L).coerceIn(1500L, 12000L)
        handler.postDelayed({
            isSpeaking = false
            if (debeReiniciar) {
                MainActivity.onEstadoCallback?.invoke("ESCUCHA ACTIVA EN SEGUNDO PLANO • DI \"JARVIS\"")
                reiniciarEscucha(250)
            }
        }, duracionMs)
    }

    private fun configurarReconocimientoVoz() {
        handler.post {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    isListening = false
                }

                override fun onError(error: Int) {
                    isListening = false
                    if (debeReiniciar && !isSpeaking) {
                        reiniciarEscucha(450)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val texto = matches?.firstOrNull()?.trim().orEmpty()

                    if (texto.isNotBlank() && !isSpeaking) {
                        val lower = texto.lowercase(Locale.ROOT)
                        val tieneWakeWord = lower.contains("jarvis") || lower.contains("yarvis") || lower.contains("harvis")

                        if (tieneWakeWord || esperaComandoSinWakeWord) {
                            esperaComandoSinWakeWord = false
                            val comandoLimpio = lower
                                .replace("hola jarvis", "")
                                .replace("jarvis", "")
                                .replace("yarvis", "")
                                .replace("harvis", "")
                                .trim()

                            MainActivity.onLogCallback?.invoke("[TÚ]", texto)

                            if (comandoLimpio.isBlank()) {
                                esperaComandoSinWakeWord = true
                                hablar("A sus órdenes, señor. ¿Qué necesita?")
                                return
                            } else {
                                procesarComando(comandoLimpio)
                                return
                            }
                        }
                    }

                    if (debeReiniciar && !isSpeaking) {
                        reiniciarEscucha(300)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun reiniciarEscucha(delayMs: Long) {
        handler.postDelayed({
            if (!debeReiniciar || isSpeaking || isListening) return@postDelayed
            try {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {}
        }, delayMs)
    }

    private fun procesarComando(cmd: String) {
        // Desactivar escucha continua por voz
        if (cmd.contains("desactiva la escucha") || cmd.contains("apaga el micrófono") || cmd.contains("deja de escuchar")) {
            debeReiniciar = false
            hablar("Escucha continua desactivada. Que tenga un excelente día, señor.")
            handler.postDelayed({ detenerServicio() }, 2500)
            return
        }

        // Control de volumen
        if (cmd.contains("volumen") || cmd.contains("sonido") || cmd.contains("audio")) {
            when {
                cmd.contains("100") || cmd.contains("máximo") || cmd.contains("maximo") || cmd.contains("todo") -> {
                    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
                    hablar("Volumen al máximo, señor.")
                    return
                }
                cmd.contains("sub") || cmd.contains("alz") || cmd.contains("aument") || cmd.contains("más") -> {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    hablar("Volumen aumentado, señor.")
                    return
                }
                cmd.contains("baj") || cmd.contains("reduc") || cmd.contains("menos") -> {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    hablar("Volumen reducido, señor.")
                    return
                }
                cmd.contains("silenc") || cmd.contains("mut") -> {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                    hablar("Audio silenciado, señor.")
                    return
                }
            }
        }

        // Linterna
        if (cmd.contains("linterna") || cmd.contains("luz") || cmd.contains("flash")) {
            val encender = !(cmd.contains("apag") || cmd.contains("desactiv"))
            alternarLinterna(encender)
            return
        }

        // Hora y fecha
        if (cmd.contains("hora")) {
            val hora = SimpleDateFormat("HH:mm", Locale("es", "ES")).format(Date())
            hablar("Son las $hora, señor.")
            return
        }
        if (cmd.contains("fecha") || cmd.contains("día es") || cmd.contains("dia es")) {
            val fecha = SimpleDateFormat("EEEE d 'de' MMMM", Locale("es", "ES")).format(Date())
            hablar("Hoy es $fecha, señor.")
            return
        }

        // Abrir apps y ajustes
        if (cmd.contains("youtube")) {
            abrirUrl("https://www.youtube.com")
            hablar("Abriendo YouTube, señor.")
            return
        }
        if (cmd.contains("google")) {
            abrirUrl("https://www.google.com")
            hablar("Abriendo Google, señor.")
            return
        }
        if (cmd.contains("whatsapp")) {
            val intent = packageManager.getLaunchIntentForPackage("com.whatsapp")?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent != null) {
                startActivity(intent)
                hablar("Abriendo WhatsApp, señor.")
            } else {
                hablar("No encontré WhatsApp instalado, señor.")
            }
            return
        }
        if (cmd.contains("configuración") || cmd.contains("configuracion") || cmd.contains("ajustes")) {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            hablar("Abriendo los ajustes del teléfono, señor.")
            return
        }

        consultarGroq(cmd)
    }

    private fun alternarLinterna(encender: Boolean) {
        try {
            val id = cameraId ?: return
            cameraManager.setTorchMode(id, encender)
            hablar(if (encender) "Linterna encendida, señor." else "Linterna apagada, señor.")
        } catch (_: Exception) {
            hablar("No pude controlar la linterna, señor.")
        }
    }

    private fun abrirUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun detectarModeloGroq() {
        thread {
            try {
                val url = URL("https://api.groq.com/openai/v1/models")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $groqApiKey")
                }
                if (conn.responseCode == 200) {
                    val respuesta = BufferedReader(InputStreamReader(conn.inputStream)).readText()
                    val data = JSONObject(respuesta).getJSONArray("data")
                    for (i in 0 until data.length()) {
                        val id = data.getJSONObject(i).getString("id")
                        if (!id.contains("whisper") && !id.contains("guard") && !id.contains("tts")) {
                            activeModel = id
                            break
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun consultarGroq(pregunta: String) {
        thread {
            try {
                val url = URL("https://api.groq.com/openai/v1/chat/completions")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $groqApiKey")
                    setRequestProperty("Content-Type", "application/json")
                }

                val messages = JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", "Eres J.A.R.V.I.S., el asistente de Tony Stark. Responde siempre en español, de forma natural, elegante, breve (máximo 2 oraciones cortas) y trata al usuario de 'señor'.")
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", pregunta)
                    })
                }

                val body = JSONObject().apply {
                    put("model", activeModel)
                    put("messages", messages)
                    put("temperature", 0.6)
                    put("max_tokens", 150)
                }

                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }

                val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                val jsonText = BufferedReader(InputStreamReader(stream)).readText()

                if (conn.responseCode in 200..299) {
                    val reply = JSONObject(jsonText)
                        .getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                        .trim()
                    hablar(reply)
                } else {
                    hablar("Hay una interferencia en la conexión con Groq, señor.")
                }
            } catch (_: Exception) {
                hablar("No hay conexión con Groq en este momento, señor.")
            }
        }
    }

    private fun detenerServicio() {
        debeReiniciar = false
        isRunning = false
        MainActivity.onServiceStateCallback?.invoke(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        debeReiniciar = false
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        try {
            tts.stop()
            tts.shutdown()
        } catch (_: Exception) {}
        MainActivity.onServiceStateCallback?.invoke(false)
        super.onDestroy()
    }
}
