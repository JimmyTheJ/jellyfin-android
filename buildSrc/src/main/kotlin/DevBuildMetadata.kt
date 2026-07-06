import org.gradle.api.Project
import java.io.File
import java.time.Instant
import java.util.Properties

/**
 * Local dev build versioning under `%USERPROFILE%\.jellyfin-android-dev\` (not in git).
 *
 * - [VERSION_FILE]: version used for the next Gradle build (auto-incremented after each dev APK)
 * - [LAST_BUILD_FILE]: metadata for the most recently produced dev APK
 */
object DevBuildMetadata {
    const val DIR_NAME = ".jellyfin-android-dev"
    const val VERSION_FILE = "version.properties"
    const val LAST_BUILD_FILE = "last-build.properties"

    private const val INITIAL_DEV_VERSION = "0.0.0-dev.2"

    fun userDir(): File = File(System.getProperty("user.home"), DIR_NAME)

    fun versionFile(): File = userDir().resolve(VERSION_FILE)

    fun lastBuildFile(): File = userDir().resolve(LAST_BUILD_FILE)

    fun loadVersionName(): String? =
        loadProperties(versionFile())?.getProperty("versionName")?.removePrefix("v")

    fun ensureVersionFile(project: Project, versionName: String = INITIAL_DEV_VERSION) {
        if (versionFile().exists()) return
        userDir().mkdirs()
        writeVersionName(versionName)
        project.logger.lifecycle("Created ${versionFile().absolutePath} with version $versionName")
    }

    fun recordDevBuild(
        project: Project,
        versionName: String,
        versionCode: Int,
        apkFile: File,
        variant: String,
        flavor: String,
    ) {
        userDir().mkdirs()

        val gitCommit = runCatching {
            project.providers.exec {
                commandLine("git", "rev-parse", "--short", "HEAD")
            }.standardOutput.asText.get().trim()
        }.getOrElse { "unknown" }

        val lastBuild = Properties().apply {
            setProperty("versionName", versionName)
            setProperty("versionCode", versionCode.toString())
            setProperty("apkFileName", apkFile.name)
            setProperty("apkPath", apkFile.absolutePath)
            setProperty("variant", variant)
            setProperty("flavor", flavor)
            setProperty("gitCommit", gitCommit)
            setProperty("builtAt", Instant.now().toString())
        }

        lastBuildFile().outputStream().use { stream ->
            lastBuild.store(stream, "Last jellyfin-android dev APK build")
        }

        val nextVersion = bumpDevVersion(versionName)
        writeVersionName(nextVersion)

        project.logger.lifecycle("Recorded dev build $versionName -> ${lastBuildFile().absolutePath}")
        project.logger.lifecycle("Next dev build version: $nextVersion (${versionFile().absolutePath})")
    }

    private fun writeVersionName(versionName: String) {
        val props = Properties().apply {
            setProperty("versionName", versionName)
        }
        versionFile().outputStream().use { stream ->
            props.store(stream, "Local dev APK version for jellyfin-android (not in git)")
        }
    }

    private fun loadProperties(file: File): Properties? {
        if (!file.isFile) return null
        return Properties().apply {
            file.inputStream().use { load(it) }
        }
    }

    /**
     * `0.0.0-dev.2` -> `0.0.0-dev.3`; appends `-dev.1` when no dev suffix exists.
     */
    fun bumpDevVersion(versionName: String): String {
        val match = Regex("""^(.*-dev\.)(\d+)$""").find(versionName) ?: return "$versionName-dev.1"
        val (prefix, build) = match.destructured
        return "$prefix${build.toInt() + 1}"
    }
}
