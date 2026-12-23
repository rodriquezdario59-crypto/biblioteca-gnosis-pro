package com.gnosis.biblioteca

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.Locale

enum class LibraryTab(val title: String) {
    READER("Lector"),
    SEARCH("Buscar"),
    LINKS("Enlaces"),
    NOTES("Notas")
}

data class Book(
    val id: String,
    val title: String,
    val author: String,
    val category: String,
    val content: String
) {
    fun paragraphs(): List<String> =
        content.split("\n\n", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}

data class PassageMatch(
    val book: Book,
    val index: Int,
    val text: String
)

data class NoteItem(
    val id: Long = System.currentTimeMillis(),
    val bookTitle: String,
    val content: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF0E1116)
                ) {
                    GnosisLibraryApp()
                }
            }
        }
    }
}
class GnosisRepository(private val books: List<Book>) {
    fun search(query: String): List<PassageMatch> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        val results = mutableListOf<PassageMatch>()
        for (book in books) {
            book.paragraphs().forEachIndexed { idx, paragraph ->
                if (
                    paragraph.contains(clean, ignoreCase = true) ||
                    book.title.contains(clean, ignoreCase = true) ||
                    book.category.contains(clean, ignoreCase = true)
                ) {
                    results.add(PassageMatch(book = book, index = idx, text = paragraph))
                }
            }
        }
        return results
    }
}

fun defaultBooks(): List<Book> = listOf(
    Book(
        id = "meditacion",
        title = "Ciencia de la Meditación",
        author = "Biblioteca Gnóstica",
        category = "Práctica Interior",
        content = """
            La meditación profunda comienza cuando la mente aprende a observar sin identificar ni juzgar cada pensamiento que surge en la pantalla del entendimiento.

            Al relajar el cuerpo físico y armonizar la respiración, la conciencia se libera gradualmente de las tensiones mecánicas del día y penetra en el silencio interior.

            En ese estado de quietud vigilante, la comprensión directa reemplaza al razonamiento superficial y permite captar el significado íntimo de cada enseñanza.
        """.trimIndent()
    ),
    Book(
        id = "autoconocimiento",
        title = "Psicología del Autoconocimiento",
        author = "Biblioteca Gnóstica",
        category = "Psicología",
        content = """
            Conocerse a sí mismo exige autoobservación constante de instante en instante, diferenciando entre la esencia consciente y las reacciones automáticas.

            Cuando comprendemos el origen de una emoción negativa, esta pierde su fuerza mecánica y se transforma en serenidad y claridad mental.

            El recuerdo de sí mismo en medio de las actividades cotidianas despierta la atención plena y fortalece la voluntad consciente.
        """.trimIndent()
    ),
    Book(
        id = "alquimia",
        title = "Simbolismo y Transmutación",
        author = "Biblioteca Gnóstica",
        category = "Filosofía",
        content = """
            Los antiguos tratados alquímicos describen en lenguaje simbólico el refinamiento de las energías vitales y anímicas del ser humano.

            La transmutación interior requiere disciplina, pureza de intención y equilibrio entre pensamiento, sentimiento y acción consciente.

            Cada símbolo tradicional es una llave destinada a despertar facultades latentes cuando se estudia con reflexión y práctica diaria.
        """.trimIndent()
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GnosisLibraryApp() {
    val context = LocalContext.current
    val books = remember { defaultBooks() }
    val repository = remember(books) { GnosisRepository(books) }

    var selectedTab by remember { mutableStateOf(LibraryTab.READER) }
    var selectedBook by remember { mutableStateOf(books.first()) }
    var selectedParagraph by remember { mutableIntStateOf(0) }
    var pastedText by remember { mutableStateOf("") }
    var latestPastedText by remember { mutableStateOf("") }

    var readerFontSize by remember { mutableFloatStateOf(17f) }
    var speechRate by remember { mutableFloatStateOf(1.0f) }
    var speechPitch by remember { mutableFloatStateOf(1.0f) }

    var speaking by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }

    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PassageMatch>>(emptyList()) }
    var webUrl by remember { mutableStateOf("https://www.google.com") }
    var notes by remember { mutableStateOf<List<NoteItem>>(emptyList()) }

    val bgColor = Color(0xFF0E1116)
    val cardColor = Color(0xFF171C24)
    val textColor = Color(0xFFF1F5F9)
    val subtleText = Color(0xFF94A3B8)
    val accentColor = Color(0xFF38BDF8)

    val recognitionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (spoken.isNotEmpty()) {
            query = spoken
            searchResults = repository.search(spoken)
        }
    }

    val audioPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchRecognition(context, recognitionLauncher::launch)
        }
    }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }

    DisposableEffect(context) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = engine?.setLanguage(Locale("es", "ES"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine?.language = Locale.getDefault()
                }
                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        speaking = true
                        paused = false
                    }

                    override fun onDone(utteranceId: String?) {
                        speaking = false
                        paused = false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        speaking = false
                        paused = false
                    }
                })
                tts = engine
            }
        }
        onDispose {
            engine?.stop()
            engine?.shutdown()
            tts = null
        }
    }

    LaunchedEffect(speechRate, speechPitch, tts) {
        tts?.setSpeechRate(speechRate)
        tts?.setPitch(speechPitch)
    }

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Biblioteca Gnosis Pro",
                        color = textColor,
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cardColor)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = cardColor) {
                LibraryTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        LibraryTab.READER -> Icons.Default.MenuBook
                        LibraryTab.SEARCH -> Icons.Default.Search
                        LibraryTab.LINKS -> Icons.Default.Language
                        LibraryTab.NOTES -> Icons.Default.EditNote
                    }
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(icon, contentDescription = tab.title) },
                        label = { Text(tab.title) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(bgColor)
        ) {
            when (selectedTab) {
                LibraryTab.READER -> ReaderScreen(
                    book = selectedBook,
                    selectedParagraph = selectedParagraph,
                    pastedText = pastedText,
                    onPastedTextChange = {
                        pastedText = it
                        latestPastedText = it
                    },
                    fontSize = readerFontSize,
                    speechRate = speechRate,
                    speechPitch = speechPitch,
                    speaking = speaking,
                    paused = paused,
                    cardColor = cardColor,
                    textColor = textColor,
                    subtleText = subtleText,
                    onFontChange = { readerFontSize = it },
                    onRateChange = { speechRate = it },
                    onPitchChange = { speechPitch = it },
                    onChooseBook = {
                        selectedBook = it
                        selectedParagraph = 0
                        pastedText = ""
                        latestPastedText = ""
                    },
                    availableBooks = books,
                    onSpeak = { index ->
                        if (latestPastedText.isNotBlank()) {
                            speakParagraph(tts, latestPastedText, "pasted-text")
                        } else {
                            selectedParagraph = index
                            speakParagraph(
                                tts,
                                selectedBook.paragraphs().getOrElse(index) { "" },
                                "reader-$index"
                            )
                        }
                    },
                    onPauseResume = {
                        if (speaking) {
                            tts?.stop()
                            speaking = false
                            paused = true
                        } else {
                            if (latestPastedText.isNotBlank()) {
                                speakParagraph(tts, latestPastedText, "pasted-text")
                            } else {
                                speakParagraph(
                                    tts,
                                    selectedBook.paragraphs().getOrElse(selectedParagraph) { "" },
                                    "reader-$selectedParagraph"
                                )
                            }
                            speaking = true
                            paused = false
                        }
                    },
                    onStop = {
                        tts?.stop()
                        speaking = false
                        paused = false
                    }
                )

                LibraryTab.SEARCH -> SearchScreen(
                    query = query,
                    results = searchResults,
                    cardColor = cardColor,
                    textColor = textColor,
                    subtle = subtleText,
                    onQueryChange = { query = it },
                    onSearch = { searchResults = repository.search(query) },
                    onSearchWeb = { term ->
                        val encoded = Uri.encode(term.trim())
                        webUrl = if (encoded.isNotEmpty()) {
                            "https://google.com"
                        } else {
                            "https://www.google.com"
                        }
                        selectedTab = LibraryTab.LINKS
                    },
                    onVoice = {
                        if (ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            launchRecognition(context, recognitionLauncher::launch)
                        } else {
                            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onListen = { passage ->
                        selectedBook = passage.book
                        selectedParagraph = passage.index
                        pastedText = ""
                        latestPastedText = ""
                        selectedTab = LibraryTab.READER
                        speakParagraph(tts, passage.text, "reader-${passage.index}")
                    },
                    onOpenPassage = { passage ->
                        selectedBook = passage.book
                        selectedParagraph = passage.index
                        pastedText = ""
                        latestPastedText = ""
                        selectedTab = LibraryTab.READER
                    }
                )

                LibraryTab.LINKS -> LinksScreen(
                    url = webUrl,
                    onUrlChange = { webUrl = it },
                    cardColor = cardColor,
                    textColor = textColor,
                    subtleText = subtleText,
                    accentColor = accentColor
                )

                LibraryTab.NOTES -> NotesScreen(
                    notes = notes,
                    currentBookTitle = selectedBook.title,
                    cardColor = cardColor,
                    textColor = textColor,
                    subtleText = subtleText,
                    onAddNote = { content ->
                        if (content.isNotBlank()) {
                            notes = listOf(
                                NoteItem(
                                    bookTitle = selectedBook.title,
                                    content = content.trim()
                                )
                            ) + notes
                        }
                    },
                    onDeleteNote = { id ->
                        notes = notes.filterNot { it.id == id }
                    }
                )
            }
        }
    }
}

@Composable
fun ReaderScreen(
    book: Book,
    selectedParagraph: Int,
    pastedText: String,
    onPastedTextChange: (String) -> Unit,
    fontSize: Float,
    speechRate: Float,
    speechPitch: Float,
    speaking: Boolean,
    paused: Boolean,
    cardColor: Color,
    textColor: Color,
    subtleText: Color,
    onFontChange: (Float) -> Unit,
    onRateChange: (Float) -> Unit,
    onPitchChange: (Float) -> Unit,
    onChooseBook: (Book) -> Unit,
    availableBooks: List<Book>,
    onSpeak: (Int) -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit
) {
    val paragraphs = remember(book) { book.paragraphs() }
    var showBookMenu by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = cardColor),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(book.title, color = textColor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("${book.author} · ${book.category}", color = subtleText, fontSize = 13.sp)
                        }
                        Box {
                            OutlinedButton(onClick = { showBookMenu = true }) {
                                Text("Libros")
                            }
                            DropdownMenu(
                                expanded = showBookMenu,
                                onDismissRequest = { showBookMenu = false }
                            ) {
                                availableBooks.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item.title) },
                                        onClick = {
                                            onChooseBook(item)
                                            showBookMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onSpeak(selectedParagraph) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.VolumeUp, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Leer")
                        }
                        OutlinedButton(
                            onClick = onPauseResume,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (speaking) "Pausar" else if (paused) "Reanudar" else "Continuar")
                        }
                        OutlinedButton(onClick = onStop) {
                            Icon(Icons.Default.Stop, contentDescription = "Detener")
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Tamaño letra: ${fontSize.toInt()} sp", color = subtleText, fontSize = 12.sp)
                    Slider(value = fontSize, onValueChange = onFontChange, valueRange = 13f..26f)

                    Text("Velocidad voz: ${"%.1f".format(speechRate)}x", color = subtleText, fontSize = 12.sp)
                    Slider(value = speechRate, onValueChange = onRateChange, valueRange = 0.6f..1.8f)

                    Text("Tono voz: ${"%.1f".format(speechPitch)}", color = subtleText, fontSize = 12.sp)
                    Slider(value = speechPitch, onValueChange = onPitchChange, valueRange = 0.7f..1.5f)
                }
            }
        }

        item {
            OutlinedTextField(
                value = pastedText,
                onValueChange = onPastedTextChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Pegar texto personalizado para leer en voz alta") },
                minLines = 2,
                maxLines = 5
            )
        }

        itemsIndexed(paragraphs) { index, paragraph ->
            val isSelected = index == selectedParagraph && pastedText.isBlank()
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSpeak(index) },
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) Color(0xFF1E293B) else cardColor
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = paragraph,
                    color = textColor,
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize * 1.45f).sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
    }
}

@Composable
fun SearchScreen(
    query: String,
    results: List<PassageMatch>,
    cardColor: Color,
    textColor: Color,
    subtle: Color,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSearchWeb: (String) -> Unit,
    onVoice: () -> Unit,
    onListen: (PassageMatch) -> Unit,
    onOpenPassage: (PassageMatch) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                onQueryChange(it)
                onSearch()
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Buscar en la biblioteca o en la web") },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = onVoice) {
                    Icon(Icons.Default.Mic, contentDescription = "Buscar por voz")
                }
            }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSearch, modifier = Modifier.weight(1f)) {
                Text("Buscar aquí")
            }
            OutlinedButton(
                onClick = { onSearchWeb(query) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Buscar en Web")
            }
        }

        if (results.isEmpty() && query.isNotBlank()) {
            Text(
                text = "Sin coincidencias internas. Prueba 'Buscar en Web'.",
                color = subtle,
                fontSize = 14.sp
            )
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results) { match ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = cardColor),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "${match.book.title} · Párrafo ${match.index + 1}",
                            color = subtle,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = match.text, color = textColor, fontSize = 15.sp)
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onListen(match) }) {
                                Text("Escuchar")
                            }
                            OutlinedButton(onClick = { onOpenPassage(match) }) {
                                Text("Abrir")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LinksScreen(
    url: String,
    onUrlChange: (String) -> Unit,
    cardColor: Color,
    textColor: Color,
    subtleText: Color,
    accentColor: Color
) {
    var inputUrl by remember(url) { mutableStateOf(url) }
    val quickLinks = listOf(
        "Google" to "https://www.google.com",
        "Wikipedia" to "https://wikipedia.org",
        "Archive.org" to "https://archive.org"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputUrl,
                onValueChange = { inputUrl = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("URL") }
            )
            Button(
                onClick = {
                    val formatted = if (
                        inputUrl.startsWith("http://") || inputUrl.startsWith("https://")
                    ) {
                        inputUrl.trim()
                    } else {
                        "https://${inputUrl.trim()}"
                    }
                    onUrlChange(formatted)
                }
            ) {
                Text("Ir")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            quickLinks.forEach { (label, link) ->
                AssistChip(
                    onClick = {
                        inputUrl = link
                        onUrlChange(link)
                    },
                    label = { Text(label, color = accentColor) }
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxSize(),
            colors = CardDefaults.cardColors(containerColor = cardColor),
            shape = RoundedCornerShape(12.dp)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = WebViewClient()
                        loadUrl(url)
                    }
                },
                update = { webView ->
                    if (webView.url != url) {
                        webView.loadUrl(url)
                    }
                }
            )
        }
    }
}

@Composable
fun NotesScreen(
    notes: List<NoteItem>,
    currentBookTitle: String,
    cardColor: Color,
    textColor: Color,
    subtleText: Color,
    onAddNote: (String) -> Unit,
    onDeleteNote: (Long) -> Unit
) {
    var draftNote by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Notas de estudio · $currentBookTitle",
            color = subtleText,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )

        OutlinedTextField(
            value = draftNote,
            onValueChange = { draftNote = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Escribe una reflexión o apunte") },
            minLines = 2,
            maxLines = 4
        )

        Button(
            onClick = {
                onAddNote(draftNote)
                draftNote = ""
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Guardar nota")
        }

        if (notes.isEmpty()) {
            Text(
                text = "Aún no tienes notas guardadas.",
                color = subtleText,
                fontSize = 14.sp
            )
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(notes, key = { it.id }) { note ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = cardColor),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = note.bookTitle,
                                color = subtleText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(text = note.content, color = textColor, fontSize = 15.sp)
                        }
                        IconButton(onClick = { onDeleteNote(note.id) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Eliminar nota",
                                tint = subtleText
                            )
                        }
                    }
                }
            }
        }
    }
}

fun speakParagraph(tts: TextToSpeech?, text: String, utteranceId: String) {
    val clean = text.trim()
    if (clean.isEmpty() || tts == null) return
    tts.stop()
    tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
}

fun launchRecognition(context: Context, launcher: (Intent) -> Unit) {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        )
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
        putExtra(RecognizerIntent.EXTRA_PROMPT, "Habla para buscar en la biblioteca...")
    }
    if (intent.resolveActivity(context.packageManager) != null) {
        launcher(intent)
    }
}
