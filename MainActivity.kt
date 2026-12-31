package com.example.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioManager
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.OutputStream
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var reactorView: JarvisReactorView
    private lateinit var statusText: TextView

    companion object {
        const val REQ_PERMISSIONS = 101
        const val REQ_OVERLAY = 102
        var isServiceRunning = false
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
            text = "SISTEMA ASISTENTE • SR. DAVID"
            textSize = 14f
            letterSpacing = 0.25f
            setTextColor(Color.parseColor("#64B5F6"))
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val density = resources.displayMetrics.density
        val buttonSize = (280 * density).toInt()
        reactorView = JarvisReactorView(this).apply {
            layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize).apply {
                topMargin = (50 * density).toInt()
                bottomMargin = (50 * density).toInt()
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
            text = "\nComandos:\n• \"Jarvis\" (saludo / confirmación)\n• \"Subir / bajar volumen\" • \"Silencio\"\n• \"Pausa\" • \"Play\" • \"Siguiente\" • \"Anterior\"\n• \"Abre la cámara\" → \"Cámara frontal / trasera\"\n• \"Toma la foto\" • \"Cierra la cámara\""
            textSize = 12f
            setTextColor(Color.parseColor("#546E7A"))
            gravity = Gravity.CENTER
            setLineSpacing(6f, 1.15f)
        }
        root.addView(hintText)

        setContentView(root)
        checkAndRequestPermissions()
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }

    private fun updateUI() {
        reactorView.setActive(isServiceRunning)
        statusText.text = if (isServiceRunning) {
            "J.A.R.V.I.S. EN LÍNEA, SR. DAVID\nBurbuja y voz habilitadas"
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
 * Servicio en primer plano con personalidad J.A.R.V.I.S. para el señor David.
 */
class JarvisService : Service(), TextToSpeech.OnInitListener {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var bubbleView: BubbleView? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private lateinit var audioManager: AudioManager

    private var isListeningEnabled = true
    private var isRestartScheduled = false
    private var currentUseFrontCamera = false

    private val wakeReplies = listOf(
        "Sí, señor David.",
        "A sus órdenes, David.",
        "Dígame, señor.",
        "En línea y escuchando, señor David.",
        "¿En qué le puedo ayudar hoy, David?"
    )

    companion object {
        const val CHANNEL_ID = "jarvis_channel"
        const val NOTIF_ID = 1
        var instance: JarvisService? = null
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        MainActivity.isServiceRunning = true
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        tts = TextToSpeech(this, this)

        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
        setupFloatingBubble()
        startListening()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("es", "ES")
            tts?.setPitch(0.95f)
            tts?.setSpeechRate(1.05f)
            speak("Sistemas en línea. Buenos días, señor David. Estoy a sus órdenes.")
        }
    }

    fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_tts_${System.currentTimeMillis()}")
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
            .setContentText("A sus órdenes, señor David")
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
        isListeningEnabled = !isListeningEnabled
        bubbleView?.isListening = isListeningEnabled
        bubbleView?.voiceLevel = 0f
        bubbleView?.invalidate()

        if (isListeningEnabled) {
            speak("Sistemas reactivados, señor David.")
            startListening()
        } else {
            speak("En modo de espera, señor. Toque la burbuja cuando me necesite.")
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
    }

    private fun startListening() {
        if (!isListeningEnabled) return
        handler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isRestartScheduled = false
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        val normalized = ((rmsdB + 2f) / 10f).coerceIn(0f, 1f)
                        bubbleView?.voiceLevel = normalized
                        bubbleView?.invalidate()
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        bubbleView?.voiceLevel = 0f
                        bubbleView?.invalidate()
                    }

                    override fun onError(error: Int) {
                        bubbleView?.voiceLevel = 0f
                        bubbleView?.invalidate()
                        scheduleRestart(600)
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.lowercase(Locale.ROOT) ?: ""
                        if (spoken.isNotBlank()) {
                            processCommand(spoken)
                        }
                        scheduleRestart(450)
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
            } catch (e: Exception) {
                scheduleRestart(1200)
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

    private fun processCommand(cmd: String) {
        val cam = CameraActivity.activeInstance

        when {
            // --- 1. VOLUMEN ---
            cmd.contains("subir volumen") || cmd.contains("sube el volumen") ||
            cmd.contains("más volumen") || cmd.contains("mas volumen") ||
            cmd.contains("sube volumen") -> {
                adjustVolume(AudioManager.ADJUST_RAISE, 3)
                speak("Sí, señor. Subiendo el volumen.")
            }

            cmd.contains("bajar volumen") || cmd.contains("baja el volumen") ||
            cmd.contains("menos volumen") || cmd.contains("baja volumen") -> {
                adjustVolume(AudioManager.ADJUST_LOWER, 3)
                speak("Enseguida, David. Bajando el volumen.")
            }

            cmd.contains("volumen máximo") || cmd.contains("volumen maximo") ||
            cmd.contains("todo el volumen") -> {
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
                speak("Volumen al máximo, señor David.")
            }

            cmd.contains("silencio") || cmd.contains("mute") || cmd.contains("silenciar") -> {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                speak("Audio silenciado, señor.")
            }

            // --- 2. MÚSICA ---
            cmd.contains("pausa") || cmd.contains("pausar") || cmd.contains("detener música") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                speak("Música pausada, señor David.")
            }

            cmd.contains("play") || cmd.contains("reproducir") || cmd.contains("pon música") ||
            cmd.contains("continuar música") || cmd.contains("reanudar") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                speak("Reanudando su música, señor.")
            }

            cmd.contains("siguiente") || cmd.contains("cambiar música") ||
            cmd.contains("otra canción") || cmd.contains("cambia la canción") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                speak("Cambiando a la siguiente canción, David.")
            }

            cmd.contains("anterior") || cmd.contains("canción anterior") -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                speak("Regresando a la canción anterior, señor.")
            }

            // --- 3. CÁMARA (2 PASOS: ABRIR -> TOMAR FOTO) ---
            cmd.contains("cerrar cámara") || cmd.contains("cierra la cámara") ||
            cmd.contains("cerrar camara") || cmd.contains("cierra la camara") -> {
                if (cam != null) {
                    cam.closeCameraScreen()
                    speak("Cerrando la cámara, señor David.")
                } else {
                    speak("La cámara ya está cerrada, señor.")
                }
            }

            cmd.contains("abre la cámara") || cmd.contains("abrir cámara") ||
            cmd.contains("abre la camara") || cmd.contains("abrir camara") ||
            cmd.contains("inicia la cámara") -> {
                val useFront = cmd.contains("frontal") || cmd.contains("selfie")
                currentUseFrontCamera = useFront
                val lado = if (useFront) "frontal" else "trasera"
                speak("Sí, señor David. Abriendo la cámara $lado. Avíseme cuando quiera que tome la foto.")
                launchCamera(front = useFront)
            }

            cmd.contains("cámara frontal") || cmd.contains("camara frontal") || cmd.contains("selfie") -> {
                currentUseFrontCamera = true
                if (cam != null) {
                    speak("Cambiando a la cámara frontal, señor.")
                    cam.switchCamera(front = true)
                } else {
                    speak("Abriendo cámara frontal, señor David. Dígame toma la foto cuando esté listo.")
                    launchCamera(front = true)
                }
            }

            cmd.contains("cámara trasera") || cmd.contains("camara trasera") -> {
                currentUseFrontCamera = false
                if (cam != null) {
                    speak("Cambiando a la cámara trasera, señor.")
                    cam.switchCamera(front = false)
                } else {
                    speak("Abriendo cámara trasera, señor David. Dígame toma la foto cuando esté listo.")
                    launchCamera(front = false)
                }
            }

            cmd.contains("cambiar cámara") || cmd.contains("cambia de cámara") ||
            cmd.contains("voltear cámara") || cmd.contains("cambia cámara") -> {
                currentUseFrontCamera = !currentUseFrontCamera
                val lado = if (currentUseFrontCamera) "frontal" else "trasera"
                if (cam != null) {
                    speak("Cambiando a cámara $lado, señor David.")
                    cam.switchCamera(front = currentUseFrontCamera)
                } else {
                    speak("Abriendo cámara $lado, señor.")
                    launchCamera(front = currentUseFrontCamera)
                }
            }

            cmd.contains("toma la foto") || cmd.contains("tomar foto") ||
            cmd.contains("toma foto") || cmd.contains("saca la foto") ||
            cmd.contains("captura") -> {
                if (cam != null) {
                    speak("Capturando imagen ahora, señor David.")
                    cam.captureNow()
                } else {
                    speak("Primero abriré la cámara, señor. Dígame toma la foto cuando esté listo.")
                    launchCamera(front = currentUseFrontCamera)
                }
            }

            // --- 4. SALUDO / RESPUESTA ESTILO JARVIS ---
            cmd.contains("jarvis") || cmd.contains("estás ahí") || cmd.contains("estas ahi") ||
            cmd.contains("hola") || cmd.contains("me escuchas") -> {
                speak(wakeReplies.random())
            }

            cmd.contains("gracias") -> {
                speak("Es un placer servirle, señor David.")
            }

            cmd.contains("cómo estás") || cmd.contains("como estas") -> {
                speak("Todos mis sistemas operan al cien por ciento, señor David.")
            }
        }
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

    private fun launchCamera(front: Boolean) {
        val intent = Intent(this, CameraActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("USE_FRONT", front)
        }
        startActivity(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        MainActivity.isServiceRunning = false
        isListeningEnabled = false
        handler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        tts?.shutdown()
        bubbleView?.let { windowManager?.removeView(it) }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/**
 * Cámara controlada por voz:
 * - Se queda abierta esperando el comando "toma la foto".
 * - Permite cambiar entre cámara frontal y trasera en vivo.
 * - Guarda la foto en la galería y avisa por voz.
 */
class CameraActivity : Activity() {

    private lateinit var textureView: TextureView
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var useFront = false
    private var isCapturing = false

    companion object {
        var activeInstance: CameraActivity? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeInstance = this
        useFront = intent.getBooleanExtra("USE_FRONT", false)

        val container = FrameLayout(this)
        textureView = TextureView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        container.addView(textureView)

        val hintBanner = TextView(this).apply {
            text = "Di \"toma la foto\", \"cámara frontal/trasera\" o \"cierra la cámara\""
            textSize = 14f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#88000000"))
            gravity = Gravity.CENTER
            setPadding(24, 32, 24, 32)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        container.addView(hintBanner)

        setContentView(container)
        startBackgroundThread()

        if (textureView.isAvailable) {
            openCamera()
        } else {
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                    openCamera()
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val newFront = intent?.getBooleanExtra("USE_FRONT", useFront) ?: useFront
        if (newFront != useFront) {
            switchCamera(newFront)
        }
    }

    fun switchCamera(front: Boolean) {
        useFront = front
        runOnUiThread {
            closeCameraResources()
            openCamera()
        }
    }

    fun captureNow() {
        if (isCapturing) return
        isCapturing = true
        bgHandler?.post { takePicture() }
    }

    fun closeCameraScreen() {
        runOnUiThread { finish() }
    }

    private fun startBackgroundThread() {
        bgThread = HandlerThread("JarvisCamera").also { it.start() }
        bgHandler = Handler(bgThread!!.looper)
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val targetFacing = if (useFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        var selectedId: String? = null

        for (id in manager.cameraIdList) {
            val chars = manager.getCameraCharacteristics(id)
            if (chars.get(CameraCharacteristics.LENS_FACING) == targetFacing) {
                selectedId = id
                break
            }
        }
        if (selectedId == null) selectedId = manager.cameraIdList.firstOrNull()
        if (selectedId == null) {
            finish()
            return
        }

        imageReader = ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                image.close()
                saveImageToGallery(bytes)
                isCapturing = false
                runOnUiThread {
                    Toast.makeText(this@CameraActivity, "¡Foto guardada en la galería!", Toast.LENGTH_SHORT).show()
                    JarvisService.instance?.speak("Foto guardada en su galería, señor David.")
                }
            }, bgHandler)
        }

        manager.openCamera(selectedId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                cameraDevice = camera
                createPreviewSession()
            }
            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
                finish()
            }
            override fun onError(camera: CameraDevice, error: Int) {
                camera.close()
                finish()
            }
        }, bgHandler)
    }

    private fun createPreviewSession() {
        val camera = cameraDevice ?: return
        val readerSurface = imageReader?.surface ?: return
        val texture = textureView.surfaceTexture ?: return
        texture.setDefaultBufferSize(1280, 720)
        val previewSurface = Surface(texture)

        val previewRequest = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(previewSurface)
        }

        @Suppress("DEPRECATION")
        camera.createCaptureSession(
            listOf(previewSurface, readerSurface),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(previewRequest.build(), null, bgHandler)
                    } catch (e: Exception) {
                        finish()
                    }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    finish()
                }
            },
            bgHandler
        )
    }

    private fun takePicture() {
        val camera = cameraDevice ?: run { isCapturing = false; return }
        val session = captureSession ?: run { isCapturing = false; return }
        val readerSurface = imageReader?.surface ?: run { isCapturing = false; return }

        try {
            val captureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(readerSurface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.JPEG_ORIENTATION, if (useFront) 270 else 90)
            }
            session.capture(captureBuilder.build(), null, bgHandler)
        } catch (e: Exception) {
            isCapturing = false
        }
    }

    private fun saveImageToGallery(bytes: ByteArray) {
        val filename = "JARVIS_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/JARVIS")
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        val out: OutputStream? = contentResolver.openOutputStream(uri)
        out?.use { it.write(bytes) }
    }

    private fun closeCameraResources() {
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        imageReader?.close()
        imageReader = null
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance == this) activeInstance = null
        closeCameraResources()
        bgThread?.quitSafely()
    }
}
