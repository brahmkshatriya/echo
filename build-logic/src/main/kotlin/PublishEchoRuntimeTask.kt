package dev.brahmkshatriya.echo.buildlogic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import javax.inject.Inject

/**
 * Publishes a packaged Echo NanoWasm runtime (`echo-runtime-<runtimeId>.zip`, `runtime-id.txt`,
 * and `index-entry.json`) to Git as an orphan tag `<runtimeId>` and merges its metadata into
 * `index.json` on an orphan index branch (default `runtime-index`), using Git plumbing so the
 * caller's working tree and `HEAD` remain untouched.
 */
@DisableCachingByDefault(because = "Pushes Git refs to a remote repository and warms CDN caches")
abstract class PublishEchoRuntimeTask : DefaultTask() {
    @get:Inject
    protected abstract val execOperations: ExecOperations

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val runtimePackageDir: DirectoryProperty

    @get:Internal
    abstract val gitWorkingDir: DirectoryProperty

    @get:Input
    abstract val remoteName: Property<String>

    @get:Input
    abstract val indexBranch: Property<String>

    @get:Input
    abstract val repoSlug: Property<String>

    @get:Input
    abstract val warmJsDelivr: Property<Boolean>

    @TaskAction
    fun publishRuntime() {
        val pkgDir = runtimePackageDir.get().asFile
        val repoDir = gitWorkingDir.get().asFile
        val remote = remoteName.get().trim().ifEmpty { "origin" }
        val branch = indexBranch.get().trim().ifEmpty { "runtime-index" }
        val slug = repoSlug.get().trim().ifEmpty { "brahmkshatriya/echo" }

        val idFile = pkgDir.resolve("runtime-id.txt")
        val entryFile = pkgDir.resolve("index-entry.json")
        require(idFile.isFile && idFile.length() > 0L) { "Missing or empty $idFile" }
        require(entryFile.isFile && entryFile.length() > 0L) { "Missing or empty $entryFile" }

        val runtimeId = idFile.readText(Charsets.UTF_8).trim()
        require(RUNTIME_ID_REGEX.matches(runtimeId)) { "Invalid Echo runtimeId: '$runtimeId'" }

        val zipFile = pkgDir.resolve("echo-runtime-$runtimeId.zip")
        require(zipFile.isFile && zipFile.length() > 0L) { "Missing or empty $zipFile" }

        val workDir = temporaryDir.apply {
            deleteRecursively()
            mkdirs()
        }
        val gitEnv = buildGitIdentityEnv()

        logger.lifecycle(
            "Publishing Echo runtime $runtimeId to $remote (orphan tag '$runtimeId' + orphan branch '$branch')",
        )
        publishOrphanRuntimeTag(
            repoDir = repoDir,
            workDir = workDir,
            gitEnv = gitEnv,
            remote = remote,
            runtimeId = runtimeId,
            zipFile = zipFile,
            idFile = idFile,
            entryFile = entryFile,
        )
        updateOrphanIndexBranch(
            repoDir = repoDir,
            workDir = workDir,
            gitEnv = gitEnv,
            remote = remote,
            branch = branch,
            runtimeId = runtimeId,
            entryFile = entryFile,
        )
        if (warmJsDelivr.get()) {
            warmJsDelivrCache(slug, runtimeId, branch)
        }
        logger.lifecycle("Done: Echo runtime $runtimeId published.")
    }

    private fun publishOrphanRuntimeTag(
        repoDir: File,
        workDir: File,
        gitEnv: Map<String, String>,
        remote: String,
        runtimeId: String,
        zipFile: File,
        idFile: File,
        entryFile: File,
    ) {
        val tagExists = gitExec(
            repoDir = repoDir,
            args = listOf("ls-remote", "--exit-code", "--tags", remote, "refs/tags/$runtimeId"),
            extraEnv = gitEnv,
            ignoreExitValue = true,
        ).exitCode == 0
        if (tagExists) {
            logger.lifecycle("Runtime tag $runtimeId already exists on $remote; skipping tag creation.")
            return
        }

        val zipBlob = gitHashObject(repoDir, gitEnv, zipFile)
        val idBlob = gitHashObject(repoDir, gitEnv, idFile)
        val entryBlob = gitHashObject(repoDir, gitEnv, entryFile)
        val tagIndex = File(workDir, "tag.index")
        val indexEnv = gitEnv + ("GIT_INDEX_FILE" to tagIndex.absolutePath)

        gitExec(
            repoDir = repoDir,
            args = listOf(
                "update-index", "--add",
                "--cacheinfo", "100644,$zipBlob,echo-runtime-$runtimeId.zip",
                "--cacheinfo", "100644,$idBlob,runtime-id.txt",
                "--cacheinfo", "100644,$entryBlob,index-entry.json",
            ),
            extraEnv = indexEnv,
        )
        val treeSha = gitExec(repoDir, listOf("write-tree"), extraEnv = indexEnv).stdout.trim()
        val commitSha = gitExec(
            repoDir = repoDir,
            args = listOf("-c", "commit.gpgsign=false", "commit-tree", treeSha, "-m", "Publish Echo runtime $runtimeId"),
            extraEnv = gitEnv,
        ).stdout.trim()
        gitExec(repoDir, listOf("push", remote, "$commitSha:refs/tags/$runtimeId"), extraEnv = gitEnv)
        logger.lifecycle("Pushed orphan runtime tag $runtimeId ($commitSha)")
    }

    private fun updateOrphanIndexBranch(
        repoDir: File,
        workDir: File,
        gitEnv: Map<String, String>,
        remote: String,
        branch: String,
        runtimeId: String,
        entryFile: File,
    ) {
        val entryJson = entryFile.readText(Charsets.UTF_8)
        for (attempt in 1..3) {
            val remoteRef = "refs/remotes/$remote/$branch"
            val fetched = gitExec(
                repoDir = repoDir,
                args = listOf("fetch", "--no-tags", "--depth=1", remote, "refs/heads/$branch:$remoteRef"),
                extraEnv = gitEnv,
                ignoreExitValue = true,
            ).exitCode == 0

            val parentSha = if (fetched) {
                gitExec(repoDir, listOf("rev-parse", remoteRef), extraEnv = gitEnv).stdout.trim()
            } else {
                null
            }
            val existingIndexJson = if (parentSha != null &&
                gitExec(repoDir, listOf("cat-file", "-e", "$parentSha:index.json"), extraEnv = gitEnv, ignoreExitValue = true).exitCode == 0
            ) {
                gitExec(repoDir, listOf("show", "$parentSha:index.json"), extraEnv = gitEnv).stdout
            } else {
                null
            }

            val mergedJson = mergeRuntimeIndexJson(existingIndexJson, entryJson, runtimeId)
            if (existingIndexJson != null && existingIndexJson == mergedJson) {
                logger.lifecycle("index.json on $branch is already up to date for $runtimeId.")
                return
            }

            val mergedFile = File(workDir, "merged-index-$attempt.json").apply {
                writeText(mergedJson, Charsets.UTF_8)
            }
            val indexBlob = gitHashObject(repoDir, gitEnv, mergedFile)
            val branchIndex = File(workDir, "branch-$attempt.index")
            val indexEnv = gitEnv + ("GIT_INDEX_FILE" to branchIndex.absolutePath)
            gitExec(
                repoDir = repoDir,
                args = listOf("update-index", "--add", "--cacheinfo", "100644,$indexBlob,index.json"),
                extraEnv = indexEnv,
            )
            val treeSha = gitExec(repoDir, listOf("write-tree"), extraEnv = indexEnv).stdout.trim()
            val commitArgs = buildList {
                addAll(listOf("-c", "commit.gpgsign=false", "commit-tree", treeSha))
                if (parentSha != null) {
                    add("-p")
                    add(parentSha)
                }
                add("-m")
                add("Update Echo runtime index for $runtimeId")
            }
            val commitSha = gitExec(repoDir, commitArgs, extraEnv = gitEnv).stdout.trim()
            val pushResult = gitExec(
                repoDir = repoDir,
                args = listOf("push", remote, "$commitSha:refs/heads/$branch"),
                extraEnv = gitEnv,
                ignoreExitValue = true,
            )
            if (pushResult.exitCode == 0) {
                logger.lifecycle("Updated orphan branch $branch ($commitSha) with $runtimeId")
                return
            }
            logger.warn("Push to $branch collided (attempt $attempt/3): ${pushResult.stderr.trim()}")
            Thread.sleep(2_000L)
        }
        throw GradleException("Failed to update $branch on $remote after 3 attempts")
    }

    private fun mergeRuntimeIndexJson(
        existingJson: String?,
        entryJson: String,
        expectedRuntimeId: String,
    ): String {
        val entryObj = PRETTY_JSON.parseToJsonElement(entryJson).jsonObject
        val entryRuntimeId = entryObj["runtimeId"]?.jsonPrimitive?.content
        require(entryRuntimeId == expectedRuntimeId) {
            "index-entry.json runtimeId '$entryRuntimeId' does not match runtime-id.txt '$expectedRuntimeId'"
        }
        val existingObj = existingJson?.takeIf(String::isNotBlank)?.let {
            PRETTY_JSON.parseToJsonElement(it).jsonObject
        }
        val schemaVersion = existingObj?.get("schemaVersion")?.jsonPrimitive?.intOrNull ?: 1
        val mergedRuntimes = linkedMapOf<String, JsonObject>()
        existingObj?.get("runtimes")?.jsonObject?.forEach { (key, value) ->
            mergedRuntimes[key] = value.jsonObject
        }
        mergedRuntimes[expectedRuntimeId] = entryObj
        val sortedRuntimes = JsonObject(mergedRuntimes.toSortedMap())
        val root = JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(schemaVersion),
                "runtimes" to sortedRuntimes,
            ),
        )
        return PRETTY_JSON.encodeToString(JsonObject.serializer(), root) + "\n"
    }

    private fun warmJsDelivrCache(repoSlug: String, runtimeId: String, branch: String) {
        logger.lifecycle("Warming jsDelivr CDN cache for $repoSlug@$runtimeId and refreshing @$branch/index.json...")
        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build()
        val urls = listOf(
            "https://cdn.jsdelivr.net/gh/$repoSlug@$runtimeId/echo-runtime-$runtimeId.zip" to 30L,
            "https://purge.jsdelivr.net/gh/$repoSlug@$branch/index.json" to 15L,
            "https://cdn.jsdelivr.net/gh/$repoSlug@$branch/index.json" to 15L,
        )
        for ((url, timeoutSeconds) in urls) {
            try {
                val request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .GET()
                    .build()
                val response = client.send(request, HttpResponse.BodyHandlers.discarding())
                logger.info("jsDelivr warm/purge $url -> HTTP ${response.statusCode()}")
            } catch (error: Exception) {
                logger.info("Best-effort jsDelivr request failed for $url: ${error.message}")
            }
        }
    }

    private fun buildGitIdentityEnv(): Map<String, String> {
        val authorName = System.getenv("GIT_AUTHOR_NAME")?.takeIf(String::isNotBlank) ?: "github-actions[bot]"
        val authorEmail = System.getenv("GIT_AUTHOR_EMAIL")?.takeIf(String::isNotBlank)
            ?: "41898282+github-actions[bot]@users.noreply.github.com"
        return mapOf(
            "GIT_AUTHOR_NAME" to authorName,
            "GIT_AUTHOR_EMAIL" to authorEmail,
            "GIT_COMMITTER_NAME" to (System.getenv("GIT_COMMITTER_NAME")?.takeIf(String::isNotBlank) ?: authorName),
            "GIT_COMMITTER_EMAIL" to (System.getenv("GIT_COMMITTER_EMAIL")?.takeIf(String::isNotBlank) ?: authorEmail),
        )
    }

    private fun gitHashObject(repoDir: File, gitEnv: Map<String, String>, file: File): String =
        gitExec(repoDir, listOf("hash-object", "-w", file.absolutePath), extraEnv = gitEnv).stdout.trim()

    private fun gitExec(
        repoDir: File,
        args: List<String>,
        extraEnv: Map<String, String> = emptyMap(),
        ignoreExitValue: Boolean = false,
    ): GitExecResult {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val result = execOperations.exec {
            workingDir = repoDir
            commandLine(listOf("git") + args)
            environment(extraEnv)
            standardOutput = out
            errorOutput = err
            isIgnoreExitValue = true
        }
        val stdout = out.toString(Charsets.UTF_8)
        val stderr = err.toString(Charsets.UTF_8)
        if (!ignoreExitValue && result.exitValue != 0) {
            throw GradleException(
                "git ${args.joinToString(" ")} failed (exit ${result.exitValue}): ${stderr.ifBlank { stdout }}",
            )
        }
        return GitExecResult(result.exitValue, stdout, stderr)
    }

    private data class GitExecResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
    )

    private companion object {
        val RUNTIME_ID_REGEX = Regex("^rt-[0-9a-f]{16,64}$")
        val PRETTY_JSON = Json { prettyPrint = true }
    }
}

/**
 * Registers the `publishEchoRuntime` task on `:host`, wired to [packageTask] unless
 * `-PechoRuntimeDir=<path>` points at a pre-packaged runtime directory (e.g. downloaded CI artifact).
 */
fun Project.registerPublishEchoRuntimeTask(
    packageTask: TaskProvider<PackageEchoRuntimeTask>,
): TaskProvider<PublishEchoRuntimeTask> =
    tasks.register<PublishEchoRuntimeTask>("publishEchoRuntime") {
        group = "echo"
        description = "Publishes the packaged Echo runtime as an orphan Git tag and updates the runtime-index branch."
        val overrideDir = providers.gradleProperty("echoRuntimeDir").orNull?.trim()?.takeIf(String::isNotEmpty)
        if (overrideDir != null) {
            runtimePackageDir.set(rootProject.file(overrideDir))
        } else {
            runtimePackageDir.set(packageTask.flatMap(PackageEchoRuntimeTask::outputDir))
        }
        val overrideGitDir = providers.gradleProperty("echoRuntimeGitDir").orNull?.trim()?.takeIf(String::isNotEmpty)
        if (overrideGitDir != null) {
            gitWorkingDir.set(rootProject.file(overrideGitDir))
        } else {
            gitWorkingDir.set(rootProject.layout.projectDirectory)
        }
        remoteName.set(providers.gradleProperty("echoRuntimeRemote").orElse("origin"))
        indexBranch.set(providers.gradleProperty("echoRuntimeIndexBranch").orElse("runtime-index"))
        repoSlug.set(
            providers.gradleProperty("echoRuntimeRepoSlug")
                .orElse(providers.environmentVariable("GITHUB_REPOSITORY"))
                .orElse("brahmkshatriya/echo"),
        )
        warmJsDelivr.set(
            providers.gradleProperty("echoRuntimeWarmJsDelivr")
                .map(String::toBoolean)
                .orElse(true),
        )
    }
