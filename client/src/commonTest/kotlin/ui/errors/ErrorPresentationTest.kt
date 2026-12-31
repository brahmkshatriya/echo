package dev.brahmkshatriya.echo.app.ui.errors

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ErrorPresentationTest {

    @Test
    fun notificationArtworkNoSpaceOnLinuxExplainsTmpStorage() {
        val resolved = resolveErrorSnackbar(
            rawMessage = "No space left on device",
            fallbackTitle = "System media controls: Prepare local artwork: No space left on device",
            header = "System Media Controls",
            details = "System media controls: Prepare local artwork\n\nokio.IOException: No space left on device",
            platformName = "Linux x86_64",
        )

        assertTrue(resolved.message.contains("/tmp"))
        assertTrue(resolved.message.contains("artwork", ignoreCase = true))
        val action = assertIs<ErrorSnackbarAction.ViewDetails>(resolved.action)
        assertEquals("System Media Controls", action.request.header)
    }

    @Test
    fun notificationArtworkNoSpaceOnNonLinuxExplainsDeviceStorage() {
        val resolved = resolveErrorSnackbar(
            rawMessage = "No space left on device",
            fallbackTitle = "System media controls: Prepare local artwork: No space left on device",
            header = "System Media Controls",
            details = "System media controls: Prepare local artwork\n\nokio.IOException: No space left on device",
            platformName = "macOS arm64",
        )

        assertTrue(resolved.message.contains("artwork", ignoreCase = true))
        assertTrue(resolved.message.contains("Free up space", ignoreCase = true))
    }

    @Test
    fun genericDiskFullErrorGivesActionableGuidance() {
        val resolved = resolveErrorSnackbar(
            rawMessage = "SQLITE_FULL: database or disk is full",
            fallbackTitle = "Could not save playlist",
            header = "Error",
            platformName = "Android 16",
        )

        assertEquals(
            "Not enough storage space left on device. Free up space and try again.",
            resolved.message,
        )
        assertIs<ErrorSnackbarAction.ViewDetails>(resolved.action)
    }
}
