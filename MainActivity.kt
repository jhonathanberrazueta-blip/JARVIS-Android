package com.example.jarvis

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var reactorView: JarvisReactorView
    private lateinit var statusText: TextView

    companion object {
        const val REQ_PERMISSIONS = 101
        const val REQ_OVERLAY = 102
        const val PREFS_NAME = "jarvis_prefs"
        const val KEY_GROQ_API = "groq_api_key"
        const val DEFAULT_GROQ_API_KEY = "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"
        const val GROQ_MODEL = "llama-3.3-70b-versatile"
        var isServiceRunning = false

        fun getSavedGroqKey(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getString(KEY_GROQ_API, "")?.trim() ?: ""
            return if (saved.isNotEmpty()) saved else DEFAULT_GROQ_API_KEY
        }

        fun saveGroqKey(context: Context, key: String) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_GROQ_API, key.trim()).apply()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0A0F14"))
            setPadding(40, 60, 40, 60)
        }

        val title = TextView(this).apply {
            text = "SISTEMA ASISTENTE • GROQ AI"
            textSize = 14f
            letterSpacing = 0.25f
            setTextColor(Color.parseColor("#64B5F6"))
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val density = resources.displayMetrics.density
        val buttonSize = (260 * density).toInt()
        reactorView = JarvisReactorView(this).apply {
            layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize).apply {
                topMargin = (40 * density).toInt()
                bottomMargin = (36 * density).toInt()
            }
            setOnClickListener {
                toggleJarvis()
            }
        }
        root.addView(reactorView)

        statusText = TextView(this).apply {
            text = if (isServiceRunning) "J.A.R.V.I.S. ACTIVO" else "TOCA EL REACTOR PARA ENCENDER"
            textSize = 15f
            setTextColor(Color.parseColor("#B0BEC5"))
            gravity = Gravity.CENTER
        }
        root.addView(statusText)

        val hintText = TextView(this).apply {
            text = "\nComandos:\n• \"Jarvis\" (saludo)\n• \"Subir / bajar volumen\" • \"Silencio\"\n• \"Pausa\" • \"Play\" • \"Siguiente\" • \"Anterior\"\n• \"Cámara frontal\" • \"Cámara trasera\"\n• \"Toma la foto\" • \"Graba video\" • \"Detén grabación\"\n• Con música activa: toca la burbuja para hablar"
            textSize = 12f
            setTextColor(Color.parseColor("#546E7A"))
            gravity = Gravity.CENTER
            setLineSpacing(6f, 1.15f)
        }
        root.addView(hintText)

        // Botón para cambiar y guardar la API Key de Groq sin recompilar
        val keyButton = Button(this).apply {
            text = "Configurar clave Groq"
            textSize = 12f
            setTextColor(Color.parseColor("#80D8FF"))
            setBackgroundColor(Color.parseColor("#14202B"))
            setPadding(32, 16, 32, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (28 * density).toInt()
            }
            setOnClickListener { showApiKeyDialog() }
        }
        root.addView(keyButton)

        setContentView(root)
        checkAndRequestPermissions()
    }

    private fun showApiKeyDialog() {
        val currentKey = getSavedGroqKey(this)
        val input = EditText(this).apply {
            setText(currentKey)
            hint = "gsk_..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(40, 28, 40, 28)
        }

        AlertDialog.Builder(this)
            .setTitle("Clave API de Groq")
            .setMessage("Pega tu clave de GroqCloud (gsk_...) para guardarla en el teléfono sin recompilar la app.")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val newKey = input.text.toString().trim()
                if (newKey.startsWith("gsk_")) {
                    saveGroqKey(this, newKey)
                    Toast.makeText(this, "Clave Groq guardada correctamente", Toast.LENGTH_SHORT).show()
                } else if (newKey.isEmpty()) {
                    Toast.makeText(this, "La clave no puede estar vacía", Toast.LENGTH_SHORT).show()
                } else {
                    saveGroqKey(this, newKey)
                    Toast.makeText(this, "Clave guardada (revisa que empiece con gsk_)", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }

    private fun updateUI() {
        reactorView.setActive(isServiceRunning)
        val accOk = JarvisAccessibilityService.instance != null
        statusText.text = if (isServiceRunning) {
            if (accOk) "J.A.R.V.I.S. EN LÍNEA, SEÑOR\nCámara por voz y Groq activos"
            else "J.A.R.V.I.S. EN LÍNEA, SEÑOR\n(Activa Accesibilidad para tomar fotos/video)"
        } else {
            "APAGADO\nToca el reactor para encender"
        }
        statusText.setTextColor(
            if (isServiceRunning) Color.parseColor("#4FC3F7") else Color.parseColor("#90A4AE")
        )
    }

    private fun toggleJarvis() {
        if (!hasAllPermissions()) {
            checkAndRequestPermissions()
            return
        }
        if (isServiceRunning) {
            stopService(Intent(this, JarvisService::class.java))
            isServiceRunning = false
        } else {
            val intent = Intent(this, JarvisService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            isServiceRunning = true
        }
        updateUI()
    }

    private fun hasAllPermissions(): Boolean {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val standardOk = perms.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        val overlayOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else true
        return standardOk && overlayOk
    }

    private fun checkAndRequestPermissions() {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_PERMISSIONS)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Activa 'Mostrar sobre otras apps' para la burbuja", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, REQ_OVERLAY)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Activa el permiso de burbuja flotante", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, REQ_OVERLAY)
        }
    }
}

/**
 * Servicio de Accesibilidad para presionar el botón de obturador dentro de la cámara nativa.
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
        super.onDestroy()
        if (instance == this) instance = null
    }

    fun tapShutterButton(): Boolean {
        val root = rootInActiveWindow
        if (root != null) {
            val targetNode = findShutterNode(root)
            if (targetNode != null) {
                if (targetNode.isClickable && targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                val rect = Rect()
                targetNode.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    return performTap(rect.exactCenterX(), rect.exactCenterY())
                }
            }
        }

        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val y = metrics.heightPixels * 0.85f
        return performTap(x, y)
    }

    private fun findShutterNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val keywords = listOf(
            "shutter", "take picture", "take photo", "capture",
            "tomar foto", "hacer foto", "sacar foto", "obturador",
            "capturar", "record", "grabar", "start recording",
            "stop recording", "detener", "pausar grabación"
        )

        val desc = node.contentDescription?.toString()?.lowercase(Locale.ROOT) ?: ""
        val text = node.text?.toString()?.lowercase(Locale.ROOT) ?: ""
        val viewId = node.viewIdResourceName?.lowercase(Locale.ROOT) ?: ""

        if (keywords.any { desc.contains(it) || text.contains(it) || viewId.contains(it) }) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findShutterNode(child)
            if (found != null) return found
        }
        return null
    }

    private fun performTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        return dispatchGesture(gesture, null, null)
    }
}

/**
 * Vista personalizada del botón redondo estilo reactor J.A.R.V.I.S.
 */
class JarvisReactorView(context: Context) : View(context) {
    private var active = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcRect = RectF()

    fun setActive(isActive: Boolean) {
        active = isActive
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f) * 0.92f
        val cyan = if (active) Color.parseColor("#00E5FF") else Color.parseColor("#37474F")
        val cyanGlow = if (active) Color.parseColor("#5500E5FF") else Color.parseColor("#22455A64")
        val metal = Color.parseColor("#455A64")

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * 0.06f
        paint.color = cyanGlow
        canvas.drawCircle(cx, cy, radius, paint)

        paint.strokeWidth = radius * 0.018f
        paint.color = cyan
        canvas.drawCircle(cx, cy, radius * 0.93f, paint)

        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#111921")
        canvas.drawCircle(cx, cy, radius * 0.85f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * 0.09f
        paint.color = metal
        canvas.drawCircle(cx, cy, radius * 0.78f, paint)

        val arcR = radius * 0.62f
        arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * 0.07f
        paint.color = cyan
        paint.strokeCap = Paint.Cap.BUTT
        for (i in 0 until 6) {
            canvas.drawArc(arcRect, i * 60f + 8f, 44f, false, paint)
        }

        val innerR = radius * 0.48f
        paint.strokeWidth = radius * 0.025f
        paint.color = if (active) Color.parseColor("#80D8FF") else Color.parseColor("#546E7A")
        canvas.drawCircle(cx, cy, innerR, paint)

        paint.style = Paint.Style.FILL
        paint.color = if (active) Color.parseColor("#E1F5FE") else Color.parseColor("#78909C")
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = radius * 0.21f
        paint.isFakeBoldText = true
        val textY = cy - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText("J.A.R.V.I.S.", cx, textY, paint)
    }
}

/**
 * Burbuja flotante que reacciona visualmente a la voz.
 */
class BubbleView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var isListening = true
    var voiceLevel = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseR = minOf(width, height) * 0.36f
        val pulseR = baseR + (minOf(width, height) * 0.12f * voiceLevel)

        if (isListening) {
            paint.style = Paint.Style.FILL
            paint.color = Color.argb((80 + 100 * voiceLevel).toInt().coerceIn(0, 200), 0, 229, 255)
            canvas.drawCircle(cx, cy, pulseR, paint)
        }

        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#0D151C")
        canvas.drawCircle(cx, cy, baseR, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 6f
        paint.color = if (isListening) Color.parseColor("#00E5FF") else Color.parseColor("#546E7A")
        canvas.drawCircle(cx, cy, baseR, paint)

        paint.style = Paint.Style.FILL
        paint.color = if (isListening) Color.parseColor("#E0F7FA") else Color.parseColor("#78909C")
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = baseR * 0.75f
        paint.isFakeBoldText = true
        val textY = cy - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(if (isListening) "J" else "OFF", cx, textY, paint)
    }
}

/**
 * Servicio en primer plano:
 * - Si hay música sonando (Spotify / YouTube), NO activa el micrófono en bucle para no pausarla.
 * - Al tocar la burbuja mientras hay música, escucha una orden sin interrumpir en bucle.
 */
class JarvisService : Service(), TextToSpeech.OnInitListener {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var bubbleView: BubbleView? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private lateinit var audioManager: AudioManager

    private var isListeningEnabled = true
    private var isSpeaking = false
    private var isRestartScheduled = false
    private var forceListenOnce = false
    private var lastCommandTime = 0L
    private var lastCommandText = ""

    private val wakeReplies = listOf(
        "Sí, señor.",
        "A sus órdenes, señor.",
        "Dígame, señor.",
        "En línea y escuchando, señor.",
        "¿En qué le puedo ayudar, señor?"
    )

    companion object {
        const val CHANNEL_ID = "jarvis_channel"
        const val NOTIF_ID = 1
    }

    override fun onCreate() {
        super.onCreate()
        MainActivity.isServiceRunning = true
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        tts = TextToSpeech(this, this)

        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
        setupFloatingBubble()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val esLocale = Locale("es", "US")
            val result = tts?.setLanguage(esLocale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale("es", "ES")
            }

            try {
                val voices = tts?.voices ?: emptySet()
                val bestVoice = voices
                    .filter { it.locale.language.equals("es", ignoreCase = true) }
                    .sortedWith(
                        compareByDescending<android.speech.tts.Voice> { it.quality }
                            .thenByDescending { it.isNetworkConnectionRequired }
                    )
                    .firstOrNull()
                if (bestVoice != null) {
                    tts?.voice = bestVoice
                }
            } catch (_: Exception) {}

            tts?.setPitch(0.96f)
            tts?.setSpeechRate(1.0f)

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    handler.post { stopListeningTemporarily() }
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    if (isListeningEnabled) {
                        scheduleRestart(450)
                    }
                }

                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    if (isListeningEnabled) {
                        scheduleRestart(500)
                    }
                }
            })

            speak("Sistemas en línea. Estoy a sus órdenes, señor.")
        } else {
            startListening()
        }
    }

    fun speak(text: String) {
        val ttsEngine = tts
        if (ttsEngine == null) {
            if (isListeningEnabled) scheduleRestart(400)
            return
        }
        isSpeaking = true
        stopListeningTemporarily()
        ttsEngine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_tts_${System.currentTimeMillis()}")
    }

    private fun stopListeningTemporarily() {
        isRestartScheduled = false
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (_: Exception) {}
        bubbleView?.voiceLevel = 0f
        bubbleView?.invalidate()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "J.A.R.V.I.S. Servicio",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("J.A.R.V.I.S. activo")
            .setContentText("A sus órdenes, señor")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingBubble() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) return

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val size = (72 * resources.displayMetrics.density).toInt()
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
            x = 20
            y = 300
        }

        bubbleView = BubbleView(this).apply {
            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var moved = false

            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager?.updateViewLayout(this, params)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            toggleListeningFromBubble()
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        windowManager?.addView(bubbleView, params)
    }

    private fun toggleListeningFromBubble() {
        if (audioManager.isMusicActive && isListeningEnabled) {
            forceListenOnce = true
            stopListeningTemporarily()
            startListening()
            return
        }

        isListeningEnabled = !isListeningEnabled
        bubbleView?.isListening = isListeningEnabled
        bubbleView?.voiceLevel = 0f
        bubbleView?.invalidate()

        if (isListeningEnabled) {
            speak("Sistemas reactivados, señor.")
        } else {
            forceListenOnce = false
            stopListeningTemporarily()
            tts?.speak("En modo de espera, señor.", TextToSpeech.QUEUE_FLUSH, null, "jarvis_off")
        }
    }

    private fun startListening() {
        if (!isListeningEnabled || isSpeaking) return

        if (audioManager.isMusicActive && !forceListenOnce) {
            scheduleRestart(2500)
            return
        }

        handler.post {
            if (!isListeningEnabled || isSpeaking) return@post
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isRestartScheduled = false
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        if (!isSpeaking) {
                            val normalized = ((rmsdB + 2f) / 10f).coerceIn(0f, 1f)
                            bubbleView?.voiceLevel = normalized
                            bubbleView?.invalidate()
                        }
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        bubbleView?.voiceLevel = 0f
                        bubbleView?.invalidate()
                    }

                    override fun onError(error: Int) {
                        bubbleView?.voiceLevel = 0f
                        bubbleView?.invalidate()
                        forceListenOnce = false
                        if (!isSpeaking && isListeningEnabled) {
                            scheduleRestart(if (audioManager.isMusicActive) 2500 else 700)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        forceListenOnce = false
                        if (isSpeaking) return
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.lowercase(Locale.ROOT)?.trim() ?: ""
                        if (spoken.isNotBlank()) {
                            val handled = processCommand(spoken)
                            if (handled) return
                        }
                        scheduleRestart(if (audioManager.isMusicActive) 2500 else 500)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                forceListenOnce = false
                scheduleRestart(1500)
            }
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!isListeningEnabled || isRestartScheduled) return
        isRestartScheduled = true
        handler.postDelayed({
            isRestartScheduled = false
            startListening()
        }, delayMs)
    }

    private fun processCommand(cmd: String): Boolean {
        val now = System.currentTimeMillis()
        if (cmd == lastCommandText && (now - lastCommandTime) < 2200) {
            return false
        }
        lastCommandText = cmd
        lastCommandTime = now

        when {
            // --- 1. VOLUMEN ---
            cmd.contains("subir volumen") || cmd.contains("sube el volumen") ||
            cmd.contains("más volumen") || cmd.contains("mas volumen") ||
            cmd.contains("sube volumen") -> {
                adjustVolume(AudioManager.ADJUST_RAISE, 3)
                speak("Subiendo el volumen, señor.")
                return true
            }

            cmd.contains("bajar volumen") || cmd.contains("baja el volumen") ||
            cmd.contains("menos volumen") || cmd.contains("baja volumen") -> {
                adjustVolume(AudioManager.ADJUST_LOWER, 3)
                speak("Bajando el volumen, señor.")
                return true
            }

            cmd.contains("volumen máximo") || cmd.contains("volumen maximo") ||
            cmd.contains("todo el volumen") -> {
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
                speak("Volumen al máximo, señor.")
                return true
            }

            cmd.contains("silencio") || cmd.contains("mute") || cmd.contains("silenciar") -> {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                speak("Audio silenciado, señor.")
                return true
            }

            // --- 2. MÚSICA ---
            cmd.contains("pausa") || cmd.contains("pausar") || cmd.contains("detener música") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                speak("Música pausada, señor.")
                return true
            }

            cmd.contains("play") || cmd.contains("reproducir") || cmd.contains("pon música") ||
            cmd.contains("reproduce música") || cmd.contains("reproduce musica") ||
            cmd.contains("continuar música") || cmd.contains("reanudar") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                speak("Reanudando la música, señor.")
                return true
            }

            cmd.contains("siguiente") || cmd.contains("cambiar música") ||
            cmd.contains("otra canción") || cmd.contains("cambia la canción") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                speak("Siguiente canción, señor.")
                return true
            }

            cmd.contains("anterior") || cmd.contains("canción anterior") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                speak("Canción anterior, señor.")
                return true
            }

            // --- 3. CÁMARA NATIVA DEL TELÉFONO ---
            cmd.contains("cámara frontal") || cmd.contains("camara frontal") || cmd.contains("selfie") -> {
                openNativeCamera(front = true, video = false)
                speak("Abriendo la cámara frontal, señor.")
                return true
            }

            cmd.contains("cámara trasera") || cmd.contains("camara trasera") -> {
                openNativeCamera(front = false, video = false)
                speak("Abriendo la cámara trasera, señor.")
                return true
            }

            cmd.contains("abre la cámara") || cmd.contains("abrir cámara") ||
            cmd.contains("abre la camara") || cmd.contains("abrir camara") ||
            cmd.contains("inicia la cámara") -> {
                openNativeCamera(front = false, video = false)
                speak("Abriendo la cámara, señor.")
                return true
            }

            cmd.contains("graba") || cmd.contains("grabar") || cmd.contains("modo video") ||
            cmd.contains("abre video") || cmd.contains("abrir video") -> {
                val useFront = cmd.contains("frontal") || cmd.contains("selfie")
                openNativeCamera(front = useFront, video = true)
                speak("Abriendo cámara en modo video, señor.")
                handler.postDelayed({
                    JarvisAccessibilityService.instance?.tapShutterButton()
                }, 1800)
                return true
            }

            cmd.contains("detén la grabación") || cmd.contains("deten la grabacion") ||
            cmd.contains("para de grabar") || cmd.contains("detener video") -> {
                val acc = JarvisAccessibilityService.instance
                if (acc != null) {
                    acc.tapShutterButton()
                    speak("Grabación detenida, señor.")
                } else {
                    speak("Señor, active el servicio de accesibilidad para controlar el botón de grabación.")
                }
                return true
            }

            cmd.contains("toma la foto") || cmd.contains("tomar foto") ||
            cmd.contains("toma foto") || cmd.contains("saca la foto") ||
            cmd.contains("captura") -> {
                val acc = JarvisAccessibilityService.instance
                if (acc != null) {
                    acc.tapShutterButton()
                    speak("Listo, señor.")
                } else {
                    speak("Señor, active J.A.R.V.I.S. en Accesibilidad para poder presionar el botón de la cámara.")
                }
                return true
            }

            // --- 4. SALUDO RÁPIDO ---
            cmd == "jarvis" || cmd == "hola jarvis" || cmd == "hola" || cmd == "me escuchas" -> {
                speak(wakeReplies.random())
                return true
            }

            cmd == "gracias" || cmd == "gracias jarvis" -> {
                speak("Es un placer servirle, señor.")
                return true
            }

            // --- 5. CUALQUIER OTRA PREGUNTA -> GROQ AI ---
            cmd.length > 3 -> {
                askGroq(cmd)
                return true
            }
        }
        return false
    }

    private fun askGroq(question: String) {
        val apiKey = MainActivity.getSavedGroqKey(this)
        if (apiKey.isBlank()) {
            speak("Señor, no hay una clave de Groq configurada. Presione el botón Configurar clave Groq en la pantalla principal.")
            return
        }

        isSpeaking = true
        stopListeningTemporarily()

        Thread {
            try {
                val url = URL("https://api.groq.com/openai/v1/chat/completions")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Authorization", "Bearer $apiKey")
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("User-Agent", "JarvisAndroid/3.0")
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.doOutput = true

                val messages = JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put(
                            "content",
                            "Eres J.A.R.V.I.S., el asistente de voz elegante y servicial. " +
                            "Llama al usuario únicamente 'Señor'. Responde en español, de forma clara, " +
                            "natural y muy breve (máximo 2 oraciones) porque tu respuesta será leída en voz alta."
                        )
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", question)
                    })
                }

                val body = JSONObject().apply {
                    put("model", MainActivity.GROQ_MODEL)
                    put("messages", messages)
                    put("temperature", 0.6)
                    put("max_tokens", 120)
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(body.toString())
                    it.flush()
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val responseText = if (stream != null) {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                } else ""
                conn.disconnect()

                val reply = if (code in 200..299) {
                    val json = JSONObject(responseText)
                    json.getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                        .trim()
                } else {
                    handler.post {
                        Toast.makeText(this@JarvisService, "Groq HTTP $code: $responseText", Toast.LENGTH_LONG).show()
                    }
                    when (code) {
                        401 -> "Señor, la clave de Groq no es válida o fue desactivada. Puede cambiarla en Configurar clave Groq."
                        404 -> "Señor, el modelo de Groq no está disponible."
                        429 -> "Señor, se alcanzó el límite de peticiones de Groq."
                        else -> "Señor, Groq respondió con un error código $code."
                    }
                }

                handler.post { speak(reply) }
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "sin conexión"
                handler.post {
                    Toast.makeText(this@JarvisService, "Error Groq: $msg", Toast.LENGTH_LONG).show()
                    speak("Señor, hubo un error de conexión con Groq. Verifique su internet.")
                }
            }
        }.start()
    }

    private fun adjustVolume(direction: Int, steps: Int) {
        repeat(steps) {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                direction,
                AudioManager.FLAG_SHOW_UI
            )
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
        audioManager.dispatchMediaKeyEvent(down)
        audioManager.dispatchMediaKeyEvent(up)
    }

    private fun openNativeCamera(front: Boolean, video: Boolean) {
        try {
            val action = if (video) {
                MediaStore.INTENT_ACTION_VIDEO_CAMERA
            } else {
                MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
            }
            val intent = Intent(action).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (front) {
                    putExtra("android.intent.extras.CAMERA_FACING", 1)
                    putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                    putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
                } else {
                    putExtra("android.intent.extras.CAMERA_FACING", 0)
                    putExtra("android.intent.extras.LENS_FACING_BACK", 1)
                }
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "No se pudo abrir la cámara del teléfono", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        MainActivity.isServiceRunning = false
        isListeningEnabled = false
        isSpeaking = false
        forceListenOnce = false
        handler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        tts?.shutdown()
        bubbleView?.let { windowManager?.removeView(it) }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
