package com.gnosis.biblioteca

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class LibraryRepository(context: Context) {
    private val preferences = context.getSharedPreferences("gnosis_library", Context.MODE_PRIVATE)

    fun books(): List<Book> {
        val saved = JSONArray(preferences.getString("books", "[]"))
        val userBooks = buildList {
            for (i in 0 until saved.length()) {
                val item = saved.optJSONObject(i) ?: continue
                add(Book(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    author = item.optString("author"),
                    content = item.optString("content")
                ))
            }
        }
        return bundledBooks + userBooks
    }

    fun addBook(book: Book) {
        val current = books().filterNot(Book::bundled).toMutableList()
        current += book
        preferences.edit().putString("books", JSONArray().apply {
            current.forEach { put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("author", it.author)
                put("content", it.content)
            }) }
        }.toString()).apply()
    }

    fun removeBook(id: String) {
        val remaining = books().filter { !it.bundled && it.id != id }
        preferences.edit().putString("books", JSONArray().apply {
            remaining.forEach { put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("author", it.author)
                put("content", it.content)
            }) }
        }.toString()).apply()
    }

    fun links(): List<WebLink> {
        val saved = JSONArray(preferences.getString("links", "[]"))
        return buildList {
            for (i in 0 until saved.length()) {
                val item = saved.optJSONObject(i) ?: continue
                add(WebLink(item.optString("id"), item.optString("title"), item.optString("description"), item.optString("url")))
            }
        }
    }

    fun addLink(link: WebLink) {
        val current = links() + link
        saveLinks(current)
    }

    fun removeLink(id: String) {
        val remaining = links().filter { it.id != id }
        saveLinks(remaining)
    }

    private fun saveLinks(list: List<WebLink>) {
        preferences.edit().putString("links", JSONArray().apply {
            list.forEach { put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("description", it.description)
                put("url", it.url)
            }) }
        }.toString()).apply()
    }

    fun search(query: String): List<Passage> {
        val terms = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 2 }.toSet()
        if (terms.isEmpty()) return emptyList()
        return books().flatMap { book ->
            book.paragraphs().mapIndexedNotNull { index, text ->
                val lower = text.lowercase()
                val score = terms.sumOf { term -> if (lower.contains(term)) 1 + lower.windowed(term.length).count { it == term } else 0 }
                if (score > 0) Passage(book, index, text, score) else null
            }
        }.sortedWith(compareByDescending<Passage> { it.score }.thenBy { it.book.title }).take(30)
    }
