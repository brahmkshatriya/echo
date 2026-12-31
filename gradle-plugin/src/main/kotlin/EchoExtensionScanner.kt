package dev.brahmkshatriya.echo.gradle

import org.gradle.api.GradleException
import java.io.File

internal enum class ScannedDeclarationKind {
    PROPERTY,
    FUNCTION,
}

internal data class ScannedExtensionDeclaration(
    val id: String,
    val packageName: String,
    val declarationName: String,
    val kind: ScannedDeclarationKind,
    val sourceFile: String,
) {
    val referenceExpression: String
        get() {
            val formattedName = formatKotlinIdentifier(declarationName)
            val fqn = if (packageName.isEmpty()) {
                formattedName
            } else {
                "${formatKotlinPackage(packageName)}.$formattedName"
            }
            return when (kind) {
                ScannedDeclarationKind.PROPERTY -> fqn
                ScannedDeclarationKind.FUNCTION -> "$fqn()"
            }
        }
}

private val SIMPLE_KOTLIN_IDENT_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
private val KOTLIN_HARD_KEYWORDS = setOf(
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun",
    "if", "in", "interface", "is", "null", "object", "package", "return",
    "super", "this", "throw", "true", "try", "typealias", "typeof", "val",
    "var", "when", "while",
)

private fun formatKotlinIdentifier(name: String): String =
    if (SIMPLE_KOTLIN_IDENT_REGEX.matches(name) && name !in KOTLIN_HARD_KEYWORDS) name else "`$name`"

private fun formatKotlinPackage(packageName: String): String =
    packageName.split('.').joinToString(".") { formatKotlinIdentifier(it) }

internal object EchoExtensionScanner {
    internal const val ANNOTATION_PACKAGE = "dev.brahmkshatriya.echo"
    internal const val ANNOTATION_SHORT = "Extension"
    internal const val ANNOTATION_FQN = "$ANNOTATION_PACKAGE.$ANNOTATION_SHORT"

    internal val DECLARATION_MODIFIERS = setOf(
        "public", "private", "internal", "protected",
        "expect", "actual", "final", "open", "abstract", "sealed",
        "const", "lateinit", "override", "inline", "noinline", "crossinline",
        "external", "tailrec", "operator", "infix", "suspend",
        "data", "inner", "value", "enum", "annotation",
    )

    internal val LABEL_PREFIX_KEYWORDS = setOf("return", "break", "continue", "this", "super")

    fun scanAndValidate(
        sourceRoots: Iterable<File>,
        declaredIds: Set<String>,
    ): List<ScannedExtensionDeclaration> {
        val ktFiles = sourceRoots
            .asSequence()
            .filter(File::exists)
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" } }
            .distinctBy { it.canonicalFile.path }
            .sortedBy(File::getAbsolutePath)
            .toList()

        val found = mutableListOf<ScannedExtensionDeclaration>()
        for (file in ktFiles) {
            val text = file.readText()
            if (ANNOTATION_SHORT !in text) continue
            found += scanSource(text, file.absolutePath)
        }

        val duplicateIds = found.groupBy(ScannedExtensionDeclaration::id).filterValues { it.size > 1 }
        if (duplicateIds.isNotEmpty()) {
            val detail = duplicateIds.entries.joinToString("; ") { (key, value) ->
                "'$key' in ${value.joinToString { "${it.sourceFile}:${it.declarationName}" }}"
            }
            throw GradleException("Duplicate @Extension IDs found in Kotlin source: $detail")
        }

        val foundIds = found.mapTo(linkedSetOf(), ScannedExtensionDeclaration::id)
        if (declaredIds.isEmpty() && foundIds.isEmpty()) {
            throw GradleException(
                "At least one echoExtensionRepo { extension(\"<id>\") { ... } } and matching @Extension(\"<id>\") declaration are required",
            )
        }
        val missingInGradle = foundIds - declaredIds
        if (missingInGradle.isNotEmpty()) {
            throw GradleException(
                "@Extension declarations in Kotlin source are missing from Gradle echoExtensionRepo { extension(...) }: " +
                    missingInGradle.sorted().joinToString(),
            )
        }
        val missingInSource = declaredIds - foundIds
        if (missingInSource.isNotEmpty()) {
            throw GradleException(
                "Gradle echoExtensionRepo { extension(...) } declarations have no matching @Extension property/function in source: " +
                    missingInSource.sorted().joinToString(),
            )
        }

        return found.sortedBy(ScannedExtensionDeclaration::id)
    }

    internal fun scanSource(sourceText: String, filePath: String): List<ScannedExtensionDeclaration> {
        if (ANNOTATION_SHORT !in sourceText) return emptyList()
        val tokens = KotlinLexer(sourceText).tokenize()
        return ExtensionSourceScanner(tokens, filePath).scan()
    }
}

private class ExtensionSourceScanner(
    private val tokens: List<Token>,
    private val filePath: String,
) {
    private var index = 0
    private var braceDepth = 0
    private var packageName = ""
    private val matchingShortNames = linkedSetOf<String>()
    private var starImportedEcho = false
    private var overriddenByForeignImport = false
    private val pendingAnnotations = mutableListOf<ParsedAnnotation>()
    private val pendingModifiers = linkedSetOf<String>()
    private val results = mutableListOf<ScannedExtensionDeclaration>()
    private val constStringValues: Map<String, String> = collectTopLevelStringConstants(tokens)

    fun scan(): List<ScannedExtensionDeclaration> {
        while (index < tokens.size) {
            if (braceDepth > 0) {
                scanNestedToken(tokens[index])
            } else {
                scanTopLevelToken(tokens[index])
            }
        }
        return results
    }

    private fun clearPending() {
        pendingAnnotations.clear()
        pendingModifiers.clear()
    }

    private fun rejectAnnotatedTypeDecl(keyword: String) {
        if (findMatchingExtensionAnnotation(pendingAnnotations) != null) {
            throw GradleException(
                "@Extension in $filePath cannot annotate a $keyword; " +
                    "declare it on a top-level val/var or zero-argument fun instead",
            )
        }
    }

    private fun scanNestedToken(tok: Token) {
        when (tok) {
            Token.Symbol('{') -> {
                braceDepth++
                index++
            }
            Token.Symbol('}') -> {
                braceDepth--
                index++
            }
            Token.Symbol('@') -> handleNestedAt()
            else -> index++
        }
    }

    private fun handleNestedAt() {
        val prev = tokens.getOrNull(index - 1) as? Token.Ident
        val isLabelRef = prev != null && !prev.isBackticked && prev.name in EchoExtensionScanner.LABEL_PREFIX_KEYWORDS
        if (isLabelRef) {
            index++
            return
        }
        val nested = mutableListOf<ParsedAnnotation>()
        parseAnnotationConstruct(nested)
        if (findMatchingExtensionAnnotation(nested) != null) {
            throw GradleException(
                "@Extension in $filePath must be declared on a top-level val/var or zero-argument fun " +
                    "(cannot be nested inside a class, object, or function)",
            )
        }
    }

    private fun scanTopLevelToken(tok: Token) {
        when (tok) {
            Token.Newline, Token.Symbol(';') -> index++
            Token.Symbol('{') -> {
                clearPending()
                braceDepth++
                index++
            }
            Token.Symbol('}') -> {
                clearPending()
                index++
            }
            Token.Symbol('@') -> parseAnnotationConstruct(pendingAnnotations)
            is Token.Ident -> handleTopLevelIdent(tok)
            else -> {
                clearPending()
                index++
            }
        }
    }

    private fun handleTopLevelIdent(tok: Token.Ident) {
        if (tok.isBackticked) {
            clearPending()
            index++
            return
        }
        when (tok.name) {
            "package" -> {
                clearPending()
                parsePackageDirective()
            }
            "import" -> {
                clearPending()
                parseImportDirective()
            }
            "val", "var" -> {
                val annos = pendingAnnotations.toList()
                val mods = pendingModifiers.toSet()
                clearPending()
                parseTopLevelProperty(annos, mods)
            }
            "fun" -> {
                val annos = pendingAnnotations.toList()
                val mods = pendingModifiers.toSet()
                clearPending()
                parseTopLevelFunction(annos, mods)
            }
            "class", "interface", "object", "typealias" -> {
                rejectAnnotatedTypeDecl(tok.name)
                clearPending()
                index++
            }
            in EchoExtensionScanner.DECLARATION_MODIFIERS -> {
                pendingModifiers += tok.name
                index++
            }
            else -> {
                clearPending()
                index++
            }
        }
    }

    private fun skipNewlines() {
        while (index < tokens.size && tokens[index] === Token.Newline) index++
    }

    private fun peekNonNewline(start: Int): Int {
        var k = start
        while (k < tokens.size && tokens[k] === Token.Newline) k++
        return k
    }

    private fun skipAngleGroup() {
        if (index >= tokens.size || tokens[index] != Token.Symbol('<')) return
        var depth = 0
        while (index < tokens.size) {
            when (tokens[index++]) {
                Token.Symbol('<') -> depth++
                Token.Symbol('>') -> {
                    depth--
                    if (depth == 0) return
                }
                else -> Unit
            }
        }
    }

    private fun skipBalancedParensAndCollect(out: MutableList<Token>? = null): Boolean {
        if (index >= tokens.size || tokens[index] != Token.Symbol('(')) return false
        var depth = 0
        while (index < tokens.size) {
            when (val tok = tokens[index++]) {
                Token.Symbol('(') -> {
                    if (depth > 0) out?.add(tok)
                    depth++
                }
                Token.Symbol(')') -> {
                    depth--
                    if (depth == 0) return true
                    out?.add(tok)
                }
                else -> if (tok != Token.Newline) out?.add(tok)
            }
        }
        return false
    }

    private fun parseAnnotationArguments(): List<List<Token>> {
        val k = peekNonNewline(index)
        if (k >= tokens.size || tokens[k] != Token.Symbol('(')) return emptyList()
        index = k + 1
        val slices = mutableListOf<List<Token>>()
        val current = mutableListOf<Token>()
        var parenDepth = 0
        var bracketDepth = 0
        var curBraceDepth = 0
        while (index < tokens.size) {
            val tok = tokens[index++]
            val atTop = parenDepth == 0 && bracketDepth == 0 && curBraceDepth == 0
            if (tok == Token.Symbol(')') && atTop) {
                if (current.any { it !== Token.Newline }) {
                    slices += current.filter { it !== Token.Newline }
                }
                return slices
            }
            if (tok == Token.Symbol(',') && atTop) {
                slices += current.filter { it !== Token.Newline }
                current.clear()
                continue
            }
            when (tok) {
                Token.Symbol('(') -> parenDepth++
                Token.Symbol(')') -> if (parenDepth > 0) parenDepth--
                Token.Symbol('[') -> bracketDepth++
                Token.Symbol(']') -> if (bracketDepth > 0) bracketDepth--
                Token.Symbol('{') -> curBraceDepth++
                Token.Symbol('}') -> if (curBraceDepth > 0) curBraceDepth--
                else -> Unit
            }
            current += tok
        }
        return slices
    }

    private fun parseSingleAnnotationEntry(): ParsedAnnotation? {
        skipNewlines()
        val first = tokens.getOrNull(index) as? Token.Ident ?: return null
        val segments = mutableListOf(first.name)
        index++
        while (true) {
            val dotIdx = peekNonNewline(index)
            if (tokens.getOrNull(dotIdx) != Token.Symbol('.')) break
            val nextIdx = peekNonNewline(dotIdx + 1)
            val nextIdent = tokens.getOrNull(nextIdx) as? Token.Ident ?: break
            segments += nextIdent.name
            index = nextIdx + 1
        }
        val afterName = peekNonNewline(index)
        if (tokens.getOrNull(afterName) == Token.Symbol('<')) {
            index = afterName
            skipAngleGroup()
        }
        val args = parseAnnotationArguments()
        return ParsedAnnotation(segments = segments, arguments = args)
    }

    private fun parseAnnotationConstruct(targetList: MutableList<ParsedAnnotation>) {
        index++ // consume '@'
        skipNewlines()
        var target: String? = null
        val maybeTarget = tokens.getOrNull(index) as? Token.Ident
        if (maybeTarget != null && !maybeTarget.isBackticked) {
            val colonIdx = peekNonNewline(index + 1)
            if (tokens.getOrNull(colonIdx) == Token.Symbol(':')) {
                target = maybeTarget.name
                index = colonIdx + 1
                skipNewlines()
            }
        }
        val isFileTarget = target == "file"
        if (tokens.getOrNull(index) != Token.Symbol('[')) {
            val entry = parseSingleAnnotationEntry()
            if (entry != null && !isFileTarget) {
                targetList += entry
            }
            return
        }
        index++
        while (index < tokens.size) {
            skipNewlines()
            if (index >= tokens.size) break
            if (tokens[index] == Token.Symbol(']')) {
                index++
                break
            }
            val entry = parseSingleAnnotationEntry()
            if (entry != null && !isFileTarget) {
                targetList += entry
            } else if (entry == null) {
                index++
            }
        }
    }

    private fun parsePackageDirective() {
        index++
        val parts = mutableListOf<String>()
        while (index < tokens.size) {
            val tok = tokens[index]
            if (tok == Token.Newline || tok == Token.Symbol(';')) {
                index++
                break
            }
            if (tok is Token.Ident) {
                parts += tok.name
            } else if (tok != Token.Symbol('.')) {
                break
            }
            index++
        }
        packageName = parts.joinToString(".")
    }

    private fun parseImportDirective() {
        index++
        val segments = mutableListOf<String>()
        var isStar = false
        var aliasName: String? = null
        while (index < tokens.size) {
            val tok = tokens[index]
            if (tok == Token.Newline || tok == Token.Symbol(';')) {
                index++
                break
            }
            if (tok is Token.Ident && !tok.isBackticked && tok.name == "as") {
                index++
                val aliasTok = tokens.getOrNull(index) as? Token.Ident
                if (aliasTok != null) {
                    aliasName = aliasTok.name
                    index++
                }
                continue
            }
            when (tok) {
                is Token.Ident -> segments += tok.name
                Token.Symbol('*') -> isStar = true
                else -> Unit
            }
            index++
        }
        recordImport(segments, isStar, aliasName)
    }

    private fun recordImport(segments: List<String>, isStar: Boolean, aliasName: String?) {
        val fq = segments.joinToString(".")
        if (fq.isEmpty()) return
        if (isStar) {
            if (fq == EchoExtensionScanner.ANNOTATION_PACKAGE) {
                starImportedEcho = true
            }
            return
        }
        val importedShort = aliasName ?: segments.last()
        if (fq == EchoExtensionScanner.ANNOTATION_FQN) {
            matchingShortNames += importedShort
        } else if (importedShort == EchoExtensionScanner.ANNOTATION_SHORT) {
            overriddenByForeignImport = true
        }
    }

    private fun effectiveShortNames(): Set<String> = buildSet {
        addAll(matchingShortNames)
        if ((starImportedEcho || packageName == EchoExtensionScanner.ANNOTATION_PACKAGE) && !overriddenByForeignImport) {
            add(EchoExtensionScanner.ANNOTATION_SHORT)
        }
    }

    private fun findMatchingExtensionAnnotation(annos: List<ParsedAnnotation>): ParsedAnnotation? {
        val shortNames = effectiveShortNames()
        for (ann in annos) {
            if (ann.fqn == EchoExtensionScanner.ANNOTATION_FQN) return ann
            if (ann.segments.size == 1 && ann.segments[0] in shortNames) return ann
        }
        return null
    }

    private fun parseTopLevelProperty(annos: List<ParsedAnnotation>, modifiers: Set<String>) {
        index++ // consume val/var
        skipNewlines()
        if (tokens.getOrNull(index) == Token.Symbol('<')) {
            skipAngleGroup()
        }
        val headerTokens = readPropertyHeaderTokens()
        val extAnn = findMatchingExtensionAnnotation(annos) ?: return
        val propName = (headerTokens.lastOrNull { it is Token.Ident } as? Token.Ident)?.name
            ?: throw GradleException("Unnamed @Extension property in $filePath")
        if (headerTokens.any { it == Token.Symbol('.') }) {
            throw GradleException("@Extension property '$propName' in $filePath cannot have a receiver")
        }
        validateAccessibleDeclaration(propName, modifiers)
        val id = extractAnnotationId(extAnn, propName)
        results += ScannedExtensionDeclaration(
            id = id,
            packageName = packageName,
            declarationName = propName,
            kind = ScannedDeclarationKind.PROPERTY,
            sourceFile = filePath,
        )
    }

    private fun readPropertyHeaderTokens(): List<Token> {
        val headerTokens = mutableListOf<Token>()
        var parenDepth = 0
        var bracketDepth = 0
        var angleDepth = 0
        while (index < tokens.size) {
            val tok = tokens[index]
            val atTop = parenDepth == 0 && bracketDepth == 0 && angleDepth == 0
            if (atTop && isPropertyHeaderTerminator(tok)) break
            when (tok) {
                Token.Symbol('(') -> parenDepth++
                Token.Symbol(')') -> if (parenDepth > 0) parenDepth--
                Token.Symbol('[') -> bracketDepth++
                Token.Symbol(']') -> if (bracketDepth > 0) bracketDepth--
                Token.Symbol('<') -> angleDepth++
                Token.Symbol('>') -> if (angleDepth > 0) angleDepth--
                else -> if (atTop && tok != Token.Newline) headerTokens += tok
            }
            index++
        }
        return headerTokens
    }

    private fun isPropertyHeaderTerminator(tok: Token): Boolean = when (tok) {
        Token.Newline, Token.Symbol(':'), Token.Symbol('='), Token.Symbol(';'), Token.Symbol('{') -> true
        is Token.Ident -> !tok.isBackticked && tok.name == "by"
        else -> false
    }

    private fun parseTopLevelFunction(annos: List<ParsedAnnotation>, modifiers: Set<String>) {
        index++ // consume fun
        skipNewlines()
        val maybeInterface = tokens.getOrNull(index) as? Token.Ident
        if (maybeInterface != null && !maybeInterface.isBackticked && maybeInterface.name == "interface") {
            index++
            return
        }
        if (tokens.getOrNull(index) == Token.Symbol('<')) {
            skipAngleGroup()
        }
        val headerTokens = mutableListOf<Token>()
        val paramTokens = mutableListOf<Token>()
        var hasReceiver = false
        var foundParamList = false
        while (index < tokens.size) {
            skipNewlines()
            val tok = tokens.getOrNull(index) ?: break
            if (tok == Token.Symbol('{') || tok == Token.Symbol(';') || tok == Token.Symbol('=')) break
            if (tok == Token.Symbol('<')) {
                skipAngleGroup()
                continue
            }
            if (tok != Token.Symbol('(')) {
                if (tok == Token.Symbol('.')) hasReceiver = true
                headerTokens += tok
                index++
                continue
            }
            val candidateParams = mutableListOf<Token>()
            if (!skipBalancedParensAndCollect(candidateParams)) break
            if (isFollowedByReceiverDot()) {
                hasReceiver = true
            } else {
                paramTokens += candidateParams
                foundParamList = true
                break
            }
        }
        val extAnn = findMatchingExtensionAnnotation(annos) ?: return
        val fnName = (headerTokens.lastOrNull { it is Token.Ident } as? Token.Ident)?.name
            ?: throw GradleException("Unnamed @Extension function in $filePath")
        if (hasReceiver) {
            throw GradleException("@Extension function '$fnName' in $filePath cannot have a receiver")
        }
        if (foundParamList && paramTokens.isNotEmpty()) {
            throw GradleException("@Extension function '$fnName' in $filePath must have zero parameters")
        }
        validateAccessibleDeclaration(fnName, modifiers)
        val id = extractAnnotationId(extAnn, fnName)
        results += ScannedExtensionDeclaration(
            id = id,
            packageName = packageName,
            declarationName = fnName,
            kind = ScannedDeclarationKind.FUNCTION,
            sourceFile = filePath,
        )
    }

    private fun isFollowedByReceiverDot(): Boolean {
        var peek = peekNonNewline(index)
        while (tokens.getOrNull(peek) == Token.Other("?")) {
            peek = peekNonNewline(peek + 1)
        }
        return tokens.getOrNull(peek) == Token.Symbol('.')
    }

    private fun validateAccessibleDeclaration(name: String, modifiers: Set<String>) {
        if ("private" in modifiers) {
            throw GradleException(
                "@Extension declaration '$name' in $filePath cannot be private; " +
                    "GeneratedEchoBundle must be able to reference it (use public or internal)",
            )
        }
        if (packageName.isEmpty()) {
            throw GradleException(
                "@Extension declaration '$name' in $filePath must declare a non-empty Kotlin package " +
                    "(root-package declarations cannot be referenced from generated package code)",
            )
        }
    }

    private fun extractAnnotationId(annotation: ParsedAnnotation, defaultName: String): String {
        val args = annotation.arguments
        if (args.isEmpty()) return defaultName
        if (args.size > 1) {
            throw GradleException("@Extension in $filePath accepts at most one id argument")
        }
        val arg = args.single()
        val expr = if (arg.size >= 2 && arg[0] is Token.Ident && arg[1] == Token.Symbol('=')) {
            val argName = (arg[0] as Token.Ident).name
            if (argName != "id") {
                throw GradleException("Unknown @Extension argument '$argName' in $filePath")
            }
            arg.drop(2)
        } else {
            arg
        }
        if (expr.isEmpty()) {
            throw GradleException("@Extension id in $filePath must be a string literal")
        }
        val single = expr.singleOrNull()
        if (single is Token.StringLiteral) {
            if (single.hasInterpolation) {
                throw GradleException("@Extension id in $filePath cannot use string interpolation")
            }
            return single.value.ifBlank { defaultName }
        }
        if (single is Token.Ident) {
            val resolved = constStringValues[single.name]
            if (resolved != null) {
                return resolved.ifBlank { defaultName }
            }
        }
        throw GradleException(
            "@Extension id in $filePath must be a constant string literal or top-level const val in the same file, " +
                "found '${expr.joinToString("") { it.describe() }}'",
        )
    }
}

private fun collectTopLevelStringConstants(tokens: List<Token>): Map<String, String> {
    val result = linkedMapOf<String, String>()
    var i = 0
    var depth = 0
    var sawConst = false
    while (i < tokens.size) {
        val tok = tokens[i]
        when {
            tok == Token.Symbol('{') -> {
                depth++
                sawConst = false
                i++
            }
            tok == Token.Symbol('}') -> {
                if (depth > 0) depth--
                sawConst = false
                i++
            }
            depth > 0 -> i++
            tok === Token.Newline || tok == Token.Symbol(';') -> {
                i++
            }
            tok is Token.Ident && !tok.isBackticked && tok.name == "const" -> {
                sawConst = true
                i++
            }
            tok is Token.Ident && !tok.isBackticked && tok.name == "val" && sawConst -> {
                sawConst = false
                i = parseTopLevelConstString(tokens, i + 1, result)
            }
            tok is Token.Ident && !tok.isBackticked && tok.name in EchoExtensionScanner.DECLARATION_MODIFIERS -> {
                i++
            }
            else -> {
                sawConst = false
                i++
            }
        }
    }
    return result
}

private fun parseTopLevelConstString(
    tokens: List<Token>,
    startIndex: Int,
    out: MutableMap<String, String>,
): Int {
    var i = startIndex
    while (i < tokens.size && tokens[i] === Token.Newline) i++
    val nameTok = tokens.getOrNull(i) as? Token.Ident ?: return i + 1
    i++
    while (i < tokens.size && tokens[i] != Token.Symbol('=') && tokens[i] != Token.Symbol('{') && tokens[i] != Token.Symbol(';')) {
        i++
    }
    if (tokens.getOrNull(i) != Token.Symbol('=')) return i
    i++
    while (i < tokens.size && tokens[i] === Token.Newline) i++
    val lit = tokens.getOrNull(i) as? Token.StringLiteral
    if (lit != null && !lit.hasInterpolation) {
        val afterLit = tokens.getOrNull(i + 1)
        if (afterLit == null || afterLit === Token.Newline || afterLit == Token.Symbol(';')) {
            out[nameTok.name] = lit.value
        }
    }
    return i + 1
}

private data class ParsedAnnotation(
    val segments: List<String>,
    val arguments: List<List<Token>>,
) {
    val fqn: String get() = segments.joinToString(".")
}

private sealed interface Token {
    data object Newline : Token
    data class Ident(val name: String, val isBackticked: Boolean) : Token
    data class StringLiteral(val value: String, val hasInterpolation: Boolean) : Token
    data class Symbol(val ch: Char) : Token
    data class Other(val text: String) : Token

    fun describe(): String = when (this) {
        Newline -> "\\n"
        is Ident -> name
        is StringLiteral -> "\"$value\""
        is Symbol -> ch.toString()
        is Other -> text
    }
}

private class KotlinLexer(private val src: String) {
    private val len = src.length
    private var i = 0

    fun tokenize(): List<Token> {
        val result = mutableListOf<Token>()
        while (i < len) {
            val c = src[i]
            when {
                c == '\r' -> {
                    i++
                    if (i < len && src[i] == '\n') i++
                    result += Token.Newline
                }
                c == '\n' -> {
                    i++
                    result += Token.Newline
                }
                c.isWhitespace() -> i++
                c == '/' && i + 1 < len && src[i + 1] == '/' -> skipLineComment()
                c == '/' && i + 1 < len && src[i + 1] == '*' -> skipBlockComment()
                c == '$' && peekMultiDollarPrefixLen() > 0 -> result += readMultiDollarString()
                c == '"' && src.startsWith("\"\"\"", i) -> result += readRawString(interpolationPrefixLen = 1)
                c == '"' -> result += readNormalString(interpolationPrefixLen = 1)
                c == '\'' -> {
                    skipCharLiteral()
                    result += Token.Other("'char'")
                }
                c == '`' -> result += readBacktickIdent()
                isIdentStart(c) -> result += readIdent()
                c in SYMBOLS -> {
                    result += Token.Symbol(c)
                    i++
                }
                else -> {
                    result += Token.Other(c.toString())
                    i++
                }
            }
        }
        return result
    }

    private fun peekMultiDollarPrefixLen(): Int {
        var count = 0
        while (i + count < len && src[i + count] == '$') {
            count++
        }
        return if (count > 0 && i + count < len && src[i + count] == '"') count else 0
    }

    private fun readMultiDollarString(): Token.StringLiteral {
        val prefixLen = peekMultiDollarPrefixLen()
        i += prefixLen
        return if (src.startsWith("\"\"\"", i)) {
            readRawString(interpolationPrefixLen = prefixLen)
        } else {
            readNormalString(interpolationPrefixLen = prefixLen)
        }
    }

    private fun skipLineComment() {
        i += 2
        while (i < len && src[i] != '\n' && src[i] != '\r') {
            i++
        }
    }

    private fun skipBlockComment() {
        i += 2
        var depth = 1
        while (i < len && depth > 0) {
            if (src[i] == '/' && i + 1 < len && src[i + 1] == '*') {
                depth++
                i += 2
            } else if (src[i] == '*' && i + 1 < len && src[i + 1] == '/') {
                depth--
                i += 2
            } else {
                i++
            }
        }
    }

    private fun readNormalString(interpolationPrefixLen: Int): Token.StringLiteral {
        i++ // skip opening "
        val sb = StringBuilder()
        var hasInterpolation = false
        while (i < len) {
            when (val c = src[i]) {
                '"' -> {
                    i++
                    return Token.StringLiteral(sb.toString(), hasInterpolation)
                }
                '\\' -> readEscapeSequence(sb)
                '$' -> {
                    if (consumeDollarInterpolation(interpolationPrefixLen, sb)) {
                        hasInterpolation = true
                    }
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return Token.StringLiteral(sb.toString(), hasInterpolation)
    }

    private fun readEscapeSequence(sb: StringBuilder) {
        i++ // skip '\'
        if (i >= len) return
        when (val esc = src[i++]) {
            'n' -> sb.append('\n')
            'r' -> sb.append('\r')
            't' -> sb.append('\t')
            'b' -> sb.append('\b')
            '"' -> sb.append('"')
            '\'' -> sb.append('\'')
            '\\' -> sb.append('\\')
            '$' -> sb.append('$')
            'u' -> {
                val hex = if (i + 4 <= len) src.substring(i, i + 4) else null
                val code = hex?.toIntOrNull(16)
                if (code != null) {
                    sb.append(code.toChar())
                    i += 4
                } else {
                    sb.append('u')
                }
            }
            else -> sb.append(esc)
        }
    }

    private fun readRawString(interpolationPrefixLen: Int): Token.StringLiteral {
        i += 3 // skip """
        val sb = StringBuilder()
        var hasInterpolation = false
        while (i < len) {
            if (src.startsWith("\"\"\"", i)) {
                var quotes = 0
                while (i + quotes < len && src[i + quotes] == '"') {
                    quotes++
                }
                repeat(quotes - 3) { sb.append('"') }
                i += quotes
                return Token.StringLiteral(sb.toString(), hasInterpolation)
            }
            if (src[i] == '$') {
                if (consumeDollarInterpolation(interpolationPrefixLen, sb)) {
                    hasInterpolation = true
                }
            } else {
                sb.append(src[i])
                i++
            }
        }
        return Token.StringLiteral(sb.toString(), hasInterpolation)
    }

    private fun consumeDollarInterpolation(prefixLen: Int, sb: StringBuilder): Boolean {
        var runLen = 0
        while (i + runLen < len && src[i + runLen] == '$') {
            runLen++
        }
        val nextPos = i + runLen
        val nextChar = if (nextPos < len) src[nextPos] else null
        val startsTemplate = runLen >= prefixLen &&
            nextChar != null &&
            (nextChar == '{' || nextChar == '`' || isIdentStart(nextChar))
        if (!startsTemplate) {
            repeat(runLen) { sb.append('$') }
            i += runLen
            return false
        }
        repeat(runLen - prefixLen) { sb.append('$') }
        i = nextPos
        if (nextChar == '{') {
            i++
            skipTemplateBlock()
        } else if (nextChar == '`') {
            readBacktickIdent()
        } else {
            readIdent()
        }
        return true
    }

    private fun skipTemplateBlock() {
        var depth = 1
        while (i < len && depth > 0) {
            when (src[i]) {
                '/' -> when {
                    i + 1 < len && src[i + 1] == '/' -> skipLineComment()
                    i + 1 < len && src[i + 1] == '*' -> skipBlockComment()
                    else -> i++
                }
                '$' -> if (peekMultiDollarPrefixLen() > 0) readMultiDollarString() else i++
                '"' -> if (src.startsWith("\"\"\"", i)) readRawString(1) else readNormalString(1)
                '\'' -> skipCharLiteral()
                '`' -> readBacktickIdent()
                '{' -> {
                    depth++
                    i++
                }
                '}' -> {
                    depth--
                    i++
                }
                else -> i++
            }
        }
    }

    private fun skipCharLiteral() {
        i++ // skip '
        while (i < len) {
            when (src[i++]) {
                '\\' -> if (i < len) i++
                '\'', '\n', '\r' -> return
            }
        }
    }

    private fun readBacktickIdent(): Token.Ident {
        i++ // skip opening `
        val start = i
        while (i < len && src[i] != '`') {
            i++
        }
        val name = src.substring(start, i)
        if (i < len && src[i] == '`') i++
        return Token.Ident(name, isBackticked = true)
    }

    private fun readIdent(): Token.Ident {
        val start = i
        while (i < len && isIdentPart(src[i])) {
            i++
        }
        return Token.Ident(src.substring(start, i), isBackticked = false)
    }

    private companion object {
        val SYMBOLS = charArrayOf('@', '(', ')', '{', '}', '[', ']', '.', ',', ':', '=', '<', '>', '*', ';')

        fun isIdentStart(c: Char): Boolean = c == '_' || c.isLetter()
        fun isIdentPart(c: Char): Boolean = c == '_' || c.isLetterOrDigit()
    }
}
