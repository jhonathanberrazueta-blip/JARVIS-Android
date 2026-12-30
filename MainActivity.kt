package com.example.jarvis

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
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
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PERMISSIONS = 1001
        var onEstadoCallback: ((String) -> Unit)? = null
        var onErrorCallback: ((String) -> Unit)? = null
        var onServiceStateCallback: ((Boolean) -> Unit)? = null
        var onAudioLevelCallback: ((Float) -> Unit)? = null
        var onSpeakingCallback: ((Boolean) -> Unit)? = null
    }

    private lateinit var arcView: JarvisArcView
    private lateinit var tvEstado: TextView
    private lateinit var tvError: TextView
    private var serviceActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pantalla completa oscura estilo HUD
        window.statusBarColor = Color.parseColor("#020814")
        window.navigationBarColor = Color.parseColor("#020814")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#020814"))
            setPadding(40, 60, 40, 60)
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
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener {
                alternarJarvis()
            }
        }
        arcContainer.addView(arcView)

        tvEstado = TextView(this).apply {
            text = "TOCA EL NÚCLEO PARA ACTIVAR"
            textSize = 13f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor("#00F0FF"))
            gravity = Gravity.CENTER
            setPadding(16, 20, 16, 8)
        }

        tvError = TextView(this).apply {
            text = ""
            textSize = 11f
            setTextColor(Color.parseColor("#F87171"))
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(24, 8, 24, 8)
        }

        root.addView(arcContainer)
        root.addView(tvEstado)
        root.addView(tvError)
        setContentView(root)

        // Callbacks en tiempo real desde el servicio
        onEstadoCallback = { estado ->
            runOnUiThread {
                tvEstado.text = estado
            }
        }
        onErrorCallback = { err ->
            runOnUiThread {
                if (err.isBlank()) {
                    tvError.text = ""
                    tvError.visibility = View.GONE
                } else {
                    tvError.text = err
                    tvError.visibility = View.VISIBLE
                }
            }
        }
        onServiceStateCallback = { activo ->
            runOnUiThread {
                serviceActive = activo
                arcView.setActive(activo)
                tvEstado.text = if (activo) {
                    "ESCUCHA ACTIVA • DI \"JARVIS\""
                } else {
                    "EN ESPERA • TOCA PARA ACTIVAR"
                }
            }
        }
        onAudioLevelCallback = { rms ->
            runOnUiThread {
                arcView.setAudioLevel(rms)
            }
        }
        onSpeakingCallback = { speaking ->
            runOnUiThread {
                arcView.setSpeaking(speaking)
            }
        }

        solicitarPermisosBase()
        serviceActive = JarvisVoiceService.isRunning
        arcView.setActive(serviceActive)
    }

    override fun onDestroy() {
        onEstadoCallback = null
        onErrorCallback = null
        onServiceStateCallback = null
        onAudioLevelCallback = null
        onSpeakingCallback = null
        super.onDestroy()
    }

    private fun alternarJarvis() {
        if (!tienePermisoAudio()) {
            solicitarPermisosBase()
            return
        }
        if (serviceActive) {
            val stopIntent = Intent(this, JarvisVoiceService::class.java).apply {
                action = JarvisVoiceService.ACTION_STOP
            }
            startService(stopIntent)
            serviceActive = false
            arcView.setActive(false)
            tvEstado.text = "EN ESPERA • TOCA PARA ACTIVAR"
            tvError.visibility = View.GONE
        } else {
            val startIntent = Intent(this, JarvisVoiceService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(startIntent)
            } else {
                startService(startIntent)
            }
            serviceActive = true
            arcView.setActive(true)
            tvEstado.text = "ESCUCHA ACTIVA • DI \"JARVIS\""
            tvError.visibility = View.GONE
        }
    }

    private fun tienePermisoAudio(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun solicitarPermisosBase() {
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
            ActivityCompat.requestPermissions(this, faltantes.toTypedArray(), REQ_PERMISSIONS)
        }

        // Solicitar permiso de escritura de ajustes (para el brillo de pantalla)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {}
        }

        // Solicitar ignorar optimización de batería para que Android no detenga la escucha en segundo plano
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                }
            } catch (_: Exception) {}
        }

        // Solicitar permiso para la burbuja flotante sobre otras apps
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {}
        }
    }
}

/**
 * Vista personalizada HUD estilo Reactor Arc de J.A.R.V.I.S.
 */
class JarvisArcView(context: Context) : View(context) {

    private var angleOuter = 0f
    private var angleInner = 0f
    private var isActive = false
    private var isSpeaking = false
    private var audioLevel = 0f

    private val paintRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val paintGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val paintCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val paintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val oval = RectF()

    fun setActive(active: Boolean) {
        isActive = active
        invalidate()
    }

    fun setSpeaking(speaking: Boolean) {
        isSpeaking = speaking
        invalidate()
    }

    fun setAudioLevel(rms: Float) {
        val norm = (rms.coerceIn(0f, 12f) / 12f)
        audioLevel = audioLevel * 0.7f + norm * 0.3f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxR = min(width, height) * 0.42f
        if (maxR <= 0f) return

        val pulse = if (isActive) (audioLevel * 14f + if (isSpeaking) 8f else 0f) else 0f
        val cyan = if (isActive) Color.parseColor("#00F0FF") else Color.parseColor("#33556E")
        val cyanSoft = if (isActive) Color.parseColor("#4400F0FF") else Color.parseColor("#2233556E")

        // Anillo exterior fino
        paintRing.color = cyanSoft
        paintRing.strokeWidth = 3f
        canvas.drawCircle(cx, cy, maxR + pulse * 0.3f, paintRing)

        // Arcos exteriores giratorios
        oval.set(cx - maxR * 0.96f, cy - maxR * 0.96f, cx + maxR * 0.96f, cy + maxR * 0.96f)
        paintRing.color = cyan
        paintRing.strokeWidth = 8f
        canvas.drawArc(oval, angleOuter, 55f, false, paintRing)
        canvas.drawArc(oval, angleOuter + 120f, 45f, false, paintRing)
        canvas.drawArc(oval, angleOuter + 240f, 65f, false, paintRing)

        // Marcas radiales tipo radar
        val rTick1 = maxR * 0.80f
        val rTick2 = maxR * 0.86f
        paintRing.strokeWidth = 2.5f
        paintRing.color = if (isActive) Color.parseColor("#8800F0FF") else Color.parseColor("#4433556E")
        for (i in 0 until 48) {
            val rad = Math.toRadians((i * 7.5 + angleInner * 0.5))
            val x1 = cx + (rTick1 * cos(rad)).toFloat()
            val y1 = cy + (rTick1 * sin(rad)).toFloat()
            val x2 = cx + (rTick2 * cos(rad)).toFloat()
            val y2 = cy + (rTick2 * sin(rad)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, paintRing)
        }

        // Anillo medio con giro inverso
        val rMid = maxR * 0.70f + pulse * 0.25f
        oval.set(cx - rMid, cy - rMid, cx + rMid, cy + rMid)
        paintRing.strokeWidth = 6f
        paintRing.color = if (isActive) Color.parseColor("#AA00D4FF") else Color.parseColor("#5533556E")
        canvas.drawArc(oval, -angleInner, 95f, false, paintRing)
        canvas.drawArc(oval, -angleInner + 180f, 95f, false, paintRing)

        // Resplandor interior
        val rCore = maxR * 0.50f + pulse * 0.4f
        paintCore.color = if (isActive) Color.parseColor("#081E33") else Color.parseColor("#040E1A")
        canvas.drawCircle(cx, cy, rCore, paintCore)

        paintGlow.color = cyan
        paintGlow.strokeWidth = 9f
        canvas.drawCircle(cx, cy, rCore, paintGlow)

        // Texto central J.A.R.V.I.S.
        paintText.color = if (isActive) Color.parseColor("#E0F7FF") else Color.parseColor("#64748B")
        paintText.textSize = rCore * 0.30f
        paintText.letterSpacing = 0.14f
        val textY = cy - (paintText.descent() + paintText.ascent()) / 2f
        canvas.drawText("J.A.R.V.I.S.", cx, textY, paintText)

        // Animación continua
        val speed = if (isActive) {
            if (isSpeaking) 2.8f else 1.2f + audioLevel * 2.5f
        } else {
            0.25f
        }
        angleOuter = (angleOuter + speed) % 360f
        angleInner = (angleInner + speed * 1.4f) % 360f
        postInvalidateOnAnimation()
    }
}

/**
 * Servicio en segundo plano con escucha continua, silenciado de bip, burbuja flotante y Groq AI.
 */
class JarvisVoiceService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "jarvis_voice_channel"
        const val NOTIFICATION_ID = 777
        const val ACTION_STOP = "com.example.jarvis.ACTION_STOP"
        const val ACTION_FORCE_LISTEN = "com.example.jarvis.ACTION_FORCE_LISTEN"
        const val ACTION_TOGGLE_BUBBLE = "com.example.jarvis.ACTION_TOGGLE_BUBBLE"
        private const val GROQ_API_KEY = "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"
        var isRunning = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private lateinit var audioManager: AudioManager
    private lateinit var tts: TextToSpeech
    private var speechRecognizer: SpeechRecognizer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var activeGroqModel: String = "llama-3.1-8b-instant"

    private var isListening = false
    private var isSpeaking = false
    private var esperaComandoSinWakeWord = false
    private var debeReiniciar = true
    private var originalNotificationVolume = -1
    private var originalSystemVolume = -1

    private var windowManager: WindowManager? = null
    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleVisible = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Jarvis::VoiceWakeLock").apply {
            setReferenceCounted(false)
            try { acquire() } catch (_: Exception) {}
        }

        crearCanalNotificacion()
        startForeground(NOTIFICATION_ID, construirNotificacion())

        tts = TextToSpeech(this, this)
        configurarReconocimientoVoz()
        detectarModeloGroq()
        mostrarBurbujaFlotante()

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
            ACTION_TOGGLE_BUBBLE -> {
                if (bubbleVisible) ocultarBurbujaFlotante() else mostrarBurbujaFlotante()
            }
            else -> {
                debeReiniciar = true
                if (!bubbleVisible) mostrarBurbujaFlotante()
                reiniciarEscucha(400)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("es", "ES")
            tts.setPitch(0.9f)
            tts.setSpeechRate(1.05f)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    MainActivity.onSpeakingCallback?.invoke(true)
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    MainActivity.onSpeakingCallback?.invoke(false)
                    if (debeReiniciar) reiniciarEscucha(250)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    MainActivity.onSpeakingCallback?.invoke(false)
                    if (debeReiniciar) reiniciarEscucha(350)
                }
            })
            hablar("Todos los sistemas en línea, señor.")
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
            if (originalNotificationVolume >= 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, originalNotificationVolume, 0)
                originalNotificationVolume = -1
            }
            if (originalSystemVolume >= 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, originalSystemVolume, 0)
                originalSystemVolume = -1
            }
        } catch (_: Exception) {}
    }

    private fun configurarReconocimientoVoz() {
        handler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            isListening = true
                            MainActivity.onEstadoCallback?.invoke("ESCUCHA ACTIVA • DI \"JARVIS\"")
                        }

                        override fun onBeginningOfSpeech() {}

                        override fun onRmsChanged(rmsdB: Float) {
                            MainActivity.onAudioLevelCallback?.invoke(rmsdB)
                        }

                        override fun onBufferReceived(buffer: ByteArray?) {}

                        override fun onEndOfSpeech() {
                            isListening = false
                        }

                        override fun onError(error: Int) {
                            isListening = false
                            MainActivity.onAudioLevelCallback?.invoke(0f)
                            if (debeReiniciar && !isSpeaking) {
                                // Si hay error de audio o ocupado por otra app, recreamos el reconocedor
                                if (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                                    configurarReconocimientoVoz()
                                }
                                reiniciarEscucha(600)
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            isListening = false
                            MainActivity.onAudioLevelCallback?.invoke(0f)
                            val textos = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val frase = textos?.firstOrNull()?.trim().orEmpty()
                            if (frase.isNotEmpty()) {
                                procesarFraseEscuchada(frase)
                            } else if (debeReiniciar && !isSpeaking) {
                                reiniciarEscucha(300)
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
            } catch (_: Exception) {}
        }
    }

    private fun reiniciarEscucha(delayMs: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            if (!debeReiniciar || isSpeaking) return@postDelayed
            try {
                silenciarBipMicrofono()
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                configurarReconocimientoVoz()
                reiniciarEscucha(900)
            }
        }, delayMs)
    }

    private fun procesarFraseEscuchada(frase: String) {
        val lower = frase.lowercase(Locale.getDefault())
        if (esperaComandoSinWakeWord) {
            esperaComandoSinWakeWord = false
            ejecutarComando(lower, frase)
            return
        }
        if (lower.contains("jarvis") || lower.contains("yarvis") || lower.contains("llarvis")) {
            val limpio = lower
                .replace("oye jarvis", "")
                .replace("jarvis", "")
                .replace("yarvis", "")
                .replace("llarvis", "")
                .trim()
            if (limpio.isEmpty()) {
                esperaComandoSinWakeWord = true
                hablar("A su orden, señor.")
            } else {
                ejecutarComando(limpio, limpio)
            }
        } else {
            if (debeReiniciar && !isSpeaking) reiniciarEscucha(250)
        }
    }

    private fun ejecutarComando(cmd: String, original: String) {
        // Control multimedia
        if (cmd.contains("pausa") || cmd.contains("detén la música") || cmd.contains("deten la musica") || cmd.contains("reanuda") || cmd.contains("pon play")) {
            enviarTeclaMultimedia(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            hablar("Control de música ejecutado, señor.")
            return
        }
        if (cmd.contains("siguiente canción") || cmd.contains("siguiente cancion") || cmd.contains("cambia de canción") || cmd.contains("cambia de musica") || cmd.contains("cambia de música") || cmd.contains("pasa la canción")) {
            enviarTeclaMultimedia(KeyEvent.KEYCODE_MEDIA_NEXT)
            hablar("Siguiente canción, señor.")
            return
        }
        if (cmd.contains("canción anterior") || cmd.contains("cancion anterior") || cmd.contains("retrocede la canción")) {
            enviarTeclaMultimedia(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            hablar("Canción anterior, señor.")
            return
        }

        // Buscar o poner música en Spotify / YouTube
        if ((cmd.contains("spotify") || cmd.contains("youtube")) &&
            (cmd.contains("busca") || cmd.contains("pon") || cmd.contains("reproduce") || cmd.contains("música") || cmd.contains("musica") || cmd.contains("canción") || cmd.contains("cancion"))
        ) {
            val consulta = cmd
                .replace("busca", "")
                .replace("reproduce", "")
                .replace("pon", "")
                .replace("en spotify", "")
                .replace("en youtube", "")
                .replace("spotify", "")
                .replace("youtube", "")
                .replace("la canción", "")
                .replace("la cancion", "")
                .replace("música de", "")
                .replace("musica de", "")
                .trim()
            if (consulta.isNotBlank()) {
                if (cmd.contains("spotify")) {
                    buscarEnSpotify(consulta)
                } else {
                    buscarEnYouTube(consulta)
                }
                return
            }
        }

        // Ocultar o mostrar burbuja flotante
        if (cmd.contains("oculta la burbuja") || cmd.contains("esconde la burbuja") || cmd.contains("quita la burbuja")) {
            ocultarBurbujaFlotante()
            hablar("Burbuja ocultada, señor.")
            return
        }
        if (cmd.contains("muestra la burbuja") || cmd.contains("saca la burbuja") || cmd.contains("activa la burbuja")) {
            mostrarBurbujaFlotante()
            hablar("Burbuja activada, señor.")
            return
        }

        // Gestos de accesibilidad
        if (cmd.contains("desliza") || cmd.contains("desplaza") || cmd.contains("baja la pantalla") || cmd.contains("sube la pantalla")) {
            val acc = JarvisAccessibilityService.instance
            if (acc == null) {
                abrirAjustesAccesibilidad()
                hablar("Por favor active el interruptor de Jarvis en Accesibilidad una sola vez, señor.")
                return
            }
            when {
                cmd.contains("izquierda") -> { acc.swipeLeft(); hablar("Deslizando a la izquierda, señor.") }
                cmd.contains("derecha") -> { acc.swipeRight(); hablar("Deslizando a la derecha, señor.") }
                cmd.contains("arriba") || cmd.contains("sube") -> { acc.swipeUp(); hablar("Deslizando hacia arriba, señor.") }
                else -> { acc.swipeDown(); hablar("Deslizando hacia abajo, señor.") }
            }
            return
        }

        if (cmd.contains("pantalla principal") || cmd.contains("inicio") || cmd.contains("home")) {
            val acc = JarvisAccessibilityService.instance
            if (acc != null) {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                hablar("Pantalla principal, señor.")
            } else {
                startActivity(Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                hablar("Pantalla principal, señor.")
            }
            return
        }

        if (cmd.contains("aplicaciones en uso") || cmd.contains("recientes") || cmd.contains("apps abiertas")) {
            val acc = JarvisAccessibilityService.instance
            if (acc != null) {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                hablar("Mostrando aplicaciones en uso, señor.")
            } else {
                abrirAjustesAccesibilidad()
                hablar("Active Accesibilidad para mostrar las apps recientes, señor.")
            }
            return
        }

        if (cmd.contains("regresa") || cmd.contains("atrás") || cmd.contains("atras") || cmd.contains("volver")) {
            val acc = JarvisAccessibilityService.instance
            if (acc != null) {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                hablar("Volviendo atrás, señor.")
            } else {
                abrirAjustesAccesibilidad()
                hablar("Active Accesibilidad para usar el botón atrás, señor.")
            }
            return
        }

        if (cmd.contains("notificaciones")) {
            val acc = JarvisAccessibilityService.instance
            if (acc != null) {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                hablar("Mostrando notificaciones, señor.")
            } else {
                abrirAjustesAccesibilidad()
                hablar("Active Accesibilidad para abrir notificaciones, señor.")
            }
            return
        }

        // Control de volumen
        if (cmd.contains("volumen")) {
            if (cmd.contains("sub") || cmd.contains("aument") || cmd.contains("más") || cmd.contains("mas")) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                hablar("Volumen aumentado, señor.")
                return
            }
            if (cmd.contains("baj") || cmd.contains("reduc") || cmd.contains("menos")) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                hablar("Volumen reducido, señor.")
                return
            }
        }

        // Control de brillo de pantalla
        if (cmd.contains("brillo")) {
            ajustarBrillo(cmd)
            return
        }

        // Linterna
        if (cmd.contains("linterna") || cmd.contains("flash")) {
            toggleLinterna(!cmd.contains("apaga"))
            return
        }

        // Cámaras trasera y frontal
        if (cmd.contains("selfie") || cmd.contains("frontal") || cmd.contains("cámara delantera")) {
            abrirCamara(frontal = true)
            return
        }
        if (cmd.contains("foto") || cmd.contains("cámara") || cmd.contains("camara")) {
            abrirCamara(frontal = false)
            return
        }

        // Alarmas y temporizadores
        if (cmd.contains("alarma")) {
            crearAlarma(cmd)
            return
        }
        if (cmd.contains("temporizador") || cmd.contains("timer")) {
            crearTemporizador(cmd)
            return
        }

        // Calendario
        if (cmd.contains("calendario") || cmd.contains("evento")) {
            abrirCalendario()
            return
        }

        // WhatsApp
        if (cmd.contains("whatsapp") || cmd.contains("mensaje")) {
            enviarWhatsApp(cmd)
            return
        }

        // Batería
        if (cmd.contains("batería") || cmd.contains("bateria")) {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            hablar("Tiene un $pct por ciento de batería, señor.")
            return
        }

        // Abrir cualquier app instalada por nombre
        if (cmd.startsWith("abre ") || cmd.startsWith("abrir ")) {
            val appName = cmd.replaceFirst("abre ", "").replaceFirst("abrir ", "").trim()
            if (abrirAplicacionPorNombre(appName)) return
        }

        // Si no coincide con ningún comando local, consultar a Groq AI
        consultarGroq(original)
    }

    private fun enviarTeclaMultimedia(keyCode: Int) {
        try {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } catch (_: Exception) {}
    }

    private fun buscarEnSpotify(consulta: String) {
        try {
            val encoded = Uri.encode(consulta)
            val spotifyIntent = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$encoded")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (spotifyIntent.resolveActivity(packageManager) != null) {
                startActivity(spotifyIntent)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/search/$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
            hablar("Buscando $consulta en Spotify, señor.")
        } catch (_: Exception) {
            hablar("No pude buscar en Spotify, señor.")
        }
    }

    private fun buscarEnYouTube(consulta: String) {
        try {
            val encoded = Uri.encode(consulta)
            val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(ytIntent)
            hablar("Buscando $consulta en YouTube, señor.")
        } catch (_: Exception) {
            hablar("No pude buscar en YouTube, señor.")
        }
    }

    private fun ajustarBrillo(cmd: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            hablar("Por favor concede el permiso de modificar ajustes para el brillo, señor.")
            return
        }
        try {
            val actual = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val nuevo = when {
                cmd.contains("máximo") || cmd.contains("maximo") -> 255
                cmd.contains("mínimo") || cmd.contains("minimo") -> 15
                cmd.contains("sub") || cmd.contains("aument") || cmd.contains("más") || cmd.contains("mas") -> (actual + 55).coerceAtMost(255)
                else -> (actual - 55).coerceAtLeast(15)
            }
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, nuevo)
            hablar("Brillo ajustado, señor.")
        } catch (_: Exception) {
            hablar("No pude cambiar el brillo, señor.")
        }
    }

    private fun toggleLinterna(encender: Boolean) {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull() ?: return
            cm.setTorchMode(id, encender)
            hablar(if (encender) "Linterna encendida, señor." else "Linterna apagada, señor.")
        } catch (_: Exception) {
            hablar("No pude controlar la linterna, señor.")
        }
    }

    private fun abrirCamara(frontal: Boolean) {
        try {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (frontal) {
                    putExtra("android.intent.extras.CAMERA_FACING", 1)
                    putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                    putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
                } else {
                    putExtra("android.intent.extras.CAMERA_FACING", 0)
                }
            }
            startActivity(intent)
            hablar(if (frontal) "Abriendo cámara frontal, señor." else "Abriendo cámara trasera, señor.")
        } catch (_: Exception) {
            hablar("No pude abrir la cámara, señor.")
        }
    }

    private fun crearAlarma(cmd: String) {
        val nums = Regex("\\d+").findAll(cmd).map { it.value.toInt() }.toList()
        val hora = nums.getOrNull(0)?.coerceIn(0, 23) ?: 7
        val minuto = nums.getOrNull(1)?.coerceIn(0, 59) ?: 0
        try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hora)
                putExtra(AlarmClock.EXTRA_MINUTES, minuto)
                putExtra(AlarmClock.EXTRA_MESSAGE, "Alarma de J.A.R.V.I.S.")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            hablar("Configurando alarma a las $hora con $minuto, señor.")
        } catch (_: Exception) {
            hablar("No pude configurar la alarma, señor.")
        }
    }

    private fun crearTemporizador(cmd: String) {
        val num = Regex("\\d+").find(cmd)?.value?.toIntOrNull() ?: 1
        val segundos = if (cmd.contains("segundo")) num else num * 60
        try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, segundos)
                putExtra(AlarmClock.EXTRA_MESSAGE, "Temporizador de J.A.R.V.I.S.")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            hablar("Temporizador iniciado, señor.")
        } catch (_: Exception) {
            hablar("No pude iniciar el temporizador, señor.")
        }
    }

    private fun abrirCalendario() {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            hablar("Abriendo su calendario, señor.")
        } catch (_: Exception) {
            hablar("No pude abrir el calendario, señor.")
        }
    }

    private fun enviarWhatsApp(cmd: String) {
        val idx = cmd.indexOf("que diga ")
        val texto = if (idx >= 0) cmd.substring(idx + 9).trim() else ""
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage("com.whatsapp")
                putExtra(Intent.EXTRA_TEXT, texto)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            hablar("Abriendo WhatsApp, señor.")
        } catch (_: Exception) {
            abrirAplicacionPorNombre("whatsapp")
        }
    }

    private fun abrirAjustesAccesibilidad() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Exception) {}
    }

    private fun abrirAplicacionPorNombre(nombre: String): Boolean {
        return try {
            val pm = packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            val match = apps.firstOrNull { app ->
                val label = pm.getApplicationLabel(app).toString().lowercase(Locale.getDefault())
                label.contains(nombre)
            }
            if (match != null) {
                val launch = pm.getLaunchIntentForPackage(match.packageName)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(launch)
                    hablar("Abriendo ${pm.getApplicationLabel(match)}, señor.")
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun detectarModeloGroq() {
        executor.execute {
            try {
                val conn = (URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $GROQ_API_KEY")
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
                    val preferidos = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "gemma2-9b-it")
                    val ids = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        ids.add(arr.getJSONObject(i).optString("id"))
                    }
                    activeGroqModel = preferidos.firstOrNull { it in ids }
                        ?: ids.firstOrNull { !it.contains("whisper") && !it.contains("guard") }
                        ?: activeGroqModel
                }
                MainActivity.onErrorCallback?.invoke("")
            } catch (_: Exception) {
                // Reintento silencioso si hay microcorte de internet
            }
        }
    }

    private fun consultarGroq(pregunta: String) {
        executor.execute {
            try {
                val url = URL("https://api.groq.com/openai/v1/chat/completions")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Authorization", "Bearer $GROQ_API_KEY")
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 10000
                    readTimeout = 12000
                }
                val payload = JSONObject().apply {
                    put("model", activeGroqModel)
                    put("max_tokens", 140)
                    put("temperature", 0.6)
                    put("messages", JSONArray().apply {
                        put(JSONObject().apply {
                            put("role", "system")
                            put("content", "Eres J.A.R.V.I.S., responde siempre en español, breve y elegante (máximo 2 oraciones cortas), tratando al usuario de señor.")
                        })
                        put(JSONObject().apply {
                            put("role", "user")
                            put("content", pregunta)
                        })
                    })
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                val code = conn.responseCode
                if (code in 200..299) {
                    val res = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val msg = JSONObject(res)
                        .getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                        .trim()
                    MainActivity.onErrorCallback?.invoke("")
                    hablar(msg)
                } else {
                    hablar("Mis disculpas, señor. No pude procesar esa consulta en este momento.")
                }
            } catch (_: Exception) {
                hablar("Sin conexión en este momento, señor.")
            }
        }
    }

    private fun hablar(texto: String) {
        handler.post {
            try {
                restaurarSonidosSistema()
                tts.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "jarvis_${System.currentTimeMillis()}")
            } catch (_: Exception) {
                isSpeaking = false
                if (debeReiniciar) reiniciarEscucha(300)
            }
        }
    }

    private fun mostrarBurbujaFlotante() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) return
        if (bubbleVisible && bubbleView != null) return

        handler.post {
            try {
                windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val sizePx = (58 * resources.displayMetrics.density).toInt()
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }

                bubbleParams = WindowManager.LayoutParams(
                    sizePx,
                    sizePx,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 24
                    y = 260
                }

                val tv = TextView(this).apply {
                    text = "J"
                    textSize = 20f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    setTextColor(Color.parseColor("#E0F7FF"))
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#CC041124"))
                        setStroke(5, Color.parseColor("#00F0FF"))
                    }
                }

                var initialX = 0
                var initialY = 0
                var initialTouchX = 0f
                var initialTouchY = 0f
                var moved = false

                tv.setOnTouchListener { _, event ->
                    val p = bubbleParams ?: return@setOnTouchListener false
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            initialX = p.x
                            initialY = p.y
                            initialTouchX = event.rawX
                            initialTouchY = event.rawY
                            moved = false
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - initialTouchX).toInt()
                            val dy = (event.rawY - initialTouchY).toInt()
                            if (abs(dx) > 10 || abs(dy) > 10) {
                                moved = true
                                p.x = initialX + dx
                                p.y = initialY + dy
                                windowManager?.updateViewLayout(tv, p)
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!moved) {
                                debeReiniciar = !debeReiniciar
                                (tv.background as? GradientDrawable)?.setStroke(
                                    5,
                                    if (debeReiniciar) Color.parseColor("#00F0FF") else Color.parseColor("#64748B")
                                )
                                if (debeReiniciar) {
                                    MainActivity.onEstadoCallback?.invoke("ESCUCHA ACTIVA • DI \"JARVIS\"")
                                    reiniciarEscucha(200)
                                } else {
                                    try { speechRecognizer?.stopListening() } catch (_: Exception) {}
                                    MainActivity.onEstadoCallback?.invoke("EN ESPERA")
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }

                tv.setOnLongClickListener {
                    ocultarBurbujaFlotante()
                    true
                }

                bubbleView = tv
                windowManager?.addView(tv, bubbleParams)
                bubbleVisible = true
            } catch (_: Exception) {}
        }
    }

    private fun ocultarBurbujaFlotante() {
        handler.post {
            try {
                bubbleView?.let { windowManager?.removeView(it) }
            } catch (_: Exception) {}
            bubbleView = null
            bubbleVisible = false
        }
    }

    private fun crearCanalNotificacion() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "J.A.R.V.I.S. Voz en segundo plano",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun construirNotificacion(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("J.A.R.V.I.S. en línea")
            .setContentText("Escucha activa en segundo plano")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun detenerServicio() {
        debeReiniciar = false
        isRunning = false
        ocultarBurbujaFlotante()
        restaurarSonidosSistema()
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        try { tts.shutdown() } catch (_: Exception) {}
        try { wakeLock?.release() } catch (_: Exception) {}
        MainActivity.onServiceStateCallback?.invoke(false)
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        debeReiniciar = false
        isRunning = false
        ocultarBurbujaFlotante()
        restaurarSonidosSistema()
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        try { tts.shutdown() } catch (_: Exception) {}
        try { wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}

/**
 * Servicio de Accesibilidad para deslizar pantalla, inicio, recientes y atrás.
 */
class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        var instance: JarvisAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    fun swipeLeft() = dispatchSwipe(0.8f, 0.5f, 0.2f, 0.5f)
    fun swipeRight() = dispatchSwipe(0.2f, 0.5f, 0.8f, 0.5f)
    fun swipeUp() = dispatchSwipe(0.5f, 0.78f, 0.5f, 0.22f)
    fun swipeDown() = dispatchSwipe(0.5f, 0.22f, 0.5f, 0.78f)

    private fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(dm.widthPixels * x1, dm.heightPixels * y1)
            lineTo(dm.widthPixels * x2, dm.heightPixels * y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 320)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }
}
