package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException

private val MarkdownLinkRegex = Regex("""\[([^]]*)]\(([^)\s]+)\)""")
private const val GITHUB_ACCEPT_HEADER = "application/vnd.github+json"
private const val JSON_ACCEPT_HEADER = "application/json"

public class EchoExtensionUpdater(
    private val httpClient: HttpClient? = null,
    private val preferredNativeFormats: List<EchoPackageFormat> = emptyList(),
    private val hostAbiVersion: String = ECHO_NATIVE_ABI_VERSION,
) {
    private data class DownloadTarget(
        val url: String,
        val fileName: String,
        val sha256: String?,
    )

    private data class RankedAsset(
        val asset: ReleaseAssetCandidate,
        val formatRank: Int,
    )

    public suspend fun checkForUpdate(manifest: EchoManifest): EchoAvailableUpdate? {
        val source = resolveEchoUpdateSource(manifest) ?: return null
        return withUpdaterClient { client ->
            when (source) {
                is EchoUpdateSource.GitHubRepo -> checkGitHub(client, manifest, source)
                is EchoUpdateSource.GitLabProject -> checkGitLab(client, manifest, source)
                is EchoUpdateSource.CatalogUrl -> checkCatalog(client, manifest, source)
            }
        }
    }

    public suspend fun downloadUpdateBytes(update: EchoAvailableUpdate): ByteArray =
        downloadAndVerifyPackage(
            rawDownloadUrl = update.downloadUrl,
            fallbackRepoOrUpdateUrl = update.releaseUrl,
            expectedSha256 = update.expectedSha256,
            preferredFileName = update.fileName,
            expectedPackageId = update.packageId,
        ).second

    /**
     * Resolves an extension store, repo, direct package URL, `.zip` bundle, or `is.gd` shortcode.
     */
    public suspend fun resolveInstallSource(rawInput: String): EchoResolvedSource {
        val normalizedUrl = normalizeInstallSourceInput(rawInput)
            ?: throw IllegalArgumentException(
                "Enter a valid store link, repo link (owner/repo), package/.zip URL, or is.gd shortcode",
            )
        val finalUrl = resolveShortenerUrl(normalizedUrl)
        val urlPathName = urlFileName(finalUrl)

        if (EchoPackageFormat.fromFileName(urlPathName) != null || urlPathName.endsWith(".zip", ignoreCase = true)) {
            val bytes = downloadEchoPackageBytes(finalUrl, httpClient)
            return inspectToResolvedPackages(
                fileName = urlPathName.ifBlank { "extension.ewasm" },
                bytes = bytes,
                sourceUrl = finalUrl,
            )
        }

        return when (val repoSource = parseEchoUpdateSource(finalUrl, allowCatalogFallback = false)) {
            is EchoUpdateSource.GitHubRepo -> withUpdaterClient { client ->
                resolveReleaseSource(
                    client = client,
                    packages = resolveGitHubInstall(client, repoSource),
                    repoWebUrl = "https://github.com/${repoSource.owner}/${repoSource.repo}",
                )
            }
            is EchoUpdateSource.GitLabProject -> withUpdaterClient { client ->
                resolveReleaseSource(
                    client = client,
                    packages = resolveGitLabInstall(client, repoSource),
                    repoWebUrl = "${repoSource.scheme}://${repoSource.host}/${repoSource.projectPath}",
                )
            }
            is EchoUpdateSource.CatalogUrl, null -> fetchAndClassifyUrl(finalUrl)
        }
    }

    /**
     * Fetches and parses an Extension Store JSON from [storeUrl] (also resolving `is.gd` links).
     */
    public suspend fun fetchExtensionStore(storeUrl: String): EchoResolvedStore {
        val normalized = normalizeInstallSourceInput(storeUrl) ?: storeUrl.trim()
        val finalUrl = resolveShortenerUrl(normalized)
        return withUpdaterClient { client ->
            val rawJson = client.fetchTextOrThrow(
                url = finalUrl,
                accept = JSON_ACCEPT_HEADER,
                errorContext = "extension store",
            )
            parseExtensionStoreJson(
                rawJson = rawJson,
                storeUrl = storeUrl.trim(),
                preferredNativeFormats = preferredNativeFormats,
                hostAbiVersion = hostAbiVersion,
            ) ?: error("Invalid extension store JSON at $finalUrl")
        }
    }

    /**
     * Checks whether [store] advertises a newer version for [manifest] using ONLY the store's
     * advertised version/versionCode (never hitting individual repo/update URLs).
     */
    public fun checkForStoreUpdate(
        manifest: EchoManifest,
        store: EchoResolvedStore,
    ): EchoAvailableUpdate? {
        val entry = store.entries.firstOrNull { candidate ->
            candidate.packageId == manifest.packageId ||
                manifest.extensions.any { ext -> ext.id == candidate.id }
        } ?: return null

        if (!isEchoUpdateNewer(manifest.version, manifest.versionCode, entry.version, entry.versionCode)) {
            return null
        }

        val targetUrl = entry.downloadUrl?.trim()?.takeIf(String::isNotEmpty)
            ?: entry.repoOrUpdateUrl?.trim()?.takeIf(String::isNotEmpty)
            ?: return null

        return EchoAvailableUpdate(
            packageId = manifest.packageId,
            currentVersion = manifest.version,
            currentVersionCode = manifest.versionCode,
            latestVersion = entry.version,
            latestVersionCode = entry.versionCode,
            downloadUrl = targetUrl,
            fileName = entry.fileName,
            releaseUrl = entry.repoOrUpdateUrl,
            releaseNotes = null,
            provider = EchoUpdateProvider.Catalog,
            expectedSha256 = entry.expectedSha256,
        )
    }

    /**
     * Returns raw archive `(fileName, bytes)` for [candidate], downloading & verifying if remote.
     */
    public suspend fun downloadCandidateBytes(
        candidate: EchoResolvedExtensionCandidate,
    ): Pair<String, ByteArray> {
        candidate.localBytes?.let { return candidate.fileName to it }
        return downloadAndVerifyPackage(
            rawDownloadUrl = candidate.downloadUrl,
            fallbackRepoOrUpdateUrl = candidate.repoOrUpdateUrl,
            expectedSha256 = candidate.expectedSha256,
            preferredFileName = candidate.fileName,
            expectedPackageId = candidate.packageId,
        )
    }

    /**
     * Resolves downloadable extension package(s) from a repo link, shortcode (`owner/repo`,
     * `gh:owner/repo`, `gl:group/project`), catalog JSON URL, or direct package archive URL.
     */
    public suspend fun resolveInstallablePackages(rawInput: String): List<EchoInstallablePackage> {
        val normalizedUrl = normalizeInstallSourceInput(rawInput)
            ?: throw IllegalArgumentException("Enter a valid repo link, shortcode (owner/repo), or package URL")
        val finalUrl = resolveShortenerUrl(normalizedUrl)

        val directFileName = urlFileName(finalUrl)
        if (EchoPackageFormat.fromFileName(directFileName) != null) {
            return listOf(EchoInstallablePackage(downloadUrl = finalUrl, fileName = directFileName))
        }

        val source = parseEchoUpdateSource(finalUrl, allowCatalogFallback = true)
            ?: throw IllegalArgumentException("Unsupported extension source: $rawInput")

        return withUpdaterClient { client ->
            when (source) {
                is EchoUpdateSource.GitHubRepo -> resolveGitHubInstall(client, source)
                is EchoUpdateSource.GitLabProject -> resolveGitLabInstall(client, source)
                is EchoUpdateSource.CatalogUrl -> resolveCatalogInstall(client, source)
            }
        }
    }

    public suspend fun downloadPackageBytes(pkg: EchoInstallablePackage): ByteArray {
        val bytes = downloadEchoPackageBytes(pkg.downloadUrl, httpClient)
        verifyOptionalSha256(bytes, pkg.expectedSha256, pkg.fileName)
        return bytes
    }

    private inline fun <T> withUpdaterClient(block: (HttpClient) -> T): T {
        val ownsClient = httpClient == null
        val client = httpClient ?: HttpClient {
            expectSuccess = false
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = 30_000L
                requestTimeoutMillis = 60_000L
            }
        }
        return try {
            block(client)
        } finally {
            if (ownsClient) client.close()
        }
    }

    private suspend fun HttpClient.fetchTextOrNull(
        url: String,
        accept: String = JSON_ACCEPT_HEADER,
    ): String? {
        val response = get(url) {
            header(HttpHeaders.Accept, accept)
            header(HttpHeaders.UserAgent, "Echo")
        }
        return if (response.status.value in 200..299) response.bodyAsText() else null
    }

    private suspend fun HttpClient.fetchTextOrThrow(
        url: String,
        accept: String = JSON_ACCEPT_HEADER,
        errorContext: String,
    ): String {
        val response = get(url) {
            header(HttpHeaders.Accept, accept)
            header(HttpHeaders.UserAgent, "Echo")
        }
        if (response.status.value !in 200..299) {
            error("Failed to fetch $errorContext (HTTP ${response.status.value})")
        }
        return response.bodyAsText()
    }

    private suspend fun resolveShortenerUrl(rawUrl: String): String {
        if (!isShortenerUrl(rawUrl)) return rawUrl
        val noRedirectClient = httpClient?.let { borrowed ->
            HttpClient(borrowed.engine) {
                expectSuccess = false
                followRedirects = false
            }
        } ?: HttpClient {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = 20_000L
                requestTimeoutMillis = 30_000L
            }
        }
        return try {
            var current = rawUrl
            repeat(5) {
                if (!isShortenerUrl(current)) return current
                val response = noRedirectClient.get(current) {
                    header("Cookie", "preview=1")
                    header(HttpHeaders.UserAgent, "Echo")
                }
                if (response.status.value !in 300..399) return current
                val location = response.headers[HttpHeaders.Location] ?: return current
                current = resolveRelativeUrl(current, location) ?: return current
            }
            current
        } finally {
            noRedirectClient.close()
        }
    }

    private suspend fun fetchAndClassifyUrl(finalUrl: String): EchoResolvedSource =
        withUpdaterClient { client ->
            val response = client.get(finalUrl) {
                header(HttpHeaders.UserAgent, "Echo")
            }
            if (response.status.value !in 200..299) {
                error("Failed to fetch $finalUrl (HTTP ${response.status.value})")
            }
            val rawBytes = response.bodyAsBytes()
            val fallbackFileName = urlFileName(finalUrl).ifBlank { "extension.ewasm" }
            if (isZipArchiveBytes(rawBytes)) {
                return inspectToResolvedPackages(fallbackFileName, rawBytes, finalUrl)
            }
            val store = parseExtensionStoreJson(
                rawJson = rawBytes.decodeToString(),
                storeUrl = finalUrl,
                preferredNativeFormats = preferredNativeFormats,
                hostAbiVersion = hostAbiVersion,
            ) ?: error("Unrecognized extension source or store format at $finalUrl")
            EchoResolvedSource.Store(store)
        }

    private fun inspectToResolvedPackages(
        fileName: String,
        bytes: ByteArray,
        sourceUrl: String,
    ): EchoResolvedSource.Packages {
        val extracted = EchoPackageReader.inspectPackageOrZip(
            fileName = fileName,
            bytes = bytes,
            verifyChecksums = true,
            preferredNativeFormats = preferredNativeFormats,
            hostAbiVersion = hostAbiVersion,
        )
        return EchoResolvedSource.Packages(
            extracted.map { it.toExtensionCandidate(sourceUrl = sourceUrl) },
        )
    }

    private suspend fun downloadAndVerifyPackage(
        rawDownloadUrl: String?,
        fallbackRepoOrUpdateUrl: String?,
        expectedSha256: String?,
        preferredFileName: String,
        expectedPackageId: String?,
    ): Pair<String, ByteArray> {
        val candidateUrl = rawDownloadUrl?.trim()?.takeIf(String::isNotEmpty)
            ?: fallbackRepoOrUpdateUrl?.trim()?.takeIf(String::isNotEmpty)
            ?: error("Missing download URL for $preferredFileName")
        val resolvedUrl = resolveShortenerUrl(candidateUrl)
        val parsedSource = parseEchoUpdateSource(resolvedUrl, allowCatalogFallback = false)
        val target = if (parsedSource != null) {
            val packages = resolveInstallablePackages(resolvedUrl)
            val pkg = expectedPackageId?.let { targetId ->
                packages.firstOrNull { it.packageId == targetId }
            } ?: packages.firstOrNull()
                ?: error("No compatible extension package found at $resolvedUrl")
            DownloadTarget(pkg.downloadUrl, pkg.fileName, expectedSha256 ?: pkg.expectedSha256)
        } else {
            DownloadTarget(resolvedUrl, preferredFileName, expectedSha256)
        }

        val bytes = downloadEchoPackageBytes(target.url, httpClient)
        verifyOptionalSha256(bytes, target.sha256, target.fileName)
        val direct = try {
            EchoPackageReader.read(bytes, verifyChecksums = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (integrity: EchoPackageIntegrityException) {
            throw integrity
        } catch (_: Throwable) {
            null
        }
        if (direct != null) {
            if (expectedPackageId != null && direct.manifest.packageId != expectedPackageId) {
                error(
                    "Downloaded packageId '${direct.manifest.packageId}' does not match expected '$expectedPackageId'",
                )
            }
            return target.fileName to bytes
        }
        val extracted = EchoPackageReader.inspectPackageOrZip(
            fileName = target.fileName,
            bytes = bytes,
            verifyChecksums = true,
            preferredNativeFormats = preferredNativeFormats,
            hostAbiVersion = hostAbiVersion,
        )
        val picked = if (expectedPackageId != null) {
            extracted.firstOrNull { it.archive.manifest.packageId == expectedPackageId }
                ?: error("Package '$expectedPackageId' not found in downloaded archive '${target.fileName}'")
        } else {
            extracted.first()
        }
        return picked.fileName to picked.bytes
    }

    private fun verifyOptionalSha256(bytes: ByteArray, expectedSha256: String?, fileName: String) {
        val cleanSha = expectedSha256?.trim()?.takeIf(String::isNotEmpty) ?: return
        val actualSha = sha256Hex(bytes)
        require(actualSha.equals(cleanSha, ignoreCase = true)) {
            "Checksum mismatch for $fileName: expected $cleanSha, got $actualSha"
        }
    }

    private suspend fun resolveReleaseSource(
        client: HttpClient,
        packages: List<EchoInstallablePackage>,
        repoWebUrl: String,
    ): EchoResolvedSource {
        val first = packages.first()
        if (first.fileName.endsWith(".zip", ignoreCase = true) && EchoPackageFormat.fromFileName(first.fileName) == null) {
            val bytes = downloadEchoPackageBytes(first.downloadUrl, client)
            return inspectToResolvedPackages(first.fileName, bytes, first.downloadUrl)
        }
        return EchoResolvedSource.Packages(
            packages.map { pkg ->
                val stem = pkg.fileName.substringBeforeLast('.')
                EchoResolvedExtensionCandidate(
                    id = stem,
                    packageId = stem,
                    name = stem,
                    version = extractEchoVersionToken(stem) ?: "",
                    downloadUrl = pkg.downloadUrl,
                    fileName = pkg.fileName,
                    expectedSha256 = pkg.expectedSha256,
                    repoOrUpdateUrl = repoWebUrl,
                )
            },
        )
    }

    private suspend fun fetchGitHubLatestRelease(
        client: HttpClient,
        repo: EchoUpdateSource.GitHubRepo,
    ): GitHubReleaseDto? {
        val latestUrl = "${repo.apiBaseUrl.trimEnd('/')}/repos/${repo.owner}/${repo.repo}/releases/latest"
        val body = client.fetchTextOrNull(latestUrl, GITHUB_ACCEPT_HEADER) ?: return null
        val release = runCatching { UpdaterJson.decodeFromString<GitHubReleaseDto>(body) }.getOrNull()
        return release?.takeUnless { it.draft }
    }

    private suspend fun fetchGitHubReleases(
        client: HttpClient,
        repo: EchoUpdateSource.GitHubRepo,
        throwOnHttpError: Boolean,
    ): List<GitHubReleaseDto>? {
        val listUrl = "${repo.apiBaseUrl.trimEnd('/')}/repos/${repo.owner}/${repo.repo}/releases?per_page=10"
        val body = if (throwOnHttpError) {
            client.fetchTextOrThrow(listUrl, GITHUB_ACCEPT_HEADER, "GitHub releases for ${repo.owner}/${repo.repo}")
        } else {
            client.fetchTextOrNull(listUrl, GITHUB_ACCEPT_HEADER) ?: return null
        }
        return runCatching { UpdaterJson.decodeFromString<List<GitHubReleaseDto>>(body) }
            .getOrNull()
            .orEmpty()
            .filter { !it.draft }
            .sortedBy { it.prerelease }
    }

    private suspend fun fetchGitLabReleases(
        client: HttpClient,
        project: EchoUpdateSource.GitLabProject,
        throwOnHttpError: Boolean,
    ): List<GitLabReleaseDto>? {
        val encodedPath = percentEncodePath(project.projectPath)
        val url = "${project.scheme}://${project.host}/api/v4/projects/$encodedPath/releases?per_page=10"
        val body = if (throwOnHttpError) {
            client.fetchTextOrThrow(url, JSON_ACCEPT_HEADER, "GitLab releases for ${project.projectPath}")
        } else {
            client.fetchTextOrNull(url, JSON_ACCEPT_HEADER) ?: return null
        }
        return runCatching { UpdaterJson.decodeFromString<List<GitLabReleaseDto>>(body) }
            .getOrNull()
            .orEmpty()
    }

    private suspend fun resolveGitHubInstall(
        client: HttpClient,
        repo: EchoUpdateSource.GitHubRepo,
    ): List<EchoInstallablePackage> {
        fetchGitHubLatestRelease(client, repo)?.let { release ->
            selectInstallAsset(release.toAssetCandidates())?.let { selected ->
                return listOf(EchoInstallablePackage(selected.downloadUrl, selected.name))
            }
        }
        val releases = fetchGitHubReleases(client, repo, throwOnHttpError = true).orEmpty()
        for (release in releases) {
            selectInstallAsset(release.toAssetCandidates())?.let { selected ->
                return listOf(EchoInstallablePackage(selected.downloadUrl, selected.name))
            }
        }
        error("No compatible Echo extension package found in ${repo.owner}/${repo.repo} releases")
    }

    private suspend fun resolveGitLabInstall(
        client: HttpClient,
        project: EchoUpdateSource.GitLabProject,
    ): List<EchoInstallablePackage> {
        val releases = fetchGitLabReleases(client, project, throwOnHttpError = true).orEmpty()
        val projectBaseUrl = "${project.scheme}://${project.host}/${project.projectPath}"
        for (release in releases) {
            val assets = collectGitLabReleaseAssets(release, projectBaseUrl)
            selectInstallAsset(assets)?.let { selected ->
                return listOf(EchoInstallablePackage(selected.downloadUrl, selected.name))
            }
        }
        error("No compatible Echo extension package found in ${project.projectPath} releases")
    }

    private suspend fun resolveCatalogInstall(
        client: HttpClient,
        source: EchoUpdateSource.CatalogUrl,
    ): List<EchoInstallablePackage> {
        val raw = client.fetchTextOrThrow(source.url, JSON_ACCEPT_HEADER, "extension catalog")
        val store = parseExtensionStoreJson(
            rawJson = raw,
            storeUrl = source.url,
            preferredNativeFormats = preferredNativeFormats,
            hostAbiVersion = hostAbiVersion,
        )
        val resolved = store?.entries?.mapNotNull { entry ->
            val url = entry.downloadUrl ?: entry.repoOrUpdateUrl ?: return@mapNotNull null
            EchoInstallablePackage(
                downloadUrl = url,
                fileName = entry.fileName,
                expectedSha256 = entry.expectedSha256,
                packageId = entry.packageId,
            )
        }.orEmpty()
        if (resolved.isEmpty()) {
            error("No compatible extension packages found in catalog")
        }
        return resolved
    }

    private suspend fun checkGitHub(
        client: HttpClient,
        manifest: EchoManifest,
        repo: EchoUpdateSource.GitHubRepo,
    ): EchoAvailableUpdate? {
        fetchGitHubLatestRelease(client, repo)?.let { release ->
            val assets = release.toAssetCandidates()
            val evaluated = evaluateRelease(
                client = client,
                manifest = manifest,
                tagName = release.tagName,
                releaseTitle = release.name,
                releaseUrl = release.htmlUrl,
                releaseNotes = release.body,
                assets = assets,
                provider = EchoUpdateProvider.GitHub,
            )
            if (evaluated != null) return evaluated
            if (selectPackageAsset(manifest, assets) != null) {
                // Latest release has a matching asset and is not newer than installed.
                return null
            }
        }

        val releases = fetchGitHubReleases(client, repo, throwOnHttpError = false) ?: return null
        for (release in releases) {
            val candidates = release.toAssetCandidates()
            if (selectPackageAsset(manifest, candidates) == null) continue
            return evaluateRelease(
                client = client,
                manifest = manifest,
                tagName = release.tagName,
                releaseTitle = release.name,
                releaseUrl = release.htmlUrl,
                releaseNotes = release.body,
                assets = candidates,
                provider = EchoUpdateProvider.GitHub,
            )
        }
        return null
    }

    private suspend fun checkGitLab(
        client: HttpClient,
        manifest: EchoManifest,
        project: EchoUpdateSource.GitLabProject,
    ): EchoAvailableUpdate? {
        val releases = fetchGitLabReleases(client, project, throwOnHttpError = false) ?: return null
        val projectBaseUrl = "${project.scheme}://${project.host}/${project.projectPath}"
        for (release in releases) {
            val assets = collectGitLabReleaseAssets(release, projectBaseUrl)
            if (selectPackageAsset(manifest, assets) == null) continue
            return evaluateRelease(
                client = client,
                manifest = manifest,
                tagName = release.tagName,
                releaseTitle = release.name,
                releaseUrl = release.links?.self ?: "$projectBaseUrl/-/releases/${release.tagName}",
                releaseNotes = release.description,
                assets = assets,
                provider = EchoUpdateProvider.GitLab,
            )
        }
        return null
    }

    private suspend fun checkCatalog(
        client: HttpClient,
        manifest: EchoManifest,
        source: EchoUpdateSource.CatalogUrl,
    ): EchoAvailableUpdate? {
        val raw = client.fetchTextOrNull(source.url, JSON_ACCEPT_HEADER) ?: return null
        val store = parseExtensionStoreJson(
            rawJson = raw,
            storeUrl = source.url,
            preferredNativeFormats = preferredNativeFormats,
            hostAbiVersion = hostAbiVersion,
        ) ?: return null
        return checkForStoreUpdate(manifest, store)
    }

    private suspend fun evaluateRelease(
        client: HttpClient,
        manifest: EchoManifest,
        tagName: String,
        releaseTitle: String?,
        releaseUrl: String?,
        releaseNotes: String?,
        assets: List<ReleaseAssetCandidate>,
        provider: EchoUpdateProvider,
    ): EchoAvailableUpdate? {
        val selectedAsset = selectPackageAsset(manifest, assets) ?: return null
        val remoteManifest = findManifestAsset(manifest, assets)?.let { manifestAsset ->
            runCatchingNonCancellation {
                val body = client.fetchTextOrNull(manifestAsset.downloadUrl, JSON_ACCEPT_HEADER)
                    ?: return@runCatchingNonCancellation null
                UpdaterJson.decodeFromString<EchoManifest>(body)
            }.getOrNull()
        }

        if (remoteManifest != null) {
            if (remoteManifest.packageId.isNotBlank() && remoteManifest.packageId != manifest.packageId) {
                return null
            }
            if (remoteManifest.runtime == EchoRuntimeKind.Native &&
                checkAbiCompatibility(remoteManifest, hostAbiVersion) is AbiCompatibilityResult.Incompatible
            ) {
                return null
            }
        }

        val inferredVersion = remoteManifest?.version?.takeIf(String::isNotBlank)
            ?: extractEchoVersionToken(selectedAsset.name.substringBeforeLast('.'))
            ?: extractEchoVersionToken(tagName)
            ?: extractEchoVersionToken(releaseTitle.orEmpty())
            ?: tagName.trim().removePrefix("v").removePrefix("V")
        val remoteVersionCode = remoteManifest?.versionCode

        if (!isEchoUpdateNewer(manifest.version, manifest.versionCode, inferredVersion, remoteVersionCode)) {
            return null
        }

        return EchoAvailableUpdate(
            packageId = manifest.packageId,
            currentVersion = manifest.version,
            currentVersionCode = manifest.versionCode,
            latestVersion = inferredVersion,
            latestVersionCode = remoteVersionCode,
            downloadUrl = selectedAsset.downloadUrl,
            fileName = selectedAsset.name,
            releaseUrl = releaseUrl,
            releaseNotes = releaseNotes?.trim()?.takeIf(String::isNotEmpty),
            provider = provider,
        )
    }

    private fun rankAssetsByFormat(
        assets: List<ReleaseAssetCandidate>,
        allowedFormats: List<EchoPackageFormat>,
    ): List<RankedAsset> = assets.mapNotNull { asset ->
        val fmt = EchoPackageFormat.fromFileName(asset.name)
            ?: EchoPackageFormat.fromFileName(urlFileName(asset.downloadUrl))
            ?: return@mapNotNull null
        val rank = allowedFormats.indexOf(fmt)
        if (rank < 0) null else RankedAsset(asset, rank)
    }

    private fun selectInstallAsset(assets: List<ReleaseAssetCandidate>): ReleaseAssetCandidate? {
        val allowedFormats = (preferredNativeFormats + EchoPackageFormat.Wasm).distinct()
        val direct = rankAssetsByFormat(assets, allowedFormats)
            .minWithOrNull(compareBy({ it.formatRank }, { it.asset.name.length }))
            ?.asset
        if (direct != null) return direct
        return assets.firstOrNull { asset ->
            asset.name.endsWith(".zip", ignoreCase = true) ||
                urlFileName(asset.downloadUrl).endsWith(".zip", ignoreCase = true)
        }
    }

    internal fun selectPackageAsset(
        manifest: EchoManifest,
        assets: List<ReleaseAssetCandidate>,
    ): ReleaseAssetCandidate? {
        val allowedFormats: List<EchoPackageFormat> = when (manifest.runtime) {
            EchoRuntimeKind.Wasm -> listOf(EchoPackageFormat.Wasm)
            EchoRuntimeKind.Native -> (preferredNativeFormats + EchoPackageFormat.Wasm).distinct()
        }
        val candidates = rankAssetsByFormat(assets, allowedFormats)
        if (candidates.isEmpty()) return null

        val extensionIds = manifest.extensions.map { it.id.lowercase() }
        val packageIdLower = manifest.packageId.lowercase()
        val singleId = extensionIds.singleOrNull()

        return candidates.minWithOrNull(
            compareBy(
                { it.formatRank },
                { assetNameMatchRank(it.asset.name, singleId, packageIdLower, extensionIds) },
                { it.asset.name.length },
            ),
        )?.asset
    }

    private fun assetNameMatchRank(
        assetName: String,
        singleId: String?,
        packageIdLower: String,
        extensionIds: List<String>,
    ): Int {
        val nameLower = assetName.lowercase()
        return when {
            singleId != null && (nameLower.startsWith("$singleId-") || nameLower.startsWith("$singleId.")) -> 0
            nameLower.startsWith("$packageIdLower-") || nameLower.startsWith("$packageIdLower.") -> 1
            extensionIds.any { id -> nameLower.contains(id) } -> 2
            nameLower.contains(packageIdLower) -> 3
            else -> 4
        }
    }

    private fun findManifestAsset(
        manifest: EchoManifest,
        assets: List<ReleaseAssetCandidate>,
    ): ReleaseAssetCandidate? {
        val singleId = manifest.extensions.singleOrNull()?.id?.lowercase()
        val pkgId = manifest.packageId.lowercase()
        return assets.firstOrNull { it.name.equals("manifest.json", ignoreCase = true) }
            ?: singleId?.let { id -> assets.firstOrNull { it.name.equals("$id-manifest.json", ignoreCase = true) } }
            ?: assets.firstOrNull { it.name.equals("$pkgId-manifest.json", ignoreCase = true) }
    }

    private fun GitHubReleaseDto.toAssetCandidates(): List<ReleaseAssetCandidate> =
        assets.mapNotNull { asset ->
            if (asset.name.isBlank() || asset.browserDownloadUrl.isBlank()) {
                null
            } else {
                ReleaseAssetCandidate(asset.name, asset.browserDownloadUrl)
            }
        }

    private fun collectGitLabReleaseAssets(
        release: GitLabReleaseDto,
        projectBaseUrl: String,
    ): List<ReleaseAssetCandidate> {
        val seenUrls = linkedSetOf<String>()
        val results = mutableListOf<ReleaseAssetCandidate>()

        fun addCandidate(name: String, rawUrl: String) {
            val resolvedUrl = resolveGitLabUrl(rawUrl, projectBaseUrl) ?: return
            if (!seenUrls.add(resolvedUrl)) return
            val resolvedName = name.trim().takeIf {
                EchoPackageFormat.fromFileName(it) != null || it.endsWith(".json", ignoreCase = true)
            } ?: urlFileName(resolvedUrl)
            if (resolvedName.isNotBlank()) {
                results += ReleaseAssetCandidate(name = resolvedName, downloadUrl = resolvedUrl)
            }
        }

        release.assets?.links.orEmpty().forEach { link ->
            val targetUrl = link.directAssetUrl?.takeIf(String::isNotBlank) ?: link.url
            addCandidate(link.name, targetUrl)
        }

        // Also support package files uploaded into GitLab release description markdown.
        val description = release.description.orEmpty()
        if (description.isEmpty()) return results

        for (match in MarkdownLinkRegex.findAll(description)) {
            val label = match.groupValues[1]
            val href = match.groupValues[2]
            val candidateFile = urlFileName(href)
            val isPackageOrManifest = EchoPackageFormat.fromFileName(candidateFile) != null ||
                EchoPackageFormat.fromFileName(label) != null ||
                candidateFile.endsWith(".zip", ignoreCase = true) ||
                candidateFile.equals("manifest.json", ignoreCase = true)
            if (isPackageOrManifest) {
                addCandidate(label.ifBlank { candidateFile }, href)
            }
        }
        return results
    }

    private fun resolveGitLabUrl(rawUrl: String, projectBaseUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.isHttpUrl()) return trimmed
        if (trimmed.startsWith("/uploads/")) {
            return "${projectBaseUrl.trimEnd('/')}$trimmed"
        }
        if (trimmed.startsWith("/")) {
            val schemeEnd = projectBaseUrl.indexOf("://")
            if (schemeEnd < 0) return null
            val originEnd = projectBaseUrl.indexOf('/', schemeEnd + 3)
            val origin = if (originEnd >= 0) projectBaseUrl.substring(0, originEnd) else projectBaseUrl
            return "$origin$trimmed"
        }
        return null
    }
}
