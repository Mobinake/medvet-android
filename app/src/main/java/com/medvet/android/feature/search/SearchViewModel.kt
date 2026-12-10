package com.medvet.android.feature.search

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.network.ApiFailure
import com.medvet.android.core.network.toApiFailure
import com.medvet.android.core.session.AuthGateway
import com.medvet.android.core.session.SessionState
import com.medvet.android.data.local.SearchDao
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.ui.messageRes
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val MAX_QUERY = 100
private const val LIMIT_PER_KIND = 20
private const val REMOTE_DEBOUNCE_MS = 300L

data class SearchUiState(
    val query: String = "",
    val hits: List<SearchHit> = emptyList(),
    val searching: Boolean = false,
    val offline: Boolean = false,
    @StringRes val errorRes: Int? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val dao: SearchDao,
    private val api: MedVetApi,
    private val auth: AuthGateway,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val query = savedStateHandle.getStateFlow(KEY_QUERY, "")
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            query.collectLatest { raw -> runSearch(raw) }
        }
    }

    fun onQueryChange(value: String) {
        savedStateHandle[KEY_QUERY] = value.take(MAX_QUERY)
    }

    fun retry() {
        viewModelScope.launch { runSearch(query.value) }
    }

    suspend fun resolve(hit: SearchHit): SearchTarget? {
        hit.localId?.let { return SearchTarget(hit.kind, it) }
        val serverId = hit.serverId ?: return null
        val localId = when (hit.kind) {
            SearchKind.CLIENT -> dao.clientLocalId(serverId)
            SearchKind.ANIMAL -> dao.animalLocalId(serverId)
            SearchKind.APPOINTMENT -> dao.appointmentLocalId(serverId)
        }
        return localId?.let { SearchTarget(hit.kind, it) }
    }

    private suspend fun runSearch(raw: String) {
        val term = raw.trim()
        if (term.isEmpty()) {
            _state.value = SearchUiState(query = raw)
            return
        }
        val local = localHits(term)
        _state.value = SearchUiState(query = raw, hits = local, searching = true)
        delay(REMOTE_DEBOUNCE_MS)
        runCatching { api.search(term) }.fold(
            onSuccess = { dto ->
                _state.value = SearchUiState(
                    query = raw,
                    hits = mergeHits(local, dto.toHits()),
                    searching = false,
                )
            },
            onFailure = { error ->
                val failure = error.toApiFailure()
                _state.value = SearchUiState(
                    query = raw,
                    hits = local,
                    searching = false,
                    offline = failure is ApiFailure.Network,
                    errorRes = if (failure is ApiFailure.Network) null else error.messageRes(),
                )
            },
        )
    }

    private suspend fun localHits(term: String): List<SearchHit> {
        val user = currentUser() ?: return emptyList()
        return buildList {
            if (user.hasPermission(Permissions.CLIENT_VIEW)) {
                dao.clients(term, LIMIT_PER_KIND).mapTo(this) { it.toHit() }
            }
            if (user.hasPermission(Permissions.ANIMAL_VIEW)) {
                dao.animals(term, LIMIT_PER_KIND).mapTo(this) { it.toHit() }
            }
            if (user.hasPermission(Permissions.APPOINTMENT_VIEW)) {
                dao.appointments(term, LIMIT_PER_KIND).mapTo(this) { it.toHit() }
            }
        }
    }

    private fun currentUser(): UserAccount? =
        (auth.state.value as? SessionState.LoggedIn)?.user

    private companion object {
        const val KEY_QUERY = "query"
    }
}
