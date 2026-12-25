package com.onyxdrive.carhub.iptv

/**
 * M3U / M3U8 IPTV playlist parser inspired by Fermata's M3uItem parser.
 * Handles #EXTM3U header attributes (logo-url/url-logo), #EXTINF metadata (tvg-id, tvg-name,
 * tvg-logo, logo, group-title), #EXTGRP directives, quoted values containing commas,
 * and HLS (.m3u8) / DASH (.mpd) / HTTP(S) / RTSP stream URLs.
 */
object M3uParser {

    private val SUPPORTED_SCHEMES = setOf("http", "https", "rtsp", "rtmp", "mms")

    fun parse(content: String): List<IptvChannel> {
        if (content.isBlank()) return emptyList()

        val cleaned = content.removePrefix("\uFEFF")
        val lines = cleaned.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        val channels = mutableListOf<IptvChannel>()
        val usedIds = HashSet<String>()

        var logoUrlBase: String? = null
        var pendingName: String? = null
        var pendingTvgId: String? = null
        var pendingTvgName: String? = null
        var pendingLogo: String? = null
        var pendingGroup: String? = null

        for (line in lines) {
            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val headerAttrs = parseAttributes(line.substring(7))
                    val base = headerAttrs["logo-url"] ?: headerAttrs["url-logo"]
                    if (!base.isNullOrBlank()) {
                        logoUrlBase = base.trimEnd('/')
                    }
                }

                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    val body = line.substring(8)
                    val parsed = parseExtInf(body)
                    pendingName = parsed.displayName
                    pendingTvgId = parsed.attributes["tvg-id"]
                    pendingTvgName = parsed.attributes["tvg-name"]
                    pendingLogo = parsed.attributes["tvg-logo"] ?: parsed.attributes["logo"]
                    pendingGroup = parsed.attributes["group-title"]
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val grp = line.substring(8).trim()
                    if (grp.isNotEmpty()) {
                        pendingGroup = grp
                    }
                }

                line.startsWith("#") -> {
                    // Ignore other directives (#EXTVLCOPT, #KODIPROP, #PLAYLIST, comments)
                }

                else -> {
                    if (isSupportedStreamUrl(line)) {
                        val resolvedName = pendingName?.takeIf { it.isNotBlank() }
                            ?: pendingTvgName?.takeIf { it.isNotBlank() }
                            ?: fallbackNameFromUrl(line, channels.size + 1)

                        val resolvedGroup = pendingGroup?.takeIf { it.isNotBlank() }
                            ?: IptvChannel.DEFAULT_GROUP

                        val resolvedLogo = resolveLogoUrl(pendingLogo, logoUrlBase)
                        val baseId = pendingTvgId?.takeIf { it.isNotBlank() }
                            ?: generateChannelId(resolvedName, line)
                        val uniqueId = makeUniqueId(baseId, usedIds)

                        channels.add(
                            IptvChannel(
                                id = uniqueId,
                                name = resolvedName,
                                url = line,
                                group = resolvedGroup,
                                logoUrl = resolvedLogo
                            )
                        )
                    }

                    // Reset per-track metadata after consuming URL line
                    pendingName = null
                    pendingTvgId = null
                    pendingTvgName = null
                    pendingLogo = null
                    pendingGroup = null
                }
            }
        }

        return channels
    }

    private data class ExtInfParsed(
        val attributes: Map<String, String>,
        val displayName: String?
    )

    /**
     * Splits `#EXTINF:<duration> key="val",Channel Name` cleanly while respecting commas inside quotes.
     */
    private fun parseExtInf(body: String): ExtInfParsed {
        var inDoubleQuotes = false
        var inSingleQuotes = false
        var splitCommaIndex = -1

        for (i in body.indices) {
            when (val ch = body[i]) {
                '"' -> if (!inSingleQuotes) inDoubleQuotes = !inDoubleQuotes
                '\'' -> if (!inDoubleQuotes) inSingleQuotes = !inSingleQuotes
                ',' -> if (!inDoubleQuotes && !inSingleQuotes) {
                    splitCommaIndex = i
                    break
                }
            }
        }

        val metaPart = if (splitCommaIndex >= 0) body.substring(0, splitCommaIndex) else body
        val displayName = if (splitCommaIndex >= 0) {
            body.substring(splitCommaIndex + 1).trim().takeIf { it.isNotEmpty() }
        } else {
            null
        }

        val firstWhitespace = metaPart.indexOfFirst { it == ' ' || it == '\t' }
        val attrsPart = if (firstWhitespace >= 0) metaPart.substring(firstWhitespace + 1) else ""
        return ExtInfParsed(
            attributes = parseAttributes(attrsPart),
            displayName = displayName
        )
    }

    private fun parseAttributes(input: String): Map<String, String> {
        if (input.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        var i = 0
        val len = input.length

        while (i < len) {
            while (i < len && input[i].isWhitespace()) i++
            if (i >= len) break

            val keyStart = i
            while (i < len && input[i] != '=' && !input[i].isWhitespace()) i++
            val key = input.substring(keyStart, i).trim().lowercase()

            while (i < len && input[i].isWhitespace()) i++
            if (i >= len || input[i] != '=') {
                continue
            }
            i++ // skip '='
            while (i < len && input[i].isWhitespace()) i++
            if (i >= len) break

            val value = when (val quote = input[i]) {
                '"', '\'' -> {
                    i++
                    val valStart = i
                    while (i < len && input[i] != quote) i++
                    val extracted = input.substring(valStart, i).trim()
                    if (i < len && input[i] == quote) i++
                    extracted
                }

                else -> {
                    val valStart = i
                    while (i < len && !input[i].isWhitespace()) i++
                    input.substring(valStart, i).trim()
                }
            }

            if (key.isNotEmpty() && value.isNotEmpty()) {
                result[key] = value
            }
        }

        return result
    }

    private fun resolveLogoUrl(rawLogo: String?, base: String?): String? {
        val logo = rawLogo?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (logo.contains("://")) return logo
        return if (!base.isNullOrBlank()) "$base/${logo.trimStart('/')}" else logo
    }

    private fun isSupportedStreamUrl(line: String): Boolean {
        val schemeEnd = line.indexOf("://")
        if (schemeEnd <= 0) return false
        val scheme = line.substring(0, schemeEnd).lowercase()
        return scheme in SUPPORTED_SCHEMES
    }

    private fun fallbackNameFromUrl(url: String, index: Int): String {
        val lastSegment = url.substringBefore('?')
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .trim()
        return lastSegment.takeIf { it.isNotEmpty() } ?: "Canal $index"
    }

    private fun generateChannelId(name: String, url: String): String {
        val slug = name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(24)
            .ifEmpty { "ch" }
        val hash = (url.hashCode().toUInt()).toString(16)
        return "${slug}_$hash"
    }

    private fun makeUniqueId(baseId: String, usedIds: MutableSet<String>): String {
        if (usedIds.add(baseId)) return baseId
        var suffix = 2
        while (!usedIds.add("${baseId}_$suffix")) {
            suffix++
        }
        return "${baseId}_$suffix"
    }
}
