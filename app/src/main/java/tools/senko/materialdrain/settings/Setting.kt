package tools.senko.materialdrain.settings

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * One setting of the app (see [AppSettings]): read and followed as the flow it is, changed with [set], which also keeps it
 * across restarts by [store].
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
class Setting<T> private constructor(private val state: MutableStateFlow<T>, private val store: (T) -> Unit) : StateFlow<T> by state {

    constructor(initial: T, store: (T) -> Unit) : this(MutableStateFlow(initial), store)

    fun set(value: T) {
        store(value)
        state.value = value
    }

    /** Follows what a restored backup stored: only shown, as it's kept already. */
    internal fun show(value: T) {
        state.value = value
    }
}
