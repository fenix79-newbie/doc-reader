package my.fenix.docreader.tts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import my.fenix.docreader.MainActivity
import my.fenix.docreader.R
import my.fenix.docreader.book.Book
import my.fenix.docreader.book.BookPos
import my.fenix.docreader.book.Sentences
import my.fenix.docreader.book.Utterance
import java.util.Locale

/** Read-aloud state shared between the reader screen and the service (same process). */
object ReadAloud {
    data class State(
        val active: Boolean = false,
        val playing: Boolean = false,
        val bookKey: String = "",
        val title: String = "",
        val chapter: Int = 0,
        val block: Int = 0,
        val start: Int = 0,
        val end: Int = 0,
        val message: String? = null,
    )

    internal val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable

    @Volatile internal var book: Book? = null
    @Volatile internal var startPos: BookPos = BookPos(0, 0, 0)
    @Volatile var rate: Float = 1f
    @Volatile var pitch: Float = 1f

    fun start(context: Context, book: Book, key: String, title: String, from: BookPos) {
        this.book = book
        startPos = from
        mutable.value = State(active = true, playing = true, bookKey = key, title = title, chapter = from.chapter, block = from.block, start = from.offset, end = from.offset)
        context.startForegroundService(Intent(context, ReadAloudService::class.java).setAction(ReadAloudService.ACTION_START))
    }

    fun pause(context: Context) = send(context, ReadAloudService.ACTION_PAUSE)
    fun resume(context: Context) = send(context, ReadAloudService.ACTION_RESUME)
    fun stop(context: Context) = send(context, ReadAloudService.ACTION_STOP)

    private fun send(context: Context, action: String) {
        if (!state.value.active) return
        context.startService(Intent(context, ReadAloudService::class.java).setAction(action))
    }
}

/**
 * Reads a book aloud with the system text-to-speech engine, preferring voices that work offline.
 * Runs as a foreground service so reading continues with the screen off; the notification has
 * pause / continue and stop.
 */
class ReadAloudService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_START = "my.fenix.docreader.tts.START"
        const val ACTION_PAUSE = "my.fenix.docreader.tts.PAUSE"
        const val ACTION_RESUME = "my.fenix.docreader.tts.RESUME"
        const val ACTION_STOP = "my.fenix.docreader.tts.STOP"
        private const val CHANNEL = "read_aloud"
        private const val NOTE_ID = 42
        private const val WINDOW = 25
    }

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var chapter = 0
    private var items: List<Utterance> = emptyList()
    private var index = 0
    private var queuedTo = -1
    private var paused = false
    private var generation = 0
    private var focus: AudioFocusRequest? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                goForeground()
                val pos = ReadAloud.startPos
                loadChapter(pos.chapter, pos)
                paused = false
                if (tts == null) {
                    tts = TextToSpeech(applicationContext, this)
                } else if (ready) {
                    speakFrom(index)
                }
            }
            ACTION_PAUSE -> {
                paused = true
                generation++
                tts?.stop()
                publish(playing = false)
                notifyNow()
            }
            ACTION_RESUME -> {
                if (ReadAloud.book == null) { shutdown(); return START_NOT_STICKY }
                paused = false
                if (ready) speakFrom(index)
                publish(playing = true)
                notifyNow()
            }
            ACTION_STOP -> shutdown()
            else -> if (ReadAloud.book == null) shutdown()
        }
        return START_NOT_STICKY
    }

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            ReadAloud.mutable.value = ReadAloud.state.value.copy(message = "系统朗读引擎无法启动。请在系统设置 → 文字转语音 中安装或选择引擎（并下载离线语音包）。")
            shutdown()
            return
        }
        ready = true
        t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        chooseVoice(t)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { main.post { onUtteranceStart(id) } }
            override fun onDone(id: String) { main.post { onUtteranceDone(id) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { main.post { onUtteranceDone(id) } }
        })
        if (!paused) speakFrom(index)
    }

    /** Chinese text → a Chinese voice that does not need the network, when the engine has one. */
    private fun chooseVoice(t: TextToSpeech) {
        val sample = items.take(10).joinToString("") { it.text }
        val chinese = sample.count { it.code in 0x4E00..0x9FFF } > sample.length / 4
        val locale = if (chinese) Locale.SIMPLIFIED_CHINESE else Locale.getDefault()
        runCatching { t.language = locale }
        runCatching {
            val voices = t.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
            val best = voices.firstOrNull { it.locale.country == locale.country } ?: voices.firstOrNull()
            if (best != null) t.voice = best
        }
    }

    private fun loadChapter(c: Int, from: BookPos?) {
        val book = ReadAloud.book ?: return
        chapter = c.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
        items = Sentences.split(book.chapters.getOrNull(chapter)?.blocks.orEmpty(), from?.takeIf { it.chapter == chapter })
        index = 0
        queuedTo = -1
    }

    private fun speakFrom(i: Int) {
        val t = tts ?: return
        generation++
        t.stop()
        t.setSpeechRate(ReadAloud.rate)
        t.setPitch(ReadAloud.pitch)
        requestFocus()
        index = i
        queuedTo = i - 1
        if (items.isEmpty()) { nextChapter(); return }
        queueMore()
        publish(playing = true)
        notifyNow()
    }

    private fun queueMore() {
        val t = tts ?: return
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS, "true") }
        val end = minOf(items.size - 1, queuedTo + WINDOW)
        for (k in (queuedTo + 1)..end) {
            t.speak(items[k].text, TextToSpeech.QUEUE_ADD, params, "$generation:$chapter:$k")
        }
        queuedTo = end
    }

    private fun parse(id: String): Int? {
        val p = id.split(':')
        if (p.size != 3 || p[0].toIntOrNull() != generation || p[1].toIntOrNull() != chapter) return null
        return p[2].toIntOrNull()
    }

    private fun onUtteranceStart(id: String) {
        val k = parse(id) ?: return
        index = k
        publish(playing = true)
        if (k >= queuedTo - 5 && queuedTo < items.size - 1) queueMore()
    }

    private fun onUtteranceDone(id: String) {
        val k = parse(id) ?: return
        if (paused) return
        if (k >= items.size - 1) nextChapter() else index = k + 1
    }

    private fun nextChapter() {
        val book = ReadAloud.book ?: return shutdown()
        if (chapter + 1 >= book.chapters.size) {
            ReadAloud.mutable.value = ReadAloud.state.value.copy(message = "已读到最后。")
            shutdown()
            return
        }
        loadChapter(chapter + 1, null)
        speakFrom(0)
    }

    private fun publish(playing: Boolean) {
        val u = items.getOrNull(index)
        ReadAloud.mutable.value = ReadAloud.state.value.copy(
            active = true,
            playing = playing,
            chapter = chapter,
            block = u?.block ?: 0,
            start = u?.start ?: 0,
            end = u?.end ?: 0,
        )
    }

    private fun requestFocus() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (focus == null) {
            focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        main.post { if (!paused) onStartCommand(Intent(ACTION_PAUSE), 0, 0) }
                    }
                }
                .build()
        }
        focus?.let { am.requestAudioFocus(it) }
    }

    private fun goForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "朗读", NotificationManager.IMPORTANCE_LOW).apply {
                description = "朗读时显示，可暂停或停止"
                setShowBadge(false)
            })
        }
        startForeground(NOTE_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    private fun notifyNow() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTE_ID, build()) }
    }

    private fun action(action: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, Intent(this, ReadAloudService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(): Notification {
        val s = ReadAloud.state.value
        val chapterTitle = ReadAloud.book?.chapters?.getOrNull(chapter)?.title.orEmpty()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_read)
            .setContentTitle(if (paused) "朗读已暂停" else "正在朗读")
            .setContentText(listOf(s.title, chapterTitle).filter { it.isNotBlank() }.joinToString(" · "))
            .setContentIntent(open)
            .setOngoing(!paused)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, if (paused) "继续" else "暂停", action(if (paused) ACTION_RESUME else ACTION_PAUSE, 1))
            .addAction(0, "停止", action(ACTION_STOP, 2))
            .build()
    }

    private fun shutdown() {
        generation++
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        focus?.let { (getSystemService(AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it) }
        ReadAloud.mutable.value = ReadAloud.state.value.copy(active = false, playing = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (tts != null) {
            tts?.shutdown()
            tts = null
            ReadAloud.mutable.value = ReadAloud.state.value.copy(active = false, playing = false)
        }
        super.onDestroy()
    }
}
