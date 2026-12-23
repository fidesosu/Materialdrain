package tools.senko.materialdrain.search

import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.auth.SessionManager
import tools.senko.materialdrain.hostTabsOf
import tools.senko.materialdrain.hosts.HostHealth
import tools.senko.materialdrain.hosts.Reachability
import tools.senko.materialdrain.provider.PIXELDRAIN_PROVIDER_ID
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.ProviderRegistry
import tools.senko.materialdrain.provider.api.GenericRestConfig
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.provider.api.allowsAccountFallback
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.settings.isSearchIndex

private val SEARCHED_SCREENS = setOf(Screen.Files, Screen.Lists, Screen.Filesystem)

/** The app's hosts, for a search everywhere: the built-in Pixeldrain and the configured ones. */
class AppSearchHosts(
    private val registry: ProviderRegistry,
    private val configStore: ProviderConfigStore,
    private val sessionManager: SessionManager,
    private val appSettings: AppSettings,
    private val hostHealth: HostHealth
) : SearchHosts {

    override val activeId: String get() = configStore.activeProviderId.value

    // The Pixeldrain config that comes with the app uses the built-in host's account, unless it's given a login of its
    // own: with both of them, each file of the account would be found twice
    override fun ids(): List<String> =
        (listOf(activeId, PIXELDRAIN_PROVIDER_ID) + configStore.providers.value.map { it.id })
            .distinct()
            .distinctBy { if (usesAccount(it)) PIXELDRAIN_PROVIDER_ID else it }

    /** Whether [id] shows the account's files (Settings, Account): the built-in Pixeldrain, or a config that falls back to it. */
    private fun usesAccount(id: String): Boolean {
        if (id == PIXELDRAIN_PROVIDER_ID) return true
        val config = configStore.get(id)?.config as? GenericRestConfig ?: return false
        val own = configStore.credentials(id)
        return allowsAccountFallback(config) && own.apiKey.isBlank() && own.loginToken == null && !own.hasPassword
    }

    override fun source(id: String): SearchSource? {
        // Not logged in: nothing to ask, and nothing that went wrong either
        if (usesAccount(id) && sessionManager.currentApiKey().isBlank()) return null
        val provider = registry.resolve(id)
        val tabs = hostTabsOf(registry, configStore, id).tabs.filter { it.screen in SEARCHED_SCREENS }
        return if (tabs.isEmpty()) null else SearchSource(id, provider.displayName, provider, tabs)
    }

    override fun answers(id: String): Boolean = when (hostHealth.states.value[id]?.reachability) {
        Reachability.UNREACHABLE, Reachability.OFFLINE -> false
        else -> true
    }

    override fun isHidden(node: StorageNode): Boolean = appSettings.hideSearchIndex.value && node.isSearchIndex()
}
