package org.wholemachine.tally

/**
 * A spec-compliant Server-Sent Events assembler fed one line at a time (WHATWG HTML §9.2.6).
 *
 * Lines come from Okio's `readUtf8Line()`, which splits on LF and strips a CR before it, so a multi-byte
 * character split across TCP reads is always decoded whole. A bare CR terminator is handled here.
 */
class SseLineParser {

    sealed interface Signal {
        /** A dispatched event. [id] is the last-event-id buffer at dispatch time (spec: it persists). */
        data class Event(val type: String, val data: String, val id: String?) : Signal

        /** A `:` comment line, e.g. the gateway's `: ping` keepalive. */
        data class Comment(val text: String) : Signal
    }

    private var eventType = ""
    private val data = StringBuilder()
    private var hasData = false
    private var first = true

    /** The last `id:` seen; persists across events exactly as the spec requires. */
    var lastEventId: String? = null
        private set

    /** The server's requested reconnection delay, if it sent one. */
    var retryMs: Long? = null
        private set

    /** Feeds one line without its terminator; returns every signal it completes (usually zero or one). */
    fun line(raw: String): List<Signal> {
        var text = raw
        if (first) {
            first = false
            if (text.startsWith("﻿")) text = text.substring(1)
        }
        if (text.indexOf('\r') < 0) return single(text)
        val out = ArrayList<Signal>(2)
        for (part in text.split('\r')) out += single(part)
        return out
    }

    /** End of stream: an event without its terminating blank line is discarded, per the spec. */
    fun reset() {
        eventType = ""
        data.setLength(0)
        hasData = false
    }

    private fun single(line: String): List<Signal> {
        if (line.isEmpty()) return dispatch()
        if (line[0] == ':') return listOf(Signal.Comment(line.substring(1).trimStart()))
        val colon = line.indexOf(':')
        val field: String
        var value: String
        if (colon < 0) {
            field = line
            value = ""
        } else {
            field = line.substring(0, colon)
            value = line.substring(colon + 1)
            if (value.startsWith(" ")) value = value.substring(1)
        }
        when (field) {
            "event" -> eventType = value
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
            "id" -> if (value.indexOf('\u0000') < 0) lastEventId = value
            "retry" -> if (value.isNotEmpty() && value.all { it in '0'..'9' }) retryMs = value.toLongOrNull()
            else -> Unit
        }
        return emptyList()
    }

    private fun dispatch(): List<Signal> {
        if (!hasData) {
            eventType = ""
            return emptyList()
        }
        val event = Signal.Event(eventType.ifEmpty { "message" }, data.toString(), lastEventId)
        eventType = ""
        data.setLength(0)
        hasData = false
        return listOf(event)
    }
}
