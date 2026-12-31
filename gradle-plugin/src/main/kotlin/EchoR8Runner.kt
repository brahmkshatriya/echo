package dev.brahmkshatriya.echo.gradle

import java.io.PrintStream
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import kotlin.system.exitProcess

/**
 * Out-of-process launcher for R8 that delegates CLI parsing to `R8Command.parse` while installing
 * a `DiagnosticsHandler` that suppresses routine `Info` messages (such as unmatched library
 * consumer ProGuard rules) unless `--echo-verbose` is passed, matching AGP's R8 task logging
 * while preserving all warnings and errors.
 */
object EchoR8Runner {
    @JvmStatic
    fun main(args: Array<String>) {
        var logInfo = false
        val r8Args = ArrayList<String>(args.size)
        for (arg in args) {
            if (arg == "--echo-verbose") {
                logInfo = true
            } else {
                r8Args.add(arg)
            }
        }

        val cl = EchoR8Runner::class.java.classLoader
        val r8Class = Class.forName("com.android.tools.r8.R8", true, cl)
        val r8CommandClass = Class.forName("com.android.tools.r8.R8Command", true, cl)
        val r8BuilderClass = Class.forName("com.android.tools.r8.R8Command\$Builder", true, cl)
        val originClass = Class.forName("com.android.tools.r8.origin.Origin", true, cl)
        val diagClass = Class.forName("com.android.tools.r8.Diagnostic", true, cl)
        val handlerClass = Class.forName("com.android.tools.r8.DiagnosticsHandler", true, cl)

        val printDiag = handlerClass.getMethod(
            "printDiagnosticToStream",
            diagClass,
            String::class.java,
            PrintStream::class.java,
        )
        val handler = Proxy.newProxyInstance(cl, arrayOf(handlerClass)) { _, method, methodArgs ->
            when (method.name) {
                "error" -> if (methodArgs != null && methodArgs.size == 1) {
                    printDiag.invoke(null, methodArgs[0], "Error", System.err)
                }
                "warning" -> if (methodArgs != null && methodArgs.size == 1) {
                    printDiag.invoke(null, methodArgs[0], "Warning", System.err)
                }
                "info" -> if (logInfo && methodArgs != null && methodArgs.size == 1) {
                    printDiag.invoke(null, methodArgs[0], "Info", System.out)
                }
                "modifyDiagnosticsLevel" -> if (methodArgs != null && methodArgs.isNotEmpty()) {
                    return@newProxyInstance methodArgs[0]
                }
            }
            null
        }

        val rootOrigin = originClass.getMethod("root").invoke(null)
        val parseMethod = r8CommandClass.getMethod(
            "parse",
            Array<String>::class.java,
            originClass,
            handlerClass,
        )
        val buildMethod = r8BuilderClass.getMethod("build")
        val runMethod = r8Class.getMethod("run", r8CommandClass)
        try {
            val builder = parseMethod.invoke(null, r8Args.toTypedArray(), rootOrigin, handler)
            val command = buildMethod.invoke(builder)
            runMethod.invoke(null, command)
        } catch (e: InvocationTargetException) {
            val cause = e.cause ?: e
            if (cause.javaClass.name == "com.android.tools.r8.CompilationFailedException") {
                val message = cause.message
                if (!message.isNullOrEmpty()) {
                    System.err.println(message)
                }
                exitProcess(1)
            }
            throw cause
        }
    }
}
