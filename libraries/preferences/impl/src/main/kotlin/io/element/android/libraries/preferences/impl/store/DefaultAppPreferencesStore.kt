/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.preferences.impl.store

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.matrix.api.media.MediaPreviewValue
import io.element.android.libraries.matrix.api.tracing.LogLevel
import io.element.android.libraries.matrix.api.tracing.TraceLogPack
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import io.element.android.libraries.preferences.api.store.CustomRoomTag
import io.element.android.libraries.preferences.api.store.DEFAULT_CUSTOM_ROOM_TAG_ICON
import io.element.android.libraries.preferences.api.store.MAX_CUSTOM_ROOM_TAGS
import io.element.android.libraries.preferences.api.store.MAX_CUSTOM_ROOM_TAG_NAME_LENGTH
import io.element.android.libraries.preferences.api.store.NotificationSound
import io.element.android.libraries.preferences.api.store.NotificationSound.Companion.toStored
import io.element.android.libraries.preferences.api.store.NotificationSoundChannelConfig
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.preferences.api.store.sanitizeCustomRoomTagIcon
import io.element.android.libraries.preferences.api.store.takeCodePoints
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

private val developerModeKey = booleanPreferencesKey("developerMode")
private val customElementCallBaseUrlKey = stringPreferencesKey("elementCallBaseUrl")
private val themeKey = stringPreferencesKey("theme")
private val hideInviteAvatarsKey = booleanPreferencesKey("hideInviteAvatars")
private val otherAccountsExpandedKey = booleanPreferencesKey("otherAccountsExpanded")
private val timelineMediaPreviewValueKey = stringPreferencesKey("timelineMediaPreviewValue")
private val liveLocationMinimumDistanceUpdateKey = intPreferencesKey("liveLocationMinimumDistanceUpdate")
private val logLevelKey = stringPreferencesKey("logLevel")
private val traceLogPacksKey = stringPreferencesKey("traceLogPacks")
private val homeserverHistoryKey = stringPreferencesKey("homeserverHistory")
private val messageSoundUriKey = stringPreferencesKey("notificationMessageSoundUri")
private val messageSoundChannelVersionKey = intPreferencesKey("notificationMessageSoundChannelVersion")
private val messageSoundDisplayNameKey = stringPreferencesKey("notificationMessageSoundDisplayName")
private val callRingtoneUriKey = stringPreferencesKey("notificationCallRingtoneUri")
private val callRingtoneChannelVersionKey = intPreferencesKey("notificationCallRingtoneChannelVersion")
private val callRingtoneDisplayNameKey = stringPreferencesKey("notificationCallRingtoneDisplayName")
private val customRoomTagsKey = stringPreferencesKey("syncmeCustomRoomTags")
private val activeCustomRoomTagIdKey = stringPreferencesKey("syncmeActiveCustomRoomTagId")
private val activeCustomRoomTagIdsKey = stringSetPreferencesKey("syncmeActiveCustomRoomTagIds")
private val legacyCustomTagsOwnerKey = stringPreferencesKey("syncmeCustomRoomTagsLegacyOwner")

// URLs never contain a newline, so it is a safe delimiter to persist an ordered list in a single String.
private const val HOMESERVER_HISTORY_DELIMITER = "\n"
private const val MAX_HOMESERVER_HISTORY_SIZE = 20
private const val CUSTOM_TAG_RECORD_SEPARATOR = "\n"
private const val CUSTOM_TAG_FIELD_SEPARATOR = "\t"
private const val CUSTOM_TAG_ROOM_SEPARATOR = "\u001f"

@ContributesBinding(AppScope::class)
class DefaultAppPreferencesStore(
    private val buildMeta: BuildMeta,
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
) : AppPreferencesStore {
    private val store = preferenceDataStoreFactory.create("elementx_preferences")

    override suspend fun setDeveloperModeEnabled(enabled: Boolean) {
        store.edit { prefs ->
            prefs[developerModeKey] = enabled
        }
    }

    override fun isDeveloperModeEnabledFlow(): Flow<Boolean> {
        return store.data.map { prefs ->
            // disabled by default on release and nightly, enabled by default on debug
            prefs[developerModeKey] ?: (buildMeta.buildType == BuildType.DEBUG)
        }
    }

    override suspend fun setCustomElementCallBaseUrl(string: String?) {
        store.edit { prefs ->
            if (string != null) {
                prefs[customElementCallBaseUrlKey] = string
            } else {
                prefs.remove(customElementCallBaseUrlKey)
            }
        }
    }

    override fun getCustomElementCallBaseUrlFlow(): Flow<String?> {
        return store.data.map { prefs ->
            prefs[customElementCallBaseUrlKey]
        }
    }

    override suspend fun setTheme(theme: String) {
        store.edit { prefs ->
            prefs[themeKey] = theme
        }
    }

    override fun getThemeFlow(): Flow<String?> {
        return store.data.map { prefs ->
            // SyncMe defaults to the true-black OLED theme until the user chooses another one.
            prefs[themeKey] ?: "Black"
        }
    }

    override suspend fun setOtherAccountsExpanded(expanded: Boolean) {
        store.edit { prefs ->
            prefs[otherAccountsExpandedKey] = expanded
        }
    }

    override fun isOtherAccountsExpandedFlow(): Flow<Boolean> {
        return store.data.map { prefs ->
            prefs[otherAccountsExpandedKey] ?: true
        }
    }

    override suspend fun setLiveLocationMinimumDistanceInMetersUpdate(value: Int) {
        store.edit { prefs ->
            prefs[liveLocationMinimumDistanceUpdateKey] = value
        }
    }

    override fun getLiveLocationMinimumDistanceInMetersUpdateFlow(): Flow<Int> {
        return store.data.map { prefs ->
            prefs[liveLocationMinimumDistanceUpdateKey] ?: 10
        }
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override fun getHideInviteAvatarsFlow(): Flow<Boolean?> {
        return store.data.map { prefs ->
            prefs[hideInviteAvatarsKey]
        }
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override suspend fun setHideInviteAvatars(hide: Boolean?) {
        store.edit { prefs ->
            if (hide != null) {
                prefs[hideInviteAvatarsKey] = hide
            } else {
                prefs.remove(hideInviteAvatarsKey)
            }
        }
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override suspend fun setTimelineMediaPreviewValue(mediaPreviewValue: MediaPreviewValue?) {
        store.edit { prefs ->
            if (mediaPreviewValue != null) {
                prefs[timelineMediaPreviewValueKey] = mediaPreviewValue.name
            } else {
                prefs.remove(timelineMediaPreviewValueKey)
            }
        }
    }

    @Deprecated("Use MediaPreviewService instead. Kept only for migration.")
    override fun getTimelineMediaPreviewValueFlow(): Flow<MediaPreviewValue?> {
        return store.data.map { prefs ->
            prefs[timelineMediaPreviewValueKey]?.let { MediaPreviewValue.valueOf(it) }
        }
    }

    override suspend fun setTracingLogLevel(logLevel: LogLevel) {
        store.edit { prefs ->
            prefs[logLevelKey] = logLevel.name
        }
    }

    override fun getTracingLogLevelFlow(): Flow<LogLevel> {
        return store.data.map { prefs ->
            prefs[logLevelKey]?.let { LogLevel.valueOf(it) } ?: buildMeta.defaultLogLevel()
        }
    }

    override suspend fun setTracingLogPacks(targets: Set<TraceLogPack>) {
        val value = targets.joinToString(",") { it.key }
        store.edit { prefs ->
            prefs[traceLogPacksKey] = value
        }
    }

    override fun getTracingLogPacksFlow(): Flow<Set<TraceLogPack>> {
        return store.data.map { prefs ->
            prefs[traceLogPacksKey]
                ?.split(",")
                ?.mapNotNull { value -> TraceLogPack.entries.find { it.key == value } }
                ?.toSet()
                ?: emptySet()
        }
    }

    override fun getHomeserverHistoryFlow(): Flow<List<String>> {
        return store.data.map { prefs -> prefs.readHomeserverHistory() }
    }

    override suspend fun addHomeserverToHistory(url: String) {
        val normalized = url.trim().lowercase()
        if (normalized.isEmpty()) return
        store.edit { prefs ->
            val updated = (listOf(normalized) + prefs.readHomeserverHistory().filter { it != normalized })
                .take(MAX_HOMESERVER_HISTORY_SIZE)
            prefs[homeserverHistoryKey] = updated.joinToString(HOMESERVER_HISTORY_DELIMITER)
        }
    }

    override fun getMessageSoundFlow(): Flow<NotificationSound> {
        return store.data.map { prefs -> NotificationSound.fromStored(prefs[messageSoundUriKey]) }
    }

    override suspend fun setMessageSoundAndIncrementVersion(sound: NotificationSound, title: String?): Int {
        var newVersion = 0
        store.edit { prefs ->
            val stored = sound.toStored()
            if (stored != null) {
                prefs[messageSoundUriKey] = stored
            } else {
                prefs.remove(messageSoundUriKey)
            }
            // Clear title on non-Custom so the picker doesn't show a stale label after a revert.
            if (sound is NotificationSound.Custom && !title.isNullOrBlank()) {
                prefs[messageSoundDisplayNameKey] = title
            } else {
                prefs.remove(messageSoundDisplayNameKey)
            }
            newVersion = (prefs[messageSoundChannelVersionKey] ?: 0) + 1
            prefs[messageSoundChannelVersionKey] = newVersion
        }
        return newVersion
    }

    override fun getMessageSoundDisplayNameFlow(): Flow<String?> {
        return store.data.map { prefs -> prefs[messageSoundDisplayNameKey] }
    }

    override fun getCallRingtoneFlow(): Flow<NotificationSound> {
        return store.data.map { prefs -> NotificationSound.fromStored(prefs[callRingtoneUriKey]) }
    }

    override suspend fun setCallRingtoneAndIncrementVersion(sound: NotificationSound, title: String?): Int {
        var newVersion = 0
        store.edit { prefs ->
            val stored = sound.toStored()
            if (stored != null) {
                prefs[callRingtoneUriKey] = stored
            } else {
                prefs.remove(callRingtoneUriKey)
            }
            if (sound is NotificationSound.Custom && !title.isNullOrBlank()) {
                prefs[callRingtoneDisplayNameKey] = title
            } else {
                prefs.remove(callRingtoneDisplayNameKey)
            }
            newVersion = (prefs[callRingtoneChannelVersionKey] ?: 0) + 1
            prefs[callRingtoneChannelVersionKey] = newVersion
        }
        return newVersion
    }

    override fun getCallRingtoneDisplayNameFlow(): Flow<String?> {
        return store.data.map { prefs -> prefs[callRingtoneDisplayNameKey] }
    }

    override suspend fun getNotificationSoundChannelConfig(): NotificationSoundChannelConfig {
        val prefs = store.data.first()
        return NotificationSoundChannelConfig(
            messageSound = NotificationSound.fromStored(prefs[messageSoundUriKey]),
            messageSoundVersion = prefs[messageSoundChannelVersionKey] ?: 0,
            messageSoundDisplayName = prefs[messageSoundDisplayNameKey],
            callRingtone = NotificationSound.fromStored(prefs[callRingtoneUriKey]),
            callRingtoneVersion = prefs[callRingtoneChannelVersionKey] ?: 0,
            callRingtoneDisplayName = prefs[callRingtoneDisplayNameKey],
        )
    }

    override fun getCustomRoomTagsFlow(accountId: String): Flow<List<CustomRoomTag>> {
        return store.data
            .onStart { migrateLegacyTagsIfNeeded(accountId) }
            .map { prefs -> prefs.readCustomRoomTags(accountId) }
    }

    override fun getActiveCustomRoomTagIdFlow(accountId: String): Flow<String?> {
        return getActiveCustomRoomTagIdsFlow(accountId).map { it.firstOrNull() }
    }

    override fun getActiveCustomRoomTagIdsFlow(accountId: String): Flow<Set<String>> =
        store.data
            .onStart { migrateLegacyTagsIfNeeded(accountId) }
            .map { it.readActiveCustomRoomTagIds(accountId) }

    private suspend fun migrateLegacyTagsIfNeeded(accountId: String) {
        if (accountId.isBlank()) return
        val current = store.data.first()
        if (current[customTagsKeyFor(accountId)] != null) return
        if (current[legacyCustomTagsOwnerKey] == null && !current[customRoomTagsKey].isNullOrEmpty()) {
            store.edit { prefs -> prefs.ensureAccountTagsInitialized(accountId) }
        }
    }

    override suspend fun toggleActiveCustomRoomTag(tagId: String, accountId: String) {
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            if (prefs.readCustomRoomTags(accountId).none { it.id == tagId }) return@edit
            val active = prefs.readActiveCustomRoomTagIds(accountId)
            prefs.writeActiveCustomRoomTagIds(accountId, if (tagId in active) active - tagId else active + tagId)
        }
    }

    override suspend fun clearActiveCustomRoomTags(accountId: String) {
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            prefs.writeActiveCustomRoomTagIds(accountId, emptySet())
        }
    }

    override suspend fun createCustomRoomTag(name: String, icon: String, accountId: String): String? {
        val normalizedName = name.trim().takeCodePoints(MAX_CUSTOM_ROOM_TAG_NAME_LENGTH)
        if (normalizedName.isBlank()) return null
        val sanitizedIcon = sanitizeCustomRoomTagIcon(icon)
        var createdId: String? = null
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            val existing = prefs.readCustomRoomTags(accountId)
            if (existing.size >= MAX_CUSTOM_ROOM_TAGS) return@edit
            if (existing.any { it.name.equals(normalizedName, ignoreCase = true) }) return@edit
            val id = java.util.UUID.randomUUID().toString()
            prefs.writeCustomRoomTags(accountId, existing + CustomRoomTag(id, normalizedName, emptySet(), sanitizedIcon))
            createdId = id
        }
        return createdId
    }

    override suspend fun renameCustomRoomTag(tagId: String, name: String, accountId: String): Boolean {
        val normalized = name.trim().takeCodePoints(MAX_CUSTOM_ROOM_TAG_NAME_LENGTH)
        if (normalized.isBlank()) return false
        var changed = false
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            val tags = prefs.readCustomRoomTags(accountId)
            if (tags.any { it.id != tagId && it.name.equals(normalized, ignoreCase = true) }) return@edit
            if (tags.none { it.id == tagId }) return@edit
            prefs.writeCustomRoomTags(accountId, tags.map { if (it.id == tagId) it.copy(name = normalized) else it })
            changed = true
        }
        return changed
    }

    override suspend fun clearCustomRoomTagChats(tagId: String, accountId: String) {
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            prefs.writeCustomRoomTags(
                accountId,
                prefs.readCustomRoomTags(accountId).map { if (it.id == tagId) it.copy(roomIds = emptySet()) else it },
            )
        }
    }

    override suspend fun deleteCustomRoomTag(tagId: String, accountId: String) {
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            val active = prefs.readActiveCustomRoomTagIds(accountId) - tagId
            val updated = prefs.readCustomRoomTags(accountId).filterNot { it.id == tagId }
            prefs.writeCustomRoomTags(accountId, updated)
            prefs.writeActiveCustomRoomTagIds(accountId, active)
        }
    }

    override suspend fun setActiveCustomRoomTagId(tagId: String?, accountId: String) {
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            val validIds = prefs.readCustomRoomTags(accountId).map { it.id }.toSet()
            prefs.writeActiveCustomRoomTagIds(accountId, setOfNotNull(tagId).intersect(validIds))
        }
    }

    override suspend fun toggleRoomInCustomTag(tagId: String, roomId: String, accountId: String) {
        store.edit { prefs ->
            prefs.ensureAccountTagsInitialized(accountId)
            val updated = prefs.readCustomRoomTags(accountId).map { tag ->
                if (tag.id != tagId) {
                    tag
                } else {
                    val rooms = tag.roomIds.toMutableSet()
                    if (!rooms.add(roomId)) rooms.remove(roomId)
                    tag.copy(roomIds = rooms)
                }
            }
            prefs.writeCustomRoomTags(accountId, updated)
        }
    }

    override suspend fun reset() {
        store.edit { it.clear() }
    }
}

private fun accountKeySuffix(accountId: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(accountId.toByteArray(Charsets.UTF_8))
        .take(8)
        .joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }

private fun customTagsKeyFor(accountId: String) =
    if (accountId.isBlank()) customRoomTagsKey else stringPreferencesKey("syncmeCustomRoomTags_${accountKeySuffix(accountId)}")

private fun activeCustomTagIdsKeyFor(accountId: String) =
    if (accountId.isBlank()) activeCustomRoomTagIdsKey else stringSetPreferencesKey("syncmeActiveCustomRoomTagIds_${accountKeySuffix(accountId)}")

private fun androidx.datastore.preferences.core.MutablePreferences.ensureAccountTagsInitialized(accountId: String) {
    if (accountId.isBlank()) return
    val scopedTagsKey = customTagsKeyFor(accountId)
    if (this[scopedTagsKey] != null) return
    val legacyOwner = this[legacyCustomTagsOwnerKey]
    val legacyTags = this[customRoomTagsKey]
    if (legacyOwner == null && !legacyTags.isNullOrEmpty()) {
        this[legacyCustomTagsOwnerKey] = accountId
        this[scopedTagsKey] = legacyTags
        val legacyActive = this[activeCustomRoomTagIdsKey] ?: setOfNotNull(this[activeCustomRoomTagIdKey])
        this[activeCustomTagIdsKeyFor(accountId)] = legacyActive
        remove(customRoomTagsKey)
        remove(activeCustomRoomTagIdsKey)
        remove(activeCustomRoomTagIdKey)
    } else {
        this[scopedTagsKey] = ""
    }
}

private fun Preferences.readActiveCustomRoomTagIds(accountId: String): Set<String> {
    val validTagIds = readCustomRoomTags(accountId).map { it.id }.toSet()
    if (accountId.isBlank()) {
        val saved = this[activeCustomRoomTagIdsKey] ?: setOfNotNull(this[activeCustomRoomTagIdKey])
        return saved.intersect(validTagIds)
    }
    val scopedTagsKey = customTagsKeyFor(accountId)
    val saved = if (this[scopedTagsKey] != null) {
        this[activeCustomTagIdsKeyFor(accountId)].orEmpty()
    } else if (this[legacyCustomTagsOwnerKey] == null || this[legacyCustomTagsOwnerKey] == accountId) {
        this[activeCustomRoomTagIdsKey] ?: setOfNotNull(this[activeCustomRoomTagIdKey])
    } else {
        emptySet()
    }
    return saved.intersect(validTagIds)
}

private fun androidx.datastore.preferences.core.MutablePreferences.writeActiveCustomRoomTagIds(
    accountId: String,
    activeIds: Set<String>,
) {
    this[activeCustomTagIdsKeyFor(accountId)] = activeIds
    if (accountId.isBlank()) {
        remove(activeCustomRoomTagIdKey)
    }
}

private fun Preferences.readCustomRoomTags(accountId: String): List<CustomRoomTag> {
    val raw = if (accountId.isBlank()) {
        this[customRoomTagsKey].orEmpty()
    } else {
        val scopedKey = customTagsKeyFor(accountId)
        this[scopedKey] ?: if (this[legacyCustomTagsOwnerKey] == null || this[legacyCustomTagsOwnerKey] == accountId) {
            this[customRoomTagsKey].orEmpty()
        } else {
            ""
        }
    }
    if (raw.isEmpty()) return emptyList()
    return raw.split(CUSTOM_TAG_RECORD_SEPARATOR)
        .mapNotNull { record ->
            val parts = record.split(CUSTOM_TAG_FIELD_SEPARATOR, limit = 4)
            if (parts.size < 2) return@mapNotNull null
            val id = parts[0]
            val name = parts[1].takeCodePoints(MAX_CUSTOM_ROOM_TAG_NAME_LENGTH)
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val roomIds = parts.getOrNull(2)
                .orEmpty()
                .split(CUSTOM_TAG_ROOM_SEPARATOR)
                .filter { it.isNotEmpty() }
                .toSet()
            val icon = parts.getOrNull(3)?.let(::sanitizeCustomRoomTagIcon) ?: DEFAULT_CUSTOM_ROOM_TAG_ICON
            CustomRoomTag(id = id, name = name, roomIds = roomIds, icon = icon)
        }
        .take(MAX_CUSTOM_ROOM_TAGS)
}

private fun androidx.datastore.preferences.core.MutablePreferences.writeCustomRoomTags(
    accountId: String,
    tags: List<CustomRoomTag>,
) {
    this[customTagsKeyFor(accountId)] = tags.take(MAX_CUSTOM_ROOM_TAGS).joinToString(CUSTOM_TAG_RECORD_SEPARATOR) { tag ->
        val safeName = tag.name
            .replace(CUSTOM_TAG_FIELD_SEPARATOR, " ")
            .replace(CUSTOM_TAG_RECORD_SEPARATOR, " ")
            .takeCodePoints(MAX_CUSTOM_ROOM_TAG_NAME_LENGTH)
        val safeRooms = tag.roomIds
            .map { it.replace(CUSTOM_TAG_ROOM_SEPARATOR, "") }
            .joinToString(CUSTOM_TAG_ROOM_SEPARATOR)
        val safeIcon = sanitizeCustomRoomTagIcon(tag.icon)
            .replace(CUSTOM_TAG_FIELD_SEPARATOR, "")
            .replace(CUSTOM_TAG_RECORD_SEPARATOR, "")
        listOf(tag.id, safeName, safeRooms, safeIcon).joinToString(CUSTOM_TAG_FIELD_SEPARATOR)
    }
}

private fun Preferences.readHomeserverHistory(): List<String> {
    return this[homeserverHistoryKey]
        ?.split(HOMESERVER_HISTORY_DELIMITER)
        ?.filter { it.isNotEmpty() }
        ?: emptyList()
}

private fun BuildMeta.defaultLogLevel(): LogLevel {
    return when (buildType) {
        BuildType.DEBUG -> LogLevel.TRACE
        BuildType.NIGHTLY -> LogLevel.DEBUG
        BuildType.RELEASE -> LogLevel.INFO
    }
}
