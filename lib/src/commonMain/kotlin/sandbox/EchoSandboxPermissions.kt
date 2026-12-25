package dev.brahmkshatriya.echo.sandbox

import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.manifest.EchoSharedPermissions
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException

/**
 * Pure-Kotlin sandbox URL parser, pattern validator, and permission enforcement engine
 * shared across Echo's Wasm host runtime and test harness.
 */
public object EchoSandboxPermissions {
    public fun checkHttpUrl(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        url: String,
        deniedPatterns: Collection<String> = emptyList(),
    ) {
        val host = extractHttpHost(url)
            ?: throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' attempted HTTP access to invalid URL: $url",
            )
        if (matchesAnyHost(host, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied HTTP permission for host '$host'",
            )
        }
        if (!matchesAnyHost(host, permissions.http)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have HTTP permission for host '$host'",
            )
        }
    }

    public fun isWebViewUrlAllowed(
        permissions: EchoExtensionPermissions,
        url: String,
        deniedPatterns: Collection<String> = emptyList(),
    ): Boolean {
        val host = extractHttpHost(url) ?: return false
        if (matchesAnyHost(host, deniedPatterns)) return false
        return matchesAnyHost(host, permissions.webView)
    }

    public fun checkWebViewUrl(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        url: String,
        deniedPatterns: Collection<String> = emptyList(),
    ) {
        val host = extractHttpHost(url)
            ?: throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' attempted WebView access to invalid URL: $url",
            )
        if (matchesAnyHost(host, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied WebView permission for host '$host'",
            )
        }
        if (!matchesAnyHost(host, permissions.webView)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have WebView permission for host '$host'",
            )
        }
    }

    public fun checkWebSocketUrl(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        url: String,
        deniedPatterns: Collection<String> = emptyList(),
    ) {
        val host = extractWebSocketHost(url)
            ?: throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' attempted WebSocket access to invalid URL: $url",
            )
        if (matchesAnyHost(host, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied WebSocket permission for host '$host'",
            )
        }
        if (!matchesAnyHost(host, permissions.webSocket)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have WebSocket permission for host '$host'",
            )
        }
    }

    public fun checkTcpEndpoint(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        host: String,
        port: Int,
        deniedPatterns: Collection<String> = emptyList(),
    ) {
        val normalizedHost = normalizeSafeHost(host)
        if (normalizedHost == null || port !in 1..65535) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' attempted TCP access to invalid endpoint '$host:$port'",
            )
        }
        if (matchesAnyEndpoint(normalizedHost, port, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied TCP permission for '$normalizedHost:$port'",
            )
        }
        if (!matchesAnyEndpoint(normalizedHost, port, permissions.tcp)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have TCP permission for '$normalizedHost:$port'",
            )
        }
    }

    public fun checkTcpBind(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        localHost: String,
        localPort: Int,
        deniedPatterns: Collection<String> = emptyList(),
    ) {
        if (permissions.tcp.isEmpty()) {
            throw EchoError.Unauthorized.asException("Extension '$extensionId' does not have TCP permission")
        }
        val normalizedHost = normalizeSafeHost(localHost)
        if (normalizedHost == null || localPort !in 0..65535) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' attempted TCP bind on invalid address '$localHost:$localPort'",
            )
        }
        if (localPort == 0) {
            checkEphemeralBind(extensionId, "TCP", normalizedHost, permissions.tcp, deniedPatterns)
            return
        }
        if (matchesAnyEndpoint(normalizedHost, localPort, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied TCP permission to bind '$normalizedHost:$localPort'",
            )
        }
        if (!matchesAnyEndpoint(normalizedHost, localPort, permissions.tcp)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have TCP permission to bind '$normalizedHost:$localPort'",
            )
        }
    }

    public fun checkUdpEndpoint(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        host: String,
        port: Int,
        deniedPatterns: Collection<String> = emptyList(),
    ) {
        val normalizedHost = normalizeSafeHost(host)
        if (normalizedHost == null || port !in 1..65535) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' attempted UDP access to invalid endpoint '$host:$port'",
            )
        }
        if (matchesAnyEndpoint(normalizedHost, port, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied UDP permission for '$normalizedHost:$port'",
            )
        }
        if (!matchesAnyEndpoint(normalizedHost, port, permissions.udp)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have UDP permission for '$normalizedHost:$port'",
            )
        }
    }

    public fun checkUdpBind(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        localHost: String,
        localPort: Int,
        deniedPatterns: Collection<String> = emptyList(),
    ) {
        if (permissions.udp.isEmpty()) {
            throw EchoError.Unauthorized.asException("Extension '$extensionId' does not have UDP permission")
        }
        val normalizedHost = normalizeSafeHost(localHost)
        if (normalizedHost == null || localPort !in 0..65535) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' attempted UDP bind on invalid address '$localHost:$localPort'",
            )
        }
        if (localPort == 0) {
            checkEphemeralBind(extensionId, "UDP", normalizedHost, permissions.udp, deniedPatterns)
            return
        }
        if (matchesAnyEndpoint(normalizedHost, localPort, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied UDP permission to bind '$normalizedHost:$localPort'",
            )
        }
        val allowed = matchesAnyEndpoint(normalizedHost, localPort, permissions.udp) ||
            ((normalizedHost == "0.0.0.0" || normalizedHost == "::") &&
                permissions.udp.any { pattern -> matchesPortOfPattern(localPort, pattern) })
        if (!allowed) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have UDP permission to bind '$normalizedHost:$localPort'",
            )
        }
    }

    private fun checkEphemeralBind(
        extensionId: String,
        protocol: String,
        normalizedHost: String,
        allowedPatterns: List<String>,
        deniedPatterns: Collection<String>,
    ) {
        if (isHostDeniedForAllPorts(normalizedHost, deniedPatterns)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is denied $protocol permission to bind '$normalizedHost:0'",
            )
        }
        val allowed = isLoopbackHost(normalizedHost) || matchesAnyEndpointHost(normalizedHost, allowedPatterns)
        if (!allowed) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' does not have $protocol permission to bind '$normalizedHost:0'",
            )
        }
    }

    public fun checkStorage(extensionId: String, permissions: EchoExtensionPermissions) {
        if (!permissions.storage) {
            throw EchoError.Unauthorized.asException("Extension '$extensionId' does not have storage permission")
        }
    }

    public fun checkCredentials(extensionId: String, permissions: EchoExtensionPermissions) {
        if (!permissions.credentials) {
            throw EchoError.Unauthorized.asException("Extension '$extensionId' does not have credentials permission")
        }
    }

    public fun checkSharedStorage(extensionId: String, shared: EchoSharedPermissions) {
        if (!shared.storage) {
            throw EchoError.Unauthorized.asException("Package for '$extensionId' has not opted into shared storage")
        }
    }

    public fun checkSharedCredentials(extensionId: String, shared: EchoSharedPermissions) {
        if (!shared.credentials) {
            throw EchoError.Unauthorized.asException("Package for '$extensionId' has not opted into shared credentials")
        }
    }

    public fun checkCrossExtension(
        extensionId: String,
        permissions: EchoExtensionPermissions,
        targetId: String,
        deniedIds: Set<String> = emptySet(),
    ) {
        val extPerm = permissions.extensions
        if (!extPerm.enabled) {
            throw EchoError.Unauthorized.asException("Extension '$extensionId' does not have cross-extension permission")
        }
        if (targetId in deniedIds || (extPerm.ids.isNotEmpty() && targetId !in extPerm.ids)) {
            throw EchoError.Unauthorized.asException(
                "Extension '$extensionId' is not permitted to call '$targetId'",
            )
        }
    }

    public fun normalizeHostPattern(raw: String): String = normalizeHost(raw)

    public fun isValidHostPattern(raw: String): Boolean {
        val normalized = normalizeHost(raw)
        if (normalized.isEmpty()) return false
        if (normalized.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }) return false
        if ("://" in normalized || '/' in normalized || '\\' in normalized || '?' in normalized ||
            '#' in normalized || '@' in normalized || ':' in normalized
        ) {
            return false
        }
        if (normalized == "*") return true
        val body = if (normalized.startsWith("*.")) {
            val suffix = normalized.removePrefix("*.")
            if (suffix.isEmpty()) return false
            suffix
        } else {
            normalized
        }
        return '*' !in body && !body.startsWith('.') && !body.endsWith('.') && ".." !in body
    }

    public fun isWildcardHostPattern(raw: String): Boolean {
        val normalized = normalizeHost(raw)
        return normalized == "*" || normalized.startsWith("*.")
    }

    public fun isHostPatternCoveredBy(candidate: String, declaredPatterns: List<String>): Boolean {
        if (!isValidHostPattern(candidate)) return false
        val c = normalizeHost(candidate)
        return declaredPatterns.any { rawDeclared ->
            val d = normalizeHost(rawDeclared)
            when {
                d.isEmpty() -> false
                d == "*" -> true
                c == "*" -> false
                c.startsWith("*.") -> {
                    if (!d.startsWith("*.")) return@any false
                    val cSuffix = c.removePrefix("*.")
                    val dSuffix = d.removePrefix("*.")
                    cSuffix == dSuffix || cSuffix.endsWith(".$dSuffix")
                }
                else -> matchesHostPattern(c, d)
            }
        }
    }

    public fun normalizeEndpointPattern(raw: String): String {
        val (host, port) = splitEndpointPattern(raw) ?: return raw.trim().lowercase()
        val normalizedHost = normalizeHost(host)
        val normalizedPort = port.trim()
        return if (':' in normalizedHost) "[$normalizedHost]:$normalizedPort" else "$normalizedHost:$normalizedPort"
    }

    public fun isValidEndpointPattern(raw: String): Boolean {
        val (host, port) = splitEndpointPattern(raw) ?: return false
        if (parsePortRange(port) == null) return false
        val normalizedHost = normalizeHost(host)
        if ('\\' in normalizedHost) return false
        return isValidIpv6Literal(normalizedHost) || isValidHostPattern(normalizedHost)
    }

    public fun isWildcardEndpointPattern(raw: String): Boolean {
        val (host, port) = splitEndpointPattern(raw) ?: return false
        val range = parsePortRange(port) ?: return false
        return isWildcardHostPattern(host) || range.first != range.last
    }

    public fun isEndpointPatternCoveredBy(candidate: String, declaredPatterns: List<String>): Boolean {
        if (!isValidEndpointPattern(candidate)) return false
        val (cHostRaw, cPortRaw) = splitEndpointPattern(candidate) ?: return false
        val cHost = normalizeHost(cHostRaw)
        val cPort = parsePortRange(cPortRaw) ?: return false
        val cIsIpv6 = ':' in cHost
        return declaredPatterns.any { rawDeclared ->
            if (!isValidEndpointPattern(rawDeclared)) return@any false
            val (dHostRaw, dPortRaw) = splitEndpointPattern(rawDeclared) ?: return@any false
            val dHost = normalizeHost(dHostRaw)
            val dPort = parsePortRange(dPortRaw) ?: return@any false
            val hostCovered = when {
                dHost == "*" -> true
                cIsIpv6 -> cHost == dHost
                ':' in dHost -> false
                else -> isHostPatternCoveredBy(cHost, listOf(dHost))
            }
            hostCovered && cPort.first >= dPort.first && cPort.last <= dPort.last
        }
    }

    public fun matchesAnyHost(host: String, patterns: Collection<String>): Boolean {
        val normalizedHost = normalizeSafeHost(host) ?: return false
        return patterns.any { pattern -> matchesHostPattern(normalizedHost, pattern) }
    }

    public fun matchesHostPattern(normalizedHost: String, rawPattern: String): Boolean {
        if ('\\' in normalizedHost) return false
        val pattern = normalizeHost(rawPattern)
        if (pattern.isEmpty() || '\\' in pattern) return false
        if (pattern == "*") return true
        if (pattern.startsWith("*.")) {
            val suffix = pattern.removePrefix("*.")
            return suffix.isNotEmpty() &&
                normalizedHost.length > suffix.length + 1 &&
                normalizedHost.endsWith(".$suffix")
        }
        return normalizedHost == pattern
    }

    public fun matchesAnyEndpoint(host: String, port: Int, patterns: Collection<String>): Boolean {
        val normalizedHost = normalizeSafeHost(host) ?: return false
        return port in 1..65535 &&
            patterns.any { pattern -> matchesEndpointPattern(normalizedHost, port, pattern) }
    }

    public fun matchesEndpointPattern(normalizedHost: String, port: Int, rawPattern: String): Boolean {
        val (hostPattern, portPattern) = splitEndpointPattern(rawPattern) ?: return false
        return matchesHostPattern(normalizedHost, hostPattern) && matchesPortPattern(port, portPattern)
    }

    public fun extractHttpHost(rawUrl: String): String? =
        extractHostForSchemes(rawUrl, "http", "https")

    public fun extractWebSocketHost(rawUrl: String): String? =
        extractHostForSchemes(rawUrl, "ws", "wss")

    public fun extractNetworkHost(rawUrl: String): String? =
        extractHostForSchemes(rawUrl, "http", "https", "ws", "wss")

    public fun extractHostForSchemes(rawUrl: String, vararg allowedSchemes: String): String? {
        if ('\u0000' in rawUrl || '\r' in rawUrl || '\n' in rawUrl) return null
        val schemeSep = rawUrl.indexOf("://")
        if (schemeSep <= 0) return null
        val scheme = rawUrl.substring(0, schemeSep).lowercase()
        if (scheme !in allowedSchemes) return null
        val afterScheme = rawUrl.substring(schemeSep + 3)
        val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '\\', '?', '#')).let {
            if (it < 0) afterScheme.length else it
        }
        if (authorityEnd < afterScheme.length && afterScheme[authorityEnd] == '\\') return null
        val authority = afterScheme.substring(0, authorityEnd)
        if (authority.isEmpty() || '\\' in authority) return null
        if (authority.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }) return null

        val hostPort = authority.substringAfterLast('@')
        if (hostPort.isEmpty()) return null
        if (hostPort.startsWith('[')) {
            return extractIpv6Host(hostPort)
        }
        if (']' in hostPort || '[' in hostPort) return null
        val colon = hostPort.indexOf(':')
        val rawHost = if (colon >= 0) {
            val portStr = hostPort.substring(colon + 1)
            if (portStr.isNotEmpty() && portStr.toIntOrNull() !in 1..65535) return null
            hostPort.substring(0, colon)
        } else {
            hostPort
        }
        return normalizeSafeHost(rawHost)
    }

    private fun extractIpv6Host(hostPort: String): String? {
        val closeBracket = hostPort.indexOf(']')
        if (closeBracket <= 1) return null
        val rest = hostPort.substring(closeBracket + 1)
        if (rest.isNotEmpty()) {
            if (!rest.startsWith(':')) return null
            val portStr = rest.substring(1)
            if (portStr.isNotEmpty() && portStr.toIntOrNull() !in 1..65535) return null
        }
        val literal = normalizeHost(hostPort.substring(1, closeBracket))
        return literal.takeIf(::isValidIpv6Literal)
    }

    private fun isValidIpv6Literal(host: String): Boolean =
        ':' in host && host.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }

    private fun isLoopbackHost(normalizedHost: String): Boolean =
        normalizedHost == "127.0.0.1" || normalizedHost == "::1" || normalizedHost == "localhost"

    private fun matchesAnyEndpointHost(normalizedHost: String, patterns: Collection<String>): Boolean =
        patterns.any { rawPattern ->
            val (hostPattern, portPattern) = splitEndpointPattern(rawPattern) ?: return@any false
            parsePortRange(portPattern) != null && matchesHostPattern(normalizedHost, hostPattern)
        }

    private fun isHostDeniedForAllPorts(normalizedHost: String, deniedPatterns: Collection<String>): Boolean =
        deniedPatterns.any { rawPattern ->
            val (hostPattern, portPattern) = splitEndpointPattern(rawPattern) ?: return@any false
            val range = parsePortRange(portPattern) ?: return@any false
            range.first == 1 && range.last == 65535 && matchesHostPattern(normalizedHost, hostPattern)
        }

    private fun matchesPortOfPattern(port: Int, rawPattern: String): Boolean {
        val (_, portPattern) = splitEndpointPattern(rawPattern) ?: return false
        return matchesPortPattern(port, portPattern)
    }

    private fun splitEndpointPattern(rawPattern: String): Pair<String, String>? {
        val trimmed = rawPattern.trim()
        if (trimmed.isEmpty() || '\\' in trimmed) return null
        if (trimmed == "*") return "*" to "*"
        if (trimmed.startsWith('[')) {
            val closeBracket = trimmed.indexOf(']')
            if (closeBracket <= 1) return null
            val host = trimmed.substring(1, closeBracket)
            val rest = trimmed.substring(closeBracket + 1)
            val port = when {
                rest.isEmpty() -> "*"
                rest.startsWith(':') -> rest.substring(1)
                else -> return null
            }
            return host to port
        }
        val firstColon = trimmed.indexOf(':')
        val lastColon = trimmed.lastIndexOf(':')
        return when {
            firstColon < 0 -> trimmed to "*"
            firstColon == lastColon -> trimmed.substring(0, firstColon) to trimmed.substring(firstColon + 1)
            else -> trimmed to "*" // bare IPv6 literal without brackets
        }
    }

    private fun parsePortRange(rawPortPattern: String): IntRange? {
        val pattern = rawPortPattern.trim()
        if (pattern.isEmpty()) return null
        if (pattern == "*") return 1..65535
        val dash = pattern.indexOf('-')
        if (dash > 0 && dash < pattern.lastIndex) {
            val start = pattern.substring(0, dash).toIntOrNull() ?: return null
            val end = pattern.substring(dash + 1).toIntOrNull() ?: return null
            if (start !in 1..65535 || end !in start..65535) return null
            return start..end
        }
        val exact = pattern.toIntOrNull() ?: return null
        if (exact !in 1..65535) return null
        return exact..exact
    }

    private fun matchesPortPattern(port: Int, rawPortPattern: String): Boolean {
        val range = parsePortRange(rawPortPattern) ?: return false
        return port in range
    }

    private fun normalizeHost(host: String): String = host.trim().trimEnd('.').lowercase()

    private fun normalizeSafeHost(host: String): String? {
        val normalized = normalizeHost(host)
        if (normalized.isEmpty()) return null
        if ('\\' in normalized || '/' in normalized || '?' in normalized || '#' in normalized || '@' in normalized) {
            return null
        }
        if (normalized.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }) {
            return null
        }
        return normalized
    }
}
