// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings.providers

import android.content.Context
import io.bk.nekodive.R
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.provider.ProviderAuthMode
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.model.ModelClient
import io.bk.nekodive.model.auth.AccountSummary
import io.bk.nekodive.model.auth.LoginPrompt
import io.bk.nekodive.model.auth.ProviderAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class LoginPhase { Idle, Loading, Authorizing, SyncingModels, Disconnecting }

internal data class LoginUiState(
    val authMode: ProviderAuthMode = ProviderAuthMode.API_KEY,
    val account: AccountSummary? = null,
    val prompt: LoginPrompt? = null,
    val phase: LoginPhase = LoginPhase.Idle,
    val message: String? = null,
) {
    val isBusy: Boolean get() = phase != LoginPhase.Idle
}

/** Scopes the account sign-in flow to the config screen; switching to the browser keeps it alive, leaving the screen cancels it. */
internal class ProviderLoginController(
    private val context: Context,
    private val providerId: String,
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val modelClient: ModelClient,
    private val onPrompt: (LoginPrompt) -> Unit,
) {
    private val credentials = modelClient.credentials
    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun load(mode: ProviderAuthMode) {
        if (_state.value.isBusy) return
        _state.value = LoginUiState(
            authMode = mode,
            account = if (mode.isAccount) credentials.account(providerId, mode) else null,
        )
    }

    fun login(provider: ProviderSetting) {
        if (_state.value.isBusy || provider.id != providerId || !provider.authMode.isAccount) return
        run(provider.authMode, LoginPhase.Authorizing) {
            settingsRepository.updateProvider(provider)
            val account = credentials.login(providerId, provider.authMode) { prompt ->
                _state.update { it.copy(prompt = prompt) }
                if (prompt.userCode == null) onPrompt(prompt)
            }
            _state.update { it.copy(account = account, prompt = null, phase = LoginPhase.SyncingModels) }
            val synced = try {
                val latest = settingsRepository.providerById(providerId) ?: provider
                val models = withContext(Dispatchers.IO) { modelClient.fetchModels(latest) }
                settingsRepository.mergeRemoteModels(providerId, models, adoptModelIds = null).fetchedCount
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _state.update { it.copy(message = context.getString(R.string.st_prov_login_sync_failed)) }
                return@run
            }
            _state.update {
                it.copy(
                    message = context.resources.getQuantityString(
                        R.plurals.st_prov_login_synced_models,
                        synced,
                        synced,
                    ),
                )
            }
        }
    }

    fun disconnect() {
        val mode = _state.value.authMode
        if (_state.value.isBusy || !mode.isAccount) return
        run(mode, LoginPhase.Disconnecting) {
            val revoked = credentials.disconnect(providerId)
            _state.update {
                it.copy(
                    account = null,
                    message = context.getString(
                        if (revoked == false) R.string.st_prov_logout_unconfirmed else R.string.st_prov_logout_done,
                    ),
                )
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    private fun run(mode: ProviderAuthMode, phase: LoginPhase, block: suspend () -> Unit) {
        _state.update { it.copy(authMode = mode, phase = phase, prompt = null, message = null) }
        job = scope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: ProviderAuthException) {
                _state.update { it.copy(message = error.message) }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        message = when (phase) {
                            LoginPhase.Disconnecting -> context.getString(R.string.st_prov_logout_failed)
                            else -> error.message ?: context.getString(R.string.st_prov_login_failed)
                        },
                    )
                }
            } finally {
                _state.update { it.copy(phase = LoginPhase.Idle, prompt = null) }
            }
        }
    }
}
