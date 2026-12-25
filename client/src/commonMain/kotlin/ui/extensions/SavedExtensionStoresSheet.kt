package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.SavedExtensionStore
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_delete
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun SavedExtensionStoresSheet(
    viewModel: ExtensionsViewModel,
) {
    val stores: List<SavedExtensionStore> = viewModel.extensionComponent.savedStores
    val uniqueStores = remember(stores) { stores.distinctBy { it.url } }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSafeEchoSheetDismiss(sheetState) {
        viewModel.storesDialogVisible = false
    }
    val openAddStore = rememberSafeEchoSheetDismiss(sheetState) {
        viewModel.storesDialogVisible = false
        viewModel.addController.open()
    }

    EchoModalBottomSheet(
        onDismissRequest = { viewModel.storesDialogVisible = false },
        sheetState = sheetState,
    ) {
        SavedExtensionStoresContent(
            stores = uniqueStores,
            onDismiss = dismiss,
            onRemoveStore = viewModel::removeSavedStore,
            onAddStore = openAddStore,
        )
    }
}

@Composable
private fun SavedExtensionStoresContent(
    stores: List<SavedExtensionStore>,
    onDismiss: () -> Unit,
    onRemoveStore: (String) -> Unit,
    onAddStore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp),
    ) {
        EchoSheetHeader(
            title = "Extension Stores",
            onDismiss = onDismiss,
            contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (stores.isEmpty()) {
                Text(
                    text = "No extension stores saved yet.\nAdd a store link via + and check \"Save extension store\".",
                    style = typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(stores, key = { it.url }) { store ->
                        SavedExtensionStoreRow(store = store, onRemove = { onRemoveStore(store.url) })
                    }
                }
            }

            Button(
                onClick = onAddStore,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_add),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Add store")
            }
        }
    }
}

@Composable
private fun SavedExtensionStoreRow(
    store: SavedExtensionStore,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = store.name,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = store.url,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onRemove,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_delete),
                    contentDescription = "Remove store",
                    tint = colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
