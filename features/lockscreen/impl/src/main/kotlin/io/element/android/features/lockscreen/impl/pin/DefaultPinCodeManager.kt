/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.lockscreen.impl.pin

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.lockscreen.impl.storage.LockScreenStore
import io.element.android.libraries.cryptography.api.EncryptionDecryptionService
import io.element.android.libraries.cryptography.api.EncryptionResult
import io.element.android.libraries.cryptography.api.SecretKeyRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.CopyOnWriteArrayList

internal const val SECRET_KEY_ALIAS = "elementx.SECRET_KEY_ALIAS_PIN_CODE"

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class DefaultPinCodeManager(
    private val secretKeyRepository: SecretKeyRepository,
    private val encryptionDecryptionService: EncryptionDecryptionService,
    private val lockScreenStore: LockScreenStore,
) : PinCodeManager {
    private val callbacks = CopyOnWriteArrayList<PinCodeManager.Callback>()

    private val migrationMutex = Mutex()

    override fun addCallback(callback: PinCodeManager.Callback) {
        callbacks.add(callback)
    }

    override fun removeCallback(callback: PinCodeManager.Callback) {
        callbacks.remove(callback)
    }

    override fun hasPinCode(): Flow<Boolean> {
        return secretKeyRepository.hasKey(SECRET_KEY_ALIAS)
            .onStart {
                migrationMutex.withLock {
                    val hasKey = secretKeyRepository.hasKey(SECRET_KEY_ALIAS).first()
                    if (hasKey && lockScreenStore.getEncryptedCode() == null) {
                        // Remove the key if there is no pin code
                        secretKeyRepository.deleteKey(SECRET_KEY_ALIAS)
                    }
                }
            }
            // Android Keystore and migration storage can block; never collect on Main.
            .flowOn(Dispatchers.IO)
    }

    override suspend fun getPinCodeSize(): Int? {
        val encryptedPinCode = lockScreenStore.getEncryptedCode() ?: return null
        val secretKey = secretKeyRepository.getOrCreateKey(SECRET_KEY_ALIAS, false)
        val decryptedPinCode = encryptionDecryptionService.decrypt(secretKey, EncryptionResult.fromBase64(encryptedPinCode))
        return try {
            decryptedPinCode.size
        } finally {
            decryptedPinCode.fill(0)
        }
    }

    override suspend fun createPinCode(pinCode: String) {
        val secretKey = secretKeyRepository.getOrCreateKey(SECRET_KEY_ALIAS, false)
        val pinBytes = pinCode.toByteArray()
        val encryptedPinCode = try {
            encryptionDecryptionService.encrypt(secretKey, pinBytes).toBase64()
        } finally {
            pinBytes.fill(0)
        }
        lockScreenStore.saveEncryptedPinCode(encryptedPinCode)
        callbacks.forEach { it.onPinCodeCreated() }
    }

    override suspend fun verifyPinCode(pinCode: String): Boolean {
        if (lockScreenStore.getRemainingPinCodeAttemptsNumber() <= 0) return false
        val encryptedPinCode = lockScreenStore.getEncryptedCode() ?: return false
        return try {
            val secretKey = secretKeyRepository.getOrCreateKey(SECRET_KEY_ALIAS, false)
            val decryptedPinCode = encryptionDecryptionService.decrypt(secretKey, EncryptionResult.fromBase64(encryptedPinCode))
            val pinCodeToCheck = pinCode.toByteArray()
            try {
                decryptedPinCode.contentEquals(pinCodeToCheck).also { isPinCodeCorrect ->
                    if (isPinCodeCorrect) {
                        lockScreenStore.resetCounter()
                        callbacks.forEach { callback ->
                            callback.onPinCodeVerified()
                        }
                    } else {
                        lockScreenStore.onWrongPin()
                    }
                }
            } finally {
                decryptedPinCode.fill(0)
                pinCodeToCheck.fill(0)
            }
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun deletePinCode() {
        lockScreenStore.deleteEncryptedPinCode()
        lockScreenStore.resetCounter()
        secretKeyRepository.deleteKey(SECRET_KEY_ALIAS)
        callbacks.forEach { it.onPinCodeRemoved() }
    }

    override suspend fun getRemainingPinCodeAttemptsNumber(): Int {
        return lockScreenStore.getRemainingPinCodeAttemptsNumber()
    }
}
