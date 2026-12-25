package dev.brahmkshatriya.echo.app.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TopAppBarColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Shell-scoped [ViewModelStoreOwner] provided above the inner Navigation 3 back stack so top-level
 * tabs (`Home`, `Search`, `Library`) retain their [ViewModel]s across tab switches, deeper pushes,
 * and Android configuration changes.
 */
val LocalAppShellViewModelStoreOwner = staticCompositionLocalOf<ViewModelStoreOwner?> { null }

@Composable
inline fun <reified VM : ViewModel> appShellViewModel(
    key: String? = null,
    noinline initializer: CreationExtras.() -> VM,
): VM {
    val owner = LocalAppShellViewModelStoreOwner.current
        ?: checkNotNull(LocalViewModelStoreOwner.current) {
            "No ViewModelStoreOwner available for appShellViewModel"
        }
    return viewModel(
        viewModelStoreOwner = owner,
        key = key,
        initializer = initializer,
    )
}

@Composable
fun echoTopAppBarColors(): TopAppBarColors {
    val content = LocalContentColor.current
    return TopAppBarColors(
        containerColor = Color.Unspecified,
        scrolledContainerColor = Color.Unspecified,
        navigationIconContentColor = content,
        titleContentColor = content,
        actionIconContentColor = content,
        subtitleContentColor = content,
    )
}
