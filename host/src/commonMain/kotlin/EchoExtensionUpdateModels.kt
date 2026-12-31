package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

/**
 * Serializes a [ByteArray] as a compact Base64 string instead of a JSON integer array.
 */
public object Base64ByteArraySerializer : KSerializer<ByteArray> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dev.brahmkshatriya.echo.host.Base64ByteArray", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ByteArray) {
        encoder.encodeString(Base64.Default.encode(value))
    }

    override fun deserialize(decoder: Decoder): ByteArray =
        Base64.Default.decode(decoder.decodeString())
}

@Serializable
public enum class EchoUpdateProvider(public val label: String) {
    GitHub("GitHub"),
    GitLab("GitLab"),
    Catalog("Catalog"),
}

public sealed interface EchoUpdateSource {
    public data class GitHubRepo(
        public val owner: String,
        public val repo: String,
        public val apiBaseUrl: String = "https://api.github.com",
    ) : EchoUpdateSource

    public data class GitLabProject(
        public val host: String,
        public val projectPath: String,
        public val scheme: String = "https",
    ) : EchoUpdateSource

    public data class CatalogUrl(
        public val url: String,
    ) : EchoUpdateSource
}

@Serializable
public data class EchoAvailableUpdate(
    public val packageId: String,
    public val currentVersion: String,
    public val currentVersionCode: Int,
    public val latestVersion: String,
    public val latestVersionCode: Int? = null,
    public val downloadUrl: String,
    public val fileName: String,
    public val releaseUrl: String? = null,
    public val releaseNotes: String? = null,
    public val provider: EchoUpdateProvider,
    public val expectedSha256: String? = null,
)

public data class EchoInstallablePackage(
    public val downloadUrl: String,
    public val fileName: String,
    public val expectedSha256: String? = null,
    public val packageId: String? = null,
)

/**
 * Resolved installable extension entry discovered from an Extension Store JSON, a GitHub/GitLab
 * repository release, a direct package URL, a `.zip` bundle, or local files.
 */
@Serializable
public data class EchoResolvedExtensionCandidate(
    public val id: String,
    public val packageId: String,
    public val name: String,
    public val description: String = "",
    public val version: String,
    public val versionCode: Int? = null,
    public val runtime: EchoRuntimeKind = EchoRuntimeKind.Wasm,
    public val iconUrl: String? = null,
    @Serializable(with = Base64ByteArraySerializer::class)
    public val iconBytes: ByteArray? = null,
    public val author: String? = null,
    public val category: String? = null,
    public val tags: List<String> = emptyList(),
    public val adultContent: EchoAdultContent = EchoAdultContent.No,
    public val storeUrl: String? = null,
    public val storeName: String? = null,
    public val downloadUrl: String? = null,
    public val fileName: String,
    public val expectedSha256: String? = null,
    public val repoOrUpdateUrl: String? = null,
    @Transient
    public val localBytes: ByteArray? = null,
    public val stagedPackageId: String? = null,
    public val requiresNativeDriver: Boolean = false,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EchoResolvedExtensionCandidate &&
                id == other.id &&
                packageId == other.packageId &&
                name == other.name &&
                description == other.description &&
                version == other.version &&
                versionCode == other.versionCode &&
                runtime == other.runtime &&
                iconUrl == other.iconUrl &&
                iconBytes.contentEquals(other.iconBytes) &&
                author == other.author &&
                category == other.category &&
                tags == other.tags &&
                adultContent == other.adultContent &&
                storeUrl == other.storeUrl &&
                storeName == other.storeName &&
                downloadUrl == other.downloadUrl &&
                fileName == other.fileName &&
                expectedSha256 == other.expectedSha256 &&
                repoOrUpdateUrl == other.repoOrUpdateUrl &&
                localBytes.contentEquals(other.localBytes) &&
                stagedPackageId == other.stagedPackageId &&
                requiresNativeDriver == other.requiresNativeDriver
            )

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + packageId.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + version.hashCode()
        result = 31 * result + (versionCode ?: 0)
        result = 31 * result + adultContent.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + storeUrl.hashCode()
        result = 31 * result + (iconBytes?.contentHashCode() ?: 0)
        result = 31 * result + (localBytes?.contentHashCode() ?: 0)
        result = 31 * result + stagedPackageId.hashCode()
        result = 31 * result + requiresNativeDriver.hashCode()
        return result
    }
}

@Serializable
public data class EchoResolvedStore(
    public val storeUrl: String,
    public val name: String,
    public val description: String? = null,
    public val iconUrl: String? = null,
    public val entries: List<EchoResolvedExtensionCandidate> = emptyList(),
)

@Serializable
public sealed interface EchoResolvedSource {
    @Serializable
    public data class Store(public val store: EchoResolvedStore) : EchoResolvedSource
    @Serializable
    public data class Packages(public val candidates: List<EchoResolvedExtensionCandidate>) : EchoResolvedSource
}

internal data class ReleaseAssetCandidate(
    val name: String,
    val downloadUrl: String,
)

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
)

@Serializable
internal data class GitLabReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val description: String? = null,
    val assets: GitLabAssetsDto? = null,
    @SerialName("_links") val links: GitLabReleaseLinksDto? = null,
)

@Serializable
internal data class GitLabAssetsDto(
    val links: List<GitLabAssetLinkDto> = emptyList(),
)

@Serializable
internal data class GitLabAssetLinkDto(
    val name: String = "",
    val url: String = "",
    @SerialName("direct_asset_url") val directAssetUrl: String? = null,
)

@Serializable
internal data class GitLabReleaseLinksDto(
    val self: String? = null,
)

internal val UpdaterJson: Json = Json { ignoreUnknownKeys = true }
