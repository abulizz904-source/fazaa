package com.fazaa.app

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.os.*
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.*
import android.view.Gravity
import java.util.*

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.gravity = Gravity.CENTER
        val text = TextView(this)
        text.text = "فزعة\nاضغط تشغيل، وبعدها قول: يا فزعة"
        text.textSize = 24f
        text.gravity = Gravity.CENTER
        val btn = Button(this)
        btn.text = "تشغيل الاستماع"
        btn.textSize = 22f
        btn.setOnClickListener {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)
            val i = Intent(this, ListenService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            text.text = "فزعة تسمعك الآن\nقول: يا فزعة"
        }
        val stop = Button(this)
        stop.text = "إيقاف"
        stop.setOnClickListener {
            stopService(Intent(this, ListenService::class.java))
            text.text = "توقف الاستماع"
        }
        layout.addView(text); layout.addView(btn); layout.addView(stop)
        setContentView(layout)
    }
}

class ListenService : Service(), RecognitionListener, TextToSpeech.OnInitListener {
    private var sr: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var awakeUntil = 0L
    private var speaking = false
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel("fazaa", "فزعة", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        startForeground(1, notif("فزعة تسمعك... قول يا فزعة"))
        tts = TextToSpeech(this, this)
        sr = SpeechRecognizer.createSpeechRecognizer(this)
        sr?.setRecognitionListener(this)
        handler.postDelayed({ listen() }, 800)
    }

    private fun notif(msg: String): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, "fazaa") else Notification.Builder(this)
        return b.setContentTitle("فزعة").setContentText(msg)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
    }

    private fun update(msg: String) {
        getSystemService(NotificationManager::class.java).notify(1, notif(msg))
    }

    private fun listen() {
        if (speaking) return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        try { sr?.startListening(i) } catch (e: Exception) { restart(1000) }
    }

    private fun restart(delay: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ listen() }, delay)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ar")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { speaking = true }
                override fun onDone(id: String?) { speaking = false; restart(400) }
                override fun onError(id: String?) { speaking = false; restart(400) }
            })
        }
    }

    private fun speak(msg: String) {
        update(msg); speaking = true
        try { sr?.cancel() } catch (e: Exception) {}
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "fazaa1")
        handler.postDelayed({ if (speaking) { speaking = false; listen() } }, 6000)
    }

    override fun onResults(results: Bundle?) {
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull() ?: ""
        if (heard.isNotBlank()) handle(heard)
        if (!speaking) restart(500)
    }

    private fun handle(heard: String) {
        update("سمعت: $heard")
        val h = heard.replace("ة", "ه")
        val now = System.currentTimeMillis()
        when {
            h.contains("فزعه") -> {
                awakeUntil = now + 20000
                val cmd = h.substringAfter("فزعه").trim()
                if (cmd.length > 2) reply(cmd) else speak("سم، آمر")
            }
            now < awakeUntil -> { awakeUntil = now + 20000; reply(h) }
        }
    }

    private fun reply(cmd: String) {
        when {
            cmd.contains("السلام") || cmd.contains("سلام") -> speak("وعليكم السلام، هلا فيك")
            cmd.contains("الوقت") || cmd.contains("الساعه") -> {
                val c = Calendar.getInstance()
                speak("الساعة ${c.get(Calendar.HOUR)} و ${c.get(Calendar.MINUTE)} دقيقة")
            }
            cmd.contains("اسمك") -> speak("أنا فزعة، تحت أمرك")
            else -> speak("سمعتك تقول $cmd")
        }
    }

    override fun onError(error: Int) { if (!speaking) restart(800) }
    override fun onReadyForSpeech(p: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(v: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(p: Bundle?) {}
    override fun onEvent(t: Int, p: Bundle?) {}

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        sr?.destroy(); tts?.shutdown()
        super.onDestroy()
    }
}
