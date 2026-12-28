package online.raketa.routeindex

import com.intellij.util.execution.ParametersListUtil

/** A behat setup of the monorepo. [workingDirectory] and [executable] are project-relative, [configFile] is relative to [workingDirectory]. */
data class BehatProject(val workingDirectory: String, val configFile: String, val executable: String) {
    /** The app the setup belongs to: `app/raketa`, `api/avia`. */
    val app: String
        get() = executable.removeSuffix("/$EXECUTABLE")

    companion object {
        private const val EXECUTABLE = "vendor/bin/behat"
        private val CONFIG_NAMES = listOf("behat.yml", "behat.yml.dist", "behat.dist.yml", "behat.yaml", "behat.php", "behat.dist.php")

        /** The nearest setup above [feature]; [isFile] checks a project-relative path. */
        fun locate(feature: String, isFile: (String) -> Boolean): BehatProject? {
            // app/light has no setup of its own: its features are a suite of app/raketa.
            val start = if (feature.startsWith("app/light/")) "app/raketa" else feature.substringBeforeLast('/', "")
            for (directory in ancestors(start)) {
                for (name in CONFIG_NAMES) {
                    val (workingDirectory, config) = when {
                        isFile("$directory/$name") -> directory to name
                        isFile("$directory/config/$name") -> directory to "config/$name"
                        isFile("$directory/features/$name") -> "$directory/features" to name
                        else -> continue
                    }
                    val executable = ancestors(workingDirectory).map { "$it/$EXECUTABLE" }.firstOrNull(isFile) ?: return null
                    return BehatProject(workingDirectory, config, executable)
                }
            }
            return null
        }

        private fun ancestors(directory: String): Sequence<String> =
            generateSequence(directory) { it.substringBeforeLast('/', "") }.takeWhile { it.isNotEmpty() }
    }
}

/** One behat process over [files], project-relative features of the same [project]. */
data class BehatRun(val project: BehatProject, val files: List<String>) {
    /** The features as behat arguments, relative to the working directory so that they are valid in the container too. */
    val paths: String
        get() = ParametersListUtil.join(files.map { relative(project.workingDirectory, it) })

    companion object {
        /** Splits [files] by behat setup: features of different apps can't share a process. */
        fun of(files: Collection<String>, isFile: (String) -> Boolean): List<BehatRun> =
            files.distinct()
                .mapNotNull { file -> BehatProject.locate(file, isFile)?.let { it to file } }
                .groupBy({ it.first }, { it.second })
                .map { (project, features) -> BehatRun(project, features) }

        private fun relative(base: String, path: String): String {
            val from = base.split('/')
            val to = path.split('/')
            val common = from.zip(to).takeWhile { (a, b) -> a == b }.size
            return (List(from.size - common) { ".." } + to.drop(common)).joinToString("/")
        }
    }
}
