package com.stingerua.rttranslator.net

import org.json.JSONException
import org.json.JSONObject

/** Одна JSON-строка протокола. [text] — уже переведённый текст, [source] — оригинал. */
data class Message(
    val type: Type,
    val text: String = "",
    val source: String = "",
) {
    enum class Type { HELLO, PING, PARTIAL, CHUNK }

    fun encode(): String = JSONObject()
        .put("type", type.name)
        .put("text", text)
        .put("source", source)
        .toString()

    companion object {
        fun decode(line: String): Message? = try {
            val json = JSONObject(line)
            Type.entries.firstOrNull { it.name == json.optString("type") }?.let {
                Message(it, json.optString("text"), json.optString("source"))
            }
        } catch (e: JSONException) {
            null
        }
    }
}
