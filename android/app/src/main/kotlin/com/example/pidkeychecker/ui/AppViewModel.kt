package com.example.pidkeychecker.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pidkeychecker.core.ApiKeyRecord
import com.example.pidkeychecker.core.ApiKeyStore
import com.example.pidkeychecker.core.ApiRole
import com.example.pidkeychecker.core.AppConfig
import com.example.pidkeychecker.core.BlockRecord
import com.example.pidkeychecker.core.BlocklistStore
import com.example.pidkeychecker.core.CatalogSync
import com.example.pidkeychecker.core.DbStats
import com.example.pidkeychecker.core.ErrorCodes
import com.example.pidkeychecker.core.KeyChecker
import com.example.pidkeychecker.core.KeyDatabase
import com.example.pidkeychecker.core.KeyReport
import com.example.pidkeychecker.core.MakClient
import com.example.pidkeychecker.core.ProductKey
import com.example.pidkeychecker.core.RestServer
import com.example.pidkeychecker.core.RuntimeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class AppTab(val label: String) {
    KEY_CHECKER("Key Checker"),
    BATCH_CHECK("Batch Check"),
    BLOCKED_KEYS("Blocked Keys"),
    SERVER_SETTINGS("Server & Settings"),
    API_KEYS("API Keys"),
    ABOUT("About"),
}

data class SettingsForm(
    val host: String = "127.0.0.1",
    val port: String = "8080",
    val maxBatch: String = "500",
    val rpm: String = "120",
    val burst: String = "30",
    val rateLimit: Boolean = true,
    val requireAuth: Boolean = true,
    val cors: Boolean = false,
    val autostart: Boolean = false,
    val onlineCheck: Boolean = true,
    val recordBlocked: Boolean = true,
    val recordRevoked: Boolean = true,
    val cacheEnabled: Boolean = true,
    val cacheTtl: String = "3600",
    val cacheMax: String = "100000",
    val catalogSync: Boolean = true,
) {
    fun applyTo(base: AppConfig): Result<AppConfig> = runCatching {
        fun posInt(raw: String, name: String): Int =
            raw.trim().toIntOrNull()?.takeIf { it > 0 }
                ?: throw IllegalArgumentException("$name must be a positive number")
        fun posLong(raw: String, name: String): Long =
            raw.trim().toLongOrNull()?.takeIf { it > 0 }
                ?: throw IllegalArgumentException("$name must be a positive number")
        val parsedPort = posInt(port, "Port")
        require(parsedPort in 1..65535) { "Port must be 1–65535" }
        val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
        base.copy(
            server = base.server.copy(
                host = cleanHost,
                port = parsedPort,
                autostart = autostart,
                cors = cors,
            ),
            rateLimit = base.rateLimit.copy(
                enabled = rateLimit,
                requestsPerMinute = posInt(rpm, "Requests per minute"),
                burst = posInt(burst, "Burst"),
            ),
            checker = base.checker.copy(
                maxBatchSize = posInt(maxBatch, "Max batch size"),
                onlineCheck = onlineCheck,
                recordBlocked = recordBlocked,
                recordRevoked = recordRevoked,
                cacheEnabled = cacheEnabled,
                cacheTtlSecs = posLong(cacheTtl, "Cache lifetime"),
                cacheMaxEntries = posInt(cacheMax, "Cache size"),
            ),
            api = base.api.copy(requireAuth = requireAuth),
            catalog = base.catalog.copy(autoSync = catalogSync),
        )
    }

    companion object {
        fun fromConfig(c: AppConfig) = SettingsForm(
            host = c.server.host,
            port = c.server.port.toString(),
            maxBatch = c.checker.maxBatchSize.toString(),
            rpm = c.rateLimit.requestsPerMinute.toString(),
            burst = c.rateLimit.burst.toString(),
            rateLimit = c.rateLimit.enabled,
            requireAuth = c.api.requireAuth,
            cors = c.server.cors,
            autostart = c.server.autostart,
            onlineCheck = c.checker.onlineCheck,
            recordBlocked = c.checker.recordBlocked,
            recordRevoked = c.checker.recordRevoked,
            cacheEnabled = c.checker.cacheEnabled,
            cacheTtl = c.checker.cacheTtlSecs.toString(),
            cacheMax = c.checker.cacheMaxEntries.toString(),
            catalogSync = c.catalog.autoSync,
        )
    }
}

data class AppUiState(
    val activeTab: AppTab = AppTab.KEY_CHECKER,
    val dbLoading: Boolean = true,
    val dbError: String? = null,
    val dbStats: DbStats? = null,
    val config: AppConfig = AppConfig(),
    val blocklistCount: Int = 0,
    val cacheCount: Int = 0,

    // Single key checker
    val keyInput: String = "",
    val onlineCheck: Boolean = true,
    val checking: Boolean = false,
    val report: KeyReport? = null,

    // Batch check
    val batchInput: String = "",
    val batchDetectedCount: Int = 0,
    val batchRunning: Boolean = false,
    val batchTotal: Int = 0,
    val batchResults: List<KeyReport> = emptyList(),
    val batchElapsedMs: Double = 0.0,
    val selectedBatchIdx: Int? = null,

    // Blocked keys
    val blockInput: String = "",
    val blockNote: String = "",
    val blockStatus: String? = null,

    // Server & settings
    val serverRunning: Boolean = false,
    val serverBusy: Boolean = false,
    val serverAddress: String? = null,
    val serverLanHint: String? = null,
    val serverError: String? = null,
    val form: SettingsForm = SettingsForm(),
    val catalogSyncing: Boolean = false,

    // API keys
    val keyName: String = "",
    val keyRole: ApiRole = ApiRole.USER,
    val keyDays: String = "",
    val newToken: String? = null,
    val apiKeys: List<ApiKeyRecord> = emptyList(),
    val keyError: String? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private val appDir: File = application.filesDir
    private val configFile = File(appDir, "config.json")
    private val blocklistFile = File(appDir, "blocked_keys.json")
    private val apiKeysFile = File(appDir, "api_keys.json")
    private val syncedDbFile = File(appDir, "pkeydb.pkdb")
    private val catalogDir = File(appDir, "catalog_data")

    @Volatile
    private var checker: KeyChecker? = null
    @Volatile
    private var blocklist: BlocklistStore? = null
    @Volatile
    private var apiKeysStore: ApiKeyStore? = null
    @Volatile
    private var restServer: RestServer? = null

    private var batchJob: Job? = null

    init {
        initializeServices()
    }

    private fun emitNotice(msg: String) {
        _notices.tryEmit(msg)
    }

    private fun initializeServices() {
        viewModelScope.launch {
            _uiState.update { it.copy(dbLoading = true, dbError = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    // Load activation error codes for /api/v1/errors
                    runCatching {
                        app.assets.open("activation-error-codes.json").use(ErrorCodes::loadFromJson)
                    }
                    val cfg = AppConfig.loadOrCreate(configFile)
                    val bl = BlocklistStore.open(blocklistFile)
                    val keys = ApiKeyStore.open(apiKeysFile)

                    val bundledDb = app.assets.open("pkeydb.pkdb").use(KeyDatabase::load)
                    val syncedDb = syncedDbFile.takeIf { it.exists() }?.let { f ->
                        runCatching { f.inputStream().use(KeyDatabase::load) }.getOrNull()
                    }
                    val activeDb = if (syncedDb != null && syncedDb.stats.catalogVersion >= bundledDb.stats.catalogVersion) {
                        syncedDb
                    } else {
                        bundledDb
                    }

                    val mak = MakClient(
                        timeoutMs = cfg.checker.onlineTimeoutSecs * 1_000,
                        chunkSize = cfg.checker.onlineChunkSize,
                        concurrency = cfg.checker.onlineConcurrency,
                    )
                    val chk = KeyChecker(
                        initialDatabase = activeDb,
                        blocklist = bl,
                        initialSettings = RuntimeSettings.fromConfig(cfg.checker),
                        makClient = mak,
                    )
                    Triple(cfg, chk, Pair(bl, keys))
                }
            }
            result.fold(
                onSuccess = { (cfg, chk, stores) ->
                    checker = chk
                    blocklist = stores.first
                    apiKeysStore = stores.second
                    _uiState.update {
                        it.copy(
                            dbLoading = false,
                            dbError = null,
                            dbStats = chk.stats(),
                            config = cfg,
                            onlineCheck = cfg.checker.onlineCheck,
                            form = SettingsForm.fromConfig(cfg),
                            blocklistCount = stores.first.size(),
                            cacheCount = chk.cacheLen(),
                            apiKeys = stores.second.list(),
                        )
                    }
                    if (cfg.server.autostart) {
                        startServer()
                    }
                    if (cfg.catalog.autoSync) {
                        syncCatalog(manual = false)
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            dbLoading = false,
                            dbError = err.message ?: "Failed to load database",
                        )
                    }
                },
            )
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update {
            it.copy(
                activeTab = tab,
                cacheCount = checker?.cacheLen() ?: it.cacheCount,
                blocklistCount = blocklist?.size() ?: it.blocklistCount,
                apiKeys = if (tab == AppTab.API_KEYS) (apiKeysStore?.list() ?: it.apiKeys) else it.apiKeys,
            )
        }
    }

    // -----------------------------------------------------------------------
    // Single Key Checker

    fun onKeyInputChange(value: String) {
        _uiState.update { it.copy(keyInput = value) }
    }

    fun onPasteSingleKey(text: String) {
        val extracted = ProductKey.findFirstKey(text) ?: text.trim()
        _uiState.update { it.copy(keyInput = extracted) }
    }

    fun onClearSingleKey() {
        _uiState.update { it.copy(keyInput = "", report = null) }
    }

    fun onOnlineCheckChange(enabled: Boolean) {
        _uiState.update { it.copy(onlineCheck = enabled) }
    }

    fun checkSingleKey() {
        val current = _uiState.value
        val activeChecker = checker ?: return
        val input = current.keyInput.trim()
        if (current.checking || input.isEmpty()) return

        viewModelScope.launch {
            _uiState.update { it.copy(checking = true) }
            val report = activeChecker.checkOne(input, online = current.onlineCheck)
            _uiState.update { state ->
                state.copy(
                    checking = false,
                    keyInput = report.key ?: state.keyInput,
                    report = report,
                    blocklistCount = blocklist?.size() ?: state.blocklistCount,
                    cacheCount = activeChecker.cacheLen(),
                )
            }
        }
    }

    // -----------------------------------------------------------------------
    // Batch Check

    fun onBatchInputChange(text: String) {
        val count = ProductKey.findKeys(text).size
        _uiState.update { it.copy(batchInput = text, batchDetectedCount = count) }
    }

    fun onBatchClear() {
        batchJob?.cancel()
        _uiState.update {
            it.copy(
                batchInput = "",
                batchDetectedCount = 0,
                batchRunning = false,
                batchTotal = 0,
                batchResults = emptyList(),
                batchElapsedMs = 0.0,
                selectedBatchIdx = null,
            )
        }
    }

    fun onSelectBatchResult(idx: Int?) {
        _uiState.update { it.copy(selectedBatchIdx = idx) }
    }

    fun startBatchCheck() {
        val state = _uiState.value
        val activeChecker = checker ?: return
        if (state.batchRunning) return
        val keys = ProductKey.findKeys(state.batchInput).map { it.asString() }
        if (keys.isEmpty()) {
            emitNotice("No product keys found in the text")
            return
        }
        val maxBatch = state.config.checker.maxBatchSize
        if (keys.size > maxBatch) {
            emitNotice("${keys.size} keys exceed the batch limit of $maxBatch (see Settings)")
            return
        }

        val online = state.onlineCheck
        val step = if (online) {
            (state.config.checker.onlineChunkSize * state.config.checker.onlineConcurrency).coerceAtLeast(1)
        } else {
            250
        }

        batchJob?.cancel()
        batchJob = viewModelScope.launch {
            val startedNs = System.nanoTime()
            _uiState.update {
                it.copy(
                    batchRunning = true,
                    batchTotal = keys.size,
                    batchResults = emptyList(),
                    batchElapsedMs = 0.0,
                    selectedBatchIdx = null,
                )
            }
            val accumulated = mutableListOf<KeyReport>()
            for (chunk in keys.chunked(step)) {
                val part = activeChecker.checkMany(chunk, online)
                accumulated.addAll(part)
                val snapshot = accumulated.toList()
                _uiState.update {
                    it.copy(
                        batchResults = snapshot,
                        blocklistCount = blocklist?.size() ?: it.blocklistCount,
                        cacheCount = activeChecker.cacheLen(),
                    )
                }
            }
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000.0
            _uiState.update {
                it.copy(
                    batchRunning = false,
                    batchElapsedMs = elapsedMs,
                    blocklistCount = blocklist?.size() ?: it.blocklistCount,
                    cacheCount = activeChecker.cacheLen(),
                )
            }
        }
    }

    fun batchCsv(): String = KeyChecker.toCsv(_uiState.value.batchResults)

    // -----------------------------------------------------------------------
    // Blocked Keys

    fun onBlockInputChange(text: String) {
        _uiState.update { it.copy(blockInput = text) }
    }

    fun onBlockNoteChange(text: String) {
        _uiState.update { it.copy(blockNote = text) }
    }

    fun blockAdd() = runBlockAction(BlockAction.ADD)
    fun blockRemove() = runBlockAction(BlockAction.REMOVE)
    fun blockLookup() = runBlockAction(BlockAction.LOOKUP)

    private enum class BlockAction { ADD, REMOVE, LOOKUP }

    private fun runBlockAction(action: BlockAction) {
        val bl = blocklist ?: return
        val state = _uiState.value
        val keys = ProductKey.findKeys(state.blockInput)
        if (keys.isEmpty()) {
            _uiState.update { it.copy(blockStatus = "No product keys found in the text.") }
            return
        }
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                when (action) {
                    BlockAction.ADD -> {
                        val note = state.blockNote.trim().ifEmpty { "manual" }
                        val rec = BlockRecord(source = note, errorCode = null, addedAtEpochMs = System.currentTimeMillis())
                        val added = bl.insertMany(keys, rec)
                        "Added $added key(s), ${keys.size - added} already present."
                    }
                    BlockAction.REMOVE -> {
                        val removed = bl.removeMany(keys)
                        "Removed $removed key(s), ${keys.size - removed} were not listed."
                    }
                    BlockAction.LOOKUP -> keys.joinToString("\n") { k ->
                        val rec = bl.get(k)
                        if (rec != null) {
                            val codePart = rec.errorCode?.let { ", code $it" }.orEmpty()
                            "$k: BLOCKED — ${rec.source}$codePart (${rec.formattedDate()})"
                        } else {
                            "$k: not blocked"
                        }
                    }
                }
            }
            _uiState.update {
                it.copy(
                    blockStatus = msg,
                    blocklistCount = bl.size(),
                )
            }
        }
    }

    // -----------------------------------------------------------------------
    // Server & Settings

    fun updateForm(transform: (SettingsForm) -> SettingsForm) {
        _uiState.update { it.copy(form = transform(it.form)) }
    }

    fun saveSettings() {
        val state = _uiState.value
        val wasSyncing = state.config.catalog.autoSync
        val applied = state.form.applyTo(state.config)
        applied.fold(
            onSuccess = { nextCfg ->
                viewModelScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { nextCfg.save(configFile) }
                    }
                    saved.fold(
                        onSuccess = {
                            checker?.applySettings(nextCfg.checker)
                            _uiState.update {
                                it.copy(
                                    config = nextCfg,
                                    onlineCheck = nextCfg.checker.onlineCheck,
                                    serverError = null,
                                    cacheCount = checker?.cacheLen() ?: 0,
                                )
                            }
                            val suffix = if (restServer != null) " — restart server to apply server settings" else ""
                            emitNotice("Settings saved$suffix")
                            if (nextCfg.catalog.autoSync && !wasSyncing) {
                                syncCatalog(manual = false)
                            }
                        },
                        onFailure = { err ->
                            _uiState.update { it.copy(serverError = err.message ?: "Failed to save settings") }
                        },
                    )
                }
            },
            onFailure = { err ->
                _uiState.update { it.copy(serverError = err.message ?: "Invalid setting") }
            },
        )
    }

    fun clearCache() {
        val activeChecker = checker ?: return
        val count = activeChecker.cacheLen()
        activeChecker.clearCache()
        _uiState.update { it.copy(cacheCount = 0) }
        emitNotice("Cleared $count cached result(s)")
    }

    fun startServer() {
        val activeChecker = checker ?: return
        val activeKeys = apiKeysStore ?: return
        if (restServer != null || _uiState.value.serverBusy) return
        val cfg = _uiState.value.config

        viewModelScope.launch {
            _uiState.update { it.copy(serverBusy = true, serverError = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val srv = RestServer.start(
                        config = cfg,
                        checker = activeChecker,
                        keys = activeKeys,
                        onKeysChanged = {
                            _uiState.update { s -> s.copy(apiKeys = activeKeys.list()) }
                        },
                        onBlocklistChanged = {
                            _uiState.update { s ->
                                s.copy(
                                    blocklistCount = blocklist?.size() ?: s.blocklistCount,
                                    cacheCount = activeChecker.cacheLen(),
                                )
                            }
                        },
                    )
                    val lanIp = if (cfg.server.host == "0.0.0.0") RestServer.detectLanIp() else null
                    srv to lanIp
                }
            }
            result.fold(
                onSuccess = { (srv, lanIp) ->
                    restServer = srv
                    _uiState.update {
                        it.copy(
                            serverBusy = false,
                            serverRunning = true,
                            serverAddress = srv.boundAddress,
                            serverLanHint = lanIp?.let { ip -> "$ip:${cfg.server.port}" },
                            serverError = null,
                        )
                    }
                    emitNotice("REST API listening on http://${srv.boundAddress}/api/v1")
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            serverBusy = false,
                            serverRunning = false,
                            serverError = err.message ?: "Failed to start server",
                        )
                    }
                },
            )
        }
    }

    fun stopServer() {
        val srv = restServer ?: return
        restServer = null
        viewModelScope.launch {
            _uiState.update { it.copy(serverBusy = true) }
            withContext(Dispatchers.IO) {
                runCatching { srv.stop() }
                runCatching { apiKeysStore?.flush() }
            }
            _uiState.update {
                it.copy(
                    serverBusy = false,
                    serverRunning = false,
                    serverAddress = null,
                    serverLanHint = null,
                )
            }
            emitNotice("REST server stopped")
        }
    }

    fun syncCatalog(manual: Boolean) {
        val activeChecker = checker ?: return
        if (_uiState.value.catalogSyncing) return
        val url = _uiState.value.config.catalog.url

        viewModelScope.launch {
            _uiState.update { it.copy(catalogSyncing = true) }
            val result = CatalogSync.syncAndReload(activeChecker, catalogDir, syncedDbFile, url)
            _uiState.update {
                it.copy(
                    catalogSyncing = false,
                    dbStats = activeChecker.stats(),
                    cacheCount = activeChecker.cacheLen(),
                )
            }
            result.fold(
                onSuccess = { report ->
                    when {
                        report != null -> emitNotice(report.summary())
                        manual -> emitNotice("Catalog is up to date (v${activeChecker.stats().catalogVersion})")
                    }
                },
                onFailure = { err ->
                    if (manual) {
                        emitNotice("Catalog sync failed: ${err.message ?: "network error"}")
                    }
                },
            )
        }
    }

    // -----------------------------------------------------------------------
    // API Keys

    fun onKeyNameChange(v: String) = _uiState.update { it.copy(keyName = v) }
    fun onKeyRoleChange(r: ApiRole) = _uiState.update { it.copy(keyRole = r) }
    fun onKeyDaysChange(v: String) = _uiState.update { it.copy(keyDays = v) }
    fun dismissNewToken() = _uiState.update { it.copy(newToken = null) }

    fun createApiKey() {
        val store = apiKeysStore ?: return
        val state = _uiState.value
        val daysRaw = state.keyDays.trim()
        val days = if (daysRaw.isEmpty()) {
            null
        } else {
            val n = daysRaw.toIntOrNull()?.takeIf { it > 0 }
            if (n == null) {
                _uiState.update { it.copy(keyError = "Expiry must be a positive number of days") }
                return
            }
            n
        }

        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { store.create(state.keyName, state.keyRole, days) }
            }
            res.fold(
                onSuccess = { (_, token) ->
                    _uiState.update {
                        it.copy(
                            newToken = token,
                            keyName = "",
                            keyDays = "",
                            keyError = null,
                            apiKeys = store.list(),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(keyError = err.message ?: "Failed to create API key") }
                },
            )
        }
    }

    fun revokeApiKey(id: String) {
        val store = apiKeysStore ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { store.revoke(id) } }
            _uiState.update { it.copy(apiKeys = store.list()) }
        }
    }

    fun deleteApiKey(id: String) {
        val store = apiKeysStore ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { store.delete(id) } }
            _uiState.update { it.copy(apiKeys = store.list()) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { restServer?.stop() }
        runCatching { apiKeysStore?.flush() }
    }
}
