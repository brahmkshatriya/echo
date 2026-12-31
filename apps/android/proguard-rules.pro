# Keep ABI-stable Android DEX driver contract implemented by .ewasm extension drivers
-keep public interface dev.brahmkshatriya.echo.host.EchoAndroid* {
    public <methods>;
}
-keep public class dev.brahmkshatriya.echo.host.EchoAndroidDriver$DefaultImpls {
    public <methods>;
}
-keep public class dev.brahmkshatriya.echo.host.EchoAndroidDriverContext {
    public <methods>;
    public <fields>;
}

# Keep NanoWasm JNI callback methods looked up by name from native C code
-keep class dev.brahmkshatriya.nanowasm.internal.JniHostImportsBridge {
    long[] invoke(int, long, long[]);
    java.lang.String consumeError();
}
-keep class dev.brahmkshatriya.nanowasm.internal.JniHttpHandlerBridge {
    dev.brahmkshatriya.nanowasm.internal.JniHttpOperation start(byte[], byte[]);
    void close();
}
-keep class dev.brahmkshatriya.nanowasm.internal.JniHttpOperation {
    int pollStatus();
    dev.brahmkshatriya.nanowasm.internal.JniHttpResponse takeResponse();
    void cancel();
}
-keep class dev.brahmkshatriya.nanowasm.internal.JniHttpResponse {
    byte[] getMetadata();
    byte[] getBody();
}

# ktor-utils-jvm references java.lang.management in IntellijIdeaDebugDetector
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
