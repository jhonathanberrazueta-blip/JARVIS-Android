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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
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
 * - Interfaz holográfica animada con UN solo botón central (estilo Reactor Arc)
 * - Escucha continua en segundo plano sin el molesto sonido "bip" del micrófono
 * - Activación por palabra clave: "Jarvis"
 * - Selección automática de la voz en español más natural disponible
 */
class MainActivity : AppCompatActivity() {

    private lateinit var arcView: JarvisArcView
    private lateinit var txtEstado: TextView
    private lateinit var txtSubEstado: TextView

    private val REQUEST_PERMISSIONS = 101

    companion object {
        var onLogCallback: ((String, String) -> Unit)? = null
        var onEstadoCallback: ((String) -> Unit)? = null
        var onServiceStateCallback: ((Boolean) -> Unit)? = null
        var onRmsCallback: ((Float) -> Unit)? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        construirInterfaz()

        onLogCallback = { etiqueta, mensaje ->
            // Solo mostrar en subtítulo si es un error importante de conexión/modelo
            if (etiqueta.contains("ERROR", true) || etiqueta.contains("EXCEPCIÓN", true) || etiqueta.contains("GROQ 4", true)) {
                runOnUiThread {
                    txtSubEstado.text = "$etiqueta: $mensaje"
                    txtSubEstado.setTextColor(0xFFF87171.toInt())
                }
            }
        }
        onEstadoCallback = { estado ->
            runOnUiThread {
                txtEstado.text = estado
                arcView.setResponding(estado.contains("RESPONDIENDO", true))
            }
        }
        onServiceStateCallback = { activo -> actualizarEstadoVisual(activo) }
        onRmsCallback = { rms -> runOnUiThread { arcView.setAudioLevel(rms) } }

        solicitarPermisos()
        actualizarEstadoVisual(JarvisVoiceService.isRunning)
    }

    private fun construirInterfaz() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF020611.toInt())
            gravity = Gravity.CENTER
            setPadding(32, 64, 32, 64)
        }

        val arcContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        arcView = JarvisArcView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            setOnClickListener { alternarEscuchaContinua() }
        }
        arcContainer.addView(arcView)

        txtEstado = TextView(this).apply {
            text = if (JarvisVoiceService.isRunning) {
                "ESCUCHANDO • DI \"JARVIS\""
            } else {
                "TOCA EL NÚCLEO PARA ACTIVAR"
            }
            textSize = 14f
            letterSpacing = 0.14f
            setTextColor(0xFF67E8F9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 8)
        }

        txtSubEstado = TextView(this).apply {
            text = "SISTEMA EN LÍNEA"
            textSize = 11f
            letterSpacing = 0.12f
            setTextColor(0xFF334155.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        }

        root.addView(arcContainer)
        root.addView(txtEstado)
        root.addView(txtSubEstado)
        setContentView(root)
    }

    private fun actualizarEstadoVisual(activo: Boolean) {
        runOnUiThread {
            arcView.setActive(activo)
            if (activo) {
                txtEstado.text = "ESCUCHANDO • DI \"JARVIS\""
                txtEstado.setTextColor(0xFF00F0FF.toInt())
                txtSubEstado.text = "TOCA EL NÚCLEO PARA DESACTIVAR"
                txtSubEstado.setTextColor(0xFF38BDF8.toInt())
            } else {
                txtEstado.text = "EN ESPERA"
                txtEstado.setTextColor(0xFF64748B.toInt())
                txtSubEstado.text = "TOCA EL NÚCLEO PARA ACTIVAR"
                txtSubEstado.setTextColor(0xFF334155.toInt())
            }
        }
    }

    private fun alternarEscuchaContinua() {
        if (JarvisVoiceService.isRunning) {
            val stopIntent = Intent(this, JarvisVoiceService::class.java).apply {
                action = JarvisVoiceService.ACTION_STOP
            }
            startService(stopIntent)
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
    }

    private fun solicitarPermisos() {
        val permisos = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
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
        // Permiso especial para cambiar el brillo de la pantalla
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {}
        }
    }

    override fun onDestroy() {
        onLogCallback = null
        onEstadoCallback = null
        onServiceStateCallback = null
        onRmsCallback = null
        super.onDestroy()
    }
}

/**
 * Vista personalizada holográfica inspirada en el núcleo/HUD de J.A.R.V.I.S.
 * Funciona como el único botón central para activar/desactivar la app y
 * reacciona en tiempo real al nivel de voz del micrófono.
 */
class JarvisArcView(context: Context) : View(context) {

    private var isActive = false
    private var isResponding = false
    private var angleOuter = 0f
    private var angleMid = 0f
    private var angleInner = 0f
    private var pulsePhase = 0f
    private var audioLevel = 0f

    private val rect = RectF()
    private val paintRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paintTick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paintGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F7FF")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    fun setActive(active: Boolean) {
        isActive = active
        if (!active) {
            isResponding = false
            audioLevel = 0f
        }
        invalidate()
    }

    fun setResponding(responding: Boolean) {
        isResponding = responding
        invalidate()
    }

    fun setAudioLevel(rmsDb: Float) {
        // Normalizar RMS de Android (suele ir de -2 a 12)
        val norm = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
        audioLevel = audioLevel * 0.65f + norm * 0.35f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = (minOf(width, height) * 0.42f).coerceAtLeast(100f)

        val speedMult = when {
            isResponding -> 2.4f
            isActive -> 1.0f + audioLevel * 2.0f
            else -> 0.25f
        }

        angleOuter = (angleOuter + 0.45f * speedMult) % 360f
        angleMid = (angleMid - 0.7f * speedMult) % 360f
        angleInner = (angleInner + 1.15f * speedMult) % 360f
        pulsePhase = (pulsePhase + 0.06f * speedMult) % (2f * Math.PI.toFloat())

        val pulse = kotlin.math.sin(pulsePhase) * (if (isActive) 4f + audioLevel * 10f else 1.5f)
        val primaryColor = if (isActive) Color.parseColor("#00F0FF") else Color.parseColor("#1E3A5F")
        val secondaryColor = if (isActive) Color.parseColor("#38BDF8") else Color.parseColor("#0F233A")
        val alphaBase = if (isActive) 255 else 150

        // Resplandor radial suave de fondo
        paintFill.color = Color.argb(if (isActive) (28 + (audioLevel * 30).toInt()) else 12, 0, 240, 255)
        canvas.drawCircle(cx, cy, baseRadius * 0.92f + pulse, paintFill)

        // Anillo exterior fino
        paintRing.color = primaryColor
        paintRing.alpha = (alphaBase * 0.45f).toInt()
        paintRing.strokeWidth = 3f
        canvas.drawCircle(cx, cy, baseRadius, paintRing)

        // Arcos segmentados exteriores giratorios
        val rOuterArc = baseRadius * 0.92f
        rect.set(cx - rOuterArc, cy - rOuterArc, cx + rOuterArc, cy + rOuterArc)
        paintRing.color = primaryColor
        paintRing.alpha = alphaBase
        paintRing.strokeWidth = 10f
        for (i in 0 until 3) {
            canvas.drawArc(rect, angleOuter + i * 120f, 38f, false, paintRing)
        }

        // Anillo de marcas radiales (estilo radar HUD)
        val rTicksOuter = baseRadius * 0.80f
        val rTicksInner = baseRadius * 0.72f
        paintTick.color = secondaryColor
        paintTick.alpha = (alphaBase * 0.75f).toInt()
        paintTick.strokeWidth = 3f
        for (i in 0 until 48) {
            val deg = angleMid + i * 7.5f
            val rad = Math.toRadians(deg.toDouble())
            val cos = kotlin.math.cos(rad).toFloat()
            val sin = kotlin.math.sin(rad).toFloat()
            val inner = if (i % 4 == 0) rTicksInner - 8f else rTicksInner
            canvas.drawLine(cx + cos * inner, cy + sin * inner, cx + cos * rTicksOuter, cy + sin * rTicksOuter, paintTick)
        }

        // Anillo medio discontinuo giratorio
        val rMid = baseRadius * 0.62f + pulse * 0.4f
        rect.set(cx - rMid, cy - rMid, cx + rMid, cy + rMid)
        paintRing.color = secondaryColor
        paintRing.alpha = alphaBase
        paintRing.strokeWidth = 6f
        for (i in 0 until 4) {
            canvas.drawArc(rect, angleMid + i * 90f, 52f, false, paintRing)
        }

        // Anillo principal del núcleo con brillo
        val rCore = baseRadius * 0.46f + pulse * 0.6f
        paintGlow.color = primaryColor
        paintGlow.alpha = if (isActive) (70 + (audioLevel * 70).toInt()) else 25
        paintGlow.strokeWidth = 22f
        canvas.drawCircle(cx, cy, rCore, paintGlow)

        paintRing.color = primaryColor
        paintRing.alpha = alphaBase
        paintRing.strokeWidth = 8f
        canvas.drawCircle(cx, cy, rCore, paintRing)

        // Segmentos internos del núcleo
        val rInnerArc = baseRadius * 0.39f
        rect.set(cx - rInnerArc, cy - rInnerArc, cx + rInnerArc, cy + rInnerArc)
        paintRing.strokeWidth = 4f
        paintRing.alpha = (alphaBase * 0.85f).toInt()
        for (i in 0 until 2) {
            canvas.drawArc(rect, angleInner + i * 180f, 110f, false, paintRing)
        }

        // Fondo oscuro del núcleo central
        paintFill.color = Color.parseColor("#041124")
        canvas.drawCircle(cx, cy, rCore - 6f, paintFill)

        // Texto central J.A.R.V.I.S.
        paintText.textSize = baseRadius * 0.16f
        paintText.color = if (isActive) Color.parseColor("#E0F7FF") else Color.parseColor("#64748B")
        val yOffset = (paintText.descent() + paintText.ascent()) / 2f
        canvas.drawText("J.A.R.V.I.S.", cx, cy - yOffset, paintText)

        postInvalidateOnAnimation()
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
    private var originalNotificationVolume = -1
    private var originalSystemVolume = -1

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
                    // Restaurar volumen del sistema después de evitar el "bip"
                    handler.postDelayed({ restaurarSonidosSistema() }, 350)
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    MainActivity.onRmsCallback?.invoke(rmsdB)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    isListening = false
                }

                override fun onError(error: Int) {
                    isListening = false
                    restaurarSonidosSistema()
                    if (debeReiniciar && !isSpeaking) {
                        reiniciarEscucha(450)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    restaurarSonidosSistema()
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

    private fun silenciarBipMicrofono() {
        try {
            if (originalNotificationVolume == -1) {
                originalNotificationVolume = audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
            }
            if (originalSystemVolume == -1) {
                originalSystemVolume = audioManager.getStreamVolume(AudioManager.STREAM_SYSTEM)
            }
            audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0)
            audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, 0, 0)
        } catch (_: Exception) {}
    }

    private fun restaurarSonidosSistema() {
        try {
            if (originalNotificationVolume != -1) {
                audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, originalNotificationVolume, 0)
                originalNotificationVolume = -1
            }
            if (originalSystemVolume != -1) {
                audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, originalSystemVolume, 0)
                originalSystemVolume = -1
            }
        } catch (_: Exception) {}
    }

    private fun reiniciarEscucha(delayMs: Long) {
        handler.postDelayed({
            if (!debeReiniciar || isSpeaking || isListening) return@postDelayed
            try {
                silenciarBipMicrofono()
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                restaurarSonidosSistema()
            }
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

        // Control de brillo de pantalla
        if (cmd.contains("brillo") || cmd.contains("pantalla más brillante") || cmd.contains("pantalla mas brillante")) {
            ajustarBrillo(cmd)
            return
        }

        // Calendario
        if (cmd.contains("calendario") || cmd.contains("agenda") || cmd.contains("evento")) {
            try {
                val intent = Intent(Intent.ACTION_INSERT).apply {
                    data = android.provider.CalendarContract.Events.CONTENT_URI
                    putExtra(android.provider.CalendarContract.Events.TITLE, "Recordatorio de J.A.R.V.I.S.")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                hablar("Abriendo el calendario, señor.")
            } catch (_: Exception) {
                hablar("No pude abrir el calendario, señor.")
            }
            return
        }

        // Controles rápidos del teléfono (Wi-Fi, Bluetooth, Ajustes)
        if (cmd.contains("wifi") || cmd.contains("wi-fi")) {
            try {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                hablar("Abriendo configuración de Wi-Fi, señor.")
            } catch (_: Exception) {}
            return
        }
        if (cmd.contains("bluetooth")) {
            try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                hablar("Abriendo configuración de Bluetooth, señor.")
            } catch (_: Exception) {}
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

        // Abrir apps específicas o cualquier app instalada por nombre
        if (cmd.startsWith("abre ") || cmd.startsWith("abrir ") || cmd.startsWith("inicia ") || cmd.startsWith("pon ")) {
            val appName = cmd
                .replaceFirst("abre ", "")
                .replaceFirst("abrir ", "")
                .replaceFirst("inicia ", "")
                .replaceFirst("pon ", "")
                .trim()
            if (abrirAplicacionPorNombre(appName)) {
                return
            }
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

    private fun ajustarBrillo(cmd: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            hablar("Necesito permiso para modificar los ajustes del sistema y controlar el brillo, señor.")
            try {
                val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {}
            return
        }

        try {
            val resolver = contentResolver
            val actual = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 125)
            val nuevo = when {
                cmd.contains("máximo") || cmd.contains("maximo") || cmd.contains("100") || cmd.contains("todo") -> 255
                cmd.contains("mínimo") || cmd.contains("minimo") || cmd.contains("bajo del todo") -> 15
                cmd.contains("sub") || cmd.contains("aument") || cmd.contains("más") || cmd.contains("mas") -> (actual + 60).coerceAtMost(255)
                cmd.contains("baj") || cmd.contains("reduc") || cmd.contains("menos") -> (actual - 60).coerceAtLeast(15)
                else -> (actual + 50).coerceAtMost(255)
            }
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, nuevo)
            hablar("Brillo ajustado, señor.")
        } catch (_: Exception) {
            hablar("No pude modificar el brillo de la pantalla, señor.")
        }
    }

    private fun abrirAplicacionPorNombre(nombreBuscado: String): Boolean {
        if (nombreBuscado.isBlank()) return false
        try {
            val pm = packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            val match = apps.firstOrNull { app ->
                val label = pm.getApplicationLabel(app).toString().lowercase(Locale.ROOT)
                val launch = pm.getLaunchIntentForPackage(app.packageName)
                launch != null && (label.contains(nombreBuscado) || nombreBuscado.contains(label))
            }
            if (match != null) {
                val launchIntent = pm.getLaunchIntentForPackage(match.packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (launchIntent != null) {
                    val label = pm.getApplicationLabel(match).toString()
                    startActivity(launchIntent)
                    hablar("Abriendo $label, señor.")
                    return true
                }
            }
        } catch (_: Exception) {}
        return false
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
                    val ids = mutableListOf<String>()
                    for (i in 0 until data.length()) {
                        ids.add(data.getJSONObject(i).getString("id"))
                    }
                    // Priorizar modelos de chat confiables
                    val preferidos = listOf(
                        "llama-3.3-70b-versatile",
                        "llama-3.1-8b-instant",
                        "llama3-70b-8192",
                        "llama3-8b-8192",
                        "gemma2-9b-it"
                    )
                    val encontrado = preferidos.firstOrNull { it in ids }
                        ?: ids.firstOrNull { id ->
                            !id.contains("whisper", true) &&
                            !id.contains("guard", true) &&
                            !id.contains("tts", true) &&
                            !id.contains("embed", true) &&
                            !id.contains("vision", true) &&
                            !id.contains("orpheus", true)
                        }
                    if (encontrado != null) {
                        activeModel = encontrado
                        MainActivity.onLogCallback?.invoke("[GROQ]", "Modelo activo: $activeModel")
                    }
                } else {
                    MainActivity.onLogCallback?.invoke("[GROQ ERROR]", "No se pudieron listar modelos (HTTP ${conn.responseCode})")
                }
            } catch (e: Exception) {
                MainActivity.onLogCallback?.invoke("[GROQ ERROR]", "Fallo al detectar modelo: ${e.message}")
            }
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
                    MainActivity.onLogCallback?.invoke("[GROQ ${conn.responseCode}]", jsonText.take(200))
                    hablar("Hay una interferencia en la conexión con Groq, señor.")
                }
            } catch (e: Exception) {
                MainActivity.onLogCallback?.invoke("[GROQ EXCEPCIÓN]", e.message ?: "Error desconocido")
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
        restaurarSonidosSistema()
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
