/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.filters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Inject
import io.element.android.features.home.impl.filters.selection.FilterSelectionStrategy
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

@Inject
class RoomListFiltersPresenter(
    private val filterSelectionStrategy: FilterSelectionStrategy,
    private val appPreferencesStore: AppPreferencesStore,
    private val sessionId: SessionId,
) : Presenter<RoomListFiltersState> {
    @Composable
    override fun present(): RoomListFiltersState {
        val coroutineScope = rememberCoroutineScope()
        val accountId = sessionId.value
        val customTags by remember(accountId) {
            appPreferencesStore.getCustomRoomTagsFlow(accountId)
        }.collectAsState(emptyList())
        val activeCustomTagIds by remember(accountId) {
            appPreferencesStore.getActiveCustomRoomTagIdsFlow(accountId)
        }.collectAsState(emptySet())

        fun handleEvent(event: RoomListFiltersEvent) {
            when (event) {
                RoomListFiltersEvent.ClearSelectedFilters -> {
                    filterSelectionStrategy.clear()
                    coroutineScope.launch { appPreferencesStore.clearActiveCustomRoomTags(accountId) }
                }
                is RoomListFiltersEvent.ToggleFilter -> {
                    filterSelectionStrategy.toggle(event.filter)
                }
                is RoomListFiltersEvent.SelectCustomTag -> {
                    coroutineScope.launch {
                        appPreferencesStore.toggleActiveCustomRoomTag(event.tagId, accountId)
                    }
                }
                is RoomListFiltersEvent.CreateCustomTag -> {
                    coroutineScope.launch {
                        // Store enforces the 3-tag per-account limit atomically inside DataStore.edit.
                        appPreferencesStore.createCustomRoomTag(event.name, event.icon, accountId)
                    }
                }
                is RoomListFiltersEvent.RenameCustomTag -> {
                    coroutineScope.launch { appPreferencesStore.renameCustomRoomTag(event.tagId, event.name, accountId) }
                }
                is RoomListFiltersEvent.ClearCustomTagChats -> {
                    coroutineScope.launch { appPreferencesStore.clearCustomRoomTagChats(event.tagId, accountId) }
                }
                is RoomListFiltersEvent.DeleteCustomTag -> {
                    coroutineScope.launch {
                        appPreferencesStore.deleteCustomRoomTag(event.tagId, accountId)
                    }
                }
            }
        }

        val filters by filterSelectionStrategy.filterSelectionStates.collectAsState()
        return RoomListFiltersState(
            filterSelectionStates = filters.toImmutableList(),
            customTags = customTags.toImmutableList(),
            activeCustomTagIds = activeCustomTagIds,
            eventSink = ::handleEvent,
        )
    }
}
