package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult

/**
 * DSL scope configuring an interactive browser sign-in flow inside `auth { webLogin(...) { ... } }`.
 *
 * ### Available inside `webLogin(...) { ... }`
 * - **Required:** [onComplete][dev.brahmkshatriya.echo.dsl.WebLoginScope.onComplete]: converts captured [WebViewResult][dev.brahmkshatriya.echo.models.WebViewResult] into an [AuthResult][dev.brahmkshatriya.echo.models.AuthResult]
 * - **Optional:** [profile][dev.brahmkshatriya.echo.dsl.WebLoginScope.profile] ([WebProfile][dev.brahmkshatriya.echo.models.WebProfile]), [stopUrlPattern][dev.brahmkshatriya.echo.dsl.WebLoginScope.stopUrlPattern], [captureCookieUrls][dev.brahmkshatriya.echo.dsl.WebLoginScope.captureCookieUrls], [headers][dev.brahmkshatriya.echo.dsl.WebLoginScope.headers],
 *   [userAgent][dev.brahmkshatriya.echo.dsl.WebLoginScope.userAgent], [userScripts][dev.brahmkshatriya.echo.dsl.WebLoginScope.userScripts], [evaluateJsOnStop][dev.brahmkshatriya.echo.dsl.WebLoginScope.evaluateJsOnStop], [awaitPostMessage][dev.brahmkshatriya.echo.dsl.WebLoginScope.awaitPostMessage]
 *
 * In Wasm extensions, requires Gradle `permissions { webView(...) }` covering `initialUrl` and [captureCookieUrls][dev.brahmkshatriya.echo.dsl.WebLoginScope.captureCookieUrls] (not applicable to native extensions).
 *
 * ```kotlin
 * webLogin("web", "Sign in", "https://example.com/signin") {
 *     profile = WebProfile.Persistent("example-session")
 *     stopUrlPattern = "^https://example\\.com/home"
 *     captureCookieUrls = listOf("https://example.com")
 *     onComplete { result ->
 *         val token = result.cookies.values.flatten()
 *             .firstOrNull { it.name == "sid" }?.value
 *             ?: throw EchoError.LoginRequired.asException()
 *         val me = api.fetchMe(token)
 *         val avatar = me.avatar?.toImageSource()
 *         val account = Account(me.id, me.name, avatar = avatar)
 *         AuthResult(account, secrets = mapOf("token" to token))
 *     }
 * }
 * ```
 *
 * @see AuthFeatureScope.webLogin
 * @see dev.brahmkshatriya.echo.models.WebViewTask
 */
@EchoDsl
public interface WebLoginScope {
    /** Optional initial HTTP headers passed when requesting `initialUrl`. */
    public var headers: Map<String, String>

    /** Optional custom `User-Agent` header string. */
    public var userAgent: String?

    /** Cookie/session storage profile (`Ephemeral` by default or `WebProfile.Persistent(...)`). */
    public var profile: WebProfile

    /** Optional URL regex (full or substring match) that stops the login WebView automatically when navigated to. */
    public var stopUrlPattern: String?

    /** Additional URLs whose cookies are captured in [WebViewResult.cookies][dev.brahmkshatriya.echo.models.WebViewResult.cookies] (cookies for `finalUrl` are also captured automatically; in Wasm extensions, each URL must be permitted by `permissions { webView(...) }`). */
    public var captureCookieUrls: List<String>

    /** JavaScript snippets injected at document-end into pages loaded during the login WebView session. */
    public var userScripts: List<String>

    /** Optional JavaScript expression evaluated when the WebView finishes (after [stopUrlPattern][dev.brahmkshatriya.echo.dsl.WebLoginScope.stopUrlPattern] matches, a message arrives via `window.webviewKmp.postMessage(...)` when [awaitPostMessage][dev.brahmkshatriya.echo.dsl.WebLoginScope.awaitPostMessage] is `true`, or the initial page finishes loading); its JSON-encoded result is placed in [WebViewResult.jsResult][dev.brahmkshatriya.echo.models.WebViewResult.jsResult]. */
    public var evaluateJsOnStop: String?

    /** When `true` and [stopUrlPattern][dev.brahmkshatriya.echo.dsl.WebLoginScope.stopUrlPattern] is unset, waits for the first page `window.webviewKmp.postMessage(payload)` call before finishing and returning [WebViewResult.messages][dev.brahmkshatriya.echo.models.WebViewResult.messages]. */
    public var awaitPostMessage: Boolean

    /**
     * **Required.** Registers the callback converting [WebViewResult][dev.brahmkshatriya.echo.models.WebViewResult] (captured cookies/URL/JS
     * result) into an [AuthResult][dev.brahmkshatriya.echo.models.AuthResult].
     *
     * @param handler Suspending callback returning the signed-in [AuthResult][dev.brahmkshatriya.echo.models.AuthResult] (throw an [EchoError][dev.brahmkshatriya.echo.models.EchoError]
     * via [EchoError.asException][dev.brahmkshatriya.echo.models.asException] on failure, e.g. `throw EchoError.LoginRequired.asException()`).
     */
    public fun onComplete(handler: suspend (WebViewResult) -> AuthResult)
}

/**
 * DSL scope configuring a credential form login inside `auth { formLogin(...) { ... } }`.
 *
 * ### Available inside `formLogin(...) { ... }`
 * - **Required:** [onSubmit][dev.brahmkshatriya.echo.dsl.FormLoginScope.onSubmit]: authenticates submitted `Map<key, value>` and returns [AuthResult][dev.brahmkshatriya.echo.models.AuthResult]
 * - **Fields:** [field][dev.brahmkshatriya.echo.dsl.FormLoginScope.field] (helper) or [fields][dev.brahmkshatriya.echo.dsl.FormLoginScope.fields] (`List<FormField>`, supporting [Text][dev.brahmkshatriya.echo.models.FormField.FieldType.Text],
 *   [Password][dev.brahmkshatriya.echo.models.FormField.FieldType.Password], [Email][dev.brahmkshatriya.echo.models.FormField.FieldType.Email],
 *   [Url][dev.brahmkshatriya.echo.models.FormField.FieldType.Url], [Multiline][dev.brahmkshatriya.echo.models.FormField.FieldType.Multiline])
 *
 * ```kotlin
 * formLogin("api_key", "Sign in with API Key") {
 *     field("server", "Server URL", FormField.FieldType.Url)
 *     field("key", "API Key", FormField.FieldType.Password)
 *     onSubmit { values ->
 *         val server = values.getValue("server").trimEnd('/')
 *         val key = values.getValue("key")
 *         val user = api.verify(server, key)
 *         val account = Account(user.id, user.name)
 *         AuthResult(account, secrets = mapOf("key" to key))
 *     }
 * }
 * ```
 *
 * @see AuthFeatureScope.formLogin
 * @see dev.brahmkshatriya.echo.models.FormField
 */
@EchoDsl
public interface FormLoginScope {
    /**
     * Input fields rendered in the sign-in dialog (may be built with [field][dev.brahmkshatriya.echo.dsl.FormLoginScope.field] or assigned directly).
     * Assigning `fields = listOf(...)` replaces any fields previously added via [field][dev.brahmkshatriya.echo.dsl.FormLoginScope.field].
     */
    public var fields: List<FormField>

    /**
     * Appends an input field to [fields][dev.brahmkshatriya.echo.dsl.FormLoginScope.fields].
     *
     * @param key Key used in the submitted form value map passed to [onSubmit][dev.brahmkshatriya.echo.dsl.FormLoginScope.onSubmit].
     * @param label User-visible field label.
     * @param type Input presentation mode ([FormField.FieldType][dev.brahmkshatriya.echo.models.FormField.FieldType]).
     * @param required Whether non-empty input is required.
     * @param hint Optional placeholder text.
     * @param default Optional pre-populated value.
     */
    public fun field(
        key: String,
        label: String,
        type: FormField.FieldType = FormField.FieldType.Text,
        required: Boolean = true,
        hint: String? = null,
        default: String = "",
    )

    /**
     * **Required.** Registers the form submission callback receiving `Map<key, submittedValue>`.
     *
     * @param handler Suspending callback authenticating the user and returning [AuthResult][dev.brahmkshatriya.echo.models.AuthResult].
     */
    public fun onSubmit(handler: suspend (Map<String, String>) -> AuthResult)
}

/**
 * DSL scope configuring an OAuth 2.0 redirect sign-in inside `auth { oauthLogin(...) { ... } }`.
 *
 * ### Available inside `oauthLogin(...) { ... }`
 * - **Required:** [onCallback][dev.brahmkshatriya.echo.dsl.OAuthLoginScope.onCallback]: exchanges the returned authorization `code` for an [AuthResult][dev.brahmkshatriya.echo.models.AuthResult]
 * - **Optional:** [scopes][dev.brahmkshatriya.echo.dsl.OAuthLoginScope.scopes], [pkce][dev.brahmkshatriya.echo.dsl.OAuthLoginScope.pkce] (`true` by default)
 *
 * ```kotlin
 * oauthLogin(
 *     id = "oauth",
 *     label = "Sign in with OAuth",
 *     authorizeUrl = "https://auth.example.com/authorize",
 *     redirectUri = "echo://auth/example",
 *     clientId = "echo-client",
 * ) {
 *     scopes = listOf("library:read")
 *     onCallback { _, code ->
 *         val authCode = code ?: throw EchoError.LoginRequired.asException()
 *         val session = api.exchangeCode(authCode)
 *         val account = Account(session.userId, session.name)
 *         AuthResult(account, secrets = mapOf("token" to session.token))
 *     }
 * }
 * ```
 *
 * @see AuthFeatureScope.oauthLogin
 */
@EchoDsl
public interface OAuthLoginScope {
    /** Requested OAuth scope strings. */
    public var scopes: List<String>

    /** Whether to append PKCE (`code_challenge`) parameters automatically (`true` by default). */
    public var pkce: Boolean

    /**
     * **Required.** Registers the callback receiving the redirected `callbackUrl` and extracted
     * authorization `code`.
     *
     * @param handler Suspending callback exchanging `code` for tokens and returning [AuthResult][dev.brahmkshatriya.echo.models.AuthResult].
     */
    public fun onCallback(handler: suspend (callbackUrl: String, code: String?) -> AuthResult)
}

/**
 * Capability configuration DSL for user authentication and active-account lifecycle (`auth { ... }`).
 *
 * ### Available inside `auth { ... }`
 * - **Sign-in methods** (register one or more to advertise [Capability.Auth][dev.brahmkshatriya.echo.models.Capability.Auth]):
 *   - [webLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.webLogin]: interactive browser/WebView login ([WebLoginScope][dev.brahmkshatriya.echo.dsl.WebLoginScope])
 *   - [formLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.formLogin]: native credential/token input form ([FormLoginScope][dev.brahmkshatriya.echo.dsl.FormLoginScope])
 *   - [oauthLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.oauthLogin]: OAuth 2.0 / PKCE browser redirect flow ([OAuthLoginScope][dev.brahmkshatriya.echo.dsl.OAuthLoginScope])
 * - **Optional lifecycle:**
 *   - [onAccountChanged][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.onAccountChanged]: called on startup, sign-in, account switch, and sign-out (`null`)
 *
 * Persist tokens that your extension needs to read back via [EchoScope.credentials][dev.brahmkshatriya.echo.dsl.EchoScope.credentials]
 * (`credentials.put(...)` / `credentials.bindHttpHeader(...)`) inside your login callback; never
 * store secrets in [Account.extras][dev.brahmkshatriya.echo.models.Account.extras]. Note that [AuthResult.secrets][dev.brahmkshatriya.echo.models.AuthResult.secrets] is stored in a separate
 * host-managed per-account vault and is not automatically mirrored into [EchoScope.credentials][dev.brahmkshatriya.echo.dsl.EchoScope.credentials].
 *
 * Repeated `auth { ... }` blocks merge (`onAccountChanged` listeners accumulate; duplicate login
 * method IDs overwrite earlier entries). An empty `auth { }` or `onAccountChanged`-only block is
 * valid and does not advertise [Capability.Auth][dev.brahmkshatriya.echo.models.Capability.Auth].
 *
 * ```kotlin
 * auth {
 *     onAccountChanged { account ->
 *         if (account == null) {
 *             credentials.remove("token")
 *             return@onAccountChanged
 *         }
 *         val token = credentials.get("token") ?: return@onAccountChanged
 *         credentials.bindHttpHeader(
 *             name = "auth",
 *             headerName = "Authorization",
 *             headerValue = "Bearer $token",
 *             allowedHosts = listOf("api.example.com"),
 *         )
 *     }
 *     formLogin("token", "API Token") {
 *         field("token", "Access Token", FormField.FieldType.Password)
 *         onSubmit { values ->
 *             val token = values.getValue("token")
 *             credentials.put("token", token)
 *             val account = Account(id = "u-1", name = "Signed-in User")
 *             AuthResult(account)
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.auth
 * @see dev.brahmkshatriya.echo.models.AuthResult
 */
@EchoDsl
public interface AuthFeatureScope {
    /**
     * Registers a listener notified on startup when a persisted account is active, and whenever the
     * user signs in, switches accounts, or signs out (`account == null` when signed out).
     *
     * @param listener Suspending callback receiving the newly active [Account][dev.brahmkshatriya.echo.models.Account], or `null` when signed out.
     */
    public fun onAccountChanged(listener: suspend (Account?) -> Unit)

    /**
     * Declares an interactive WebView-based sign-in method ([AuthMethodSpec.WebLogin][dev.brahmkshatriya.echo.models.AuthMethodSpec.WebLogin]).
     *
     * - **Required inside:** [onComplete][dev.brahmkshatriya.echo.dsl.WebLoginScope.onComplete]
     * - **Optional inside:** [profile][dev.brahmkshatriya.echo.dsl.WebLoginScope.profile], [stopUrlPattern][dev.brahmkshatriya.echo.dsl.WebLoginScope.stopUrlPattern],
     *   [captureCookieUrls][dev.brahmkshatriya.echo.dsl.WebLoginScope.captureCookieUrls], [headers][dev.brahmkshatriya.echo.dsl.WebLoginScope.headers],
     *   [userAgent][dev.brahmkshatriya.echo.dsl.WebLoginScope.userAgent], [userScripts][dev.brahmkshatriya.echo.dsl.WebLoginScope.userScripts],
     *   [evaluateJsOnStop][dev.brahmkshatriya.echo.dsl.WebLoginScope.evaluateJsOnStop], [awaitPostMessage][dev.brahmkshatriya.echo.dsl.WebLoginScope.awaitPostMessage]
     *
     * ```kotlin
     * webLogin("web", "Sign in", "https://example.com/login") {
     *     stopUrlPattern = "^https://example\\.com/home"
     *     captureCookieUrls = listOf("https://example.com")
     *     onComplete { result ->
     *         val sid = result.cookies.values.flatten()
     *             .firstOrNull { it.name == "sid" }?.value
     *             ?: throw EchoError.LoginRequired.asException()
     *         AuthResult(Account("u-1", "User"), mapOf("sid" to sid))
     *     }
     * }
     * ```
     *
     * @param id Unique authentication method ID.
     * @param label Button label shown in Echo's login chooser.
     * @param initialUrl Starting login page URL loaded inside the host WebView.
     * @param block Configuration block executed on [WebLoginScope][dev.brahmkshatriya.echo.dsl.WebLoginScope].
     */
    public fun webLogin(
        id: String,
        label: String,
        initialUrl: String,
        block: WebLoginScope.() -> Unit,
    )

    /**
     * Declares a declarative form-based sign-in method ([AuthMethodSpec.FormLogin][dev.brahmkshatriya.echo.models.AuthMethodSpec.FormLogin]).
     *
     * - **Required inside:** [onSubmit][dev.brahmkshatriya.echo.dsl.FormLoginScope.onSubmit]
     * - **Fields:** [field][dev.brahmkshatriya.echo.dsl.FormLoginScope.field] / [fields][dev.brahmkshatriya.echo.dsl.FormLoginScope.fields]
     *
     * ```kotlin
     * formLogin("token", "API Token") {
     *     field("token", "Access Token", FormField.FieldType.Password)
     *     onSubmit { values ->
     *         val token = values.getValue("token")
     *         AuthResult(Account("u-1", "User"), mapOf("token" to token))
     *     }
     * }
     * ```
     *
     * @param id Unique authentication method ID.
     * @param label Button label shown in Echo's login chooser.
     * @param block Configuration block executed on [FormLoginScope][dev.brahmkshatriya.echo.dsl.FormLoginScope].
     */
    public fun formLogin(
        id: String,
        label: String,
        block: FormLoginScope.() -> Unit,
    )

    /**
     * Declares an OAuth 2.0 redirect sign-in method ([AuthMethodSpec.OAuthLogin][dev.brahmkshatriya.echo.models.AuthMethodSpec.OAuthLogin]).
     *
     * - **Required inside:** [onCallback][dev.brahmkshatriya.echo.dsl.OAuthLoginScope.onCallback]
     * - **Optional inside:** [scopes][dev.brahmkshatriya.echo.dsl.OAuthLoginScope.scopes], [pkce][dev.brahmkshatriya.echo.dsl.OAuthLoginScope.pkce]
     *
     * ```kotlin
     * oauthLogin("oauth", "OAuth", authUrl, redirectUri, clientId) {
     *     scopes = listOf("read")
     *     onCallback { _, code ->
     *         val authCode = code ?: throw EchoError.LoginRequired.asException()
     *         val token = exchangeOAuthCode(authCode)
     *         AuthResult(Account("u-1", "User"), mapOf("token" to token))
     *     }
     * }
     * ```
     *
     * @param id Unique authentication method ID.
     * @param label Button label shown in Echo's login chooser.
     * @param authorizeUrl OAuth 2.0 authorization endpoint URL.
     * @param redirectUri Redirect/callback URI registered with the OAuth provider.
     * @param clientId OAuth client identifier.
     * @param block Configuration block executed on [OAuthLoginScope][dev.brahmkshatriya.echo.dsl.OAuthLoginScope].
     */
    public fun oauthLogin(
        id: String,
        label: String,
        authorizeUrl: String,
        redirectUri: String,
        clientId: String,
        block: OAuthLoginScope.() -> Unit,
    )
}
