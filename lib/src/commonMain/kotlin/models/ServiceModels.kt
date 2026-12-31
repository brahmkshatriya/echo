package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Cookie/storage isolation profile used when launching a [WebViewTask][dev.brahmkshatriya.echo.models.WebViewTask].
 */
@Serializable
public sealed interface WebProfile {
    /**
     * Isolated incognito session cleared once the task completes.
     *
     * Note: If the host WebView backend lacks profile isolation support, Echo falls back to the
     * shared default profile.
     */
    @Serializable
    public data object Ephemeral : WebProfile

    /**
     * Named persistent WebView profile preserved across tasks.
     *
     * Echo automatically scopes [name] per extension (`"ext:<extensionId>:<name>"`) so profiles
     * cannot collide across different extensions (when the backend supports isolated profiles).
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
 * [EchoWebView][dev.brahmkshatriya.echo.dsl.EchoWebView] or [AuthMethodSpec.WebLogin].
 *
 * [url], every URL in [captureCookieUrls], and (for `webView.run(...)`) the completed `finalUrl`
 * must match Gradle `permissions { webView(...) }` (otherwise [EchoError.Unauthorized] is thrown).
 * Hidden tasks (`interactive = false`) time out after 120 s. See [EchoWebView][dev.brahmkshatriya.echo.dsl.EchoWebView]
 * and [WebLoginScope][dev.brahmkshatriya.echo.dsl.WebLoginScope] for examples.
 *
 * @property url Initial URL opened inside the WebView.
 * @property headers Initial HTTP headers sent when loading [url].
 * @property userAgent Optional custom `User-Agent` string.
 * @property profile Cookie/storage isolation mode ([WebProfile.Ephemeral] by default).
 * @property interactive When `true` (default), shows the WebView UI; when `false`, runs hidden in the background.
 * @property stopUrlPattern Optional regex (full or substring match) tested against navigated URLs to complete automatically.
 * @property captureCookieUrls Additional URLs whose cookies are captured in [WebViewResult.cookies] (cookies for `finalUrl` are always captured).
 * @property userScripts JavaScript snippets injected at document-end into loaded pages.
 * @property evaluateJsOnStop Optional JavaScript expression evaluated once the task stops; JSON-encoded into [WebViewResult.jsResult].
 * @property awaitPostMessage When `true` and [stopUrlPattern] is unset, waits for `window.webviewKmp.postMessage(payload)`.
 * @see WebViewResult
 * @see dev.brahmkshatriya.echo.dsl.EchoWebView
 * @see dev.brahmkshatriya.echo.dsl.WebLoginScope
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
        public val searchBar: Boolean? = null,
    ) : SettingSchemaItem

    /** Multi-selection checklist ([Set]`<String>` matching selected [ChoiceOption.value][dev.brahmkshatriya.echo.models.ChoiceOption.value] entries). */
    @Serializable
    public data class MultiChoice(
        override val key: String,
        override val title: String,
        public val options: List<ChoiceOption>,
        public val default: Set<String> = emptySet(),
        override val summary: String? = null,
        public val searchBar: Boolean? = null,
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

    /** Declarative custom UI block embedded directly inside the settings screen (rendered via [EchoUiSurfaceId.setting]). */
    @Serializable
    public data class Custom(
        override val key: String,
        override val title: String = "",
        override val summary: String? = null,
    ) : SettingSchemaItem

    /** Navigable sub-page row opening a dedicated child settings screen containing [items][dev.brahmkshatriya.echo.models.SettingSchemaItem.Page.items]. */
    @Serializable
    public data class Page(
        override val key: String,
        override val title: String,
        override val summary: String? = null,
        public val items: List<SettingSchemaItem> = emptyList(),
        public val searchBar: Boolean = false,
    ) : SettingSchemaItem
}

/**
 * Signed-in user profile surfaced in Echo's account switcher and `onAccountChanged` callbacks.
 *
 * Never store passwords, refresh tokens, or session cookies in [extras][dev.brahmkshatriya.echo.models.Account.extras];
 * pass them in [AuthResult.secrets][dev.brahmkshatriya.echo.models.AuthResult.secrets] or manage them via
 * [EchoServices.accounts][dev.brahmkshatriya.echo.dsl.EchoServices.accounts].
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
 * Host-managed encrypted authentication material attached to an [AuthResult][dev.brahmkshatriya.echo.models.AuthResult]
 * and excluded from display-only [Account][dev.brahmkshatriya.echo.models.Account] models.
 *
 * Echo stores [AccountSecrets][dev.brahmkshatriya.echo.models.AccountSecrets] encrypted per account
 * in the platform keystore/keyring, delivers them to `auth { onAccountChanged { account, secrets -> ... } }`,
 * allows mid-session reads and updates via [dev.brahmkshatriya.echo.dsl.EchoServices.accounts],
 * and automatically deletes them when that account signs out.
 *
 * @property data Secret key-value pairs stored host-side for the signed-in account.
 */
@Serializable
public data class AccountSecrets(
    public val data: Map<String, String> = emptyMap(),
)

/**
 * Result returned by [WebLoginScope.onComplete][dev.brahmkshatriya.echo.dsl.WebLoginScope.onComplete]
 * and [FormLoginScope.onSubmit][dev.brahmkshatriya.echo.dsl.FormLoginScope.onSubmit].
 *
 * Returning multiple [accounts] populates Echo's account switcher; `accounts.firstOrNull()` becomes
 * active and receives `onAccountChanged`, and [secrets] is stored on each returned account. See
 * [AuthFeatureScope][dev.brahmkshatriya.echo.dsl.AuthFeatureScope] for an example.
 *
 * @property accounts Authenticated user profile(s) (`firstOrNull()` is activated).
 * @property secrets Host-managed encrypted secrets associated with the signed-in account(s).
 * @see dev.brahmkshatriya.echo.dsl.AuthFeatureScope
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
     * @param secrets Optional encrypted secret map tied to [account].
     */
    public constructor(
        account: Account,
        secrets: Map<String, String> = emptyMap(),
    ) : this(listOf(account), AccountSecrets(secrets))
}

/**
 * Single input field definition rendered inside [AuthMethodSpec.FormLogin].
 * Add via [FormLoginScope.field][dev.brahmkshatriya.echo.dsl.FormLoginScope.field] (see
 * [FormLoginScope][dev.brahmkshatriya.echo.dsl.FormLoginScope] for an example).
 *
 * @property key Map key passed to [FormLoginScope.onSubmit][dev.brahmkshatriya.echo.dsl.FormLoginScope.onSubmit].
 * @property label User-visible field label.
 * @property type Input presentation hint ([FieldType.Text] by default).
 * @property required Whether Echo requires non-empty input before enabling submission.
 * @property hint Optional placeholder hint shown when empty.
 * @property default Optional pre-filled default text.
 * @see dev.brahmkshatriya.echo.dsl.FormLoginScope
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

    /** Interactive declarative Material3 UI login flow registered via `auth { customLogin(...) { ... } }` (rendered via [EchoUiSurfaceId.auth]). */
    @Serializable
    public data class Custom(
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
 * @property category Target [FeedItem.Category][dev.brahmkshatriya.echo.models.FeedItem.Category] if invoked on a category tile.
 * @property feedRef Target [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] if invoked on a feed surface (or the backing feed of [category]).
 */
@Serializable
public data class ActionContext(
    public val target: ActionTarget,
    public val item: MediaItem? = null,
    public val category: FeedItem.Category? = null,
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
