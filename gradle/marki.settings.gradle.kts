import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Resolve the locked Git object into a private build tree.
val locked = rootDir.resolve("gradle/marki.lock").readText().trim()
require(locked.matches(Regex("[0-9a-f]{40}")))

fun File.git(vararg args: String): String {
    val command = ProcessBuilder(listOf("git", "-C", absolutePath) + args)
        .redirectErrorStream(true).apply { environment()["GIT_TERMINAL_PROMPT"] = "0" }.start()
    val output = command.inputStream.bufferedReader().use { it.readText() }
    check(command.waitFor() == 0) { "MarkI Git ${args.first()} failed. $output" }
    return output.trim()
}

fun pinnedSource(): File {
    val directory = rootDir.resolve(".deps").apply { mkdirs() }
    val target = directory.resolve("marki-$locked")
    if (!target.exists()) {
        val local = rootDir.resolve("../mark-one-kt").canonicalFile
        val override = providers.gradleProperty("markiRepository").orNull
        val repository = override ?: if (local.isDirectory &&
            runCatching { local.git("rev-parse", "--verify", "$locked^{commit}") }.isSuccess
        ) local.absolutePath else {
            check(!gradle.startParameter.isOffline) {
                "MarkI $locked missing. Supply -PmarkiRepository=/path/to/mark-one-kt or allow online resolution."
            }
            "https://github.com/Hshevin/mark-one-kt.git"
        }
        val stage = Files.createTempDirectory(directory.toPath(), "checkout-").toFile()
        try {
            stage.git("init", "-q")
            stage.git("fetch", "--quiet", "--depth=1", "--no-tags", "--", repository, locked)
            stage.git("checkout", "--quiet", "--detach", "FETCH_HEAD")
            check(stage.git("rev-parse", "HEAD") == locked)
            try {
                Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (problem: java.io.IOException) {
                if (!target.exists()) throw problem
            }
        } finally { stage.deleteRecursively() }
    }
    check(target.git("rev-parse", "HEAD") == locked &&
        target.git("status", "--porcelain", "--untracked-files=normal").isEmpty()) {
        "Changed MarkI checkout at $target. Move it aside to restore the locked dependency."
    }
    return target
}

includeBuild(pinnedSource())
