package dev.brahmkshatriya.echo.buildlogic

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
 * Publishes a packaged Echo NanoWasm runtime (`<runtimeId>.zip`) as a content-addressed file on
 * an orphan Git branch (default `runtime`) without creating any Git tags or monolithic index files,
 * using Git plumbing so the caller's working tree and `HEAD` remain untouched.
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
    abstract val runtimeBranch: Property<String>

    @get:Input
    abstract val repoSlug: Property<String>

    @get:Input
    abstract val warmJsDelivr: Property<Boolean>

    @TaskAction
    fun publishRuntime() {
        val pkgDir = runtimePackageDir.get().asFile
        val repoDir = gitWorkingDir.get().asFile
        val remote = remoteName.get().trim().ifEmpty { "origin" }
        val branch = runtimeBranch.get().trim().ifEmpty { "runtime" }
        val slug = repoSlug.get().trim().ifEmpty { "brahmkshatriya/echo" }

        val idFile = pkgDir.resolve("runtime-id.txt")
        require(idFile.isFile && idFile.length() > 0L) { "Missing or empty $idFile" }
        val runtimeId = idFile.readText(Charsets.UTF_8).trim()
        require(RUNTIME_ID_REGEX.matches(runtimeId)) { "Invalid Echo runtimeId: '$runtimeId'" }

        val zipFile = pkgDir.resolve("$runtimeId.zip")
        require(zipFile.isFile && zipFile.length() > 0L) { "Missing or empty $zipFile" }

        val workDir = temporaryDir.apply {
            deleteRecursively()
            mkdirs()
        }
        val gitEnv = buildGitIdentityEnv()

        logger.lifecycle("Publishing Echo runtime $runtimeId.zip to $remote orphan branch '$branch'")
        publishToOrphanRuntimeBranch(
            repoDir = repoDir,
            workDir = workDir,
            gitEnv = gitEnv,
            remote = remote,
            branch = branch,
            runtimeId = runtimeId,
            zipFile = zipFile,
        )
        if (warmJsDelivr.get()) {
            warmJsDelivrCache(slug, runtimeId, branch)
        }
        logger.lifecycle("Done: Echo runtime $runtimeId published on branch '$branch'.")
    }

    private fun publishToOrphanRuntimeBranch(
        repoDir: File,
        workDir: File,
        gitEnv: Map<String, String>,
        remote: String,
        branch: String,
        runtimeId: String,
        zipFile: File,
    ) {
        val zipPath = "$runtimeId.zip"
        val zipBlob = gitHashObject(repoDir, gitEnv, zipFile)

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
            if (parentSha != null &&
                gitExec(
                    repoDir = repoDir,
                    args = listOf("cat-file", "-e", "$parentSha:$zipPath"),
                    extraEnv = gitEnv,
                    ignoreExitValue = true,
                ).exitCode == 0
            ) {
                logger.lifecycle("Echo runtime $zipPath already exists on $remote/$branch; skipping push.")
                return
            }

            val branchIndex = File(workDir, "runtime-$attempt.index").apply { delete() }
            val indexEnv = gitEnv + ("GIT_INDEX_FILE" to branchIndex.absolutePath)
            if (parentSha != null) {
                gitExec(repoDir, listOf("read-tree", parentSha), extraEnv = indexEnv)
            }
            gitExec(
                repoDir = repoDir,
                args = listOf("update-index", "--add", "--cacheinfo", "100644,$zipBlob,$zipPath"),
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
                add("Publish Echo runtime $runtimeId")
            }
            val commitSha = gitExec(repoDir, commitArgs, extraEnv = gitEnv).stdout.trim()
            val pushResult = gitExec(
                repoDir = repoDir,
                args = listOf("push", remote, "$commitSha:refs/heads/$branch"),
                extraEnv = gitEnv,
                ignoreExitValue = true,
            )
            if (pushResult.exitCode == 0) {
                logger.lifecycle("Pushed $zipPath to orphan branch $branch ($commitSha)")
                return
            }
            logger.warn("Push to $branch collided (attempt $attempt/3): ${pushResult.stderr.trim()}")
            Thread.sleep(2_000L)
        }
        throw GradleException("Failed to publish $zipPath to $branch on $remote after 3 attempts")
    }

    private fun warmJsDelivrCache(repoSlug: String, runtimeId: String, branch: String) {
        logger.lifecycle("Refreshing jsDelivr CDN cache for $repoSlug@$branch/$runtimeId.zip...")
        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build()
        val urls = listOf(
            "https://purge.jsdelivr.net/gh/$repoSlug@$branch/$runtimeId.zip" to 15L,
            "https://cdn.jsdelivr.net/gh/$repoSlug@$branch/$runtimeId.zip" to 30L,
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
        description = "Publishes the packaged Echo runtime ZIP to the orphan runtime branch."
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
        runtimeBranch.set(providers.gradleProperty("echoRuntimeBranch").orElse("runtime"))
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
