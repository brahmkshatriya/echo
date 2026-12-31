package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.outlinedGroupItemShape
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.FormField
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_language
import echo.client.generated.resources.ic_login
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

internal val LocalExtensionAuthController = staticCompositionLocalOf<ExtensionAuthController?> { null }

internal data class ActiveFormLogin(
    val extensionId: String,
    val method: AuthMethodSpec.FormLogin,
)

internal class ExtensionAuthController(
    private val extensionComponent: ExtensionComponent,
    private val scope: CoroutineScope,
    private val showMessage: (String) -> Unit,
    private val hasActiveCustomAuth: () -> Boolean = { false },
    private val onOpenCustomAuth: (extensionId: String, method: AuthMethodSpec.Custom) -> Unit = { _, _ -> },
) {
    var authChooserExtensionId by mutableStateOf<String?>(null)
        private set
    var activeFormLogin by mutableStateOf<ActiveFormLogin?>(null)
        private set
    var authenticatingExtensionId by mutableStateOf<String?>(null)
        private set
    var isSigningOut by mutableStateOf(false)
        private set
    var authError by mutableStateOf<String?>(null)
        private set

    fun isAuthenticating(extensionId: String): Boolean =
        authenticatingExtensionId == extensionId

    fun showAuthMessage(message: String) {
        showMessage(message)
    }

    fun openLogin(extensionId: String) {
        if (authenticatingExtensionId != null || hasActiveCustomAuth()) return
        val extension = extensionComponent.get(extensionId)
        if (extension == null || !extension.enabled || !extension.isLoaded) {
            showMessage("Extension is not loaded")
            return
        }
        val methods = extension.authMethods
        when (methods.size) {
            0 -> showMessage("No sign-in methods available")
            1 -> startAuthMethod(extensionId, methods.first())
            else -> {
                authError = null
                activeFormLogin = null
                authChooserExtensionId = extensionId
            }
        }
    }

    fun signOutAndOpenLogin(extensionId: String, accountId: String) {
        if (isSigningOut || authenticatingExtensionId != null || hasActiveCustomAuth()) return
        isSigningOut = true
        scope.launch {
            try {
                extensionComponent.signOutAccount(extensionId, accountId)
                    .onSuccess { openLogin(extensionId) }
                    .onFailure { showMessage(it.message ?: "Failed to sign out") }
            } finally {
                isSigningOut = false
            }
        }
    }

    fun startAuthMethod(extensionId: String, method: AuthMethodSpec) {
        if (authenticatingExtensionId != null || hasActiveCustomAuth()) return
        authError = null
        authChooserExtensionId = null
        activeFormLogin = null
        when (method) {
            is AuthMethodSpec.FormLogin -> {
                activeFormLogin = ActiveFormLogin(extensionId, method)
            }
            is AuthMethodSpec.WebLogin -> startWebLogin(extensionId, method)
            is AuthMethodSpec.Custom -> {
                onOpenCustomAuth(extensionId, method)
            }
        }
    }

    private fun startWebLogin(extensionId: String, method: AuthMethodSpec.WebLogin) {
        if (authenticatingExtensionId != null) return
        authenticatingExtensionId = extensionId
        scope.launch {
            try {
                extensionComponent.completeWebLogin(extensionId, method)
                    .onSuccess { showMessage("Signed in") }
                    .onFailure { showMessage(it.message ?: "Sign-in cancelled or failed") }
            } finally {
                authenticatingExtensionId = null
            }
        }
    }

    fun submitFormLogin(values: Map<String, String>) {
        val active = activeFormLogin ?: return
        if (authenticatingExtensionId != null) return
        authenticatingExtensionId = active.extensionId
        authError = null
        scope.launch {
            try {
                extensionComponent.submitFormLogin(active.extensionId, active.method.id, values)
                    .onSuccess {
                        activeFormLogin = null
                        showMessage("Signed in")
                    }
                    .onFailure { authError = it.message ?: "Sign-in failed" }
            } finally {
                authenticatingExtensionId = null
            }
        }
    }

    fun dismissChooser() {
        authChooserExtensionId = null
    }

    fun dismissFormLogin() {
        if (authenticatingExtensionId != null) return
        activeFormLogin = null
        authError = null
    }

    fun forceDismissFormLogin() {
        activeFormLogin = null
        authError = null
    }

    fun setCustomAuthBusy(extensionId: String, busy: Boolean) {
        if (busy) {
            authenticatingExtensionId = extensionId
        } else if (authenticatingExtensionId == extensionId) {
            authenticatingExtensionId = null
        }
    }
}

@Composable
internal fun ExtensionAuthModalHost(
    controller: ExtensionAuthController,
    extensionComponent: ExtensionComponent,
) {
    LaunchedEffect(extensionComponent, controller) {
        extensionComponent.loginRequests.collect { extensionId ->
            controller.openLogin(extensionId)
        }
    }

    controller.authChooserExtensionId?.let { extensionId ->
        val extension = extensionComponent.get(extensionId)
        val supportedMethods = extension?.authMethods.orEmpty()
        if (extension != null && extension.enabled && extension.isLoaded && supportedMethods.isNotEmpty()) {
            AuthMethodChooserSheet(
                extensionName = extension.name,
                methods = supportedMethods,
                onDismiss = controller::dismissChooser,
                onSelect = { method -> controller.startAuthMethod(extensionId, method) },
            )
        } else {
            LaunchedEffect(extensionId, extension?.enabled, extension?.state, supportedMethods.size) {
                controller.dismissChooser()
            }
        }
    }

    controller.activeFormLogin?.let { active ->
        val targetExtension = extensionComponent.get(active.extensionId)
        if (targetExtension != null && targetExtension.enabled && targetExtension.isLoaded) {
            FormLoginDialog(
                extensionId = active.extensionId,
                method = active.method,
                isSubmitting = controller.isAuthenticating(active.extensionId),
                errorMessage = controller.authError,
                onDismiss = controller::dismissFormLogin,
                onSubmit = controller::submitFormLogin,
            )
        } else {
            LaunchedEffect(active.extensionId, targetExtension?.enabled, targetExtension?.state) {
                controller.forceDismissFormLogin()
            }
        }
    }
}

@Composable
private fun AuthMethodChooserSheet(
    extensionName: String,
    methods: List<AuthMethodSpec>,
    onDismiss: () -> Unit,
    onSelect: (AuthMethodSpec) -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    var closing by remember(extensionName) { mutableStateOf(false) }
    val dismiss = rememberSafeEchoSheetDismiss(sheetState, onDismiss)

    val selectMethod: (AuthMethodSpec) -> Unit = { method ->
        if (!closing) {
            closing = true
            scope.launch {
                try {
                    sheetState.hide()
                } finally {
                    onSelect(method)
                }
            }
        }
    }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            EchoSheetHeader(
                title = "Sign in to $extensionName",
                onDismiss = dismiss,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(MaterialGroupDefaults.CardGap),
            ) {
                methods.forEachIndexed { index, method ->
                    AuthMethodOptionRow(
                        method = method,
                        index = index,
                        count = methods.size,
                        onSelect = { selectMethod(method) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthMethodOptionRow(
    method: AuthMethodSpec,
    index: Int,
    count: Int,
    onSelect: () -> Unit,
) {
    val [icon, subtitle] = when (method) {
        is AuthMethodSpec.WebLogin -> Res.drawable.ic_language to "Sign in with embedded browser"
        is AuthMethodSpec.FormLogin -> Res.drawable.ic_login to "Enter credentials or token"
        is AuthMethodSpec.Custom -> Res.drawable.ic_extension to "Interactive extension sign-in"
    }
    Surface(
        onClick = onSelect,
        shape = outlinedGroupItemShape(index, count),
        color = colorScheme.surfaceContainerHigh,
        contentColor = colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(Circle.toShape())
                    .background(colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(21.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = method.label,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                painter = painterResource(Res.drawable.ic_chevron_right),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun FormLoginDialog(
    extensionId: String,
    method: AuthMethodSpec.FormLogin,
    isSubmitting: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSubmit: (Map<String, String>) -> Unit,
) {
    val uniqueFields = remember(extensionId, method.id, method.fields) {
        method.fields.distinctBy { it.key }
    }
    val fieldStates = remember(extensionId, method.id, uniqueFields) {
        uniqueFields.associate { it.key to TextFieldState(initialText = it.default) }
    }
    val revealedPasswords = remember(extensionId, method.id, uniqueFields) {
        mutableStateMapOf<String, Boolean>()
    }
    val canSubmit = !isSubmitting && uniqueFields.all { field ->
        !field.required || fieldStates[field.key]?.text?.isNotBlank() == true
    }

    EchoAlertDialog(
        title = method.label,
        onDismiss = onDismiss,
        dismissEnabled = !isSubmitting,
        scrollable = true,
    ) {
        uniqueFields.forEach { field ->
            val fieldState = fieldStates[field.key] ?: return@forEach
            val revealed = revealedPasswords[field.key] == true
            FormLoginField(
                field = field,
                state = fieldState,
                revealed = revealed,
                onToggleReveal = { revealedPasswords[field.key] = !revealed },
            )
        }
        errorMessage?.let { err ->
            Text(
                text = err,
                style = typography.bodySmall,
                color = colorScheme.error,
            )
        }
        FormLoginDialogActions(
            isSubmitting = isSubmitting,
            canSubmit = canSubmit,
            onDismiss = onDismiss,
            onConfirm = {
                onSubmit(fieldStates.mapValues { [_, st] -> st.text.toString() })
            },
        )
    }
}

@Composable
private fun FormLoginField(
    field: FormField,
    state: TextFieldState,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
) {
    if (field.type == FormField.FieldType.Password) {
        EchoSecretTextField(
            state = state,
            revealed = revealed,
            onToggleReveal = onToggleReveal,
            label = field.label,
            placeholder = field.hint,
        )
        return
    }
    OutlinedTextField(
        state = state,
        label = { Text(field.label) },
        placeholder = field.hint?.let { hint -> { Text(hint) } },
        lineLimits = if (field.type == FormField.FieldType.Multiline) {
            TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6)
        } else {
            TextFieldLineLimits.SingleLine
        },
        textStyle = typography.bodyLarge.copy(lineHeightStyle = EchoTextFieldLineHeightStyle),
        keyboardOptions = KeyboardOptions(
            keyboardType = when (field.type) {
                FormField.FieldType.Email -> KeyboardType.Email
                FormField.FieldType.Url -> KeyboardType.Uri
                else -> KeyboardType.Text
            },
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FormLoginDialogActions(
    isSubmitting: Boolean,
    canSubmit: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        TextButton(onClick = onDismiss, enabled = !isSubmitting) {
            Text("Cancel")
        }
        Button(
            onClick = onConfirm,
            enabled = canSubmit,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.buttonColors(
                disabledContainerColor = if (isSubmitting) {
                    colorScheme.primaryContainer
                } else {
                    colorScheme.onSurface.copy(alpha = 0.12f)
                },
                disabledContentColor = if (isSubmitting) {
                    colorScheme.onPrimaryContainer
                } else {
                    colorScheme.onSurface.copy(alpha = 0.38f)
                },
            ),
        ) {
            if (isSubmitting) {
                LoadingIndicator(
                    modifier = Modifier.size(20.dp),
                    color = LocalContentColor.current,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text("Sign in")
        }
    }
}
