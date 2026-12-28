package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Cookie/storage isolation profile used when launching a [WebViewTask][dev.brahmkshatriya.echo.models.WebViewTask].
 */
@Serializable
public sealed interface WebProfile {
    /** Isolated incognito session cleared once the task completes. */
    @Serializable
    public data object Ephemeral : WebProfile

    /**
     * Named persistent WebView profile preserved across tasks.
     *
     * [name] must be non-blank and is passed directly to the platform WebView backend; use a
     * unique extension-prefixed identifier (for example `"my_ext-login-v1"`) to avoid sharing
     * cookies with other extensions.
     *
     * @property name Non-blank persistent profile identifier.
     */
    @Serializable
    public data class Persistent(public val name: String) : WebProfile {
        init {
            require(name.isNotBlank()) { "WebProfile.Persistent name must not be blank" }
            require('\u0000' !in name && '/' !in name && '\\' !in name && ".." !in name) {
                "WebProfile.Persistent name contains forbidden characters: '$name'"
            }
        }
    }
}

/**
 * Single HTTP cookie captured from a [WebViewTask][dev.brahmkshatriya.echo.models.WebViewTask] run.
 *
 * @property name Cookie name.
 * @property value Cookie value.
 * @property domain Cookie domain if available.
 * @property path Cookie path if available.
 * @property secure Whether the `Secure` attribute is set.
 * @property httpOnly Whether the `HttpOnly` attribute is set.
 * @property expiresAtEpochSeconds Optional Unix expiration timestamp in seconds.
 */
@Serializable
public data class WebCookie(
    public val name: String,
    public val value: String,
    public val domain: String? = null,
    public val path: String? = null,
    public val secure: Boolean = false,
    public val httpOnly: Boolean = false,
    public val expiresAtEpochSeconds: Long? = null,
)

/**
 * Specification describing an automated or user-interactive WebView task executed through
 * [dev.brahmkshatriya.echo.dsl.EchoWebView] or [AuthMethodSpec.WebLogin][dev.brahmkshatriya.echo.models.AuthMethodSpec.WebLogin].
 *
 * In Wasm extensions, both [url][dev.brahmkshatriya.echo.models.WebViewTask.url] and every URL in [captureCookieUrls][dev.brahmkshatriya.echo.models.WebViewTask.captureCookieUrls] must be permitted by Gradle
 * `permissions { webView(...) }` (otherwise [EchoError.Unauthorized][dev.brahmkshatriya.echo.models.EchoError.Unauthorized] is thrown). Native extensions have direct WebView access without permission declarations.
 *
 * ```kotlin
 * val task = WebViewTask(
 *     url = "https://example.com/login",
 *     profile = WebProfile.Persistent("my_ext-main"),
 *     stopUrlPattern = "^https://example\\.com/home",
 *     captureCookieUrls = listOf("https://example.com"),
 *     evaluateJsOnStop = "localStorage.getItem('token')",
 * )
 * val result = webView.run(task)
 * val sid = result.cookies["https://example.com"]
 *     ?.firstOrNull { it.name == "sid" }?.value
 * val jsToken = result.jsResult?.trim('"')?.takeIf { it != "null" }
 * val token = jsToken ?: sid
 * ```
 *
 * @property url Initial URL opened inside the WebView.
 * @property headers Initial HTTP headers sent when loading [url][dev.brahmkshatriya.echo.models.WebViewTask.url] (defaults to `emptyMap()`).
 * @property userAgent Optional custom `User-Agent` string (defaults to `null`).
 * @property profile Cookie/storage isolation mode (defaults to [WebProfile.Ephemeral][dev.brahmkshatriya.echo.models.WebProfile.Ephemeral]).
 * @property interactive When `true` (default), presents the WebView UI to the user; when `false`, runs the WebView hidden in the background (full browser engine, not headless) when supported by the host.
 * @property stopUrlPattern Optional regex (full or substring match) tested against navigated URLs to complete the task automatically.
 * @property captureCookieUrls Additional URLs whose cookies are collected in [WebViewResult.cookies][dev.brahmkshatriya.echo.models.WebViewResult.cookies] upon completion (cookies for [WebViewResult.finalUrl][dev.brahmkshatriya.echo.models.WebViewResult.finalUrl] are also captured automatically; URLs with zero cookies are omitted).
 * @property userScripts Non-blank JavaScript snippets injected at document-end into the main frame of loaded pages.
 * @property evaluateJsOnStop Optional JavaScript expression evaluated once the task finishes (after [stopUrlPattern][dev.brahmkshatriya.echo.models.WebViewTask.stopUrlPattern] matches, a message arrives via `window.webviewKmp.postMessage(...)` when [awaitPostMessage][dev.brahmkshatriya.echo.models.WebViewTask.awaitPostMessage] is `true`, or the initial page finishes loading). The return value is JSON-encoded into [WebViewResult.jsResult][dev.brahmkshatriya.echo.models.WebViewResult.jsResult] (JS strings are quote-wrapped); a JS evaluation error fails the task.
 * @property awaitPostMessage When `true` (defaults to `false`) and [stopUrlPattern][dev.brahmkshatriya.echo.models.WebViewTask.stopUrlPattern] is unset, keeps the task open until the page posts a string via `window.webviewKmp.postMessage(payload)` before returning [WebViewResult.messages][dev.brahmkshatriya.echo.models.WebViewResult.messages].
 * @see WebViewResult
 * @see dev.brahmkshatriya.echo.dsl.EchoWebView
 */
@Serializable
public data class WebViewTask(
    public val url: String,
    public val headers: Map<String, String> = emptyMap(),
    public val userAgent: String? = null,
    public val profile: WebProfile = WebProfile.Ephemeral,
    public val interactive: Boolean = true,
    public val stopUrlPattern: String? = null,
    public val captureCookieUrls: List<String> = emptyList(),
    public val userScripts: List<String> = emptyList(),
    public val evaluateJsOnStop: String? = null,
    public val awaitPostMessage: Boolean = false,
)

/**
 * Output captured from a completed [WebViewTask][dev.brahmkshatriya.echo.models.WebViewTask].
 *
 * @property finalUrl Final page URL when the WebView stopped.
 * @property cookies Map from captured URL ([WebViewTask.captureCookieUrls][dev.brahmkshatriya.echo.models.WebViewTask.captureCookieUrls] entries plus [finalUrl][dev.brahmkshatriya.echo.models.WebViewResult.finalUrl], excluding URLs with zero cookies) to captured [WebCookie][dev.brahmkshatriya.echo.models.WebCookie]s.
 * @property jsResult Optional JSON-encoded result of [WebViewTask.evaluateJsOnStop][dev.brahmkshatriya.echo.models.WebViewTask.evaluateJsOnStop] (JS strings are quote-wrapped).
 * @property messages Payloads posted by the page via `window.webviewKmp.postMessage(...)`.
 */
@Serializable
public data class WebViewResult(
    public val finalUrl: String,
    public val cookies: Map<String, List<WebCookie>> = emptyMap(),
    public val jsResult: String? = null,
    public val messages: List<String> = emptyList(),
)

/**
 * Selectable option used in [SettingSchemaItem.Choice][dev.brahmkshatriya.echo.models.SettingSchemaItem.Choice] and [SettingSchemaItem.MultiChoice][dev.brahmkshatriya.echo.models.SettingSchemaItem.MultiChoice].
 *
 * @property value Machine-readable value persisted under the setting key.
 * @property label User-visible option title.
 * @property summary Optional explanatory subtitle shown under [label][dev.brahmkshatriya.echo.models.ChoiceOption.label].
 */
@Serializable
public data class ChoiceOption(
    public val value: String,
    public val label: String,
    public val summary: String? = null,
)

/**
 * Serializable UI schema item emitted by [dev.brahmkshatriya.echo.dsl.SettingsScope] so the Echo
 * app can render an extension's settings screen on any platform (including sandboxed Wasm extensions).
 */
@Serializable
public sealed interface SettingSchemaItem {
    /** Unique preference key within the extension. */
    public val key: String
    /** User-visible setting title. */
    public val title: String
    /** Optional explanatory summary shown beneath [title][dev.brahmkshatriya.echo.models.SettingSchemaItem.title]. */
    public val summary: String?

    /** Boolean toggle switch ([Boolean]). */
    @Serializable
    public data class Switch(
        override val key: String,
        override val title: String,
        public val default: Boolean = false,
        override val summary: String? = null,
    ) : SettingSchemaItem

    /** Single-line or masked text input ([String]). */
    @Serializable
    public data class Text(
        override val key: String,
        override val title: String,
        public val default: String = "",
        public val hint: String? = null,
        public val secret: Boolean = false,
        override val summary: String? = null,
    ) : SettingSchemaItem

    /** Integer slider within `[min, max]` advancing by [step][dev.brahmkshatriya.echo.models.SettingSchemaItem.Slider.step] ([Int]). */
    @Serializable
    public data class Slider(
        override val key: String,
        override val title: String,
        public val min: Int,
        public val max: Int,
        public val step: Int = 1,
        public val default: Int = min,
        override val summary: String? = null,
    ) : SettingSchemaItem

    /** Single-selection dropdown/radio list ([String] matching [ChoiceOption.value][dev.brahmkshatriya.echo.models.ChoiceOption.value]). */
    @Serializable
    public data class Choice(
        override val key: String,
        override val title: String,
        public val options: List<ChoiceOption>,
        public val default: String,
        override val summary: String? = null,
    ) : SettingSchemaItem

    /** Multi-selection checklist ([Set]`<String>` matching selected [ChoiceOption.value][dev.brahmkshatriya.echo.models.ChoiceOption.value] entries). */
    @Serializable
    public data class MultiChoice(
        override val key: String,
        override val title: String,
        public val options: List<ChoiceOption>,
        public val default: Set<String> = emptySet(),
        override val summary: String? = null,
    ) : SettingSchemaItem

    /**
     * Multi-selection picker populated dynamically by the host from installed extensions
     * ([Set]`<String>` of selected extension IDs).
     *
     * @property requiredCapabilities Optional capability filter; when non-empty, only extensions
     *   advertising at least one of these capabilities are listed.
     * @property contentOnly When `true` and [requiredCapabilities][dev.brahmkshatriya.echo.models.SettingSchemaItem.ExtensionPicker.requiredCapabilities]
     *   is empty, lists only music/content extensions.
     * @property excludeSelf When `true`, omits the declaring extension from the list.
     * @property default Initially selected extension IDs.
     */
    @Serializable
    public data class ExtensionPicker(
        override val key: String,
        override val title: String,
        public val requiredCapabilities: Set<Capability> = emptySet(),
        public val contentOnly: Boolean = true,
        public val excludeSelf: Boolean = true,
        public val default: Set<String> = emptySet(),
        override val summary: String? = null,
    ) : SettingSchemaItem

    /** Clickable button row invoking the extension's registered action handler. */
    @Serializable
    public data class Action(
        override val key: String,
        override val title: String,
        override val summary: String? = null,
    ) : SettingSchemaItem

    /** Collapsible/grouped container holding nested [items][dev.brahmkshatriya.echo.models.SettingSchemaItem.Category.items]. */
    @Serializable
    public data class Category(
        override val key: String,
        override val title: String,
        override val summary: String? = null,
        public val items: List<SettingSchemaItem> = emptyList(),
    ) : SettingSchemaItem
}

/**
 * Signed-in user profile surfaced in Echo's account switcher and `onAccountChanged` callbacks.
 *
 * Never store passwords, refresh tokens, or session cookies in [extras][dev.brahmkshatriya.echo.models.Account.extras]; store extension-readable
 * secrets in [dev.brahmkshatriya.echo.dsl.EchoScope.credentials] (via `credentials.put` / `bindHttpHeader`),
 * or pass host-managed per-account secrets in [AccountSecrets][dev.brahmkshatriya.echo.models.AccountSecrets].
 *
 * @property id Stable user/account identifier within the extension.
 * @property name Display name or username.
 * @property subtitle Optional handle, plan tier, or email shown beneath [name][dev.brahmkshatriya.echo.models.Account.name].
 * @property avatar Optional user avatar image.
 * @property extras Non-sensitive display/profile metadata.
 */
@Serializable
public data class Account(
    public val id: String,
    public val name: String,
    public val subtitle: String? = null,
    public val avatar: ImageSource? = null,
    public val extras: Map<String, String> = emptyMap(),
)

/**
 * Host-managed authentication material attached to an [AuthResult][dev.brahmkshatriya.echo.models.AuthResult] and excluded from display-only
 * [Account][dev.brahmkshatriya.echo.models.Account] models.
 *
 * Note: Echo stores [AccountSecrets][dev.brahmkshatriya.echo.models.AccountSecrets] in a separate host-only account vault (cleared on sign-out)
 * and does **not** automatically mirror these entries into [dev.brahmkshatriya.echo.dsl.EchoScope.credentials].
 * Extensions that need to read tokens back via `credentials.get(...)` or bind them via
 * `credentials.bindHttpHeader(...)` should persist them explicitly via `credentials.put(...)`.
 *
 * @property data Secret key-value pairs stored host-side for the signed-in account.
 */
@Serializable
public data class AccountSecrets(
    public val data: Map<String, String> = emptyMap(),
)

/**
 * Result returned by authentication completion callbacks ([dev.brahmkshatriya.echo.dsl.WebLoginScope.onComplete],
 * [dev.brahmkshatriya.echo.dsl.FormLoginScope.onSubmit], [dev.brahmkshatriya.echo.dsl.OAuthLoginScope.onCallback]).
 *
 * Returning multiple [accounts][dev.brahmkshatriya.echo.models.AuthResult.accounts] surfaces additional profiles in Echo's account switcher;
 * `accounts.firstOrNull()` becomes the active account (and receives `onAccountChanged` and [secrets][dev.brahmkshatriya.echo.models.AuthResult.secrets] storage).
 * Note that [secrets][dev.brahmkshatriya.echo.models.AuthResult.secrets] is host-managed per-account storage and is **not** copied into
 * [dev.brahmkshatriya.echo.dsl.EchoScope.credentials]; call `credentials.put(...)` inside your login callback if you
 * intend to read tokens via `credentials.get(...)`.
 *
 * ```kotlin
 * credentials.put("access_token", token)
 * AuthResult(
 *     account = Account(
 *         id = user.id,
 *         name = user.displayName,
 *         avatar = user.avatarUrl?.toImageSource(),
 *     ),
 * )
 * ```
 *
 * @property accounts Authenticated user profile(s) discovered during sign-in (pass at least one account; `firstOrNull()` is activated).
 * @property secrets Optional host-managed encrypted secrets associated with the primary signed-in account.
 */
@Serializable
public data class AuthResult(
    public val accounts: List<Account>,
    public val secrets: AccountSecrets = AccountSecrets(),
) {
    /**
     * Convenience constructor for single-account logins.
     *
     * @param account Single authenticated [Account][dev.brahmkshatriya.echo.models.Account].
     * @param secrets Optional host-managed secret map (not mirrored into [dev.brahmkshatriya.echo.dsl.EchoScope.credentials]).
     */
    public constructor(
        account: Account,
        secrets: Map<String, String> = emptyMap(),
    ) : this(listOf(account), AccountSecrets(secrets))
}

/**
 * Single input field definition rendered inside [AuthMethodSpec.FormLogin][dev.brahmkshatriya.echo.models.AuthMethodSpec.FormLogin].
 *
 * Typically added using [dev.brahmkshatriya.echo.dsl.FormLoginScope.field]:
 *
 * ```kotlin
 * formLogin("token", "Sign in with Token") {
 *     field(
 *         key = "token",
 *         label = "API Token",
 *         type = FormField.FieldType.Password,
 *         hint = "Paste token",
 *     )
 *     onSubmit { values -> api.login(values.getValue("token")) }
 * }
 * ```
 *
 * @property key Map key under which the user's input is passed to [dev.brahmkshatriya.echo.dsl.FormLoginScope.onSubmit].
 * @property label User-visible field label.
 * @property type Keyboard/input presentation hint (defaults to [FieldType.Text][dev.brahmkshatriya.echo.models.FormField.FieldType.Text]).
 * @property required Whether Echo requires non-empty input before enabling submission (defaults to `true`).
 * @property hint Optional placeholder hint shown inside an empty field (defaults to `null`).
 * @property default Optional pre-filled default text (defaults to `""`).
 */
@Serializable
public data class FormField(
    public val key: String,
    public val label: String,
    public val type: FieldType = FieldType.Text,
    public val required: Boolean = true,
    public val hint: String? = null,
    public val default: String = "",
) {
    /** Input presentation and masking mode for [FormField][dev.brahmkshatriya.echo.models.FormField]. */
    @Serializable
    public enum class FieldType {
        /** Standard single-line text input. */
        Text,
        /** Masked password or secret token input. */
        Password,
        /** Email address input hint. */
        Email,
        /** URL input hint. */
        Url,
        /** Multi-line text area (e.g. cookies or JSON blocks). */
        Multiline,
    }
}

/**
 * Serializable description of an authentication flow declared inside
 * [dev.brahmkshatriya.echo.dsl.AuthFeatureScope].
 */
@Serializable
public sealed interface AuthMethodSpec {
    /** Unique identifier for this authentication method within the extension. */
    public val id: String
    /** User-visible button label shown on Echo's login chooser (for example `"Sign in with Browser"`). */
    public val label: String

    /** Browser-based login flow backed by a [WebViewTask][dev.brahmkshatriya.echo.models.WebViewTask]. */
    @Serializable
    public data class WebLogin(
        override val id: String,
        override val label: String,
        public val task: WebViewTask,
    ) : AuthMethodSpec

    /** Native form login flow rendered from declarative [fields][dev.brahmkshatriya.echo.models.AuthMethodSpec.FormLogin.fields]. */
    @Serializable
    public data class FormLogin(
        override val id: String,
        override val label: String,
        public val fields: List<FormField>,
    ) : AuthMethodSpec

    /** OAuth 2.0 browser redirect flow managed by Echo (supporting PKCE). */
    @Serializable
    public data class OAuthLogin(
        override val id: String,
        override val label: String,
        public val authorizeUrl: String,
        public val redirectUri: String,
        public val clientId: String,
        public val scopes: List<String> = emptyList(),
        public val pkce: Boolean = true,
    ) : AuthMethodSpec

    /** Native Compose login screen registered via `NativeEchoScope.authUi`. */
    @Serializable
    public data class CustomUi(
        override val id: String,
        override val label: String,
    ) : AuthMethodSpec
}

/**
 * UI surface where a custom action registered via
 * [dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.custom] should appear.
 */
@Serializable
public enum class ActionTarget {
    /** Track row and track detail overflow menus. */
    Track,
    /** Album card and album detail overflow menus. */
    Album,
    /** Artist card and artist profile overflow menus. */
    Artist,
    /** Playlist card and playlist detail overflow menus. */
    Playlist,
    /** Radio card and radio detail overflow menus. */
    Radio,
    /** Category/genre/mood tile overflow menus ([ActionContext.category][dev.brahmkshatriya.echo.models.ActionContext.category] is populated). */
    Category,
    /** Feed header / section overflow menus ([ActionContext.feedRef][dev.brahmkshatriya.echo.models.ActionContext.feedRef] is populated). */
    Feed,
    /** Now-playing screen / player sheet overflow menu. */
    Player,
}

/**
 * Invocation context passed to a custom action handler when the user triggers it in Echo.
 *
 * @property target UI surface from which the action was invoked.
 * @property item Target [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] if invoked on a track, album, artist, playlist, radio, or player item.
 * @property category Target [StandardFeedItem.Category][dev.brahmkshatriya.echo.models.StandardFeedItem.Category] if invoked on a category tile.
 * @property feedRef Target [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] if invoked on a feed surface (or the backing feed of [category]).
 */
@Serializable
public data class ActionContext(
    public val target: ActionTarget,
    public val item: MediaItem? = null,
    public val category: StandardFeedItem.Category? = null,
    public val feedRef: FeedRef? = null,
) {
    /** Primary [Actionable][dev.brahmkshatriya.echo.models.Actionable] entity for this invocation ([item], [category], or [feedRef]). */
    public val actionable: Actionable?
        get() = item ?: category ?: feedRef
}

/**
 * Declaration of a custom extension action surfaced in context menus for [targets][dev.brahmkshatriya.echo.models.CustomActionSpec.targets].
 *
 * @property id Unique action ID within the extension.
 * @property label Menu item label displayed to the user.
 * @property targets Non-empty set of [ActionTarget][dev.brahmkshatriya.echo.models.ActionTarget] surfaces where the menu entry appears.
 * @property subtitle Optional short secondary description displayed beneath [label].
 */
@Serializable
public data class CustomActionSpec(
    public val id: String,
    public val label: String,
    public val targets: Set<ActionTarget>,
    public val subtitle: String? = null,
)

/**
 * Controls which tracks a `tracker { ... }` capability observes.
 *
 * @see dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.scope
 */
@Serializable
public enum class TrackerScope {
    /** Only observes playback events for tracks originating from this extension. */
    OwnExtension,

    /** Observes playback events for tracks played from any loaded Echo extension (e.g. scrobblers). */
    AllExtensions,
}

/**
 * Structured origin from which playback was started, forwarded to trackers via
 * [TrackPlaybackDetails.context][dev.brahmkshatriya.echo.models.TrackPlaybackDetails.context].
 */
@Serializable
public sealed interface PlaybackContext {
    /** Started from a [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] container (album, playlist, artist, or radio). */
    @Serializable
    public data class Media(public val item: MediaItem) : PlaybackContext

    /** Started from a dynamic feed ([FeedRef][dev.brahmkshatriya.echo.models.FeedRef]). */
    @Serializable
    public data class Feed(public val ref: FeedRef) : PlaybackContext

    /** Started from Search results (or empty search feed when [query] is blank). */
    @Serializable
    public data class Search(
        public val query: String,
        public val tab: Tab? = null,
    ) : PlaybackContext

    /** Started from the extension's Home feed, optionally within [tab]. */
    @Serializable
    public data class Home(public val tab: Tab? = null) : PlaybackContext

    /** Started from the extension's Library feed, optionally within [tab]. */
    @Serializable
    public data class Library(public val tab: Tab? = null) : PlaybackContext

    /** Started from a manual queue action (Play Next / Add to Queue). */
    @Serializable
    public data object Queue : PlaybackContext
}

/**
 * Playback progress snapshot forwarded to [dev.brahmkshatriya.echo.dsl.TrackerFeatureScope] hooks.
 *
 * @property extensionId Identifier of the extension currently providing playback.
 * @property track Currently playing [Track][dev.brahmkshatriya.echo.models.Track].
 * @property context Structured [PlaybackContext][dev.brahmkshatriya.echo.models.PlaybackContext] describing where playback originated, or `null` for standalone track plays.
 * @property positionMs Current playback position in milliseconds.
 * @property durationMs Known track duration in milliseconds, if available.
 */
@Serializable
public data class TrackPlaybackDetails(
    public val extensionId: String,
    public val track: Track,
    public val context: PlaybackContext? = null,
    public val positionMs: Long,
    public val durationMs: Long? = null,
)
