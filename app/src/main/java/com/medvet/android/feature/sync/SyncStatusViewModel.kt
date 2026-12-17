package com.medvet.android.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.medvet.android.core.network.ConnectivityObserver
import com.medvet.android.core.sync.SyncActivity
import com.medvet.android.core.sync.SyncTrigger
import com.medvet.android.data.local.PendingOpDao
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class SyncStatusViewModel @Inject constructor(
    pendingOpDao: PendingOpDao,
    private val trigger: SyncTrigger,
    connectivity: ConnectivityObserver,
    activity: SyncActivity,
) : ViewModel() {
    val uiState: StateFlow<SyncStatusState> = combine(
        pendingOpDao.observeAll(),
        connectivity.isOnline,
        activity.running,
    ) { ops, online, syncing ->
        buildSyncStatus(ops, offline = !online, syncing = syncing)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SyncStatusState())

    fun retryNow() {
        trigger.requestSync()
    }
}
