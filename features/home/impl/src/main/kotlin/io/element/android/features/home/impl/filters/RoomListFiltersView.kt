/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.filters

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.preferences.api.store.CustomRoomTag
import io.element.android.libraries.preferences.api.store.DEFAULT_CUSTOM_ROOM_TAG_ICON
import io.element.android.libraries.preferences.api.store.MAX_CUSTOM_ROOM_TAGS
import io.element.android.libraries.preferences.api.store.MAX_CUSTOM_ROOM_TAG_NAME_LENGTH
import io.element.android.libraries.preferences.api.store.codePointLength
import io.element.android.libraries.preferences.api.store.takeCodePoints
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * Ref: https://www.figma.com/design/G1xy0HDZKJf5TCRFmKb5d5/Compound-Android-Components?node-id=2191-606
 */
@Composable
fun RoomListFiltersView(
    state: RoomListFiltersState,
    modifier: Modifier = Modifier
) {
    fun onClearFiltersClick() {
        state.eventSink(RoomListFiltersEvent.ClearSelectedFilters)
    }

    fun onToggleFilter(filter: RoomListFilter) {
        state.eventSink(RoomListFiltersEvent.ToggleFilter(filter))
    }

    var scrollToStart by remember { mutableIntStateOf(0) }
    val lazyListState = rememberLazyListState()
    var showTagManager by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(scrollToStart) {
        if (scrollToStart == 0) return@LaunchedEffect
        // Scroll until the first item start to be displayed
        // Since all items have different size, there is no way to compute the amount of
        // pixel to scroll to go directly to the start of the row.
        // But IRL it should only happen for one item.
        while (lazyListState.firstVisibleItemIndex > 0) {
            lazyListState.animateScrollBy(
                value = -(lazyListState.firstVisibleItemScrollOffset + 1f),
                animationSpec = spring(
                    stiffness = Spring.StiffnessMediumLow,
                )
            )
        }
        // Then scroll to the start of the list, a bit faster, to fully reveal the first
        // item, which can be the close button to reset filter, or the first item
        // if the user has scroll a bit before clicking on the close button.
        lazyListState.animateScrollBy(
            value = -lazyListState.firstVisibleItemScrollOffset.toFloat(),
            animationSpec = spring(
                stiffness = Spring.StiffnessMedium,
            )
        )
    }
    // Move the selected custom chip into view as the built-in filters do.
    LaunchedEffect(state.activeCustomTagIds) {
        if (state.activeCustomTagIds.isNotEmpty()) lazyListState.animateScrollToItem(1)
    }
    val previousFilters = remember { mutableStateOf(listOf<RoomListFilter>()) }
    // Put the selected custom tag first among custom chips, just like built-in
    // filters place the selected chip at the leading edge of their group.
    val orderedCustomTags = state.customTags.sortedBy { if (it.id in state.activeCustomTagIds) 0 else 1 }
    LazyRow(
        contentPadding = PaddingValues(start = 8.dp, end = 16.dp),
        modifier = modifier.fillMaxWidth(),
        state = lazyListState,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item("clear_filters") {
            if (state.hasAnyFilterSelected) {
                RoomListClearFiltersButton(
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .testTag(TestTags.homeScreenClearFilters),
                    onClick = {
                        previousFilters.value = state.selectedFilters()
                        onClearFiltersClick()
                        // When clearing filter, we want to ensure that the list
                        // of filters is scrolled to the start.
                        scrollToStart++
                    }
                )
            }
        }
        // Selected tag is a genuinely leading chip, not merely a scrolled trailing chip.
        orderedCustomTags.filter { it.id in state.activeCustomTagIds }.forEach { tag ->
            item("custom_tag_${tag.id}") {
                RoomListCustomTagView(
                    tag = tag,
                    selected = true,
                    modifier = Modifier.animateItem(),
                    onClick = { state.eventSink(RoomListFiltersEvent.SelectCustomTag(tag.id)) },
                )
            }
        }
        state.filterSelectionStates.forEachIndexed { i, filterWithSelection ->
            item(filterWithSelection.filter) {
                val zIndex = (if (previousFilters.value.contains(filterWithSelection.filter)) state.filterSelectionStates.size else 0) - i.toFloat()
                RoomListFilterView(
                    modifier = Modifier
                        .animateItem()
                        .zIndex(zIndex),
                    roomListFilter = filterWithSelection.filter,
                    selected = filterWithSelection.isSelected,
                    onClick = {
                        previousFilters.value = state.selectedFilters()
                        onToggleFilter(it)
                        if (filterWithSelection.isSelected.not()) {
                            scrollToStart++
                        }
                    },
                )
            }
        }
        orderedCustomTags.filterNot { it.id in state.activeCustomTagIds }.forEach { tag ->
            item("custom_tag_${tag.id}") {
                RoomListCustomTagView(
                    tag = tag,
                    selected = tag.id in state.activeCustomTagIds,
                    modifier = Modifier.animateItem(),
                    onClick = {
                        state.eventSink(RoomListFiltersEvent.SelectCustomTag(tag.id))
                        // Scroll this actual chip into the leading position, instead of
                        // forcing a repeated animated scroll to absolute index zero.
                    },
                )
            }
        }
        item("manage_custom_tags") {
            FilterChip(
                selected = false,
                onClick = { showTagManager = true },
                modifier = Modifier.height(32.dp),
                shape = CircleShape,
                label = {
                    Text(
                        text = "+",
                        style = ElementTheme.typography.fontBodyMdRegular,
                    )
                },
                colors = roomListFilterChipColors(selected = false),
                border = null,
            )
        }
    }

    if (showTagManager) {
        SyncMeTagManager(
            tags = state.customTags,
            onDismiss = { showTagManager = false },
            onCreate = { name, icon -> state.eventSink(RoomListFiltersEvent.CreateCustomTag(name, icon)) },
            onRename = { id, name -> state.eventSink(RoomListFiltersEvent.RenameCustomTag(id, name)) },
            onClearChats = { state.eventSink(RoomListFiltersEvent.ClearCustomTagChats(it)) },
            onDelete = { state.eventSink(RoomListFiltersEvent.DeleteCustomTag(it)) },
            onOpen = { id ->
                if (id !in state.activeCustomTagIds) {
                    state.eventSink(RoomListFiltersEvent.SelectCustomTag(id))
                }
                showTagManager = false
            },
        )
    }
}

@Composable
private fun SyncMeTagManager(
    tags: List<CustomRoomTag>,
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
    onRename: (String, String) -> Unit,
    onClearChats: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf("manage") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val selected = tags.firstOrNull { it.id == selectedId }
    val remaining = (MAX_CUSTOM_ROOM_TAGS - tags.size).coerceAtLeast(0)
    val trimmed = draft.trim()
    val trimmedCodePoints = trimmed.codePointLength()
    val draftCodePoints = draft.codePointLength()
    val maxLength = MAX_CUSTOM_ROOM_TAG_NAME_LENGTH
    val maxTags = MAX_CUSTOM_ROOM_TAGS
    val valid = trimmed.isNotBlank() && trimmedCodePoints <= maxLength &&
        tags.none { it.id != (if (page == "rename") selectedId else null) && it.name.equals(trimmed, ignoreCase = true) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = ElementTheme.colors.bgCanvasDefault, modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 26.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        if (page == "manage") onDismiss() else {
                            page = if (page == "create" || page == "details") "manage" else "details"
                            confirmDelete = false
                        }
                    }) {
                        Icon(
                            imageVector = CompoundIcons.ArrowLeft(),
                            contentDescription = stringResource(CommonStrings.action_back),
                        )
                    }
                    Text(
                        text = stringResource(
                            when (page) {
                                "create" -> CommonStrings.syncme_tags_create_title
                                "details" -> CommonStrings.syncme_tags_details_title
                                "rename" -> CommonStrings.syncme_tags_rename_title
                                else -> CommonStrings.syncme_tags_manage_title
                            },
                        ),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                when (page) {
                    "manage" -> {
                        Text(
                            text = pluralStringResource(CommonPlurals.syncme_tags_subtitle, maxTags, maxTags),
                            color = ElementTheme.colors.textSecondary,
                        )
                        Text(stringResource(CommonStrings.syncme_tags_favorite), style = MaterialTheme.typography.titleMedium)
                        TagManagerRow(
                            "★",
                            stringResource(CommonStrings.syncme_tags_favorite),
                            stringResource(CommonStrings.syncme_tags_built_in),
                            { onDismiss() },
                        )
                        HorizontalDivider()
                        Text(stringResource(CommonStrings.syncme_tags_custom_heading), style = MaterialTheme.typography.titleMedium)
                        tags.forEach { tag ->
                            TagManagerRow(tag.icon, tag.name, "", {
                                selectedId = tag.id
                                page = "details"
                            })
                        }
                        if (tags.isEmpty()) Text(stringResource(CommonStrings.syncme_tags_empty))
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { draft = ""; page = "create" },
                            enabled = remaining > 0,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(CommonStrings.syncme_tags_create_new_button)) }
                        Text(
                            text = if (remaining == 0) {
                                pluralStringResource(CommonPlurals.syncme_tags_limit_reached, maxTags, maxTags)
                            } else {
                                pluralStringResource(CommonPlurals.syncme_tags_used_count, maxTags, tags.size, maxTags)
                            },
                            color = ElementTheme.colors.textSecondary,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                    "create", "rename" -> {
                        Text(stringResource(CommonStrings.syncme_tags_name_label))
                        TextField(
                            value = draft,
                            onValueChange = { next ->
                                draft = next.takeCodePoints(maxLength)
                            },
                            label = stringResource(CommonStrings.syncme_tags_name_placeholder),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("$draftCodePoints/$maxLength", color = ElementTheme.colors.textSecondary)
                        Text(stringResource(CommonStrings.syncme_tags_preview))
                        TagManagerRow(
                            if (page == "rename") (selected?.icon ?: DEFAULT_CUSTOM_ROOM_TAG_ICON) else DEFAULT_CUSTOM_ROOM_TAG_ICON,
                            draft.ifBlank { stringResource(CommonStrings.syncme_tags_name_label) },
                            "",
                            {},
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                if (page == "rename") {
                                    selectedId?.let { onRename(it, trimmed) }
                                    page = "details"
                                } else {
                                    onCreate(trimmed, DEFAULT_CUSTOM_ROOM_TAG_ICON)
                                    page = "manage"
                                }
                            },
                            enabled = valid && (page == "rename" || remaining > 0),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                stringResource(
                                    if (page == "rename") CommonStrings.syncme_tags_save else CommonStrings.syncme_tags_create_title,
                                ),
                            )
                        }
                        Text(
                            text = pluralStringResource(CommonPlurals.syncme_tags_create_hint, maxTags, maxTags),
                            color = ElementTheme.colors.textSecondary,
                        )
                    }
                    "details" -> {
                        if (selected == null) {
                            Text(stringResource(CommonStrings.syncme_tags_deleted_notice))
                            TextButton(onClick = { page = "manage" }) { Text(stringResource(CommonStrings.action_back)) }
                        } else {
                            Spacer(Modifier.height(10.dp))
                            Image(painter = painterResource(id = R.drawable.syncme_tag_outline), contentDescription = null,
                                modifier = Modifier.align(Alignment.CenterHorizontally).size(40.dp))
                            Text(selected.name, modifier = Modifier.align(Alignment.CenterHorizontally),
                                style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = pluralStringResource(
                                    CommonPlurals.syncme_tags_chats_count,
                                    selected.roomIds.size,
                                    selected.roomIds.size,
                                ),
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                                color = ElementTheme.colors.textSecondary,
                            )
                            TagManagerRow("✎", stringResource(CommonStrings.syncme_tags_rename_action), "", {
                                draft = selected.name
                                page = "rename"
                            })
                            TagManagerRow("✓", stringResource(CommonStrings.syncme_tags_view_chats_action), "", { onOpen(selected.id) })
                            TagManagerRow(
                                "−",
                                stringResource(CommonStrings.syncme_tags_remove_from_chats_action),
                                stringResource(CommonStrings.syncme_tags_remove_from_chats_subtitle),
                                { onClearChats(selected.id) },
                            )
                            TagManagerRow("✕", stringResource(CommonStrings.syncme_tags_delete_action), "", { confirmDelete = true })
                            if (confirmDelete) {
                                Spacer(Modifier.height(12.dp))
                                Text(stringResource(CommonStrings.syncme_tags_delete_confirm_title), style = MaterialTheme.typography.titleLarge)
                                Text(stringResource(CommonStrings.syncme_tags_delete_confirm_body))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(onClick = { confirmDelete = false }, modifier = Modifier.weight(1f)) {
                                        Text(stringResource(CommonStrings.action_cancel))
                                    }
                                    Button(onClick = {
                                        onDelete(selected.id)
                                        selectedId = null
                                        confirmDelete = false
                                        page = "manage"
                                    }, modifier = Modifier.weight(1f)) { Text(stringResource(CommonStrings.syncme_tags_delete_action)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TagManagerRow(symbol: String, title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        color = ElementTheme.colors.bgSubtleSecondary,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (symbol == "TAG" || symbol == DEFAULT_CUSTOM_ROOM_TAG_ICON) {
                Image(painter = painterResource(id = R.drawable.syncme_tag_outline),
                    contentDescription = null, modifier = Modifier.size(24.dp))
            } else {
                Text(symbol, style = MaterialTheme.typography.titleLarge)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title)
                if (subtitle.isNotEmpty()) Text(subtitle, color = ElementTheme.colors.textSecondary)
            }
            // SyncMe 236: no trailing chevron in tag manager rows or previews.
        }
    }
}

@Composable
private fun RoomListClearFiltersButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        Icon(
            modifier = Modifier
                .align(Alignment.Center)
                .size(16.dp),
            imageVector = CompoundIcons.Close(),
            tint = ElementTheme.colors.iconOnSolidPrimary,
            contentDescription = stringResource(id = R.string.screen_roomlist_clear_filters),
        )
    }
}

@Composable
private fun RoomListFilterView(
    roomListFilter: RoomListFilter,
    selected: Boolean,
    onClick: (RoomListFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = { onClick(roomListFilter) },
        modifier = modifier.height(32.dp),
        shape = CircleShape,
        colors = roomListFilterChipColors(selected),
        label = {
            Text(
                text = stringResource(id = roomListFilter.stringResource),
                style = ElementTheme.typography.fontBodyMdRegular,
            )
        },
        border = null,
    )
}

@Composable
private fun RoomListCustomTagView(
    tag: CustomRoomTag,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = CircleShape,
        colors = roomListFilterChipColors(selected),
        label = {
            Text(
                text = tag.name,
                style = ElementTheme.typography.fontBodyMdRegular,
            )
        },
        border = null,
    )
}

// Keep the top bar's built-in filters, custom tags and add-tag chip on one palette.
@Composable
private fun roomListFilterChipColors(selected: Boolean): SelectableChipColors {
    val light = ElementTheme.isLightTheme
    val background by animateColorAsState(
        targetValue = if (light) {
            if (selected) Color(0xFF18181B) else Color(0xFFF4F4F5)
        } else {
            if (selected) Color(0xFFE4E4E7) else Color(0xFF1F1F22)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "filter chip background",
    )
    val foreground by animateColorAsState(
        targetValue = if (light) {
            if (selected) Color.White else Color(0xFF52525B)
        } else {
            if (selected) Color(0xFF18181B) else Color(0xFFA1A1AA)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "filter chip foreground",
    )
    return FilterChipDefaults.filterChipColors(
        containerColor = background,
        selectedContainerColor = background,
        disabledContainerColor = background,
        disabledSelectedContainerColor = background,
        labelColor = foreground,
        selectedLabelColor = foreground,
        disabledLabelColor = foreground,
        iconColor = foreground,
        selectedLeadingIconColor = foreground,
        disabledLeadingIconColor = foreground,
        selectedTrailingIconColor = foreground,
        disabledTrailingIconColor = foreground,
    )
}

@PreviewsDayNight
@Composable
internal fun RoomListFiltersViewPreview(@PreviewParameter(RoomListFiltersStatePreviewParam::class) state: RoomListFiltersState) = ElementPreview {
    RoomListFiltersView(
        modifier = Modifier.padding(vertical = 4.dp),
        state = state,
    )
}
