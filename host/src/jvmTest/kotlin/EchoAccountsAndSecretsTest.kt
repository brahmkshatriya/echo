package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.ExtensionDefinition
import dev.brahmkshatriya.echo.dsl.InMemoryEchoAccounts
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.protocol.EchoBridgeDispatcher
import dev.brahmkshatriya.echo.protocol.EchoHostCallbackRequest
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import dev.brahmkshatriya.echo.protocol.WireHandshakeRequest
import dev.brahmkshatriya.echo.protocol.decodeUnitEnvelope
import dev.brahmkshatriya.echo.protocol.decodeWire
import dev.brahmkshatriya.echo.protocol.encodeWire
import dev.brahmkshatriya.echo.protocol.encodeWireRequest
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EchoAccountsAndSecretsTest {

    @Test
    fun accountSecretsFollowLoginSwitchRefreshAndSignOut() = runBlocking {
        val observed = mutableListOf<Pair<Account?, Map<String, String>>>()
        var runtimeRef: EchoRuntimeInstance? = null
        val accountsStore = InMemoryEchoAccounts(
            onActiveAccountChanged = { account, secrets ->
                runtimeRef?.notifyAccountChanged(account, secrets)
            },
        )

        val def = extension {
            auth {
                onAccountChanged { account, secrets ->
                    observed += account to secrets
                    // Updating profile metadata inside onAccountChanged must NOT re-trigger recursively.
                    if (account != null && account.subtitle == null) {
                        accounts.upsert(account.copy(subtitle = "verified"))
                    }
                }
                formLogin("token", "Token") {
                    field("user", "User")
                    field("token", "Token", FormField.FieldType.Password)
                    onSubmit { values ->
                        val id = values.getValue("user")
                        AuthResult(
                            account = Account(id = id, name = id.uppercase()),
                            secrets = mapOf("token" to values.getValue("token")),
                        )
                    }
                }
            }
        }

        val runtime = def.instantiate(createHostServices(accountsStore))
        runtimeRef = runtime

        // 1. Login user A -> receives secrets + updates metadata without looping.
        val resA = runtime.submitFormLogin("token", mapOf("user" to "alice", "token" to "tok-a"))
        accountsStore.applyAuthResult(resA)
        assertEquals(1, observed.size)
        assertEquals("alice", observed.last().first?.id)
        assertEquals(mapOf("token" to "tok-a"), observed.last().second)
        assertEquals("verified", accountsStore.current()?.subtitle)
        assertEquals("tok-a", accountsStore.getSecret("token"))

        // 2. Rotate secret in place for active account.
        accountsStore.putSecret("token", "tok-a2")
        accountsStore.putSecrets(mapOf("refresh" to "ref-a"))
        assertEquals(mapOf("token" to "tok-a2", "refresh" to "ref-a"), accountsStore.getSecrets())

        // 3. Upsert and select user B with its own isolated secrets.
        accountsStore.upsert(
            account = Account("bob", "BOB"),
            secrets = mapOf("token" to "tok-b"),
            select = true,
        )
        assertEquals(2, observed.size)
        assertEquals("bob", observed.last().first?.id)
        assertEquals(mapOf("token" to "tok-b"), observed.last().second)
        assertEquals(listOf("alice", "bob"), accountsStore.list().map { it.id })

        // 4. Switch back to user A -> receives A's rotated secrets.
        accountsStore.select("alice")
        assertEquals(3, observed.size)
        assertEquals("alice", observed.last().first?.id)
        assertEquals(mapOf("token" to "tok-a2", "refresh" to "ref-a"), observed.last().second)

        // 5. Switch to signed-out / incognito mode without deleting persisted accounts.
        accountsStore.select(null)
        assertEquals(4, observed.size)
        assertNull(observed.last().first)
        assertTrue(observed.last().second.isEmpty())
        assertNull(accountsStore.getSecret("token"))
        assertEquals(2, accountsStore.list().size)

        // Writing secret while signed out fails with LoginRequired.
        val loginErr = assertFailsWith<EchoException> {
            accountsStore.putSecret("token", "orphan")
        }
        assertEquals(EchoError.LoginRequired, loginErr.error)

        // Selecting an unknown account fails with account_not_found.
        val missingErr = assertFailsWith<EchoException> {
            accountsStore.select("charlie")
        }
        assertEquals(EchoError.Custom("account_not_found", "Account 'charlie' not found"), missingErr.error)

        // 6. Sign out active account -> wipes its secrets and promotes remaining account.
        accountsStore.select("alice")
        accountsStore.signOut()
        assertEquals("bob", accountsStore.current()?.id)
        assertEquals(mapOf("token" to "tok-b"), observed.last().second)
        assertTrue(accountsStore.getSecrets("alice").isEmpty())

        // 7. Sign out final account -> active becomes null and secrets are wiped.
        accountsStore.signOut("bob")
        assertNull(accountsStore.current())
        assertNull(observed.last().first)
        assertTrue(observed.last().second.isEmpty())
        assertTrue(accountsStore.list().isEmpty())

        // 8. Request reauth records the request.
        accountsStore.requestReauth(message = "Token revoked", accountId = "bob")
        assertEquals(listOf("bob" to "Token revoked"), accountsStore.snapshotReauthRequests())
    }

    @Test
    fun authAccountChangedAndHostCallbackRequestsRoundTripOverCbor() = runBlocking {
        var receivedAccount: Account? = null
        var receivedSecrets: Map<String, String> = emptyMap()
        val def = extension {
            auth {
                onAccountChanged { account, secrets ->
                    receivedAccount = account
                    receivedSecrets = secrets
                }
            }
        }
        val bundle = object : EchoBundle {
            override fun registeredIds(): Set<String> = setOf("acc-ext")
            override fun create(id: String): ExtensionDefinition? = if (id == "acc-ext") def else null
        }
        val dispatcher = EchoBridgeDispatcher(
            bundle = bundle,
            servicesFactory = { req -> createHostServices(InMemoryEchoAccounts(), req.info) },
        )
        dispatcher.handshake(
            encodeWire(
                WireHandshakeRequest(
                    info = defaultExtensionInfo("acc-ext"),
                ),
            ),
        )

        val account = Account(id = "u-9", name = "Nine", subtitle = "@nine")
        val secrets = mapOf("access_token" to "secret-xyz", "refresh_token" to "ref-123")
        dispatcher.invoke(
            encodeWireRequest(EchoWireRequest.AuthAccountChanged(account, secrets)),
        ).decodeUnitEnvelope()

        assertEquals(account, receivedAccount)
        assertEquals(secrets, receivedSecrets)

        val callbacks: List<EchoHostCallbackRequest> = listOf(
            EchoHostCallbackRequest.AccountCurrent,
            EchoHostCallbackRequest.AccountList,
            EchoHostCallbackRequest.AccountSecretGet("token", "u-9"),
            EchoHostCallbackRequest.AccountSecretsGet("u-9"),
            EchoHostCallbackRequest.AccountSecretPut("token", "abc", "u-9"),
            EchoHostCallbackRequest.AccountSecretsPut(mapOf("a" to "1", "b" to "2"), null),
            EchoHostCallbackRequest.AccountSecretRemove("token", null),
            EchoHostCallbackRequest.AccountUpsert(account, secrets, replaceSecrets = true, select = true),
            EchoHostCallbackRequest.AccountSelect("u-9"),
            EchoHostCallbackRequest.AccountSignOut("u-9"),
            EchoHostCallbackRequest.AccountRequestReauth("Session expired", "u-9"),
        )
        for (cb in callbacks) {
            val encoded = encodeWire<EchoHostCallbackRequest>(cb)
            val decoded = decodeWire<EchoHostCallbackRequest>(encoded)
            assertEquals(cb, decoded)
        }
    }

    private fun defaultExtensionInfo(id: String = "accounts-test"): ExtensionInfo = ExtensionInfo(
        id = id,
        packageId = "dev.example.accounts",
        name = "Accounts Test",
        version = "1.0.0",
        echoVersion = "0.1.0",
        platform = PlatformKind.Linux,
        runtime = RuntimeTier.Wasm,
    )

    private fun createHostServices(
        accounts: InMemoryEchoAccounts,
        info: ExtensionInfo = defaultExtensionInfo(),
    ): EchoHostServices = EchoHostServices(
        info = info,
        http = HttpClient(),
        storage = object : EchoStorage {
            override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? = null
            override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) = Unit
            override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean = false
            override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> = emptyList()
        },
        accounts = accounts,
        messages = object : EchoMessages {
            override suspend fun show(text: String) = Unit
            override suspend fun show(text: String, actionLabel: String, onAction: suspend () -> Unit) = Unit
        },
        webView = object : EchoWebView {
            override suspend fun run(task: WebViewTask): WebViewResult = error("unused")
        },
        extensions = object : EchoExtensions {
            override suspend fun list(): List<RemoteExtensionInfo> = emptyList()
            override suspend fun listWith(capability: Capability): List<RemoteExtensionInfo> = emptyList()
            override suspend fun get(id: String): RemoteExtension? = null
        },
        log = object : EchoLogger {
            override suspend fun debug(message: String) = Unit
            override suspend fun info(message: String) = Unit
            override suspend fun warn(message: String) = Unit
            override suspend fun error(message: String, cause: String?) = Unit
        },
    )
}
