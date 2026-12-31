package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult

/**
 * DSL scope configuring an interactive browser sign-in flow inside `auth { webLogin(...) { ... } }`.
 *
 * - **Required:** [onComplete] (maps [WebViewResult] to [AuthResult])
 * - **Optional:** [profile], [stopUrlPattern], [captureCookieUrls], [headers], [userAgent],
 *   [userScripts], [evaluateJsOnStop], [awaitPostMessage]
 *
 * Requires Gradle `permissions { webView(...) }` covering `initialUrl` and [captureCookieUrls].
 *
 * ```kotlin
 * webLogin("web", "Sign in", "https://example.com/signin") {
 *     profile = WebProfile.Persistent("example-session")
 *     stopUrlPattern = "^https://example\\.com/home"
 *     captureCookieUrls = listOf("https://example.com")
 *     onComplete { result ->
 *         val sid = result.cookies.values.flatten()
 *             .firstOrNull { it.name == "sid" }?.value
 *             ?: throw EchoError.LoginRequired.asException()
 *         AuthResult(Account("u-1", "User"), secrets = mapOf("sid" to sid))
 *     }
 * }
 * ```
 *
 * @see AuthFeatureScope.webLogin
 * @see dev.brahmkshatriya.echo.models.WebViewTask
 * @see WebViewResult
 */
@EchoDsl
public interface WebLoginScope : EchoServices {
    /** Optional initial HTTP headers sent when requesting `initialUrl`. */
    public var headers: Map<String, String>

    /** Optional custom `User-Agent` header string. */
    public var userAgent: String?

    /** Cookie/session storage profile ([WebProfile.Ephemeral] by default, or [WebProfile.Persistent]). */
    public var profile: WebProfile

    /** Optional URL regex (full or substring match) completing the login WebView automatically. */
    public var stopUrlPattern: String?

    /** Additional URLs whose cookies are captured in [WebViewResult.cookies] (each must match `permissions { webView(...) }`). */
    public var captureCookieUrls: List<String>

    /** JavaScript snippets injected at document-end into loaded pages. */
    public var userScripts: List<String>

    /** Optional JavaScript expression evaluated when the WebView stops; JSON-encoded into [WebViewResult.jsResult]. */
    public var evaluateJsOnStop: String?

    /** When `true` and [stopUrlPattern] is unset, waits for `window.webviewKmp.postMessage(payload)`. */
    public var awaitPostMessage: Boolean

    /**
     * **Required.** Converts captured [WebViewResult] into an [AuthResult] (throw
     * [EchoError.LoginRequired][dev.brahmkshatriya.echo.models.EchoError.LoginRequired] via `asException()` on failure).
     */
    public fun onComplete(handler: suspend (WebViewResult) -> AuthResult)
}

/**
 * DSL scope configuring a native credential form inside `auth { formLogin(...) { ... } }`.
 *
 * - **Required:** [onSubmit] (authenticates submitted `Map<key, value>` and returns [AuthResult])
 * - **Fields:** [field] or [fields] (`List<FormField>`)
 *
 * ```kotlin
 * formLogin("api_key", "Sign in with API Key") {
 *     field("server", "Server URL", FormField.FieldType.Url)
 *     field("key", "API Key", FormField.FieldType.Password, hint = "Paste key")
 *     onSubmit { values ->
 *         val server = values.getValue("server").trimEnd('/')
 *         val key = values.getValue("key")
 *         val account = Account("u-1", "User", subtitle = server)
 *         AuthResult(account, secrets = mapOf("server" to server, "key" to key))
 *     }
 * }
 * ```
 *
 * @see AuthFeatureScope.formLogin
 * @see FormField
 * @see AuthResult
 */
@EchoDsl
public interface FormLoginScope : EchoServices {
    /** Input fields rendered in the dialog (assigning replaces any fields added via [field]). */
    public var fields: List<FormField>

    /** Appends an input [FormField] to [fields]. */
    public fun field(
        key: String,
        label: String,
        type: FormField.FieldType = FormField.FieldType.Text,
        required: Boolean = true,
        hint: String? = null,
        default: String = "",
    )

    /** **Required.** Authenticates submitted `Map<key, value>` and returns an [AuthResult]. */
    public fun onSubmit(handler: suspend (Map<String, String>) -> AuthResult)
}

/**
 * DSL scope configuring a named step inside `auth { customLogin(...) { step(id) { ... } } }`.
 *
 * @see CustomLoginScope.step
 */
@EchoDsl
public interface CustomLoginStepScope : EchoServices {
    /** **Required.** Builds the declarative UI tree for this named sign-in step. */
    public fun render(block: suspend EchoUiRenderScope.() -> Unit)

    /** Handles actions within this step, receiving current `textField(...)` values in `values`. */
    public fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    )
}

/**
 * DSL scope configuring a declarative Material3 sign-in UI inside `auth { customLogin(...) { ... } }`.
 *
 * Use for 2FA/OTP prompts, device-code flows, or multi-step server discovery. Finish sign-in via
 * [accounts][EchoServices.accounts] (`accounts.upsert(..., select = true)`) and `EchoUiActionResponse(close = true)`.
 * Navigate between steps with `EchoUiActionResponse(navigateTo = EchoUiSurfaceId.auth(methodId, "otp"))`
 * or declare structured steps via [step].
 *
 * - **Required:** [render]
 * - **Optional:** [onAction] (3-arg or step-aware 4-arg), [step]
 *
 * ```kotlin
 * customLogin("device", "Sign in with Code") {
 *     render {
 *         text("Enter the 6-digit code from example.com/activate")
 *         textField("otp", "2FA Code", hint = "123456")
 *         button("Verify", actionId = "verify", style = UiButtonStyle.Filled, fillWidth = true)
 *     }
 *     onAction { actionId, _, values ->
 *         if (actionId == "verify") {
 *             val code = values["otp"].orEmpty()
 *             accounts.upsert(
 *                 account = Account("u-1", "User"),
 *                 secrets = mapOf("token" to code),
 *                 replaceSecrets = true,
 *                 select = true,
 *             )
 *             return@onAction EchoUiActionResponse(message = "Signed in", close = true)
 *         }
 *         EchoUiActionResponse(refresh = true)
 *     }
 * }
 * ```
 *
 * @see AuthFeatureScope.customLogin
 * @see CustomLoginStepScope
 * @see EchoUiRenderScope
 * @see EchoAccounts
 */
@EchoDsl
public interface CustomLoginScope : EchoServices {
    /**
     * **Required.** Builds the declarative UI tree for this login flow (re-invoked on
     * `refresh = true`, step navigation, or [ExtensionEvent.UiInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.UiInvalidated]).
     */
    public fun render(block: suspend EchoUiRenderScope.() -> Unit)

    /** Handles actions within this login UI, receiving current `textField(...)` values in `values`. */
    public fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    )

    /** Step-aware overload receiving active `step` (`null` on the root surface) alongside `actionId`, `payload`, and `values`. */
    public fun onAction(
        handler: suspend (step: String?, actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    )

    /** Declares a named step addressed via [EchoUiSurfaceId.auth][dev.brahmkshatriya.echo.models.EchoUiSurfaceId.auth]`(methodId, id)`. */
    public fun step(id: String, block: CustomLoginStepScope.() -> Unit)
}

/**
 * Capability DSL for user authentication and active-account lifecycle ([EchoScope.auth]).
 *
 * - **Sign-in methods** (registering one or more advertises [Capability.Auth][dev.brahmkshatriya.echo.models.Capability.Auth]):
 *   [webLogin] ([WebLoginScope]), [formLogin] ([FormLoginScope]), [customLogin] ([CustomLoginScope])
 * - **Lifecycle:** [onAccountChanged] (called on startup, sign-in, account switch, and sign-out)
 *
 * Return credentials in [AuthResult.secrets] (never [Account.extras]); Echo encrypts them per
 * account in the OS keystore, delivers them to [onAccountChanged], exposes mid-session updates via
 * [accounts][EchoServices.accounts], and deletes them on sign-out. Repeated `auth { ... }` blocks merge.
 *
 * ```kotlin
 * var activeToken: String? = null
 * auth {
 *     onAccountChanged { account, secrets ->
 *         activeToken = if (account == null) null else secrets["token"]
 *     }
 *     formLogin("token", "API Token") {
 *         field("token", "Access Token", FormField.FieldType.Password)
 *         onSubmit { values ->
 *             val token = values.getValue("token")
 *             AuthResult(Account("u-1", "Signed-in User"), secrets = mapOf("token" to token))
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.auth
 * @see WebLoginScope
 * @see FormLoginScope
 * @see CustomLoginScope
 * @see AuthResult
 * @see EchoAccounts
 */
@EchoDsl
public interface AuthFeatureScope : EchoServices {
    /**
     * Notified on startup when a persisted account is active, and on every sign-in, account switch,
     * or sign-out (`account == null`, `secrets == emptyMap()`). See [AuthFeatureScope].
     */
    public fun onAccountChanged(listener: suspend (account: Account?, secrets: Map<String, String>) -> Unit)

    /** Declares an interactive WebView sign-in method ([WebLoginScope]). See [WebLoginScope] for an example. */
    public fun webLogin(
        id: String,
        label: String,
        initialUrl: String,
        block: WebLoginScope.() -> Unit,
    )

    /** Declares a native form sign-in method ([FormLoginScope]). See [FormLoginScope] for an example. */
    public fun formLogin(
        id: String,
        label: String,
        block: FormLoginScope.() -> Unit,
    )

    /** Declares a declarative Material3 sign-in UI flow ([CustomLoginScope]). See [CustomLoginScope] for an example. */
    public fun customLogin(
        id: String,
        label: String,
        block: CustomLoginScope.() -> Unit,
    )
}
