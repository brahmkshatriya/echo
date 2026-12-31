package dev.brahmkshatriya.echo.gradle;

import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Out-of-process launcher for R8 that delegates CLI parsing to {@code R8Command.parse} while
 * installing a {@code DiagnosticsHandler} that suppresses routine {@code Info} messages (such as
 * unmatched library consumer ProGuard rules) unless {@code --echo-verbose} is passed, matching
 * AGP's R8 task logging while preserving all warnings and errors.
 */
public final class EchoR8Runner {
    private EchoR8Runner() {}

    /**
     * Entry point invoked out-of-process by {@code BuildAndroidDriverDexTask}.
     *
     * @param args R8 CLI arguments, optionally including {@code --echo-verbose}.
     * @throws Throwable if R8 fails unexpectedly.
     */
    public static void main(String[] args) throws Throwable {
        boolean verbose = false;
        List<String> r8Args = new ArrayList<>(args.length);
        for (String arg : args) {
            if ("--echo-verbose".equals(arg)) {
                verbose = true;
            } else {
                r8Args.add(arg);
            }
        }
        final boolean logInfo = verbose;

        ClassLoader cl = EchoR8Runner.class.getClassLoader();
        Class<?> r8Class = Class.forName("com.android.tools.r8.R8", true, cl);
        Class<?> r8CommandClass = Class.forName("com.android.tools.r8.R8Command", true, cl);
        Class<?> r8BuilderClass = Class.forName("com.android.tools.r8.R8Command$Builder", true, cl);
        Class<?> originClass = Class.forName("com.android.tools.r8.origin.Origin", true, cl);
        Class<?> diagClass = Class.forName("com.android.tools.r8.Diagnostic", true, cl);
        Class<?> handlerClass = Class.forName("com.android.tools.r8.DiagnosticsHandler", true, cl);

        Method printDiag = handlerClass.getMethod(
            "printDiagnosticToStream",
            diagClass,
            String.class,
            PrintStream.class
        );
        Object handler = Proxy.newProxyInstance(
            cl,
            new Class<?>[] { handlerClass },
            (proxy, method, methodArgs) -> {
                String name = method.getName();
                if ("error".equals(name) && methodArgs != null && methodArgs.length == 1) {
                    printDiag.invoke(null, methodArgs[0], "Error", System.err);
                    return null;
                }
                if ("warning".equals(name) && methodArgs != null && methodArgs.length == 1) {
                    printDiag.invoke(null, methodArgs[0], "Warning", System.err);
                    return null;
                }
                if ("info".equals(name) && methodArgs != null && methodArgs.length == 1) {
                    if (logInfo) {
                        printDiag.invoke(null, methodArgs[0], "Info", System.out);
                    }
                    return null;
                }
                if ("modifyDiagnosticsLevel".equals(name) && methodArgs != null && methodArgs.length >= 1) {
                    return methodArgs[0];
                }
                return null;
            }
        );

        Object rootOrigin = originClass.getMethod("root").invoke(null);
        Method parseMethod = r8CommandClass.getMethod("parse", String[].class, originClass, handlerClass);
        Method buildMethod = r8BuilderClass.getMethod("build");
        Method runMethod = r8Class.getMethod("run", r8CommandClass);
        try {
            Object builder = parseMethod.invoke(null, r8Args.toArray(new String[0]), rootOrigin, handler);
            Object command = buildMethod.invoke(builder);
            runMethod.invoke(null, command);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if ("com.android.tools.r8.CompilationFailedException".equals(cause.getClass().getName())) {
                if (cause.getMessage() != null && !cause.getMessage().isEmpty()) {
                    System.err.println(cause.getMessage());
                }
                System.exit(1);
            }
            throw cause;
        }
    }
}
