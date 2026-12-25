# Preserve metadata, annotations, and generic signatures needed across the host/extension ABI
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions

# Echo v2 SDK & public native extension API (public classes/members only so R8 shrinks/optimizes
# private helpers, anonymous lambdas, and internal app implementation classes)
-keep public class dev.brahmkshatriya.echo.* {
    public protected <methods>;
    public protected <fields>;
}
-keep public class dev.brahmkshatriya.echo.dsl.** {
    public protected <methods>;
    public protected <fields>;
}
-keep public class dev.brahmkshatriya.echo.manifest.** {
    public protected <methods>;
    public protected <fields>;
}
-keep public class dev.brahmkshatriya.echo.models.** {
    public protected <methods>;
    public protected <fields>;
}
-keep public class dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem,
    dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem$*,
    dev.brahmkshatriya.echo.app.extensions.FeedItemScope,
    dev.brahmkshatriya.echo.app.extensions.ScreenScope,
    dev.brahmkshatriya.echo.app.extensions.EchoNavigator,
    dev.brahmkshatriya.echo.app.extensions.ExtensionRoute,
    dev.brahmkshatriya.echo.app.extensions.ExtensionRoute$*,
    dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope,
    dev.brahmkshatriya.echo.app.extensions.NativeEchoScope,
    dev.brahmkshatriya.echo.app.extensions.NativeExtensionDefinition,
    dev.brahmkshatriya.echo.app.extensions.NativeExtensionDslKt {
    public protected <methods>;
    public protected <fields>;
}
-keep public class !dev.brahmkshatriya.echo.app.playback.*Service*,
    !dev.brahmkshatriya.echo.app.playback.*Android*,
    !dev.brahmkshatriya.echo.app.playback.*Beat*,
    dev.brahmkshatriya.echo.app.playback.* {
    public protected <methods>;
    public protected <fields>;
}

# Kotlin stdlib & Kotlinx runtime (coroutines, serialization, io) public ABI for native extensions
-keep public class kotlin.** {
    public protected <methods>;
    public protected <fields>;
}
-keep public class !kotlinx.coroutines.debug.**,!kotlinx.serialization.cbor.**,kotlinx.** {
    public protected <methods>;
    public protected <fields>;
}

# Ktor HTTP client public ABI exposed on EchoScope.http / EchoHostServices.http
-keep public class !io.ktor.client.engine.**,!io.ktor.http.cio.**,!io.ktor.network.**,io.ktor.** {
    public protected <methods>;
    public protected <fields>;
}
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean

# Compose runtime/UI/Foundation/Material3 public ABI for native Compose extensions
-keep public class !androidx.compose.material3.internal.**,
    !androidx.compose.material3.tokens.**,
    !androidx.compose.material3.ripple.**,
    !androidx.compose.material.ripple.**,
    !androidx.compose.runtime.tooling.**,
    !androidx.compose.runtime.external.**,
    !androidx.compose.ui.tooling.**,
    androidx.compose.** {
    public protected <methods>;
    public protected <fields>;
}
-keep public class org.jetbrains.compose.** {
    public protected <methods>;
    public protected <fields>;
}

# Keep Wasmtime JNI bridge classes/methods called from native C code
-keep class dev.brahmkshatriya.wasmtime.internal.NativeWasmtime {
    native <methods>;
}
-keep class dev.brahmkshatriya.wasmtime.internal.JniHostImportsBridge {
    long[] invoke(int, long, long[]);
    java.lang.String consumeError();
}
-keep class dev.brahmkshatriya.wasmtime.internal.JniHttpHandlerBridge {
    dev.brahmkshatriya.wasmtime.internal.JniHttpOperation start(byte[], byte[]);
    void close();
}
-keep class dev.brahmkshatriya.wasmtime.internal.JniHttpOperation {
    boolean isCompleted();
    dev.brahmkshatriya.wasmtime.internal.JniHttpResponse getResponse();
    void cancel();
}
-keep class dev.brahmkshatriya.wasmtime.internal.JniHttpResponse {
    byte[] getMetadata();
    byte[] getBody();
}
-keep class dev.brahmkshatriya.wasmtime.JniHandle { *; }

# Keep WebView JS bridges
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Runtime Loader entry contract and loaders for dynamically loaded native extensions
-keep public class dev.brahmkshatriya.runtimeloader.** {
    public protected <methods>;
    public protected <fields>;
}
