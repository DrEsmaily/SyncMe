/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.preferences.test

import io.element.android.libraries.matrix.api.media.MediaPreviewValue
import io.element.android.libraries.matrix.api.tracing.LogLevel
import io.element.android.libraries.matrix.api.tracing.TraceLogPack
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import io.element.android.libraries.preferences.api.store.CustomRoomTag
import io.element.android.libraries.preferences.api.store.MAX_CUSTOM_ROOM_TAGS
import io.element.android.libraries.preferences.api.store.MAX_CUSTOM_ROOM_TAG_NAME_LENGTH
import io.element.android.libraries.preferences.api.store.NotificationSound
import io.element.android.libraries.preferences.api.store.NotificationSoundChannelConfig
import io.element.android.libraries.preferences.api.store.sanitizeCustomRoomTagIcon
import io.element.android.libraries.preferences.api.store.takeCodePoints
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

class InMemoryAppPreferencesStore(
    isDeveloperModeEnabled: Boolean = false,
    isOtherAccountsExpanded: Boolean = true,
    customElementCallBaseUrl: String? = null,
    hideInviteAvatars: Boolean? = null,
    timelineMediaPreviewValue: MediaPreviewValue? = null,
    theme: String? = null,
    liveLocationMinimumDistanceUpdate: Int = 10,
    logLevel: LogLevel = LogLevel.INFO,
    traceLogPacks: Set<TraceLogPack> = emptySet(),
    homeserverHistory: List<String> = emptyList(),
    messageSound: NotificationSound = NotificationSound.SystemDefault,
    messageSoundChannelVersion: Int = 0,
    messageSoundDisplayName: String? = null,
    callRingtone: NotificationSound = NotificationSound.SystemDefault,
    callRingtoneChannelVersion: Int = 0,
    callRingtoneDisplayName: String? = null,
    customRoomTags: List<CustomRoomTag> = emptyList(),
    activeCustomRoomTagId: String? = null,
) : AppPreferencesStore {
    private val isDeveloperModeEnabled = MutableStateFlow(isDeveloperModeEnabled)
    private val isOtherAccountsExpanded = MutableStateFlow(isOtherAccountsExpanded)
    private val customElementCallBaseUrl = MutableStateFlow(customElementCallBaseUrl)
    private val theme = MutableStateFlow(theme)
    private val liveLocationMinimumDistanceUpdate = MutableStateFlow(liveLocationMinimumDistanceUpdate)
    private val logLevel = MutableStateFlow(logLevel)
    private val tracingLogPacks = MutableStateFlow(traceLogPacks)
    private val homeserverHistory = MutableStateFlow(homeserverHistory)
    private val hideInviteAvatars = MutableStateFlow(hideInviteAvatars)
    private val timelineMediaPreviewValue = MutableStateFlow(timelineMediaPreviewValue)
    private val messageSound = MutableStateFlow(messageSound)
    private val messageSoundChannelVersion = MutableStateFlow(messageSoundChannelVersion)
    private val messageSoundDisplayName = MutableStateFlow(messageSoundDisplayName)
    private val callRingtone = MutableStateFlow(callRingtone)
    private val callRingtoneChannelVersion = MutableStateFlow(callRingtoneChannelVersion)
    private val callRingtoneDisplayName = MutableStateFlow(callRingtoneDisplayName)
    private val customRoomTags = MutableStateFlow(customRoomTags)
    private val activeCustomRoomTagIds = MutableStateFlow(setOfNotNull(activeCustomRoomTagId))

    override suspend fun setDeveloperModeEnabled(enabled: Boolean) {
        isDeveloperModeEnabled.value = enabled
    }

    override fun isDeveloperModeEnabledFlow(): Flow<Boolean> {
        return isDeveloperModeEnabled
    }

    override suspend fun setOtherAccountsExpanded(expanded: Boolean) {
        isOtherAccountsExpanded.value = expanded
    }

    override fun isOtherAccountsExpandedFlow(): Flow<Boolean> {
        return isOtherAccountsExpanded
    }

    override suspend fun setCustomElementCallBaseUrl(string: String?) {
        customElementCallBaseUrl.tryEmit(string)
    }

    override fun getCustomElementCallBaseUrlFlow(): Flow<String?> {
        return customElementCallBaseUrl
    }

    override suspend fun setTheme(theme: String) {
        this.theme.value = theme
    }

    override fun getThemeFlow(): Flow<String?> {
        return theme
    }

    override suspend fun setLiveLocationMinimumDistanceInMetersUpdate(value: Int) {
        liveLocationMinimumDistanceUpdate.value = value
    }

    override fun getLiveLocationMinimumDistanceInMetersUpdateFlow(): Flow<Int> {
        return liveLocationMinimumDistanceUpdate
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override fun getHideInviteAvatarsFlow(): Flow<Boolean?> {
        return hideInviteAvatars
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override fun getTimelineMediaPreviewValueFlow(): Flow<MediaPreviewValue?> {
        return timelineMediaPreviewValue
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override suspend fun setHideInviteAvatars(hide: Boolean?) {
        hideInviteAvatars.value = hide
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override suspend fun setTimelineMediaPreviewValue(mediaPreviewValue: MediaPreviewValue?) {
        timelineMediaPreviewValue.value = mediaPreviewValue
    }

    override suspend fun setTracingLogLevel(logLevel: LogLevel) {
        this.logLevel.value = logLevel
    }

    override fun getTracingLogLevelFlow(): Flow<LogLevel> {
        return logLevel
    }

    override suspend fun setTracingLogPacks(targets: Set<TraceLogPack>) {
        tracingLogPacks.value = targets
    }

    override fun getTracingLogPacksFlow(): Flow<Set<TraceLogPack>> {
        return tracingLogPacks
    }

    override fun getHomeserverHistoryFlow(): Flow<List<String>> {
        return homeserverHistory
    }

    override suspend fun addHomeserverToHistory(url: String) {
        val normalized = url.trim().lowercase()
        if (normalized.isEmpty()) return
        homeserverHistory.update { current ->
            (listOf(normalized) + current.filter { it != normalized }).take(10)
        }
    }

    override fun getMessageSoundFlow(): Flow<NotificationSound> {
        return messageSound
    }

    override suspend fun setMessageSoundAndIncrementVersion(sound: NotificationSound, title: String?): Int {
        messageSound.value = sound
        messageSoundDisplayName.value = if (sound is NotificationSound.Custom && !title.isNullOrBlank()) title else null
        return messageSoundChannelVersion.updateAndGet { it + 1 }
    }

    override fun getMessageSoundDisplayNameFlow(): Flow<String?> {
        return messageSoundDisplayName
    }

    override fun getCallRingtoneFlow(): Flow<NotificationSound> {
        return callRingtone
    }

    override suspend fun setCallRingtoneAndIncrementVersion(sound: NotificationSound, title: String?): Int {
        callRingtone.value = sound
        callRingtoneDisplayName.value = if (sound is NotificationSound.Custom && !title.isNullOrBlank()) title else null
        return callRingtoneChannelVersion.updateAndGet { it + 1 }
    }

    override fun getCallRingtoneDisplayNameFlow(): Flow<String?> {
        return callRingtoneDisplayName
    }

    override suspend fun getNotificationSoundChannelConfig(): NotificationSoundChannelConfig {
        return NotificationSoundChannelConfig(
            messageSound = messageSound.value,
            messageSoundVersion = messageSoundChannelVersion.value,
            messageSoundDisplayName = messageSoundDisplayName.value,
            callRingtone = callRingtone.value,
            callRingtoneVersion = callRingtoneChannelVersion.value,
            callRingtoneDisplayName = callRingtoneDisplayName.value,
        )
    }

    private val tagsLock = Any()
    private val scopedCustomRoomTags = mutableMapOf("" to MutableStateFlow(customRoomTags))
    private val scopedActiveCustomRoomTagIds = mutableMapOf("" to MutableStateFlow(setOfNotNull(activeCustomRoomTagId)))
    private var legacyOwnerAccountId: String? = null

    private fun tagsFlowFor(accountId: String): MutableStateFlow<List<CustomRoomTag>> = synchronized(tagsLock) {
        scopedCustomRoomTags.getOrPut(accountId) {
            val legacyTags = scopedCustomRoomTags[""]?.value.orEmpty()
            if (accountId.isNotBlank() && legacyOwnerAccountId == null && legacyTags.isNotEmpty()) {
                legacyOwnerAccountId = accountId
                val legacyActive = scopedActiveCustomRoomTagIds[""]?.value.orEmpty()
                scopedActiveCustomRoomTagIds[accountId] = MutableStateFlow(legacyActive)
                scopedCustomRoomTags[""]?.value = emptyList()
                scopedActiveCustomRoomTagIds[""]?.value = emptySet()
                MutableStateFlow(legacyTags)
            } else {
                MutableStateFlow(emptyList())
            }
        }
    }

    private fun activeTagIdsFlowFor(accountId: String): MutableStateFlow<Set<String>> = synchronized(tagsLock) {
        tagsFlowFor(accountId)
        scopedActiveCustomRoomTagIds.getOrPut(accountId) { MutableStateFlow(emptySet()) }
    }

    override fun getCustomRoomTagsFlow(accountId: String): Flow<List<CustomRoomTag>> = tagsFlowFor(accountId)

    override fun getActiveCustomRoomTagIdFlow(accountId: String): Flow<String?> =
        getActiveCustomRoomTagIdsFlow(accountId).map { it.firstOrNull() }

    override fun getActiveCustomRoomTagIdsFlow(accountId: String): Flow<Set<String>> = activeTagIdsFlowFor(accountId)

    override suspend fun toggleActiveCustomRoomTag(tagId: String, accountId: String) {
        synchronized(tagsLock) {
            val tagsFlow = tagsFlowFor(accountId)
            val activeFlow = activeTagIdsFlowFor(accountId)
            if (tagsFlow.value.none { it.id == tagId }) return
            activeFlow.update { if (tagId in it) it - tagId else it + tagId }
        }
    }

    override suspend fun clearActiveCustomRoomTags(accountId: String) = synchronized(tagsLock) {
        activeTagIdsFlowFor(accountId).value = emptySet()
    }

    override suspend fun createCustomRoomTag(name: String, icon: String, accountId: String): String? = synchronized(tagsLock) {
        val normalized = name.trim().takeCodePoints(MAX_CUSTOM_ROOM_TAG_NAME_LENGTH)
        if (normalized.isBlank()) return null
        val tagsFlow = tagsFlowFor(accountId)
        if (tagsFlow.value.size >= MAX_CUSTOM_ROOM_TAGS) return null
        if (tagsFlow.value.any { it.name.equals(normalized, ignoreCase = true) }) return null
        val id = java.util.UUID.randomUUID().toString()
        val sanitizedIcon = sanitizeCustomRoomTagIcon(icon)
        tagsFlow.value = tagsFlow.value + CustomRoomTag(id, normalized, emptySet(), sanitizedIcon)
        return id
    }

    override suspend fun renameCustomRoomTag(tagId: String, name: String, accountId: String): Boolean = synchronized(tagsLock) {
        val normalized = name.trim().takeCodePoints(MAX_CUSTOM_ROOM_TAG_NAME_LENGTH)
        val tagsFlow = tagsFlowFor(accountId)
        if (normalized.isBlank() || tagsFlow.value.any { it.id != tagId && it.name.equals(normalized, ignoreCase = true) }) return false
        if (tagsFlow.value.none { it.id == tagId }) return false
        tagsFlow.value = tagsFlow.value.map { if (it.id == tagId) it.copy(name = normalized) else it }
        return true
    }

    override suspend fun clearCustomRoomTagChats(tagId: String, accountId: String) = synchronized(tagsLock) {
        val tagsFlow = tagsFlowFor(accountId)
        tagsFlow.value = tagsFlow.value.map { if (it.id == tagId) it.copy(roomIds = emptySet()) else it }
    }

    override suspend fun deleteCustomRoomTag(tagId: String, accountId: String) = synchronized(tagsLock) {
        val tagsFlow = tagsFlowFor(accountId)
        tagsFlow.value = tagsFlow.value.filterNot { it.id == tagId }
        activeTagIdsFlowFor(accountId).update { it - tagId }
    }

    override suspend fun setActiveCustomRoomTagId(tagId: String?, accountId: String) = synchronized(tagsLock) {
        val tagsFlow = tagsFlowFor(accountId)
        activeTagIdsFlowFor(accountId).value = setOfNotNull(tagId?.takeIf { id -> tagsFlow.value.any { it.id == id } })
    }

    override suspend fun toggleRoomInCustomTag(tagId: String, roomId: String, accountId: String) = synchronized(tagsLock) {
        val tagsFlow = tagsFlowFor(accountId)
        tagsFlow.value = tagsFlow.value.map { tag ->
            if (tag.id != tagId) tag else {
                val rooms = tag.roomIds.toMutableSet()
                if (!rooms.add(roomId)) rooms.remove(roomId)
                tag.copy(roomIds = rooms)
            }
        }
    }

    override suspend fun reset() {
        // No op
    }
}
