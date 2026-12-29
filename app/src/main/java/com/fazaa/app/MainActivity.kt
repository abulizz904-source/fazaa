package com.fazaa.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.AlarmClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.SmsManager
import android.view.Gravity
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

private const val SECRET = "يا هدهد"

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.gravity = Gravity.CENTER
        layout.setBackgroundColor(Color.parseColor("#0B1220"))
        layout.setPadding(40, 40, 40, 40)
        val face = TextView(this)
        face.text = "🤖"
        face.textSize = 90f
        face.gravity = Gravity.CENTER
        val circle = GradientDrawable()
        circle.shape = GradientDrawable.OVAL
        circle.setColor(Color.parseColor("#123A5F"))
        circle.setStroke(6, Color.parseColor("#35C4FF"))
        face.background = circle
        layout.addView(face, LinearLayout.LayoutParams(420, 420))
        val text = TextView(this)
        text.text = "كيو\nقول: كيو، وبعدها أمرك"
        text.textSize = 26f
        text.setTextColor(Color.WHITE)
        text.gravity = Gravity.CENTER
        val btn = Button(this)
        btn.text = "تشغيل كيو"
        btn.textSize = 22f
        btn.setOnClickListener {
            val perms = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.SEND_SMS
            )
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                text.text = "فعل إذن الظهور فوق التطبيقات\nوبعدها ارجع واضغط تشغيل مرة ثانية"
                return@setOnClickListener
            }
            val i = Intent(this, ListenService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            text.text = "كيو يسمعك الآن\nقول: كيو"
        }
        val access = Button(this)
        access.text = "تفعيل التحكم بالشاشة"
        access.textSize = 20f
        access.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        val stop = Button(this)
        stop.text = "إيقاف"
        stop.setOnClickListener {
            stopService(Intent(this, ListenService::class.java))
            text.text = "توقف كيو"
        }
        layout.addView(text); layout.addView(btn); layout.addView(access); layout.addView(stop)
        setContentView(layout)
    }
}

class FazaaAccess : AccessibilityService() {
    companion object { var instance: FazaaAccess? = null }
    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun swipeDir(dir: String) {
        val m = resources.displayMetrics
        val cx = m.widthPixels / 2f
        val cy = m.heightPixels / 2f
        val p = Path()
        when (dir) {
            "up" -> { p.moveTo(cx, m.heightPixels * 0.78f); p.lineTo(cx, m.heightPixels * 0.22f) }
            "down" -> { p.moveTo(cx, m.heightPixels * 0.22f); p.lineTo(cx, m.heightPixels * 0.78f) }
            "left" -> { p.moveTo(m.widthPixels * 0.85f, cy); p.lineTo(m.widthPixels * 0.15f, cy) }
            else -> { p.moveTo(m.widthPixels * 0.15f, cy); p.lineTo(m.widthPixels * 0.85f, cy) }
        }
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 320)).build(), null, null)
    }

    fun tapAt(x: Float, y: Float, duration: Long = 80) {
        val p = Path(); p.moveTo(x, y)
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, duration)).build(), null, null)
    }

    fun tap() {
        val m = resources.displayMetrics
        tapAt(m.widthPixels / 2f, m.heightPixels / 2f)
    }

    fun doubleTap() {
        tap()
        Handler(Looper.getMainLooper()).postDelayed({ tap() }, 220)
    }

    private fun clean(s: String) = s.replace("ة", "ه").replace("إ", "ا")
        .replace("أ", "ا").replace("آ", "ا").replace("ى", "ي")
        .lowercase().trim()

    private fun collect(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        out.add(node)
        for (i in 0 until node.childCount) collect(node.getChild(i), out)
    }

    private fun allNodes(): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        collect(rootInActiveWindow, out)
        return out
    }

    fun screenTexts(): List<String> {
        val result = mutableListOf<String>()
        for (n in allNodes()) {
            val t = (n.text ?: n.contentDescription)?.toString()?.trim() ?: continue
            if (t.length > 1 && !result.contains(t)) result.add(t)
        }
        return result
    }

    fun clickText(target: String, longPress: Boolean = false): Boolean {
        val t = clean(target)
        if (t.isEmpty()) return false
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        for (n in allNodes()) {
            val raw = (n.text ?: n.contentDescription)?.toString() ?: continue
            val label = clean(raw)
            if (label.isEmpty()) continue
            val score = when {
                label == t -> 100
                label.startsWith(t) -> 80
                label.contains(t) -> 60
                t.contains(label) && label.length > 2 -> 40
                else -> 0
            }
            if (score > bestScore) { bestScore = score; best = n }
        }
        val n = best ?: return false
        val r = Rect(); n.getBoundsInScreen(r)
        if (longPress) {
            if (r.width() > 0) { tapAt(r.centerX().toFloat(), r.centerY().toFloat(), 700); return true }
            return false
        }
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
        }
        if (r.width() > 0 && r.height() > 0) {
            tapAt(r.centerX().toFloat(), r.centerY().toFloat())
            return true
        }
        return false
    }

    fun typeText(text: String): Boolean {
        val focus = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun focusedAction(action: Int): Boolean {
        val focus = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return focus.performAction(action)
    }

    fun scrollNode(forward: Boolean): Boolean {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        for (n in allNodes()) if (n.isScrollable && n.performAction(action)) return true
        return false
    }

    fun currentPackage(): String? = rootInActiveWindow?.packageName?.toString()
}

class ListenService : Service(), RecognitionListener, TextToSpeech.OnInitListener {
    private var sr: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var awakeUntil = 0L
    private var speaking = false
    private var sleeping = false
    private var torchOn = false
    private var pending: String? = null
    private var pendingName = ""
    private var pendingNumber = ""
    private var pendingText = ""
    private val handler = Handler(Looper.getMainLooper())

    private val wakeWords = listOf("يا كيو", "كي يو", "كيوه", "كيو", "فزعه")

    private val appAliases = mapOf(
        "واتس" to "com.whatsapp", "تلجرام" to "org.telegram.messenger",
        "تيليجرام" to "org.telegram.messenger", "يوتيوب" to "com.google.android.youtube",
        "فيس" to "com.facebook.katana", "انستا" to "com.instagram.android",
        "تيك" to "com.zhiliaoapp.musically", "سناب" to "com.snapchat.android",
        "كروم" to "com.android.chrome", "متصفح" to "com.android.chrome",
        "تويتر" to "com.twitter.android", "اكس" to "com.twitter.android",
        "جيميل" to "com.google.android.gm", "البريد" to "com.google.android.gm",
        "خرائط" to "com.google.android.apps.maps", "متجر" to "com.android.vending",
        "بلاي" to "com.android.vending", "نتفلكس" to "com.netflix.mediaclient",
        "سبوتيفاي" to "com.spotify.music", "زووم" to "us.zoom.videomeetings"
    )

    private val dict = mapOf(
        "الاعدادات" to "settings", "اعدادات" to "settings", "الخصوصيه" to "privacy",
        "الحساب" to "account", "الحسابات" to "accounts", "الاشعارات" to "notifications",
        "البطاريه" to "battery", "التخزين" to "storage", "الشاشه" to "display",
        "الصوت" to "sound", "الاصوات" to "sounds", "اللغه" to "language",
        "اللغات" to "languages", "البحث" to "search", "ابحث" to "search",
        "الرئيسيه" to "home", "الملف الشخصي" to "profile", "صفحتي" to "profile",
        "الرسايل" to "messages", "الرسائل" to "messages", "المكالمات" to "calls",
        "جهات الاتصال" to "contacts", "الاسماء" to "contacts", "الصور" to "photos",
        "الكاميرا" to "camera", "الفيديو" to "video", "التنزيلات" to "downloads",
        "التحميلات" to "downloads", "المفضله" to "favorites", "المحفوظه" to "saved",
        "المتابعه" to "following", "المتابعين" to "followers", "الاعجاب" to "like",
        "التعليقات" to "comments", "المشاركه" to "share", "حفظ" to "save",
        "ارسال" to "send", "ارسل" to "send", "التالي" to "next", "رجوع" to "back",
        "اغلاق" to "close", "الغاء" to "cancel", "موافق" to "ok", "تم" to "done",
        "حذف" to "delete", "تعديل" to "edit", "اضافه" to "add", "جديد" to "new",
        "الامان" to "security", "الحمايه" to "security", "كلمه السر" to "password",
        "الموقع" to "location", "الواي فاي" to "wi-fi", "البلوتوث" to "bluetooth",
        "الشبكه" to "network", "بيانات الجوال" to "mobile data",
        "وضع الطيران" to "airplane mode", "عدم الازعاج" to "do not disturb",
        "السطوع" to "brightness", "الاضاءه" to "brightness", "الخلفيه" to "wallpaper",
        "الخط" to "font", "الحجم" to "size", "التاريخ" to "date", "الوقت" to "time",
        "المنبه" to "alarm", "الساعه" to "clock", "التقويم" to "calendar",
        "الملاحظات" to "notes", "الملفات" to "files", "الموسيقى" to "music",
        "الاغاني" to "music", "المساعده" to "help", "حول" to "about",
        "التحديث" to "update", "التطبيقات" to "apps", "الاذونات" to "permissions",
        "المايك" to "microphone", "الميكروفون" to "microphone", "المكرفون" to "microphone",
        "تسجيل الخروج" to "log out", "الخروج" to "log out", "الدخول" to "log in",
        "انشاء حساب" to "sign up", "نسيت كلمه السر" to "forgot password",
        "الشروط" to "terms", "السياسه" to "policy", "اللايف" to "live",
        "البث" to "live", "القصص" to "stories", "الريلز" to "reels",
        "اكتشف" to "explore", "استكشف" to "explore", "الرائج" to "trending",
        "المزيد" to "more", "عرض الكل" to "see all", "فتح" to "open",
        "تشغيل" to "play", "ايقاف" to "pause", "الصفحه" to "page",
        "المجموعات" to "groups", "القنوات" to "channels", "المحادثات" to "chats",
        "المحادثه" to "chat", "الدردشه" to "chat", "الاصدقاء" to "friends",
        "طلبات الصداقه" to "friend requests", "حظر" to "block", "ابلاغ" to "report",
        "كتم" to "mute", "الارشيف" to "archive", "المحذوفه" to "trash",
        "سله المهملات" to "trash", "النسخ الاحتياطي" to "backup",
        "المزامنه" to "sync", "الطباعه" to "print", "المسح" to "scan"
    )

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("fazaa", "كيو", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel("fazaa_open", "فتح التطبيقات", NotificationManager.IMPORTANCE_HIGH))
        }
        startForeground(1, notif("كيو يسمعك... قول كيو"))
        muteBeep(true)
        tts = TextToSpeech(this, this)
        sr = SpeechRecognizer.createSpeechRecognizer(this)
        sr?.setRecognitionListener(this)
        handler.postDelayed({ listen() }, 800)
    }

    private fun notif(msg: String): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "fazaa") else Notification.Builder(this)
        return b.setContentTitle("كيو").setContentText(msg)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
    }

    private fun update(msg: String) {
        getSystemService(NotificationManager::class.java).notify(1, notif(msg))
    }

    private fun muteBeep(mute: Boolean) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0)
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0)
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, dir, 0)
            am.adjustStreamVolume(AudioManager.STREAM_ALARM, dir, 0)
            if (!mute) am.adjustStreamVolume(AudioManager.STREAM_RING, dir, 0)
        } catch (e: Exception) {}
    }

    private fun listen() {
        if (speaking) return
        muteBeep(true)
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, faise)
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10000L)
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10000L)
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 15000L)
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        try { sr?.startListening(i) } catch (e: Exception) { restart(1000) }
    }

    private fun restart(delay: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ listen() }, delay)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ar")
            tts?.setPitch(0.65f)
            tts?.setSpeechRate(0.95f)
            try {
                val male = tts?.voices?.firstOrNull {
                    it.locale.language == "ar" && it.name.lowercase().contains("male")
                }
                if (male != null) tts?.voice = male
            } catch (e: Exception) {}
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { speaking = true }
                override fun onDone(id: String?) { speaking = false; restart(350) }
                override fun onError(id: String?) { speaking = false; restart(350) }
            })
        }
    }

    private fun speak(msg: String) {
        update(msg); speaking = true; muteBeep(false)
        try { sr?.cancel() } catch (e: Exception) {}
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "q1")
        handler.postDelayed({ if (speaking) { speaking = false; listen() } }, 12000)
    }

    override fun onResults(results: Bundle?) {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        val heard = list?.firstOrNull() ?: ""
        if (heard.isNotBlank()) { update("سمعت: $heard"); handle(heard, list ?: arrayListOf()) }
        if (!speaking) restart(400)
    }

    private fun clean(s: String) = s.replace("ة", "ه").replace("إ", "ا")
        .replace("أ", "ا").replace("آ", "ا").replace("ى", "ي")
        .replace("٠", "0").replace("١", "1").replace("٢", "2").replace("٣", "3")
        .replace("٤", "4").replace("٥", "5").replace("٦", "6").replace("٧", "7")
        .replace("٨", "8").replace("٩", "9").trim()

    private fun normalize(raw: String): String {
        var c = " " + clean(raw) + " "
        val map = mapOf(
            " ممكن " to " ", " لو سمحت " to " ", " من فضلك " to " ",
            " افتح لي " to " افتح ", " شغل لي " to " شغل ", " طلع لي " to " افتح ",
            " جيب لي " to " افتح ", " وريني " to " افتح ", " وري لي " to " افتح ",
            " ولع " to " شغل ", " دوس " to " اضغط ", " كبس " to " اضغط ",
            " خش " to " افتح ", " ادخل على " to " افتح ", " ادخل " to " افتح ",
            " روح الى " to " افتح ", " روح ل " to " افتح ", " روح " to " افتح ",
            " سكر " to " اقفل ", " غلق " to " اقفل ",
            " زود " to " ارفع ", " كبر " to " ارفع ",
            " قلل " to " اخفض ", " صغر " to " اخفض ",
            " اللمبه " to " الكشاف ", " لمبه " to " كشاف ",
            " الجوال " to " الهاتف ", " التلفون " to " الهاتف ", " التليفون " to " الهاتف ",
            " الاستديو " to " الصور ", " المعرض " to " الصور ",
            " اقرا لي " to " اقرا ", " وش مكتوب " to " اقرا الشاشه ",
            " ايش مكتوب " to " اقرا الشاشه ", " ايش في الشاشه " to " اقرا الشاشه ",
            " اسحب له فوق " to " اطلع ", " اسحب فوق " to " اطلع ",
            " اسحب له تحت " to " انزل ", " اسحب تحت " to " انزل ",
            " قلب الفيديو " to " انزل ", " الفيديو اللي بعده " to " انزل ",
            " الفيديو اللي قبله " to " اطلع ",
            " نزل تحت " to " انزل ", " اطلع فوق " to " اطلع ",
            " ارجع ورا " to " ارجع ", " رجعني " to " ارجع ",
            " اخرج من التطبيق " to " الرئيسيه ", " اطلع من التطبيق " to " الرئيسيه ",
            " سجلات المكالمه " to " سجل المكالمات ", " سجلات المكالمات " to " سجل المكالمات ",
            " سجل المكالمه " to " سجل المكالمات ", " المكالمات الاخيره " to " سجل المكالمات ",
            " قائمه الاسماء " to " جهات الاتصال ", " الاسماء " to " جهات الاتصال ",
            " دق على " to " اتصل على ", " اتصل ب " to " اتصل على ",
            " كلم " to " اتصل على ", " رن على " to " اتصل على ",
            " ابعث رساله " to " ارسل رساله ", " ابعث " to " ارسل ",
            " وين " to " فين ", " اين " to " فين "
        )
        for ((k, v) in map) c = c.replace(k, v)
        return c.trim().replace(Regex("\\s+"), " ")
    }

    private fun handle(heard: String, alternatives: List<String>) {
        val h = clean(heard)
        if (h.contains(clean(SECRET))) {
            sleeping = !sleeping
            awakeUntil = 0; pending = null
            speak(if (sleeping) "تمام، بنام" else "صحيت، تفضل")
            return
        }
        if (sleeping) return
        val now = System.currentTimeMillis()
        val wakeInHeard = wakeWords.firstOrNull { h.contains(it) }
        val wakeInAlt = wakeWords.firstOrNull { w -> alternatives.any { clean(it).contains(w) } }
        when {
            wakeInHeard != null -> {
                val cmd = normalize(h.substringAfter(wakeInHeard).trim())
                if (cmd.length > 1) { awakeUntil = 0; reply(cmd) }
                else { awakeUntil = now + 15000; speak("تفضل") }
            }
            wakeInAlt != null -> { awakeUntil = now + 15000; speak("تفضل") }
            pending != null && now < awakeUntil -> reply(normalize(h))
            now < awakeUntil -> { awakeUntil = 0; reply(normalize(h)) }
            else -> update("كيو يسمعك... قول كيو")
        }
    }

    private fun launch(i: Intent, name: String, announce: Boolean = true) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try { startActivity(i) } catch (e: Exception) {}
        try {
            val pi = PendingIntent.getActivity(this, name.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26)
                Notification.Builder(this, "fazaa_open") else Notification.Builder(this)
            val n = b.setContentTitle("كيو").setContentText("فتحت $name")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setFullScreenIntent(pi, true).setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(2, n)
        } catch (e: Exception) {}
        if (announce) speak("تم، فتحت $name")
    }

    private fun openApp(pkg: String, name: String, announce: Boolean = true): Boolean {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launch(i, name, announce)
        return true
    }

    private fun findApp(name: String): Pair<String, String>? {
        val n = clean(name.lowercase())
        for ((alias, pkg) in appAliases) if (n.contains(alias)) return pkg to name
        val main = Intent(Intent.ACTION_MAIN); main.addCategory(Intent.CATEGORY_LAUNCHER)
        var best: Pair<String, String>? = null
        var bestScore = 0
        for (r in packageManager.queryIntentActivities(main, 0)) {
            val labelRaw = r.loadLabel(packageManager).toString()
            val label = clean(labelRaw.lowercase())
            val score = when {
                label == n -> 100
                label.startsWith(n) || n.startsWith(label) -> 80
                label.contains(n) || n.contains(label) -> 60
                n.split(" ").any { it.length > 2 && label.contains(it) } -> 40
                else -> 0
            }
            if (score > bestScore) { bestScore = score; best = r.activityInfo.packageName to labelRaw }
        }
        return if (bestScore >= 40) best else null
    }

    private fun openByName(name: String, announce: Boolean = true): Boolean {
        val found = findApp(name) ?: return false
        return openApp(found.first, found.second, announce)
    }

    private fun access(action: Int, msg: String) {
        val a = FazaaAccess.instance
        if (a == null) speak("فعل التحكم بالشاشة من زر التفعيل في التطبيق")
        else { a.performGlobalAction(action); speak(msg) }
    }

    private fun variants(target: String): List<String> {
        val t = clean(target.lowercase())
        val out = mutableListOf(t)
        dict[t]?.let { out.add(it) }
        for ((ar, en) in dict) if (t.contains(ar)) out.add(en)
        for ((ar, en) in dict) if (t == en) out.add(ar)
        return out.distinct()
    }

    private fun clickSmart(target: String, longPress: Boolean = false, tries: Int = 0) {
        val a = FazaaAccess.instance
        if (a == null) { speak("فعل التحكم بالشاشة اول"); return }
        for (v in variants(target)) {
            if (a.clickText(v, longPress)) { speak("تم"); return }
        }
        if (tries < 3) {
            if (!a.scrollNode(true)) a.swipeDir("up")
            handler.postDelayed({ clickSmart(target, longPress, tries + 1) }, 900)
        } else speak("ما لقيت $target، قول اقرا الشاشة")
    }

    private fun findContact(name: String): Pair<String, String>? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val target = clean(name)
        var best: Pair<String, String>? = null
        var bestScore = 0
        try {
            val cursor = contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ), null, null, null
            )
            cursor?.use {
                while (it.moveToNext()) {
                    val display = it.getString(0) ?: continue
                    val number = it.getString(1) ?: continue
                    val label = clean(display)
                    val score = when {
                        label == target -> 100
                        label.contains(target) || target.contains(label) -> 80
                        else -> target.split(" ").count { w -> w.length > 1 && label.contains(w) } * 30
                    }
                    if (score > bestScore) { bestScore = score; best = display to number }
                }
            }
        } catch (e: Exception) {}
        return if (bestScore >= 30) best else null
    }

    private fun callNumber(number: String, name: String) {
        val action = if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED)
            Intent.ACTION_CALL else Intent.ACTION_DIAL
        launch(Intent(action, Uri.parse("tel:$number")), name)
    }

    private fun reply(raw: String) {
        val cmd = normalize(raw)
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val a = FazaaAccess.instance

        if (pending == "message_text") {
            pendingText = raw.trim()
            pending = "message_confirm"
            awakeUntil = System.currentTimeMillis() + 20000
            speak("كتبت: $pendingText . قول ارسلها او الغي")
            return
        }
        if (pending == "message_confirm") {
            val yes = cmd.contains("ارسل") || cmd.contains("ايوه") || cmd.contains("نعم") || cmd.contains("تمام")
            val name = pendingName; val number = pendingNumber; val text = pendingText
            pending = null; awakeUntil = 0
            if (!yes) { speak("تمام، لغيتها"); return }
            try {
                val sm = if (Build.VERSION.SDK_INT >= 31)
                    getSystemService(SmsManager::class.java) else SmsManager.getDefault()
                sm.sendMultipartTextMessage(number, null, sm.divideMessage(text), null, null)
                speak("تم، ارسلت الرسالة ل$name")
            } catch (e: Exception) {
                val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))
                i.putExtra("sms_body", text)
                launch(i, "الرسايل")
            }
            return
        }

        when {
            cmd.contains("سجل المكالمات") -> {
                val i = Intent(Intent.ACTION_VIEW, CallLog.Calls.CONTENT_URI)
                i.type = CallLog.Calls.CONTENT_TYPE
                launch(i, "سجل المكالمات")
            }
            cmd.startsWith("اتصل على") || cmd.startsWith("اتصل") -> {
                val who = cmd.removePrefix("اتصل على").removePrefix("اتصل").trim()
                val digits = who.filter { it.isDigit() || it == '+' }
                when {
                    digits.length >= 7 -> callNumber(digits, digits)
                    who.isEmpty() -> launch(Intent(Intent.ACTION_DIAL), "الهاتف")
                    else -> {
                        val c = findContact(who)
                        if (c != null) callNumber(c.second, c.first)
                        else speak("ما لقيت $who في جهات الاتصال")
                    }
                }
            }
            cmd.contains("ارسل رساله") || cmd.contains("رساله ل") || cmd.contains("رساله الى") -> {
                var who = cmd.substringAfter("رساله ل").substringAfter("رساله الى")
                    .substringAfter("ارسل رساله").trim()
                who = who.removePrefix("ل").trim()
                val c = if (who.isEmpty()) null else findContact(who)
                if (c == null) speak("لمن ارسل؟ ما لقيت الاسم، قول كيو ارسل رسالة لفلان")
                else {
                    pending = "message_text"; pendingName = c.first; pendingNumber = c.second
                    awakeUntil = System.currentTimeMillis() + 30000
                    speak("لقيت ${c.first}، ايش اكتب؟")
                }
            }
            cmd.contains("جهات الاتصال") -> {
                val who = cmd.substringAfter("ابحث عن").substringAfter("ابحث على").trim()
                launch(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI), "جهات الاتصال", who.isEmpty() || who == cmd)
                if (who.isNotEmpty() && who != cmd) {
                    val c = findContact(who)
                    handler.postDelayed({
                        if (c != null) speak("لقيت ${c.first}، رقمه ${c.second}")
                        else clickSmart(who)
                    }, 2000)
                }
            }
            cmd.contains("الرسايل") || cmd.contains("الرسائل") -> {
                val name = cmd.substringAfter("الرسايل").substringAfter("الرسائل")
                    .replace("افتح", "").replace("على", "").trim()
                val i = Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_APP_MESSAGING)
                launch(i, "الرسايل", name.isEmpty())
                if (name.isNotEmpty()) handler.postDelayed({ clickSmart(name) }, 2500)
            }
            cmd.contains("اقرا الشاشه") || cmd == "اقرا" -> {
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else {
                    val texts = a.screenTexts().take(15)
                    speak(if (texts.isEmpty()) "ما شفت كلام في الشاشة" else texts.joinToString("، "))
                }
            }
            cmd.contains("فين") -> {
                val target = cmd.substringAfter("فين").replace("كلمه", "")
                    .replace("مكان", "").trim()
                if (target.isEmpty()) speak("فين ايش؟")
                else clickSmart(target)
            }
            cmd.contains("اضغط مطول") || cmd.contains("اضغط طويل") -> {
                val target = cmd.substringAfter("على").trim()
                if (target.isEmpty() || target == cmd) { a?.tapAt(
                    resources.displayMetrics.widthPixels / 2f,
                    resources.displayMetrics.heightPixels / 2f, 700); speak("تم") }
                else clickSmart(target, true)
            }
            cmd.contains("اضغط على") || cmd.startsWith("اختر") || cmd.startsWith("اضغط ") -> {
                val target = cmd.removePrefix("اضغط على").removePrefix("اضغط")
                    .removePrefix("اختر").trim()
                if (target.isEmpty()) { a?.tap(); speak("تم، ضغطت") } else clickSmart(target)
            }
            cmd.startsWith("اكتب") -> {
                val text = raw.substringAfter("اكتب").trim()
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else if (a.typeText(text)) speak("تم، كتبت")
                else speak("اضغط على خانة الكتابة اول، وبعدها قول اكتب")
            }
            cmd.contains("امسح النص") || cmd.contains("امسح الكلام") -> {
                if (a != null && a.typeText("")) speak("تم، مسحت") else speak("ما قدرت امسح")
            }
            cmd.contains("الصق") -> {
                if (a != null && a.focusedAction(AccessibilityNodeInfo.ACTION_PASTE)) speak("تم، لصقت")
                else speak("ما قدرت الصق")
            }
            cmd.contains("انسخ") -> {
                if (a != null && a.focusedAction(AccessibilityNodeInfo.ACTION_COPY)) speak("تم، نسخت")
                else speak("حدد الكلام اول")
            }
            cmd.contains("اعدادات التطبيق") || cmd.contains("معلومات التطبيق") -> {
                val pkg = a?.currentPackage()
                if (pkg == null) speak("فعل التحكم بالشاشة اول")
                else launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")), "إعدادات التطبيق")
            }
            cmd == "ارجع" || cmd.contains("رجوع") ->
                access(AccessibilityService.GLOBAL_ACTION_BACK, "تم، رجعت")
            cmd.contains("انزل") || cmd.contains("مرر لتحت") || cmd.contains("اسحب تحت") -> {
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else { if (!a.scrollNode(true)) a.swipeDir("up"); speak("تم") }
            }
            cmd.contains("اطلع") || cmd.contains("مرر لفوق") || cmd.contains("اسحب فوق") -> {
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else { if (!a.scrollNode(false)) a.swipeDir("down"); speak("تم") }
            }
            cmd.contains("اسحب يمين") -> { a?.swipeDir("right"); speak("تم") }
            cmd.contains("اسحب يسار") || cmd.contains("اسحب شمال") -> { a?.swipeDir("left"); speak("تم") }
            cmd.contains("اعجاب") || cmd.contains("لايك") || cmd.contains("قلب") -> {
                a?.doubleTap(); speak("تم")
            }
            cmd.contains("شغل الفيديو") || cmd.contains("وقف الفيديو") ||
                cmd.contains("ايقاف الفيديو") || cmd == "شغل" || cmd == "وقف" -> {
                a?.tap(); speak("تم")
            }
            cmd.contains("اشعارات") ->
                access(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "تم، فتحت الإشعارات")
            cmd.contains("اعدادات سريعه") || cmd.contains("الستاره") ->
                access(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "تم")
            cmd.contains("تقسيم") || cmd.contains("شاشتين") ->
                access(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN, "تم، قسمت الشاشة")
            cmd.contains("التطبيقات المفتوحه") || cmd.contains("الاخيره") || cmd.contains("المفتوحه") ->
                access(AccessibilityService.GLOBAL_ACTION_RECENTS, "تم")
            cmd.contains("اقفل الشاشه") || cmd.contains("قفل الشاشه") || cmd.contains("طفي الشاشه") ->
                if (Build.VERSION.SDK_INT >= 28)
                    access(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, "تم، قفلت الشاشة")
                else speak("جوالك ما يدعم قفل الشاشة كذا")
            cmd.contains("لقطه") || cmd.contains("سكرين") || cmd.contains("صور الشاشه") ->
                if (Build.VERSION.SDK_INT >= 28)
                    access(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, "تم، اخذت لقطة")
                else speak("جوالك ما يدعم اللقطة كذا")
            cmd.contains("اعدادات البطاريه") ->
                launch(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), "إعدادات البطارية")
            cmd.contains("اعدادات الشاشه") ->
                launch(Intent(Settings.ACTION_DISPLAY_SETTINGS), "إعدادات الشاشة")
            cmd.contains("اعدادات الصوت") ->
                launch(Intent(Settings.ACTION_SOUND_SETTINGS), "إعدادات الصوت")
            cmd.contains("اعدادات التطبيقات") || cmd.contains("كل التطبيقات") ->
                launch(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), "التطبيقات")
            cmd.contains("الموقع") && cmd.contains("اعدادات") ->
                launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "إعدادات الموقع")
            cmd.contains("الخصوصيه") && cmd.contains("اعدادات") ->
                launch(Intent(Settings.ACTION_PRIVACY_SETTINGS), "الخصوصية")
            cmd.contains("التخزين") || cmd.contains("المساحه") ->
                launch(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS), "التخزين")
            cmd.contains("بيانات الجوال") || cmd.contains("الشبكه") ->
                launch(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS), "الشبكة")
            cmd.contains("بطاريه") || cmd.contains("الشحن") -> {
                val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                speak("البطارية ${level * 100 / scale} بالمئة")
            }
            cmd.contains("التاريخ") || cmd.contains("اليوم") ->
                speak(SimpleDateFormat("EEEE، d MMMM yyyy", Locale("ar")).format(Date()))
            cmd.contains("الوقت") || (cmd.contains("الساعه") && !cmd.contains("افتح")) -> {
                val c = Calendar.getInstance()
                val h = if (c.get(Calendar.HOUR) == 0) 12 else c.get(Calendar.HOUR)
                speak("الساعة $h و ${c.get(Calendar.MINUTE)} دقيقة")
            }
            cmd.contains("ذكرني") -> {
                val mins = cmd.filter { it.isDigit() }.toLongOrNull() ?: 1L
                handler.postDelayed({ speak("تذكير، مرت $mins دقيقة") }, mins * 60000)
                speak("تمام، بذكرك بعد $mins دقيقة")
            }
            cmd.contains("شارك") -> {
                val text = cmd.substringAfter("شارك").trim()
                val i = Intent(Intent.ACTION_SEND); i.type = "text/plain"
                i.putExtra(Intent.EXTRA_TEXT, text)
                launch(Intent.createChooser(i, "شارك"), "المشاركة")
            }
            cmd.contains("ابحث") || cmd.contains("دور على") || cmd.contains("دور عن") -> {
                val q = cmd.replace("ابحث عن", "").replace("ابحث على", "")
                    .replace("ابحث", "").replace("دور على", "").replace("دور عن", "")
                    .replace("في اليوتيوب", "").replace("في يوتيوب", "")
                    .replace("في جوجل", "").trim()
                when {
                    cmd.contains("يوتيوب") ->
                        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))), "بحث اليوتيوب")
                    cmd.contains("جوجل") || cmd.contains("النت") || cmd.contains("الانترنت") ->
                        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))), "البحث")
                    a != null && (a.clickText("بحث") || a.clickText("Search")) -> {
                        handler.postDelayed({
                            if (a.typeText(q)) speak("تم، بحثت عن $q")
                            else speak("فتحت البحث، قول اكتب $q")
                        }, 1200)
                    }
                    else -> clickSmart(q)
                }
            }
            cmd.contains("حاسبه") -> {
                val i = Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_APP_CALCULATOR)
                launch(i, "الحاسبة")
            }
            cmd.contains("منبه") ->
                launch(Intent(AlarmClock.ACTION_SHOW_ALARMS), "المنبه")
            cmd.contains("كاميرا") || cmd.contains("الكاميره") ->
                launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE), "الكاميرا")
            cmd.contains("ملفات") -> {
                val i = Intent(Intent.ACTION_GET_CONTENT); i.type = "*/*"
                launch(i, "الملفات")
            }
            cmd.contains("واي فاي") || cmd.contains("الوايفاي") ->
                launch(Intent(Settings.ACTION_WIFI_SETTINGS), "الواي فاي")
            cmd.contains("بلوتوث") ->
                launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "البلوتوث")
            cmd.contains("الرئيسيه") || cmd == "اخرج" -> {
                val i = Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_HOME)
                launch(i, "الرئيسية")
            }
            cmd.contains("اعلى صوت") || cmd.contains("اقصى صوت") || cmd.contains("الصوت كامل") -> {
                muteBeep(false)
                am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
                am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION), 0)
                am.setStreamVolume(AudioManager.STREAM_RING, am.getStreamMaxVolume(AudioManager.STREAM_RING), 0)
                speak("تم، الصوت على الاخر")
            }
            cmd.contains("كتم الصوت") || cmd.contains("اسكت الصوت") -> {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                speak("تم، كتمت الصوت")
            }
            cmd.contains("ارفع الصوت") || cmd.contains("علي الصوت") -> {
                muteBeep(false)
                am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_RAISE, 0)
                am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_RAISE, 0)
                speak("تم، رفعت الصوت")
            }
            cmd.contains("اخفض الصوت") || cmd.contains("نقص الصوت") || cmd.contains("وطي الصوت") -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                speak("تم، خفضت الصوت")
            }
            cmd.contains("صامت") -> { am.ringerMode = AudioManager.RINGER_MODE_SILENT; speak("تم، صامت") }
            cmd.contains("اهتزاز") -> { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE; speak("تم، اهتزاز") }
            cmd.contains("ارفع الاضاءه") || cmd.contains("اخفض الاضاءه") || cmd.contains("نقص الاضاءه") -> {
                if (Settings.System.canWrite(this)) {
                    val cur = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                    val next = if (cmd.contains("ارفع")) (cur + 60).coerceAtMost(255) else (cur - 60).coerceAtLeast(10)
                    Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
                    speak("تم، عدلت الإضاءة")
                } else {
                    launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")), "إذن الإضاءة")
                }
            }
            cmd.contains("كشاف") || cmd.contains("فلاش") -> {
                try {
                    val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    torchOn = when {
                        cmd.contains("شغل") || cmd.contains("افتح") -> true
                        cmd.contains("طفي") || cmd.contains("اقفل") -> false
                        else -> !torchOn
                    }
                    cm.setTorchMode(cm.cameraIdList[0], torchOn)
                    speak(if (torchOn) "تم، شغلت الكشاف" else "تم، طفيت الكشاف")
                } catch (e: Exception) { speak("ما قدرت اشغل الكشاف") }
            }
            cmd.contains("كيف حالك") || cmd.contains("كيفك") || cmd.contains("اخبارك") ->
                speak("الحمد لله بخير، انت كيف حالك")
            cmd.contains("صباح") -> speak("صباح النور والسرور")
            cmd.contains("مساء") -> speak("مساء النور، هلا فيك")
            cmd.contains("شكرا") -> speak("العفو، تحت أمرك")
            cmd.contains("السلام") || cmd.contains("سلام") -> speak("وعليكم السلام، هلا فيك")
            cmd.contains("هلا") || cmd.contains("مرحبا") -> speak("هلا وغلا، تفضل")
            cmd.contains("اسمك") || cmd.contains("من انت") -> speak("أنا كيو، تحت أمرك")
            cmd.contains("ايش تقدر") || cmd.contains("وش تقدر") ->
                speak("اقدر افتح اي تطبيق وادخل داخله، اتصل على اي اسم، ارسل رسايل باملائك، اقرا الشاشة واضغط اي كلمة فيها بالعربي او الانجليزي، واسحب وارجع واكتب")
            else -> {
                val stripped = cmd.removePrefix("افتح").removePrefix("شغل")
                    .removePrefix("شغلي").trim()
                val aliasHit = appAliases.keys.firstOrNull { stripped.contains(it) }
                when {
                    aliasHit != null -> {
                        val rest = stripped.replace(aliasHit, "")
                            .replace("التيك توك", "").replace("توك", "")
                            .replace("في", "").replace("داخل", "").trim()
                        val pkg = appAliases[aliasHit]!!
                        if (rest.isEmpty()) {
                            if (!openApp(pkg, aliasHit)) speak("ما لقيت التطبيق")
                        } else {
                            if (openApp(pkg, aliasHit, false)) {
                                speak("تم، بدور على $rest")
                                handler.postDelayed({ clickSmart(rest) }, 3000)
                            } else speak("ما لقيت التطبيق")
                        }
                    }
                    stripped.contains("اعدادات") && stripped != "اعدادات" -> {
                        val appName = stripped.replace("اعدادات", "").trim()
                        if (openByName(appName, false)) {
                            speak("تم، بدور على الاعدادات")
                            handler.postDelayed({ clickSmart("الاعدادات") }, 3000)
                        } else launch(Intent(Settings.ACTION_SETTINGS), "الإعدادات")
                    }
                    stripped == "اعدادات" || cmd == "اعدادات" ->
                        launch(Intent(Settings.ACTION_SETTINGS), "الإعدادات")
                    stripped == "الهاتف" || stripped == "اتصال" ->
                        launch(Intent(Intent.ACTION_DIAL), "الهاتف")
                    stripped == "الصور" -> {
                        val i = Intent(Intent.ACTION_VIEW); i.type = "image/*"
                        launch(i, "الصور")
                    }
                    cmd.startsWith("افتح") || cmd.startsWith("شغل") -> {
                        if (!openByName(stripped)) clickSmart(stripped)
                    }
                    else -> clickSmart(cmd)
                }
            }
        }
    }

    override fun onError(error: Int) { update("خطأ مايك: $error"); if (!speaking) restart(700) }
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
