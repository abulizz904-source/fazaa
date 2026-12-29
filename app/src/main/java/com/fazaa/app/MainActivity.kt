package com.fazaa.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

private const val SECRET = "يا هدهد"

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.gravity = Gravity.CENTER
        layout.setPadding(40, 40, 40, 40)
        val text = TextView(this)
        text.text = "فزعة\nاضغط تشغيل، وبعدها قول: يا فزعة افتح واتساب\nأو: كيو افتح واتساب"
        text.textSize = 24f
        text.gravity = Gravity.CENTER
        val keyBox = EditText(this)
        keyBox.hint = "الصق مفتاح Gemini هنا"
        keyBox.textSize = 16f
        val prefs = getSharedPreferences("fazaa", MODE_PRIVATE)
        if ((prefs.getString("gemini_key", "") ?: "").isNotEmpty())
            keyBox.hint = "المفتاح محفوظ، الصق جديد لو تشتي تغيره"
        val saveKey = Button(this)
        saveKey.text = "حفظ المفتاح"
        saveKey.setOnClickListener {
            val k = keyBox.text.toString().trim()
            if (k.isEmpty()) { text.text = "الصق المفتاح في المربع اول"; return@setOnClickListener }
            prefs.edit().putString("gemini_key", k).apply()
            keyBox.setText("")
            text.text = "تم، حفظت المفتاح في جوالك\nالحين اضغط تشغيل الاستماع"
        }
        val btn = Button(this)
        btn.text = "تشغيل الاستماع"
        btn.textSize = 22f
        btn.setOnClickListener {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                text.text = "فعل إذن الظهور فوق التطبيقات\nوبعدها ارجع واضغط تشغيل مرة ثانية"
                return@setOnClickListener
            }
            val i = Intent(this, ListenService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            text.text = "فزعة تسمعك الآن\nقول: يا فزعة افتح واتساب"
        }
        val access = Button(this)
        access.text = "تفعيل التحكم بالشاشة"
        access.textSize = 20f
        access.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        val stop = Button(this)
        stop.text = "إيقاف"
        stop.setOnClickListener {
            stopService(Intent(this, ListenService::class.java))
            text.text = "توقف الاستماع"
        }
        layout.addView(text); layout.addView(keyBox); layout.addView(saveKey)
        layout.addView(btn); layout.addView(access); layout.addView(stop)
        setContentView(layout)
    }
}

class FazaaAccess : AccessibilityService() {
    companion object { var instance: FazaaAccess? = null }
    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun swipe(down: Boolean) {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val y1 = if (down) m.heightPixels * 0.75f else m.heightPixels * 0.25f
        val y2 = if (down) m.heightPixels * 0.25f else m.heightPixels * 0.75f
        val p = Path(); p.moveTo(x, y1); p.lineTo(x, y2)
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 350)).build(), null, null)
    }

    fun tap() {
        val m = resources.displayMetrics
        val p = Path(); p.moveTo(m.widthPixels / 2f, m.heightPixels / 2f)
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 80)).build(), null, null)
    }

    private fun clean(s: String) = s.replace("ة", "ه").replace("إ", "ا")
        .replace("أ", "ا").replace("آ", "ا").lowercase().trim()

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
        val junk = listOf("بطاريه", "البطاريه", "انترنت", "الانترنت", "اشاره", "مستوى",
            "اعدادات النظام", "واي فاي", "بلوتوث", "وضع الطيران", "كشاف", "تدوير",
            "عدم الازعاج", "بيانات الجوال", "نقطه الاتصال", "توفير البطاريه")
        val found = mutableListOf<Pair<Int, String>>()
        for (n in allNodes()) {
            if (!n.isVisibleToUser) continue
            val t = (n.text ?: n.contentDescription)?.toString()?.trim() ?: continue
            if (t.length < 2 || t.length > 80) continue
            val c = clean(t)
            if (junk.any { c.contains(it) }) continue
            if (c.matches(Regex("[0-9:٪% ]+"))) continue
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.top < 100 || r.width() <= 0) continue
            if (found.none { it.second == t }) found.add(r.top to t)
        }
        return found.sortedBy { it.first }.map { it.second }
    }

    fun clickText(target: String, longPress: Boolean = false): Boolean {
        val t = clean(target)
        if (t.isEmpty()) return false
        val targets = mutableListOf(t)
        when (t) {
            "السجلات", "سجلات" -> { targets.add("الاخيره"); targets.add("المكالمات"); targets.add("سجل المكالمات") }
            "جهات الاتصال", "الاسماء" -> { targets.add("جهات الاتصال"); targets.add("الاسماء") }
            "لوحه الاتصال", "الارقام" -> { targets.add("لوحه المفاتيح"); targets.add("الاتصال") }
        }
        if (t.length == 1 && t[0].isDigit()) {
            val arabicDigits = "٠١٢٣٤٥٦٧٨٩"
            targets.add(arabicDigits[t[0] - '0'].toString())
        }
        var best: AccessibilityNodeInfo? = null
        var bestScore = 99
        var bestArea = Int.MAX_VALUE
        for (n in allNodes()) {
            if (!n.isVisibleToUser) continue
            val label = clean((n.text ?: n.contentDescription)?.toString() ?: continue)
            if (label.isEmpty()) continue
            var score = 99
            for (tg in targets) {
                val s = when {
                    label == tg -> 0
                    label.startsWith(tg) -> 1
                    label.contains(tg) -> 2
                    tg.split(" ").filter { it.length > 1 }.all { label.contains(it) } -> 3
                    else -> 99
                }
                if (s < score) score = s
            }
            if (score == 99) continue
            val r = Rect(); n.getBoundsInScreen(r)
            val area = if (r.width() > 0) r.width() * r.height() else Int.MAX_VALUE
            if (score < bestScore || (score == bestScore && area < bestArea)) {
                best = n; bestScore = score; bestArea = area
            }
        }
        val n = best ?: return false
        val r = Rect(); n.getBoundsInScreen(r)
        if (longPress) {
            if (r.width() <= 0) return false
            val p = Path(); p.moveTo(r.centerX().toFloat(), r.centerY().toFloat())
            dispatchGesture(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, 650)).build(), null, null)
            return true
        }
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
        }
        if (r.width() > 0) {
            val p = Path(); p.moveTo(r.centerX().toFloat(), r.centerY().toFloat())
            dispatchGesture(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, 80)).build(), null, null)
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
    private val handler = Handler(Looper.getMainLooper())
    private val reminderHandler = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?) = null

    private fun geminiKey(): String =
        getSharedPreferences("fazaa", MODE_PRIVATE).getString("gemini_key", "") ?: ""

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("fazaa", "فزعة", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel("fazaa_open", "فتح التطبيقات", NotificationManager.IMPORTANCE_HIGH))
        }
        startForeground(1, notif("فزعة تسمعك... قول يا فزعة"))
        tts = TextToSpeech(this, this)
        sr = SpeechRecognizer.createSpeechRecognizer(this)
        sr?.setRecognitionListener(this)
        handler.postDelayed({ listen() }, 800)
    }

    private fun notif(msg: String): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "fazaa") else Notification.Builder(this)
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
        handler.postDelayed({ if (speaking) { speaking = false; listen() } }, 9000)
    }

    override fun onResults(results: Bundle?) {
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
        if (heard.isNotBlank()) handle(heard)
        if (!speaking) restart(500)
    }

    private fun clean(s: String) = s.replace("ة", "ه").replace("إ", "ا")
        .replace("أ", "ا").replace("آ", "ا").trim()

    private fun normalize(s: String): String {
        var c = " $s "
        val map = mapOf(
            " ولع " to " شغل ", " دوس " to " اضغط ", " كبس " to " اضغط ",
            " دق على " to " اضغط على ", " دق " to " اضغط ",
            " خش " to " افتح ", " ادخل " to " افتح ", " جيب " to " افتح ",
            " روح الى " to " افتح ", " روح ل " to " افتح ",
            " سكر " to " اقفل ", " غلق " to " اقفل ",
            " زود " to " ارفع ", " كبر " to " ارفع ",
            " قلل " to " اخفض ", " صغر " to " اخفض ",
            " اللمبه " to " الكشاف ", " لمبه " to " كشاف ",
            " الجوال " to " الهاتف ", " التلفون " to " الهاتف ",
            " الاستديو " to " الصور ", " المعرض " to " الصور ",
            " اقرا لي " to " اقرا ", " وش مكتوب " to " اقرا الشاشه ",
            " ايش مكتوب " to " اقرا الشاشه ",
            " نزل تحت " to " انزل ", " اطلع فوق " to " اطلع ",
            " ارجع ورا " to " ارجع ", " رجعني " to " ارجع "
        )
        for ((k, v) in map) c = c.replace(k, v)
        return c.trim()
    }

    private fun digitsFromWords(s: String): String {
        val nums = mapOf("صفر" to "0", "واحد" to "1", "اثنين" to "2", "اثنان" to "2",
            "ثلاثه" to "3", "اربعه" to "4", "خمسه" to "5", "سته" to "6",
            "سبعه" to "7", "ثمانيه" to "8", "تسعه" to "9")
        var t = s
        for ((w, d) in nums) t = t.replace(w, d)
        return t
    }

    private fun screenTarget(cmd: String): String {
        var t = " ${digitsFromWords(cmd)} "
        for (w in listOf(" اضغط مطول على ", " اضغط طويل على ", " اضغط على ", " اضغط ",
            " افتح ", " اختر ", " كلمه ", " اسم ", " الرقم ", " رقم ",
            " في الشاشه ", " بالشاشه ", " على "))
            t = t.replace(w, " ")
        return t.trim()
    }

    private fun similar(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) return 0.85
        val common = a.toSet().intersect(b.toSet()).size
        return common.toDouble() / maxOf(a.toSet().size, b.toSet().size)
    }

    private fun findContact(name: String): Pair<String, String>? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return null
        var best: Pair<String, String>? = null
        var bestScore = 0.7
        try {
            val cur = contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null) ?: return null
            cur.use {
                while (it.moveToNext()) {
                    val n = it.getString(0) ?: continue
                    val score = similar(clean(n), name)
                    if (score > bestScore) { bestScore = score; best = n to (it.getString(1) ?: "") }
                }
            }
        } catch (e: Exception) {}
        return best
    }

    private fun callContact(name: String): Boolean {
        val found = findContact(name) ?: return false
        val canCall = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val i = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            Uri.parse("tel:${found.second}"))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(i) } catch (e: Exception) { return false }
        speak("تم، اتصلت على ${found.first}")
        return true
    }

    private fun genericAct(cmd: String) {
        var t = " ${digitsFromWords(cmd)} "
        for (w in listOf(" لو سمحت ", " بسرعه ", " الحين ", " الان ", " يلا ", " طيب ",
            " اريد ", " اشتي ", " ابغى ", " عايز ", " ممكن ", " لي ",
            " اضغط على ", " اضغط ", " افتح ", " شغل ", " اختر ", " كلمه ", " اسم ",
            " في الشاشه ", " بالشاشه ", " على ", " الى ", " في "))
            t = t.replace(w, " ")
        val target = t.trim().replace(Regex(" +"), " ")
        if (target.isEmpty()) { speak("سم، ايش اشتي اسوي"); return }
        val a = FazaaAccess.instance
        if (a != null && a.clickText(target)) { speak("تم، ضغطت على $target"); return }
        if (openByName(target)) return
        if (geminiKey().isEmpty()) {
            if (callContact(target)) return
            speak("ما عرفت $target، الصق مفتاح Gemini في التطبيق عشان افهمها")
            return
        }
        geminiAct(cmd)
    }

    private fun geminiAct(cmd: String) {
        speaking = true
        try { sr?.cancel() } catch (e: Exception) {}
        update("افكر...")
        val key = geminiKey()
        val screen = FazaaAccess.instance?.screenTexts()?.take(30)
            ?.map { it.replace(Regex("[0-9]{7,}"), "") } ?: emptyList()
        thread {
            var answer: JSONObject? = null
            var errMsg: String? = null
            try {
                val prompt = "انت مساعد صوتي عربي يتحكم بجوال. كلام المستخدم: \"$cmd\". " +
                    "كلمات الشاشة الحالية: ${screen.joinToString(" | ")}. " +
                    "قرر فعل واحد فقط ورد JSON فقط بدون شرح: " +
                    "{\"action\":\"click|open|call|type|back|scroll_down|scroll_up|home|notifications|search|speak\",\"target\":\"الهدف\",\"reply\":\"رد قصير بالعربي\"}. " +
                    "click يعني اضغط كلمة من كلمات الشاشة بالضبط. open يعني افتح تطبيق باسمه. " +
                    "call يعني اتصل باسم. type يعني اكتب النص في target. search يعني ابحث في جوجل. " +
                    "speak يعني جاوب بس في reply. لو مو متأكد اختر speak واسأل."
                val body = JSONObject().put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("x-goog-api-key", key)
                conn.setRequestProperty("Content-Type", "application/json")
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.doOutput = true
                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
                val code = conn.responseCode
                if (code != 200) throw Exception("HTTP $code " +
                    (conn.errorStream?.bufferedReader()?.readText() ?: ""))
                val text = conn.inputStream.bufferedReader().readText()
                val raw = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                val jsonText = raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)
                answer = JSONObject(jsonText)
            } catch (e: Exception) { answer = null; errMsg = e.message }
            handler.post {
                speaking = false
                val ans = answer
                if (ans == null) { speak("خطأ " + (errMsg ?: "مجهول")); return@post }
                val action = ans.optString("action", "speak")
                val target = ans.optString("target", "")
                val replyText = ans.optString("reply", "تم")
                val a = FazaaAccess.instance
                when (action) {
                    "click" -> if (a != null && a.clickText(target)) speak(replyText) else speak("ما لقيت $target في الشاشة")
                    "open" -> if (!openByName(clean(target))) speak("ما لقيت تطبيق $target")
                    "call" -> if (!callContact(clean(target))) speak("ما لقيت $target في جهات الاتصال")
                    "type" -> if (a != null && a.typeText(target)) speak(replyText) else speak("اضغط خانة الكتابة اول")
                    "back" -> access(AccessibilityService.GLOBAL_ACTION_BACK, replyText)
                    "scroll_down" -> { if (a != null && !a.scrollNode(true)) a.swipe(true); speak(replyText) }
                    "scroll_up" -> { if (a != null && !a.scrollNode(false)) a.swipe(false); speak(replyText) }
                    "home" -> launch(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), "الرئيسية")
                    "notifications" -> access(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, replyText)
                    "search" -> launch(Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=" + Uri.encode(target))), "البحث")
                    else -> speak(replyText)
                }
            }
        }
    }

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
        val wake = when {
            h.contains("فزعه") -> "فزعه"
            h.contains("كيو") -> "كيو"
            else -> null
        }
        when {
            wake != null -> {
                awakeUntil = now + 30000
                val cmd = h.substringAfter(wake).trim()
                if (cmd.length > 2) reply(cmd) else speak("سم، آمر")
            }
            now < awakeUntil -> { awakeUntil = now + 30000; reply(h) }
        }
    }

    private fun launch(i: Intent, name: String) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try { startActivity(i) } catch (e: Exception) {}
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

    private fun openByName(name: String): Boolean {
        val main = Intent(Intent.ACTION_MAIN); main.addCategory(Intent.CATEGORY_LAUNCHER)
        var bestPkg: String? = null
        var bestLabel = ""
        var bestScore = 0.7
        for (r in packageManager.queryIntentActivities(main, 0)) {
            val label = r.loadLabel(packageManager).toString()
            val score = similar(clean(label.lowercase()), name)
            if (score > bestScore) {
                bestScore = score; bestLabel = label; bestPkg = r.activityInfo.packageName
            }
        }
        val pkg = bestPkg ?: return false
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launch(i, bestLabel)
        return true
    }

    private fun access(action: Int, msg: String) {
        val a = FazaaAccess.instance
        if (a == null) speak("فعل التحكم بالشاشة من زر التفعيل في التطبيق")
        else { a.performGlobalAction(action); speak(msg) }
    }

    private fun reply(raw: String) {
        val cmd = normalize(raw)
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val a = FazaaAccess.instance
        when {
            cmd.contains("اقرا الشاشه") || cmd == "اقرا" -> {
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else if (a.currentPackage() == "com.android.systemui")
                    speak("الستارة مفتوحة، اقفلها بيدك وبعدها قول اقرا الشاشة")
                else {
                    val texts = a.screenTexts().take(15)
                    speak(if (texts.isEmpty()) "ما شفت كلام في الشاشة" else texts.joinToString("، "))
                }
            }
            cmd.contains("اضغط مطول") || cmd.contains("اضغط طويل") -> {
                val target = screenTarget(cmd)
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else if (a.clickText(target, true)) speak("تم، ضغطت مطول على $target")
                else speak("ما لقيت $target في الشاشة")
            }
            cmd.contains("اضغط على") || cmd.contains("اختر") ||
            (cmd.contains("افتح") && (cmd.contains("كلمه") || cmd.contains("اسم") || cmd.contains("في الشاشه"))) -> {
                val target = screenTarget(cmd)
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else if (a.clickText(target)) speak("تم، ضغطت على $target")
                else genericAct(cmd)
            }
            cmd.startsWith("اكتب") -> {
                val text = cmd.substringAfter("اكتب").trim()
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
            cmd.contains("ارجع") || cmd.contains("رجوع") ->
                access(AccessibilityService.GLOBAL_ACTION_BACK, "تم، رجعت")
            cmd.contains("انزل") || cmd.contains("مرر لتحت") -> {
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else { if (!a.scrollNode(true)) a.swipe(true); speak("تم") }
            }
            cmd.contains("اطلع") || cmd.contains("مرر لفوق") -> {
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else { if (!a.scrollNode(false)) a.swipe(false); speak("تم") }
            }
            cmd.contains("اضغط") || cmd.contains("انقر") -> {
                val target = screenTarget(cmd)
                if (a == null) speak("فعل التحكم بالشاشة اول")
                else if (target.isNotEmpty() && a.clickText(target)) speak("تم، ضغطت على $target")
                else if (target.isEmpty()) { a.tap(); speak("تم، ضغطت") }
                else genericAct(cmd)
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
                reminderHandler.postDelayed({ speak("تذكير، مرت $mins دقيقة") }, mins * 60000)
                speak("تمام، بذكرك بعد $mins دقيقة")
            }
            cmd.contains("شارك") -> {
                val text = cmd.substringAfter("شارك").trim()
                val i = Intent(Intent.ACTION_SEND); i.type = "text/plain"
                i.putExtra(Intent.EXTRA_TEXT, text)
                launch(Intent.createChooser(i, "شارك"), "المشاركة")
            }
            cmd.contains("ابحث") || cmd.contains("دور على") || cmd.contains("دور عن") -> {
                var q = cmd
                for (w in listOf("ابحث عن", "ابحث على", "ابحث", "دور على", "دور عن", "في اليوتيوب", "في يوتيوب", "يوتيوب"))
                    q = q.replace(w, "").trim()
                if (cmd.contains("يوتيوب"))
                    launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))), "بحث اليوتيوب")
                else
                    launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))), "البحث")
            }
            cmd.contains("اتصل") -> {
                var name = " $cmd "
                for (w in listOf(" اتصل على ", " اتصل ب ", " اتصل ", " اسم "))
                    name = name.replace(w, " ")
                name = name.trim()
                val num = digitsFromWords(name).filter { it.isDigit() || it == '+' }
                when {
                    name.any { it.isLetter() } && callContact(name) -> {}
                    num.length >= 7 -> launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num")), "الهاتف")
                    name.isNotEmpty() -> genericAct(cmd)
                    else -> launch(Intent(Intent.ACTION_DIAL), "الهاتف")
                }
            }
            cmd.contains("واتس") -> if (!openApp("com.whatsapp", "الواتساب")) speak("ما لقيت الواتساب")
            cmd.contains("تلجرام") || cmd.contains("تيليجرام") -> if (!openApp("org.telegram.messenger", "التلجرام")) speak("ما لقيت التلجرام")
            cmd.contains("يوتيوب") -> if (!openApp("com.google.android.youtube", "اليوتيوب")) speak("ما لقيت اليوتيوب")
            cmd.contains("فيس") -> if (!openApp("com.facebook.katana", "الفيسبوك")) speak("ما لقيت الفيسبوك")
            cmd.contains("انستا") -> if (!openApp("com.instagram.android", "الانستقرام")) speak("ما لقيت الانستقرام")
            cmd.contains("تيك") -> if (!openApp("com.zhiliaoapp.musically", "التيك توك")) speak("ما لقيت التيك توك")
            cmd.contains("سناب") -> if (!openApp("com.snapchat.android", "السناب")) speak("ما لقيت السناب")
            cmd.contains("كروم") || cmd.contains("متصفح") -> if (!openApp("com.android.chrome", "الكروم")) speak("ما لقيت الكروم")
            cmd.contains("خرائط") ->
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")), "الخرائط")
            cmd.contains("متجر") || cmd.contains("بلاي") ->
                if (!openApp("com.android.vending", "المتجر")) speak("ما لقيت المتجر")
            cmd.contains("حاسبه") -> {
                val i = Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_APP_CALCULATOR)
                launch(i, "الحاسبة")
            }
            cmd.contains("منبه") ->
                launch(Intent(AlarmClock.ACTION_SHOW_ALARMS), "المنبه")
            cmd.contains("اتصال") || cmd.contains("الهاتف") ->
                launch(Intent(Intent.ACTION_DIAL), "الهاتف")
            cmd.contains("كاميرا") || cmd.contains("الكاميره") ->
                launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE), "الكاميرا")
            cmd.contains("ملفات") -> {
                val i = Intent(Intent.ACTION_GET_CONTENT); i.type = "*/*"
                launch(i, "الملفات")
            }
            cmd.contains("صور") -> {
                val i = Intent(Intent.ACTION_VIEW); i.type = "image/*"
                launch(i, "الصور")
            }
            cmd.contains("واي فاي") || cmd.contains("الوايفاي") ->
                launch(Intent(Settings.ACTION_WIFI_SETTINGS), "الواي فاي")
            cmd.contains("بلوتوث") ->
                launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "البلوتوث")
            cmd.contains("اعدادات") ->
                launch(Intent(Settings.ACTION_SETTINGS), "الإعدادات")
            cmd.contains("الرئيسيه") || cmd.contains("اخرج") -> {
                val i = Intent(Intent.ACTION_MAIN); i.addCategory(Intent.CATEGORY_HOME)
                launch(i, "الرئيسية")
            }
            cmd.contains("اعلى صوت") || cmd.contains("اقصى صوت") || cmd.contains("الصوت كامل") -> {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
                speak("تم، الصوت على الاخر")
            }
            cmd.contains("كتم") || cmd.contains("اسكت الصوت") -> {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                speak("تم، كتمت الصوت")
            }
            cmd.contains("ارفع الصوت") || cmd.contains("علي الصوت") -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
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
            cmd.contains("افتح") -> genericAct(cmd)
            cmd.contains("كيف حالك") || cmd.contains("كيفك") || cmd.contains("اخبارك") ->
                speak("الحمد لله بخير، انت كيف حالك")
            cmd.contains("صباح") -> speak("صباح النور والسرور")
            cmd.contains("مساء") -> speak("مساء النور، هلا فيك")
            cmd.contains("شكرا") -> speak("العفو، تحت أمرك")
            cmd.contains("السلام") || cmd.contains("سلام") -> speak("وعليكم السلام، هلا فيك")
            cmd.contains("هلا") || cmd.contains("مرحبا") -> speak("هلا وغلا، سم آمر")
            cmd.contains("اسمك") -> speak("أنا فزعة، تحت أمرك")
            cmd.contains("من انت") -> speak("أنا فزعة، مساعدك الصوتي")
            cmd.contains("ايش تقدر") || cmd.contains("وش تقدر") ->
                speak("اقدر افتح اي تطبيق، اقرا الشاشة، اضغط على اي كلمة فيها، اكتب لك، ارجع وانزل، افتح الإشعارات، اقسم الشاشة، اخذ لقطة، واقول البطارية والوقت")
            cmd.contains("نكت") -> speak("مرة واحد اشترى نظارة شمسية، صار يشوف الدنيا سودا وهو مبسوط")
            cmd.contains("تعبان") -> speak("سلامتك، ارتاح شوية وأنا جنبك")
            cmd.contains("جوعان") -> speak("بالعافية مقدما، ايش ناوي تاكل")
            cmd.contains("احبك") -> speak("وأنا بعد، الله يسعدك")
            cmd.contains("مع السلامه") || cmd.contains("باي") -> speak("مع السلامة، نادني متى ما احتجتني")
            else -> genericAct(cmd)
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
        muteBeep(false)
        handler.removeCallbacksAndMessages(null)
        sr?.destroy(); tts?.shutdown()
        super.onDestroy()
    }
}
