/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.search

import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.PresencePriority
import io.element.android.libraries.matrix.api.user.UserPresence
import io.element.android.libraries.matrix.ui.presence.observePresence
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

@Inject
class RoomListSearchPresenter(
    private val dataSourceFactory: RoomListSearchDataSource.Factory,
    private val matrixClient: MatrixClient,
) : Presenter<RoomListSearchState> {
    @Composable
    override fun present(): RoomListSearchState {
        // Do not use rememberSaveable so that search is not active when the user navigates back to the screen
        var isSearchActive by remember {
            mutableStateOf(false)
        }
        var visibleRange by remember { mutableStateOf(0..20) }
        val searchQuery = rememberTextFieldState()

        val coroutineScope = rememberCoroutineScope()
        val dataSource = remember { dataSourceFactory.create(coroutineScope) }

        LaunchedEffect(searchQuery.text) {
            dataSource.setSearchQuery(searchQuery = searchQuery.text.toString(), additionalFilters = null)
        }

        fun handleEvent(event: RoomListSearchEvent) {
            when (event) {
                RoomListSearchEvent.ClearQuery -> {
                    searchQuery.clearText()
                }
                RoomListSearchEvent.ToggleSearchVisibility -> {
                    isSearchActive = !isSearchActive
                    searchQuery.clearText()
                }
                is RoomListSearchEvent.UpdateVisibleRange -> {
                    visibleRange = event.range
                    coroutineScope.launch {
                        dataSource.updateVisibleRange(visibleRange = event.range)
                    }
                }
            }
        }

        val searchResults by dataSource.roomSummaries.collectAsState(initial = persistentListOf())
        val effectiveVisibleRange = when {
            searchResults.isEmpty() -> IntRange.EMPTY
            visibleRange.isEmpty() || visibleRange.first > searchResults.lastIndex -> {
                0..minOf(20, searchResults.lastIndex)
            }
            else -> {
                (visibleRange.first - 2).coerceAtLeast(0)..minOf(visibleRange.last + 4, searchResults.lastIndex)
            }
        }
        val presenceIds = if (isSearchActive) {
            searchResults
                .filterIndexed { index, summary -> index in effectiveVisibleRange && summary.isDm }
                .mapNotNull { it.dmUserId?.let(::UserId) }
                .toSet()
        } else {
            emptySet()
        }
        val presenceStates = matrixClient.observePresence(
            users = presenceIds,
            priority = PresencePriority.MEDIUM,
            maxTracked = 32,
        )

        return RoomListSearchState(
            isSearchActive = isSearchActive,
            query = searchQuery,
            results = searchResults.map { summary ->
                summary.copy(presence = presenceStates[summary.dmUserId?.let(::UserId)] ?: UserPresence.Unknown)
            }.toImmutableList(),
            eventSink = ::handleEvent,
        )
    }
}
