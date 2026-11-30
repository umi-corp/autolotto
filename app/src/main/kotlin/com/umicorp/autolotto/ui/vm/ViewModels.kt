package com.umicorp.autolotto.ui.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.umicorp.autolotto.AppContainer
import com.umicorp.autolotto.data.Ledger
import com.umicorp.autolotto.data.LedgerSummary
import com.umicorp.autolotto.data.Purchase
import com.umicorp.autolotto.data.WinningResult
import com.umicorp.autolotto.data.mergePurchasesByRound
import com.umicorp.autolotto.data.summarize
import com.umicorp.autolotto.dhlottery.PurchaseResult
import com.umicorp.autolotto.dhlottery.PurchaseService
import com.umicorp.autolotto.TapSlotsOutcome
import com.umicorp.autolotto.splitSlots
import com.umicorp.autolotto.tapSlotsOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 화면별 ViewModel (원본 Riverpod 화면 상태 포트).
 *
 * 공유 반응형 상태(로그인·잔액·자동구매설정·언어·잔액알림)는 [AppContainer]가 단일 출처로 들고
 * 있고(원본 전역 프로바이더와 1:1), ViewModel은 그 StateFlow를 그대로 재노출 + 화면-로컬 상태와
 * 액션만 갖는다. suspend 서비스 호출은 전부 viewModelScope에서 수행한다.
 *
 * UI는 단위테스트 불가 → 검증은 컴파일 + assembleDebug. 실제 화면 배선은 Slice 5b.
 */

/** 홈: 카운트다운(회차) + 지난 회차 당첨번호 + 잔액/자동구매 상태(공유). */
class HomeViewModel(private val container: AppContainer) : ViewModel() {
    val isLoggedIn = container.isLoggedIn
    val autoLoginFailed = container.autoLoginFailed
    val hydrationFailed = container.hydrationFailed
    val balance = container.balance

    /** amber 클라우드 아이콘 탭 — 설정 하이드레이션·자동 로그인 수동 재시도(공용 복구 경로). */
    fun retryConnect() {
        viewModelScope.launch {
            container.ensureHydrated()
            container.autoLogin()
        }
    }
    val autoEnabled = container.autoEnabled
    val autoPurchaseDay = container.autoPurchaseDay
    val autoPurchaseHour = container.autoPurchaseHour
    val autoPurchaseMinute = container.autoPurchaseMinute
    val balanceAlertEnabled = container.balanceAlertEnabled
    val balanceAlertThreshold = container.balanceAlertThreshold

    /** 현재 판매 중인 회차(KST). 카운트다운 헤더용. */
    val currentRound: Int get() = PurchaseService.getCurrentRound()

    private val _winning = MutableStateFlow<WinningResult?>(null)
    val winning: StateFlow<WinningResult?> = _winning.asStateFlow()
    private val _loadingNumbers = MutableStateFlow(false)
    val loadingNumbers: StateFlow<Boolean> = _loadingNumbers.asStateFlow()

    init { fetchWinningNumbers() }

    /** 동행복권에 게시된 최신 당첨번호 조회. */
    fun fetchWinningNumbers() {
        viewModelScope.launch {
            _loadingNumbers.value = true
            runCatching { container.resultService.getWinningNumbers() }
                .getOrNull()?.let { _winning.value = it }
            _loadingNumbers.value = false
        }
    }

    /** 당겨서 새로고침: 당첨번호 + 잔액. */
    fun refreshAll() {
        fetchWinningNumbers()
        viewModelScope.launch { container.refreshBalance() }
    }
}

/** 번호 설정: 5슬롯(null=미설정 / emptyList=자동 / [nums]=수동) 읽기·쓰기. */
class NumberViewModel(private val container: AppContainer) : ViewModel() {
    val autoEnabled = container.autoEnabled
    // 저장 완료 스낵바의 스케줄 문구용(원본 number_screen이 autoPurchaseDay/Hour/Minute 프로바이더를 읽음).
    val autoPurchaseDay = container.autoPurchaseDay
    val autoPurchaseHour = container.autoPurchaseHour
    val autoPurchaseMinute = container.autoPurchaseMinute

    private val _games = MutableStateFlow<List<List<Int>?>>(List(5) { null })
    val games: StateFlow<List<List<Int>?>> = _games.asStateFlow()

    /** 최초 로드 성공 전 저장 차단용 — 빈 초기 슬롯을 실데이터 위에 덮어쓰는 유실 방지(crosscheck R2). */
    private val _gamesLoaded = MutableStateFlow(false)
    val gamesLoaded: StateFlow<Boolean> = _gamesLoaded.asStateFlow()

    private val _gamesLoadFailed = MutableStateFlow(false)
    val gamesLoadFailed: StateFlow<Boolean> = _gamesLoadFailed.asStateFlow()

    init { loadSavedGames() }

    fun loadSavedGames() {
        viewModelScope.launch {
            val loaded = container.loadManualGames()
            if (loaded != null) {
                _games.value = loaded
                _gamesLoaded.value = true
                _gamesLoadFailed.value = false
            } else {
                _gamesLoadFailed.value = true   // 기존 상태 유지 — 실패를 빈 값으로 위장 금지
            }
        }
    }

    /** 게임 수는 설정된 슬롯 수로 자동 반영(원본 `_saveConfig`). 저장 성공 = 로드 상태 확정. */
    fun saveConfig(games: List<List<Int>?>) {
        _games.value = games
        _gamesLoaded.value = true
        _gamesLoadFailed.value = false
        viewModelScope.launch { container.saveManualGames(games) }
    }

    // === 즉시 구매 (번호 탭 저장 버튼 아래 CTA — 스펙 docs/DESIGN-instant-purchase.md) ===

    val isLoggedIn = container.isLoggedIn
    val lastPurchasedRound = container.lastPurchasedRound

    /** 현재 판매 중인 회차(KST). CTA 모드(첫/추가) 분기용. */
    val currentRound: Int get() = PurchaseService.getCurrentRound()

    /**
     * 즉시 구매 다이얼로그 상태머신.
     * Idle → (탭) ConfirmingFirst | PickingExtra | NeedsSetup | SaleClosed
     *      → (확정) InProgress → Success | AlreadyPurchased | SaleClosed | RoundChanged | Error
     *      → (닫기) Idle
     * ConfirmingFirst는 탭 시점 슬롯 스냅샷을 담아 확인창 표시 내용 = 실제 구매 내용을 보장.
     */
    sealed interface InstantState {
        data object Idle : InstantState
        data object NeedsSetup : InstantState         // 저장된 게임 0개 — 설정·저장 안내(스낵바)
        data object StoreError : InstantState         // 저장 슬롯 읽기 실패 — 미설정과 구분(안내 다이얼로그)
        data class ConfirmingFirst(
            val round: Int,
            val autoGames: Int,
            val manualNumbers: List<List<Int>>,
        ) : InstantState {
            val games: Int get() = autoGames + manualNumbers.size
        }
        data class PickingExtra(val round: Int) : InstantState
        data object InProgress : InstantState
        data object AlreadyPurchased : InstantState   // 첫 구매 확정 직전 워커 선점
        data object SaleClosed : InstantState         // 탭·확정 시점 판매시간 재검증 실패
        data object RoundChanged : InstantState       // 확정 회차 ≠ 실제 회차 — 구매 없이 취소
        data class Success(val result: PurchaseResult) : InstantState
        data class Error(val message: String?, val unknown: Boolean) : InstantState
    }

    private val _instantState = MutableStateFlow<InstantState>(InstantState.Idle)
    val instantState: StateFlow<InstantState> = _instantState.asStateFlow()

    /** 지금(KST)이 판매시간인지 — CTA 표시용. 확정 시점에도 재검증한다. */
    fun isSaleOpenNow(): Boolean {
        val now = ZonedDateTime.now(KST)
        return SettingsViewModel.isValidPurchaseTime(now.dayOfWeek.value, now.hour)
    }

    /** 탭 판정 코루틴 핸들 — 이중 탭으로 판정 코루틴이 둘 뜨는 것 자체를 차단. */
    private var tapJob: Job? = null

    /** CTA 탭: 게이트 재검증 후 모드 분기(첫 구매/추가/설정 유도). 저장된 슬롯 기준. */
    fun onInstantTap() {
        if (_instantState.value != InstantState.Idle || tapJob?.isActive == true) return
        tapJob = viewModelScope.launch {
            if (!isSaleOpenNow()) {                                 // 표시가 stale했던 경우 — 사유 표시
                advanceFromIdle(InstantState.SaleClosed)
                return@launch
            }
            runCatching { container.refreshLastPurchasedRound() }
            val round = PurchaseService.getCurrentRound()
            if (container.lastPurchasedRound.value >= round) {
                advanceFromIdle(InstantState.PickingExtra(round))
                return@launch
            }
            val slots = container.loadManualGames()
            when (tapSlotsOutcome(slots)) {
                TapSlotsOutcome.STORE_ERROR -> advanceFromIdle(InstantState.StoreError)
                TapSlotsOutcome.NEEDS_SETUP -> advanceFromIdle(InstantState.NeedsSetup)
                TapSlotsOutcome.PROCEED -> {
                    val (auto, manual) = splitSlots(slots!!)
                    advanceFromIdle(InstantState.ConfirmingFirst(round, auto, manual))
                }
            }
        }
    }

    /**
     * Idle일 때만 상태 전이. 빠른 이중 탭으로 코루틴이 둘 뜨면 늦게 복귀한 쪽이 진행 중
     * 상태(InProgress 등)를 다이얼로그 단계로 되돌려 재확정(=이중 결제) 여지를 만들 수 있어,
     * 상태 기록 직전에 선점 여부를 재확인한다(viewModelScope=Main 단일 스레드라 원자적).
     */
    private fun advanceFromIdle(next: InstantState) {
        if (_instantState.value == InstantState.Idle) _instantState.value = next
    }

    /** 첫 구매 확정 — 탭 시점 스냅샷 그대로 실행. 최종 회차·가드 재판정은 컨테이너 Mutex 안. */
    fun confirmFirst() {
        val s = _instantState.value as? InstantState.ConfirmingFirst ?: return
        launchPurchase {
            container.instantPurchase(
                extra = false, expectedRound = s.round,
                autoGames = s.autoGames, manualNumbers = s.manualNumbers,
            )
        }
    }

    /** 추가 구매 확정 — 자동 [games]게임. 가드로 막지 않음(서버 한도 위임), 회차만 대조. */
    fun confirmExtra(games: Int) {
        val s = _instantState.value as? InstantState.PickingExtra ?: return
        launchPurchase {
            container.instantPurchase(
                extra = true, expectedRound = s.round,
                autoGames = games, manualNumbers = emptyList(),
            )
        }
    }

    fun dismissInstant() {
        if (_instantState.value == InstantState.InProgress) return  // 진행 중 닫기 금지
        _instantState.value = InstantState.Idle
    }

    private fun launchPurchase(block: suspend () -> PurchaseResult?) {
        if (_instantState.value == InstantState.InProgress) return  // 중복 확정 no-op
        if (!isSaleOpenNow()) {                                     // 확정 시점 판매시간 재검증
            _instantState.value = InstantState.SaleClosed
            return
        }
        _instantState.value = InstantState.InProgress
        viewModelScope.launch {
            _instantState.value = try {
                val r = block()
                if (r == null) InstantState.AlreadyPurchased else InstantState.Success(r)
            } catch (e: AppContainer.SaleClosedException) {
                InstantState.SaleClosed                              // 락 대기 중 판매 종료
            } catch (e: AppContainer.RoundChangedException) {
                InstantState.RoundChanged                            // 구매 요청 없이 취소됨
            } catch (e: AppContainer.PurchaseResultUnknownException) {
                InstantState.Error(message = null, unknown = true)
            } catch (e: Exception) {
                InstantState.Error(message = e.message, unknown = false)
            }
        }
    }

    private companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

/**
 * 기록: 로그인 상태면 dhlottery에서 구매내역 라이브 조회(로컬 DB 없음).
 *
 * 조회는 3개월 창 단위(동행복권 1회 조회 한도) — 첫 로드는 최근 3개월, "더 보기"가 이전 3개월
 * 창을 이어 붙여 최대 4창(서버 보관 한도 1년)까지 내려간다. 새로고침은 첫 창부터 리셋.
 */
class HistoryViewModel(private val container: AppContainer) : ViewModel() {
    val isLoggedIn = container.isLoggedIn  // 빈 화면 문구 분기용(원본 isLoggedInProvider watch)
    private val _purchases = MutableStateFlow<List<Purchase>>(emptyList())
    val purchases: StateFlow<List<Purchase>> = _purchases.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore.asStateFlow()
    private val _canLoadMore = MutableStateFlow(false)
    val canLoadMore: StateFlow<Boolean> = _canLoadMore.asStateFlow()

    /**
     * 조회 실패 여부. 메시지(String?)가 아니라 Boolean인 이유: 예외의 message가 null이면
     * 실패가 통째로 사라져 화면이 "기록 없음"으로 위장됐다(실제 사용자 리포트).
     */
    private val _loadFailed = MutableStateFlow(false)
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()

    /** 다음 "더 보기" 창의 끝 날짜 다음 날(= 마지막으로 로드한 창의 시작일). */
    private var oldestStart: LocalDate = LocalDate.now()
    private var windowsLoaded = 0

    /** 현재 목록의 주인 계정 — 계정 전환 시 이전 계정 내역 잔존 방지(crosscheck R2). */
    private var shownUser: String? = null

    private val _ledger = MutableStateFlow(LedgerUi())
    val ledger: StateFlow<LedgerUi> = _ledger.asStateFlow()
    private var ledgerJob: Job? = null

    init {
        // 로그인 전이 관찰: 재로그인 시 자동 복구(빈 목록), 로그아웃·계정 전환 시 목록 초기화.
        viewModelScope.launch {
            combine(container.isLoggedIn, container.loggedInUserId) { logged, user -> logged to user }
                .collect { (logged, user) ->
                    when {
                        !logged -> {
                            shownUser = null
                            if (_purchases.value.isNotEmpty()) resetList()
                            resetLedger()
                        }
                        user != shownUser -> {
                            shownUser = user
                            resetList()
                            resetLedger()
                            loadHistory()
                        }
                        _purchases.value.isEmpty() && !_loading.value -> loadHistory()
                    }
                }
        }
    }

    private fun resetList() {
        _purchases.value = emptyList()
        _canLoadMore.value = false
        _loadFailed.value = false
        oldestStart = LocalDate.now()
        windowsLoaded = 0
    }

    private fun resetLedger() {
        ledgerJob?.cancel()
        _ledger.value = LedgerUi()
    }

    /**
     * 누적 요약: 저장된 원장을 먼저 보이고, 동기화·프리필 진행에 따라 갱신한다. 이미 도는 중이면 건너뛴다.
     * [force]가 아니면(탭 재진입·앱 복귀) 최근 동기화가 있을 때 저장본만 보인다 — 원장은 추첨 뒤에만 바뀐다.
     */
    fun syncLedger(force: Boolean = false) {
        val user = container.loggedInUserId.value ?: return
        if (!container.isLoggedIn.value || ledgerJob?.isActive == true) return
        ledgerJob = viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { container.ledgerStore.load(user) }
            _ledger.update { it.withLedger(saved) }
            val fresh = saved.syncedAt?.isAfter(OffsetDateTime.now().minusMinutes(LEDGER_FRESH_MINUTES)) == true
            if (!force && fresh && saved.prefill?.done == true) return@launch
            try {
                val done = container.syncLedger(user) { l -> _ledger.update { it.withLedger(l) } }
                _ledger.update { it.withLedger(done).copy(failed = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _ledger.update { it.copy(failed = true, prefilling = false) }
            }
        }
    }

    /** 첫 3개월 창 로드(새로고침 겸용 — 더 보기로 쌓인 이전 창은 버리고 리셋). */
    fun loadHistory() {
        if (!container.isLoggedIn.value) return
        syncLedger(force = true)
        viewModelScope.launch {
            _loading.value = true
            _loadFailed.value = false
            try {
                val end = LocalDate.now()
                val start = end.minusMonths(WINDOW_MONTHS)
                // 회차당 주문이 여러 건일 수 있음(예약 + 즉시/추가 구매) — 카드 1장으로 병합.
                _purchases.value = mergePurchasesByRound(container.historyService.fetchPurchases(start, end))
                    .sortedByDescending { it.round }
                oldestStart = start
                windowsLoaded = 1
                _canLoadMore.value = true
            } catch (e: Exception) {
                // HistoryService가 연결 실패만 던진다(정상 응답 속 개별 스킵은 삼킨다) — 화면은 연결 안내를 띄운다.
                // 이전 목록도 비운다: 남겨두면 새로고침 실패가 "오래된 목록 = 최신"으로 보여
                // 원 리포트("오늘 구매했는데 기록에 없다")가 그대로 재현된다.
                _purchases.value = emptyList()
                _loadFailed.value = true
                _canLoadMore.value = false
            } finally {
                _loading.value = false
            }
        }
    }

    /** 이전 3개월 창 추가 로드. 실패는 조용히 무시 — 버튼이 남아 재시도 가능. */
    fun loadMore() {
        if (_loading.value || _loadingMore.value || !_canLoadMore.value) return
        viewModelScope.launch {
            _loadingMore.value = true
            try {
                val end = oldestStart.minusDays(1)
                val start = end.minusMonths(WINDOW_MONTHS)
                val more = container.historyService.fetchPurchases(start, end)
                // 창 경계에 걸린 회차도 병합되도록 이어 붙인 전체를 다시 병합.
                _purchases.value = mergePurchasesByRound(_purchases.value + more).sortedByDescending { it.round }
                oldestStart = start
                windowsLoaded++
                if (windowsLoaded >= MAX_WINDOWS) _canLoadMore.value = false
            } catch (_: Exception) {
            } finally {
                _loadingMore.value = false
            }
        }
    }

    private companion object {
        const val WINDOW_MONTHS = 3L  // 동행복권 1회 조회 한도
        const val MAX_WINDOWS = 4     // 4×3개월 = 서버 보관 한도 1년
    }
}

private const val LEDGER_FRESH_MINUTES = 10L

/** 내역 탭 누적 요약 카드 상태. */
data class LedgerUi(
    val summary: LedgerSummary? = null,
    val prefilling: Boolean = false,
    val prefillReached: LocalDate? = null,
    val failed: Boolean = false,
    val syncedAt: OffsetDateTime? = null,
)

private fun LedgerUi.withLedger(l: Ledger) = copy(
    summary = summarize(l.rows),
    prefilling = l.prefill?.done != true,
    prefillReached = l.prefill?.nextEnd,
    syncedAt = l.syncedAt,
)

/** 설정: 로그인/로그아웃·잔액·자동구매 설정·언어·잔액알림·초기화. */
class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val isLoggedIn = container.isLoggedIn
    val balance = container.balance
    val autoEnabled = container.autoEnabled
    val autoGames = container.autoGames
    val autoPurchaseDay = container.autoPurchaseDay
    val autoPurchaseHour = container.autoPurchaseHour
    val autoPurchaseMinute = container.autoPurchaseMinute
    val balanceAlertEnabled = container.balanceAlertEnabled
    val balanceAlertThreshold = container.balanceAlertThreshold
    val language = container.language
    val loggedInUserId = container.loggedInUserId
    val supportDot = container.supportDot

    suspend fun prepareSupportBoard(): String = container.prepareSupportBoard()

    /** 로그인 진행/결과 (스낵바·다이얼로그용). 원본 INVALID_CREDENTIALS 분기 유지. */
    sealed interface LoginState {
        data object Idle : LoginState
        data object InProgress : LoginState
        /** [chargeWiped] = 다른 계정이라 자동 충전 비밀번호·기록을 지웠다(`chargeSnackAccountChanged` 안내). */
        data class Success(val chargeWiped: Boolean = false) : LoginState
        data object InvalidCredentials : LoginState
        data object Error : LoginState
    }

    private val _loginState = MutableStateFlow<LoginState>(LoginState.Idle)
    val loginState: StateFlow<LoginState> = _loginState.asStateFlow()

    fun login(id: String, pw: String) {
        val u = id.trim()
        val p = pw.trim()
        if (u.isEmpty() || p.isEmpty()) return
        viewModelScope.launch {
            _loginState.value = LoginState.InProgress
            _loginState.value = try {
                LoginState.Success(chargeWiped = container.login(u, p))
            } catch (e: Exception) {
                if ((e.message ?: "").contains("INVALID_CREDENTIALS")) LoginState.InvalidCredentials
                else LoginState.Error
            }
        }
    }

    /** 스낵바 표시 후 상태 소비. */
    fun consumeLoginState() { _loginState.value = LoginState.Idle }

    /** @return true = 자동 충전 데이터를 지웠다(`chargeSnackLogout` 안내). */
    suspend fun logout(): Boolean = container.logout()
    fun refreshBalance() { viewModelScope.launch { container.refreshBalance() } }

    fun setAutoEnabled(v: Boolean) { viewModelScope.launch { container.setAutoEnabled(v) } }

    /** 요일 변경. 구매 불가 시간이면 false 반환(원본 검증 스낵바). */
    fun setPurchaseDay(day: Int): Boolean {
        if (!isValidPurchaseTime(day, autoPurchaseHour.value)) return false
        viewModelScope.launch { container.setAutoPurchaseDay(day) }
        return true
    }

    /** 시간 변경. 구매 불가 시간이면 false 반환. */
    fun setPurchaseTime(hour: Int, minute: Int): Boolean {
        if (!isValidPurchaseTime(autoPurchaseDay.value, hour)) return false
        viewModelScope.launch { container.setAutoPurchaseTime(hour, minute) }
        return true
    }

    fun setLanguage(lang: String) { viewModelScope.launch { container.setLanguage(lang) } }
    fun setBalanceAlertEnabled(v: Boolean) { viewModelScope.launch { container.setBalanceAlertEnabled(v) } }
    fun setBalanceAlertThreshold(v: Int) { viewModelScope.launch { container.setBalanceAlertThreshold(v) } }
    fun resetAll() { viewModelScope.launch { container.resetAll() } }

    // === 예치금 자동 충전(실험) — 비밀번호는 CharArray로 받아 저장 뒤 0으로 덮는다 ===

    val charge = container.charge

    fun refreshCharge() { viewModelScope.launch { container.refreshCharge() } }

    suspend fun checkChargeLink(): AppContainer.ChargeLink = container.checkChargeLink()

    suspend fun enableCharge(pin: CharArray, amount: Int) = consumePin(pin) { container.enableCharge(it, amount) }

    fun disableCharge() { viewModelScope.launch { container.disableCharge() } }

    suspend fun changeChargePin(pin: CharArray) = consumePin(pin) { container.changeChargePin(it) }

    fun setChargeAmount(amount: Int) { viewModelScope.launch { container.setChargeAmount(amount) } }

    suspend fun resumeCharge(newPin: CharArray?, reconsent: Boolean) {
        if (newPin == null) container.resumeCharge(null, reconsent) else consumePin(newPin) { container.resumeCharge(it, reconsent) }
    }

    suspend fun reconsentCharge() = container.reconsentCharge()

    suspend fun clearChargeHistory(): Boolean = container.clearChargeHistory()

    private suspend fun consumePin(pin: CharArray, save: suspend (String) -> Unit) {
        try {
            save(String(pin))
        } finally {
            pin.fill('\u0000')
        }
    }

    companion object {
        /**
         * 구매 가능 시간 (원본 `_isValidPurchaseTime`). day: 1=월 .. 7=일.
         * 토(6): 06:00~19:59, 그 외(평일/일): 06:00~23:59. (토 20:00~일 05:59 판매정지)
         */
        fun isValidPurchaseTime(day: Int, hour: Int): Boolean =
            if (day == 6) hour in 6..19 else hour >= 6
    }
}
