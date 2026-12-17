package com.example.seslioku

import android.content.*
import android.os.*
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private var service by mutableStateOf<ReaderService?>(null)
    private val link = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) { service = (b as ReaderService.Local).service }
        override fun onServiceDisconnected(n: ComponentName?) { service = null }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        bindService(Intent(this, ReaderService::class.java), link, BIND_AUTO_CREATE)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding().padding(12.dp)) {
                        service?.let { if (it.book == null) Library(it) else Player(it) }
                    }
                }
            }
        }
    }

    override fun onStop() { service?.save(); super.onStop() }
    override fun onDestroy() { unbindService(link); super.onDestroy() }

    @Composable
    private fun Library(s: ReaderService) {
        var books by remember { mutableStateOf(s.store.books()) }
        var status by remember { mutableStateOf("") }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                status = "İşleniyor…"
                thread {
                    val result = runCatching { s.store.import(uri) }
                    runOnUiThread { books = s.store.books(); status = result.exceptionOrNull()?.message ?: "" }
                }
            }
        }
        Column {
            Text("Kitaplığım", style = MaterialTheme.typography.headlineMedium)
            Button({ pick.launch(arrayOf("text/plain", "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document")) }) { Text("Yeni Kitap Ekle") }
            Text(status)
            LazyColumn {
                items(books, key = { it.id }) { b ->
                    Row(Modifier.fillMaxWidth().clickable { s.open(b) }.padding(vertical = 8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(b.name)
                            val date = java.text.DateFormat.getDateInstance().format(java.util.Date(s.store.prefs.getLong("date_${b.id}", 0)))
                            Text("%${s.store.prefs.getInt("pct_${b.id}", 0)} · $date", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({ s.store.remove(b.id); books = s.store.books() }) { Text("Kaldır") }
                    }
                }
            }
        }
    }

    @Composable
    private fun Player(s: ReaderService) {
        val close = { s.pause(); s.book = null }
        BackHandler(onBack = close)
        val list = rememberLazyListState()
        var ask by remember(s.book?.id) { mutableStateOf(!s.playing && s.store.prefs.getInt("pos_${s.book?.id}", 0) > 0) }
        var settings by remember { mutableStateOf(false) }
        LaunchedEffect(s.index, s.segs) { if (s.segs.isNotEmpty()) list.scrollToItem(s.index) }
        if (ask && s.segs.isNotEmpty()) AlertDialog(
            onDismissRequest = { ask = false },
            text = { Text("Son kaldığınız yerden devam etmek ister misiniz?") },
            confirmButton = { TextButton({ ask = false; s.command("PLAY") }) { Text("Evet") } },
            dismissButton = { TextButton({ ask = false; s.seek(0); s.command("PLAY") }) { Text("Hayır") } })
        Column {
            val seg = s.segs.getOrNull(s.index)
            TextButton(close) { Text("‹ Kitaplık") }
            Text(s.book?.name ?: "")
            Text("Sayfa ${seg?.page ?: 1} · Paragraf ${(seg?.para ?: 0) + 1} · Cümle ${s.index + 1}/${s.segs.size}")
            if (s.message.isNotEmpty()) Text(s.message, color = MaterialTheme.colorScheme.error)
            LazyColumn(Modifier.weight(1f), state = list) {
                itemsIndexed(s.segs) { i, x ->
                    Text(x.text, Modifier.fillMaxWidth()
                        .background(if (i == s.index) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                        .clickable { s.seek(i) }.padding(6.dp))
                }
            }
            Slider(s.index.toFloat(), { s.index = it.toInt() }, valueRange = 0f..maxOf(s.segs.lastIndex, 1).toFloat(),
                onValueChangeFinished = { s.seek(s.index) })
            Row {
                TextButton({ s.paragraph(-1) }) { Text("⏮ Önceki") }
                Button({ s.command("TOGGLE") }, enabled = s.segs.isNotEmpty()) { Text(if (s.playing) "Duraklat" else "Oynat") }
                TextButton({ s.paragraph(1) }) { Text("Sonraki ⏭") }
            }
            TextButton({ settings = !settings }) { Text("Ses ayarları ve zamanlayıcı") }
            if (settings) Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                s.voices.forEachIndexed { n, v ->
                    FilterChip(s.voice == v.name, { s.voice = v.name; s.restart() },
                        { Text("Ses ${n + 1} · ${v.locale.toLanguageTag()} · cinsiyet doğrulanamıyor\n${v.name}") })
                }
                // Örnek dinleme: seçili sesle geçerli cümle okunur.
                TextButton({ s.command("PLAY") }) { Text("Seçili sesi dinle") }
                Text("Hız %.1f".format(s.rate))
                Slider(s.rate, { s.rate = it }, valueRange = 0.5f..2.5f, onValueChangeFinished = { s.restart() })
                Text("Ton %.1f".format(s.pitch))
                Slider(s.pitch, { s.pitch = it }, valueRange = 0.5f..1.5f, onValueChangeFinished = { s.restart() })
                Text("Uyku zamanlayıcısı (dakika)")
                Row { listOf(15, 30, 45, 60).forEach { m -> TextButton({ s.sleep(m) }) { Text("$m") } } }
                TextButton({ startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }) { Text("Ses verisi yükle") }
                TextButton({ s.initTts() }) { Text("Sesleri yenile") }
            }
        }
    }
}
