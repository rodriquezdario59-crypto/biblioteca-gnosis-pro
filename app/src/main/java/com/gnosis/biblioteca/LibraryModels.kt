package com.gnosis.biblioteca

import java.util.UUID

data class Book(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val author: String,
    val content: String,
    val bundled: Boolean = false
)

data class WebLink(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String,
    val url: String,
    val bundled: Boolean = false
)

data class Passage(val book: Book, val index: Int, val text: String, val score: Int)

fun Book.paragraphs(): List<String> = content.split(Regex("\\n\\s*\\n"))
    .map(String::trim)
    .filter(String::isNotBlank)
