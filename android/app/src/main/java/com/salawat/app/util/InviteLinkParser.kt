package com.salawat.app.util

import com.salawat.app.data.GroupRole
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedInvite(
    val code: String,
    val serverUrl: String? = null,
    val roleHint: GroupRole? = null
)

object InviteLinkParser {
    fun parse(input: String): ParsedInvite? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        // Custom deep link: salawat://join?code=ABCD1234&server=http%3A%2F%2F...
        if (trimmed.startsWith("salawat://", ignoreCase = true)) {
            return parseUri(trimmed)
        }

        // Web link: https://example.com/join/ABCD1234 or http://192.168.1.5:8080/join/ABCD1234
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return parseWebUrl(trimmed)
        }

        // Plain invite code
        val normalized = trimmed.uppercase()
        if (normalized.any { !it.isLetterOrDigit() && it != '-' && it != '_' }) {
            return null
        }
        return ParsedInvite(code = normalized, serverUrl = null)
    }

    private fun parseUri(raw: String): ParsedInvite? {
        return try {
            val uri = URI(raw)
            val params = parseQueryParams(uri.rawQuery.orEmpty())
            val code = params["code"]?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                ?: uri.path?.trim('/')?.split('/')?.lastOrNull()?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                ?: return null
            val server = params["server"]?.trim()?.trimEnd('/')?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }
            val roleHint = parseRoleHint(params["role"])
            ParsedInvite(code = code, serverUrl = server, roleHint = roleHint)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseWebUrl(raw: String): ParsedInvite? {
        return try {
            val uri = URI(raw)
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host ?: return null
            val portSuffix = if (uri.port != -1) ":${uri.port}" else ""
            val serverUrl = "$scheme://$host$portSuffix"

            val params = parseQueryParams(uri.rawQuery.orEmpty())
            val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
            val joinIdx = segments.indexOfFirst { it.equals("join", ignoreCase = true) }
            val code = when {
                joinIdx >= 0 && joinIdx + 1 < segments.size -> segments[joinIdx + 1]
                segments.isNotEmpty() -> segments.last()
                else -> params["code"]
            }?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null

            val roleHint = parseRoleHint(params["role"])
            ParsedInvite(code = code, serverUrl = serverUrl, roleHint = roleHint)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseRoleHint(raw: String?): GroupRole? =
        when (GroupRole.parseOrNull(raw)) {
            GroupRole.MEMBER -> GroupRole.MEMBER
            GroupRole.SPECTATOR -> GroupRole.SPECTATOR
            else -> null
        }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isEmpty()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            map[decode(key)] = decode(value)
        }
        return map
    }

    private fun decode(s: String): String =
        URLDecoder.decode(s, StandardCharsets.UTF_8.name())
}

fun formatInviteInvalidReason(reason: String?): String = when (reason?.trim()?.lowercase()) {
    "expired" -> "This invite link has expired. Ask the group admin to generate a new one."
    "revoked" -> "This invite link was revoked by the group admin."
    "max_uses" -> "This invite link has reached its maximum number of uses."
    else -> "This invite link is no longer active."
}
