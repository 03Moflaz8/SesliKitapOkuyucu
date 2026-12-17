package com.example.seslioku

import android.app.*
import android.content.Intent
import android.media.*
import android.os.*
import android.speech.tts.*
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import java.text.BreakIterator
import java.util.Locale

data class Seg(val start: Int, val text: String, val para: Int, val page: Int)

class ReaderService : Service() {
    inner class Local : Binder() { val service = this@ReaderService }
    lateinit var store: Store
    var book by mutableStateOf<Book?>(null)
    var segs by mutableStateOf(listOf<Seg>())
    var index by mutableIntStateOf(0)
    var playing by mutableStateOf(false)
    var voices by mutableStateOf(listOf<Voice>())
    var voice by mutableStateOf("")
    var rate by mutableFloatStateOf(1f)
    var pitch by mutableFloatStateOf(1f)
    var message by mutableStateOf("")
    private var tts: TextToSpeech? = null
    private var generation = 0
    private var length = 1
    private val main = Handler(Looper.getMainLooper())
    private lateinit var session: MediaSessionCompat
    private lateinit var wake: PowerManager.WakeLock
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
        .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener { if (it < 0) pause() }.build()
    private val sleeper = Runnable { pause() }

    override fun onBind(i: Intent?): IBinder = Local()

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "okuyucu:tts")
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("read", "Okuma", NotificationManager.IMPORTANCE_LOW))
        session = MediaSessionCompat(this, "okuyucu")
        session.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() = command("PLAY")
            override fun onPause() = pause()
            override fun onSkipToNext() = paragraph(1)
            override fun onSkipToPrevious() = paragraph(-1)
        })
        session.isActive = true
        initTts()
    }

    fun initTts() {
        tts?.shutdown()
        tts = TextToSpeech(this) { status -> main.post {
            if (status != TextToSpeech.SUCCESS) { message = "TTS motoru bulunamadı."; return@post }
            tts?.setAudioAttributes(attrs)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) { main.post { if (playing && id == "$generation") advance() } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String) { main.post { if (id == "$generation") { pause(); message = "Seslendirme hatası." } } }
            })
            voices = tts?.voices.orEmpty().filter {
                it.locale.language == "tr" && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }.sortedBy { it.name }
            if (voices.none { it.name == voice }) voice = store.prefs.getString("voice", null)
                ?.takeIf { v -> voices.any { it.name == v } } ?: voices.firstOrNull()?.name ?: ""
            message = if (voices.size < 3) "Cihazda ${voices.size} Türkçe offline ses var (hedef: 3). Ses verisi yükleyin." else ""
        } }
    }

    fun open(b: Book) {
        pause()
        book = b; segs = emptyList()
        Thread {
            val text = store.text(b.id)
            val list = mutableListOf<Seg>()
            val it = BreakIterator.getSentenceInstance(Locale("tr", "TR"))
            var offset = 0; var page = 1
            text.split('\n').forEachIndexed { para, line ->
                page += line.count { c -> c == '\u000C' }
                it.setText(line)
                var a = it.first(); var z = it.next()
                while (z != BreakIterator.DONE) {
                    var s = a
                    while (s < z) { // TTS uzunluk sınırı: kelime kaybı olmadan böl
                        var e = minOf(z, s + 3000)
                        if (e < z) line.lastIndexOf(' ', e).let { sp -> if (sp > s) e = sp + 1 }
                        val part = line.substring(s, e)
                        if (part.isNotBlank()) list.add(Seg(offset + s, part.trim(), para, page))
                        s = e
                    }
                    a = z; z = it.next()
                }
                offset += line.length + 1
            }
            main.post {
                if (book?.id != b.id) return@post
                length = maxOf(text.length, 1); segs = list
                val p = store.prefs
                val pos = p.getInt("pos_${b.id}", 0)
                index = list.indexOfLast { s -> s.start <= pos }.coerceAtLeast(0)
                rate = p.getFloat("rate_${b.id}", 1f); pitch = p.getFloat("pitch_${b.id}", 1f)
                p.getString("voice_${b.id}", null)?.let { v -> if (voices.any { it.name == v }) voice = v }
            }
        }.start()
    }

    fun save() {
        val b = book ?: return
        val s = segs.getOrNull(index) ?: return
        store.prefs.edit().putInt("pos_${b.id}", s.start).putInt("pct_${b.id}", s.start * 100 / length)
            .putLong("date_${b.id}", System.currentTimeMillis()).putString("voice_${b.id}", voice)
            .putString("voice", voice).putFloat("rate_${b.id}", rate).putFloat("pitch_${b.id}", pitch).apply()
    }

    private fun speak() {
        val s = segs.getOrNull(index) ?: return pause()
        val v = voices.find { it.name == voice } ?: run { pause(); message = "Türkçe offline ses yok."; return }
        val t = tts ?: return
        t.voice = v; t.setSpeechRate(rate); t.setPitch(pitch)
        save()
        if (t.speak(s.text, TextToSpeech.QUEUE_FLUSH, null, "${++generation}") == TextToSpeech.ERROR) pause()
    }

    private fun advance() { if (index < segs.lastIndex) { index++; speak() } else pause() }

    fun command(action: String) {
        startForegroundService(Intent(this, ReaderService::class.java).setAction(action))
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        startForeground(1, notification())
        when (i?.action) {
            "PLAY" -> play()
            "TOGGLE" -> if (playing) pause() else play()
            "PREV" -> paragraph(-1)
            "NEXT" -> paragraph(1)
        }
        if (!playing) stopForeground(STOP_FOREGROUND_DETACH)
        return START_NOT_STICKY
    }

    private fun play() {
        if (segs.isEmpty() || getSystemService(AudioManager::class.java).requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        playing = true
        if (!wake.isHeld) wake.acquire(4 * 60 * 60 * 1000L)
        update(); speak()
    }

    fun pause() {
        val was = playing
        playing = false; generation++; tts?.stop(); save()
        if (wake.isHeld) wake.release()
        if (was) { update(); stopForeground(STOP_FOREGROUND_DETACH) }
    }

    fun seek(i: Int) { index = i.coerceIn(0, maxOf(segs.lastIndex, 0)); if (playing) speak() else save() }

    fun paragraph(step: Int) {
        val cur = segs.getOrNull(index)?.para ?: return
        val target = if (step > 0) segs.firstOrNull { it.para > cur }?.para else segs.lastOrNull { it.para < cur }?.para
        if (target != null) seek(segs.indexOfFirst { it.para == target })
    }

    fun restart() { if (playing) speak() else save() }

    fun sleep(minutes: Int) { main.removeCallbacks(sleeper); main.postDelayed(sleeper, minutes * 60_000L) }

    private fun action(a: String, n: Int) = PendingIntent.getForegroundService(
        this, n, Intent(this, ReaderService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)

    private fun notification() = NotificationCompat.Builder(this, "read")
        .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(book?.name ?: "Sesli Okuyucu")
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(android.R.drawable.ic_media_previous, "Önceki", action("PREV", 1))
        .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, "Oynat/Duraklat", action("TOGGLE", 2))
        .addAction(android.R.drawable.ic_media_next, "Sonraki", action("NEXT", 3))
        .setStyle(androidx.media.app.NotificationCompat.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
        .build()

    private fun update() {
        session.setPlaybackState(PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)
            .setState(if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED, 0, 1f).build())
        getSystemService(NotificationManager::class.java).notify(1, notification())
    }

    override fun onDestroy() { pause(); tts?.shutdown(); session.release(); super.onDestroy() }
}
