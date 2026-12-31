package dev.brahmkshatriya.echo.app.extensions

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.linkopener.AndroidLinkOpener
import dev.brahmkshatriya.linkopener.LinkOpenerApkBuilder
import dev.brahmkshatriya.linkopener.LinkOpenerConfig
import dev.brahmkshatriya.linkopener.LinkOpenerSigningKey
import dev.brahmkshatriya.linkopener.LinkRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.Volatile
import dev.brahmkshatriya.linkopener.LinkOpenerStatus as AndroidOpenerStatus

private const val ECHO_LINK_OPENER_PACKAGE = "dev.brahmkshatriya.echo.linkopener"
private const val ECHO_LINK_OPENER_LABEL = "Echo Link Opener"
private const val ECHO_TARGET_URI_PREFIX = "echo://open?url="
private const val ACTION_LINK_OPENER_INSTALL_RESULT =
    "dev.brahmkshatriya.echo.action.LINK_OPENER_INSTALL_RESULT"
private const val ACTION_LINK_OPENER_UNINSTALL_RESULT =
    "dev.brahmkshatriya.echo.action.LINK_OPENER_UNINSTALL_RESULT"
private const val INSTALL_REQUEST_CODE = 4201
private const val UNINSTALL_REQUEST_CODE = 4202

class EchoLinkOpenerInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PlatformLinkOpener.handlePackageInstallerBroadcast(context, intent)
    }
}

actual object PlatformLinkOpener {
    private val _status = MutableStateFlow(
        LinkOpenerStatus(
            supported = true,
            requiresUserInstall = true,
        ),
    )
    actual val status: StateFlow<LinkOpenerStatus> = _status.asStateFlow()

    private val _uninstallPrompt = MutableStateFlow<LinkOpenerUninstallPrompt?>(null)
    actual val uninstallPrompt: StateFlow<LinkOpenerUninstallPrompt?> = _uninstallPrompt.asStateFlow()

    private val _installError = MutableStateFlow<String?>(null)
    actual val installError: StateFlow<String?> = _installError.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val installMutex = Mutex()
    private val pendingReinstallAfterUninstall = AtomicBoolean(false)

    @Volatile
    private var delegate: AndroidLinkOpener? = null

    @Volatile
    private var currentRules: List<LinkRule> = emptyList()

    actual suspend fun syncLinkRules(rules: List<EchoLinkRule>) {
        val libraryRules = rules.map { it.toLibraryRule() }
        currentRules = libraryRules
        val opener = delegateOrNull() ?: return
        opener.syncRules(libraryRules)
        publishStatus(opener.status.value)
    }

    fun refreshInstalledState() {
        val opener = delegateOrNull() ?: return
        opener.refreshInstalledState()
        val updated = opener.status.value
        publishStatus(updated)
        if (!updated.installed) {
            _uninstallPrompt.value = null
            triggerPendingReinstallIfNeeded()
        }
    }

    internal fun onPackageChanged(packageName: String?) {
        val opener = delegateOrNull() ?: return
        opener.onPackageChanged(packageName)
        val updated = opener.status.value
        publishStatus(updated)
        if (packageName == ECHO_LINK_OPENER_PACKAGE && !updated.installed) {
            _uninstallPrompt.value = null
            triggerPendingReinstallIfNeeded()
        }
    }

    actual suspend fun installOrUpdate(): Result<Unit> = withContext(Dispatchers.IO) {
        installMutex.withLock {
            val context = EchoAndroidExtensions.contextOrNull()
                ?: return@withLock Result.failure(IllegalStateException("Android context is unavailable"))
            val opener = delegateOrNull()
                ?: return@withLock Result.failure(IllegalStateException("Android context is unavailable"))
            _installError.value = null
            try {
                if (hasInstalledSignatureConflict(context, opener.config)) {
                    _uninstallPrompt.value = LinkOpenerUninstallPrompt(
                        reason = "The installed Echo Link Opener was signed with a different key and must be uninstalled before updating.",
                    )
                    return@withLock Result.success(Unit)
                }
                val apkBytes = buildSignedApkBytes(context, opener.config, currentRules)
                commitPackageInstallerSession(context, apkBytes)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (isHelperInstalled(context)) {
                    _uninstallPrompt.value = LinkOpenerUninstallPrompt(
                        reason = t.message?.takeIf(String::isNotBlank),
                    )
                    Result.success(Unit)
                } else {
                    Result.failure(t)
                }
            }
        }
    }

    actual suspend fun uninstallAndReinstall(): Result<Unit> {
        _uninstallPrompt.value = null
        _installError.value = null
        val context = EchoAndroidExtensions.contextOrNull()
            ?: return Result.failure(IllegalStateException("Android context is unavailable"))
        if (!isHelperInstalled(context)) {
            pendingReinstallAfterUninstall.set(false)
            return installOrUpdate()
        }
        pendingReinstallAfterUninstall.set(true)
        return runCatching {
            requestUninstallHelper(context)
        }.onFailure {
            pendingReinstallAfterUninstall.set(false)
        }
    }

    actual fun dismissUninstallPrompt() {
        _uninstallPrompt.value = null
    }

    actual fun dismissInstallError() {
        _installError.value = null
    }

    actual fun openDefaultLinkSettings(packageName: String?): Result<Unit> {
        val opener = delegateOrNull()
            ?: return Result.failure(IllegalStateException("Android context is unavailable"))
        return if (packageName.isNullOrBlank()) {
            opener.openDefaultLinkSettings()
        } else {
            opener.openDefaultLinkSettings(packageName)
        }
    }

    actual suspend fun readClipboardUrlIfSupported(): String? = null

    actual fun refreshClipboardUrlHint() = Unit

    internal fun handlePackageInstallerBroadcast(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmIntent = extractParcelableIntent(intent)
            if (confirmIntent != null) {
                launchSystemInstallerIntent(context, confirmIntent)
            }
            return
        }
        when (intent.action) {
            ACTION_LINK_OPENER_INSTALL_RESULT -> handleInstallResult(context, status, message)
            ACTION_LINK_OPENER_UNINSTALL_RESULT -> handleUninstallResult(status, message)
        }
    }

    private fun handleInstallResult(context: Context, status: Int, message: String?) {
        refreshInstalledState()
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                _uninstallPrompt.value = null
                _installError.value = null
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> {
                val reason = formatInstallFailureReason(status, message)
                if (isHelperInstalled(context)) {
                    _uninstallPrompt.value = LinkOpenerUninstallPrompt(reason = reason)
                } else {
                    _installError.value = reason
                }
            }
        }
    }

    private fun handleUninstallResult(status: Int, message: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                _uninstallPrompt.value = null
                refreshInstalledState()
                triggerPendingReinstallIfNeeded()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                pendingReinstallAfterUninstall.set(false)
                refreshInstalledState()
            }
            else -> {
                pendingReinstallAfterUninstall.set(false)
                refreshInstalledState()
                _installError.value = message?.takeIf(String::isNotBlank)
                    ?: "Could not uninstall Echo Link Opener"
            }
        }
    }

    private fun triggerPendingReinstallIfNeeded() {
        if (!pendingReinstallAfterUninstall.compareAndSet(true, false)) return
        scope.launch {
            installOrUpdate().onFailure { err ->
                _installError.value = err.message?.takeIf(String::isNotBlank)
                    ?: "Could not install Echo Link Opener"
            }
        }
    }

    private fun requestUninstallHelper(context: Context) {
        try {
            val pendingIntent = createReceiverPendingIntent(
                context = context,
                action = ACTION_LINK_OPENER_UNINSTALL_RESULT,
                requestCode = UNINSTALL_REQUEST_CODE,
            )
            context.packageManager.packageInstaller.uninstall(
                ECHO_LINK_OPENER_PACKAGE,
                pendingIntent.intentSender,
            )
        } catch (_: SecurityException) {
            val deleteIntent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", ECHO_LINK_OPENER_PACKAGE, null))
            launchSystemInstallerIntent(context, deleteIntent)
        }
    }

    private fun commitPackageInstallerSession(context: Context, apkBytes: ByteArray) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ECHO_LINK_OPENER_PACKAGE)
            setSize(apkBytes.size.toLong())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0L, apkBytes.size.toLong()).use { out ->
                out.write(apkBytes)
                session.fsync(out)
            }
            val pendingIntent = createReceiverPendingIntent(
                context = context,
                action = ACTION_LINK_OPENER_INSTALL_RESULT,
                requestCode = INSTALL_REQUEST_CODE,
            )
            session.commit(pendingIntent.intentSender)
        } catch (t: Throwable) {
            try {
                session.abandon()
            } catch (abandonError: Throwable) {
                t.addSuppressed(abandonError)
            }
            throw t
        } finally {
            try {
                session.close()
            } catch (_: Throwable) {
                // Best-effort cleanup of the PackageInstaller session.
            }
        }
    }

    private fun createReceiverPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val callbackIntent = Intent(context, EchoLinkOpenerInstallReceiver::class.java).apply {
            this.action = action
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, requestCode, callbackIntent, flags)
    }

    private fun buildSignedApkBytes(
        context: Context,
        config: LinkOpenerConfig,
        rules: List<LinkRule>,
    ): ByteArray {
        val installedVersion = readInstalledVersionCode(context.packageManager, config.helperPackage)
        val filesDir = File(context.filesDir, config.storageDirName).apply { mkdirs() }
        val keyFile = File(filesDir, "signing.pk8")
        val certFile = File(filesDir, "signing.der")
        val versionFile = File(filesDir, "version.txt")
        val storedVersion = versionFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() ?: 0
        val nextVersionCode = maxOf((installedVersion ?: 0) + 1, storedVersion + 1, 1)

        val signingKey = LinkOpenerSigningKey.loadOrCreate(
            privateKeyFile = keyFile,
            certFile = certFile,
            commonName = config.helperLabel,
        )
        val dexBytes = context.assets.open(config.trampolineDexAssetPath).use { it.readBytes() }
        val apkBytes = LinkOpenerApkBuilder.buildSignedApk(
            config = config,
            rules = rules,
            versionCode = nextVersionCode,
            trampolineDexBytes = dexBytes,
            signingKey = signingKey,
        )
        versionFile.writeText(nextVersionCode.toString())
        return apkBytes
    }

    private fun hasInstalledSignatureConflict(context: Context, config: LinkOpenerConfig): Boolean {
        val installedSigners = readInstalledSigningCertificates(context.packageManager, config.helperPackage)
            ?: return false
        if (installedSigners.isEmpty()) return false
        val filesDir = File(context.filesDir, config.storageDirName)
        val keyFile = File(filesDir, "signing.pk8")
        val certFile = File(filesDir, "signing.der")
        if (!keyFile.isFile || !certFile.isFile) return true
        val localCertBytes = runCatching { certFile.readBytes() }.getOrNull() ?: return true
        return installedSigners.none { signer -> signer.toByteArray().contentEquals(localCertBytes) }
    }

    private fun isHelperInstalled(context: Context): Boolean =
        readInstalledVersionCode(context.packageManager, ECHO_LINK_OPENER_PACKAGE) != null

    @Suppress("DEPRECATION")
    private fun readInstalledVersionCode(pm: PackageManager, packageName: String): Int? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            pm.getPackageInfo(packageName, 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            info.versionCode
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun readInstalledSigningCertificates(
        pm: PackageManager,
        packageName: String,
    ): List<Signature>? = runCatching {
        val info: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return@runCatching emptyList()
            val signers = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            signers?.toList().orEmpty()
        } else {
            info.signatures?.toList().orEmpty()
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun extractParcelableIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }

    private fun launchSystemInstallerIntent(context: Context, intent: Intent) {
        val activity = EchoAndroidExtensions.currentActivityOrNull()
        if (activity != null) {
            try {
                activity.startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.applicationContext.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    private fun formatInstallFailureReason(status: Int, message: String?): String = when (status) {
        PackageInstaller.STATUS_FAILURE_CONFLICT ->
            "The installed Echo Link Opener conflicts with the new package."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
            "The existing Echo Link Opener is incompatible with this update."
        PackageInstaller.STATUS_FAILURE_STORAGE ->
            "Not enough storage to install Echo Link Opener."
        PackageInstaller.STATUS_FAILURE_BLOCKED ->
            "Installation was blocked by the system."
        else -> message?.takeIf(String::isNotBlank) ?: "Android could not install Echo Link Opener."
    }

    private fun delegateOrNull(): AndroidLinkOpener? {
        delegate?.let { return it }
        val context = EchoAndroidExtensions.contextOrNull() ?: return null
        return synchronized(this) {
            delegate ?: AndroidLinkOpener(
                context = context,
                config = LinkOpenerConfig(
                    helperPackage = ECHO_LINK_OPENER_PACKAGE,
                    helperLabel = ECHO_LINK_OPENER_LABEL,
                    targetPackage = context.packageName,
                    targetUriPrefix = ECHO_TARGET_URI_PREFIX,
                    reservedSchemes = setOf("echo"),
                ),
            ).also { delegate = it }
        }
    }

    private fun publishStatus(raw: AndroidOpenerStatus) {
        _status.value = LinkOpenerStatus(
            supported = true,
            requiresUserInstall = true,
            installed = raw.installed,
            needsUpdate = raw.needsUpdate,
            ruleCount = raw.ruleCount,
            httpHosts = raw.httpHosts,
            approvedHttpHosts = raw.approvedHttpHosts,
            claimedHttpHosts = raw.claimedHttpHosts.mapValues { [_, app] ->
                ConflictingLinkApp(packageName = app.packageName, label = app.label)
            },
            customSchemes = raw.customSchemes,
        )
    }

    private fun EchoLinkRule.toLibraryRule(): LinkRule =
        LinkRule(scheme = scheme, host = host, pathPrefix = pathPrefix)
}
