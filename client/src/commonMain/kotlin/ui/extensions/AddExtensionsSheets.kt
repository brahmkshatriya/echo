package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.WasmRuntimeCompileStatus
import dev.brahmkshatriya.echo.app.extensions.rememberExtensionFilePicker
import dev.brahmkshatriya.echo.app.ui.BlockDesktopUnmountEffect
import dev.brahmkshatriya.echo.app.ui.SuppressAppActivityStatusEffect
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshDefaults
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.host.EchoResolvedExtensionCandidate
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_check
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_link
import echo.client.generated.resources.ic_upload_file
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.painterResource

private enum class AddExtensionsSheetStage {
    Input,
    Progress,
    Selection,
}

@Composable
internal fun AddExtensionsBottomSheet(
    controller: AddExtensionController,
) {
    val isBusy = controller.isBusy
    val latestIsBusy by rememberUpdatedState(isBusy)
    BlockDesktopUnmountEffect(blocked = isBusy)
    SuppressAppActivityStatusEffect(suppressed = isBusy)
    val selection = controller.pendingInstallSelection
    val stage = when {
        isBusy -> AddExtensionsSheetStage.Progress
        selection != null -> AddExtensionsSheetStage.Selection
        else -> AddExtensionsSheetStage.Input
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = { !latestIsBusy || it != SheetValue.Hidden },
    )
    val stageFadeSpec = motionScheme.fastEffectsSpec<Float>()
    val safeDismiss = rememberSafeEchoSheetDismiss(sheetState, controller::dismissAddFlow)
    val dismiss: () -> Unit = {
        if (!latestIsBusy) safeDismiss()
    }

    EchoModalBottomSheet(
        onDismissRequest = controller::dismissAddFlow,
        sheetState = sheetState,
        sheetGesturesEnabled = !isBusy,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !isBusy,
            shouldDismissOnClickOutside = !isBusy,
        ),
    ) {
        AnimatedContent(
            targetState = stage,
            transitionSpec = {
                (fadeIn(stageFadeSpec) togetherWith fadeOut(stageFadeSpec))
                    .using(SizeTransform(clip = false))
            },
            modifier = Modifier.fillMaxWidth(),
            label = "AddExtensionsSheetStage",
        ) { targetStage ->
            AddExtensionsStageContent(
                stage = targetStage,
                controller = controller,
                selection = selection,
                onDismiss = dismiss,
            )
        }
    }
}

@Composable
private fun AddExtensionsStageContent(
    stage: AddExtensionsSheetStage,
    controller: AddExtensionController,
    selection: PendingInstallSelection?,
    onDismiss: () -> Unit,
) {
    when (stage) {
        AddExtensionsSheetStage.Progress -> {
            val compileStatus = controller.extensionComponent.wasmRuntimeCompileStatus
            val compilingExtName = controller.extensionComponent.wasmCompilingExtensionName
            AddExtensionsProgressContent(
                title = controller.installProgressText ?: "Loading...",
                subtitle = controller.installProgressSubtitle,
                wasmCompileStatus = compileStatus,
                wasmCompilingExtensionName = compilingExtName,
            )
        }

        AddExtensionsSheetStage.Selection -> {
            if (selection != null) {
                AddExtensionsSelectionContent(
                    controller = controller,
                    selection = selection,
                    onDismiss = onDismiss,
                )
            }
        }

        AddExtensionsSheetStage.Input -> AddExtensionsInputContent(
            controller = controller,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun AddExtensionsProgressContent(
    title: String,
    subtitle: String?,
    wasmCompileStatus: WasmRuntimeCompileStatus,
    wasmCompilingExtensionName: String?,
) {
    val displayTitle = when (wasmCompileStatus) {
        WasmRuntimeCompileStatus.DownloadingRuntime -> "Downloading Wasm runtime…"
        WasmRuntimeCompileStatus.CompilingRuntime -> "Cold-compiling Wasm runtime…"
        WasmRuntimeCompileStatus.CompilingExtension -> {
            if (!wasmCompilingExtensionName.isNullOrBlank()) {
                "Compiling $wasmCompilingExtensionName…"
            } else {
                "Cold-compiling Wasm module…"
            }
        }
        WasmRuntimeCompileStatus.Idle,
        WasmRuntimeCompileStatus.Completed,
        -> title
    }
    val compileNote = when (wasmCompileStatus) {
        WasmRuntimeCompileStatus.DownloadingRuntime ->
            "Fetching the compatible Wasm runtime pack for this extension (saved locally for offline use)."
        WasmRuntimeCompileStatus.CompilingRuntime ->
            "First-time Wasm setup can take a moment. Future installs will be much faster."
        WasmRuntimeCompileStatus.CompilingExtension ->
            "Optimizing WebAssembly module for this device (first run only)."
        WasmRuntimeCompileStatus.Idle,
        WasmRuntimeCompileStatus.Completed,
        -> null
    }
    val displaySubtitle = when {
        wasmCompileStatus.isCompiling && !subtitle.isNullOrBlank() -> "$title · $subtitle"
        wasmCompileStatus.isCompiling -> title
        else -> subtitle
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 36.dp, bottom = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LoadingIndicator(
            modifier = Modifier.size(EchoPullToRefreshDefaults.IndicatorSize),
        )
        val titleFadeSpec = motionScheme.fastEffectsSpec<Float>()
        AnimatedContent(
            targetState = displayTitle,
            transitionSpec = { fadeIn(titleFadeSpec) togetherWith fadeOut(titleFadeSpec) },
            label = "AddExtensionsProgressTitle",
        ) { label ->
            Text(
                text = label,
                style = typography.titleLarge.copy(fontSize = 22.sp),
                color = colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 300.dp),
            )
        }
        if (!displaySubtitle.isNullOrBlank()) {
            Text(
                text = displaySubtitle,
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 300.dp),
            )
        }
        AnimatedVisibility(
            visible = compileNote != null,
            enter = fadeIn(titleFadeSpec) + expandVertically(motionScheme.defaultSpatialSpec()),
            exit = fadeOut(titleFadeSpec) + shrinkVertically(motionScheme.fastSpatialSpec()),
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.secondaryContainer.copy(alpha = 0.7f),
                contentColor = colorScheme.onSecondaryContainer,
            ) {
                Text(
                    text = compileNote.orEmpty(),
                    style = typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun AddExtensionsInputContent(
    controller: AddExtensionController,
    onDismiss: () -> Unit,
) {
    val inputState = controller.sourceInputState
    LaunchedEffect(inputState) {
        snapshotFlow { inputState.text.toString() }
            .drop(1)
            .collect { controller.clearInputError() }
    }
    val inputText = inputState.text
    val errorMessage = controller.addExtensionError
    val canSubmit = inputText.isNotBlank()
    val launchFilePicker = rememberExtensionFilePicker(onResult = controller::onFilesPicked)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp),
    ) {
        EchoSheetHeader(
            title = "Add Extensions",
            onDismiss = onDismiss,
            contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AddExtensionSourceField(
                inputState = inputState,
                hasInput = inputText.isNotEmpty(),
                errorMessage = errorMessage,
                canSubmit = canSubmit,
                onClear = controller::clearInput,
                onSubmit = controller::submitSource,
            )

            AddExtensionsInputActions(
                canSubmit = canSubmit,
                onPickFile = launchFilePicker,
                onSubmit = controller::submitSource,
            )
        }
    }
}

@Composable
private fun AddExtensionSourceField(
    inputState: TextFieldState,
    hasInput: Boolean,
    errorMessage: String?,
    canSubmit: Boolean,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
) {
    val clearButton: (@Composable () -> Unit)? = if (hasInput) {
        {
            IconButton(
                onClick = onClear,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close_small),
                    contentDescription = "Clear",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    } else {
        null
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            state = inputState,
            modifier = Modifier.fillMaxWidth(),
            lineLimits = TextFieldLineLimits.SingleLine,
            isError = errorMessage != null,
            shape = RoundedCornerShape(16.dp),
            textStyle = typography.bodyLarge.copy(lineHeightStyle = EchoTextFieldLineHeightStyle),
            placeholder = { Text("Link or shortcode") },
            trailingIcon = clearButton,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = { if (canSubmit) onSubmit() },
        )
        errorMessage?.let { err ->
            Text(
                text = err,
                style = typography.bodySmall,
                color = colorScheme.error,
            )
        }
    }
}

@Composable
private fun AddExtensionsInputActions(
    canSubmit: Boolean,
    onPickFile: () -> Unit,
    onSubmit: () -> Unit,
) {
    EchoTwoActionButtonGroup(
        height = 56.dp,
        primaryEnabled = canSubmit,
        onSecondaryClick = onPickFile,
        onPrimaryClick = onSubmit,
        secondaryContent = {
            Icon(painterResource(Res.drawable.ic_upload_file), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("File")
        },
        primaryContent = {
            Icon(painterResource(Res.drawable.ic_check), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Submit")
        },
    )
}

@Composable
private fun AddExtensionsSelectionContent(
    controller: AddExtensionController,
    selection: PendingInstallSelection,
    onDismiss: () -> Unit,
) {
    val errorMessage = controller.selectionError
    val selectedCount = selection.selectedKeys.size
    val totalCount = selection.items.size
    val allSelected = totalCount in 1..selectedCount
    val canConfirm = selectedCount > 0 || (selection.storeToSave != null && selection.saveStoreChecked)
    val confirmLabel = when {
        selectedCount == 0 && selection.storeToSave != null && selection.saveStoreChecked -> "Save store"
        selectedCount > 0 && selection.storeToSave != null && selection.saveStoreChecked ->
            "Save store & install ($selectedCount)"
        selectedCount > 0 -> "Install ($selectedCount)"
        else -> "Select extensions to install"
    }
    val listState = rememberLazyListState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 680.dp),
    ) {
        EchoSheetHeader(
            title = selection.title,
            subtitle = selection.subtitle,
            onDismiss = onDismiss,
            contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp),
        )

        SelectionCountBar(
            selectedCount = selectedCount,
            totalCount = totalCount,
            allSelected = allSelected,
            onToggleSelectAll = { controller.toggleSelectAll(!allSelected) },
        )

        CandidateSelectionList(
            controller = controller,
            selection = selection,
            listState = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
        )

        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.35f))

        val selectedHasNativeDriver = selection.items.any { item ->
            item.key in selection.selectedKeys && item.candidate.requiresNativeDriver
        }
        SelectionFooter(
            showSaveStore = selection.storeToSave != null,
            saveStoreChecked = selection.saveStoreChecked,
            showNativeDriverWarning = selectedHasNativeDriver,
            errorMessage = errorMessage,
            canConfirm = canConfirm,
            selectedCount = selectedCount,
            confirmLabel = confirmLabel,
            onToggleSaveStore = controller::toggleSaveStore,
            onConfirm = controller::confirmPendingSelection,
        )
    }
}

@Composable
private fun CandidateSelectionList(
    controller: AddExtensionController,
    selection: PendingInstallSelection,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp),
            contentPadding = PaddingValues(top = 2.dp, bottom = 8.dp),
        ) {
            candidateSelectionGroup(listState = listState, controller = controller, selection = selection)
        }

        Box(modifier = Modifier.matchParentSize()) {
            LazyListFastScrollbar(
                listState = listState,
                gutterWidth = MaterialGroupDefaults.HorizontalPadding,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp),
            )
        }
    }
}

private fun LazyListScope.candidateSelectionGroup(
    listState: LazyListState,
    controller: AddExtensionController,
    selection: PendingInstallSelection,
) {
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        selection.items.forEach { item ->
            val key = item.key
            val candidate = item.candidate
            card(
                key = key,
                contentType = "store-candidate",
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                CandidateSelectionRow(
                    candidate = candidate,
                    checked = key in selection.selectedKeys,
                    installedExtension = controller.installedExtensionForCandidate(candidate),
                    isUpdate = controller.isCandidateUpdate(candidate),
                    showAdultBadge = controller.showAdultExtensions,
                    onToggle = { controller.toggleCandidate(key) },
                )
            }
        }
    }
}

@Composable
private fun SelectionFooter(
    showSaveStore: Boolean,
    saveStoreChecked: Boolean,
    showNativeDriverWarning: Boolean,
    errorMessage: String?,
    canConfirm: Boolean,
    selectedCount: Int,
    confirmLabel: String,
    onToggleSaveStore: (Boolean) -> Unit,
    onConfirm: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = MaterialGroupDefaults.HorizontalPadding,
                end = MaterialGroupDefaults.HorizontalPadding,
                top = 12.dp,
                bottom = 16.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showNativeDriverWarning) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.errorContainer,
                contentColor = colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Includes a native driver that runs outside the Wasm sandbox. Install only from trusted sources.",
                    style = typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        if (showSaveStore) {
            SaveExtensionStoreToggleCard(
                checked = saveStoreChecked,
                onCheckedChange = onToggleSaveStore,
            )
        }

        errorMessage?.let { err ->
            Text(
                text = err,
                style = typography.bodySmall,
                color = colorScheme.error,
            )
        }

        Button(
            onClick = onConfirm,
            enabled = canConfirm,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
        ) {
            Icon(
                painter = painterResource(
                    if (selectedCount > 0) Res.drawable.ic_download else Res.drawable.ic_check,
                ),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(confirmLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SelectionCountBar(
    selectedCount: Int,
    totalCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Extensions",
                style = typography.titleSmall,
                color = colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "$selectedCount / $totalCount",
                style = typography.labelMedium,
                color = colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onToggleSelectAll) {
            Text(if (allSelected) "Clear" else "Select all")
        }
    }
}

@Composable
private fun CandidateSelectionRow(
    candidate: EchoResolvedExtensionCandidate,
    checked: Boolean,
    installedExtension: ManagedExtension?,
    isUpdate: Boolean,
    showAdultBadge: Boolean,
    onToggle: () -> Unit,
) {
    val containerColor by animateColorAsState(
        targetValue = if (checked) colorScheme.secondaryContainer else colorScheme.surfaceContainer,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "CandidateContainerColor",
    )
    val checkBgColor by animateColorAsState(
        targetValue = if (checked) colorScheme.primary else Color.Transparent,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "CandidateCheckBgColor",
    )
    val checkBorderColor by animateColorAsState(
        targetValue = if (checked) colorScheme.primary else colorScheme.outlineVariant,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "CandidateCheckBorderColor",
    )
    val titleColor = if (checked) colorScheme.onSecondaryContainer else colorScheme.onSurface
    val subColor = if (checked) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
    } else {
        colorScheme.onSurfaceVariant
    }

    ExtensionRowFrame(
        modifier = Modifier
            .background(containerColor)
            .clickable(onClick = onToggle),
        icon = {
            ExtensionRowIcon(
                seedId = candidate.id,
                name = candidate.name,
                iconPath = candidate.iconUrl,
                iconBytes = candidate.iconBytes,
                cacheKey = candidate.packageId to candidate.version,
            )
        },
        title = candidate.name,
        titleColor = titleColor,
        subtitle = buildCandidateSubtitle(candidate, installedExtension, isUpdate),
        subtitleColor = subColor,
        titleBadges = {
            CandidateRowBadges(
                candidate = candidate,
                installed = installedExtension != null,
                isUpdate = isUpdate,
                showAdultBadge = showAdultBadge,
            )
        },
        trailingContent = {
            CandidateCheckCircle(
                checked = checked,
                bgColor = checkBgColor,
                borderColor = checkBorderColor,
            )
        },
    )
}

@Composable
private fun CandidateRowBadges(
    candidate: EchoResolvedExtensionCandidate,
    installed: Boolean,
    isUpdate: Boolean,
    showAdultBadge: Boolean,
) {
    if (showAdultBadge && candidate.adultContent != EchoAdultContent.No) {
        val isYes = candidate.adultContent == EchoAdultContent.Yes
        AdultExtensionBadge(label = if (isYes) "18+" else "18+?", confirmed = isYes)
    }
    if (candidate.requiresNativeDriver) {
        CandidateStatusBadge("Native driver", colorScheme.errorContainer, colorScheme.onErrorContainer)
    }
    if (isUpdate) {
        CandidateStatusBadge("Update", colorScheme.primaryContainer, colorScheme.onPrimaryContainer)
    } else if (installed) {
        CandidateStatusBadge("Installed", colorScheme.tertiaryContainer, colorScheme.onTertiaryContainer)
    }
}

@Composable
private fun CandidateCheckCircle(
    checked: Boolean,
    bgColor: Color,
    borderColor: Color,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.8.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                painter = painterResource(Res.drawable.ic_check),
                contentDescription = "Selected",
                tint = colorScheme.onPrimary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun CandidateStatusBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
    ) {
        Text(
            text = text,
            style = typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

private fun buildCandidateSubtitle(
    candidate: EchoResolvedExtensionCandidate,
    installedExtension: ManagedExtension?,
    isUpdate: Boolean,
): String = buildString {
    if (isUpdate && installedExtension != null && candidate.version.isNotBlank()) {
        append("v${installedExtension.version} → v${candidate.version}")
    } else if (candidate.version.isNotBlank()) {
        append("v${candidate.version}")
    }
    val desc = candidate.description.takeIf(String::isNotBlank)
        ?: candidate.author?.takeIf(String::isNotBlank)
    if (desc != null) {
        if (isNotEmpty()) append(" · ")
        append(desc)
    }
}

@Composable
private fun SaveExtensionStoreToggleCard(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val cardColor by animateColorAsState(
        targetValue = if (checked) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainer,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "SaveStoreCardColor",
    )
    val badgeBg by animateColorAsState(
        targetValue = if (checked) colorScheme.tertiaryContainer else colorScheme.surfaceContainerHighest,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "SaveStoreBadgeBg",
    )
    val badgeTint by animateColorAsState(
        targetValue = if (checked) colorScheme.onTertiaryContainer else colorScheme.onSurfaceVariant,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "SaveStoreBadgeTint",
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cardColor,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_link),
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Save extension store",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = "Auto-check updates & browse later",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                thumbContent = {
                    val iconRes = if (checked) Res.drawable.ic_check else Res.drawable.ic_close_small
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(SwitchDefaults.IconSize),
                    )
                },
            )
        }
    }
}
