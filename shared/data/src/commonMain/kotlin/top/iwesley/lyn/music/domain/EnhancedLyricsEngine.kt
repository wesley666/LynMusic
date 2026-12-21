package top.iwesley.lyn.music.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import top.iwesley.lyn.music.core.model.LyricsDocument
import top.iwesley.lyn.music.core.model.LyricsLine
import top.iwesley.lyn.music.core.model.isLyricsStructureTagLine

data class EnhancedLyricsSegment(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long? = null,
)

data class EnhancedLyricsDisplayLine(
    val text: String,
    val lineStartTimeMs: Long?,
    val lineEndTimeMs: Long? = null,
    val segments: List<EnhancedLyricsSegment> = emptyList(),
    val translationText: String? = null,
    val isPlainLrcPair: Boolean = false,
)

data class EnhancedLyricsPresentation(
    val lines: List<EnhancedLyricsDisplayLine>,
    val offsetMs: Long = 0L,
    val originalLanguage: String? = null,
) {
    fun translationTextFor(line: EnhancedLyricsDisplayLine?, showTranslation: Boolean): String? {
        if (!showTranslation || line == null) return null
        if (!line.isPlainLrcPair && isChineseLyricsLanguage(originalLanguage)) return null
        return line.translationText?.trim()?.takeIf { it.isNotEmpty() }
    }
}

private fun isChineseLyricsLanguage(language: String?): Boolean =
    when (language?.trim()?.replace('_', '-')?.substringBefore('-')?.lowercase()) {
        "zh", "zho", "chi", "cmn", "yue" -> true
        else -> false
    }

internal data class ParsedStructuredLyricsPayload(
    val lines: List<LyricsLine>,
    val offsetMs: Long,
    val displayLines: List<EnhancedLyricsDisplayLine>,
    val hasEnhancedSegments: Boolean,
    val originalLanguage: String? = null,
)

fun parseEnhancedLyricsPresentation(
    rawPayload: String,
    fallbackDocument: LyricsDocument,
): EnhancedLyricsPresentation? {
    val parsed = parseStructuredLyricsPayload(rawPayload) ?: return null
    if (!parsed.hasEnhancedSegments && parsed.displayLines.none { !it.translationText.isNullOrBlank() }) return null
    if (parsed.lines.size != fallbackDocument.lines.size) return null
    val matchesFallback = parsed.lines.zip(fallbackDocument.lines).all { (parsedLine, fallbackLine) ->
        parsedLine.timestampMs == fallbackLine.timestampMs &&
            parsedLine.text == fallbackLine.text
    }
    if (!matchesFallback) return null
    return EnhancedLyricsPresentation(
        lines = parsed.displayLines,
        offsetMs = fallbackDocument.offsetMs,
        originalLanguage = parsed.originalLanguage,
    )
}

internal fun parseStructuredLyricsPayload(
    rawPayload: String,
    pairPlainLrc: Boolean = true,
): ParsedStructuredLyricsPayload? {
    if (rawPayload.isBlank()) return null
    if (isTtmlLyricsPayload(rawPayload)) return parseTtmlLyricsPayload(rawPayload)
    parseNavidromeStructuredLyricsPayload(rawPayload, pairPlainLrc)?.let { return it }
    val hasStructuredSyntax = rawPayload.lineSequence()
        .map { it.trim() }
        .any { line ->
            line.isNotEmpty() && (
                ENHANCED_LYRICS_OFFSET_REGEX.matches(line) ||
                    ENHANCED_LYRICS_METADATA_REGEX.matches(line) ||
                    ENHANCED_LYRICS_LINE_TIMESTAMP_REGEX.containsMatchIn(line) ||
                    ENHANCED_LYRICS_INLINE_TIMESTAMP_REGEX.containsMatchIn(line)
                )
        }
    if (!hasStructuredSyntax) return null

    var offsetMs = 0L
    var originalLanguage: String? = null
    val documentLines = mutableListOf<LyricsLine>()
    val displayLineDrafts = mutableListOf<ParsedDisplayLineDraft>()

    rawPayload.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .forEach { rawLine ->
            val offsetMatch = ENHANCED_LYRICS_OFFSET_REGEX.matchEntire(rawLine)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: offsetMs
                return@forEach
            }
            if (ENHANCED_LYRICS_METADATA_REGEX.matches(rawLine)) {
                ENHANCED_LYRICS_LANGUAGE_REGEX.matchEntire(rawLine)?.let {
                    originalLanguage = it.groupValues[1].trim().takeIf(String::isNotEmpty)
                }
                return@forEach
            }

            parseEslrcDisplayLineDraft(rawLine)?.let { eslrcLine ->
                documentLines += LyricsLine(
                    timestampMs = eslrcLine.lineStartTimeMs,
                    text = eslrcLine.text,
                )
                displayLineDrafts += eslrcLine
                return@forEach
            }

            val lineTimestampMatches = ENHANCED_LYRICS_LINE_TIMESTAMP_REGEX.findAll(rawLine).toList()
            val lineTimestamps = lineTimestampMatches.mapNotNull(::parseStructuredTimestampMatch)
            val content = rawLine.replace(ENHANCED_LYRICS_LINE_TIMESTAMP_REGEX, "")
            val segmentDrafts = parseEnhancedSegmentDrafts(content)

            if (segmentDrafts != null) {
                val visibleText = segmentDrafts.joinToString(separator = "") { it.text }.ifBlank { "..." }
                val lineStartTimeMs = lineTimestamps.firstOrNull() ?: segmentDrafts.firstOrNull()?.startTimeMs
                documentLines += LyricsLine(
                    timestampMs = lineStartTimeMs,
                    text = visibleText,
                )
                displayLineDrafts += ParsedDisplayLineDraft(
                    text = visibleText,
                    lineStartTimeMs = lineStartTimeMs,
                    segments = segmentDrafts,
                    source = ParsedDisplayLineSource.EnhancedInline,
                )
                return@forEach
            }

            if (lineTimestamps.isNotEmpty()) {
                val lyricText = content.trim().ifBlank { "..." }
                val source = if (lineTimestamps.size == 1) {
                    ParsedDisplayLineSource.SingleTimestamp
                } else {
                    ParsedDisplayLineSource.MultipleTimestamps
                }
                lineTimestamps.forEach { timestampMs ->
                    documentLines += LyricsLine(
                        timestampMs = timestampMs,
                        text = lyricText,
                    )
                    displayLineDrafts += ParsedDisplayLineDraft(
                        text = lyricText,
                        lineStartTimeMs = timestampMs,
                        source = source,
                    )
                }
                return@forEach
            }

            val lyricText = content.trim().takeIf { it.isNotEmpty() } ?: return@forEach
            documentLines += LyricsLine(
                timestampMs = null,
                text = lyricText,
            )
            displayLineDrafts += ParsedDisplayLineDraft(
                text = lyricText,
                lineStartTimeMs = null,
                source = ParsedDisplayLineSource.Plain,
            )
        }

    if (documentLines.isEmpty()) return null
    val mergedEntries = mergeAdjacentTranslatedEslrcLines(documentLines.zip(displayLineDrafts))
    val orderedEntries = mergedEntries
        .withIndex()
        .sortedWith(
            compareBy<IndexedValue<Pair<LyricsLine, ParsedDisplayLineDraft>>> {
                it.value.first.timestampMs ?: Long.MAX_VALUE
            }.thenBy { it.index },
        )
        .map { it.value }
    val entries = if (pairPlainLrc) pairPlainLrcLines(orderedEntries) else orderedEntries
    val displayLines = finalizeDisplayLines(entries.map { it.second })
    return ParsedStructuredLyricsPayload(
        lines = entries.map { it.first },
        offsetMs = offsetMs,
        displayLines = displayLines,
        hasEnhancedSegments = displayLines.any { it.segments.isNotEmpty() },
        originalLanguage = originalLanguage,
    )
}

private data class ParsedDisplayLineDraft(
    val text: String,
    val lineStartTimeMs: Long?,
    val lineEndTimeMs: Long? = null,
    val segments: List<ParsedSegmentDraft> = emptyList(),
    val translationText: String? = null,
    val source: ParsedDisplayLineSource = ParsedDisplayLineSource.Plain,
)

private data class ParsedSegmentDraft(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long? = null,
)

private enum class ParsedDisplayLineSource {
    Eslrc,
    EnhancedInline,
    SingleTimestamp,
    MultipleTimestamps,
    Plain,
}

private fun ParsedDisplayLineDraft.canPairAsPlainLrc(): Boolean =
    source == ParsedDisplayLineSource.SingleTimestamp && segments.isEmpty() &&
        text != "..." && !isLyricsStructureTagLine(text)

private fun pairPlainLrcLines(
    entries: List<Pair<LyricsLine, ParsedDisplayLineDraft>>,
): List<Pair<LyricsLine, ParsedDisplayLineDraft>> = buildList {
    // Equal timestamps are already in file order. Never split a group of three or more into pairs.
    var start = 0
    while (start < entries.size) {
        val (line, primary) = entries[start]
        var end = start + 1
        while (end < entries.size && entries[end].first.timestampMs == line.timestampMs) end++
        val secondary = if (end - start == 2) entries[start + 1].second else null
        if (secondary != null && primary.canPairAsPlainLrc() && secondary.canPairAsPlainLrc()) {
            add(line to primary.copy(translationText = secondary.text))
        } else {
            for (index in start until end) add(entries[index])
        }
        start = end
    }
}

private fun mergeAdjacentTranslatedEslrcLines(
    entries: List<Pair<LyricsLine, ParsedDisplayLineDraft>>,
): List<Pair<LyricsLine, ParsedDisplayLineDraft>> {
    val mergedEntries = mutableListOf<Pair<LyricsLine, ParsedDisplayLineDraft>>()
    var index = 0
    while (index < entries.size) {
        val current = entries[index]
        val next = entries.getOrNull(index + 1)
        if (next != null && shouldMergeTranslatedEslrcPair(current.second, next.second)) {
            mergedEntries += current.first to current.second.copy(
                translationText = next.second.text.trim(),
            )
            index += 2
        } else {
            mergedEntries += current
            index += 1
        }
    }
    return mergedEntries
}

private fun shouldMergeTranslatedEslrcPair(
    primary: ParsedDisplayLineDraft,
    translation: ParsedDisplayLineDraft,
): Boolean {
    val primaryStartTimeMs = primary.lineStartTimeMs ?: return false
    return primary.source == ParsedDisplayLineSource.Eslrc &&
        translation.source == ParsedDisplayLineSource.Eslrc &&
        translation.lineStartTimeMs == primaryStartTimeMs &&
        hasUsableEslrcWordTiming(primary) &&
        isLikelyNonCjkPrimaryLine(primary.text) &&
        isLikelyCjkTranslationLine(translation.text)
}

private fun hasUsableEslrcWordTiming(line: ParsedDisplayLineDraft): Boolean {
    if (line.segments.size < 2) return false
    return line.segments.any { segment ->
        segment.endTimeMs?.let { endTimeMs -> endTimeMs > segment.startTimeMs } == true
    } || line.segments.zipWithNext().any { (current, next) ->
        next.startTimeMs > current.startTimeMs
    }
}

private fun isLikelyNonCjkPrimaryLine(text: String): Boolean {
    val normalized = text.trim()
    if (normalized.isBlank() || normalized == "...") return false
    if (normalized.any(::isCjkCharacter)) return false
    return normalized.any { it.isLetterOrDigit() }
}

private fun isLikelyCjkTranslationLine(text: String): Boolean {
    val normalized = text.trim()
    if (normalized.isBlank() || normalized == "...") return false
    return normalized.any(::isCjkCharacter)
}

private fun isCjkCharacter(char: Char): Boolean {
    return char in '\u3400'..'\u4DBF' ||
        char in '\u4E00'..'\u9FFF' ||
        char in '\uF900'..'\uFAFF'
}

private fun finalizeDisplayLines(drafts: List<ParsedDisplayLineDraft>): List<EnhancedLyricsDisplayLine> {
    return drafts.mapIndexed { index, draft ->
        val nextLineStartTimeMs = drafts.asSequence()
            .drop(index + 1)
            .mapNotNull { it.lineStartTimeMs }
            .firstOrNull()
            ?.takeIf { nextStart -> draft.lineStartTimeMs == null || nextStart > draft.lineStartTimeMs }
        val resolvedLineEndTimeMs = draft.lineEndTimeMs
            ?.takeIf { lineEnd -> draft.lineStartTimeMs == null || lineEnd > draft.lineStartTimeMs }
            ?: nextLineStartTimeMs
        EnhancedLyricsDisplayLine(
            text = draft.text,
            lineStartTimeMs = draft.lineStartTimeMs,
            lineEndTimeMs = resolvedLineEndTimeMs,
            translationText = draft.translationText,
            isPlainLrcPair = draft.source == ParsedDisplayLineSource.SingleTimestamp && draft.translationText != null,
            segments = draft.segments.mapIndexed { segmentIndex, segment ->
                val nextSegmentStartTimeMs = draft.segments
                    .getOrNull(segmentIndex + 1)
                    ?.startTimeMs
                    ?.takeIf { nextStart -> nextStart > segment.startTimeMs }
                EnhancedLyricsSegment(
                    text = segment.text,
                    startTimeMs = segment.startTimeMs,
                    endTimeMs = segment.endTimeMs
                        ?.takeIf { segmentEnd -> segmentEnd > segment.startTimeMs }
                        ?: nextSegmentStartTimeMs
                        ?: resolvedLineEndTimeMs,
                )
            },
        )
    }
}

private fun parseEnhancedSegmentDrafts(content: String): List<ParsedSegmentDraft>? {
    val matches = ENHANCED_LYRICS_INLINE_TIMESTAMP_REGEX.findAll(content).toList()
    if (matches.isEmpty()) return null
    val leadingText = content.substring(0, matches.first().range.first)
    val segments = buildList {
        matches.forEachIndexed { index, match ->
            val segmentStartTimeMs = parseStructuredTimestampMatch(match) ?: return@forEachIndexed
            val segmentTextStart = match.range.last + 1
            val segmentTextEnd = matches.getOrNull(index + 1)?.range?.first ?: content.length
            val segmentText = buildString {
                if (index == 0) {
                    append(leadingText)
                }
                append(content.substring(segmentTextStart, segmentTextEnd))
            }
            if (segmentText.isNotEmpty()) {
                add(
                    ParsedSegmentDraft(
                        text = segmentText,
                        startTimeMs = segmentStartTimeMs,
                        endTimeMs = null,
                    ),
                )
            }
        }
    }
    return segments
}

private fun parseEslrcDisplayLineDraft(
    rawLine: String,
    fallbackStartTimeMs: Long? = null,
): ParsedDisplayLineDraft? {
    val lineStart = parseStructuredTimestampPrefix(rawLine)
    val lineStartTimeMs = lineStart?.timeMs ?: fallbackStartTimeMs ?: return null
    val content = lineStart?.let { rawLine.substring(it.length) } ?: rawLine
    if (content.trim().isEmpty()) return null

    val segments = buildList {
        var currentStartTimeMs = lineStartTimeMs
        var remaining = content
        while (remaining.trim().isNotEmpty()) {
            val nextTimestampIndex = remaining.indexOf('[')
            if (nextTimestampIndex <= 0) {
                return null
            }
            val nextTimestamp = parseStructuredTimestampPrefix(
                remaining.substring(nextTimestampIndex),
            ) ?: return null
            add(
                ParsedSegmentDraft(
                    text = remaining.substring(0, nextTimestampIndex),
                    startTimeMs = currentStartTimeMs,
                    endTimeMs = nextTimestamp.timeMs,
                ),
            )
            remaining = remaining.substring(nextTimestampIndex + nextTimestamp.length)
            currentStartTimeMs = nextTimestamp.timeMs
        }
    }
    if (segments.isEmpty()) return null
    val visibleText = segments.joinToString(separator = "") { it.text }.ifBlank { "..." }
    return ParsedDisplayLineDraft(
        text = visibleText,
        lineStartTimeMs = lineStartTimeMs,
        lineEndTimeMs = segments.last().endTimeMs,
        segments = segments,
        source = ParsedDisplayLineSource.Eslrc,
    )
}

internal fun parseNavidromeStructuredLyricsPayload(
    rawPayload: String,
    pairPlainLrc: Boolean = true,
): ParsedStructuredLyricsPayload? {
    if (rawPayload.isBlank()) return null
    val root = runCatching { structuredLyricsJson.parseToJsonElement(rawPayload) }.getOrNull() as? JsonObject
        ?: return null
    return parseNavidromeStructuredLyricsPayload(root, pairPlainLrc)
}

internal fun parseNavidromeStructuredLyricsPayload(
    rootPayload: JsonObject,
    pairPlainLrc: Boolean = true,
): ParsedStructuredLyricsPayload? {
    val payload = rootPayload["subsonic-response"].asJsonObjectOrNull() ?: rootPayload
    val lyricsList = payload["lyricsList"].asJsonObjectOrNull() ?: return null
    val entries = lyricsList["structuredLyrics"].asJsonObjectList()
    if (entries.isEmpty()) return null
    val chosen = entries
        .mapNotNull(::parseNavidromeStructuredLyricsEntry)
        .filter { entry -> entry.kind == null || entry.kind.equals("main", ignoreCase = true) }
        .sortedWith(
            compareByDescending<ParsedNavidromeStructuredLyricsEntry> { it.hasEnhancedSegments }
                .thenByDescending { it.synced }
                .thenByDescending { it.entries.size },
        )
        .firstOrNull()
        ?: return null
    // Pair after track selection so translations don't change which main track wins.
    val lines = if (pairPlainLrc && chosen.entries.any { it.second.canPairAsPlainLrc() }) {
        pairPlainLrcLines(chosen.entries.sortedBy { it.first.timestampMs ?: Long.MAX_VALUE })
            .takeIf { it.size < chosen.entries.size } ?: chosen.entries
    } else {
        chosen.entries
    }
    return ParsedStructuredLyricsPayload(
        lines = lines.map { it.first },
        offsetMs = chosen.offsetMs,
        displayLines = finalizeDisplayLines(lines.map { it.second }),
        hasEnhancedSegments = chosen.hasEnhancedSegments,
        originalLanguage = chosen.originalLanguage,
    )
}

private data class ParsedNavidromeStructuredLyricsEntry(
    val kind: String?,
    val originalLanguage: String?,
    val synced: Boolean,
    val offsetMs: Long,
    val entries: List<Pair<LyricsLine, ParsedDisplayLineDraft>>,
    val hasEnhancedSegments: Boolean,
)

private data class ParsedNavidromeLineDraft(
    val index: Int,
    val displayLine: ParsedDisplayLineDraft,
)

private data class ParsedNavidromeCueLineDraft(
    val index: Int,
    val text: String,
    val startTimeMs: Long?,
    val endTimeMs: Long?,
    val segments: List<ParsedSegmentDraft>,
    val agentId: String? = null,
)

private fun parseNavidromeStructuredLyricsEntry(entry: JsonObject): ParsedNavidromeStructuredLyricsEntry? {
    val kind = entry.string("kind")
    val synced = entry.boolean("synced") ?: false
    val offsetMs = entry.long("offset") ?: 0L
    val lineDrafts = entry["line"].asJsonObjectList()
        .mapIndexedNotNull { index, line ->
            val rawText = line.string("value")?.trim().orEmpty()
            if (rawText.isBlank()) return@mapIndexedNotNull null
            val startTimeMs = if (synced) line.long("start") else null
            val inlineSegments = parseEnhancedSegmentDrafts(rawText)?.takeIf { it.isNotEmpty() }
            val displayLine = if (inlineSegments != null) {
                ParsedDisplayLineDraft(
                    text = inlineSegments.joinToString(separator = "") { it.text }.ifBlank { "..." },
                    lineStartTimeMs = startTimeMs ?: inlineSegments.first().startTimeMs,
                    segments = inlineSegments,
                    source = ParsedDisplayLineSource.EnhancedInline,
                )
            } else {
                parseEslrcDisplayLineDraft(rawText, fallbackStartTimeMs = startTimeMs)
                    ?.let { eslrcLine ->
                        eslrcLine.copy(lineStartTimeMs = startTimeMs ?: eslrcLine.lineStartTimeMs)
                    }
                    ?: ParsedDisplayLineDraft(
                        text = rawText,
                        lineStartTimeMs = startTimeMs,
                        source = if (startTimeMs != null) {
                            ParsedDisplayLineSource.SingleTimestamp
                        } else {
                            ParsedDisplayLineSource.Plain
                        },
                    )
            }
            ParsedNavidromeLineDraft(
                index = index,
                displayLine = displayLine,
            )
        }
    if (lineDrafts.isEmpty()) return null

    val cueLinesByIndex: Map<Int, ParsedNavidromeCueLineDraft> = if (synced) {
        val mainAgentId = entry["agents"].asJsonObjectList()
            .firstOrNull { agent -> agent.string("role")?.equals("main", ignoreCase = true) == true }
            ?.string("id")
        val cueLinesByIndex = mutableMapOf<Int, ParsedNavidromeCueLineDraft>()
        entry["cueLine"].asJsonObjectList()
            .mapNotNull(::parseNavidromeCueLineDraft)
            .filter { cueLine ->
                mainAgentId == null ||
                    cueLine.agentId == null ||
                    cueLine.agentId == mainAgentId
            }
            .forEach { cueLine ->
                if (cueLine.index !in cueLinesByIndex) {
                    cueLinesByIndex[cueLine.index] = cueLine
                }
            }
        cueLinesByIndex
    } else {
        emptyMap()
    }

    val resolvedDisplayLineDrafts = lineDrafts.map { line ->
        val cueLine = cueLinesByIndex[line.index]
        if (cueLine == null) {
            line.displayLine
        } else {
            line.displayLine.copy(
                text = cueLine.text,
                lineStartTimeMs = cueLine.startTimeMs ?: line.displayLine.lineStartTimeMs,
                lineEndTimeMs = cueLine.endTimeMs,
                segments = cueLine.segments,
            )
        }
    }
    // Resolve cue indices before merging translations changes the number of display lines.
    val mergedEntries = mergeAdjacentTranslatedEslrcLines(resolvedDisplayLineDrafts.map { line ->
        LyricsLine(timestampMs = line.lineStartTimeMs, text = line.text) to line
    })
    return ParsedNavidromeStructuredLyricsEntry(
        kind = kind,
        originalLanguage = entry.string("lang"),
        synced = synced,
        offsetMs = offsetMs,
        entries = mergedEntries,
        hasEnhancedSegments = mergedEntries.any { it.second.segments.isNotEmpty() },
    )
}

private fun parseNavidromeCueLineDraft(entry: JsonObject): ParsedNavidromeCueLineDraft? {
    val value = entry.string("value") ?: return null
    val index = entry.int("index") ?: return null
    val startTimeMs = entry.long("start")
    val endTimeMs = entry.long("end")
    val cueDrafts = parseNavidromeCueDrafts(
        text = value,
        cueEntries = entry["cue"].asJsonObjectList(),
    )
    if (cueDrafts.isEmpty()) return null
    return ParsedNavidromeCueLineDraft(
        index = index,
        text = value,
        startTimeMs = startTimeMs ?: cueDrafts.firstOrNull()?.startTimeMs,
        endTimeMs = endTimeMs,
        segments = cueDrafts,
        agentId = entry.string("agentId"),
    )
}

private fun parseNavidromeCueDrafts(
    text: String,
    cueEntries: List<JsonObject>,
): List<ParsedSegmentDraft> {
    if (cueEntries.isEmpty()) return emptyList()
    val textBytes = text.encodeToByteArray()
    var consumedByteEndExclusive = 0
    val drafts = mutableListOf<ParsedSegmentDraft>()
    cueEntries.forEach { cue ->
        val cueStartTimeMs = cue.long("start") ?: return@forEach
        val cueEndTimeMs = cue.long("end")
        val byteEndInclusive = cue.int("byteEnd")
        val resolvedEndExclusive = byteEndInclusive
            ?.plus(1)
            ?.coerceIn(0, textBytes.size)
            ?: textBytes.size
        val resolvedStartInclusive = consumedByteEndExclusive.coerceIn(0, resolvedEndExclusive)
        val segmentText = if (resolvedStartInclusive < resolvedEndExclusive) {
            textBytes.copyOfRange(resolvedStartInclusive, resolvedEndExclusive).decodeToString()
        } else {
            cue.string("value").orEmpty()
        }
        if (segmentText.isEmpty()) {
            consumedByteEndExclusive = resolvedEndExclusive
            return@forEach
        }
        drafts += ParsedSegmentDraft(
            text = segmentText,
            startTimeMs = cueStartTimeMs,
            endTimeMs = cueEndTimeMs,
        )
        consumedByteEndExclusive = resolvedEndExclusive
    }
    if (drafts.isEmpty()) return emptyList()
    if (consumedByteEndExclusive < textBytes.size) {
        val trailingText = textBytes.copyOfRange(consumedByteEndExclusive, textBytes.size).decodeToString()
        if (trailingText.isNotEmpty()) {
            val lastDraft = drafts.last()
            drafts[drafts.lastIndex] = lastDraft.copy(text = lastDraft.text + trailingText)
        }
    }
    return drafts
}

private fun parseStructuredTimestampMatch(match: MatchResult): Long? {
    val minute = match.groupValues.getOrNull(1)?.toLongOrNull() ?: return null
    val second = match.groupValues.getOrNull(2)?.toLongOrNull() ?: return null
    val fraction = match.groupValues.getOrElse(3) { "" }
    val millis = when (fraction.length) {
        0 -> 0L
        1 -> fraction.toLong() * 100L
        2 -> fraction.toLong() * 10L
        else -> fraction.take(3).toLong()
    }
    return minute * 60_000L + second * 1_000L + millis
}

private fun parseStructuredTimestampPrefix(src: String): ParsedTimestampPrefix? {
    val match = ENHANCED_LYRICS_LINE_TIMESTAMP_REGEX.find(src)
        ?.takeIf { it.range.first == 0 }
        ?: return null
    return ParsedTimestampPrefix(
        timeMs = parseStructuredTimestampMatch(match) ?: return null,
        length = match.value.length,
    )
}

private data class ParsedTimestampPrefix(
    val timeMs: Long,
    val length: Int,
)

private val ENHANCED_LYRICS_LINE_TIMESTAMP_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val ENHANCED_LYRICS_INLINE_TIMESTAMP_REGEX = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>""")
private val ENHANCED_LYRICS_OFFSET_REGEX = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
private val ENHANCED_LYRICS_LANGUAGE_REGEX = Regex("""^\[(?:lang|language):(.*)]$""", RegexOption.IGNORE_CASE)
private val ENHANCED_LYRICS_METADATA_REGEX = Regex(
    """^\[(ti|ar|al|by|re|ve|length|lang|language):.*]$""",
    RegexOption.IGNORE_CASE,
)
private val structuredLyricsJson = Json { ignoreUnknownKeys = true }

private fun JsonElement?.asJsonObjectOrNull(): JsonObject? = this as? JsonObject

private fun JsonElement?.asJsonObjectList(): List<JsonObject> {
    return when (val element = this) {
        is JsonArray -> element.mapNotNull { it as? JsonObject }
        is JsonObject -> listOf(element)
        else -> emptyList()
    }
}

private fun JsonObject.string(key: String): String? {
    return (this[key] as? JsonPrimitive)?.contentOrNull
}

private fun JsonObject.boolean(key: String): Boolean? {
    return string(key)?.lowercase()?.let { value ->
        when (value) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }
}

private fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()

private fun JsonObject.long(key: String): Long? = string(key)?.toLongOrNull()
