/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package io.element.android.features.messages.impl.timeline.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.Theme
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineItemReactions
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.matrix.ui.messages.reply.aProfileDetailsReady
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReactionPlacementTest : RobolectricTest() {
    @Test fun `reaction edges in light theme`() = checkEdges(Theme.Light)
    @Test fun `reaction edges in dark theme`() = checkEdges(Theme.Dark)
    @Test fun `reaction edges in black theme`() = checkEdges(Theme.Black)

    @Test
    fun `replied messages keep reactions at bubble ownership edge and align short reply text`() = runAndroidComposeUiTest<ComponentActivity> {
        var mine by mutableStateOf(true)
        var rtl by mutableStateOf(false)
        var body by mutableStateOf("ok")
        var density = 1f
        val wideQuote = InReplyToDetails.Ready(
            eventId = EventId("\$wide-quote"),
            senderId = UserId("@sender:example.org"),
            senderProfile = aProfileDetailsReady(displayName = "Esmaily"),
            eventContent = MessageContent(
                body = "هنوز کارای ریز زیاد داره تا یه پیام رسان خوب بشه ولی کم کم درستش میکنم",
                inReplyTo = null,
                isEdited = false,
                threadInfo = null,
                type = TextMessageType("هنوز کارای ریز زیاد داره تا یه پیام رسان خوب بشه ولی کم کم درستش میکنم", null),
            ),
            textContent = "هنوز کارای ریز زیاد داره تا یه پیام رسان خوب بشه ولی کم کم درستش میکنم",
        )
        setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            ElementPreview(theme = Theme.Dark) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    TimelineItemEventRow(
                        event = aTimelineItemEvent(
                            isMine = mine,
                            content = aTimelineItemTextContent(body = body),
                            inReplyTo = wideQuote,
                            timelineItemReactions = aTimelineItemReactions(2),
                        ),
                        timelineMode = Timeline.Mode.Live,
                        timelineRoomInfo = io.element.android.features.messages.impl.timeline.aTimelineRoomInfo(),
                        timelineProtectionState = io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState(),
                        isLastOutgoingMessage = false, displayThreadSummaries = false,
                        onEventClick = {}, onGalleryItemClick = {}, onLongClick = {}, onLinkClick = {}, onLinkLongClick = {},
                        onUserDataClick = {}, inReplyToClick = {}, onReactionClick = { _, _ -> }, onReactionLongClick = { _, _ -> },
                        onMoreReactionsClick = {}, onReadReceiptClick = {}, onSwipeToReply = {}, eventSink = {},
                        eventContentView = { modifier, _ -> Text(body, modifier.testTag("reply_body")) },
                    )
                }
            }
        }
        val placed = SemanticsMatcher("placed") { it.layoutInfo.isPlaced }
        val addLabel = activity!!.getString(R.string.screen_room_timeline_add_reaction)
        for (layoutRtl in listOf(false, true)) for (outgoing in listOf(false, true)) {
            for ((text, expectRtl) in listOf(
                "👏👏😍کارت درسته" to true,
                "قبلی چی بود؟! 🤣" to true,
                "ok" to false,
            )) {
                runOnIdle { rtl = layoutRtl; mine = outgoing; body = text }
                val bubble = onNode(hasTestTag(TestTags.messageBubble.value) and placed, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val bodyBounds = onNode(hasTestTag("reply_body") and placed, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val reaction = onNode(hasContentDescription("👍", substring = true) and placed, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val add = onAllNodes(hasContentDescription(addLabel) and placed, useUnmergedTree = true)
                    .fetchSemanticsNodes().maxBy { it.boundsInRoot.width }.boundsInRoot
                if (outgoing) {
                    assertThat(reaction.left - bubble.left).isWithin(density).of(10f * density)
                    assertThat(add.left).isGreaterThan(reaction.right)
                } else {
                    assertThat(bubble.right - reaction.right).isWithin(density).of(10f * density)
                    assertThat(add.right).isLessThan(reaction.left)
                }
                if (expectRtl) {
                    assertThat(bodyBounds.center.x).isGreaterThan(bubble.center.x)
                } else {
                    assertThat(bodyBounds.center.x).isLessThan(bubble.center.x)
                }
            }
        }
    }

    @Test
    fun `narrow reply image stays centered while reactions match bubble ownership edge`() = runAndroidComposeUiTest<ComponentActivity> {
        var mine by mutableStateOf(true)
        var rtl by mutableStateOf(false)
        var density = 1f
        val wideQuote = io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetailsPreviewParam().values.elementAt(1)
        setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            ElementPreview(theme = Theme.Dark) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    TimelineItemEventRow(
                        event = aTimelineItemEvent(
                            isMine = mine,
                            content = aTimelineItemImageContent(aspectRatio = 0.5f),
                            inReplyTo = wideQuote,
                            timelineItemReactions = aTimelineItemReactions(2),
                        ),
                        timelineMode = Timeline.Mode.Live,
                        timelineRoomInfo = io.element.android.features.messages.impl.timeline.aTimelineRoomInfo(),
                        timelineProtectionState = io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState(),
                        isLastOutgoingMessage = false, displayThreadSummaries = false,
                        onEventClick = {}, onGalleryItemClick = {}, onLongClick = {}, onLinkClick = {}, onLinkLongClick = {},
                        onUserDataClick = {}, inReplyToClick = {}, onReactionClick = { _, _ -> }, onReactionLongClick = { _, _ -> },
                        onMoreReactionsClick = {}, onReadReceiptClick = {}, onSwipeToReply = {}, eventSink = {},
                        eventContentView = { modifier, _ -> Box(modifier.size(80.dp, 160.dp).testTag("narrow_img")) },
                    )
                }
            }
        }
        val placed = SemanticsMatcher("placed") { it.layoutInfo.isPlaced }
        for (layoutRtl in listOf(false, true)) for (outgoing in listOf(false, true)) {
            runOnIdle { rtl = layoutRtl; mine = outgoing }
            val bubble = onNode(hasTestTag(TestTags.messageBubble.value) and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val media = onNode(hasTestTag("narrow_img") and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val reaction = onNode(hasContentDescription("👍", substring = true) and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertThat(media.center.x).isWithin(1.5f * density).of(bubble.center.x)
            if (outgoing) {
                assertThat(reaction.left - bubble.left).isWithin(density).of(10f * density)
            } else {
                assertThat(bubble.right - reaction.right).isWithin(density).of(10f * density)
            }
        }
    }

    @Test
    fun `short edited message hitting min bubble width keeps reaction at bubble edge`() = runAndroidComposeUiTest<ComponentActivity> {
        var mine by mutableStateOf(true)
        var density = 1f
        setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            ElementPreview(theme = Theme.Dark) {
                TimelineItemEventRow(
                    event = aTimelineItemEvent(
                        isMine = mine,
                        content = aTimelineItemTextContent(body = "hi", isEdited = true),
                        timelineItemReactions = aTimelineItemReactions(1),
                    ),
                    timelineMode = Timeline.Mode.Live,
                    timelineRoomInfo = io.element.android.features.messages.impl.timeline.aTimelineRoomInfo(),
                    timelineProtectionState = io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState(),
                    isLastOutgoingMessage = false, displayThreadSummaries = false,
                    onEventClick = {}, onGalleryItemClick = {}, onLongClick = {}, onLinkClick = {}, onLinkLongClick = {},
                    onUserDataClick = {}, inReplyToClick = {}, onReactionClick = { _, _ -> }, onReactionLongClick = { _, _ -> },
                    onMoreReactionsClick = {}, onReadReceiptClick = {}, onSwipeToReply = {}, eventSink = {},
                    eventContentView = { modifier, _ -> Text("hi", modifier.width(24.dp)) },
                )
            }
        }
        val placed = SemanticsMatcher("placed") { it.layoutInfo.isPlaced }
        for (outgoing in listOf(false, true)) {
            runOnIdle { mine = outgoing }
            val bubble = onNode(hasTestTag(TestTags.messageBubble.value) and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val reaction = onNode(hasContentDescription("👍", substring = true) and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            if (outgoing) {
                assertThat(reaction.left - bubble.left).isWithin(density).of(10f * density)
            } else {
                assertThat(bubble.right - reaction.right).isWithin(density).of(10f * density)
            }
        }
    }

    @Test
    fun `thread response without reply keeps reaction and timestamp at bubble edge`() = runAndroidComposeUiTest<ComponentActivity> {
        var mine by mutableStateOf(true)
        var density = 1f
        setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            ElementPreview(theme = Theme.Dark) {
                TimelineItemEventRow(
                    event = aTimelineItemEvent(
                        isMine = mine,
                        content = aTimelineItemTextContent(body = "ok"),
                        threadInfo = TimelineItemThreadInfo.ThreadResponse(threadRootId = ThreadId("\$root")),
                        timelineItemReactions = aTimelineItemReactions(1),
                    ),
                    timelineMode = Timeline.Mode.Live,
                    timelineRoomInfo = io.element.android.features.messages.impl.timeline.aTimelineRoomInfo(),
                    timelineProtectionState = io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState(),
                    isLastOutgoingMessage = false, displayThreadSummaries = false,
                    onEventClick = {}, onGalleryItemClick = {}, onLongClick = {}, onLinkClick = {}, onLinkLongClick = {},
                    onUserDataClick = {}, inReplyToClick = {}, onReactionClick = { _, _ -> }, onReactionLongClick = { _, _ -> },
                    onMoreReactionsClick = {}, onReadReceiptClick = {}, onSwipeToReply = {}, eventSink = {},
                    eventContentView = { modifier, _ -> Text("ok", modifier) },
                )
            }
        }
        val placed = SemanticsMatcher("placed") { it.layoutInfo.isPlaced }
        for (outgoing in listOf(false, true)) {
            runOnIdle { mine = outgoing }
            val bubble = onNode(hasTestTag(TestTags.messageBubble.value) and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val reaction = onNode(hasContentDescription("👍", substring = true) and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val time = onNode(hasText("12:34") and placed, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            if (outgoing) {
                assertThat(reaction.left - bubble.left).isWithin(density).of(10f * density)
                assertThat(time.left - bubble.left).isWithin(density).of(8f * density)
            } else {
                assertThat(bubble.right - reaction.right).isWithin(density).of(10f * density)
                assertThat(bubble.right - time.right).isWithin(density).of(8f * density)
            }
        }
    }

    private fun checkEdges(theme: Theme) = runAndroidComposeUiTest<ComponentActivity> {
        var mine by mutableStateOf(true)
        var rtl by mutableStateOf(false)
        var body by mutableStateOf("Message body")
        var density = 1f
        setContent {
            density = androidx.compose.ui.platform.LocalDensity.current.density
            ElementPreview(theme = theme) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    TimelineItemEventRow(
                        event = aTimelineItemEvent(isMine = mine, content = aTimelineItemTextContent(body = body),
                            timelineItemReactions = aTimelineItemReactions(2)),
                        timelineMode = Timeline.Mode.Live,
                        timelineRoomInfo = io.element.android.features.messages.impl.timeline.aTimelineRoomInfo(),
                        timelineProtectionState = io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState(),
                        isLastOutgoingMessage = false, displayThreadSummaries = false,
                        onEventClick = {}, onGalleryItemClick = {}, onLongClick = {}, onLinkClick = {}, onLinkLongClick = {},
                        onUserDataClick = {}, inReplyToClick = {}, onReactionClick = { _, _ -> }, onReactionLongClick = { _, _ -> },
                        onMoreReactionsClick = {}, onReadReceiptClick = {}, onSwipeToReply = {}, eventSink = {},
                        eventContentView = { modifier, _ -> Text(body, modifier.widthIn(min = 240.dp)) },
                    )
                }
            }
        }
        for (layoutRtl in listOf(false, true)) for (outgoing in listOf(false, true)) {
            for (text in listOf("Hello there", "نسخه جدید برای گفتگو", "😀 ❤️")) {
                runOnIdle { rtl = layoutRtl; mine = outgoing; body = text }
                val placed = SemanticsMatcher("placed") { it.layoutInfo.isPlaced }
                val bubble = onNode(hasTestTag(TestTags.messageBubble.value) and placed,
                    useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val reaction = onNode(hasContentDescription("👍", substring = true) and placed,
                    useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val addLabel = activity!!.getString(R.string.screen_room_timeline_add_reaction)
                val add = onAllNodes(hasContentDescription(addLabel) and placed, useUnmergedTree = true)
                    .fetchSemanticsNodes().maxBy { it.boundsInRoot.width }.boundsInRoot
                if (outgoing) {
                    assertThat(reaction.left - bubble.left).isWithin(density).of(10f * density)
                    assertThat(add.left).isGreaterThan(reaction.right)
                } else {
                    assertThat(bubble.right - reaction.right).isWithin(density).of(10f * density)
                    assertThat(add.right).isLessThan(reaction.left)
                }
            }
        }
    }
}
