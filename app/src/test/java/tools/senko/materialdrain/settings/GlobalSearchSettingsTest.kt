package tools.senko.materialdrain.settings

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The switches of Global Search never end up in a state that makes no sense together. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GlobalSearchSettingsTest {

    private lateinit var settings: AppSettings

    @Before
    fun setUp() {
        settings = AppSettings(RuntimeEnvironment.getApplication())
    }

    private fun assertState(on: Boolean, pages: Boolean, hosts: Boolean) {
        assertEquals(listOf(on, pages, hosts), listOf(settings.globalSearch.value, settings.searchAllPages.value, settings.searchAllHosts.value))
    }

    @Test
    fun offAtFirstAndOnWithAllPages() {
        assertState(on = false, pages = true, hosts = false)
        settings.setGlobalSearch(true)
        assertState(on = true, pages = true, hosts = false)
    }

    @Test
    fun allHostsIsKeptWhileItIsOff() {
        settings.setGlobalSearch(true)
        settings.setSearchAllHosts(true)
        settings.setGlobalSearch(false)
        settings.setGlobalSearch(true)
        assertState(on = true, pages = true, hosts = true)
    }

    @Test
    fun withoutAllPagesThereIsNothingLeftOfIt() {
        settings.setGlobalSearch(true)
        settings.setSearchAllHosts(true)
        settings.setSearchAllPages(false)
        assertState(on = false, pages = false, hosts = false)
        settings.setGlobalSearch(true)
        assertState(on = true, pages = true, hosts = false)
    }

    @Test
    fun allHostsTurnsOnAllPages() {
        settings.setSearchAllPages(false)
        settings.setSearchAllHosts(true)
        assertState(on = false, pages = true, hosts = true)
    }
}
