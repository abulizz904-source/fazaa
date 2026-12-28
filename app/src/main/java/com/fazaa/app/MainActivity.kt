package com.fazaa.app

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.provider.Settings
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.*
import android.view.Gravity
import java.util.*

private const val SECRET = "يا هدهد"

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.gravity = Gravity.CENTER
        val text = TextView(this)
        text.text = "فزعة\nاضغط تشغيل، وبعدها قول: يا فزعة افتح واتساب"
        text.textSize = 24f
        text.gravity = Gravity.CENTER
        val btn = Button(this)
        btn.text = "تشغيل الاستماع"
        btn.textSize = 22f
        btn.setOnClickListener {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
                val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"))
                startActivity(i)
                text.text = "فعل إذن الظهور فوق التطبيقات\nوبعدها ارجع واضغط تشغيل مرة ثانية"
                return@setOnClickListener
            }
            val i = Intent(this, ListenService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            text.text = "فزعة تسمعك الآن\nقول: يا فزعة افتح واتساب"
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
    private var sleeping = false
    private var torchOn = false
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel("fazaa", "فزعة", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
            val ch2 = NotificationChannel("fazaa_open", "فتح التطبيقات",
                NotificationManager.IMPORTANCE_HIGH)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch2)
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

    private fun muteBeep(mute: Boolean) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0)
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, dir, 0)
        } catch (e: Exception) {}
    }

    private fun listen() {
        if (speaking) return
        muteBeep(true)
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        try { sr?.startListening(i) } catch (e: Exception) { muteBeep(false); restart(1000) }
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
        muteBeep(false)
        update(msg); speaking = true
        try { sr?.cancel() } catch (e: Exception) {}
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "fazaa1")
        handler.postDelayed({ if (speaking) { speaking = false; listen() } }, 6000)
    }

    override fun onResults(results: Bundle?) {
        muteBeep(false)
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull() ?: ""
        if (heard.isNotBlank()) handle(heard)
        if (!speaking) restart(500)
    }

    private fun clean(s: String) = s.replace("ة", "ه").replace("إ", "ا")
        .replace("أ", "ا").replace("آ", "ا").trim()

    private fun handle(heard: String) {
        val h = clean(heard)
        update("سمعت: $heard")
        if (h.contains(clean(SECRET)) || h.replace(" ", "").contains(clean(SECRET).replace(" ", ""))) {
            sleeping = !sleeping
            awakeUntil = 0
            speak(if (sleeping) "تمام، بنام" else "صحيت، سم آمر")
            return
        }
        if (sleeping) return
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

    private fun launch(i: Intent, name: String) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try {
            startActivity(i)
        } catch (e: Exception) {}
        try {
            val pi = PendingIntent.getActivity(this, name.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26)
                Notification.Builder(this, "fazaa_open") else Notification.Builder(this)
            val n = b.setContentTitle("فزعة").setContentText("فتحت $name")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setFullScreenIntent(pi, true).setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(2, n)
        } catch (e: Exception) {}
        speak("تم، فتحت $name")
    }

    private fun openApp(pkg: String, name: String): Boolean {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launch(i, name)
        return true
    }

    private fun reply(cmd: String) {
        when {
            cmd.contains("واتس") -> if (!openApp("com.whatsapp", "الواتساب"))
                speak("ما لقيت الواتساب")
            cmd.contains("يوتيوب") -> if (!openApp("com.google.android.youtube", "اليوتيوب"))
                speak("ما لقيت اليوتيوب")
            cmd.contains("كاميرا") || cmd.contains("الكاميره") ->
                launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE), "الكاميرا")
            cmd.contains("ملفات") || cmd.contains("الملفات") -> {
                val i = Intent(Intent.ACTION_GET_CONTENT); i.type = "*/*"
                launch(i, "الملفات")
            }
            cmd.contains("صور") || cmd.contains("الصور") || cmd.contains("الاستديو") -> {
                val i = Intent(Intent.ACTION_VIEW); i.type = "image/*"
                launch(i, "الصور")
            }
            cmd.contains("اعدادات") || cmd.contains("الاعدادات") ->
                launch(Intent(Settings.ACTION_SETTINGS), "الإعدادات")
            cmd.contains("الرئيسيه") || cmd.contains("اخرج") -> {
                val i = Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_HOME)
                launch(i, "الرئيسية")
            }
            cmd.contains("ارفع الصوت") || cmd.contains("علي الصوت") -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                speak("تم، رفعت الصوت")
            }
            cmd.contains("اخفض الصوت") || cmd.contains("نقص الصوت") || cmd.contains("وطي الصوت") -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                speak("تم، خفضت الصوت")
            }
            cmd.contains("كشاف") || cmd.contains("فلاش") -> {
                try {
                    val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    torchOn = !torchOn
                    cm.setTorchMode(cm.cameraIdList[0], torchOn)
                    speak(if (torchOn) "تم، شغلت الكشاف" else "تم، طفيت الكشاف")
                } catch (e: Exception) { speak("ما قدرت اشغل الكشاف") }
            }
            cmd.contains("ارجع") || cmd.contains("رجوع") || cmd.contains("انزل") || cmd.contains("اطلع") ->
                speak("ذا الأمر يحتاج إمكانية الوصول، بنفعله في الخطوة الجاية")
            cmd.contains("كيف حالك") || cmd.contains("كيفك") || cmd.contains("اخبارك") ->
                speak("الحمد لله بخير، انت كيف حالك")
            cmd.contains("صباح") -> speak("صباح النور والسرور")
            cmd.contains("مساء") -> speak("مساء النور، هلا فيك")
            cmd.contains("شكرا") -> speak("العفو، تحت أمرك")
            cmd.contains("السلام") || cmd.contains("سلام") -> speak("وعليكم السلام، هلا فيك")
            cmd.contains("هلا") || cmd.contains("مرحبا") -> speak("هلا وغلا، سم آمر")
            cmd.contains("الوقت") || cmd.contains("الساعه") -> {
                val c = Calendar.getInstance()
                speak("الساعة ${c.get(Calendar.HOUR)} و ${c.get(Calendar.MINUTE)} دقيقة")
            }
            cmd.contains("اسمك") -> speak("أنا فزعة، تحت أمرك")
            cmd.contains("من انت") -> speak("أنا فزعة، مساعدك الصوتي")
            cmd.contains("ايش تقدر") || cmd.contains("وش تقدر") ->
                speak("اقدر افتح واتساب ويوتيوب وكاميرا وملفات وصور وإعدادات، وارفع الصوت واشغل الكشاف")
            cmd.contains("نكت") -> speak("مرة واحد اشترى نظارة شمسية، صار يشوف الدنيا سودا وهو مبسوط")
            cmd.contains("تعبان") -> speak("سلامتك، ارتاح شوية وأنا جنبك")
            cmd.contains("جوعان") -> speak("بالعافية مقدما، ايش ناوي تاكل")
            cmd.contains("احبك") -> speak("وأنا بعد، الله يسعدك")
            cmd.contains("مع السلامه") || cmd.contains("باي") -> speak("مع السلامة، نادني متى ما احتجتني")
            else -> speak("سمعتك تقول $cmd، علمني ايش ارد عليها وبضيفها")
        }
    }

    override fun onError(error: Int) { muteBeep(false); if (!speaking) restart(800) }
    override fun onReadyForSpeech(p: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(v: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(p: Bundle?) {}
    override fun onEvent(t: Int, p: Bundle?) {}

    override fun onDestroy() {
        muteBeep(false)
        handler.removeCallbacksAndMessages(null)
        sr?.destroy(); tts?.shutdown()
        super.onDestroy()
    }
}
