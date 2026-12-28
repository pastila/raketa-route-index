package online.raketa.routeindex

import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupFactory.ActionSelectionAid
import com.intellij.psi.PsiElement
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.awt.RelativePoint
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.concurrent.Callable
import javax.swing.JList

/**
 * An icon on every controller method in the index — the reverse of the URL search. The tooltip lists its
 * routes; a click offers to copy each URL (local stand host) or path, to go to where the route is declared,
 * and to find the behat steps that call it and run their features.
 */
class RouteLineMarkerProvider : LineMarkerProvider, DumbAware {
    override fun getLineMarkerInfo(element: PsiElement): LineMarkerInfo<*>? {
        val targets = routesAt(element)
        if (targets.isEmpty()) return null

        return LineMarkerInfo(
            element,
            element.textRange,
            AllIcons.Nodes.PpWeb,
            { _ -> targets.joinToString("<br>") { RouteTarget.title(it) } },
            { event, elt ->
                // Re-read on click: the index may have been rebuilt since the marker was drawn.
                val current = routesAt(elt).ifEmpty { targets }
                JBPopupFactory.getInstance()
                    .createActionGroupPopup(null, actions(elt.project, current), DataManager.getInstance().getDataContext(event.component), ActionSelectionAid.SPEEDSEARCH, false)
                    .show(RelativePoint(event))
            },
            GutterIconRenderer.Alignment.LEFT,
            { "Raketa route" },
        )
    }

    companion object {
        /**
         * The routes whose icon goes on [element]: for the name leaf of `function name` the routes of that method,
         * for `class Name` the routes whose method is not in the file.
         */
        fun routesAt(element: PsiElement): List<Route> {
            if (element.firstChild != null) return emptyList()
            val name = element.text
            if (name.isEmpty() || !name[0].isJavaIdentifierStart()) return emptyList()
            val keyword = PsiTreeUtil.prevVisibleLeaf(element)?.text
            if (keyword != "function" && keyword != "class") return emptyList()
            val file = relativePath(element.project, element) ?: return emptyList()
            val routes = RouteIndex.getInstance(element.project).snapshot()?.routes?.map { it.route } ?: return emptyList()
            return if (keyword == "function") {
                RouteTarget.forMethod(routes, file, name)
            } else {
                RouteTarget.forClass(routes, file, name, element.containingFile?.text.orEmpty())
            }
        }

        private fun relativePath(project: Project, element: PsiElement): String? {
            val base = project.basePath ?: return null
            val path = element.containingFile?.virtualFile?.path ?: return null
            return path.takeIf { it.startsWith("$base/") }?.removePrefix("$base/")
        }
    }

    private fun actions(project: Project, routes: List<Route>): DefaultActionGroup {
        val group = DefaultActionGroup()
        for (route in routes) {
            if (routes.size > 1) group.add(Separator.create(RouteTarget.title(route)))
            val url = RouteTarget.url(route)
            group.add(CopyAction("Копировать URL $url", url))
            val path = RouteTarget.displayPath(route.path)
            if (path != url) group.add(CopyAction("Копировать путь $path", path))
            route.declarationFile?.let { file ->
                group.add(object : AnAction("Перейти к объявлению ${file.substringAfterLast('/')}:${route.declarationLine}", file, AllIcons.Actions.Forward), DumbAware {
                    override fun getActionUpdateThread() = ActionUpdateThread.BGT
                    override fun actionPerformed(e: AnActionEvent) = RouteSearchContributor.navigate(project, file, route.declarationLine)
                })
            }
        }
        group.add(Separator.create())
        group.add(object : AnAction("Найти в feature-файлах", null, AllIcons.Actions.Find), DumbAware {
            override fun getActionUpdateThread() = ActionUpdateThread.BGT
            override fun actionPerformed(e: AnActionEvent) = findUsages(project, routes)
        })
        return group
    }

    private class CopyAction(text: String, private val value: String) : AnAction(text, null, AllIcons.Actions.Copy), DumbAware {
        override fun getActionUpdateThread() = ActionUpdateThread.BGT
        override fun actionPerformed(e: AnActionEvent) = CopyPasteManager.getInstance().setContents(StringSelection(value))
    }

    private fun findUsages(project: Project, targets: List<Route>) {
        val base = project.basePath ?: return
        val routes = RouteIndex.getInstance(project).snapshot()?.routes ?: return
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Поиск маршрута в feature-файлах", true) {
            private var usages: List<FeatureUsages.Usage> = emptyList()
            private var runs: List<BehatRun> = emptyList()

            override fun run(indicator: ProgressIndicator) {
                val files = ReadAction.nonBlocking(Callable {
                    FilenameIndex.getAllFilesByExt(project, "feature", GlobalSearchScope.projectScope(project)).toList()
                }).inSmartMode(project).wrapProgress(indicator).executeSynchronously()
                    .filter { it.path.startsWith("$base/") && !it.path.contains("/vendor/") }
                indicator.isIndeterminate = false
                usages = files.flatMapIndexed { i, vFile ->
                    indicator.checkCanceled()
                    indicator.fraction = i.toDouble() / files.size
                    val text = runCatching { String(vFile.contentsToByteArray(), vFile.charset) }.getOrNull() ?: return@flatMapIndexed emptyList()
                    FeatureUsages.inFile(routes, targets, vFile.path.removePrefix("$base/"), text)
                }.sortedWith(compareBy({ it.file }, { it.line }))
                runs = BehatRun.of(usages.map { it.file }) { File(base, it).isFile }
            }

            override fun onSuccess() = showUsages(project, targets, usages, runs)
        })
    }

    private fun showUsages(project: Project, targets: List<Route>, usages: List<FeatureUsages.Usage>, runs: List<BehatRun>) {
        if (usages.isEmpty()) {
            NotificationGroupManager.getInstance().getNotificationGroup("Raketa Routes")
                .createNotification("Маршрут не вызывается в feature-файлах", targets.joinToString("<br>") { RouteTarget.title(it) }, NotificationType.INFORMATION)
                .notify(project)
            return
        }
        if (usages.size == 1) {
            usages.single().let { RouteSearchContributor.navigate(project, it.file, it.line) }
            return
        }
        JBPopupFactory.getInstance()
            .createPopupChooserBuilder(runs.map { FeatureRow.Run(it, runs.size > 1) } + usages.map { FeatureRow.Step(it) })
            .setTitle("Feature-файлы: ${usages.size} (${usages.map { it.file }.distinct().size} файлов)")
            .setRenderer(object : ColoredListCellRenderer<FeatureRow>() {
                override fun customizeCellRenderer(list: JList<out FeatureRow>, row: FeatureRow, index: Int, selected: Boolean, hasFocus: Boolean) {
                    when (row) {
                        is FeatureRow.Run -> {
                            icon = AllIcons.Actions.Execute
                            append(row.text, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                        }
                        is FeatureRow.Step -> {
                            val usage = row.usage
                            append("${usage.file.substringAfterLast("/Features/").substringAfterLast("/features/")}:${usage.line}  ")
                            append(usage.text, SimpleTextAttributes.GRAYED_ATTRIBUTES)
                        }
                    }
                }
            })
            .setNamerForFiltering { it.text }
            .setItemChosenCallback { row ->
                when (row) {
                    is FeatureRow.Run -> BehatLauncher.run(project, row.run, RouteTarget.title(targets.first()))
                    is FeatureRow.Step -> RouteSearchContributor.navigate(project, row.usage.file, row.usage.line)
                }
            }
            .createPopup()
            .showInFocusCenter()
    }

    private sealed interface FeatureRow {
        val text: String

        class Run(val run: BehatRun, severalApps: Boolean) : FeatureRow {
            override val text = "Запустить все" + (if (severalApps) " в ${run.project.app}" else "") + " (файлов: ${run.files.size})"
        }

        class Step(val usage: FeatureUsages.Usage) : FeatureRow {
            override val text = "${usage.file} ${usage.text}"
        }
    }
}
