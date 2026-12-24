// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.bk.nekodive.data.provider.AccountProfile
import io.bk.nekodive.data.provider.BuiltinProviders
import io.bk.nekodive.data.provider.ModelOrigin
import io.bk.nekodive.data.provider.ProviderModel
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.data.provider.ReasoningEffort
import io.bk.nekodive.data.provider.SpeedTier
import io.bk.nekodive.i18n.AppLanguage
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.model.skydive.SkydiveModels
import io.bk.nekodive.ui.kit.theme.AppearanceSettings
import io.bk.nekodive.ui.kit.theme.normalizeDensityScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "nekodive_settings",
)

/** Result of merging a remotely fetched model catalog. */
data class RemoteModelMergeResult(
    val fetchedCount: Int,
    val addedCount: Int,
    val updatedCount: Int,
)

class SettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val dataStore = appContext.settingsDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val persistMutex = Mutex()

    private val _settings = MutableStateFlow(
        AppSettings(
            appLanguage = AppLocaleManager.currentLanguage(appContext),
        ).reconcileSelection(),
    )
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    init {
        scope.launch {
            val prefs = runCatching { dataStore.data.first() }.getOrNull()
            if (prefs != null) {
                synchronized(lock) {
                    _settings.value = decodePreferences(prefs)
                }
            }
            _isLoaded.value = true
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        updateState { current -> current.copy(appLanguage = language) }
        AppLocaleManager.apply(appContext, language)
    }

    fun syncAppLanguageFromSystem() {
        val systemLanguage = AppLocaleManager.currentLanguage(appContext)
        synchronized(lock) {
            if (_settings.value.appLanguage != systemLanguage) {
                _settings.value = _settings.value.copy(appLanguage = systemLanguage)
            }
        }
    }

    fun setKeepScreenOnWhileRunning(enabled: Boolean) {
        updateState { current -> current.copy(keepScreenOnWhileRunning = enabled) }
    }

    fun setLiuliumeiEasterEggEnabled(enabled: Boolean) {
        updateState { current -> current.copy(liuliumeiEasterEggEnabled = enabled) }
    }

    /** Toggles and persists the live-control easter egg status text, returning the new state. */
    fun toggleLiuliumeiEasterEgg(): Boolean {
        var next = false
        updateState { current ->
            next = !current.liuliumeiEasterEggEnabled
            current.copy(liuliumeiEasterEggEnabled = next)
        }
        return next
    }

    /** Resolves the localized live-control status label according to the persisted easter egg setting. */
    fun liveControlStatusLabel(context: Context = appContext): String =
        AppLocaleManager.string(context, _settings.value.liveControlStatusRes())

    fun updateAppearance(transform: (AppearanceSettings) -> AppearanceSettings) {
        updateState { current ->
            val updated = transform(current.appearance)
            current.copy(
                appearance = updated.copy(
                    densityScale = normalizeDensityScale(updated.densityScale),
                ),
            )
        }
    }

    fun updateEngine(transform: (EngineSettings) -> EngineSettings) {
        updateState { current -> current.copy(engine = transform(current.engine)) }
    }

    fun updateOverlayVoice(transform: (OverlayVoiceSettings) -> OverlayVoiceSettings) {
        updateState { current -> current.copy(overlayVoice = transform(current.overlayVoice)) }
    }

    fun updateMcp(transform: (McpSettings) -> McpSettings) {
        updateState { current ->
            val next = transform(current.mcp)
            current.copy(mcp = next.copy(port = next.port.coerceIn(1024, 65535)))
        }
    }

    fun resetCapsulePosition() {
        updateOverlayVoice { it.copy(capsuleOffsetX = 0, capsuleOffsetY = -1) }
    }

    // region Providers

    fun providerById(providerId: String): ProviderSetting? =
        _settings.value.providers.firstOrNull { it.id == providerId }

    /** Creates a custom provider and returns it; selects it automatically when enabled. */
    fun addProvider(provider: ProviderSetting): ProviderSetting {
        val created = provider.copy(
            id = "custom-${UUID.randomUUID()}",
            isBuiltIn = false,
            createdAt = System.currentTimeMillis(),
        ).normalized()
        updateState { current ->
            val next = current.copy(providers = current.providers + created)
            if (created.isEnabled) next.withSelectedProvider(created.id) else next
        }
        return created
    }

    fun updateProvider(provider: ProviderSetting) {
        val normalized = provider.normalized()
        updateState { current ->
            val providers = current.providers.map { if (it.id == normalized.id) normalized else it }
            current.copy(providers = providers).reconcileSelection()
        }
    }

    fun deleteProvider(providerId: String) {
        updateState { current ->
            val target = current.providers.firstOrNull { it.id == providerId } ?: return@updateState current
            if (target.isBuiltIn) return@updateState current
            current.copy(providers = current.providers.filterNot { it.id == providerId }).reconcileSelection()
        }
    }

    /** Restores a built-in provider's connection settings while preserving its model list. */
    fun resetBuiltIn(providerId: String): ProviderSetting? {
        val builtin = BuiltinProviders.providerById(providerId) ?: return null
        var reset: ProviderSetting? = null
        updateState { current ->
            val providers = current.providers.map { existing ->
                if (existing.id != providerId) return@map existing
                builtin.copy(models = existing.models.ifEmpty { builtin.models }).also { reset = it }
            }
            current.copy(providers = providers).reconcileSelection()
        }
        return reset
    }

    fun reorderProviders(orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        updateState { current ->
            val byId = current.providers.associateBy(ProviderSetting::id)
            val ordered = orderedIds.mapNotNull(byId::get)
            val rest = current.providers.filterNot { it.id in orderedIds }
            current.copy(providers = ordered + rest)
        }
    }

    fun selectProvider(providerId: String) {
        updateState { current -> current.withSelectedProvider(providerId) }
    }

    fun selectModel(providerId: String, modelEntryId: String) {
        updateState { current ->
            val provider = current.providers.firstOrNull { it.id == providerId } ?: return@updateState current
            if (provider.enabledModel(modelEntryId) == null) return@updateState current
            current.copy(selectedProviderId = providerId, selectedModelId = modelEntryId)
        }
    }

    fun setReasoningEffort(effort: ReasoningEffort) {
        updateState { current -> current.copy(reasoningEffort = effort) }
    }

    fun selectManualReasoningEffort(effort: ReasoningEffort) {
        updateState { current ->
            current.copy(
                adaptiveThinking = false,
                reasoningEffort = effort,
            )
        }
    }

    fun setAdaptiveThinking(enabled: Boolean) {
        updateState { current -> current.copy(adaptiveThinking = enabled) }
    }

    fun setSpeedTier(tier: SpeedTier) {
        updateState { current -> current.copy(speedTier = tier) }
    }

    /** Adds or updates a single model and returns the saved entry. */
    fun saveModel(providerId: String, model: ProviderModel): ProviderModel {
        var saved = model
        updateProvider(providerId) { provider ->
            val exists = provider.models.any { it.id == model.id }
            val models = if (exists) {
                provider.models.map { if (it.id == model.id) model else it }
            } else {
                val created = model.copy(
                    id = model.id.ifBlank { newModelId() },
                    sortOrder = (provider.models.maxOfOrNull(ProviderModel::sortOrder) ?: -1) + 1,
                )
                saved = created
                provider.models + created
            }
            provider.copy(models = models)
        }
        return saved
    }

    fun deleteModels(providerId: String, modelEntryIds: Set<String>) {
        if (modelEntryIds.isEmpty()) return
        updateProvider(providerId) { provider ->
            provider.copy(models = provider.models.filterNot { it.id in modelEntryIds })
        }
    }

    /**
     * Merges a remotely fetched model catalog: existing models (matched by model ID) only
     * refresh auto-detected metadata, and new models are added according to [adoptModelIds]
     * (or all new models when `null`).
     */
    fun mergeRemoteModels(
        providerId: String,
        fetched: List<ProviderModel>,
        adoptModelIds: Set<String>?,
    ): RemoteModelMergeResult {
        var added = 0
        var updated = 0
        updateProvider(providerId) { provider ->
            val fetchedById = fetched.associateBy { it.modelId.lowercase() }
            val refreshed = provider.models.map { existing ->
                val remote = fetchedById[existing.modelId.lowercase()] ?: return@map existing
                updated++
                existing.copy(
                    displayName = if (existing.origin == ModelOrigin.MANUAL) existing.displayName else remote.displayName,
                    contextWindow = remote.contextWindow ?: existing.contextWindow,
                    maxOutputTokens = remote.maxOutputTokens ?: existing.maxOutputTokens,
                    vision = remote.vision ?: existing.vision,
                    reasoning = remote.reasoning ?: existing.reasoning,
                    reasoningEfforts = remote.reasoningEfforts.ifEmpty { existing.reasoningEfforts },
                    reasoningCanDisable = remote.reasoningCanDisable || existing.reasoningCanDisable,
                    supportsUltraFast = remote.supportsUltraFast,
                )
            }
            val existingIds = provider.models.mapTo(HashSet()) { it.modelId.lowercase() }
            var nextOrder = (provider.models.maxOfOrNull(ProviderModel::sortOrder) ?: -1) + 1
            val additions = fetched
                .filter { it.modelId.lowercase() !in existingIds }
                .filter { adoptModelIds == null || it.modelId in adoptModelIds }
                .map { it.copy(id = newModelId(), sortOrder = nextOrder++, origin = ModelOrigin.REMOTE) }
            added = additions.size
            provider.copy(models = refreshed + additions)
        }
        return RemoteModelMergeResult(fetchedCount = fetched.size, addedCount = added, updatedCount = updated)
    }

    private fun updateProvider(providerId: String, transform: (ProviderSetting) -> ProviderSetting) {
        updateState { current ->
            val providers = current.providers.map { if (it.id == providerId) transform(it) else it }
            current.copy(providers = providers).reconcileSelection()
        }
    }

    // endregion

    private fun updateState(transform: (AppSettings) -> AppSettings) {
        synchronized(lock) {
            _settings.value = transform(_settings.value)
        }
        scope.launch {
            persistMutex.withLock {
                val latest = synchronized(lock) { _settings.value }
                runCatching { persist(latest) }.onFailure { }
            }
        }
    }

    private suspend fun persist(state: AppSettings) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_LANGUAGE] = state.appLanguage.name
            prefs[KEY_KEEP_SCREEN_ON_WHILE_RUNNING] = state.keepScreenOnWhileRunning.toString()
            prefs[KEY_APPEARANCE] = json.encodeToString(state.appearance)
            prefs[KEY_ENGINE] = json.encodeToString(state.engine)
            prefs[KEY_OVERLAY_VOICE] = json.encodeToString(state.overlayVoice)
            prefs[KEY_MCP] = json.encodeToString(state.mcp)
            prefs[KEY_PROVIDERS] = json.encodeToString(state.providers)
            prefs[KEY_SELECTED_PROVIDER] = state.selectedProviderId
            val modelId = state.selectedModelId
            if (modelId == null) prefs.remove(KEY_SELECTED_MODEL) else prefs[KEY_SELECTED_MODEL] = modelId
            prefs[KEY_REASONING_EFFORT] = state.reasoningEffort.name
            prefs[KEY_ADAPTIVE_THINKING] = state.adaptiveThinking.toString()
            prefs[KEY_SPEED_TIER] = state.speedTier.name
            prefs[KEY_LIULIUMEI_EASTER_EGG] = state.liuliumeiEasterEggEnabled.toString()
            LEGACY_KEYS.forEach(prefs::remove)
        }
    }

    private fun decodePreferences(prefs: Preferences): AppSettings {
        val defaults = AppSettings()
        val appearance = prefs[KEY_APPEARANCE]?.let {
            runCatching { json.decodeFromString<AppearanceSettings>(it) }.getOrNull()
        } ?: defaults.appearance
        val engine = prefs[KEY_ENGINE]?.let {
            runCatching { json.decodeFromString<EngineSettings>(it) }.getOrNull()
        } ?: defaults.engine
        val overlayVoice = prefs[KEY_OVERLAY_VOICE]?.let {
            runCatching { json.decodeFromString<OverlayVoiceSettings>(it) }.getOrNull()
        } ?: defaults.overlayVoice
        val mcp = prefs[KEY_MCP]?.let {
            runCatching { json.decodeFromString<McpSettings>(it) }.getOrNull()
        } ?: defaults.mcp
        val savedProviders = prefs[KEY_PROVIDERS]?.let {
            runCatching { json.decodeFromString<List<ProviderSetting>>(it) }.getOrNull()
        }
        val providers = mergeBuiltIns(savedProviders)

        return AppSettings(
            appLanguage = AppLocaleManager.currentLanguage(appContext),
            keepScreenOnWhileRunning = prefs[KEY_KEEP_SCREEN_ON_WHILE_RUNNING]?.toBooleanStrictOrNull()
                ?: defaults.keepScreenOnWhileRunning,
            appearance = appearance.copy(densityScale = normalizeDensityScale(appearance.densityScale)),
            engine = engine,
            overlayVoice = overlayVoice,
            mcp = mcp,
            providers = providers,
            selectedProviderId = prefs[KEY_SELECTED_PROVIDER] ?: defaults.selectedProviderId,
            selectedModelId = prefs[KEY_SELECTED_MODEL],
            reasoningEffort = prefs[KEY_REASONING_EFFORT]
                ?.let { name -> ReasoningEffort.entries.firstOrNull { it.name == name } }
                ?: ReasoningEffort.DEFAULT,
            adaptiveThinking = prefs[KEY_ADAPTIVE_THINKING]?.toBooleanStrictOrNull() ?: true,
            speedTier = prefs[KEY_SPEED_TIER]
                ?.let { name -> SpeedTier.entries.firstOrNull { it.name == name } }
                ?: SpeedTier.STANDARD,
            liuliumeiEasterEggEnabled = prefs[KEY_LIULIUMEI_EASTER_EGG]?.toBooleanStrictOrNull()
                ?: defaults.liuliumeiEasterEggEnabled,
        ).reconcileSelection()
    }

    /** Backfills missing built-in providers and refreshes built-in metadata without touching user edits. */
    private fun mergeBuiltIns(saved: List<ProviderSetting>?): List<ProviderSetting> {
        if (saved == null) return BuiltinProviders.PROVIDERS
        val builtinIds = BuiltinProviders.PROVIDERS.associateBy(ProviderSetting::id)
        val upgraded = saved.map { existing ->
            val builtin = builtinIds[existing.id] ?: return@map existing.copy(isBuiltIn = false).withSkydiveIfCodex()
            existing.copy(isBuiltIn = true, brand = builtin.brand).withSkydiveIfCodex()
        }
        val present = upgraded.mapTo(HashSet(), ProviderSetting::id)
        return upgraded + BuiltinProviders.PROVIDERS.filter { it.id !in present }
    }

    private fun AppSettings.withSelectedProvider(providerId: String): AppSettings {
        val provider = providers.firstOrNull { it.id == providerId } ?: return this
        val model = provider.enabledModel(selectedModelId.takeIf { selectedProviderId == providerId })
            ?: provider.firstEnabledModel()
        return copy(selectedProviderId = providerId, selectedModelId = model?.id)
    }

    /** Falls back to an available provider and model if the selected entry was removed or disabled. */
    private fun AppSettings.reconcileSelection(): AppSettings {
        val provider = providers.firstOrNull { it.id == selectedProviderId && it.isEnabled }
            ?: providers.firstOrNull { it.isEnabled && it.firstEnabledModel() != null }
            ?: providers.firstOrNull { it.isEnabled }
            ?: return copy(selectedModelId = null)
        val model = provider.enabledModel(selectedModelId.takeIf { provider.id == selectedProviderId })
            ?: provider.firstEnabledModel()
        return copy(selectedProviderId = provider.id, selectedModelId = model?.id)
    }

    private fun ProviderSetting.withSkydiveIfCodex(): ProviderSetting =
        if (accountProfile == AccountProfile.OPENAI_CODEX) {
            copy(models = SkydiveModels.appendMissing(models))
        } else {
            this
        }

    private fun ProviderSetting.normalized(): ProviderSetting = copy(
        name = name.trim().ifEmpty { id },
        baseUrl = baseUrl.trim().trimEnd('/'),
        systemPrompt = systemPrompt.trim(),
        anthropicVersion = anthropicVersion.trim().ifEmpty { ProviderSetting.DEFAULT_ANTHROPIC_VERSION },
        vertexProject = vertexProject.trim(),
        vertexLocation = vertexLocation.trim().ifEmpty { ProviderSetting.DEFAULT_VERTEX_LOCATION },
        customHeaders = customHeaders
            .map { it.copy(name = it.name.trim(), value = it.value.trim()) }
            .filter { it.name.isNotEmpty() },
    ).withSkydiveIfCodex()

    private companion object {
        val KEY_APP_LANGUAGE = stringPreferencesKey("app_language")
        val KEY_KEEP_SCREEN_ON_WHILE_RUNNING = stringPreferencesKey("keep_screen_on_while_running")
        val KEY_APPEARANCE = stringPreferencesKey("appearance_json")
        val KEY_ENGINE = stringPreferencesKey("engine_json")
        val KEY_OVERLAY_VOICE = stringPreferencesKey("overlay_voice_json")
        val KEY_MCP = stringPreferencesKey("mcp_json")
        val KEY_PROVIDERS = stringPreferencesKey("provider_settings_json")
        val KEY_SELECTED_PROVIDER = stringPreferencesKey("selected_provider_id")
        val KEY_SELECTED_MODEL = stringPreferencesKey("selected_model_entry_id")
        val KEY_REASONING_EFFORT = stringPreferencesKey("reasoning_effort")
        val KEY_ADAPTIVE_THINKING = stringPreferencesKey("adaptive_thinking")
        val KEY_SPEED_TIER = stringPreferencesKey("speed_tier")
        val KEY_LIULIUMEI_EASTER_EGG = stringPreferencesKey("liuliumei_easter_egg_enabled")
        val LEGACY_KEYS = listOf(
            stringPreferencesKey("providers_json"),
            stringPreferencesKey("active_provider_id"),
            stringPreferencesKey("active_model_id"),
            stringPreferencesKey("active_thinking_level"),
        )

        fun newModelId(): String = "model-${UUID.randomUUID()}"
    }
}
