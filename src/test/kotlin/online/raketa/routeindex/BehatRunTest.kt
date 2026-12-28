package online.raketa.routeindex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BehatRunTest {
    private val files = setOf(
        "app/raketa/features/behat.yml", "app/raketa/vendor/bin/behat",
        "api/avia/behat.yml", "api/avia/vendor/bin/behat",
        "api/service-framework/behat.php",
    )
    private val raketa = BehatProject("app/raketa/features", "behat.yml", "app/raketa/vendor/bin/behat")

    @Test
    fun `setup is found above the feature`() {
        assertEquals(raketa, BehatProject.locate("app/raketa/features/FeatureTest/a.feature", files::contains))
        assertEquals(raketa, BehatProject.locate("app/raketa/raketa/BoundedContext/Order/Features/a.feature", files::contains))
        assertEquals(raketa, BehatProject.locate("app/light/raketa/features/a.feature", files::contains))
        assertEquals("api/avia", BehatProject.locate("api/avia/features/a.feature", files::contains)!!.app)
    }

    @Test
    fun `feature without config or installed behat is not runnable`() {
        assertNull(BehatProject.locate("docs/a.feature", files::contains))
        assertNull(BehatProject.locate("api/service-framework/features/a.feature", files::contains))
    }

    @Test
    fun `files are grouped by app with paths from its working directory`() {
        val runs = BehatRun.of(
            listOf(
                "app/raketa/features/x_{id}_GET/a.feature",
                "app/raketa/features/x_{id}_GET/a.feature",
                "app/raketa/raketa/BoundedContext/b c.feature",
                "app/light/raketa/features/d.feature",
                "api/avia/features/e.feature",
            ),
            files::contains,
        )
        assertEquals(listOf("app/raketa", "api/avia"), runs.map { it.project.app })
        assertEquals("x_{id}_GET/a.feature \"../raketa/BoundedContext/b c.feature\" ../../light/raketa/features/d.feature", runs[0].paths)
        assertEquals("features/e.feature", runs[1].paths)
    }
}
