/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import im.vector.app.features.analytics.plan.Interaction
import io.element.android.features.knockrequests.api.KnockRequestPermissions
import io.element.android.features.knockrequests.api.knockRequestPermissions
import io.element.android.features.leaveroom.api.LeaveRoomEvent
import io.element.android.features.leaveroom.api.LeaveRoomState
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomdetails.impl.members.details.RoomMemberDetailsPresenter
import io.element.android.features.roomdetailsedit.api.RoomDetailsEditPermissions
import io.element.android.features.roomdetailsedit.api.roomDetailsEditPermissions
import io.element.android.features.securityandprivacy.api.SecurityAndPrivacyPermissions
import io.element.android.features.securityandprivacy.api.securityAndPrivacyPermissions
import io.element.android.libraries.androidutils.clipboard.ClipboardHelper
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.join.JoinRule
import io.element.android.libraries.matrix.api.room.joinedRoomMembers
import io.element.android.libraries.matrix.api.room.powerlevels.canEditRolesAndPermissions
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsAsState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.room.roomNotificationSettings
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import io.element.android.libraries.matrix.api.user.onlineMemberCount
import io.element.android.libraries.matrix.ui.presence.observePresence
import io.element.android.libraries.matrix.ui.room.getDirectRoomMember
import io.element.android.libraries.matrix.ui.room.roomMemberIdentityStateChange
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import io.element.android.libraries.preferences.api.store.SessionPreferencesStore
import io.element.android.libraries.push.api.notifications.NotificationCleaner
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analyticsproviders.api.trackers.captureInteraction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

@AssistedInject
class RoomDetailsPresenter(
    @Assisted private val navigator: RoomDetailsNavigator,
    private val client: MatrixClient,
    private val room: JoinedRoom,
    private val notificationSettingsService: NotificationSettingsService,
    private val roomMembersDetailsPresenterFactory: RoomMemberDetailsPresenter.Factory,
    private val leaveRoomPresenter: Presenter<LeaveRoomState>,
    private val roomCallStatePresenter: Presenter<RoomCallState>,
    private val dispatchers: CoroutineDispatchers,
    private val analyticsService: AnalyticsService,
    private val clipboardHelper: ClipboardHelper,
    private val toastHelper: ToastHelper,
    private val appPreferencesStore: AppPreferencesStore,
    private val sessionPreferencesStore: SessionPreferencesStore,
    private val notificationCleaner: NotificationCleaner,
) : Presenter<RoomDetailsState> {
    @AssistedFactory
    interface Factory {
        fun create(
            navigator: RoomDetailsNavigator,
        ): RoomDetailsPresenter
    }

    @Composable
    override fun present(): RoomDetailsState {
        val scope = rememberCoroutineScope()
        val leaveRoomState = leaveRoomPresenter.present()
        val roomInfo by room.roomInfoFlow.collectAsState()
        val roomAvatar by remember { derivedStateOf { roomInfo.avatarUrl } }

        val roomName by remember { derivedStateOf { roomInfo.name?.trim().orEmpty() } }
        val roomTopic by remember { derivedStateOf { roomInfo.topic } }
        val isFavorite by remember { derivedStateOf { roomInfo.isFavorite } }
        val joinRule by remember { derivedStateOf { roomInfo.joinRule } }
        val hasNewContent by remember {
            derivedStateOf {
                roomInfo.numUnreadMessages > 0 ||
                    roomInfo.numUnreadMentions > 0 ||
                    roomInfo.numUnreadNotifications > 0 ||
                    roomInfo.isMarkedUnread
            }
        }

        val pinnedMessagesCount by remember { derivedStateOf { roomInfo.pinnedEventIds.size } }

        LaunchedEffect(Unit) {
            room.updateRoomNotificationSettings()
            observeNotificationSettings()
        }

        val isDm = roomInfo.isDm
        val membersState by room.membersStateFlow.collectAsState()
        val permissions by getPermissions()
        LaunchedEffect(room.roomId, isDm, permissions.canEditRolesAndPermissions) {
            if (roomInfo.joinedMembersCount <= 128 || (!isDm && permissions.canEditRolesAndPermissions)) {
                room.updateMembers()
            }
        }
        val joinedUsers = membersState.joinedRoomMembers().map { it.userId }.toSet()
        val dmMember by room.getDirectRoomMember(membersState)
        val presenceStates = client.observePresence(
            users = if (isDm) setOfNotNull(dmMember?.userId) else joinedUsers,
            priority = if (isDm) {
                io.element.android.libraries.matrix.api.user.PresencePriority.HIGH
            } else {
                io.element.android.libraries.matrix.api.user.PresencePriority.LOW
            },
            maxTracked = if (isDm) 1 else 48,
        )
        val canonicalAlias by remember { derivedStateOf { roomInfo.canonicalAlias } }
        val isEncrypted by remember { derivedStateOf { roomInfo.isEncrypted == true } }
        val roomMemberDetailsPresenter = roomMemberDetailsPresenter(dmMember?.userId)
        val roomType = getRoomType(dmMember)
        val roomCallState = roomCallStatePresenter.present()
        val joinedMemberCount by remember { derivedStateOf { roomInfo.joinedMembersCount } }

        val topicState = remember(permissions.editDetailsPermissions.canEditTopic, roomTopic, roomType) {
            val topic = roomTopic
            when {
                !topic.isNullOrBlank() -> RoomTopicState.ExistingTopic(topic)
                permissions.editDetailsPermissions.canEditTopic && roomType is RoomDetailsType.Room -> RoomTopicState.CanAddTopic
                else -> RoomTopicState.Hidden
            }
        }

        val knockRequestsCount by produceState<Int?>(null) {
            room.knockRequestsFlow.collect { value = it.size }
        }
        val canShowKnockRequests by remember {
            derivedStateOf { permissions.knockRequestsPermissions.hasAny && joinRule == JoinRule.Knock }
        }
        val canShowSecurityAndPrivacy by remember {
            derivedStateOf { !isDm && permissions.securityAndPrivacyPermissions.hasAny(isSpace = false, joinRule = joinRule) }
        }
        val isDeveloperModeEnabled by remember {
            appPreferencesStore.isDeveloperModeEnabledFlow()
        }.collectAsState(initial = false)

        val roomNotificationSettingsState by room.roomNotificationSettingsStateFlow.collectAsState()

        val closingGroup = remember { androidx.compose.runtime.mutableStateOf(false) }
        val closeGroupError = remember { androidx.compose.runtime.mutableStateOf<CloseGroupError?>(null) }
        val isMembersReady = membersState is io.element.android.libraries.matrix.api.room.RoomMembersState.Ready
        val roomMemberList = membersState.roomMembers().orEmpty()
        val myMember = roomMemberList.firstOrNull { it.userId == room.sessionId }
        val moderatableMembers = roomMemberList.filter {
            it.userId != room.sessionId &&
                it.membership in MODERATABLE_MEMBERSHIPS
        }
        val hasCompleteJoinedSnapshot = isMembersReady &&
            roomMemberList.count { it.membership == RoomMembershipState.JOIN }.toLong() >= roomInfo.joinedMembersCount
        val canCloseGroup = !isDm &&
            permissions.canEditRolesAndPermissions &&
            permissions.canBan &&
            hasCompleteJoinedSnapshot &&
            myMember != null &&
            moderatableMembers.isNotEmpty() &&
            moderatableMembers.all { it.powerLevel < myMember.powerLevel }

        val snackbarDispatcher = LocalSnackbarDispatcher.current
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()

        fun handleEvent(event: RoomDetailsEvent) {
            when (event) {
                RoomDetailsEvent.CloseGroupForEveryone -> {
                    if (!isDm && permissions.canEditRolesAndPermissions && permissions.canBan && !closingGroup.value) {
                        closingGroup.value = true
                        closeGroupError.value = null
                        client.sessionCoroutineScope.launch(dispatchers.io) {
                            try {
                                if (room.membersStateFlow.value !is io.element.android.libraries.matrix.api.room.RoomMembersState.Ready) {
                                    room.updateMembers()
                                }
                                val latestState = room.membersStateFlow.value
                                val latestInfo = room.roomInfoFlow.value
                                val allMembers = latestState.roomMembers().orEmpty()
                                val loadedJoined = allMembers.count { it.membership == RoomMembershipState.JOIN }.toLong()
                                val self = allMembers.firstOrNull { it.userId == room.sessionId }
                                if (latestState !is io.element.android.libraries.matrix.api.room.RoomMembersState.Ready ||
                                    self == null ||
                                    loadedJoined < latestInfo.joinedMembersCount
                                ) {
                                    closeGroupError.value = CloseGroupError.MembersUnavailable
                                    return@launch
                                }
                                val targets = allMembers.filter {
                                    it.userId != room.sessionId &&
                                        it.membership in MODERATABLE_MEMBERSHIPS
                                }
                                if (targets.any { it.powerLevel >= self.powerLevel }) {
                                    closeGroupError.value = CloseGroupError.HigherOrEqualRole
                                    return@launch
                                }
                                var bannedCount = 0
                                var failedCount = 0
                                for (member in targets) {
                                    if (room.banUser(member.userId, reason = CLOSE_GROUP_BAN_REASON).isSuccess) {
                                        bannedCount++
                                    } else {
                                        failedCount++
                                    }
                                }
                                if (failedCount == 0 && bannedCount == targets.size) {
                                    if (scope.coroutineContext[kotlinx.coroutines.Job]?.isActive == true) {
                                        kotlinx.coroutines.withContext(dispatchers.main) {
                                            leaveRoomState.eventSink(LeaveRoomEvent.LeaveRoom(room.roomId, needsConfirmation = false))
                                        }
                                    } else {
                                        notificationCleaner.clearMessagesForRoom(client.sessionId, room.roomId)
                                        room.leave()
                                    }
                                } else {
                                    closeGroupError.value = CloseGroupError.PartialFailure(
                                        banned = bannedCount,
                                        total = targets.size,
                                        failed = failedCount,
                                    )
                                }
                            } finally {
                                closingGroup.value = false
                            }
                        }
                    }
                }
                is RoomDetailsEvent.LeaveRoom -> {
                    leaveRoomState.eventSink(LeaveRoomEvent.LeaveRoom(room.roomId, needsConfirmation = event.needsConfirmation))
                }
                RoomDetailsEvent.MuteNotification -> {
                    scope.launch(dispatchers.io) {
                        notificationSettingsService.muteRoom(room.roomId)
                    }
                }
                RoomDetailsEvent.UnmuteNotification -> {
                    scope.launch(dispatchers.io) {
                        notificationSettingsService.unmuteRoom(room.roomId, isEncrypted, room.isDm())
                    }
                }
                is RoomDetailsEvent.SetFavorite -> scope.setFavorite(event.isFavorite)
                is RoomDetailsEvent.CopyToClipboard -> {
                    clipboardHelper.copyPlainText(event.text) {
                        snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_copied_to_clipboard))
                    }
                }
                is RoomDetailsEvent.CopyRoomId -> {
                    clipboardHelper.copyPlainText(room.roomId.value) {
                        toastHelper.show(CommonStrings.common_copied_to_clipboard)
                    }
                }
                is RoomDetailsEvent.MarkAsRead -> scope.markAsRead()
                is RoomDetailsEvent.MarkAsUnread -> scope.markAsUnread()
            }
        }

        val dmOtherMemberDetailsState = roomMemberDetailsPresenter?.present()

        val hasMemberVerificationViolations by produceState(false) {
            room.roomMemberIdentityStateChange(waitForEncryption = true)
                .onEach { identities -> value = identities.any { it.identityState == IdentityState.VerificationViolation } }
                .launchIn(this)
        }

        val canReportRoom by produceState(false) { value = client.canReportRoom() }

        return RoomDetailsState(
            roomId = room.roomId,
            roomName = roomName,
            roomAlias = canonicalAlias,
            roomAvatarUrl = roomAvatar,
            roomTopic = topicState,
            memberCount = joinedMemberCount,
            onlineMemberCount = presenceStates.onlineMemberCount(joinedUsers, joinedMemberCount),
            isEncrypted = isEncrypted,
            canInvite = permissions.canInvite,
            canCloseGroup = canCloseGroup,
            closingGroup = closingGroup.value,
            closeGroupError = closeGroupError.value,
            canEdit = roomType == RoomDetailsType.Room && permissions.editDetailsPermissions.hasAny,
            roomCallState = roomCallState,
            roomType = roomType,
            dmOtherMemberDetailsState = dmOtherMemberDetailsState,
            leaveRoomState = leaveRoomState,
            roomNotificationSettings = roomNotificationSettingsState.roomNotificationSettings(),
            isFavorite = isFavorite,
            displayRolesAndPermissionsSettings = !isDm && permissions.canEditRolesAndPermissions,
            isPublic = joinRule == JoinRule.Public,
            heroes = roomInfo.heroes,
            pinnedMessagesCount = pinnedMessagesCount,
            snackbarMessage = snackbarMessage,
            canShowKnockRequests = canShowKnockRequests,
            knockRequestsCount = knockRequestsCount,
            canShowSecurityAndPrivacy = canShowSecurityAndPrivacy,
            hasMemberVerificationViolations = hasMemberVerificationViolations,
            canReportRoom = !isDm && canReportRoom,
            isTombstoned = roomInfo.successorRoom != null,
            showDebugInfo = isDeveloperModeEnabled,
            roomVersion = roomInfo.roomVersion,
            roomHistoryVisibility = roomInfo.historyVisibility,
            hasNewContent = hasNewContent,
            eventSink = ::handleEvent,
        )
    }

    @Composable
    private fun roomMemberDetailsPresenter(userId: UserId?) = remember(userId) {
        userId?.let { userId ->
            roomMembersDetailsPresenterFactory.create(userId)
        }
    }

    @Composable
    private fun getRoomType(dmMember: RoomMember?): RoomDetailsType = remember(dmMember) {
        if (dmMember != null) {
            RoomDetailsType.Dm(otherMember = dmMember)
        } else {
            RoomDetailsType.Room
        }
    }

    private data class Permissions(
        val canInvite: Boolean = false,
        val editDetailsPermissions: RoomDetailsEditPermissions = RoomDetailsEditPermissions.DEFAULT,
        val knockRequestsPermissions: KnockRequestPermissions = KnockRequestPermissions.DEFAULT,
        val securityAndPrivacyPermissions: SecurityAndPrivacyPermissions = SecurityAndPrivacyPermissions.DEFAULT,
        val canEditRolesAndPermissions: Boolean = false,
        val canBan: Boolean = false,
    )

    @Composable
    private fun getPermissions(): State<Permissions> {
        return room.permissionsAsState(Permissions()) { perms ->
            Permissions(
                canInvite = perms.canOwnUserInvite(),
                editDetailsPermissions = perms.roomDetailsEditPermissions(),
                knockRequestsPermissions = perms.knockRequestPermissions(),
                canEditRolesAndPermissions = perms.canEditRolesAndPermissions(),
                securityAndPrivacyPermissions = perms.securityAndPrivacyPermissions(),
                canBan = perms.canOwnUserBan(),
            )
        }
    }

    private fun CoroutineScope.observeNotificationSettings() {
        notificationSettingsService.notificationSettingsChangeFlow.onEach {
            room.updateRoomNotificationSettings()
        }.launchIn(this)
    }

    private fun CoroutineScope.setFavorite(isFavorite: Boolean) = launch {
        room.setIsFavorite(isFavorite)
            .onSuccess {
                analyticsService.captureInteraction(Interaction.Name.MobileRoomFavouriteToggle)
            }
    }

    private fun CoroutineScope.markAsRead() = launch {
        notificationCleaner.clearMessagesForRoom(client.sessionId, room.roomId)
        room.setUnreadFlag(isUnread = false)
        val receiptType = if (sessionPreferencesStore.isSendPublicReadReceiptsEnabled().first()) {
            ReceiptType.READ
        } else {
            ReceiptType.READ_PRIVATE
        }
        room.markAsRead(receiptType)
            .onSuccess {
                analyticsService.captureInteraction(name = Interaction.Name.MobileRoomListRoomContextMenuUnreadToggle)
            }
    }

    private fun CoroutineScope.markAsUnread() = launch {
        room.setUnreadFlag(isUnread = true)
            .onSuccess {
                analyticsService.captureInteraction(name = Interaction.Name.MobileRoomListRoomContextMenuUnreadToggle)
                navigator.onDone()
            }
    }
}

private val MODERATABLE_MEMBERSHIPS = setOf(
    RoomMembershipState.JOIN,
    RoomMembershipState.INVITE,
    RoomMembershipState.KNOCK,
)

private const val CLOSE_GROUP_BAN_REASON = "Group closed by administrator"
