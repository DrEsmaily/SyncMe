/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.textcomposer

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.ui.messages.reply.InReplyToDetails
import io.element.android.libraries.matrix.ui.messages.reply.aProfileDetailsReady
import io.element.android.libraries.textcomposer.model.MessageComposerMode
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplyToModeViewTest : RobolectricTest() {
    @Test
    fun `Persian quote close button does not overlap sender or text in LTR layout`() =
        assertNoOverlap(
            senderName = "mzs",
            quoteText = "الان پاک کنم یا قبلش کاری باید انجام بدم؟",
            layoutDirection = LayoutDirection.Ltr,
        )

    @Test
    fun `Persian quote close button does not overlap sender or text in RTL layout`() =
        assertNoOverlap(
            senderName = "mzs",
            quoteText = "الان پاک کنم یا قبلش کاری باید انجام بدم؟",
            layoutDirection = LayoutDirection.Rtl,
        )

    @Test
    fun `long English quote close button does not overlap sender or text`() =
        assertNoOverlap(
            senderName = "Very long English sender name that reaches the edge",
            quoteText = "This is a long English quoted message that wraps across lines without colliding with close.",
            layoutDirection = LayoutDirection.Ltr,
        )

    @Test
    fun `clicking close button triggers onResetComposerMode`() = runAndroidComposeUiTest<ComponentActivity> {
        var resetCalled = false
        setContent {
            ElementPreview {
                Box(Modifier.width(320.dp)) {
                    ComposerModeView(
                        composerMode = MessageComposerMode.Reply(
                            replyToDetails = replyDetails("mzs", "الان پاک کنم؟"),
                            hideImage = false,
                        ),
                        onResetComposerMode = { resetCalled = true },
                    )
                }
            }
        }
        val closeLabel = activity!!.getString(CommonStrings.action_close)
        onNodeWithContentDescription(closeLabel).performClick()
        assertThat(resetCalled).isTrue()
    }

    private fun assertNoOverlap(
        senderName: String,
        quoteText: String,
        layoutDirection: LayoutDirection,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementPreview {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    Box(Modifier.width(320.dp)) {
                        ComposerModeView(
                            composerMode = MessageComposerMode.Reply(
                                replyToDetails = replyDetails(senderName, quoteText),
                                hideImage = false,
                            ),
                            onResetComposerMode = {},
                        )
                    }
                }
            }
        }
        val closeLabel = activity!!.getString(CommonStrings.action_close)
        val closeBounds = onNodeWithContentDescription(closeLabel).fetchSemanticsNode().boundsInRoot
        val senderBounds = onNodeWithText(senderName, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val textBounds = onNodeWithText(quoteText, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

        assertThat(closeBounds.overlaps(senderBounds)).isFalse()
        assertThat(closeBounds.overlaps(textBounds)).isFalse()
    }

    private fun replyDetails(senderName: String, text: String) = InReplyToDetails.Ready(
        eventId = EventId("\$reply"),
        senderId = UserId("@sender:example.org"),
        senderProfile = aProfileDetailsReady(displayName = senderName),
        eventContent = MessageContent(
            body = text,
            inReplyTo = null,
            isEdited = false,
            threadInfo = null,
            type = TextMessageType(text, null),
        ),
        textContent = text,
    )
}
