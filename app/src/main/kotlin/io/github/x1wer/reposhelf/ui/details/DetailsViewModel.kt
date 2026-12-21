// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.ui.details

import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.x1wer.reposhelf.AppContainer
import io.github.x1wer.reposhelf.core.apk.AssetSelection
import io.github.x1wer.reposhelf.core.apk.AssetSelector
import io.github.x1wer.reposhelf.core.apk.DownloadedApk
import io.github.x1wer.reposhelf.core.apk.InstalledAppInfo
import io.github.x1wer.reposhelf.core.apk.PreliminaryCheck
import io.github.x1wer.reposhelf.core.apk.PreliminaryCompatibility
import io.github.x1wer.reposhelf.core.apk.ReleaseResolver
import io.github.x1wer.reposhelf.core.apk.ResolvedReleases
import io.github.x1wer.reposhelf.core.apk.VerificationReport
import io.github.x1wer.reposhelf.background.BackgroundUpdates
import io.github.x1wer.reposhelf.core.apk.ApkFacts
import io.github.x1wer.reposhelf.core.data.details.DetailsError
import io.github.x1wer.reposhelf.core.data.safety.AppRef
import io.github.x1wer.reposhelf.core.data.safety.HistoryOutcome
import io.github.x1wer.reposhelf.core.data.safety.InstallMethod
import io.github.x1wer.reposhelf.core.data.safety.Version
import io.github.x1wer.reposhelf.core.installer.toSignal
import io.github.x1wer.reposhelf.core.model.Severity
import io.github.x1wer.reposhelf.core.update.InstallFailureKind
import io.github.x1wer.reposhelf.core.update.InstallSignal
import io.github.x1wer.reposhelf.core.data.tracked.RepoState
import io.github.x1wer.reposhelf.core.data.tracked.TrackedApp
import io.github.x1wer.reposhelf.core.installer.InstallEvent
import io.github.x1wer.reposhelf.core.installer.InstallEvents
import io.github.x1wer.reposhelf.core.installer.InstallTarget
import io.github.x1wer.reposhelf.core.installer.PreparedInstall
import io.github.x1wer.reposhelf.core.model.CatalogApp
import io.github.x1wer.reposhelf.core.model.CatalogCategory
import io.github.x1wer.reposhelf.core.model.Release
import io.github.x1wer.reposhelf.core.model.ReleaseAsset
import io.github.x1wer.reposhelf.core.model.RepoMetadata
import io.github.x1wer.reposhelf.core.model.RepoRef
import io.github.x1wer.reposhelf.core.network.DownloadFailure
import io.github.x1wer.reposhelf.core.source.readme.LinkContext
import io.github.x1wer.reposhelf.core.source.readme.MarkdownDocument
import io.github.x1wer.reposhelf.core.source.readme.ReadmeParser
import io.github.x1wer.reposhelf.core.update.AppOverrides
import io.github.x1wer.reposhelf.core.update.GlobalSettings
import io.github.x1wer.reposhelf.core.update.InstallOutcome
import io.github.x1wer.reposhelf.core.update.RepoIdentityVerdict
import io.github.x1wer.reposhelf.core.update.StepResult
import io.github.x1wer.reposhelf.core.update.UpdateFailure
import io.github.x1wer.reposhelf.core.data.safety.SecurityWarning
import io.github.x1wer.reposhelf.core.update.InstalledVersion
import io.github.x1wer.reposhelf.core.update.VersionResolver
import io.github.x1wer.reposhelf.core.update.VersionVerdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Melyik alkalmazás adatlapja: katalógusbeli (azonosító) vagy saját hozzáadású (a követett sor azonosítója). */
sealed interface DetailsKey {
    data class Catalog(val id: String) : DetailsKey
    data class Tracked(val id: Long) : DetailsKey
}

/** Az adatlap tárgya. A katalógusbeli adatok (csomagnév, rögzített aláíró, szűrő) csak katalógusbeli appnál vannak. */
data class AppSubject(val name: String, val repo: RepoRef, val catalogApp: CatalogApp?, val packageName: String?) {
    val category: CatalogCategory? get() = catalogApp?.category
}

/** A telepítés állapota a felületen (docs/ARCHITECTURE.md 9. pont, 3–8. lépés). */
sealed interface InstallUiState {
    data object Idle : InstallUiState
    data class ChoosingAsset(val candidates: List<ReleaseAsset>, val filterMismatch: Boolean) : InstallUiState
    data class NeedsPermission(val assets: List<ReleaseAsset>) : InstallUiState
    data class Downloading(val done: Long, val total: Long) : InstallUiState
    data object Verifying : InstallUiState
    data class Verified(val prepared: PreparedInstall.Ready) : InstallUiState
    data class Blocked(val report: VerificationReport) : InstallUiState
    data class DownloadFailed(val reason: DownloadFailure, val detail: String?, val resumable: Boolean) : InstallUiState
    data class Installing(val report: VerificationReport, val waitingForUser: Boolean) : InstallUiState
    data class Succeeded(val packageName: String, val versionName: String?, val verified: Boolean) : InstallUiState
    data class Failed(val status: Int, val message: String?, val developerVerificationReason: Int?, val explanation: Intent?) : InstallUiState
    data class StartFailed(val reason: String) : InstallUiState

    /**
     * A forrásrepó azonossága most nem igazolható (nincs kapcsolat, elfogyott az API-keret, a repó nem érhető el):
     * a letöltés biztonsági okból nem indult el (C. 19.).
     */
    data object IdentityUnconfirmed : InstallUiState
}

data class DetailsUiState(
    val subject: AppSubject? = null,
    val tracked: TrackedApp? = null,
    val notFound: Boolean = false,
    val loading: Boolean = true,
    val repo: RepoMetadata? = null,
    val repoError: DetailsError? = null,
    val releasesError: DetailsError? = null,
    val readme: MarkdownDocument? = null,
    val readmeError: DetailsError? = null,
    val resolved: ResolvedReleases? = null,
    val usePrerelease: Boolean = false,
    val release: Release? = null,
    val releaseNotes: MarkdownDocument? = null,
    val selection: AssetSelection? = null,
    val preliminary: List<PreliminaryCheck> = emptyList(),
    val installed: InstalledAppInfo? = null,
    val install: InstallUiState = InstallUiState.Idle,
    val showExternalImages: Boolean = false,
    /** Az ellenőrzött frissítést a háttérfeladat készítette elő. */
    val readyFromBackground: Boolean = false,
    /** Mentett (offline) adatot mutatunk, mert a lekérés nem sikerült: a mentés ideje (C. 24.). */
    val savedAt: java.time.Instant? = null,
    /**
     * A néven most MÁS repó van, mint amit a katalógus (aláírtan) vagy a követett sor rögzített: „elvárt → tényleges”
     * azonosító. Nem követett katalógusbeli appnál is tilt (ott nincs követett sor, amely az állapotot hordozná).
     */
    val identityMismatch: String? = null,
    /** A katalógus aláírtan rögzíti az azonosítót: az eltérést a felhasználó nem fogadhatja el. */
    val identityPinnedByCatalog: Boolean = false,
    /** A legutóbbi tényleges vizsgálat eredménye (a részletekben a telepítés után is látszik; D-153). */
    val report: VerificationReport? = null,
) {
    /** Azonos néven más repó: a telepítés tiltva (C. 19.). */
    val installBlockedByRepo: Boolean get() = tracked?.repoState == RepoState.ID_CHANGED || identityMismatch != null

    /**
     * A kiválasztott kiadás a telepítetthez képest (a fő gomb felirata: telepítés, frissítés vagy megnyitás; D-153).
     * Letöltés előtt csak becslés (verziónév, kiadás-azonosság); a végleges döntést a vizsgálat hozza.
     */
    val versionVerdict: VersionVerdict
        get() {
            val candidate = release ?: return VersionVerdict.UNKNOWN
            val current = installed ?: return VersionVerdict.NOT_INSTALLED
            return VersionResolver.resolve(candidate, null, InstalledVersion(current.versionCode, current.versionName, tracked?.installedRelease)).verdict
        }

    /** Van-e kiválasztható, telepíthető állomány, és nem tiltja-e a repó azonosságának változása. */
    val canStartInstall: Boolean
        get() = release != null && selection != null && selection !is AssetSelection.NoInstallable && !installBlockedByRepo
}

class DetailsViewModel(private val key: DetailsKey, private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(DetailsUiState())
    val state: StateFlow<DetailsUiState> = _state.asStateFlow()

    private var sessionId: Int? = null
    private var committedFiles: List<DownloadedApk>? = null
    private var trackedJob: Job? = null

    /** A letöltés előtt frissen megerősített repó-adat (a telepítés utáni rögzítéshez; C. 19.). */
    private var confirmedRepo: RepoMetadata? = null

    /** A megjelenített ellenőrzött frissítés a háttérben készült (fájljai a háttérfeladathoz tartoznak, nem töröljük). */
    private var verifiedFromBackground = false

    /** Az előzményekhez (C. 15.): a telepítés előtti verzió és a módszer, a telepítés indításakor rögzítve. */
    private var historyFrom: Version? = null
    private var historyMethod = InstallMethod.MANUAL

    /**
     * Egy gombnyomás (D-153): a felhasználó a „Telepítés”/„Frissítés” gombbal a letöltést, az ellenőrzést ÉS a telepítést
     * kérte. Sikeres vizsgálat után a telepítés magától indul; kivétel a split-készlet, amelyhez kifejezett megerősítés
     * kell (D-128), és a kétértelmű állományválasztás.
     */
    private var installAfterVerify = false

    private val trackedId = MutableStateFlow<Long?>(null)

    /** Az alkalmazás fennálló figyelmeztetései (C. 20.); az INFO-szintű jelzéseket az adatlap a helyükön mutatja. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val warnings: StateFlow<List<SecurityWarning>> = trackedId
        .flatMapLatest { id -> id?.let { container.warnings.observeForApp(it) } ?: flowOf(emptyList()) }
        .map { list -> list.filter { it.severity >= Severity.WARNING } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun acknowledgeWarning(id: Long) {
        viewModelScope.launch { container.warnings.acknowledge(id) }
    }

    /** A globális beállítások (az alkalmazásonkénti szabályok „alapértelmezett” értékéhez). */
    val globalSettings: StateFlow<GlobalSettings> = container.settingsState

    init {
        load(force = false)
        viewModelScope.launch {
            InstallEvents.events.collect { event -> if (event.sessionId == sessionId) onInstallEvent(event) }
        }
    }

    private suspend fun resolveSubject(): Pair<AppSubject, TrackedApp?>? = when (key) {
        is DetailsKey.Catalog -> {
            val app = container.catalogRepository.app(key.id)
            app?.let {
                // A követett sor csak akkor tartozik ehhez a bejegyzéshez, ha ugyanarra a repóra szól (egy
                // katalógusfrissítés ugyanazon azonosító alatt más repóra mutathat; a régi sor külön marad).
                val tracked = container.trackedApps.forCatalogApp(it.id)?.takeIf { row -> row.repo.key == it.repo.key }
                // A katalógus csomagneve opcionális; ha nincs, a korábban megtanult (ellenőrzött APK-ból származó) érvényes.
                AppSubject(it.name, it.repo, it, it.packageName ?: tracked?.packageName) to tracked
            }
        }
        is DetailsKey.Tracked -> {
            val tracked = container.trackedApps.get(key.id)
            tracked?.let { t ->
                val catalog = container.trackedApps.boundCatalogApp(t.catalogId, t.repo)
                AppSubject(t.displayName, t.repo, catalog, catalog?.packageName ?: t.packageName) to t
            }
        }
    }

    fun load(force: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val (subject, tracked) = resolveSubject() ?: run {
                _state.update { it.copy(loading = false, notFound = true) }
                return@launch
            }
            _state.update { it.copy(subject = subject, tracked = tracked) }
            observeTracked(tracked?.id)
            val details = container.appDetails.load(subject.repo, force)
            val repo = details.repo.value
            // Azonos néven más repó (C. 19.): már a megjelenítéskor jelezzük, és tiltjuk a telepítést. A mérvadó,
            // friss ellenőrzés a letöltés előtt fut (confirmRepositoryIdentity).
            val expectedIds = listOfNotNull(tracked?.repoId, subject.catalogApp?.repositoryId)
            val violated = repo?.let { loaded -> expectedIds.firstOrNull { it != loaded.id } }
            if (violated != null && repo != null) container.trackedApps.noteRepositoryIdMismatch(subject.repo, tracked?.id, violated, repo.id)
            val context = LinkContext(subject.repo.owner, subject.repo.name, repo?.defaultBranch ?: "HEAD")
            val readme = details.readme.value?.let { withContext(Dispatchers.Default) { ReadmeParser.parse(it.markdown, context) } }
            val resolved = details.releases.value?.let(ReleaseResolver::resolve)
            val installed = withContext(Dispatchers.IO) { subject.packageName?.let(container.installedPackages::get) }
            val savedAt = listOf(details.repo, details.releases, details.readme)
                .filter { loaded -> loaded.error == DetailsError.Network && loaded.value != null }
                .mapNotNull { loaded -> loaded.fetchedAt }
                .minOrNull()
            _state.update {
                it.copy(
                    savedAt = savedAt,
                    identityMismatch = if (violated != null && repo != null) "${violated.value} → ${repo.id.value}" else null,
                    identityPinnedByCatalog = subject.catalogApp?.repositoryId != null,
                    loading = false,
                    repo = repo,
                    repoError = details.repo.error,
                    releasesError = details.releases.error,
                    readme = readme,
                    readmeError = details.readme.error,
                    resolved = resolved,
                    installed = installed ?: it.installed,
                    usePrerelease = it.usePrerelease || (tracked?.includePrereleases == true),
                )
            }
            selectRelease(_state.value.usePrerelease)
        }
    }

    /** A követett sor változásainak figyelése (követés, kedvenc, repó-állapot). */
    private fun observeTracked(id: Long?) {
        trackedId.value = id
        trackedJob?.cancel()
        if (id == null) return
        trackedJob = viewModelScope.launch {
            container.trackedApps.observe(id).collect { tracked -> _state.update { it.copy(tracked = tracked) } }
        }
    }

    /** Végleges vagy előzetes kiadás választása; ebből lesz az APK-választás és az előzetes becslés. */
    fun selectRelease(usePrerelease: Boolean) {
        val current = _state.value
        val subject = current.subject ?: return
        val resolved = current.resolved ?: return
        val release = if (usePrerelease) resolved.latestPrerelease ?: resolved.latestStable else resolved.latestStable ?: resolved.latestPrerelease
        val device = container.installedPackages.deviceProfile()
        val selection = release?.let { AssetSelector.select(it.assets, device.supportedAbis, subject.catalogApp?.assetFilter) }
        val preliminary = if (release != null && selection != null) PreliminaryCompatibility.assess(selection, release, device) else emptyList()
        val linkContext = LinkContext(subject.repo.owner, subject.repo.name, current.repo?.defaultBranch ?: "HEAD")
        _state.update {
            it.copy(
                usePrerelease = usePrerelease && resolved.latestPrerelease != null,
                release = release,
                releaseNotes = if (it.release?.id == release?.id) it.releaseNotes else null,
                selection = selection,
                preliminary = preliminary,
            )
        }
        // A kiadási jegyzet megbízhatatlan szöveg: a feldolgozása nem futhat a fő szálon.
        val body = release?.body?.takeIf { it.isNotBlank() }
        if (body != null && release != null) {
            viewModelScope.launch {
                val notes = withContext(Dispatchers.Default) { ReadmeParser.parse(body, linkContext) }
                _state.update { if (it.release?.id == release.id) it.copy(releaseNotes = notes) else it }
            }
        }
        offerBackgroundReady()
    }

    /** Ha a háttérfeladat már letöltötte és ellenőrizte ezt a kiadást, nem kell újra letölteni (C. 12.3.). */
    private fun offerBackgroundReady() {
        val current = _state.value
        val trackedId = current.tracked?.id ?: return
        val ready = container.backgroundUpdates.readyUpdates[trackedId] ?: return
        if (ready.releaseId != current.release?.id || current.install != InstallUiState.Idle) return
        if (ready.prepared.files.any { !it.file.exists() }) {
            container.backgroundUpdates.readyUpdates.remove(trackedId)
            return
        }
        verifiedFromBackground = true
        _state.update { it.copy(install = InstallUiState.Verified(ready.prepared), readyFromBackground = true) }
    }

    /** Alkalmazásonkénti szabályok (C. 12.6.); `null` mező = a globális beállítás érvényes. */
    fun setOverrides(overrides: AppOverrides) {
        val tracked = _state.value.tracked ?: return
        viewModelScope.launch { container.trackedApps.setOverrides(tracked.id, overrides) }
    }

    fun showExternalImages() = _state.update { it.copy(showExternalImages = true) }

    // ---- Követés és kedvenc (C. 9–10.) ----

    fun toggleFollow() {
        val state = _state.value
        viewModelScope.launch {
            val tracked = state.tracked
            val id = when {
                tracked != null -> tracked.id.also { container.trackedApps.setFollowed(it, !tracked.isFollowed) }
                state.subject?.catalogApp != null -> container.trackedApps.followCatalogApp(state.subject.catalogApp)
                else -> return@launch
            }
            if (tracked == null) observeTracked(id)
        }
    }

    fun toggleFavorite() {
        val state = _state.value
        viewModelScope.launch {
            val tracked = state.tracked
            when {
                tracked != null -> container.trackedApps.setFavorite(tracked.id, !tracked.isFavorite)
                state.subject?.catalogApp != null -> observeTracked(container.trackedApps.setFavoriteForCatalogApp(state.subject.catalogApp, true))
            }
        }
    }

    /** A felhasználó elfogadja a repó megváltozott azonosságát (C. 19.); az aláíró-ellenőrzés ettől függetlenül kötelező. */
    fun acceptRepositoryIdentity() {
        val tracked = _state.value.tracked ?: return
        val shown = _state.value.repo?.id
        viewModelScope.launch {
            container.trackedApps.acceptRepositoryIdentity(tracked.id, shown)
            // Sikertelen elfogadásnál is újratöltünk: az adatlap a jelenlegi állapotot mutassa.
            load(force = true)
        }
    }

    // ---- Telepítés és frissítés (4–8. lépés) ----

    fun onInstallClicked() {
        if (_state.value.installBlockedByRepo) return
        installAfterVerify = true
        when (val selection = _state.value.selection) {
            is AssetSelection.Single -> startDownload(listOf(selection.asset))
            is AssetSelection.SplitSet -> startDownload(listOf(selection.base) + selection.splits)
            is AssetSelection.Ambiguous -> _state.update { it.copy(install = InstallUiState.ChoosingAsset(selection.candidates, selection.filterMismatch)) }
            else -> Unit
        }
    }

    fun onAssetChosen(asset: ReleaseAsset) {
        if (_state.value.installBlockedByRepo) return
        installAfterVerify = true
        startDownload(listOf(asset))
    }

    fun dismissInstallDialog() {
        installAfterVerify = false
        _state.update { it.copy(install = InstallUiState.Idle) }
    }

    /**
     * A képernyő előtérbe kerülésekor: a telepített verzió újraolvasása (közben máshol frissíthették vagy eltávolíthatták;
     * az igazságforrás a PackageManager, ARCH 13.), és ha a beállítóképernyőről jövünk, az engedély újraellenőrzése.
     */
    fun onResume() {
        refreshInstalled()
        val pending = _state.value.install as? InstallUiState.NeedsPermission ?: return
        if (container.installedPackages.canRequestInstalls()) startDownload(pending.assets)
    }

    private fun refreshInstalled() {
        val current = _state.value
        val subject = current.subject ?: return
        val packageName = subject.packageName ?: current.tracked?.packageName ?: return
        // Telepítés közben nem írjuk felül (a 8. lépés saját maga olvassa ki az eredményt).
        if (current.install is InstallUiState.Installing) return
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { container.installedPackages.get(packageName) }
            _state.update { it.copy(subject = it.subject?.copy(packageName = packageName), installed = info) }
        }
    }

    private fun target(): InstallTarget? {
        val subject = _state.value.subject ?: return null
        return InstallTarget(
            expectedPackageName = subject.packageName,
            pinnedSignerCerts = subject.catalogApp?.signingCertSha256.orEmpty(),
            minVersionCode = subject.catalogApp?.minVersionCode,
            fromCatalog = subject.catalogApp != null,
            allowSystemVerifiedSplits = true,
        )
    }

    private fun currentAssets(): List<ReleaseAsset> = when (val selection = _state.value.selection) {
        is AssetSelection.Single -> listOf(selection.asset)
        is AssetSelection.SplitSet -> listOf(selection.base) + selection.splits
        else -> emptyList()
    }

    private fun startDownload(assets: List<ReleaseAsset>) {
        if (assets.isEmpty()) {
            _state.update { it.copy(install = InstallUiState.Idle) }
            return
        }
        val subject = _state.value.subject ?: return
        val release = _state.value.release ?: return
        if (!container.installedPackages.canRequestInstalls()) {
            _state.update { it.copy(install = InstallUiState.NeedsPermission(assets)) }
            return
        }
        val provider = container.sourceProviders.get(subject.repo.provider) ?: return
        val target = target() ?: return
        viewModelScope.launch {
            _state.update { it.copy(install = InstallUiState.Verifying) }
            // A repó azonossága a letöltés ELŐTT, frissen (C. 19.): a kiadások név szerint érkeztek, ezért itt dől el,
            // hogy a néven most is az elvárt repó van-e. Eltérésnél vagy igazolhatatlan azonosságnál nincs letöltés.
            when (val verdict = container.trackedApps.confirmRepositoryIdentity(subject.repo, subject.catalogApp, _state.value.tracked?.id)) {
                is RepoIdentityVerdict.Confirmed -> confirmedRepo = verdict.repo
                is RepoIdentityVerdict.Mismatch -> {
                    recordHistory(HistoryOutcome.BLOCKED, null, method = InstallMethod.MANUAL, failureCode = "REPO_ID_CHANGED")
                    _state.update {
                        it.copy(
                            install = InstallUiState.Idle,
                            identityMismatch = "${verdict.expected.value} → ${verdict.actual.value}",
                            identityPinnedByCatalog = subject.catalogApp?.repositoryId != null,
                        )
                    }
                    return@launch
                }
                is RepoIdentityVerdict.Unconfirmed -> {
                    _state.update { it.copy(install = InstallUiState.IdentityUnconfirmed) }
                    return@launch
                }
            }
            _state.update { it.copy(install = InstallUiState.Downloading(0, assets.sumOf { a -> a.size })) }
            val prepared = container.installCoordinator.prepare(assets, provider.downloadPolicy(AppContainer.MAX_APK_BYTES), target) { done, total ->
                _state.update { s -> s.copy(install = if (done >= total) InstallUiState.Verifying else InstallUiState.Downloading(done, total)) }
            }
            // Az elemzés eredménye assetenként megmarad: az elutasított frissítést nem ajánljuk fel újra (ARCH 11.1.).
            when (prepared) {
                is PreparedInstall.Ready -> container.trackedApps.recordAnalysis(subject.repo, release, assets, prepared.files, prepared.report)
                is PreparedInstall.Blocked -> {
                    container.trackedApps.recordAnalysis(subject.repo, release, assets, prepared.files, prepared.report)
                    container.installCoordinator.cleanup(prepared.files)
                    recordHistory(HistoryOutcome.BLOCKED, prepared.report.facts, method = InstallMethod.MANUAL, failureCode = prepared.report.criticalCodes())
                }
                is PreparedInstall.DownloadFailed ->
                    recordHistory(HistoryOutcome.FAILED, null, method = InstallMethod.MANUAL, failureCode = "DOWNLOAD_${prepared.reason.name}", failureMessage = prepared.detail)
            }
            // Ha a csomagnév eddig nem volt ismert, a vizsgált APK-ból megtanuljuk (a telepített verzió így látszik).
            // Csak a vizsgálaton HIBÁTLANUL átment állományból: egy elutasított (pl. idegen kulcsú, más alkalmazásnak
            // álcázott) APK nem kötheti a követett sort egy idegen csomagnévhez.
            val learned = (prepared as? PreparedInstall.Ready)?.report?.facts?.packageName
            if (learned != null && subject.packageName == null) {
                container.trackedApps.learnPackageName(subject.repo, subject.catalogApp?.id, learned)
                val info = withContext(Dispatchers.IO) { container.installedPackages.get(learned) }
                _state.update { it.copy(subject = subject.copy(packageName = learned), installed = info ?: it.installed) }
            }
            _state.update {
                it.copy(
                    install = when (prepared) {
                        is PreparedInstall.Ready -> InstallUiState.Verified(prepared)
                        is PreparedInstall.Blocked -> InstallUiState.Blocked(prepared.report)
                        is PreparedInstall.DownloadFailed -> InstallUiState.DownloadFailed(prepared.reason, prepared.detail, prepared.resumable)
                    },
                    report = when (prepared) {
                        is PreparedInstall.Ready -> prepared.report
                        is PreparedInstall.Blocked -> prepared.report
                        is PreparedInstall.DownloadFailed -> it.report
                    },
                )
            }
            // Egy gombnyomás (D-153): a sikeres vizsgálat után a telepítés magától indul (split-készletnél nem, D-128).
            val proceed = installAfterVerify && prepared is PreparedInstall.Ready && prepared.report.systemVerifiedSplits == 0
            installAfterVerify = false
            if (proceed) onConfirmInstall()
        }
    }

    /**
     * [splitRiskAccepted]: a felhasználó a megerősítő ablakban kifejezetten elfogadta, hogy a split-készlet kiegészítő
     * állományait csak a rendszer ellenőrzi (D-128). Enélkül ilyen készlet nem települ.
     */
    fun onConfirmInstall(splitRiskAccepted: Boolean = false) {
        val verified = _state.value.install as? InstallUiState.Verified ?: return
        if (_state.value.installBlockedByRepo) return
        if (verified.prepared.report.systemVerifiedSplits > 0 && !splitRiskAccepted) return
        val target = target() ?: return
        viewModelScope.launch {
            historyFrom = _state.value.installed?.let { Version(it.versionName, it.versionCode) }
            historyMethod = if (_state.value.readyFromBackground) InstallMethod.AUTOMATIC_PROMPTED else InstallMethod.MANUAL
            _state.update { it.copy(install = InstallUiState.Installing(verified.prepared.report, waitingForUser = false)) }
            committedFiles = verified.prepared.files
            _state.value.tracked?.id?.let { container.backgroundUpdates.readyUpdates.remove(it) }
            verifiedFromBackground = false
            // A felhasználó a gombbal kifejezetten kérte a telepítést: frissítésnél (és csak ott, InstallInitiator) a rendszer
            // jóváhagyó ablaka elmaradhat, ahol az Android ezt hivatalosan engedi (installer of record / update ownership,
            // a célalkalmazás targetSdk-ja; C. 12.4., D-153). Ha nem engedi, a rendszer kér jóváhagyást, ez normál működés.
            // Fennálló kritikus figyelmeztetésnél marad a rendszer jóváhagyása is.
            val withoutSystemPrompt = warnings.value.none { it.severity == Severity.CRITICAL }
            when (val start = container.installCoordinator.install(verified.prepared, target, unattended = withoutSystemPrompt)) {
                is StepResult.Ok -> sessionId = start.value
                is StepResult.Blocked -> {
                    finishSession()
                    recordHistory(HistoryOutcome.BLOCKED, verified.prepared.report.facts, failureCode = start.findings.joinToString(",") { it.kind.name }.ifEmpty { null })
                    _state.update { it.copy(install = InstallUiState.Blocked(verified.prepared.report.copy(findings = verified.prepared.report.findings + start.findings))) }
                }
                is StepResult.Failed -> {
                    finishSession()
                    (start.failure as? UpdateFailure.InstallStartFailed)?.let { failure ->
                        recordHistory(HistoryOutcome.FAILED, verified.prepared.report.facts, failureCode = "INSTALL_START_FAILED", failureMessage = failure.reason)
                    }
                    _state.update {
                        it.copy(
                            install = when (val failure = start.failure) {
                                // Az engedélyt közben visszavonták: engedély után újra letöltjük és ellenőrizzük.
                                UpdateFailure.NoInstallPermission -> InstallUiState.NeedsPermission(currentAssets())
                                is UpdateFailure.InstallStartFailed -> InstallUiState.StartFailed(failure.reason)
                                else -> InstallUiState.StartFailed(failure.toString())
                            },
                        )
                    }
                }
            }
        }
    }

    private fun onInstallEvent(event: InstallEvent) {
        val installing = _state.value.install as? InstallUiState.Installing
        when (event) {
            is InstallEvent.PendingUserAction ->
                if (installing != null) _state.update { it.copy(install = installing.copy(waitingForUser = true)) }
            is InstallEvent.Success -> viewModelScope.launch {
                val facts = installing?.report?.facts
                // 8. lépés: a ténylegesen telepített csomag a vártnak felel-e meg (verziókód, aláíró).
                val outcome = facts?.let { container.installCoordinator.verifyResult(event, it) }
                val packageName = event.packageName ?: facts?.packageName.orEmpty()
                val actual = withContext(Dispatchers.IO) { container.installedPackages.get(packageName) }
                if (outcome is InstallOutcome.Verified) {
                    val id = recordInstall(outcome)
                    recordHistory(HistoryOutcome.SUCCESS, facts, trackedId = id, to = Version(outcome.versionName, outcome.versionCode))
                } else {
                    recordHistory(HistoryOutcome.FAILED, facts, failureCode = BackgroundUpdates.FAILURE_UNVERIFIED)
                }
                finishSession()
                _state.update {
                    it.copy(installed = actual ?: it.installed, install = InstallUiState.Succeeded(packageName, actual?.versionName, outcome is InstallOutcome.Verified))
                }
            }
            is InstallEvent.Failure -> {
                val facts = installing?.report?.facts
                viewModelScope.launch {
                    val kind = (event.toSignal() as? InstallSignal.Failure)?.kind
                    val outcome = if (kind == InstallFailureKind.ABORTED) HistoryOutcome.CANCELLED_BY_USER else HistoryOutcome.FAILED
                    recordHistory(outcome, facts, failureCode = kind?.name, failureMessage = event.message)
                }
                finishSession()
                _state.update { it.copy(install = InstallUiState.Failed(event.status, event.message, event.developerVerificationReason, event.explanationIntent)) }
            }
        }
    }

    /** Sikeres, ellenőrzött telepítés: követés, és az aláíró rögzítése (első telepítéskor TOFU; C. 19.). */
    private suspend fun recordInstall(outcome: InstallOutcome.Verified): Long? {
        val state = _state.value
        val subject = state.subject ?: return null
        val release = state.release ?: return null
        val id = container.trackedApps.recordInstall(state.tracked?.id, subject.catalogApp, subject.repo, confirmedRepo ?: state.repo, release, outcome)
        if (state.tracked == null) observeTracked(id)
        return id
    }

    /** Előzmény-bejegyzés (C. 15.): név, korábbi és új verzió, eredmény, ok, módszer. Érzékeny adat nélkül. */
    private suspend fun recordHistory(
        outcome: HistoryOutcome,
        facts: ApkFacts?,
        trackedId: Long? = null,
        to: Version? = null,
        method: InstallMethod = historyMethod,
        failureCode: String? = null,
        failureMessage: String? = null,
    ) {
        val state = _state.value
        val subject = state.subject ?: return
        container.history.record(
            AppRef(trackedId ?: state.tracked?.id, facts?.packageName ?: subject.packageName, subject.name),
            if (method == historyMethod && historyFrom != null) historyFrom else state.installed?.let { Version(it.versionName, it.versionCode) },
            to ?: facts?.let { Version(it.versionName, it.versionCode) } ?: state.release?.let { Version(it.tagName, null) },
            outcome, method, failureCode, failureMessage,
        )
    }

    private fun VerificationReport.criticalCodes(): String? =
        findings.filter { it.severity == Severity.CRITICAL }.joinToString(",") { it.kind.name }.ifEmpty { null }

    /** A session lezárása: a letöltött fájlok a telepítés után feleslegesek (C. 21.: ideiglenes APK-fájlok kezelése). */
    private fun finishSession() {
        sessionId = null
        committedFiles?.let(container.installCoordinator::cleanup)
        committedFiles = null
    }

    override fun onCleared() {
        // Ha a felhasználó a telepítés jóváhagyása előtt elhagyja az adatlapot, az ellenőrzött fájlok is törlődnek.
        if (!verifiedFromBackground) (_state.value.install as? InstallUiState.Verified)?.let { container.installCoordinator.cleanup(it.prepared.files) }
    }

    companion object {
        fun isUserCancel(status: Int) = status == PackageInstaller.STATUS_FAILURE_ABORTED
    }
}
