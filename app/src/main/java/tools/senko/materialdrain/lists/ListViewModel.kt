package tools.senko.materialdrain.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tools.senko.materialdrain.ContentChanges
import tools.senko.materialdrain.auth.SessionManager
import tools.senko.materialdrain.files.filteredAndSorted
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.ProviderRegistry
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.forDisplay
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.ProviderLog
import tools.senko.materialdrain.provider.api.ProviderKind
import tools.senko.materialdrain.provider.api.StorageNode
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.settings.SavedOpenedList
import android.content.res.Resources
import tools.senko.materialdrain.R

data class ListsUiState(
    /** The change of the hosts this state is of (see ProviderConfigStore.changes): a new one empties it a moment later. */
    val hostChange: Int = 0,
    val isLoading: Boolean = false,
    val lists: List<FileList> = emptyList(),
    val errorMessage: String? = null,
    val apiKeyMissingError: Boolean = false,

    // The list which is currently opened and its files
    val openedList: FileList? = null,
    val isLoadingListFiles: Boolean = false,
    val listFiles: List<StorageNode> = emptyList(),
    val listFilesErrorMessage: String? = null,

    // Filtering state for the opened list's files; reset whenever the opened list changes
    val listFilterQuery: String = ""
)

/** The lists of files of the active provider: the overview, and the contents of the list which is opened. */
class ListViewModel(
    /** The app's texts (its messages) */
    private val resources: Resources,
    private val registry: ProviderRegistry,
    private val configStore: ProviderConfigStore,
    private val sessionManager: SessionManager,
    private val appSettings: AppSettings,
    contentChanges: ContentChanges
) : ViewModel() {

    private val _uiState = MutableStateFlow(ListsUiState(hostChange = configStore.changes.value))
    val uiState: StateFlow<ListsUiState> = _uiState.asStateFlow()

    private val _displayedListFiles = MutableStateFlow<List<StorageNode>>(emptyList())
    /** The opened list's files, filtered and sorted by the shared sort order. */
    val displayedListFiles: StateFlow<List<StorageNode>> = _displayedListFiles.asStateFlow()

    init {
        loadApiKey()
        restoreOpenedList()
        viewModelScope.launch {
            configStore.changes.drop(1).collect { change ->
                ProviderLog.i("Lists", "active host changed, reloading the lists")
                appSettings.openedList = null
                _uiState.update {
                    it.copy(lists = emptyList(), openedList = null, listFiles = emptyList(), errorMessage = null, listFilterQuery = "", hostChange = change)
                }
                loadApiKey()
            }
        }

        // A login, a logout or a saved API key
        viewModelScope.launch {
            sessionManager.apiKey.drop(1).collect { loadApiKey() }
        }

        // Back after a long time away: the overview of the lists again (see AwayReset)
        viewModelScope.launch {
            appSettings.freshStartAt.drop(1).collect { closeList() }
        }

        // Files added to a list, a list created, a file deleted elsewhere: the lists and the opened one may show them
        viewModelScope.launch {
            contentChanges.changes.collect {
                if (lists() == null) return@collect
                if (_uiState.value.openedList != null) refreshOpenedList()
                fetchUserLists()
            }
        }

        // Recomputes displayedListFiles whenever the opened list's files, the filter, or the shared sorting changes
        viewModelScope.launch {
            filteredAndSorted(
                uiState.map { it.listFiles },
                uiState.map { it.listFilterQuery },
                appSettings.sortField,
                appSettings.sortAscending
            ).collect { sortedAndFiltered -> _displayedListFiles.value = sortedAndFiltered }
        }
    }

    fun onListFilterQueryChanged(query: String) {
        _uiState.update { it.copy(listFilterQuery = query) }
    }

    /** Reopens the list that was open when the app was closed, if it belongs to the active host. */
    private fun restoreOpenedList() {
        val saved = appSettings.openedList ?: return
        if (saved.hostId != configStore.activeProviderId.value) return
        _uiState.update { it.copy(openedList = saved.list) }
        fetchOpenedListFiles()
    }

    private fun lists() = registry.resolve(configStore.activeProviderId.value).lists

    /** Pixeldrain's lists need the login; other hosts' lists come from their config. */
    private fun needsKeyButMissing(): Boolean {
        val provider = registry.resolve(configStore.activeProviderId.value)
        return provider.kind == ProviderKind.PIXELDRAIN && sessionManager.currentApiKey().isBlank()
    }

    private fun loadApiKey() {
        if (needsKeyButMissing()) {
            _uiState.update { it.copy(apiKeyMissingError = true, errorMessage = resources.getString(R.string.browser_log_in_or_add_an), lists = emptyList()) }
        } else {
            _uiState.update { it.copy(apiKeyMissingError = false, errorMessage = null) }
            fetchUserLists()
        }
    }

    fun fetchUserLists() {
        val ops = lists() ?: run {
            _uiState.update { it.copy(errorMessage = resources.getString(R.string.files_this_host_has_no_lists), isLoading = false) }
            return
        }
        if (needsKeyButMissing()) {
            _uiState.update { it.copy(errorMessage = resources.getString(R.string.browser_log_in_or_add_an), isLoading = false) }
            return
        }
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        ProviderLog.d("Lists", "loading the lists of '${registry.resolve(configStore.activeProviderId.value).displayName}'")
        viewModelScope.launch {
            when (val response = ops.lists()) {
                is ApiResponse.Success -> {
                    ProviderLog.i("Lists", "loaded ${response.data.size} lists")
                    _uiState.update { it.copy(isLoading = false, lists = response.data) }
                }
                is ApiResponse.Error -> {
                    ProviderLog.e("Lists", "loading the lists failed (${response.error.code}): ${response.error.message}")
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = response.error.forDisplay(resources).ifBlank { resources.getString(R.string.lists_unknown_error_fetching_lists) })
                    }
                }
            }
        }
    }

    fun openList(list: FileList) {
        appSettings.openedList = SavedOpenedList(configStore.activeProviderId.value, list)
        _uiState.update { it.copy(openedList = list, listFiles = emptyList(), listFilesErrorMessage = null, listFilterQuery = "") }
        fetchOpenedListFiles()
    }

    fun refreshOpenedList() = fetchOpenedListFiles()

    fun closeList() {
        appSettings.openedList = null
        _uiState.update {
            it.copy(openedList = null, listFiles = emptyList(), isLoadingListFiles = false, listFilesErrorMessage = null, listFilterQuery = "")
        }
    }

    private fun fetchOpenedListFiles() {
        val list = _uiState.value.openedList ?: return
        val ops = lists() ?: run {
            _uiState.update { it.copy(listFilesErrorMessage = resources.getString(R.string.files_this_host_has_no_lists)) }
            return
        }
        _uiState.update { it.copy(isLoadingListFiles = true, listFilesErrorMessage = null) }
        viewModelScope.launch {
            when (val response = ops.listContents(list.id)) {
                is ApiResponse.Success -> {
                    // Ignore the answer if another list was opened while this one was loading
                    _uiState.update {
                        if (it.openedList?.id != list.id) it
                        else it.copy(
                            isLoadingListFiles = false,
                            listFiles = response.data.files,
                            openedList = list.copy(fileCount = response.data.files.size, canEdit = response.data.canEdit, title = response.data.title)
                        )
                    }
                }
                is ApiResponse.Error -> _uiState.update {
                    if (it.openedList?.id != list.id) it
                    else it.copy(
                        isLoadingListFiles = false,
                        listFilesErrorMessage = response.error.forDisplay(resources).ifBlank { resources.getString(R.string.lists_unknown_error_fetching_list) }
                    )
                }
            }
        }
    }
}
