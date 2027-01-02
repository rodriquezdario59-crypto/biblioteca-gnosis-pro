package com.gnosis.biblioteca

import android.Manifest 
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LibraryTab(val title: String) {
    LIBRARY("Biblioteca"),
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
    val content: String,
    val isCustom: Boolean = false,
    val sourceUri: String? = null,
    val isPdf: Boolean = false
) {
    fun paragraphs(): List<String> =
        content.split("\n\n", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}

private data class ReaderPage(
    val text: String,
    val startOffset: Int,
    val endOffset: Int
)

private data class ImportedBookPayload(
    val title: String,
    val extractedText: String,
    val sourceUri: String?,
    val isPdf: Boolean
)

private suspend fun renderPdfPageBitmap(
    file: File,
    pageIndex: Int,
    maxWidth: Int = 1080
): Bitmap? = withContext(Dispatchers.IO) {
    if (!file.exists() || file.length() <= 0L) {
        throw IOException("El archivo PDF no existe o está vacío.")
    }

    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            if (pageIndex !in 0 until renderer.pageCount) {
                null
            } else {
                renderer.openPage(pageIndex).use { page ->
                    val width = page.width.coerceAtMost(maxWidth).coerceAtLeast(1)
                    val height = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        android.graphics.Canvas(bitmap).drawColor(android.graphics.Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    } catch (exception: Throwable) {
                        bitmap.recycle()
                        throw exception
                    }
                }
            }
        }
    }
}

private fun getPdfPageCount(file: File): Int {
    if (!file.exists() || file.length() <= 0L) {
        throw IOException("El archivo PDF no existe o está vacío.")
    }
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer -> renderer.pageCount }
    }
}

private fun paginateText(
    content: String,
    fontSizeSp: Float,
    widthPx: Int,
    heightPx: Int,
    scaledDensity: Float
): List<ReaderPage> {
    if (content.isEmpty()) return listOf(ReaderPage("", 0, 0))

    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = fontSizeSp * scaledDensity
    }
    val layout = StaticLayout.Builder.obtain(
        content,
        0,
        content.length,
        paint,
        widthPx.coerceAtLeast(1)
    )
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setIncludePad(false)
        .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
        .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
        .setLineSpacing(paint.textSize * 0.45f, 1f)
        .build()

    val pages = mutableListOf<ReaderPage>()
    var firstLine = 0
    while (firstLine < layout.lineCount) {
        val pageTop = layout.getLineTop(firstLine)
        var lastLine = firstLine
        while (
            lastLine + 1 < layout.lineCount &&
            layout.getLineBottom(lastLine + 1) - pageTop <= heightPx.coerceAtLeast(1)
        ) {
            lastLine++
        }
        val start = layout.getLineStart(firstLine)
        val end = layout.getLineEnd(lastLine).coerceAtLeast(start)
        pages.add(ReaderPage(content.substring(start, end), start, end))
        firstLine = lastLine + 1
    }
    return pages
}

data class PassageMatch(
    val book: Book,
    val index: Int,
    val text: String,
    val contextBefore: String = "",
    val contextAfter: String = "",
    val pageLabel: String = ""
)

data class NoteItem(
    val id: Long = System.currentTimeMillis(),
    val bookTitle: String,
    val content: String
)

data class SavedBookmark(
    val title: String,
    val url: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF0E1116)
                ) {
                                        val context = LocalContext.current
                    var isActivated by remember { mutableStateOf(isAppActivated(context)) }
                    if (isActivated) {
                        GnosisLibraryApp()
                    } else {
                        ActivationScreen(onActivated = { isActivated = true })
                    }

                }
            }
        }
    }
}
object StorageHelper {
    private const val PREFS_NAME = "biblioteca_gnosis_prefs"
    private const val KEY_BOOKS = "custom_books_json"
    private const val KEY_BOOKMARKS = "saved_bookmarks_json"
    private const val KEY_NOTES = "saved_notes_json"
    private const val KEY_RECENT_BOOKS = "recent_books_json"

    fun loadRecentBookIds(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_BOOKS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveRecentBookIds(context: Context, ids: List<String>) {
        val arr = JSONArray()
        ids.forEach(arr::put)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_RECENT_BOOKS, arr.toString()).apply()
    }

    fun loadCustomBooks(context: Context): List<Book> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_BOOKS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                Book(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    author = obj.optString("author", "Importado"),
                    category = obj.optString("category", "Biblioteca Personal"),
                    content = File(context.filesDir, "book_texts/${obj.getString("id")}.txt")
                        .takeIf { it.exists() }
                        ?.readText(Charsets.UTF_8)
                        ?: obj.optString("content", ""),
                    isCustom = true,
                    sourceUri = obj.optString("sourceUri").takeIf { it.isNotBlank() },
                    isPdf = obj.optBoolean("isPdf", false)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCustomBooks(context: Context, books: List<Book>) {
        val arr = JSONArray()
        val textDirectory = File(context.filesDir, "book_texts").apply { mkdirs() }
        books.filter { it.isCustom }.forEach { book ->
            File(textDirectory, "${book.id}.txt")
                .writeText(book.content, Charsets.UTF_8)
            arr.put(JSONObject().apply {
                put("id", book.id)
                put("title", book.title)
                put("author", book.author)
                put("category", book.category)
                put("content", "")
                put("sourceUri", book.sourceUri)
                put("isPdf", book.isPdf)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_BOOKS, arr.toString()).apply()
    }

    fun loadBookmarks(context: Context): List<SavedBookmark> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_BOOKMARKS, null)
        if (raw == null) {
            return listOf(
                SavedBookmark("Google", "https://google.com"),
                SavedBookmark("Wikipedia Español", "https://wikipedia.org"),
                SavedBookmark("Archive.org", "https://archive.org")
            )
        }
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                SavedBookmark(obj.getString("title"), obj.getString("url"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveBookmarks(context: Context, list: List<SavedBookmark>) {
        val arr = JSONArray()
        list.forEach { bm ->
            arr.put(JSONObject().apply {
                put("title", bm.title)
                put("url", bm.url)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_BOOKMARKS, arr.toString()).apply()
    }

    fun loadNotes(context: Context): List<NoteItem> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_NOTES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                NoteItem(
                    id = obj.getLong("id"),
                    bookTitle = obj.getString("bookTitle"),
                    content = obj.getString("content")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveNotes(context: Context, notes: List<NoteItem>) {
        val arr = JSONArray()
        notes.forEach { note ->
            arr.put(JSONObject().apply {
                put("id", note.id)
                put("bookTitle", note.bookTitle)
                put("content", note.content)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_NOTES, arr.toString()).apply()
    }
}
fun cleanPdfPageText(raw: String): String {
    val lines = raw.replace("\r\n", "\n")
        .split("\n")
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    if (lines.isEmpty()) return ""

    val paragraphs = mutableListOf<String>()
    val current = StringBuilder()

    for (line in lines) {
        if (current.isEmpty()) {
            current.append(line)
        } else {
            val prevText = current.toString()
            if (prevText.endsWith("-") && line.firstOrNull()?.isLowerCase() == true) {
                current.deleteCharAt(current.length - 1)
                current.append(line)
            } else if (
                prevText.endsWith(".") ||
                prevText.endsWith(":") ||
                prevText.endsWith("!") ||
                prevText.endsWith("?") ||
                prevText.endsWith("»")
            ) {
                paragraphs.add(prevText)
                current.clear()
                current.append(line)
            } else {
                current.append(" ").append(line)
            }
        }
    }
    if (current.isNotEmpty()) {
        paragraphs.add(current.toString())
    }
    return paragraphs.joinToString("\n")
}

fun extractTextFromUri(context: Context, uri: Uri): Pair<String, String> {
    var fileName = "Documento Importado"
    if (uri.scheme == "file") {
        fileName = File(uri.path.orEmpty()).name.substringBeforeLast(".")
    } else {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (nameIdx >= 0 && cursor.moveToFirst()) {
                fileName = cursor.getString(nameIdx).substringBeforeLast(".")
            }
        }
    }

    val mime = if (uri.scheme == "file") "" else context.contentResolver.getType(uri).orEmpty()
    val lower = uri.toString().lowercase()

    if (mime == "application/pdf" || lower.endsWith(".pdf")) {
        return try {
            PDFBoxResourceLoader.init(context.applicationContext)
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                PDDocument.load(inputStream).use { document ->
                    val totalPages = document.numberOfPages
                    val stripper = PDFTextStripper()
                    val fullText = StringBuilder()

                    for (page in 1..totalPages) {
                        stripper.startPage = page
                        stripper.endPage = page
                        val cleanedPage = cleanPdfPageText(stripper.getText(document))
                        if (cleanedPage.isNotEmpty()) {
                            fullText.append("[Página $page de $totalPages]\n")
                            fullText.append(cleanedPage)
                            fullText.append("\n\n")
                        }
                    }

                    val result = fullText.toString().trim()
                    if (result.length > 20) {
                        fileName to result
                    } else {
                        fileName to "Archivo PDF '$fileName' ($totalPages páginas). Este PDF contiene solo imágenes escaneadas sin capa de texto."
                    }
                }
            } ?: (fileName to "")
        } catch (e: Exception) {
            fileName to "Error al leer el PDF '$fileName': ${e.localizedMessage ?: "formato no soportado"}"
        }
    }

    val text = context.contentResolver.openInputStream(uri)?.use { input ->
        BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
    }.orEmpty()
    return fileName to text.trim()
}

private fun downloadAndExtractBook(
    context: Context,
    downloadUrl: String,
    userAgent: String?,
    contentDisposition: String?,
    mimeType: String?
): Pair<String, String> {
    var currentUrl = URL(downloadUrl)
    if (currentUrl.protocol !in setOf("http", "https")) {
        throw IOException("El enlace de descarga no es HTTP o HTTPS.")
    }

    val directory = File(context.filesDir, "libros_descargados").apply {
        if (!exists() && !mkdirs()) {
            throw IOException("No se pudo crear la carpeta de libros.")
        }
        if (!isDirectory) throw IOException("La carpeta de libros no es válida.")
    }

    var responseDisposition: String? = null
    var responseMimeType: String? = null
    var temporaryFile: File? = null
    var savedFile: File? = null
    var connection: HttpURLConnection? = null

    try {
        var responseCode = -1
        for (redirectCount in 0..10) {
            connection = (currentUrl.openConnection() as? HttpURLConnection)
                ?: throw IOException("No se pudo abrir la conexión de descarga.")
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.requestMethod = "GET"
            userAgent?.takeIf { it.isNotBlank() }?.let {
                connection.setRequestProperty("User-Agent", it)
            }
            CookieManager.getInstance().getCookie(currentUrl.toExternalForm())
                ?.takeIf { it.isNotBlank() }
                ?.let { connection.setRequestProperty("Cookie", it) }

            responseCode = connection.responseCode
            if (responseCode in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("El servidor redirigió la descarga sin indicar destino.")
                val redirectedUrl = URL(currentUrl, location)
                if (redirectedUrl.protocol !in setOf("http", "https")) {
                    throw IOException("El servidor redirigió a un protocolo no compatible.")
                }
                connection.disconnect()
                if (redirectCount == 10) {
                    throw IOException("La descarga excedió el límite de redirecciones.")
                }
                currentUrl = redirectedUrl
                continue
            }
            if (responseCode !in 200..299) {
                throw IOException("El servidor respondió con el código $responseCode.")
            }

            responseDisposition = connection.getHeaderField("Content-Disposition")
            responseMimeType = connection.contentType?.substringBefore(";")
            temporaryFile = File.createTempFile("libro-", ".part", directory)
            connection.inputStream.use { input ->
                FileOutputStream(temporaryFile).use { output ->
                    input.copyTo(output)
                }
            }
            connection.disconnect()
            break
        }
        if (responseCode !in 200..299 || temporaryFile == null) {
            throw IOException("No se pudo completar la descarga.")
        }
        if (temporaryFile.length() == 0L) {
            throw IOException("El servidor entregó un archivo vacío.")
        }

        val effectiveMimeType = responseMimeType ?: mimeType
        val guessedName = URLUtil.guessFileName(
            currentUrl.toExternalForm(),
            responseDisposition ?: contentDisposition,
            effectiveMimeType
        )
        val safeName = guessedName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim(' ', '.')
            .ifBlank { "libro_descargado" }
        val extension = safeName.substringAfterLast('.', "").lowercase()
        if (extension !in setOf("pdf", "txt")) {
            throw IOException("Formato no compatible. Descarga un libro PDF o TXT.")
        }

        val suffix = safeName.substringAfterLast('.', "")
        val base = safeName.substringBeforeLast('.', safeName).take(150)
            .ifBlank { "libro_descargado" }
        val fileName = "$base.$suffix"
        var candidate = File(directory, fileName)
        var duplicate = 2
        while (candidate.exists()) {
            candidate = File(directory, "$base ($duplicate).$suffix")
            duplicate++
        }
        if (!temporaryFile.renameTo(candidate)) {
            throw IOException("No se pudo guardar el libro en el almacenamiento privado.")
        }
        savedFile = candidate

        val (title, extractedText) = extractTextFromUri(context, Uri.fromFile(candidate))
        if (extractedText.isBlank() || extractedText.startsWith("Error al leer el PDF")) {
            throw IOException("No se pudo leer el libro descargado.")
        }
        return title.ifBlank { base } to extractedText
    } catch (exception: Exception) {
        savedFile?.delete()
        throw exception
    } finally {
        connection?.disconnect()
        temporaryFile?.delete()
    }
}

class GnosisRepository(private val books: List<Book>) {
    private val stopWords = setOf(
        "que", "qué", "como", "cómo", "cual", "cuál", "cuales", "cuáles",
        "donde", "dónde", "cuando", "cuándo", "quien", "quién", "por", "para",
        "con", "sin", "sobre", "entre", "hasta", "desde", "del", "las", "los",
        "una", "uno", "unos", "unas", "esta", "este", "esto", "estos", "estas",
        "ese", "esa", "eso", "esos", "esas", "son", "ser", "fue", "era", "hay",
        "tiene", "tienen", "dice", "habla", "explica", "significa", "libro", "pdf"
    )

    private fun normalize(input: String): String {
        return input.lowercase()
            .replace("á", "a")
            .replace("é", "e")
            .replace("í", "i")
            .replace("ó", "o")
            .replace("ú", "u")
            .replace("ü", "u")
    }

    fun search(query: String): List<PassageMatch> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()

        val normClean = normalize(clean)
        val keywords = normClean
            .replace(Regex("[^a-z0-9ñ\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()

        val scored = mutableListOf<Pair<Int, PassageMatch>>()

        for (book in books) {
            val paras = book.paragraphs()
            var currentPage = ""
            paras.forEachIndexed { idx, paragraph ->
                if (paragraph.startsWith("[Página ") && paragraph.endsWith("]")) {
                    currentPage = paragraph.removePrefix("[").removeSuffix("]")
                    return@forEachIndexed
                }

                val normPara = normalize(paragraph)
                var score = 0

                if (normPara.contains(normClean)) {
                    score += 100
                }

                if (keywords.isNotEmpty()) {
                    val matchedWords = keywords.count { word -> normPara.contains(word) }
                    if (matchedWords == keywords.size) {
                        score += 50 + matchedWords * 10
                    } else if (matchedWords > 0 && (keywords.size == 1 || matchedWords >= (keywords.size + 1) / 2)) {
                        score += matchedWords * 10
                    }
                }

                if (score > 0) {
                    val before = paras.getOrNull(idx - 1)
                        ?.takeUnless { it.startsWith("[Página ") }
                        .orEmpty()
                    val after = paras.getOrNull(idx + 1)
                        ?.takeUnless { it.startsWith("[Página ") }
                        .orEmpty()

                    scored.add(
                        score to PassageMatch(
                            book = book,
                            index = idx,
                            text = paragraph,
                            contextBefore = before,
                            contextAfter = after,
                            pageLabel = currentPage
                        )
                    )
                }
            }
        }

        return scored
            .sortedByDescending { it.first }
            .take(60)
            .map { it.second }
    }
}

fun defaultBooks(): List<Book> = listOf(
    Book(
        id = "meditacion",
        title = "Ciencia de la Meditación",
        author = "Biblioteca Gnóstica",
        category = "Práctica Interior",
        content = """
            La meditación profunda comienza cuando la mente aprende a observar sin identificarse con los pensamientos pasajeros.

            Al relajar el cuerpo físico y armonizar la respiración, la conciencia se libera gradualmente de la agitación mecánica.

            En ese estado de quietud vigilante, la comprensión directa reemplaza al razonamiento superficial.
        """.trimIndent()
    ),
    Book(
        id = "autoconocimiento",
        title = "Psicología del Autoconocimiento",
        author = "Biblioteca Gnóstica",
        category = "Psicología",
        content = """
            Conocerse a sí mismo exige autoobservación constante de instante en instante, en la vida práctica y cotidiana.

            Cuando comprendemos el origen de una emoción negativa, esta pierde su fuerza mecánica sobre nuestra conducta.

            El recuerdo de sí mismo en medio de las actividades cotidianas despierta la atención consciente.
        """.trimIndent()
    ),
    Book(
        id = "alquimia",
        title = "Simbolismo y Transmutación",
        author = "Biblioteca Gnóstica",
        category = "Filosofía",
        content = """
            Los antiguos tratados alquímicos describen en lenguaje simbólico el refinamiento de las energías creadoras del ser humano.

            La transmutación interior requiere disciplina, pureza de intención y equilibrio entre mente, emoción y voluntad.

            Cada símbolo tradicional es una llave destinada a despertar facultades latentes en la conciencia.
        """.trimIndent()
    )
)
private fun loadAssetTxtBooks(context: Context): List<Book> {
    val files = try {
        context.assets.list("")?.filter {
            it.endsWith(".txt", ignoreCase = true) && !it.equals("leeme.txt", ignoreCase = true)
        } ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }
    return files.sorted().mapNotNull { fileName ->
        try {
            val content = context.assets.open(fileName).bufferedReader(Charsets.UTF_8).use {
                it.readText().trim()
            }
            if (content.isBlank()) null
            else Book(
                id = "asset_$fileName",
                title = fileName.substringBeforeLast(".").replace("_", " ").trim(),
                author = "Biblioteca Gnóstica",
                category = "Libros incluidos",
                content = content,
                isCustom = false
            )
        } catch (_: Exception) {
            null
        }
    }
}


private fun loadDownloadedBooks(context: Context): List<Book> {
    return context.filesDir.walkTopDown()
        .filter { it.isFile && it.extension.lowercase() in setOf("pdf", "txt") }
        .sortedByDescending { it.lastModified() }
        .mapNotNull { file ->
            val (title, content) = extractTextFromUri(context, Uri.fromFile(file))
            if (content.isBlank() || content.startsWith("Error al leer el PDF")) {
                null
            } else {
                Book(
                    id = "downloaded_file_${file.name}",
                    title = title.ifBlank { file.nameWithoutExtension },
                    author = "Archivo Descargado",
                    category = "PDF / Texto",
                    content = content,
                    isCustom = true,
                    sourceUri = Uri.fromFile(file).toString(),
                    isPdf = file.extension.equals("pdf", ignoreCase = true)
                )
            }
        }.toList()
}

private fun findDownloadedBookSource(context: Context, title: String): Pair<String?, Boolean> {
    val directory = File(context.filesDir, "libros_descargados")
    val file = directory.listFiles()
        ?.firstOrNull {
            it.isFile &&
                it.nameWithoutExtension.equals(title, ignoreCase = true) &&
                it.extension.lowercase() in setOf("pdf", "txt")
        }
    return file?.let {
        Uri.fromFile(it).toString() to it.extension.equals("pdf", ignoreCase = true)
    } ?: (null to false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GnosisLibraryApp() {
    val context = LocalContext.current
    val downloadScope = rememberCoroutineScope()
    var allBooks by remember {
        mutableStateOf(StorageHelper.loadCustomBooks(context) + defaultBooks())
    }
    val latestBooks by rememberUpdatedState(allBooks)
        LaunchedEffect(context) {
        val loadedBooks = withContext(Dispatchers.IO) {
            loadAssetTxtBooks(context) + loadDownloadedBooks(context)
        }
        allBooks = (latestBooks + loadedBooks).distinctBy { it.title }
    }

    val repository = remember(allBooks) { GnosisRepository(allBooks) }

    var selectedTab by remember { mutableStateOf(LibraryTab.LIBRARY) }
    var selectedBook by remember { mutableStateOf(allBooks.first()) }
    var recentBookIds by remember { mutableStateOf(StorageHelper.loadRecentBookIds(context)) }
    var selectedParagraph by remember { mutableIntStateOf(0) }
    var scrollSignal by remember { mutableIntStateOf(0) }
    var pastedText by remember { mutableStateOf("") }
    var latestPastedText by remember { mutableStateOf("") }
    var isLoadingBook by remember { mutableStateOf(false) }

    var readerFontSize by remember { mutableFloatStateOf(17f) }
    var speechRate by remember { mutableFloatStateOf(1.0f) }
    var speechPitch by remember { mutableFloatStateOf(1.0f) }

    var speaking by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var autoAdvance by remember { mutableStateOf(false) }
    var speechText by remember { mutableStateOf("") }
    var speechOffset by remember { mutableIntStateOf(0) }
    var speechOffsetBase by remember { mutableIntStateOf(0) }
    var speechUtteranceId by remember { mutableStateOf("") }
    var utteranceSequence by remember { mutableIntStateOf(0) }

    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PassageMatch>>(emptyList()) }
    var bookmarks by remember { mutableStateOf(StorageHelper.loadBookmarks(context)) }
    var webUrl by remember { mutableStateOf(bookmarks.firstOrNull()?.url ?: "https://google.com") }
    var notes by remember { mutableStateOf(StorageHelper.loadNotes(context)) }

    val bgColor = Color(0xFF0E1116)
    val cardColor = Color(0xFF171C24)
    val textColor = Color(0xFFF1F5F9)
    val subtleText = Color(0xFF94A3B8)
    val accentColor = Color(0xFF38BDF8)

    val currentBookState by rememberUpdatedState(selectedBook)
    val currentParagraphState by rememberUpdatedState(selectedParagraph)
    val autoAdvanceState by rememberUpdatedState(autoAdvance)
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    val ttsState by rememberUpdatedState(tts)

    fun markBookAsRecent(book: Book) {
        recentBookIds = (listOf(book.id) + recentBookIds.filterNot { it == book.id }).take(30)
        StorageHelper.saveRecentBookIds(context, recentBookIds)
    }

    fun registerImportedBook(
        title: String,
        extractedText: String,
        author: String,
        id: String,
        sourceUri: String? = null,
        isPdf: Boolean = false
    ) {
        autoAdvance = false
        tts?.stop()
        speaking = false
        paused = false
        speechText = ""
        speechOffset = 0
        speechOffsetBase = 0
        speechUtteranceId = ""
        val newBook = Book(
            id = id,
            title = title,
            author = author,
            category = "PDF / Texto",
            content = extractedText,
            isCustom = true,
            sourceUri = sourceUri,
            isPdf = isPdf
        )
        val updated = listOf(newBook) + allBooks
        allBooks = updated
        StorageHelper.saveCustomBooks(context, updated)
        selectedBook = newBook
        markBookAsRecent(newBook)
        selectedParagraph = 0
        scrollSignal++
        pastedText = ""
        latestPastedText = ""
        selectedTab = LibraryTab.READER
    }

    fun speakFromIndex(index: Int) {
        val paras = currentBookState.paragraphs()
        if (paras.isEmpty()) return
        var target = index.coerceIn(0, paras.lastIndex)
        while (target < paras.size && paras[target].startsWith("[Página ") && paras[target].endsWith("]")) {
            target++
        }
        if (target >= paras.size) {
            autoAdvance = false
            speaking = false
            paused = false
            return
        }
        selectedParagraph = target
        scrollSignal++
        autoAdvance = true
        speechText = cleanSpeechText(paras[target])
        speechOffset = 0
        speechOffsetBase = 0
        speechUtteranceId = "reader-$target-${utteranceSequence++}"
        speakParagraph(ttsState, speechText, speechUtteranceId)
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isLoadingBook = true
            downloadScope.launch {
                var openingImportedBook = false
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val displayName = context.contentResolver.query(
                            uri,
                            null,
                            null,
                            null,
                            null
                        )?.use { cursor ->
                            val nameIndex = cursor.getColumnIndex(
                                android.provider.OpenableColumns.DISPLAY_NAME
                            )
                            if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
                        }
                        val mimeType = context.contentResolver.getType(uri)
                        val isPdf = mimeType == "application/pdf" ||
                            displayName?.endsWith(".pdf", ignoreCase = true) == true
                        val safeName = displayName
                            ?.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                            ?.takeIf { it.isNotBlank() }
                            ?: "importado"
                        val extension = if (isPdf) ".pdf" else ".txt"
                        val baseName = safeName.substringBeforeLast('.', safeName)
                            .ifBlank { "importado" }
                        val directory = File(context.filesDir, "reader_sources")
                        if (!directory.exists() && !directory.mkdirs()) {
                            throw IOException("No se pudo crear la carpeta de libros importados.")
                        }
                        if (!directory.isDirectory) {
                            throw IOException("La carpeta de libros importados no es válida.")
                        }
                        val copy = File(directory, "${System.currentTimeMillis()}-$baseName$extension")
                        try {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(copy).use { output -> input.copyTo(output) }
                            } ?: throw IOException("No se pudo leer el archivo original.")
                            if (copy.length() == 0L) {
                                throw IOException("El archivo seleccionado está vacío.")
                            }
                        } catch (exception: Throwable) {
                            copy.delete()
                            throw exception
                        }
                        val (title, extractedText) = extractTextFromUri(context, uri)
                        ImportedBookPayload(
                            title,
                            extractedText,
                            Uri.fromFile(copy).toString(),
                            isPdf
                        )
                    }
                    if (imported.extractedText.isNotBlank()) {
                        registerImportedBook(
                            imported.title,
                            imported.extractedText,
                            "Archivo Importado",
                            "custom_${System.currentTimeMillis()}",
                            imported.sourceUri,
                            imported.isPdf
                        )
                        openingImportedBook = true
                    } else {
                        Toast.makeText(context, "No se pudo leer el archivo seleccionado.", Toast.LENGTH_LONG).show()
                    }
                } catch (exception: Throwable) {
                    if (exception is CancellationException) throw exception
                    Toast.makeText(
                        context,
                        "No se pudo importar el libro: ${exception.localizedMessage ?: "error desconocido"}",
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    if (!openingImportedBook) isLoadingBook = false
                }
            }
        }
    }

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
                        if (utteranceId != speechUtteranceId || paused) return
                        speaking = true
                        paused = false
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != speechUtteranceId || paused) return
                        speaking = false
                        paused = false
                        speechText = ""
                        speechOffset = 0
                        speechOffsetBase = 0
                        if (autoAdvanceState && utteranceId?.startsWith("reader-") == true) {
                            val nextIndex = currentParagraphState + 1
                            if (nextIndex < currentBookState.paragraphs().size) {
                                speakFromIndex(nextIndex)
                            } else {
                                autoAdvance = false
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId != speechUtteranceId || paused) return
                        speaking = false
                        paused = false
                        autoAdvance = false
                        speechText = ""
                        speechOffset = 0
                        speechOffsetBase = 0
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        if (utteranceId == speechUtteranceId && !paused) {
                            speaking = false
                            speechText = ""
                            speechOffset = 0
                            speechOffsetBase = 0
                        }
                    }

                    override fun onRangeStart(
                        utteranceId: String?,
                        start: Int,
                        end: Int,
                        frame: Int
                    ) {
                        if (utteranceId == speechUtteranceId) {
                            speechOffset = (speechOffsetBase + start).coerceIn(0, speechText.length)
                        }
                    }
                })
                tts = engine
            }
        }
        onDispose {
            autoAdvance = false
            engine?.stop()
            engine?.shutdown()
            tts = null
        }
    }

    LaunchedEffect(speechRate, speechPitch, tts) {
        tts?.setSpeechRate(speechRate)
        tts?.setPitch(speechPitch)
    }

    fun pauseResumeSpeech() {
        if (speaking) {
            speaking = false
            paused = true
            tts?.stop()
        } else if (paused) {
            val resumeOffset = speechOffset.coerceIn(0, speechText.length)
            val remainingText = speechText.substring(resumeOffset)
            if (remainingText.isNotBlank()) {
                speechOffsetBase = resumeOffset
                speechUtteranceId = if (speechUtteranceId.startsWith("reader-")) {
                    "reader-$selectedParagraph-${utteranceSequence++}"
                } else {
                    "pasted-text-${utteranceSequence++}"
                }
                paused = false
                speaking = true
                speakParagraph(tts, remainingText, speechUtteranceId)
            } else if (speechUtteranceId.startsWith("reader-")) {
                speakFromIndex(selectedParagraph + 1)
            } else {
                paused = false
            }
        } else if (latestPastedText.isNotBlank()) {
            autoAdvance = false
            speechText = cleanSpeechText(latestPastedText)
            speechOffset = 0
            speechOffsetBase = 0
            speechUtteranceId = "pasted-text-${utteranceSequence++}"
            speakParagraph(tts, speechText, speechUtteranceId)
        } else {
            speakFromIndex(selectedParagraph)
        }
    }

    fun stopSpeech() {
        autoAdvance = false
        tts?.stop()
        speaking = false
        paused = false
        speechText = ""
        speechOffset = 0
        speechOffsetBase = 0
        speechUtteranceId = ""
    }

    Scaffold(
        containerColor = bgColor,
        topBar = {
            if (selectedTab != LibraryTab.READER) {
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
            }
        },
        bottomBar = {
            if (selectedTab != LibraryTab.READER) {
                NavigationBar(containerColor = cardColor) {
                    LibraryTab.entries.forEach { tab ->
                        val icon = when (tab) {
                            LibraryTab.LIBRARY -> Icons.Default.MenuBook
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
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(bgColor)
        ) {
            when (selectedTab) {
                LibraryTab.LIBRARY -> LibraryScreen(
                    books = allBooks,
                    recentBookIds = recentBookIds,
                    onImportFile = {
                        filePickerLauncher.launch(arrayOf("application/pdf", "text/plain"))
                    },
                    onOpenBook = { book ->
                        isLoadingBook = true
                        stopSpeech()
                        selectedBook = book
                        selectedParagraph = 0
                        scrollSignal++
                        pastedText = ""
                        latestPastedText = ""
                        markBookAsRecent(book)
                        selectedTab = LibraryTab.READER
                    }
                )
                LibraryTab.READER -> ReaderScreen(
                    book = selectedBook,
                    onReturnToLibrary = {
                        stopSpeech()
                        selectedTab = LibraryTab.LIBRARY
                    },
                    selectedParagraph = selectedParagraph,
                    scrollSignal = scrollSignal,
                    pastedText = pastedText,
                    onLoadingChange = { isLoadingBook = it },
                    onPastedTextChange = {
                        pastedText = it
                        latestPastedText = it
                    },
                    onSavePastedAsBook = { title ->
                        if (latestPastedText.isNotBlank()) {
                            val cleanTitle = title.trim().ifEmpty { "Texto Guardado" }
                            val newBook = Book(
                                id = "pasted_${System.currentTimeMillis()}",
                                title = cleanTitle,
                                author = "Texto Pegado",
                                category = "Biblioteca Personal",
                                content = latestPastedText.trim(),
                                isCustom = true
                            )
                            val updated = listOf(newBook) + allBooks
                            allBooks = updated
                            StorageHelper.saveCustomBooks(context, updated)
                            selectedBook = newBook
                            markBookAsRecent(newBook)
                            selectedParagraph = 0
                            scrollSignal++
                            pastedText = ""
                            latestPastedText = ""
                        }
                    },
                    onImportFile = {
                        filePickerLauncher.launch(arrayOf("application/pdf", "text/plain"))
                    },
                    onDeleteCustomBook = { bookToDelete ->
                        val updated = allBooks.filterNot { it.id == bookToDelete.id }
                        allBooks = updated
                        StorageHelper.saveCustomBooks(context, updated)
                        if (selectedBook.id == bookToDelete.id) {
                            selectedBook = updated.first()
                            selectedParagraph = 0
                            scrollSignal++
                        }
                    },fontSize = readerFontSize,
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
                        isLoadingBook = true
                        stopSpeech()
                        selectedBook = it
                        markBookAsRecent(it)
                        selectedParagraph = 0
                        scrollSignal++
                        pastedText = ""
                        latestPastedText = ""
                    },
                    onJumpToParagraph = { targetIndex ->
                        selectedParagraph = targetIndex
                        scrollSignal++
                    },
                    onPageParagraphChange = { selectedParagraph = it },
                    availableBooks = allBooks,
                    onSpeak = { index ->
                        if (latestPastedText.isNotBlank()) {
                            autoAdvance = false
                            speechText = cleanSpeechText(latestPastedText)
                            speechOffset = 0
                            speechOffsetBase = 0
                            speechUtteranceId = "pasted-text-${utteranceSequence++}"
                            speakParagraph(tts, speechText, speechUtteranceId)
                        } else {
                            speakFromIndex(index)
                        }
                    },
                    onPauseResume = {
                        pauseResumeSpeech()
                    },
                    onStop = ::stopSpeech
                )
                LibraryTab.SEARCH -> SearchScreen(
                    query = query,
                    results = searchResults,
                    cardColor = cardColor,
                    textColor = textColor,
                    subtle = subtleText,
                    onQueryChange = { query = it },
                    onSearch = { searchResults = repository.search(query) },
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
                        markBookAsRecent(passage.book)
                        selectedParagraph = passage.index
                        scrollSignal++
                        pastedText = ""
                        latestPastedText = ""
                        selectedTab = LibraryTab.READER
                        speakFromIndex(passage.index)
                    },
                    onOpenPassage = { passage ->
                        selectedBook = passage.book
                        markBookAsRecent(passage.book)
                        selectedParagraph = passage.index
                        scrollSignal++
                        pastedText = ""
                        latestPastedText = ""
                        selectedTab = LibraryTab.READER
                    }
                )

                LibraryTab.LINKS -> LinksScreen(
                    url = webUrl,
                    downloadScope = downloadScope,
                    onUrlChange = { webUrl = it },
                    bookmarks = bookmarks,
                    onSaveBookmark = { title, link ->
                        val cleanUrl = link.trim()
                        if (cleanUrl.isNotEmpty()) {
                            val cleanTitle = title.trim().ifEmpty {
                                cleanUrl.removePrefix("https://").removePrefix("http://").take(28)
                            }
                            val updated = listOf(SavedBookmark(cleanTitle, cleanUrl)) +
                                bookmarks.filterNot { it.url == cleanUrl }
                            bookmarks = updated
                            StorageHelper.saveBookmarks(context, updated)
                        }
                    },
                    onDeleteBookmark = { bm ->
                        val updated = bookmarks.filterNot { it.url == bm.url }
                        bookmarks = updated
                        StorageHelper.saveBookmarks(context, updated)
                    },
                    onBookDownloaded = { title, extractedText ->
                        val (sourceUri, isPdf) = findDownloadedBookSource(context, title)
                        registerImportedBook(
                            title,
                            extractedText,
                            "Archivo Descargado",
                            "downloaded_${System.currentTimeMillis()}",
                            sourceUri,
                            isPdf
                        )
                        Toast.makeText(context, "Libro listo para leer", Toast.LENGTH_SHORT).show()
                    },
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
                    onImportFile = {
                        filePickerLauncher.launch(arrayOf("application/pdf", "text/plain"))
                    },
                    onAddNote = { content ->
                        if (content.isNotBlank()) {
                            val updated = listOf(
                                NoteItem(
                                    bookTitle = selectedBook.title,
                                    content = content.trim()
                                )
                            ) + notes
                            notes = updated
                            StorageHelper.saveNotes(context, updated)
                        }
                    },
                    onDeleteNote = { id ->
                        val updated = notes.filterNot { it.id == id }
                        notes = updated
                        StorageHelper.saveNotes(context, updated)
                    }
                )
            }

            if (isLoadingBook) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.58f)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = cardColor,
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 8.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            CircularProgressIndicator()
                            Text("Cargando libro...", color = textColor)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    books: List<Book>,
    recentBookIds: List<String>,
    onImportFile: () -> Unit,
    onOpenBook: (Book) -> Unit
) {
    var selectedFilter by remember { mutableStateOf("Mis Libros") }
    val visibleBooks = when (selectedFilter) {
        "Recientes" -> recentBookIds.mapNotNull { id -> books.firstOrNull { it.id == id } }
        else -> books
    }
    val rows = visibleBooks.chunked(2)
    val wood = Brush.verticalGradient(
        listOf(Color(0xFFA47148), Color(0xFF7F4F24), Color(0xFF582F0E))
    )
    val cream = Color(0xFFF4EBDD)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF21180F))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Estantería",
                modifier = Modifier.weight(1f),
                color = Color(0xFFF4EBDD),
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
            FilledTonalButton(onClick = onImportFile) {
                Icon(Icons.Default.FileUpload, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Importar")
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("Mis Libros", "Recientes").forEach { filter ->
                val selected = selectedFilter == filter
                Text(
                    text = filter,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { selectedFilter = filter }
                        .background(
                            if (selected) Color(0xFF7F4F24) else Color.Transparent,
                            RoundedCornerShape(8.dp)
                        )
                        .padding(vertical = 10.dp),
                    color = if (selected) Color.White else Color(0xFFD6C7B4),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (rows.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(125.dp)
                                .background(cream, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                .padding(18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (selectedFilter == "Recientes") {
                                    "Aún no has abierto ningún libro."
                                } else {
                                    "Tu estantería está vacía. Importa un libro PDF o TXT para empezar."
                                },
                                color = Color(0xFF4A3828),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                fontSize = 15.sp
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(18.dp)
                                .shadow(8.dp)
                                .background(wood)
                        )
                    }
                }
            }
            items(rows) { rowBooks ->
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        rowBooks.forEach { book ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(0.75f)
                                    .shadow(9.dp, RoundedCornerShape(6.dp))
                                    .background(cream, RoundedCornerShape(6.dp))
                                    .border(1.dp, Color(0xFFE0D2BE), RoundedCornerShape(6.dp))
                                    .clickable { onOpenBook(book) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = book.author.ifBlank { book.category },
                                    color = Color(0xFF8A6848),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = book.paragraphs()
                                        .filterNot { it.startsWith("[Página ") }
                                        .firstOrNull()
                                        ?.take(220)
                                        .orEmpty()
                                        .ifBlank { "Sin vista previa disponible." },
                                    modifier = Modifier.weight(1f),
                                    color = Color(0xFF5A4A3A),
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    maxLines = 8,
                                    overflow = TextOverflow.Ellipsis
                                )
                                HorizontalDivider(color = Color(0xFFD8C8B2))
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    text = book.title,
                                    color = Color(0xFF342619),
                                    fontSize = 14.sp,
                                    lineHeight = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (rowBooks.size == 1) {
                            Spacer(Modifier.weight(1f).aspectRatio(0.75f))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(18.dp)
                            .shadow(8.dp)
                            .background(wood)
                    )
                }
            }
        }
    }
}

@Composable
fun SpeechMiniPlayer(
    speaking: Boolean,
    paused: Boolean,
    cardColor: Color,
    textColor: Color,
    subtleText: Color,
    onPauseResume: () -> Unit,
    onStop: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(cardColor)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = if (paused) "En pausa" else "Leyendo...",
            color = if (speaking) textColor else subtleText,
            modifier = Modifier.weight(1f),
            fontWeight = FontWeight.SemiBold
        )
        OutlinedButton(onClick = onPauseResume) {
            Text(if (speaking) "Pausar" else "Reanudar")
        }
        OutlinedButton(onClick = onStop) {
            Icon(Icons.Default.Stop, contentDescription = "Detener locución")
            Spacer(modifier = Modifier.width(4.dp))
            Text("Detener")
        }
    }

                            
                            
}

data class ChapterEntry(
    val title: String,
    val paragraphIndex: Int,
    val pageLabel: String = ""
)

fun extractChaptersFromBook(paragraphs: List<String>): List<ChapterEntry> {
    if (paragraphs.isEmpty()) return emptyList()

    val pageIndexMap = mutableMapOf<Int, Int>()
    var currentPageNum: Int? = null
    val paragraphPageMap = IntArray(paragraphs.size) { -1 }

    paragraphs.forEachIndexed { idx, p ->
        if (p.startsWith("[Página ") && p.endsWith("]")) {
            val num = p.removePrefix("[Página ").substringBefore(" ").toIntOrNull()
            if (num != null) {
                currentPageNum = num
                pageIndexMap.putIfAbsent(num, idx)
            }
        }
        paragraphPageMap[idx] = currentPageNum ?: -1
    }

    val results = mutableListOf<ChapterEntry>()
    val seenTitles = mutableSetOf<String>()

    val tocLineRegex = Regex("""^(.{4,95}?)[\s.\-·_]{2,}(\d{1,4})\s*$""")
    var inTocSection = false

    paragraphs.forEachIndexed { idx, raw ->
        if (raw.startsWith("[Página ") && raw.endsWith("]")) return@forEachIndexed
        val line = raw.trim()
        val lower = line.lowercase()

        if (lower == "índice" || lower == "indice" || lower == "contenido" ||
            lower == "sumario" || lower == "tabla de contenido" || lower == "tabla de contenidos"
        ) {
            inTocSection = true
            if (seenTitles.add("indice_inicio")) {
                val pNum = paragraphPageMap[idx]
                results.add(
                    ChapterEntry(
                        title = "📑 Índice del libro",
                        paragraphIndex = idx,
                        pageLabel = if (pNum > 0) "Pág. $pNum" else ""
                    )
                )
            }
            return@forEachIndexed
        }

        val tocMatch = tocLineRegex.find(line)
        if (tocMatch != null) {
            val chapterTitle = tocMatch.groupValues[1].trim().trimEnd('.', '-', '·', '_')
            val targetPage = tocMatch.groupValues[2].toIntOrNull()
            if (chapterTitle.length >= 3 && targetPage != null && pageIndexMap.containsKey(targetPage)) {
                val key = "${chapterTitle.lowercase()}_$targetPage"
                if (seenTitles.add(key)) {
                    results.add(
                        ChapterEntry(
                            title = chapterTitle,
                            paragraphIndex = pageIndexMap[targetPage] ?: idx,
                            pageLabel = "Pág. $targetPage"
                        )
                    )
                }
            }
        } else if (inTocSection && line.length > 140) {
            inTocSection = false
        }
    }

    val headingRegex = Regex(
        """^(cap[íi]tulo|lecci[óo]n|conferencia|tratado|parte|secci[óo]n|pr[óo]logo|introducci[óo]n|ep[íi]logo|prefacio|mensaje|c[áa]tedra)\b.*""",
        RegexOption.IGNORE_CASE
    )
    val romanOrNumHeadingRegex = Regex("""^([IVXLCDM]{1,7}|[0-9]{1,3})[\.\-\)]\s+[A-ZÁÉÍÓÚÑ][A-ZÁÉÍÓÚÑa-záéíóúñ0-9\s,;:'"¿?¡!\-]{3,80}$""")

    paragraphs.forEachIndexed { idx, raw ->
        if (raw.startsWith("[Página ") && raw.endsWith("]")) return@forEachIndexed
        val line = raw.trim()
        if (line.length !in 4..95) return@forEachIndexed
        if (tocLineRegex.matches(line)) return@forEachIndexed

        val isAllCapsTitle = line.length in 5..75 &&
            line == line.uppercase() &&
            line.any { it.isLetter() } &&
            !line.endsWith(".") &&
            !line.endsWith(",")

        if (headingRegex.matches(line) || romanOrNumHeadingRegex.matches(line) || isAllCapsTitle) {
            val pNum = paragraphPageMap[idx]
            val normKey = line.lowercase().take(40)
            if (seenTitles.add(normKey)) {
                results.add(
                    ChapterEntry(
                        title = line,
                        paragraphIndex = idx,
                        pageLabel = if (pNum > 0) "Pág. $pNum" else "Párr. ${idx + 1}"
                    )
                )
            }
        }
    }

    return results
}

                
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderToolsScreen(
    book: Book,
    selectedParagraph: Int,
    scrollSignal: Int,
    pastedText: String,
    onPastedTextChange: (String) -> Unit,
    onSavePastedAsBook: (String) -> Unit,
    onImportFile: () -> Unit,
    onDeleteCustomBook: (Book) -> Unit,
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
    onJumpToParagraph: (Int) -> Unit,
    availableBooks: List<Book>,
    onSpeak: (Int) -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit
) {
    val paragraphs = remember(book) { book.paragraphs() }
    val chapters = remember(book) { extractChaptersFromBook(paragraphs) }
    var showBookMenu by remember { mutableStateOf(false) }
    var showIndexDialog by remember { mutableStateOf(false) }
    var bookSearchQuery by remember { mutableStateOf("") }
    var chapterSearchQuery by remember { mutableStateOf("") }
    var customBookTitle by remember { mutableStateOf("") }
    var pageInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val filteredBooks = remember(availableBooks, bookSearchQuery) {
        val q = bookSearchQuery.trim().lowercase()
        if (q.isEmpty()) emptyList()
        else availableBooks.filter {
            it.title.lowercase().contains(q) ||
                it.author.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }

    val filteredChapters = remember(chapters, chapterSearchQuery) {
        val q = chapterSearchQuery.trim().lowercase()
        if (q.isEmpty()) chapters
        else chapters.filter {
            it.title.lowercase().contains(q) || it.pageLabel.lowercase().contains(q)
        }
    }

    val hasPageHeaders = remember(paragraphs) {
        paragraphs.any { it.startsWith("[Página ") && it.endsWith("]") }
    }

    LaunchedEffect(book.id, selectedParagraph, scrollSignal) {
        if (paragraphs.isNotEmpty() && selectedParagraph in paragraphs.indices) {
            listState.scrollToItem(selectedParagraph + 2)
        }
    }

    if (showIndexDialog) {
        AlertDialog(
            onDismissRequest = {
                showIndexDialog = false
                chapterSearchQuery = ""
            },
            containerColor = cardColor,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Índice de Capítulos",
                        color = textColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                    Text(
                        text = book.title,
                        color = subtleText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = chapterSearchQuery,
                        onValueChange = { chapterSearchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Filtrar capítulo o página...") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null)
                        },
                        trailingIcon = {
                            if (chapterSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { chapterSearchQuery = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = "Limpiar")
                                }
                            }
                        }
                    )

                    if (filteredChapters.isEmpty()) {
                        Text(
                            text = if (chapters.isEmpty()) {
                                "No se detectaron capítulos automáticos en este archivo. Usa 'Ir a página' o el buscador general."
                            } else {
                                "Ningún capítulo coincide con '$chapterSearchQuery'."
                            },
                            color = subtleText,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(filteredChapters) { chapter ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onJumpToParagraph(chapter.paragraphIndex)
                                            showIndexDialog = false
                                            chapterSearchQuery = ""
                                        },
                                    colors = CardDefaults.cardColors(
                                        containerColor = Color(0xFF0E1116)
                                    ),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = chapter.title,
                                            color = textColor,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (chapter.pageLabel.isNotEmpty()) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = chapter.pageLabel,
                                                color = Color(0xFF38BDF8),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showIndexDialog = false
                        chapterSearchQuery = ""
                    }
                ) {
                    Text("Cerrar")
                }
            }
        )
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        contentPadding = PaddingValues(bottom = if (speaking || paused) 84.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = cardColor),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    OutlinedTextField(
                        value = bookSearchQuery,
                        onValueChange = { bookSearchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Buscar libro guardado...") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = "Buscar libro")
                        },
                        trailingIcon = {
                            if (bookSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { bookSearchQuery = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = "Limpiar búsqueda")
                                }
                            }
                        }
                    )

                    if (bookSearchQuery.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        if (filteredBooks.isEmpty()) {
                            Text(
                                text = "No hay libros guardados con ese nombre.",
                                color = subtleText,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                            )
                        } else {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                filteredBooks.forEach { matchedBook ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                onChooseBook(matchedBook)
                                                bookSearchQuery = ""
                                            },
                                        colors = CardDefaults.cardColors(
                                            containerColor = Color(0xFF0E1116)
                                        ),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = matchedBook.title,
                                                    color = textColor,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 14.sp
                                                )
                                                Text(
                                                    text = "${matchedBook.author} · ${matchedBook.category}",
                                                    color = subtleText,
                                                    fontSize = 11.sp
                                                )
                                            }
                                            Text(
                                                text = "Abrir",
                                                color = Color(0xFF38BDF8),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = book.title,
                                color = textColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                            Text(
                                text = "${book.author} · ${book.category}",
                                color = subtleText,
                                fontSize = 13.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box {
                                OutlinedButton(onClick = { showBookMenu = true }) {
                                    Text("Libros (${availableBooks.size})")
                                }
                                DropdownMenu(
                                    expanded = showBookMenu,
                                    onDismissRequest = { showBookMenu = false }
                                ) {
                                    availableBooks.forEach { item ->
                                        DropdownMenuItem(
                                            text = {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = item.title,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    if (item.isCustom) {
                                                        IconButton(
                                                            onClick = {
                                                                onDeleteCustomBook(item)
                                                                showBookMenu = false
                                                            }
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Delete,
                                                                contentDescription = "Eliminar"
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                            onClick = {
                                                onChooseBook(item)
                                                showBookMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    chapterSearchQuery = ""
                                    showIndexDialog = true
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FormatListBulleted,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Índice (${chapters.size})")
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = onImportFile,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Importar libro PDF o TXT")
                    }

                    if (hasPageHeaders) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = pageInput,
                                onValueChange = { pageInput = it.filter { ch -> ch.isDigit() } },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                label = { Text("Ir a página (ej. 122)") }
                            )
                            Button(
                                onClick = {
                                    val targetPage = pageInput.toIntOrNull()
                                    if (targetPage != null) {
                                        val idx = paragraphs.indexOfFirst {
                                            it.startsWith("[Página $targetPage ")
                                        }
                                        if (idx >= 0) {
                                            onJumpToParagraph(idx)
                                        }
                                    }
                                }
                            ) {
                                Text("Ir")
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
                            Text(if (speaking) "Pausar" else if (paused) "Reanudar" else "Pausar")
                        }
                        OutlinedButton(onClick = onStop) {Icon(Icons.Default.Stop, contentDescription = "Detener")
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text("Tamaño letra: ${fontSize.toInt()} sp", color = subtleText, fontSize = 13.sp)
                    Slider(value = fontSize, onValueChange = onFontChange, valueRange = 13f..28f)

                    Text("Velocidad voz: ${"%.1f".format(speechRate)}x", color = subtleText, fontSize = 13.sp)
                    Slider(value = speechRate, onValueChange = onRateChange, valueRange = 0.6f..1.8f)

                    Text("Tono voz: ${"%.1f".format(speechPitch)}", color = subtleText, fontSize = 13.sp)
                    Slider(value = speechPitch, onValueChange = onPitchChange, valueRange = 0.7f..1.4f)
                }
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = cardColor),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pastedText,
                        onValueChange = onPastedTextChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Pegar texto para leer o guardar en biblioteca") },
                        minLines = 2,
                        maxLines = 5
                    )
                    if (pastedText.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = customBookTitle,
                                onValueChange = { customBookTitle = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                label = { Text("Título del libro") }
                            )
                            Button(
                                onClick = {
                                    onSavePastedAsBook(customBookTitle)
                                    customBookTitle = ""
                                }
                            ) {
                                Text("Guardar libro")
                            }
                        }
                    }
                }
            }
        }

        itemsIndexed(paragraphs) { index, paragraph ->
            val isPageHeader = paragraph.startsWith("[Página ") && paragraph.endsWith("]")
            val isSelected = index == selectedParagraph && pastedText.isBlank()

            if (isPageHeader) {
                Text(
                    text = paragraph,
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                )
            } else {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSpeak(index) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) Color(0xFF1E3A5F) else cardColor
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
}

private fun readerPageForParagraph(
    book: Book,
    paragraphs: List<String>,
    pages: List<ReaderPage>,
    paragraphIndex: Int,
    pageCount: Int
): Int {
    if (pageCount <= 1 || paragraphs.isEmpty()) return 0
    val safeIndex = paragraphIndex.coerceIn(paragraphs.indices)
    if (book.isPdf) {
        for (index in safeIndex downTo 0) {
            val pageNumber = Regex("""^\[Página\s+(\d+)""")
                .find(paragraphs[index])
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
            if (pageNumber != null) return (pageNumber - 1).coerceIn(0, pageCount - 1)
        }
        return 0
    }

    val paragraph = paragraphs[safeIndex]
    val offset = book.content.indexOf(paragraph).takeIf { it >= 0 } ?: return 0
    return pages.indexOfFirst { offset >= it.startOffset && offset < it.endOffset }
        .takeIf { it >= 0 }
        ?.coerceIn(0, pageCount - 1)
        ?: 0
}

private fun readerParagraphForPage(
    book: Book,
    paragraphs: List<String>,
    pages: List<ReaderPage>,
    pageIndex: Int
): Int {
    if (paragraphs.isEmpty()) return 0
    if (book.isPdf) {
        val marker = paragraphs.indexOfFirst {
            Regex("""^\[Página\s+${pageIndex + 1}(?:\s|\])""").containsMatchIn(it)
        }
        if (marker >= 0) {
            return (marker + 1 until paragraphs.size)
                .firstOrNull {
                    !(paragraphs[it].startsWith("[Página ") && paragraphs[it].endsWith("]")) &&
                        paragraphs[it].isNotBlank()
                }
                ?: marker
        }
        return -1
    }

    val page = pages.getOrNull(pageIndex) ?: return 0
    return paragraphs.indexOfFirst { paragraph ->
        val start = book.content.indexOf(paragraph)
        val end = start + paragraph.length
        start >= 0 && end > page.startOffset && start < page.endOffset
    }.coerceAtLeast(0)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    book: Book,
    onReturnToLibrary: () -> Unit,
    selectedParagraph: Int,
    scrollSignal: Int,
    pastedText: String,
    onLoadingChange: (Boolean) -> Unit,
    onPastedTextChange: (String) -> Unit,
    onSavePastedAsBook: (String) -> Unit,
    onImportFile: () -> Unit,
    onDeleteCustomBook: (Book) -> Unit,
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
    onJumpToParagraph: (Int) -> Unit,
    onPageParagraphChange: (Int) -> Unit,
    availableBooks: List<Book>,
    onSpeak: (Int) -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var paragraphs by remember(book.id) { mutableStateOf(emptyList<String>()) }
    var chapters by remember(book.id) { mutableStateOf(emptyList<ChapterEntry>()) }
    var textPages by remember(book.id) { mutableStateOf(emptyList<ReaderPage>()) }
    var readerPreparationError by remember(book.id) { mutableStateOf<String?>(null) }
    var showReaderControls by remember { mutableStateOf(true) }
    var showIndexDialog by remember { mutableStateOf(false) }
    var showToolsDialog by remember { mutableStateOf(false) }
    var showSearchField by remember(book.id) { mutableStateOf(false) }
    var searchRequested by remember { mutableStateOf(false) }
    var searchQuery by remember(book.id) { mutableStateOf("") }
    val pdfFile = remember(book.id, book.sourceUri, book.isPdf) {
        if (book.isPdf) {
            book.sourceUri
                ?.takeIf(String::isNotBlank)
                ?.let(Uri::parse)
                ?.takeIf { it.scheme == "file" }
                ?.path
                ?.let(::File)
        } else {
            null
        }
    }
    var pdfError by remember(pdfFile) { mutableStateOf<String?>(null) }
    var pdfPageCount by remember(pdfFile) { mutableIntStateOf(1) }
    var currentPageScale by remember(book.id) { mutableFloatStateOf(1f) }
    var adjustCurrentPageZoom by remember(book.id) {
        mutableStateOf<((Float) -> Unit)?>(null)
    }

    BackHandler(enabled = !showIndexDialog && !showToolsDialog) {
        onReturnToLibrary()
    }

    LaunchedEffect(book.id) {
        showReaderControls = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0D12))
    ) {
        if (showReaderControls) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF171C24))
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onReturnToLibrary,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.ArrowBack,
                            contentDescription = "Volver a la estantería",
                            tint = Color.White
                        )
                    }
                    Text(
                        text = book.title,
                        modifier = Modifier.weight(1f),
                        color = textColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        onClick = { showIndexDialog = true },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            Icons.Default.FormatListBulleted,
                            contentDescription = "Índice de capítulos",
                            modifier = Modifier.size(18.dp),
                            tint = Color.White
                        )
                        Text(" ${chapters.size}", maxLines = 1, color = Color.White)
                    }
                    IconButton(
                        onClick = { showToolsDialog = true },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "Más opciones",
                            tint = Color.White
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { showSearchField = !showSearchField },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            if (showSearchField) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = if (showSearchField) "Cerrar búsqueda" else "Buscar texto",
                            tint = Color.White
                        )
                    }
                    TextButton(
                        onClick = {
                            if (book.isPdf) {
                                adjustCurrentPageZoom?.invoke(-0.2f)
                            } else {
                                onFontChange((fontSize - 1f).coerceAtLeast(13f))
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text("A-", color = Color.White, fontSize = 14.sp)
                    }
                    TextButton(
                        onClick = {
                            if (book.isPdf) {
                                adjustCurrentPageZoom?.invoke(0.2f)
                            } else {
                                onFontChange((fontSize + 1f).coerceAtMost(28f))
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text("A+", color = Color.White, fontSize = 14.sp)
                    }
                    IconButton(
                        onClick = {
                            try {
                                if (paused) onPauseResume()
                                else if (!speaking) onSpeak(selectedParagraph)
                            } catch (exception: Exception) {
                                Log.e("ReaderScreen", "No se pudo iniciar la lectura por voz.", exception)
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "Reproducir o reanudar lectura",
                            tint = if (speaking || paused) Color(0xFFFFD166) else Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            try {
                                if (speaking) onPauseResume()
                            } catch (exception: Exception) {
                                Log.e("ReaderScreen", "No se pudo pausar la lectura por voz.", exception)
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.Pause,
                            contentDescription = "Pausar lectura",
                            tint = if (speaking) Color(0xFFFFD166) else Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            try {
                                onStop()
                            } catch (exception: Exception) {
                                Log.e("ReaderScreen", "No se pudo detener la lectura por voz.", exception)
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "Detener lectura",
                            tint = Color.White
                        )
                    }
                }
                if (showSearchField) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
                        placeholder = { Text("Buscar texto", maxLines = 1, color = Color.White) },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = "Buscar texto",
                                tint = Color.White
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { searchRequested = true }
                        )
                    )
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val pageHeightPx = with(density) {
                (maxHeight - (if (showReaderControls) 100.dp else 0.dp) - 36.dp)
                    .coerceAtLeast(1.dp)
                    .roundToPx()
            }
            val textPageWidthPx = with(density) {
                (maxWidth - 48.dp).coerceAtLeast(1.dp).roundToPx()
            }
            LaunchedEffect(
                book.id,
                pdfFile,
                fontSize,
                textPageWidthPx,
                pageHeightPx,
                density.density,
                density.fontScale
            ) {
                onLoadingChange(true)
                try {
                    if (book.isPdf) {
                        val file = pdfFile
                            ?: throw IOException("No está disponible el archivo PDF original.")
                        pdfPageCount = withContext(Dispatchers.IO) {
                            getPdfPageCount(file).coerceAtLeast(1)
                        }
                    }
                    val (preparedParagraphs, preparedChapters, preparedPages) =
                        withContext(Dispatchers.Default) {
                            val parsedParagraphs = book.paragraphs()
                            Triple(
                                parsedParagraphs,
                                extractChaptersFromBook(parsedParagraphs),
                                if (book.isPdf) {
                                    emptyList()
                                } else {
                                    paginateText(
                                        content = book.content,
                                        fontSizeSp = fontSize,
                                        widthPx = textPageWidthPx,
                                        heightPx = pageHeightPx,
                                        scaledDensity = density.fontScale * density.density
                                    )
                                }
                            )
                        }
                    paragraphs = preparedParagraphs
                    chapters = preparedChapters
                    textPages = preparedPages
                    readerPreparationError = null
                    if (book.isPdf) pdfError = null
                } catch (exception: Throwable) {
                    if (exception is CancellationException) throw exception
                    val message = exception.localizedMessage ?: "No se pudo preparar el libro."
                    if (book.isPdf) pdfError = message else readerPreparationError = message
                } finally {
                    onLoadingChange(false)
                }
            }
            val pageCount = if (book.isPdf) {
                pdfPageCount
            } else {
                textPages.size.coerceAtLeast(1)
            }
            val initialPage = readerPageForParagraph(
                book,
                paragraphs,
                textPages,
                selectedParagraph,
                pageCount
            )
            val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { pageCount })
            val currentPage = pagerState.currentPage.coerceIn(0, pageCount - 1)

            LaunchedEffect(book.id, pageCount) {
                if (pagerState.currentPage != initialPage) pagerState.scrollToPage(initialPage)
            }

            LaunchedEffect(book.id, scrollSignal, pageCount) {
                val target = readerPageForParagraph(
                    book,
                    paragraphs,
                    textPages,
                    selectedParagraph,
                    pageCount
                )
                if (target != pagerState.currentPage) {
                    pagerState.animateScrollToPage(target)
                }
            }

            LaunchedEffect(searchRequested, searchQuery, pageCount) {
                if (searchRequested) {
                    val target = if (book.isPdf) {
                        paragraphs.indexOfFirst {
                            it.contains(searchQuery, ignoreCase = true)
                        }.takeIf { it >= 0 }?.let {
                            readerPageForParagraph(book, paragraphs, textPages, it, pageCount)
                        }
                    } else {
                        textPages.indexOfFirst {
                            it.text.contains(searchQuery, ignoreCase = true)
                        }.takeIf { it >= 0 } ?: book.content.indexOf(
                            searchQuery,
                            ignoreCase = true
                        ).takeIf { it >= 0 }?.let { offset ->
                            textPages.indexOfFirst {
                                offset >= it.startOffset && offset < it.endOffset
                            }.takeIf { it >= 0 }
                        }
                    }
                    if (target != null && searchQuery.isNotBlank()) {
                        pagerState.animateScrollToPage(target.coerceIn(0, pageCount - 1))
                    }
                    searchRequested = false
                }
            }

            LaunchedEffect(book.id, currentPage, pageCount) {
                val paragraphIndex = readerParagraphForPage(
                    book,
                    paragraphs,
                    textPages,
                    currentPage
                )
                if (paragraphIndex >= 0 && paragraphIndex != selectedParagraph) {
                    onPageParagraphChange(paragraphIndex)
                }
            }

            LaunchedEffect(book.id, currentPage) {
                currentPageScale = 1f
            }

            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = currentPageScale <= 1.02f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) { pageIndex ->
                var scale by remember(book.id, pageIndex) { mutableFloatStateOf(1f) }
                var offsetX by remember(book.id, pageIndex) { mutableFloatStateOf(0f) }
                var offsetY by remember(book.id, pageIndex) { mutableFloatStateOf(0f) }
                val adjustPageZoom = remember(book.id, pageIndex) {
                    { delta: Float ->
                        scale = (scale + delta).coerceIn(1f, 3f)
                        if (scale <= 1.02f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        }
                        if (pageIndex == pagerState.currentPage) currentPageScale = scale
                    }
                }

                LaunchedEffect(pagerState.currentPage) {
                    scale = 1f
                    offsetX = 0f
                    offsetY = 0f
                    if (pageIndex == pagerState.currentPage) currentPageScale = 1f
                }
                SideEffect {
                    if (pageIndex == pagerState.currentPage) {
                        currentPageScale = scale
                        adjustCurrentPageZoom = adjustPageZoom
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(book.id, pageIndex) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                if (nextScale <= 1.02f) {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    scale = nextScale
                                    val maxX = size.width * (scale - 1f) / 2f
                                    val maxY = size.height * (scale - 1f) / 2f
                                    offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                                    offsetY = (offsetY + pan.y).coerceIn(-maxY, maxY)
                                }
                                if (pageIndex == pagerState.currentPage) currentPageScale = scale
                            }
                        }
                        .pointerInput(book.id, pageIndex) {
                            detectTapGestures(
                                onTap = { showReaderControls = !showReaderControls },
                                onDoubleTap = {
                                    if (scale > 1.02f) {
                                        scale = 1f
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        scale = 2.2f
                                    }
                                    if (pageIndex == pagerState.currentPage) currentPageScale = scale
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY
                            )
                            .clipToBounds()
                    ) {
                    if (book.isPdf) {
                        val file = pdfFile
                        if (file != null) {
                            var pageError by remember(file, pageIndex) {
                                mutableStateOf<String?>(null)
                            }
                            val bitmap by produceState<Bitmap?>(
                                initialValue = null,
                                key1 = file,
                                key2 = pageIndex
                            ) {
                                pageError = null
                                try {
                                    value = renderPdfPageBitmap(file, pageIndex)
                                    pageError = if (value == null) {
                                        "No se pudo renderizar la página."
                                    } else {
                                        null
                                    }
                                } catch (exception: Throwable) {
                                    if (exception is CancellationException) throw exception
                                    pageError = exception.localizedMessage
                                        ?: "No se pudo renderizar la página."
                                }
                            }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap!!.asImageBitmap(),
                                    contentDescription = "Página ${pageIndex + 1}",
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            } else if (pageError != null) {
                                Text(
                                    pageError.orEmpty(),
                                    color = textColor,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(24.dp)
                                )
                            } else {
                                CircularProgressIndicator()
                            }
                        } else {
                            Text(
                                pdfError ?: "Abriendo PDF…",
                                color = textColor,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                    } else {
                        val page = textPages.getOrNull(pageIndex)
                        if (page != null) {
                            Text(
                                text = page.text,
                                color = Color(0xFF1B1A17),
                                fontSize = fontSize.sp,
                                lineHeight = (fontSize * 1.45f).sp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFFF5F1E8))
                                    .padding(horizontal = 24.dp, vertical = 18.dp)
                            )
                        } else if (readerPreparationError != null) {
                            Text(
                                readerPreparationError.orEmpty(),
                                color = textColor,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                    }
                }
             } 
           } 
                 if (showReaderControls) {
                    ReaderPageStrip(
                        currentPage = currentPage,
                        pageCount = pageCount,
                        chapters = chapters,
                        pageForParagraph = { index ->
                            readerPageForParagraph(book, paragraphs, textPages, index, pageCount)
                        },
                        onSelectPage = { index ->
                            scope.launch { pagerState.animateScrollToPage(index) }
                        },
                        onSearch = {
                            searchRequested = true
                        },
                        onShowIndex = { showIndexDialog = true },
                        onPrevious = {
                            scope.launch {
                                pagerState.animateScrollToPage((currentPage - 1).coerceAtLeast(0))
                            }
                        },
                        onNext = {
                            scope.launch {
                                pagerState.animateScrollToPage((currentPage + 1).coerceAtMost(pageCount - 1))
                            }
                        },
                        textColor = textColor,
                        subtleText = subtleText
                    )
                }
              } 
                if (speaking || paused) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = 12.dp,
                                bottom = if (showReaderControls) 64.dp else 12.dp
                            ),
                        color = Color(0xFF252D38),
                        shape = RoundedCornerShape(24.dp),
                        shadowElevation = 8.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    try {
                                        if (speaking || paused) onPauseResume()
                                        else onSpeak(selectedParagraph)
                                    } catch (exception: Exception) {
                                        Log.e("ReaderScreen", "No se pudo reanudar el audio.", exception)
                                    }
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    if (speaking) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (speaking) "Pausar lectura" else "Reanudar lectura",
                                    tint = Color.White
                                )
                            }
                            IconButton(
                                onClick = {
                                    try {
                                        onStop()
                                    } catch (exception: Exception) {
                                        Log.e("ReaderScreen", "No se pudo detener el audio.", exception)
                                    }
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    Icons.Default.Stop,
                                    contentDescription = "Detener lectura",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
      } 

    if (showIndexDialog) {
        AlertDialog(
            onDismissRequest = { showIndexDialog = false },
            containerColor = cardColor,
            title = { Text("Índice de capítulos (${chapters.size})", color = textColor) },
            text = {
                if (chapters.isEmpty()) {
                    Text("No se detectaron capítulos en este libro.", color = subtleText)
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(chapters) { chapter ->
                            TextButton(
                                onClick = {
                                    onJumpToParagraph(chapter.paragraphIndex)
                                    showIndexDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    chapter.title,
                                    modifier = Modifier.weight(1f),
                                    color = textColor,
                                    textAlign = TextAlign.Start,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(chapter.pageLabel, color = Color(0xFF38BDF8))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showIndexDialog = false }) { Text("Cerrar") }
            }
        )
    }

    if (showToolsDialog) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showToolsDialog = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
                color = Color(0xFF0E1116),
                shape = RoundedCornerShape(14.dp)
            ) {
                ReaderToolsScreen(
                    book = book,
                    selectedParagraph = selectedParagraph,
                    scrollSignal = scrollSignal,
                    pastedText = pastedText,
                    onPastedTextChange = onPastedTextChange,
                    onSavePastedAsBook = {
                        onSavePastedAsBook(it)
                        showToolsDialog = false
                    },
                    onImportFile = {
                        showToolsDialog = false
                        onImportFile()
                    },
                    onDeleteCustomBook = onDeleteCustomBook,
                    fontSize = fontSize,
                    speechRate = speechRate,
                    speechPitch = speechPitch,
                    speaking = speaking,
                    paused = paused,
                    cardColor = cardColor,
                    textColor = textColor,
                    subtleText = subtleText,
                    onFontChange = onFontChange,
                    onRateChange = onRateChange,
                    onPitchChange = onPitchChange,
                    onChooseBook = {
                        onChooseBook(it)
                        showToolsDialog = false
                    },
                    onJumpToParagraph = {
                        onJumpToParagraph(it)
                        showToolsDialog = false
                    },
                    availableBooks = availableBooks,
                    onSpeak = onSpeak,
                    onPauseResume = onPauseResume,
                    onStop = onStop
                )
            }
        }
    }
  } 
      
@Composable
private fun ReaderPageStrip(
    currentPage: Int,
    pageCount: Int,
    chapters: List<ChapterEntry>,
    pageForParagraph: (Int) -> Int,
    onSelectPage: (Int) -> Unit,
    onSearch: () -> Unit,
    onShowIndex: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    textColor: Color,
    subtleText: Color
) {
    val thumbnailListState = rememberLazyListState()

    LaunchedEffect(currentPage) {
        thumbnailListState.animateScrollToItem(currentPage)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF171C24))
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .width(58.dp)
                    .height(50.dp)
                    .background(Color(0xFF252D38), RoundedCornerShape(8.dp))
                    .clickable(onClick = onShowIndex)
                    .padding(vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("${currentPage + 1}", color = textColor, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("/ $pageCount", color = subtleText, fontSize = 10.sp)
            }
            LazyRow(
                state = thumbnailListState,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp)
            ) {
                items(pageCount) { index ->
                    val chapter = chapters.firstOrNull {
                        pageForParagraph(it.paragraphIndex) == index
                    }
                    Card(
                        modifier = Modifier
                            .width(66.dp)
                            .height(46.dp)
                            .clickable { onSelectPage(index) },
                        shape = RoundedCornerShape(7.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (index == currentPage) {
                                Color(0xFF243B53)
                            } else {
                                Color(0xFF202631)
                            }
                        ),
                        border = if (index == currentPage) {
                            androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF38BDF8))
                        } else {
                            null
                        }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                "${index + 1}",
                                color = textColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                chapter?.title ?: "Página",
                                color = subtleText,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onSearch, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.Search, contentDescription = "Buscar palabra", tint = textColor)
            }
            IconButton(onClick = onShowIndex, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.Bookmarks, contentDescription = "Capítulos y marcadores", tint = textColor)
            }
            IconButton(onClick = onPrevious, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.NavigateBefore, contentDescription = "Página anterior", tint = textColor)
            }
            IconButton(onClick = onNext, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.NavigateNext, contentDescription = "Página siguiente", tint = textColor)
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
            label = { Text("Buscar o preguntar en la biblioteca") },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = onVoice) {
                    Icon(Icons.Default.Mic, contentDescription = "Buscar por voz")
                }
            }
        )

        Button(onClick = onSearch, modifier = Modifier.fillMaxWidth()) {
            Text("Buscar aquí")
        }

        if (results.isEmpty() && query.isNotBlank()) {
            Text(
                text = "Sin coincidencias internas. Prueba con otras palabras clave.",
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
                        val header = if (match.pageLabel.isNotEmpty()) {
                            "${match.book.title} · ${match.pageLabel} · Párrafo ${match.index + 1}"
                        } else {
                            "${match.book.title} · Párrafo ${match.index + 1}"
                        }
                        Text(
                            text = header,
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (match.contextBefore.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "…${match.contextBefore}",
                                color = subtle,
                                fontSize = 13.sp,
                                maxLines = 2
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = match.text,
                            color = textColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (match.contextAfter.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "${match.contextAfter}…",
                                color = subtle,
                                fontSize = 13.sp,
                                maxLines = 2
                            )
                        }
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
    downloadScope: CoroutineScope,
    onUrlChange: (String) -> Unit,
    bookmarks: List<SavedBookmark>,
    onSaveBookmark: (String, String) -> Unit,
    onDeleteBookmark: (SavedBookmark) -> Unit,
    onBookDownloaded: (String, String) -> Unit,
    cardColor: Color,
    textColor: Color,
    subtleText: Color,
    accentColor: Color
) {
    var inputUrl by remember(url) { mutableStateOf(url) }
    var currentLoadedUrl by remember(url) { mutableStateOf(url) }
    var showBookmarksMenu by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var bookmarkTitle by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) {
        webView?.takeIf { it.canGoBack() }?.goBack()
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Guardar página en selector") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = currentLoadedUrl,
                        color = subtleText,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = bookmarkTitle,
                        onValueChange = { bookmarkTitle = it },
                        singleLine = true,
                        label = { Text("Nombre (ej. Libros Gnosis)") }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveBookmark(bookmarkTitle, currentLoadedUrl)
                        bookmarkTitle = ""
                        showSaveDialog = false
                    }
                ) {
                    Text("Guardar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                    currentLoadedUrl = formatted
                    onUrlChange(formatted)
                }
            ) {
                Text("Ir")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { showBookmarksMenu = true },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Bookmarks, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        "Guardadas (${bookmarks.size})",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                DropdownMenu(
                    expanded = showBookmarksMenu,
                    onDismissRequest = { showBookmarksMenu = false }
                ) {
                    bookmarks.forEach { bm ->
                        DropdownMenuItem(
                            text = {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(bm.title, fontWeight = FontWeight.SemiBold)
                                        Text(bm.url, fontSize = 11.sp, color = subtleText)
                                    }
                                    IconButton(
                                        onClick = {
                                            onDeleteBookmark(bm)
                                            showBookmarksMenu = false
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Eliminar"
                                        )
                                    }
                                }
                            },
                            onClick = {
                                inputUrl = bm.url
                                currentLoadedUrl = bm.url
                                onUrlChange(bm.url)
                                showBookmarksMenu = false
                            }
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = { webView?.takeIf { it.canGoBack() }?.goBack() },
                modifier = Modifier.weight(1f),
                enabled = canGoBack,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Atrás", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            Button(
                onClick = {
                    bookmarkTitle = ""
                    showSaveDialog = true
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.BookmarkAdd, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    "Guardar",
                    color = accentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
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
                        webView = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.defaultTextEncodingName = "ISO-8859-1"
                        setDownloadListener { downloadUrl, userAgent, contentDisposition, mimeType, _ ->
                            downloadScope.launch {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        ctx,
                                        "Descargando libro...",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                try {
                                    val (title, extractedText) = withContext(Dispatchers.IO) {
                                        downloadAndExtractBook(
                                            ctx,
                                            downloadUrl,
                                            userAgent,
                                            contentDisposition,
                                            mimeType
                                        )
                                    }
                                    withContext(Dispatchers.Main) {
                                        onBookDownloaded(title, extractedText)
                                    }
                                } catch (exception: Exception) {
                                    if (exception is CancellationException) throw exception
                                    val reason = exception.localizedMessage
                                        ?.takeIf { it.isNotBlank() }
                                        ?: "Error de red desconocido."
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            ctx,
                                            "No se pudo descargar el libro: $reason",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                canGoBack = view?.canGoBack() == true
                                if (!loadedUrl.isNullOrBlank()) {
                                    currentLoadedUrl = loadedUrl
                                    inputUrl = loadedUrl
                                }
                            }
                        }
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
    onImportFile: () -> Unit,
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

fun cleanSpeechText(text: String): String = text.trim()

fun speakParagraph(tts: TextToSpeech?, text: String, utteranceId: String) {
    val clean = cleanSpeechText(text)
    if (clean.isEmpty() || tts == null) return
    val params = Bundle().apply {
        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
    }
    tts.stop()
    tts.speak(clean, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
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
private const val LICENSE_SECRET = "GNOSIS_PRO_2026_KEY"

fun getDeviceRequestCode(context: Context): String {
    val androidId = android.provider.Settings.Secure.getString(
        context.contentResolver,
        android.provider.Settings.Secure.ANDROID_ID
    ) ?: "UNKNOWN_DEVICE"
    val hash = java.security.MessageDigest.getInstance("SHA-256")
        .digest(androidId.toByteArray())
        .joinToString("") { "%02x".format(it) }
        .uppercase()
    return "GNO-${hash.substring(0, 4)}-${hash.substring(4, 8)}"
}

fun generateExpectedKey(requestCode: String): String {
    val cleanCode = requestCode.trim().uppercase()
    val hash = java.security.MessageDigest.getInstance("SHA-256")
        .digest("$cleanCode:$LICENSE_SECRET".toByteArray())
        .joinToString("") { "%02x".format(it) }
        .uppercase()
    return "${hash.substring(0, 4)}-${hash.substring(4, 8)}-${hash.substring(8, 12)}"
}

fun isAppActivated(context: Context): Boolean {
    val prefs = context.getSharedPreferences("gnosis_license_prefs", Context.MODE_PRIVATE)
    val savedKey = prefs.getString("activation_key", "") ?: ""
    val expectedKey = generateExpectedKey(getDeviceRequestCode(context))
    return savedKey.isNotEmpty() && savedKey == expectedKey
}

fun saveActivationKey(context: Context, inputKey: String): Boolean {
    val cleanInput = inputKey.trim().uppercase()
    val expectedKey = generateExpectedKey(getDeviceRequestCode(context))
    return if (cleanInput == expectedKey) {
        val prefs = context.getSharedPreferences("gnosis_license_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("activation_key", cleanInput).apply()
        true
    } else {
        false
    }
}

@Composable
fun ActivationScreen(onActivated: () -> Unit) {
    val context = LocalContext.current
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
    val requestCode = remember { getDeviceRequestCode(context) }
    var inputKey by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var copiedMessage by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Biblioteca Gnosis Pro",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Activación de Licencia",
            fontSize = 15.sp,
            color = Color(0xFFA0A8B8)
        )
        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Envía este código para recibir tu llave:",
            fontSize = 13.sp,
            color = Color(0xFFA0A8B8)
        )
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF171C24)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = requestCode,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                TextButton(onClick = {
                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(requestCode))
                    copiedMessage = true
                }) {
                    Text(if (copiedMessage) "Copiado" else "Copiar")
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        OutlinedTextField(
            value = inputKey,
            onValueChange = {
                inputKey = it
                errorMessage = null
            },
            label = { Text("Ingresa tu llave de activación") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (errorMessage != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = errorMessage!!,
                color = Color(0xFFFF6B6B),
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Button(
            onClick = {
                if (saveActivationKey(context, inputKey)) {
                    onActivated()
                } else {
                    errorMessage = "Llave incorrecta para este dispositivo."
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Text("Activar Aplicación", fontSize = 16.sp)
        }
    }
}

