package com.example.jarvis

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.SearchManager
import android.app.Service
import android.content.BroadcastReceiver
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
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.abs

// =============================================================================
// ACTIVIDAD PRINCIPAL CON DISEÑO HUD HOLOGRÁFICO (REACTOR ARC)
// =============================================================================
class MainActivity : AppCompatActivity() {

    private lateinit var arcView: JarvisArcView
    private lateinit var tvStatus: TextView
    private lateinit var tvResponse: TextView
    private var serviceActive = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val status = intent?.getStringExtra(JarvisVoiceService.EXTRA_STATUS) ?: return
            val response = intent.getStringExtra(JarvisVoiceService.EXTRA_RESPONSE)
            val isActive = intent.getBooleanExtra(JarvisVoiceService.EXTRA_ACTIVE, serviceActive)
            serviceActive = isActive
            tvStatus.text = status
            if (!response.isNullOrBlank()) {
                tvResponse.text = response
            }
            arcView.setActive(serviceActive)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#040812"))
            setPadding(48, 80, 48, 64)
        }

        val spacerTop = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        }

        val arcSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 270f, resources.displayMetrics
        ).toInt()

        arcView = JarvisArcView(this).apply {
            layoutParams = LinearLayout.LayoutParams(arcSize, arcSize)
            setOnClickListener { toggleJarvisService() }
        }

        val spacerBottom = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        }

        tvStatus = TextView(this).apply {
            text = "EN ESPERA • TOCA EL REACTOR"
            setTextColor(Color.parseColor("#00F0FF"))
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setPadding(0, 24, 0, 12)
        }

        tvResponse = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(16, 0, 16, 16)
        }

        root.addView(spacerTop)
        root.addView(arcView)
        root.addView(spacerBottom)
        root.addView(tvStatus)
        root.addView(tvResponse)
        setContentView(root)

        val filter = IntentFilter(JarvisVoiceService.ACTION_STATUS_UPDATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, filter)
        }

        solicitarPermisosBase()
        serviceActive = JarvisVoiceService.isRunning
        arcView.setActive(serviceActive)
        if (serviceActive) {
            tvStatus.text = "ESCUCHA ACTIVA EN SEGUNDO PLANO • DI \"JARVIS\""
        }
    }

    override fun onResume() {
        super.onResume()
        // Si el servicio ya está corriendo y el usuario acaba de conceder "Mostrar sobre otras apps",
        // reintentamos mostrar la burbuja flotante automáticamente.
        if (JarvisVoiceService.isRunning) {
            val intent = Intent(this, JarvisVoiceService::class.java).apply {
                action = JarvisVoiceService.ACTION_SHOW_BUBBLE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {
        }
    }

    private fun solicitarPermisosBase() {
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
            ActivityCompat.requestPermissions(this, faltantes.toTypedArray(), 101)
        }

        // Solicitar permiso para burbuja flotante sobre otras aplicaciones
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Activa 'Mostrar sobre otras apps' para ver la burbuja de J.A.R.V.I.S.",
                Toast.LENGTH_LONG
            ).show()
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
            }
        }

        // Ignorar optimización de batería para que no se cierre en segundo plano
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                try {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun toggleJarvisService() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.RECORD_AUDIO), 101
            )
            return
        }

        val intent = Intent(this, JarvisVoiceService::class.java)
        if (JarvisVoiceService.isRunning) {
            intent.action = JarvisVoiceService.ACTION_STOP
            startService(intent)
            serviceActive = false
            tvStatus.text = "EN ESPERA • TOCA EL REACTOR"
            tvResponse.text = ""
        } else {
            intent.action = JarvisVoiceService.ACTION_START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            serviceActive = true
            tvStatus.text = "INICIANDO J.A.R.V.I.S...."
        }
        arcView.setActive(serviceActive)
    }
}

// =============================================================================
// VISTA PERSONALIZADA DEL REACTOR ARC HOLOGRÁFICO
// =============================================================================
class JarvisArcView(context: Context) : View(context) {
    private var active = false
    private var angle1 = 0f
    private var angle2 = 0f
    private val rect = RectF()

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun setActive(isActive: Boolean) {
        active = isActive
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = (minOf(width, height) / 2f) * 0.92f
        val mainColor = if (active) Color.parseColor("#00F0FF") else Color.parseColor("#1E3A5F")
        val dimColor = if (active) Color.parseColor("#38BDF8") else Color.parseColor("#0F172A")

        // Fondo oscuro circular
        fillPaint.color = Color.parseColor("#061325")
        canvas.drawCircle(cx, cy, r * 0.96f, fillPaint)

        // Aro exterior fino
        ringPaint.color = mainColor
        ringPaint.alpha = if (active) 110 else 60
        ringPaint.strokeWidth = 3f
        canvas.drawCircle(cx, cy, r, ringPaint)

        // Arcos giratorios exteriores
        ringPaint.alpha = 255
        ringPaint.strokeWidth = 10f
        rect.set(cx - r * 0.88f, cy - r * 0.88f, cx + r * 0.88f, cy + r * 0.88f)
        canvas.drawArc(rect, angle1, 75f, false, ringPaint)
        canvas.drawArc(rect, angle1 + 180f, 75f, false, ringPaint)

        // Marcas radiales
        ringPaint.strokeWidth = 3f
        ringPaint.alpha = if (active) 170 else 70
        for (i in 0 until 36) {
            val rad = Math.toRadians((i * 10 + angle2 * 0.3).toDouble())
            val inner = r * 0.72f
            val outer = r * 0.80f
            canvas.drawLine(
                (cx + Math.cos(rad) * inner).toFloat(),
                (cy + Math.sin(rad) * inner).toFloat(),
                (cx + Math.cos(rad) * outer).toFloat(),
                (cy + Math.sin(rad) * outer).toFloat(),
                ringPaint
            )
        }

        // Arcos interiores girando en sentido opuesto
        ringPaint.color = dimColor
        ringPaint.strokeWidth = 6f
        ringPaint.alpha = 230
        rect.set(cx - r * 0.62f, cy - r * 0.62f, cx + r * 0.62f, cy + r * 0.62f)
        canvas.drawArc(rect, -angle2, 110f, false, ringPaint)
        canvas.drawArc(rect, -angle2 + 165f, 80f, false, ringPaint)

        // Núcleo central
        fillPaint.color = Color.parseColor("#030A18")
        canvas.drawCircle(cx, cy, r * 0.48f, fillPaint)
        ringPaint.color = mainColor
        ringPaint.strokeWidth = 8f
        ringPaint.alpha = 255
        canvas.drawCircle(cx, cy, r * 0.48f, ringPaint)

        // Texto J.A.R.V.I.S.
        textPaint.textSize = r * 0.21f
        val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText("J.A.R.V.I.S.", cx, textY, textPaint)

        if (active) {
            angle1 = (angle1 + 1.4f) % 360f
            angle2 = (angle2 + 2.0f) % 360f
            postInvalidateOnAnimation()
        }
    }
}

// =============================================================================
// SERVICIO EN SEGUNDO PLANO + BURBUJA FLOTANTE + VOZ + GROQ AI
// =============================================================================
class JarvisVoiceService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "jarvis_voice_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.jarvis.ACTION_START"
        const val ACTION_STOP = "com.example.jarvis.ACTION_STOP"
        const val ACTION_FORCE_LISTEN = "com.example.jarvis.ACTION_FORCE_LISTEN"
        const val ACTION_TOGGLE_BUBBLE = "com.example.jarvis.ACTION_TOGGLE_BUBBLE"
        const val ACTION_SHOW_BUBBLE = "com.example.jarvis.ACTION_SHOW_BUBBLE"
        const val ACTION_STATUS_UPDATE = "com.example.jarvis.ACTION_STATUS_UPDATE"
        const val EXTRA_STATUS = "status"
        const val EXTRA_RESPONSE = "response"
        const val EXTRA_ACTIVE = "active"

        private const val GROQ_API_KEY = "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"
        private const val PREF_MODEL_DEFAULT = "llama-3.1-8b-instant"

        @Volatile
        var isRunning = false
    }

    private lateinit var mainHandler: Handler
    private lateinit var audioManager: AudioManager
    private lateinit var windowManager: WindowManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isSpeaking = false
    private var isListening = false
    private var listeningPaused = false
    private var debeReiniciar = true
    private var activeModel: String? = null

    private var bubbleView: View? = null
    private var bubbleCircle: TextView? = null
    private var bubbleVisible = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        mainHandler = Handler(Looper.getMainLooper())
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JARVIS::VoiceWakeLock").apply {
            setReferenceCounted(false)
            acquire()
        }

        crearCanalNotificacion()
        startForeground(NOTIFICATION_ID, construirNotificacion("Escucha activa • Di \"Jarvis\""))

        tts = TextToSpeech(this, this)
        mostrarBurbujaFlotante()
        detectarModeloGroqEnSegundoPlano()
        notificarEstado("ESCUCHA ACTIVA EN SEGUNDO PLANO • DI \"JARVIS\"", null, true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                debeReiniciar = false
                isRunning = false
                ocultarBurbujaFlotante()
                detenerEscucha()
                notificarEstado("EN ESPERA • TOCA EL REACTOR", "", false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_FORCE_LISTEN -> {
                listeningPaused = false
                actualizarColorBurbuja()
                reiniciarEscucha(150)
            }
            ACTION_TOGGLE_BUBBLE -> {
                if (bubbleVisible) ocultarBurbujaFlotante() else mostrarBurbujaFlotante()
            }
            ACTION_SHOW_BUBBLE -> {
                mostrarBurbujaFlotante()
            }
            else -> {
                debeReiniciar = true
                listeningPaused = false
                if (!bubbleVisible) mostrarBurbujaFlotante()
                actualizarColorBurbuja()
                reiniciarEscucha(300)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        debeReiniciar = false
        ocultarBurbujaFlotante()
        detenerEscucha()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // -------------------------------------------------------------------------
    // NOTIFICACIÓN EN SEGUNDO PLANO
    // -------------------------------------------------------------------------
    private fun crearCanalNotificacion() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "J.A.R.V.I.S. Servicio de Voz",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun construirNotificacion(texto: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("J.A.R.V.I.S. activo")
            .setContentText(texto)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingOpen)
            .setOngoing(true)
            .build()
    }

    // -------------------------------------------------------------------------
    // BURBUJA FLOTANTE HOLOGRÁFICA
    // -------------------------------------------------------------------------
    private fun mostrarBurbujaFlotante() {
        if (bubbleVisible) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }

        mainHandler.post {
            try {
                val size = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 56f, resources.displayMetrics
                ).toInt()

                val container = FrameLayout(this)
                val tv = TextView(this).apply {
                    text = "J"
                    textSize = 22f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(size, size)
                }
                bubbleCircle = tv
                container.addView(tv)
                actualizarColorBurbuja()

                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }

                val params = WindowManager.LayoutParams(
                    size,
                    size,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 30
                    y = 260
                }

                var initialX = 0
                var initialY = 0
                var touchX = 0f
                var touchY = 0f
                var moved = false

                container.setOnTouchListener { _, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            initialX = params.x
                            initialY = params.y
                            touchX = event.rawX
                            touchY = event.rawY
                            moved = false
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - touchX).toInt()
                            val dy = (event.rawY - touchY).toInt()
                            if (abs(dx) > 10 || abs(dy) > 10) moved = true
                            params.x = initialX + dx
                            params.y = initialY + dy
                            try {
                                windowManager.updateViewLayout(container, params)
                            } catch (_: Exception) {
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!moved) {
                                // Toque corto: pausar o reanudar escucha
                                listeningPaused = !listeningPaused
                                actualizarColorBurbuja()
                                if (listeningPaused) {
                                    detenerEscucha()
                                    notificarEstado("EN PAUSA • TOCA LA BURBUJA", null, true)
                                } else {
                                    notificarEstado("ESCUCHA ACTIVA • DI \"JARVIS\"", null, true)
                                    reiniciarEscucha(200)
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }

                container.setOnLongClickListener {
                    ocultarBurbujaFlotante()
                    Toast.makeText(
                        this,
                        "Burbuja oculta. Di 'Jarvis, muestra la burbuja' para recuperarla.",
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }

                windowManager.addView(container, params)
                bubbleView = container
                bubbleVisible = true
            } catch (_: Exception) {
            }
        }
    }

    private fun ocultarBurbujaFlotante() {
        mainHandler.post {
            try {
                bubbleView?.let { windowManager.removeView(it) }
            } catch (_: Exception) {
            }
            bubbleView = null
            bubbleCircle = null
            bubbleVisible = false
        }
    }

    private fun actualizarColorBurbuja() {
        mainHandler.post {
            val tv = bubbleCircle ?: return@post
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC040D1E"))
                setStroke(
                    6,
                    if (listeningPaused) Color.parseColor("#64748B") else Color.parseColor("#00F0FF")
                )
            }
            tv.background = bg
            tv.setTextColor(
                if (listeningPaused) Color.parseColor("#94A3B8") else Color.WHITE
            )
        }
    }

    // -------------------------------------------------------------------------
    // TEXT-TO-SPEECH (VOZ)
    // -------------------------------------------------------------------------
    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val es = Locale("es", "ES")
            tts?.language = es
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    if (debeReiniciar && !listeningPaused) {
                        reiniciarEscucha(350)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    if (debeReiniciar && !listeningPaused) {
                        reiniciarEscucha(500)
                    }
                }
            })
            ttsReady = true
            hablar("Todos los sistemas en línea, señor.")
        }
    }

    private fun hablar(texto: String) {
        notificarEstado("RESPONDIENDO...", texto, true)
        if (!ttsReady) {
            isSpeaking = false
            return
        }
        isSpeaking = true
        detenerEscucha()
        val id = "jarvis_${System.currentTimeMillis()}"
        tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    // -------------------------------------------------------------------------
    // ESCUCHA CONTINUA BLINDADA
    // -------------------------------------------------------------------------
    private fun iniciarEscucha() {
        if (!debeReiniciar || listeningPaused || isSpeaking || isListening) return

        mainHandler.post {
            try {
                if (speechRecognizer == null) {
                    if (!SpeechRecognizer.isRecognitionAvailable(this)) return@post
                    speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                        setRecognitionListener(createRecognitionListener())
                    }
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }

                // Silenciar brevemente el bip del micrófono
                try {
                    audioManager.adjustStreamVolume(
                        AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0
                    )
                } catch (_: Exception) {
                }

                isListening = true
                speechRecognizer?.startListening(intent)
                notificarEstado("ESCUCHA ACTIVA EN SEGUNDO PLANO • DI \"JARVIS\"", null, true)
            } catch (_: Exception) {
                isListening = false
                destruirYReintentar(900)
            }
        }
    }

    private fun detenerEscucha() {
        isListening = false
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun reiniciarEscucha(delayMs: Long) {
        mainHandler.removeCallbacksAndMessages("restart_token")
        if (!debeReiniciar || listeningPaused) return
        mainHandler.postAtTime({
            isListening = false
            iniciarEscucha()
        }, "restart_token", android.os.SystemClock.uptimeMillis() + delayMs)
    }

    private fun destruirYReintentar(delayMs: Long) {
        isListening = false
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
            } catch (_: Exception) {
            }
            speechRecognizer = null
        }
        reiniciarEscucha(delayMs)
    }

    private fun createRecognitionListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            // Restaurar notificaciones después del arranque del micrófono
            mainHandler.postDelayed({
                try {
                    audioManager.adjustStreamVolume(
                        AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0
                    )
                } catch (_: Exception) {
                }
            }, 200)
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            isListening = false
        }

        override fun onError(error: Int) {
            isListening = false
            val delay = when (error) {
                SpeechRecognizer.ERROR_AUDIO,
                SpeechRecognizer.ERROR_CLIENT,
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 900L
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 250L
                else -> 600L
            }
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == SpeechRecognizer.ERROR_CLIENT
            ) {
                destruirYReintentar(delay)
            } else {
                reiniciarEscucha(delay)
            }
        }

        override fun onResults(results: Bundle?) {
            isListening = false
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                procesarVoz(text)
            } else {
                reiniciarEscucha(250)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    // -------------------------------------------------------------------------
    // PROCESADOR DE COMANDOS + ACCESIBILIDAD + MÚSICA + CÁMARAS + WHATSAPP
    // -------------------------------------------------------------------------
    private fun procesarVoz(textoOriginal: String) {
        val lower = textoOriginal.lowercase(Locale.ROOT)
        // Acepta órdenes si dice "jarvis"
        if (!lower.contains("jarvis")) {
            reiniciarEscucha(200)
            return
        }

        val cmd = lower.replace("jarvis", "").trim()
        if (cmd.isEmpty()) {
            hablar("¿En qué puedo ayudarle, señor?")
            return
        }

        // Burbuja flotante
        if (cmd.contains("oculta la burbuja") || cmd.contains("esconde la burbuja")) {
            ocultarBurbujaFlotante()
            hablar("Burbuja ocultada, señor.")
            return
        }
        if (cmd.contains("muestra la burbuja") || cmd.contains("saca la burbuja")) {
            mostrarBurbujaFlotante()
            hablar("Burbuja visible nuevamente, señor.")
            return
        }

        // Accesibilidad y gestos
        if (cmd.contains("activa accesibilidad") || cmd.contains("permiso de accesibilidad")) {
            abrirAjustesAccesibilidad()
            hablar("Abriendo los ajustes de accesibilidad, señor. Active el interruptor de J.A.R.V.I.S.")
            return
        }

        if (cmd.contains("desliza") || cmd.contains("desplaza") || cmd.contains("baja") || cmd.contains("sube")) {
            val svc = JarvisAccessibilityService.instance
            if (svc == null) {
                abrirAjustesAccesibilidad()
                hablar("Por favor active una sola vez el permiso de accesibilidad de J.A.R.V.I.S., señor.")
                return
            }
            when {
                cmd.contains("izquierda") -> svc.deslizar("izquierda")
                cmd.contains("derecha") -> svc.deslizar("derecha")
                cmd.contains("arriba") || cmd.contains("sube") -> svc.deslizar("arriba")
                else -> svc.deslizar("abajo")
            }
            hablar("Hecho, señor.")
            return
        }

        if (cmd.contains("pantalla principal") || cmd.contains("inicio")) {
            val svc = JarvisAccessibilityService.instance
            if (svc != null) {
                svc.accionGlobal(AccessibilityService.GLOBAL_ACTION_HOME)
                hablar("Mostrando la pantalla principal, señor.")
            } else {
                abrirAjustesAccesibilidad()
                hablar("Active el permiso de accesibilidad para ir al inicio, señor.")
            }
            return
        }

        if (cmd.contains("apps en uso") || cmd.contains("recientes") || cmd.contains("aplicaciones abiertas")) {
            val svc = JarvisAccessibilityService.instance
            if (svc != null) {
                svc.accionGlobal(AccessibilityService.GLOBAL_ACTION_RECENTS)
                hablar("Mostrando aplicaciones recientes, señor.")
            } else {
                abrirAjustesAccesibilidad()
                hablar("Active el permiso de accesibilidad para ver aplicaciones recientes, señor.")
            }
            return
        }

        if (cmd.contains("regresa") || cmd.contains("atrás") || cmd.contains("atras") || cmd.contains("volver")) {
            val svc = JarvisAccessibilityService.instance
            if (svc != null) {
                svc.accionGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
                hablar("Regresando, señor.")
            } else {
                abrirAjustesAccesibilidad()
                hablar("Active el permiso de accesibilidad para retroceder, señor.")
            }
            return
        }

        if (cmd.contains("notificaciones")) {
            val svc = JarvisAccessibilityService.instance
            if (svc != null) {
                svc.accionGlobal(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                hablar("Mostrando notificaciones, señor.")
            } else {
                abrirAjustesAccesibilidad()
                hablar("Active accesibilidad para abrir notificaciones, señor.")
            }
            return
        }

        // Control multimedia
        if (cmd.contains("pausa") || cmd.contains("detén la música") || cmd.contains("deten la musica")) {
            enviarTeclaMultimedia(KeyEvent.KEYCODE_MEDIA_PAUSE)
            hablar("Música en pausa, señor.")
            return
        }
        if (cmd.contains("reanuda") || cmd.contains("continúa la música") || cmd.contains("continua la musica")) {
            enviarTeclaMultimedia(KeyEvent.KEYCODE_MEDIA_PLAY)
            hablar("Reanudando reproducción, señor.")
            return
        }
        if (cmd.contains("siguiente canción") || cmd.contains("siguiente cancion") || cmd.contains("cambia de canción") || cmd.contains("cambia de cancion")) {
            enviarTeclaMultimedia(KeyEvent.KEYCODE_MEDIA_NEXT)
            hablar("Siguiente pista, señor.")
            return
        }
        if (cmd.contains("canción anterior") || cmd.contains("cancion anterior")) {
            enviarTeclaMultimedia(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            hablar("Pista anterior, señor.")
            return
        }

        // Buscar música en Spotify o YouTube
        if (cmd.contains("spotify")) {
            val query = cmd
                .replace("pon", "")
                .replace("reproduce", "")
                .replace("busca", "")
                .replace("en spotify", "")
                .replace("spotify", "")
                .trim()
            buscarEnSpotify(query)
            hablar(if (query.isNotEmpty()) "Buscando $query en Spotify, señor." else "Abriendo Spotify, señor.")
            return
        }
        if (cmd.contains("youtube")) {
            val query = cmd
                .replace("pon", "")
                .replace("reproduce", "")
                .replace("busca", "")
                .replace("en youtube", "")
                .replace("youtube", "")
                .trim()
            buscarEnYouTube(query)
            hablar(if (query.isNotEmpty()) "Buscando $query en YouTube, señor." else "Abriendo YouTube, señor.")
            return
        }

        // Alarmas y temporizadores
        if (cmd.contains("alarma")) {
            configurarAlarma(cmd)
            return
        }
        if (cmd.contains("temporizador")) {
            configurarTemporizador(cmd)
            return
        }

        // Cámaras trasera y frontal (selfie)
        if (cmd.contains("selfie") || (cmd.contains("foto") && cmd.contains("frontal"))) {
            abrirCamara(frontal = true)
            hablar("Abriendo la cámara frontal para su selfie, señor.")
            return
        }
        if (cmd.contains("foto") || cmd.contains("cámara") || cmd.contains("camara")) {
            abrirCamara(frontal = false)
            hablar("Abriendo la cámara trasera, señor.")
            return
        }

        // WhatsApp
        if (cmd.contains("whatsapp")) {
            val msg = cmd.substringAfter("diga", "").trim()
            abrirWhatsApp(msg)
            hablar(if (msg.isNotEmpty()) "Preparando mensaje en WhatsApp, señor." else "Abriendo WhatsApp, señor.")
            return
        }

        // Batería y hora
        if (cmd.contains("batería") || cmd.contains("bateria")) {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            hablar("La batería está al $pct por ciento, señor.")
            return
        }
        if (cmd.contains("qué hora") || cmd.contains("que hora") || cmd.contains("la hora")) {
            val hora = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            hablar("Son las $hora, señor.")
            return
        }

        // Cualquier otra pregunta -> Groq AI
        consultarGroq(cmd)
    }

    private fun abrirAjustesAccesibilidad() {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun enviarTeclaMultimedia(keyCode: Int) {
        try {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } catch (_: Exception) {
        }
    }

    private fun buscarEnSpotify(query: String) {
        try {
            val intent = if (query.isNotEmpty()) {
                Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                    putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    putExtra(SearchManager.QUERY, query)
                    setPackage("com.spotify.music")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            } else {
                packageManager.getLaunchIntentForPackage("com.spotify.music")
                    ?.apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com")).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                val web = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://open.spotify.com/search/${URLEncoder.encode(query, "UTF-8")}")
                ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                startActivity(web)
            } catch (_: Exception) {
            }
        }
    }

    private fun buscarEnYouTube(query: String) {
        try {
            val url = if (query.isNotEmpty()) {
                "https://www.youtube.com/results?search_query=${URLEncoder.encode(query, "UTF-8")}"
            } else {
                "https://www.youtube.com"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun configurarAlarma(cmd: String) {
        val m = Pattern.compile("(\\d{1,2})(?::(\\d{2}))?").matcher(cmd)
        if (m.find()) {
            val hora = m.group(1)?.toIntOrNull()?.coerceIn(0, 23) ?: 7
            val min = m.group(2)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            try {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hora)
                    putExtra(AlarmClock.EXTRA_MINUTES, min)
                    putExtra(AlarmClock.EXTRA_MESSAGE, "Alarma de J.A.R.V.I.S.")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
                hablar("Alarma programada para las $hora y $min, señor.")
            } catch (_: Exception) {
                hablar("No pude abrir el reloj para crear la alarma, señor.")
            }
        } else {
            hablar("¿A qué hora desea la alarma, señor?")
        }
    }

    private fun configurarTemporizador(cmd: String) {
        val m = Pattern.compile("(\\d+)").matcher(cmd)
        val valor = if (m.find()) m.group(1)?.toIntOrNull() ?: 5 else 5
        val segundos = if (cmd.contains("segundo")) valor else valor * 60
        try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, segundos)
                putExtra(AlarmClock.EXTRA_MESSAGE, "Temporizador J.A.R.V.I.S.")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
            hablar("Temporizador iniciado, señor.")
        } catch (_: Exception) {
            hablar("No pude iniciar el temporizador, señor.")
        }
    }

    private fun abrirCamara(frontal: Boolean) {
        try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                if (frontal) {
                    putExtra("android.intent.extras.CAMERA_FACING", 1)
                    putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                    putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
                } else {
                    putExtra("android.intent.extras.CAMERA_FACING", 0)
                }
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun abrirWhatsApp(mensaje: String) {
        try {
            val intent = if (mensaje.isNotEmpty()) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(Intent.EXTRA_TEXT, mensaje)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            } else {
                packageManager.getLaunchIntentForPackage("com.whatsapp")
                    ?.apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/")).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    // -------------------------------------------------------------------------
    // GROQ AI CON REINTENTOS SILENCIOSOS (SIN MENSAJES ROJOS DE RED)
    // -------------------------------------------------------------------------
    private fun detectarModeloGroqEnSegundoPlano() {
        Thread {
            try {
                val url = URL("https://api.groq.com/openai/v1/models")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $GROQ_API_KEY")
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).readText()
                    val data = JSONObject(body).optJSONArray("data")
                    if (data != null && data.length() > 0) {
                        activeModel = PREF_MODEL_DEFAULT
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
                // Reintento silencioso si aún no había red al arrancar
                activeModel = PREF_MODEL_DEFAULT
            }
        }.start()
    }

    private fun consultarGroq(pregunta: String) {
        notificarEstado("CONSULTANDO A GROQ AI...", null, true)
        Thread {
            var respuesta = ""
            var intentos = 0
            while (intentos < 2 && respuesta.isEmpty()) {
                intentos++
                try {
                    val url = URL("https://api.groq.com/openai/v1/chat/completions")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        setRequestProperty("Authorization", "Bearer $GROQ_API_KEY")
                        setRequestProperty("Content-Type", "application/json")
                        connectTimeout = 10000
                        readTimeout = 12000
                        doOutput = true
                    }

                    val messages = JSONArray().apply {
                        put(JSONObject().apply {
                            put("role", "system")
                            put(
                                "content",
                                "Eres J.A.R.V.I.S., asistente de voz en Android. Responde en español, de forma breve (máximo 2 oraciones cortas para voz), educada y trata al usuario de 'señor'."
                            )
                        })
                        put(JSONObject().apply {
                            put("role", "user")
                            put("content", pregunta)
                        })
                    }

                    val payload = JSONObject().apply {
                        put("model", activeModel ?: PREF_MODEL_DEFAULT)
                        put("messages", messages)
                        put("temperature", 0.6)
                        put("max_tokens", 140)
                    }

                    OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }

                    if (conn.responseCode in 200..299) {
                        val raw = BufferedReader(InputStreamReader(conn.inputStream)).readText()
                        val json = JSONObject(raw)
                        respuesta = json.getJSONArray("choices")
                            .getJSONObject(0)
                            .getJSONObject("message")
                            .getString("content")
                            .trim()
                    }
                    conn.disconnect()
                } catch (_: Exception) {
                    try {
                        Thread.sleep(600)
                    } catch (_: Exception) {
                    }
                }
            }

            if (respuesta.isEmpty()) {
                respuesta = "Parece que no hay conexión a internet en este momento, señor."
            }
            mainHandler.post { hablar(respuesta) }
        }.start()
    }

    private fun notificarEstado(status: String, response: String?, active: Boolean) {
        val intent = Intent(ACTION_STATUS_UPDATE).apply {
            setPackage(packageName)
            putExtra(EXTRA_STATUS, status)
            if (response != null) putExtra(EXTRA_RESPONSE, response)
            putExtra(EXTRA_ACTIVE, active)
        }
        sendBroadcast(intent)
    }
}

// =============================================================================
// SERVICIO DE ACCESIBILIDAD PARA GESTOS Y NAVEGACIÓN POR VOZ
// =============================================================================
class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    fun accionGlobal(action: Int) {
        performGlobalAction(action)
    }

    fun deslizar(direccion: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        val path = Path()
        when (direccion) {
            "izquierda" -> {
                path.moveTo(w * 0.85f, h * 0.5f)
                path.lineTo(w * 0.15f, h * 0.5f)
            }
            "derecha" -> {
                path.moveTo(w * 0.15f, h * 0.5f)
                path.lineTo(w * 0.85f, h * 0.5f)
            }
            "arriba" -> {
                path.moveTo(w * 0.5f, h * 0.78f)
                path.lineTo(w * 0.5f, h * 0.25f)
            }
            else -> { // abajo
                path.moveTo(w * 0.5f, h * 0.25f)
                path.lineTo(w * 0.5f, h * 0.78f)
            }
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
            .build()
        dispatchGesture(gesture, null, null)
    }
}
