/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.api.tls

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.rustls.platformverifier.CustomCaCertificate
import org.rustls.platformverifier.CustomCaConfig
import org.rustls.platformverifier.CustomCaImportException
import org.rustls.platformverifier.CustomCaParser
import org.rustls.platformverifier.CustomCaStore

private data class PendingCaImport(
    val rawBytes: ByteArray,
    val certificates: ImmutableList<CustomCaCertificate>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PendingCaImport) return false
        return rawBytes.contentEquals(other.rawBytes) && certificates == other.certificates
    }

    override fun hashCode(): Int {
        var result = rawBytes.contentHashCode()
        result = 31 * result + certificates.hashCode()
        return result
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomCaManagerSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isInspectionMode = LocalInspectionMode.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(context, isInspectionMode) {
        if (!isInspectionMode) {
            withContext(Dispatchers.IO) {
                CustomCaStore.ensureInitialized(context)
            }
        }
    }

    val configFlow = remember { CustomCaStore.config }
    val config by configFlow.collectAsState()

    var pendingImport by remember { mutableStateOf<PendingCaImport?>(null) }
    var showPasteDialog by rememberSaveable { mutableStateOf(false) }
    var showClearAllDialog by rememberSaveable { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }

    fun validateBytes(bytes: ByteArray) {
        coroutineScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { CustomCaStore.previewImport(bytes) }
            }
            result.onSuccess { certs ->
                pendingImport = PendingCaImport(rawBytes = bytes, certificates = certs)
            }.onFailure { error ->
                errorMessage = formatCustomCaError(context, error)
            }
        }
    }

    fun runStoreMutation(action: () -> Unit) {
        if (isInspectionMode) return
        val appContext = context.applicationContext
        coroutineScope.launch {
            val result = withContext(Dispatchers.IO + NonCancellable) {
                runCatching {
                    CustomCaStore.ensureInitialized(appContext)
                    action()
                }
            }
            result.onFailure { error ->
                errorMessage = formatCustomCaError(context, error)
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val readResult = withContext(Dispatchers.IO) {
                readBoundedBytes(context, uri, CustomCaParser.MAX_IMPORT_BYTES + 1)
            }
            readResult.onSuccess { bytes ->
                validateBytes(bytes)
            }.onFailure {
                errorMessage = context.getString(CommonStrings.syncme_custom_ca_error_read_failed)
            }
        }
    }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        scrollable = true,
        modifier = modifier,
    ) {
        CustomCaManagerSheetContent(
            config = config,
            onToggleEnabled = { enabled ->
                runStoreMutation { CustomCaStore.setEnabled(enabled) }
            },
            onImportFileClick = {
                filePicker.launch(arrayOf("*/*"))
            },
            onPastePemClick = {
                showPasteDialog = true
            },
            onCopyFingerprint = { fingerprint ->
                copyFingerprint(context, fingerprint)
            },
            onRemoveCertificate = { fingerprint ->
                runStoreMutation { CustomCaStore.removeCertificate(fingerprint) }
            },
            onRemoveAllClick = {
                showClearAllDialog = true
            },
        )
    }

    if (showPasteDialog) {
        PastePemDialog(
            onValidate = { pemText ->
                showPasteDialog = false
                validateBytes(pemText.toByteArray(Charsets.UTF_8))
            },
            onDismiss = { showPasteDialog = false },
        )
    }

    pendingImport?.let { pending ->
        PreviewImportDialog(
            certificates = pending.certificates,
            onConfirm = {
                val rawBytes = pending.rawBytes
                pendingImport = null
                val appContext = context.applicationContext
                coroutineScope.launch {
                    val saveResult = withContext(Dispatchers.IO + NonCancellable) {
                        runCatching {
                            CustomCaStore.ensureInitialized(appContext)
                            CustomCaStore.importCertificates(rawBytes)
                        }
                    }
                    saveResult.onSuccess { summary ->
                        if (summary.duplicateCount > 0) {
                            val msg = appContext.resources.getQuantityString(
                                CommonPlurals.syncme_custom_ca_import_duplicates,
                                summary.duplicateCount,
                                summary.duplicateCount,
                            )
                            Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                        }
                    }.onFailure { error ->
                        errorMessage = formatCustomCaError(appContext, error)
                    }
                }
            },
            onDismiss = { pendingImport = null },
        )
    }

    if (showClearAllDialog) {
        ConfirmationDialog(
            title = stringResource(CommonStrings.syncme_custom_ca_remove_all_title),
            content = stringResource(CommonStrings.syncme_custom_ca_remove_all_body),
            submitText = stringResource(CommonStrings.syncme_custom_ca_remove_all_action),
            destructiveSubmit = true,
            onSubmitClick = {
                showClearAllDialog = false
                runStoreMutation { CustomCaStore.clearAll() }
            },
            onDismiss = { showClearAllDialog = false },
        )
    }

    errorMessage?.let { message ->
        ErrorDialog(
            title = stringResource(CommonStrings.syncme_custom_ca_error_title),
            content = message,
            onSubmit = { errorMessage = null },
        )
    }
}

@Composable
internal fun CustomCaManagerSheetContent(
    config: CustomCaConfig,
    onToggleEnabled: (Boolean) -> Unit,
    onImportFileClick: () -> Unit,
    onPastePemClick: () -> Unit,
    onCopyFingerprint: (String) -> Unit,
    onRemoveCertificate: (String) -> Unit,
    onRemoveAllClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nowMillis = remember { System.currentTimeMillis() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 20.dp),
    ) {
        Text(
            text = stringResource(CommonStrings.syncme_custom_ca_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(CommonStrings.syncme_custom_ca_sheet_description),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider()

        val canToggle = config.certificates.isNotEmpty() || config.isEnabled
        ListItem(
            content = {
                Text(stringResource(CommonStrings.syncme_custom_ca_toggle_title))
            },
            supportingContent = {
                Text(
                    stringResource(
                        if (config.certificates.isEmpty()) {
                            CommonStrings.syncme_custom_ca_toggle_empty_hint
                        } else {
                            CommonStrings.syncme_custom_ca_toggle_subtitle
                        }
                    )
                )
            },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Verified())),
            trailingContent = ListItemContent.Switch(
                checked = config.isEnabled,
                enabled = canToggle,
            ),
            enabled = canToggle,
            onClick = { onToggleEnabled(!config.isEnabled) },
        )

        HorizontalDivider()
        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                text = stringResource(CommonStrings.syncme_custom_ca_import_file),
                size = ButtonSize.Medium,
                leadingIcon = IconSource.Vector(CompoundIcons.Attachment()),
                onClick = onImportFileClick,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                text = stringResource(CommonStrings.syncme_custom_ca_paste_pem),
                size = ButtonSize.Medium,
                leadingIcon = IconSource.Vector(CompoundIcons.Copy()),
                onClick = onPastePemClick,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(CommonStrings.syncme_custom_ca_saved_heading),
            style = ElementTheme.typography.fontBodyMdMedium,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(modifier = Modifier.height(8.dp))

        if (config.certificates.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ElementTheme.colors.bgSubtleSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(CommonStrings.syncme_custom_ca_empty_state),
                        style = ElementTheme.typography.fontBodyMdMedium,
                        color = ElementTheme.colors.textPrimary,
                    )
                    Text(
                        text = stringResource(CommonStrings.syncme_custom_ca_server_requirements),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                config.certificates.forEach { cert ->
                    CustomCaCertificateCard(
                        certificate = cert,
                        isExpired = cert.isExpiredAt(nowMillis),
                        onCopyFingerprint = { onCopyFingerprint(cert.formattedFingerprint) },
                        onRemoveClick = { onRemoveCertificate(cert.sha256Fingerprint) },
                    )
                }
                if (config.certificates.size > 1) {
                    TextButton(
                        text = stringResource(CommonStrings.syncme_custom_ca_remove_all_action),
                        size = ButtonSize.Medium,
                        destructive = true,
                        onClick = onRemoveAllClick,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
                Text(
                    text = stringResource(CommonStrings.syncme_custom_ca_server_requirements),
                    style = ElementTheme.typography.fontBodyXsRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun CustomCaCertificateCard(
    certificate: CustomCaCertificate,
    isExpired: Boolean,
    onCopyFingerprint: (() -> Unit)?,
    onRemoveClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ElementTheme.colors.bgSubtleSecondary,
        border = BorderStroke(
            width = 1.dp,
            color = if (isExpired) ElementTheme.colors.borderCriticalPrimary else ElementTheme.colors.borderInteractiveSecondary,
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = certificate.subjectDisplayName,
                        style = ElementTheme.typography.fontBodyMdMedium,
                        color = ElementTheme.colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BadgeText(
                            text = stringResource(
                                if (certificate.isRootCa) {
                                    CommonStrings.syncme_custom_ca_badge_root
                                } else {
                                    CommonStrings.syncme_custom_ca_badge_intermediate
                                }
                            ),
                            isError = false,
                        )
                        if (isExpired) {
                            BadgeText(
                                text = stringResource(CommonStrings.syncme_custom_ca_badge_expired),
                                isError = true,
                            )
                        }
                    }
                }
                if (onRemoveClick != null) {
                    IconButton(onClick = onRemoveClick) {
                        Icon(
                            imageVector = CompoundIcons.Delete(),
                            contentDescription = stringResource(CommonStrings.syncme_custom_ca_remove_action),
                            tint = ElementTheme.colors.iconCriticalPrimary,
                        )
                    }
                }
            }

            Text(
                text = stringResource(CommonStrings.syncme_custom_ca_issuer_label, certificate.issuerDisplayName),
                style = ElementTheme.typography.fontBodyXsRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    CommonStrings.syncme_custom_ca_validity_label,
                    formatUtcDate(certificate.notBeforeMillis),
                    formatUtcDate(certificate.notAfterMillis),
                ),
                style = ElementTheme.typography.fontBodyXsRegular,
                color = if (isExpired) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
            )
            Text(
                text = stringResource(
                    CommonStrings.syncme_custom_ca_crypto_label,
                    certificate.keyAlgorithmDescription,
                    certificate.signatureAlgorithm,
                ),
                style = ElementTheme.typography.fontBodyXsRegular,
                color = ElementTheme.colors.textSecondary,
            )
            val fingerprintModifier = if (onCopyFingerprint != null) {
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onCopyFingerprint)
                    .padding(vertical = 2.dp)
            } else {
                Modifier.fillMaxWidth()
            }
            Text(
                text = stringResource(
                    CommonStrings.syncme_custom_ca_fingerprint_label,
                    certificate.formattedFingerprint,
                ),
                style = ElementTheme.typography.fontBodyXsRegular.copy(fontFamily = FontFamily.Monospace),
                color = ElementTheme.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = fingerprintModifier,
            )
        }
    }
}

@Composable
private fun BadgeText(
    text: String,
    isError: Boolean,
) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyXsMedium,
        color = if (isError) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textActionAccent,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PastePemDialog(
    onValidate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pemText by rememberSaveable { mutableStateOf("") }
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ElementTheme.colors.bgCanvasDefault,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(CommonStrings.syncme_custom_ca_paste_dialog_title),
                    style = ElementTheme.typography.fontHeadingSmMedium,
                    color = ElementTheme.colors.textPrimary,
                )
                Text(
                    text = stringResource(CommonStrings.syncme_custom_ca_paste_dialog_hint),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
                TextField(
                    value = pemText,
                    onValueChange = { pemText = it },
                    label = stringResource(CommonStrings.syncme_custom_ca_paste_label),
                    placeholder = "-----BEGIN CERTIFICATE-----\n…\n-----END CERTIFICATE-----",
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        text = stringResource(CommonStrings.action_cancel),
                        size = ButtonSize.Medium,
                        onClick = onDismiss,
                    )
                    Button(
                        text = stringResource(CommonStrings.syncme_custom_ca_validate_action),
                        size = ButtonSize.Medium,
                        enabled = pemText.isNotBlank(),
                        onClick = { onValidate(pemText) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewImportDialog(
    certificates: ImmutableList<CustomCaCertificate>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val nowMillis = remember { System.currentTimeMillis() }
    val title = if (certificates.size == 1) {
        stringResource(CommonStrings.syncme_custom_ca_preview_title)
    } else {
        pluralStringResource(
            CommonPlurals.syncme_custom_ca_preview_title_multiple,
            certificates.size,
            certificates.size,
        )
    }
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ElementTheme.colors.bgCanvasDefault,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title,
                    style = ElementTheme.typography.fontHeadingSmMedium,
                    color = ElementTheme.colors.textPrimary,
                )
                Text(
                    text = stringResource(CommonStrings.syncme_custom_ca_preview_warning),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    certificates.forEach { cert ->
                        CustomCaCertificateCard(
                            certificate = cert,
                            isExpired = cert.isExpiredAt(nowMillis),
                            onCopyFingerprint = null,
                            onRemoveClick = null,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        text = stringResource(CommonStrings.action_cancel),
                        size = ButtonSize.Medium,
                        onClick = onDismiss,
                    )
                    Button(
                        text = stringResource(CommonStrings.syncme_custom_ca_trust_and_save),
                        size = ButtonSize.Medium,
                        onClick = onConfirm,
                    )
                }
            }
        }
    }
}

private fun readBoundedBytes(context: Context, uri: Uri, maxBytes: Int): Result<ByteArray> = runCatching {
    val input = context.contentResolver.openInputStream(uri)
        ?: error("Unable to open certificate URI")
    input.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buffer, 0, minOf(buffer.size, maxBytes - total))
            if (read < 0) break
            out.write(buffer, 0, read)
            total += read
        }
        out.toByteArray()
    }
}

private fun copyFingerprint(context: Context, formattedFingerprint: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("SHA-256", formattedFingerprint))
    Toast.makeText(
        context,
        context.getString(CommonStrings.syncme_custom_ca_fingerprint_copied),
        Toast.LENGTH_SHORT,
    ).show()
}

private fun formatUtcDate(timeMillis: Long): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return formatter.format(Date(timeMillis))
}

private fun formatCustomCaError(context: Context, error: Throwable): String = when (error) {
    is CustomCaImportException.EmptyInput ->
        context.getString(CommonStrings.syncme_custom_ca_error_empty)
    is CustomCaImportException.InputTooLarge ->
        context.getString(CommonStrings.syncme_custom_ca_error_too_large)
    is CustomCaImportException.PrivateKeyRejected ->
        context.getString(CommonStrings.syncme_custom_ca_error_private_key)
    is CustomCaImportException.InvalidCertificateFormat ->
        context.getString(CommonStrings.syncme_custom_ca_error_invalid_format)
    is CustomCaImportException.NotACaCertificate ->
        context.getString(CommonStrings.syncme_custom_ca_error_not_ca, error.subject)
    is CustomCaImportException.MissingKeyCertSignUsage ->
        context.getString(CommonStrings.syncme_custom_ca_error_missing_key_cert_sign, error.subject)
    is CustomCaImportException.CertificateExpired ->
        context.getString(CommonStrings.syncme_custom_ca_error_expired, error.subject)
    is CustomCaImportException.CertificateNotYetValid ->
        context.getString(CommonStrings.syncme_custom_ca_error_not_yet_valid, error.subject)
    is CustomCaImportException.WeakCryptography ->
        context.getString(CommonStrings.syncme_custom_ca_error_weak_crypto, error.subject, error.detail)
    is CustomCaImportException.InvalidSelfSignature ->
        context.getString(CommonStrings.syncme_custom_ca_error_bad_signature, error.subject)
    is CustomCaImportException.InvalidIssuerSignature ->
        context.getString(CommonStrings.syncme_custom_ca_error_bad_signature, error.subject)
    is CustomCaImportException.TooManyCertificates ->
        context.getString(CommonStrings.syncme_custom_ca_error_too_many)
    else ->
        context.getString(CommonStrings.syncme_custom_ca_error_invalid_format)
}

@PreviewsDayNight
@Composable
internal fun CustomCaManagerSheetContentPreview() = ElementPreview {
    CustomCaManagerSheetContent(
        config = CustomCaConfig(isEnabled = false, certificates = persistentListOf()),
        onToggleEnabled = {},
        onImportFileClick = {},
        onPastePemClick = {},
        onCopyFingerprint = {},
        onRemoveCertificate = {},
        onRemoveAllClick = {},
    )
}
