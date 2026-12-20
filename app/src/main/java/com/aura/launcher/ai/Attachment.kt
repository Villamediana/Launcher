package com.aura.launcher.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Something the person (or a function) hands the model to look at: a photo,
 * the screen, a PDF, a text file. Pictures arrive already shrunk (see
 * `assist.Attachments`); text files arrive as [text]; anything else goes as
 * its name only, so the model knows it is there.
 */
class Attachment(
    val name: String,
    val mime: String,
    val data: ByteArray? = null,
    val text: String? = null,
    /** A small picture for the card (a data: URI), for photos and the screen. */
    val thumb: String? = null,
    /** A copy in the app's cache, to open it again from the card. */
    val file: String? = null,
    /** Its size when known without loading it (a file the model cannot read). */
    val size: Int? = null,
) {
    fun withFile(path: String) = Attachment(name, mime, data, text, thumb, path, size)

    val isImage: Boolean get() = mime.startsWith("image/") && data != null
    val isPdf: Boolean get() = mime == "application/pdf" && data != null

    fun dataUri(): String = "data:$mime;base64," + java.util.Base64.getEncoder().encodeToString(data ?: ByteArray(0))

    /** The parts of a message this becomes. */
    fun parts(): List<JsonObject> = when {
        isImage -> listOf(buildJsonObject {
            put("type", "input_image"); put("image_url", dataUri()); put("detail", "auto")
        })
        isPdf -> listOf(buildJsonObject {
            put("type", "input_file"); put("filename", name); put("file_data", dataUri())
        })
        text != null -> listOf(textPart("[File: $name]\n$text"))
        else -> listOf(textPart("[File attached: $name ($mime, ${size()}) — its content cannot be read here]"))
    }

    private fun size(): String {
        val n = data?.size ?: size ?: 0
        return if (n >= 1_000_000) "%.1f MB".format(n / 1_000_000.0) else "${n / 1000} KB"
    }

    companion object {
        fun textPart(text: String) = buildJsonObject { put("type", "input_text"); put("text", text) }

        /** A user message: the text first, then what was attached. */
        fun message(text: String, attachments: List<Attachment>): JsonObject = buildJsonObject {
            put("type", "message")
            put("role", "user")
            put("content", buildJsonArray {
                add(textPart(text))
                attachments.forEach { a -> a.parts().forEach { add(it) } }
            })
        }
    }
}
