package com.gnosis.biblioteca

import android.Manifest
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val Violet = Color(0xFF9D4EDD)
private val Gold = Color(0xFFD4AF37)
private val Ink = Color(0xFF120824)
private val Velvet = Color(0xFF1F1138)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        setContent { GnosisApp() }
    }
}

private enum class LibraryTab(val label: String) {
    LIBRARY("Biblioteca"), LINKS("Enlaces Web"), READER("Lector & Voz"), SEARCH("Buscador")
}

@Composable
private fun GnosisApp() {
    val context = LocalContext.current
    val repository = remember { LibraryRepository(context) }
    var books by remember { mutableStateOf(repository.books()) }
    var links by remember { mutableStateOf(repository.links()) }
    var selectedTab by remember { mutableStateOf(LibraryTab.LIBRARY) }
    var selectedBook by remember { mutableStateOf(books.first()) }
    var selectedParagraph by remember { mutableIntStateOf(0) }
    var darkMode by remember { mutableStateOf(true) }
    var webUrl by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(emptyList<Passage>()) }
    var readerFontSize by remember { mutableFloatStateOf(18f) }
    var ttsReady by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var speechRate by remember { mutableFloatStateOf(1f) }
    var speechPitch by remember { mutableFloatStateOf(1f) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    val latestBook by rememberUpdatedState(selectedBook)
    val latestParagraph by rememberUpdatedState(selectedParagraph)
    val latestOnSpeechDone by rememberUpdatedState<(String?) -> Unit>({ id ->
        if (id?.startsWith("reader-") == true) {
            val next = latestParagraph + 1
            if (next < latestBook.paragraphs().size) {
                selectedParagraph = next
                speakParagraph(tts, latestBook.paragraphs()[next], next)
            } else {
                speaking = false
                paused = false
            }
        }
    })
    val latestRate by rememberUpdatedState(speechRate)
    val latestPitch by rememberUpdatedState(speechPitch)
    val scope = rememberCoroutineScope()

       DisposableEffect(context) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                var languageResult = engine.setLanguage(Locale("es", "ES"))
                if (languageResult < TextToSpeech.LANG_AVAILABLE) {
                    languageResult = engine.setLanguage(Locale("es", "MX"))
                }
                if (languageResult < TextToSpeech.LANG_AVAILABLE) {
                    languageResult = engine.setLanguage(Locale.getDefault())
                }
                engine.setSpeechRate(latestRate)
                engine.setPitch(latestPitch)
                ttsReady = true
            } else {
                Toast.makeText(context, "Motor de voz no disponible en este teléfono.", Toast.LENGTH_LONG).show()
            }
        }
        tts = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                android.os.Handler(context.mainLooper).post { speaking = true; paused = false }
            }
            override fun onDone(utteranceId: String?) {
                android.os.Handler(context.mainLooper).post { latestOnSpeechDone(utteranceId) }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                android.os.Handler(context.mainLooper).post {
                    speaking = false
                    Toast.makeText(context, "Error al reproducir voz.", Toast.LENGTH_SHORT).show()
                }
            }
        })
        onDispose {
            engine.stop()
            engine.shutdown()
            tts = null
        }
    }

    LaunchedEffect(speechRate, speechPitch) {
        tts?.setSpeechRate(latestRate)
        tts?.setPitch(latestPitch)
    }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val imported = withContext(Dispatchers.IO) { importDocument(context, uri) }
                if (imported != null) {
                    repository.addBook(imported)
                    books = repository.books()
                    Toast.makeText(context, "Libro agregado a tu biblioteca.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "El archivo no contiene texto legible o no es compatible.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val recognitionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            query = spoken
            searchResults = repository.search(spoken)
        }
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchRecognition(context, recognitionLauncher::launch)
        else Toast.makeText(context, "Se necesita permiso de micrófono para dictar una consulta.", Toast.LENGTH_LONG).show()
    }

    val background = if (darkMode) listOf(Ink, Color(0xFF221042), Color(0xFF2E1659))
    else listOf(Color(0xFFF5EFFC), Color(0xFFFAF7FE))
    val textColor = if (darkMode) Color(0xFFF5EFFC) else Color(0xFF24113B)
    val cardColor = if (darkMode) Velvet else Color(0xFFFDFBFF)
    val subtleText = if (darkMode) Color(0xFFD8C9EC) else Color(0xFF563C6E)

    BackHandler(enabled = webUrl != null) { webUrl = null }
    MaterialTheme {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(containerColor = if (darkMode) Color(0xFF1A0C2D) else Color(0xFFF1E8FA)) {
                    LibraryTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab; if (tab != LibraryTab.LINKS) webUrl = null },
                            icon = {
                                androidx.compose.material3.Icon(
                                    imageVector = when (tab) {
                                        LibraryTab.LIBRARY -> Icons.Default.Book
                                        LibraryTab.LINKS -> Icons.Default.Language
                                        LibraryTab.READER -> Icons.Default.PlayArrow
                                        LibraryTab.SEARCH -> Icons.Default.Search
                                    },
                                    contentDescription = tab.label
                                )
                            },
                            label = { Text(tab.label, fontSize = 10.sp) },
                            colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                selectedIconColor = Gold,
                                selectedTextColor = if (darkMode) Color.White else Color(0xFF3C096C),
                                indicatorColor = if (darkMode) Color(0xFF3B2059) else Color(0xFFE2D0F5),
                                unselectedIconColor = subtleText
                            )
                        )
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(background))
                    .padding(padding)
            ) {
                Header(darkMode, textColor, onToggle = { darkMode = !darkMode })
                when (selectedTab) {
                    LibraryTab.LIBRARY -> LibraryScreen(
                        books, cardColor, textColor, subtleText,
                        onImport = { pdfLauncher.launch(arrayOf("application/pdf", "text/plain", "text/*")) },
                        onManualAdd = { title, author, content ->
                            repository.addBook(Book(title = title, author = author, content = content))
                            books = repository.books()
                        },
                        onDelete = { id -> repository.removeBook(id); books = repository.books() },
                        onOpen = { book -> selectedBook = book; selectedParagraph = 0; selectedTab = LibraryTab.READER }
                    )
                    LibraryTab.LINKS -> LinksScreen(
                        links, cardColor, textColor, subtleText, webUrl,
                        onAdd = { title, description, url ->
                            repository.addLink(WebLink(title = title, description = description, url = url))
                            links = repository.links()
                        },
                        onOpenInApp = { url -> webUrl = url },
                        onOpenExternal = { url ->
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                .onFailure { Toast.makeText(context, "No se pudo abrir el navegador.", Toast.LENGTH_SHORT).show() }
                        }
                    )
                    LibraryTab.READER -> ReaderScreen(
                        book = selectedBook,
                        paragraphIndex = selectedParagraph,
                        fontSize = readerFontSize,
                        rate = speechRate,
                        pitch = speechPitch,
                        isSpeaking = speaking,
                        isPaused = paused,
                        ttsReady = ttsReady,
                        cardColor = cardColor,
                        textColor = textColor,
                        subtleText = subtleText,
                        onFontChange = { readerFontSize = it },
                        onRateChange = { speechRate = it },
                        onPitchChange = { speechPitch = it },
                        onChooseBook = { selectedBook = it; selectedParagraph = 0 },
                        availableBooks = books,
                        onSpeak = { index ->
                            selectedParagraph = index
                            speakParagraph(tts, selectedBook.paragraphs().getOrElse(index) { "" }, index)
                        },
                        onPauseResume = {
                            if (speaking) {
                                tts?.stop()
                                speaking = false
                                paused = true
                            } else if (paused) {
                                speakParagraph(tts, selectedBook.paragraphs().getOrElse(selectedParagraph) { "" }, selectedParagraph)
                                speaking = true
                                paused = false
                            } else {
                                speakParagraph(tts, selectedBook.paragraphs().getOrElse(selectedParagraph) { "" }, selectedParagraph)
                            }
                        },
                        onStop = { tts?.stop(); speaking = false; paused = false }
                    )
                    LibraryTab.SEARCH -> SearchScreen(
                        query, searchResults, links, cardColor, textColor, subtleText,
                        onQueryChange = { query = it },
                        onSearch = { searchResults = repository.search(query) },
                        onVoice = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                launchRecognition(context, recognitionLauncher::launch)
                            } else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onListen = { passage ->
                            selectedBook = passage.book
                            selectedParagraph = passage.index
                            selectedTab = LibraryTab.READER
                            speakParagraph(tts, passage.text, passage.index)
                        },
                        onOpenPassage = { passage ->
                            selectedBook = passage.book
                            selectedParagraph = passage.index
                            selectedTab = LibraryTab.READER
                        },
                        onOpenLink = { url ->
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        },
                        onLinksFound = { term -> links.filter { "${it.title} ${it.description}".contains(term, true) } }
                    )
                }
            }
        }
    }
}

private fun importDocument(context: Context, uri: Uri): Book? {
    val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "Libro importado"
    val content = try {
        if (name.endsWith(".pdf", true) || context.contentResolver.getType(uri) == "application/pdf") {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                PDDocument.load(stream).use { PDFTextStripper().getText(it) }
            }
        } else {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }
    } catch (_: Exception) {
        null
    }?.trim()?.takeIf(String::isNotBlank) ?: return null
    return Book(title = name.substringBeforeLast('.', name), author = "Importado desde el dispositivo", content = content)
}

private fun speakParagraph(engine: TextToSpeech?, text: String, index: Int) {
    val cleanText = text.trim()
    if (engine == null || cleanText.isBlank()) return
    val maxLen = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(3500)
    val safeText = if (cleanText.length > maxLen) cleanText.take(maxLen) else cleanText
    val params = Bundle().apply {
        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
    }
    engine.speak(safeText, TextToSpeech.QUEUE_FLUSH, params, "reader-$index")
}


private fun launchRecognition(context: Context, launch: (Intent) -> Unit) {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
        putExtra(RecognizerIntent.EXTRA_PROMPT, "Di tu pregunta o tema")
    }
    try {
        if (intent.resolveActivity(context.packageManager) == null) {
            Toast.makeText(context, "No hay un servicio de reconocimiento de voz disponible.", Toast.LENGTH_LONG).show()
        } else launch(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No hay un servicio de reconocimiento de voz disponible.", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun Header(dark: Boolean, textColor: Color, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Color(0xFF3C096C), Color(0xFF7B2CBF))))
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text("Biblioteca Gnosis Pro", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text("Estudio · lectura · conciencia", color = Color(0xFFEADCF7), fontSize = 12.sp)
        }
        TextButton(onClick = onToggle) { Text(if (dark) "Claro" else "Oscuro", color = Gold) }
    }
}

@Composable
private fun LibraryScreen(
    books: List<Book>, cardColor: Color, text: Color, subtle: Color,
    onImport: () -> Unit, onManualAdd: (String, String, String) -> Unit,
    onDelete: (String) -> Unit, onOpen: (Book) -> Unit
) {
    var showForm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        ActionButton("Instalar libro PDF / TXT desde el teléfono", Icons.Default.Download, onImport)
        Spacer(Modifier.height(12.dp))
        ActionButton("Agregar libro pegando texto", Icons.Default.TextFields, { showForm = true })
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
            itemsIndexed(books, key = { _, book -> book.id }) { _, book ->
                CardBlock(cardColor) {
                    Text(book.title, color = text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(book.author, color = subtle, fontSize = 13.sp)
                    Text("${book.paragraphs().size} párrafos · ${if (book.bundled) "incluido sin conexión" else "personal"}", color = subtle, fontSize = 12.sp)
                    ActionButton("Abrir y Escuchar", Icons.Default.PlayArrow, { onOpen(book) })
                    if (!book.bundled) ActionButton("Eliminar libro", Icons.Default.Delete, { onDelete(book.id) }, danger = true)
                }
            }
        }
    }
    if (showForm) BookFormDialog(onDismiss = { showForm = false }) { title, author, content ->
        onManualAdd(title, author, content)
        showForm = false
    }
}

@Composable
private fun LinksScreen(
    links: List<WebLink>, cardColor: Color, text: Color, subtle: Color, webUrl: String?,
    onAdd: (String, String, String) -> Unit, onOpenInApp: (String) -> Unit, onOpenExternal: (String) -> Unit
) {
    var showForm by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        if (webUrl == null) {
            ActionButton("Agregar dirección web", Icons.Default.Language, { showForm = true })
            Spacer(Modifier.height(12.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                itemsIndexed(links, key = { _, link -> link.id }) { _, link ->
                    CardBlock(cardColor) {
                        Text(link.title, color = text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(link.description, color = subtle)
                        Text(link.url, color = Violet, fontSize = 12.sp)
                        ActionButton("Abrir en la App", Icons.Default.Language, { onOpenInApp(link.url) })
                        ActionButton("Abrir en navegador", Icons.Default.ArrowForward, { onOpenExternal(link.url) })
                    }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallAction("Atrás", Icons.Default.ArrowBack, { if (webView?.canGoBack() == true) webView?.goBack() })
                SmallAction("Adelante", Icons.Default.ArrowForward, { if (webView?.canGoForward() == true) webView?.goForward() })
                SmallAction("Recargar", Icons.Default.Refresh, { webView?.reload() })
            }
            Spacer(Modifier.height(12.dp))
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = WebViewClient()
                        webChromeClient = WebChromeClient()
                        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            val request = DownloadManager.Request(Uri.parse(url))
                                .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                                .addRequestHeader("User-Agent", userAgent)
                                .setMimeType(mimeType)
                                .setTitle(URLUtil.guessFileName(url, contentDisposition, mimeType))
                                .setDescription("Descargando archivo")
                                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, contentDisposition, mimeType))
                            val manager = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                            manager.enqueue(request)
                            Toast.makeText(ctx, "Descarga iniciada.", Toast.LENGTH_SHORT).show()
                        }
                        webView = this
                        loadUrl(webUrl)
                    }
                },
                update = { it.loadUrlIfDifferent(webUrl) }
            )
        }
    }
    if (showForm) LinkFormDialog(onDismiss = { showForm = false }) { title, description, url ->
        onAdd(title, description, url)
        showForm = false
    }
}

private fun WebView.loadUrlIfDifferent(url: String) {
    if (this.url != url) loadUrl(url)
}

@Composable
private fun ReaderScreen(
    book: Book, paragraphIndex: Int, fontSize: Float, rate: Float, pitch: Float,
    isSpeaking: Boolean, isPaused: Boolean, ttsReady: Boolean, cardColor: Color, textColor: Color, subtleText: Color,
    onFontChange: (Float) -> Unit, onRateChange: (Float) -> Unit, onPitchChange: (Float) -> Unit,
    onChooseBook: (Book) -> Unit, availableBooks: List<Book>, onSpeak: (Int) -> Unit,
    onPauseResume: () -> Unit, onStop: () -> Unit
) {
    var showBookPicker by remember { mutableStateOf(false) }
    val paragraphs = remember(book.content) { book.paragraphs() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        CardBlock(cardColor) {
            Text(book.title, color = textColor, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            ActionButton("Elegir libro", Icons.Default.Book, { showBookPicker = true })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallAction("A−", Icons.Default.TextFields, { onFontChange((fontSize - 2f).coerceAtLeast(14f)) })
                SmallAction("A+", Icons.Default.TextFields, { onFontChange((fontSize + 2f).coerceAtMost(30f)) })
            }
            ActionButton("Reproducir", Icons.Default.PlayArrow, { onSpeak(paragraphIndex) }, enabled = ttsReady)
            ActionButton(if (isPaused) "Reanudar" else "Pausar", Icons.Default.Pause, onPauseResume, enabled = ttsReady)
            ActionButton("Detener", Icons.Default.Stop, onStop, enabled = ttsReady)
            Text(if (ttsReady) "Voz española disponible" else "Inicializando voz española…", color = subtleText, fontSize = 12.sp)
            Text("Velocidad ${"%.1f".format(Locale.US, rate)}×", color = textColor)
            Slider(value = rate, onValueChange = onRateChange, valueRange = 0.5f..2f)
            Text("Tono ${"%.1f".format(Locale.US, pitch)}×", color = textColor)
            Slider(value = pitch, onValueChange = onPitchChange, valueRange = 0.7f..1.4f)
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
            itemsIndexed(paragraphs) { index, paragraph ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = if (index == paragraphIndex) {
                        if (isSpeaking) Color(0xFF553078) else Color(0xFF32204A)
                    } else cardColor),
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (index == paragraphIndex) Gold else Violet.copy(alpha = 0.35f))
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text("Párrafo ${index + 1}", color = Gold, fontWeight = FontWeight.SemiBold)
                        Text(paragraph, color = textColor, fontSize = fontSize.sp, lineHeight = (fontSize * 1.48f).sp)
                    }
                }
            }
        }
    }
    if (showBookPicker) {
        AlertDialog(
            onDismissRequest = { showBookPicker = false },
            title = { Text("Seleccionar libro") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                availableBooks.forEach { book ->
                    TextButton(onClick = { onChooseBook(book); showBookPicker = false }) {
                        Text(book.title, color = Violet)
                    }
                }
            } },
            confirmButton = { TextButton(onClick = { showBookPicker = false }) { Text("Cerrar") } }
        )
    }
}

@Composable
private fun SearchScreen(
    query: String, results: List<Passage>, links: List<WebLink>, cardColor: Color, textColor: Color, subtle: Color,
    onQueryChange: (String) -> Unit, onSearch: () -> Unit, onVoice: () -> Unit,
    onListen: (Passage) -> Unit, onOpenPassage: (Passage) -> Unit, onOpenLink: (String) -> Unit,
    onLinksFound: (String) -> List<WebLink>
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = query, onValueChange = onQueryChange,
            label = { Text("Pregunta o tema") },
            placeholder = { Text("¿Qué es la meditación?") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            singleLine = true
        )
        Spacer(Modifier.height(12.dp))
        ActionButton("Buscar en todos los libros", Icons.Default.Search, onSearch)
        Spacer(Modifier.height(12.dp))
        ActionButton("Micrófono por voz", Icons.Default.Mic, onVoice)
        Spacer(Modifier.height(12.dp))
        val matchingLinks = remember(query, links) { if (query.isBlank()) emptyList() else onLinksFound(query) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
            if (results.isEmpty() && query.isNotBlank()) {
                item { Text("Escribe una consulta y pulsa Buscar; se mostrarán coincidencias dentro de tus libros.", color = subtle) }
            }
            itemsIndexed(results, key = { index, result -> "${result.book.id}-${result.index}-$index" }) { _, passage ->
                CardBlock(cardColor) {
                    Text(passage.book.title, color = Gold, fontWeight = FontWeight.Bold)
                    Text(passage.text, color = textColor)
                    ActionButton("Escuchar respuesta", Icons.Default.PlayArrow, { onListen(passage) })
                    ActionButton("Abrir libro aquí", Icons.Default.Book, { onOpenPassage(passage) })
                }
            }
            if (matchingLinks.isNotEmpty()) {
                item { Text("Enlaces relacionados", color = Gold, fontWeight = FontWeight.Bold) }
                itemsIndexed(matchingLinks) { _, link ->
                    CardBlock(cardColor) {
                        Text(link.title, color = textColor, fontWeight = FontWeight.Bold)
                        Text(link.description, color = subtle)
                        ActionButton("Abrir enlace", Icons.Default.Language, { onOpenLink(link.url) })
                    }
                }
            }
        }
    }
}

@Composable
private fun CardBlock(color: Color, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = color),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Gold.copy(alpha = 0.48f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
private fun ActionButton(
    label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit, enabled: Boolean = true, danger: Boolean = false
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (danger) Color(0xFFE07A86) else Gold),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = if (danger) Color(0xFFF39CA6) else Violet,
            disabledContentColor = Color.Gray
        )
    ) {
        androidx.compose.material3.Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
        Spacer(Modifier.size(9.dp))
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SmallAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Gold),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Violet)
    ) {
        androidx.compose.material3.Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
        Spacer(Modifier.size(5.dp))
        Text(label, fontSize = 12.sp)
    }
}

@Composable
private fun BookFormDialog(onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Agregar libro") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
                OutlinedTextField(author, { author = it }, label = { Text("Autor") }, singleLine = true)
                OutlinedTextField(content, { content = it }, label = { Text("Contenido") }, minLines = 5)
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && content.isNotBlank(),
                onClick = { onSave(title.trim(), author.trim().ifBlank { "Autor desconocido" }, content.trim()) }
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun LinkFormDialog(onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    val normalized = remember(url) { if (url.startsWith("https://") || url.startsWith("http://")) url else "https://$url" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Agregar dirección web") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
                OutlinedTextField(description, { description = it }, label = { Text("Descripción") }, minLines = 2)
                OutlinedTextField(url, { url = it }, label = { Text("URL") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && android.util.Patterns.WEB_URL.matcher(normalized).matches(),
                onClick = { onSave(title.trim(), description.trim(), normalized) }
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
