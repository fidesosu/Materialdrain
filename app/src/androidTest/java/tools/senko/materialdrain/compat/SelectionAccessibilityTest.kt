package tools.senko.materialdrain.compat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tools.senko.materialdrain.screenshots.AppDriver

/** While files are selected, each says whether it is: to TalkBack, which reads what UiAutomator does, not only in its look. */
@RunWith(AndroidJUnit4::class)
class SelectionAccessibilityTest {

    private val app = AppDriver()

    @After
    fun tearDown() = app.reset()

    @Test
    fun aSelectedFileSaysItsChecked() {
        app.startOnFiles()
        assertFalse("a file is a checkbox without selecting", app.device.hasObject(By.checkable(true)))
        app.find(By.text("Mountain trail.jpg"), "Mountain trail.jpg").longClick()
        app.waitText("1 selected")
        assertTrue("the selected file isn't checked", app.shows(By.checked(true).hasDescendant(By.text("Mountain trail.jpg"))))
        assertTrue("the others aren't unchecked", app.shows(By.checkable(true).checked(false).hasDescendant(By.text("City lights.png"))))
        app.tap("City lights.png")
        assertTrue("a tapped file isn't checked", app.device.wait(Until.hasObject(By.checked(true).hasDescendant(By.text("City lights.png"))), 3_000))
        app.device.pressBack()
    }
}
