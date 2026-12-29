package com.example.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * J.A.R.V.I.S. para Android (Nativo en Kotlin)
 * Controla el sistema del teléfono con la voz y responde con Groq AI.
 *
 * IMPORTANTE: Agrega estos permisos en tu archivo AndroidManifest.xml (antes de <application>):
 * <uses-permission android:name="android.permission.INTERNET" />
 * <uses-permission android:name="android.permission.RECORD_AUDIO" />
 * <uses-permission android:name="android.permission.CAMERA" />
 */
class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    // =========================================================================
    // CONFIGURACIÓN PRINCIPAL
    // =========================================================================
    private val groqApiKey = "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"
    private var activeModel = "llama-3.1-8b-instant"

    // Componentes de voz y sistema
    private lateinit var tts: TextToSpeech
    private lateinit var speechRecognizer: SpeechRecognizer
    private lateinit var audioManager: AudioManager
    private lateinit var cameraManager: CameraManager
    private var cameraId: String? = null
    private var linternaEncendida = false

    // Interfaz sencilla creada por código (sin necesidad de editar XML)
    private lateinit var txtEstado: TextView
    private lateinit var txtHistorial: TextView
    private lateinit var btnHablar: Button
    private lateinit var scrollHistorial: ScrollView

    private val REQUEST_PERMISSIONS = 101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Crear interfaz visual futurista directamente en Kotlin
        construirInterfaz()

        // 2. Inicializar servicios del sistema Android
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            cameraId = cameraManager.cameraIdList.firstOrNull()
        } catch (e: Exception) {
            agregarLog("[ERROR]", "No se detectó cámara/linterna: ${e.message}")
        }

        // 3. Inicializar Text-To-Speech (voz de Jarvis)
        tts = TextToSpeech(this, this)

        // 4. Solicitar permisos de Micrófono y Cámara (para linterna)
        solicitarPermisos()

        // 5. Inicializar reconocimiento de voz
        configurarReconocimientoVoz()

        // 6. Buscar automáticamente un modelo de chat disponible en tu cuenta de Groq
        detectarModeloGroq()
    }

    private fun construirInterfaz() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF030712.toInt())
            setPadding(48, 80, 48, 60)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val titulo = TextView(this).apply {
            text = "J.A.R.V.I.S."
            textSize = 32f
            setTextColor(0xFF00F0FF.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 16)
        }

        txtEstado = TextView(this).apply {
            text = "EN LÍNEA • PULSA EL BOTÓN PARA HABLAR"
            textSize = 13f
            setTextColor(0xFF67E8F9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 32)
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
            text = "[SISTEMA] J.A.R.V.I.S. inicializado.\n"
            textSize = 15f
            setTextColor(0xFFE0F7FF.toInt())
            setLineSpacing(6f, 1.15f)
        }
        scrollHistorial.addView(txtHistorial)

        btnHablar = Button(this).apply {
            text = "🎤  HABLAR CON JARVIS"
            textSize = 16f
            setTextColor(0xFF030712.toInt())
            setBackgroundColor(0xFF00F0FF.toInt())
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                160
            )
            params.topMargin = 36
            layoutParams = params
            setOnClickListener { iniciarEscucha() }
        }

        layout.addView(titulo)
        layout.addView(txtEstado)
        layout.addView(scrollHistorial)
        layout.addView(btnHablar)
        setContentView(layout)
    }

    private fun solicitarPermisos() {
        val permisos = arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        val faltantes = permisos.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (faltantes.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, faltantes.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("es", "ES")
            tts.setSpeechRate(1.0f)
            hablar("Todos los sistemas en línea en su teléfono, señor.")
        }
    }

    private fun hablar(texto: String) {
        runOnUiThread {
            agregarLog("[J.A.R.V.I.S.]", texto)
        }
        tts.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "jarvis_tts")
    }

    private fun agregarLog(etiqueta: String, mensaje: String) {
        runOnUiThread {
            txtHistorial.append("\n$etiqueta: $mensaje\n")
            scrollHistorial.post { scrollHistorial.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    // =========================================================================
    // RECONOCIMIENTO DE VOZ NATIVO DE ANDROID
    // =========================================================================
    private fun configurarReconocimientoVoz() {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                txtEstado.text = "ESCUCHANDO... HABLA AHORA"
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                txtEstado.text = "PROCESANDO..."
            }

            override fun onError(error: Int) {
                txtEstado.text = "EN LÍNEA • PULSA PARA HABLAR"
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val texto = matches?.firstOrNull()
                txtEstado.text = "EN LÍNEA • PULSA PARA HABLAR"
                if (!texto.isNullOrBlank()) {
                    agregarLog("[TÚ]", texto)
                    procesarComando(texto)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
    }

    private fun iniciarEscucha() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            solicitarPermisos()
            return
        }
        tts.stop()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Habla con J.A.R.V.I.S.")
        }
        speechRecognizer.startListening(intent)
    }

    // =========================================================================
    // CONTROL REAL DEL SISTEMA ANDROID
    // =========================================================================
    private fun procesarComando(texto: String) {
        val cmd = texto.lowercase(Locale.ROOT).trim()

        // 1. Control de volumen del teléfono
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

        // 2. Linterna
        if (cmd.contains("linterna") || cmd.contains("luz") || cmd.contains("flash")) {
            val encender = !(cmd.contains("apag") || cmd.contains("desactiv"))
            alternarLinterna(encender)
            return
        }

        // 3. Hora y fecha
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

        // 4. Abrir aplicaciones y ajustes del teléfono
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
            val intent = packageManager.getLaunchIntentForPackage("com.whatsapp")
            if (intent != null) {
                startActivity(intent)
                hablar("Abriendo WhatsApp, señor.")
            } else {
                hablar("No encontré WhatsApp instalado en este teléfono, señor.")
            }
            return
        }
        if (cmd.contains("configuración") || cmd.contains("configuracion") || cmd.contains("ajustes")) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
            hablar("Abriendo los ajustes del teléfono, señor.")
            return
        }
        if (cmd.contains("wifi") || cmd.contains("wi-fi")) {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            hablar("Abriendo configuración de Wi-Fi, señor.")
            return
        }
        if (cmd.contains("bluetooth")) {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            hablar("Abriendo configuración de Bluetooth, señor.")
            return
        }

        // 5. Si no es comando del sistema, preguntar a Groq AI
        consultarGroq(texto)
    }

    private fun alternarLinterna(encender: Boolean) {
        try {
            val id = cameraId ?: return
            cameraManager.setTorchMode(id, encender)
            linternaEncendida = encender
            hablar(if (encender) "Linterna encendida, señor." else "Linterna apagada, señor.")
        } catch (e: Exception) {
            hablar("No pude controlar la linterna en este dispositivo, señor.")
        }
    }

    private fun abrirUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    // =========================================================================
    // CONEXIÓN DIRECTA A GROQ AI (DETECCIÓN AUTOMÁTICA DE MODELO)
    // =========================================================================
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
                            agregarLog("[GROQ]", "Modelo activo: $activeModel")
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                agregarLog("[GROQ]", "Usando modelo por defecto: $activeModel")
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
                        put("content", "Eres J.A.R.V.I.S., el asistente de Tony Stark. Responde siempre en español, elegante, breve (máximo 2 oraciones cortas para leer en voz alta) y trata al usuario de 'señor'.")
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
                    agregarLog("[ERROR GROQ]", jsonText)
                    hablar("Hay una interferencia en la conexión con Groq, señor.")
                }
            } catch (e: Exception) {
                agregarLog("[ERROR RED]", e.message ?: "Error desconocido")
                hablar("No hay conexión con Groq en este momento, señor.")
            }
        }
    }

    override fun onDestroy() {
        tts.stop()
        tts.shutdown()
        speechRecognizer.destroy()
        super.onDestroy()
    }
}
