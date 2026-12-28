package online.raketa.routeindex

import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.openapi.project.Project

/**
 * Runs features with the Behat configuration of the Raketa IDE (a test tree, rerun of failed scenarios), or without
 * its plugin as a PHP script through [CommandLauncher].
 */
internal object BehatLauncher {
    private const val CONFIGURATION_TYPE_ID = "RaketaBehat"

    fun run(project: Project, run: BehatRun, title: String) {
        val name = "Behat: $title (${run.project.app})"
        val type = phpScriptConfigurationType(CONFIGURATION_TYPE_ID)
        val settings = if (type != null) behatConfiguration(project, type, name, run) else scriptConfiguration(project, name, run)
        if (settings == null) return
        RunManager.getInstance(project).selectedConfiguration = settings
        ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
    }

    private fun behatConfiguration(project: Project, type: ConfigurationType, name: String, run: BehatRun): RunnerAndConfigurationSettings? {
        val base = project.basePath ?: return null
        val runManager = RunManager.getInstance(project)
        val existing = runManager.findConfigurationByTypeAndName(type, name)
        val settings = existing ?: runManager.createConfiguration(name, type.configurationFactories.first())
        val state = configurationState(settings.configuration)
        PhpScriptOptions(state).apply {
            setOption("workingDirectory", "$base/${run.project.workingDirectory}")
            setOption("configFile", run.project.configFile)
            // testPath holds a single path, so all of them go to the arguments.
            arguments = run.paths
        }
        settings.configuration.readExternal(state)
        if (existing == null) runManager.setTemporaryConfiguration(settings)
        return settings
    }

    private fun scriptConfiguration(project: Project, name: String, run: BehatRun): RunnerAndConfigurationSettings? {
        val command = ConsoleCommand(name, emptyList(), "", false, null, null, 0, emptyList(), listOf(run.project.executable))
        val target = CommandRunTarget(command, run.project.executable, run.project.workingDirectory)
        val configuration = CommandLauncher.configuration(project, target) ?: return null
        configuration.arguments = "--config=${run.project.configFile} --no-interaction ${run.paths}"
        return configuration.settings
    }
}
