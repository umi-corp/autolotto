package com.umicorp.autolotto

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.umicorp.autolotto.charge.AttemptState
import com.umicorp.autolotto.charge.CHARGE_NOTICE_VERSION
import com.umicorp.autolotto.charge.ChargeData
import com.umicorp.autolotto.charge.ChargeNotice
import com.umicorp.autolotto.charge.ChargeNotifier
import com.umicorp.autolotto.charge.ChargeSite
import com.umicorp.autolotto.charge.ChargeView
import com.umicorp.autolotto.charge.clearChargeWebData
import com.umicorp.autolotto.data.LEDGER_ZONE
import com.umicorp.autolotto.data.Ledger
import com.umicorp.autolotto.data.LedgerLock
import com.umicorp.autolotto.data.LedgerStore
import com.umicorp.autolotto.data.LedgerSync
import com.umicorp.autolotto.data.SecureStore
import com.umicorp.autolotto.dhlottery.AuthService
import com.umicorp.autolotto.dhlottery.DhlotteryException
import com.umicorp.autolotto.dhlottery.DhlotterySession
import com.umicorp.autolotto.dhlottery.HistoryService
import com.umicorp.autolotto.dhlottery.LedgerService
import com.umicorp.autolotto.dhlottery.resolveWinCounts
import com.umicorp.autolotto.dhlottery.PurchaseResult
import com.umicorp.autolotto.dhlottery.PurchaseService
import com.umicorp.autolotto.dhlottery.ResultService
import com.umicorp.autolotto.scheduler.AlarmScheduler
import com.umicorp.autolotto.scheduler.BalanceAlert
import com.umicorp.autolotto.scheduler.PurchaseLock
import com.umicorp.autolotto.support.SupportApi
import com.umicorp.autolotto.support.SupportState
import com.umicorp.autolotto.support.boardLang
import com.umicorp.autolotto.support.deviceLabel
import com.umicorp.autolotto.support.nextSupportState
import com.umicorp.autolotto.support.shouldCheckSupport
import com.umicorp.autolotto.support.supportBoardUrl
import com.umicorp.autolotto.update.AppUpdater
import com.umicorp.autolotto.update.UpdateInfo
import java.io.File
import com.umicorp.autolotto.ui.vm.HistoryViewModel
import com.umicorp.autolotto.ui.vm.HomeViewModel
import com.umicorp.autolotto.ui.vm.NumberViewModel
import com.umicorp.autolotto.ui.vm.SettingsViewModel
import com.umicorp.autolotto.util.OnceGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * 앱 스코프 컴포지션 루트 (원본 Riverpod `ProviderScope` + 전역 프로바이더 대응).
 *
 * 두 가지를 한곳에 모은다:
 *  1) **공유 서비스** — 로그인 세션을 앱 전역에서 공유하기 위한 단일 [DhlotterySession]/[AuthService]/
 *     [SecureStore]/[AlarmScheduler]. (백그라운드 Worker는 자체 세션을 쓴다 — 이미 구현됨.)
 *  2) **공유 반응형 상태** — 화면 간(홈↔설정 등) 즉시 동기화되어야 하는 값들의 단일 출처(StateFlow).
 *     원본 전역 프로바이더(isLoggedIn/balance/autoEnabled/...)와 1:1.
 *
 * 중앙 설계 사실(이중 상태): 설정 변경은 **StateFlow(UI 반응) + SecureStore(영속) 양쪽**에 써야 한다.
 * 백그라운드 알람 콜백은 위젯/플로우 접근 없이 SecureStore를 raw 키로 직접 읽으므로, 백그라운드가
 * 필요로 하는 값은 반드시 SecureStore에도 영속해야 한다. 그 양방향 쓰기를 이 클래스의 setter들이 일원화한다.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    // === 공유 서비스 ===
    val store = SecureStore(appContext)
    val session = DhlotterySession()
    val auth = AuthService(session)
    val scheduler = AlarmScheduler(appContext)
    val resultService = ResultService()            // 로그인 불필요 — 자체 세션
    val historyService = HistoryService(session)   // 로그인된 공유 세션 차용
    val ledgerStore = LedgerStore(File(appContext.filesDir, "ledger"), "645")

    // === 공유 반응형 상태 (원본 전역 프로바이더와 1:1) ===
    private val _isLoggedIn = MutableStateFlow(false)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()

    /** null = 아직 모름(미로그인·조회 실패). 실패를 0으로 위장하면 허위 "잔액 부족" 알림이 나간다. */
    private val _balance = MutableStateFlow<Int?>(null)
    val balance: StateFlow<Int?> = _balance.asStateFlow()

    private val _autoEnabled = MutableStateFlow(false)
    val autoEnabled: StateFlow<Boolean> = _autoEnabled.asStateFlow()

    private val _autoGames = MutableStateFlow(0)
    val autoGames: StateFlow<Int> = _autoGames.asStateFlow()

    private val _autoPurchaseDay = MutableStateFlow(7)     // 기본 일요일 (SecureStore 기본값과 동일)
    val autoPurchaseDay: StateFlow<Int> = _autoPurchaseDay.asStateFlow()

    private val _autoPurchaseHour = MutableStateFlow(9)
    val autoPurchaseHour: StateFlow<Int> = _autoPurchaseHour.asStateFlow()

    private val _autoPurchaseMinute = MutableStateFlow(0)
    val autoPurchaseMinute: StateFlow<Int> = _autoPurchaseMinute.asStateFlow()

    private val _balanceAlertEnabled = MutableStateFlow(false)
    val balanceAlertEnabled: StateFlow<Boolean> = _balanceAlertEnabled.asStateFlow()

    private val _balanceAlertThreshold = MutableStateFlow(5000)
    val balanceAlertThreshold: StateFlow<Int> = _balanceAlertThreshold.asStateFlow()

    private val _language = MutableStateFlow("system")     // "system"/"ko"/"en"/"ja"
    val language: StateFlow<String> = _language.asStateFlow()

    private val _showPrizeAfterTax = MutableStateFlow(false)
    val showPrizeAfterTax: StateFlow<Boolean> = _showPrizeAfterTax.asStateFlow()
    private val prizeTaxMutex = Mutex()

    private val _loggedInUserId = MutableStateFlow<String?>(null)
    val loggedInUserId: StateFlow<String?> = _loggedInUserId.asStateFlow()

    /** 예치금 자동 충전 상태(비밀번호 제외). 워커가 백그라운드에서 바꿀 수 있어 [refreshCharge]로 다시 읽는다. */
    private val _charge = MutableStateFlow(ChargeView.EMPTY)
    val charge: StateFlow<ChargeView> = _charge.asStateFlow()

    /** 마지막 구매 회차(멱등 가드) — 즉시 구매 CTA 모드(첫/추가) 분기의 단일 출처. */
    private val _lastPurchasedRound = MutableStateFlow(0)
    val lastPurchasedRound: StateFlow<Int> = _lastPurchasedRound.asStateFlow()

    // === 인앱 업데이트 (사이드로드 배포) ===
    private val _updateInfo = MutableStateFlow<UpdateInfo?>(null)
    val updateInfo: StateFlow<UpdateInfo?> = _updateInfo.asStateFlow()

    private val _updateProgress = MutableStateFlow<Float?>(null)  // null=대기, 0..1=다운로드 중
    val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()

    // === 프로세스 스코프 하이드레이션 (crosscheck: rememberSaveable 복원으로 스플래시가
    //     스킵돼도 AppRoot가 재호출 — 성공 1회, 실패는 재시도 가능해야 한다) ===

    private val hydrationGate = OnceGate()

    private val _hydrationFailed = MutableStateFlow(false)
    val hydrationFailed: StateFlow<Boolean> = _hydrationFailed.asStateFlow()

    /** 설정 하이드레이션 1회 보장. 실패는 [hydrationFailed]로 노출(다음 호출이 재시도). 던지지 않는다. */
    suspend fun ensureHydrated() {
        try {
            hydrationGate.run { loadSettings() }
            _hydrationFailed.value = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _hydrationFailed.value = true
        }
    }

    /** SecureStore → 플로우. 네트워크 없음. 전 키를 먼저 읽고 일괄 반영(부분 하이드레이션 방지). */
    private suspend fun loadSettings() = withContext(Dispatchers.IO) {
        val autoEnabled = store.getAutoEnabled()
        val autoGames = store.getAutoGames()
        val day = store.getAutoPurchaseDay()
        val hour = store.getAutoPurchaseHour()
        val minute = store.getAutoPurchaseMinute()
        val alertEnabled = store.getBalanceAlertEnabled()
        val alertThreshold = store.getBalanceAlertThreshold()
        val language = store.getLanguage()
        val showPrizeAfterTax = store.getShowPrizeAfterTax()
        val userId = store.getCredentials().userId
        val lastRound = store.getLastPurchasedRound()

        _autoEnabled.value = autoEnabled
        _autoGames.value = autoGames
        _autoPurchaseDay.value = day
        _autoPurchaseHour.value = hour
        _autoPurchaseMinute.value = minute
        _balanceAlertEnabled.value = alertEnabled
        _balanceAlertThreshold.value = alertThreshold
        _language.value = language
        _showPrizeAfterTax.value = showPrizeAfterTax
        _loggedInUserId.value = userId
        _lastPurchasedRound.value = lastRound
        recoverStaleCharge()
        _charge.value = store.readCharge().view()
        // 앱 실행마다 알람 재무장(자동구매 활성 시). 업데이트·강제종료·OEM 정리로 소실된 알람 복구 — 멱등.
        // 별도 runCatching: 알람 재무장 실패가 설정 하이드레이션 실패로 위장하지 않게.
        runCatching { scheduler.rescheduleAll() }
    }

    /** GitHub 릴리스에서 새 버전 확인 → updateInfo 세팅(없으면 null). AppShell 진입 시 호출. */
    suspend fun checkForUpdate() {
        _updateInfo.value = AppUpdater.check(BuildConfig.VERSION_NAME)
    }

    fun dismissUpdate() { _updateInfo.value = null }

    /** 감지된 업데이트 APK 다운로드 → 성공 시 File. 진행률은 [updateProgress]. */
    suspend fun downloadUpdate(context: Context): File? {
        val info = _updateInfo.value ?: return null
        _updateProgress.value = 0f
        val file = AppUpdater.download(context, info.downloadUrl) { p -> _updateProgress.value = p }
        _updateProgress.value = null
        return file
    }

    // === 문의 게시판 (docs/DESIGN-support-board.md) ===

    private val supportApi = SupportApi()

    private val _supportDot = MutableStateFlow(false)
    val supportDot: StateFlow<Boolean> = _supportDot.asStateFlow()

    /** 진행 중 확인의 옛 응답이 탭 뒤 "확인 필요"를 끄지 않게 하는 탭 세대. */
    @Volatile
    private var supportTaps = 0

    /** "문의" 탭: 키 준비·"확인 필요" 켜기 → 게시판 주소. 저장소 오류는 throw. */
    suspend fun prepareSupportBoard(): String = withContext(Dispatchers.IO) {
        val key = store.startSupportInquiry()
        supportTaps++
        supportBoardUrl(
            lang = boardLang(_language.value, Locale.getDefault().language),
            appVersion = BuildConfig.VERSION_NAME,
            device = deviceLabel(Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE),
            key = key,
        )
    }

    /** ON_START(앱 시작·게시판 복귀)마다 호출. 취소 외에는 던지지 않는다. */
    suspend fun checkSupport() {
        val taps = supportTaps
        try {
            val (key, needed) = withContext(Dispatchers.IO) { store.getSupportKey() to store.getSupportCheckNeeded() }
            if (key == null || !shouldCheckSupport(key, needed)) return
            val status = supportApi.status(key)
            if (taps != supportTaps) return
            val next = nextSupportState(SupportState(_supportDot.value, needed), status)
            _supportDot.value = next.dot
            if (next.checkNeeded != needed) withContext(Dispatchers.IO) { store.setSupportCheckNeeded(next.checkNeeded) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 저장소 일시 오류 — 아무것도 바꾸지 않는다.
        }
    }

    // === 자동 로그인 (crosscheck: 공유 세션의 모든 auth.login/logout은 loginMutex로 직렬화.
    //     락 순서 규칙: PurchaseLock 안에서 loginMutex 획득은 허용, 역방향 중첩 금지.
    //     loginMutex는 로그인/로그아웃만 직렬화 — 세션 IO 전체가 아님) ===

    private val loginMutex = Mutex()

    private val _autoLoginFailed = MutableStateFlow(false)
    val autoLoginFailed: StateFlow<Boolean> = _autoLoginFailed.asStateFlow()

    /** 자동 재시도 가능 여부 — 자격증명 거절(INVALID_CREDENTIALS)은 재시도해도 소용없다. */
    @Volatile
    var autoLoginRetryable = false
        private set

    /**
     * 저장된 자격증명으로 자동 로그인 + 잔액 + 잔액부족 체크. single-flight(tryLock) —
     * 진행 중이면 no-op. 실패는 [autoLoginFailed]로 노출(과거의 조용한 무시 대체). 던지지 않는다.
     * @return true = 이 호출이 실제 수행됨(락 획득). false = 다른 로그인이 진행 중이라 스킵 —
     *         호출자가 자기 호출의 실패 여부로 재시도를 판단할 때 선점 상태를 오독하지 않게 한다.
     */
    suspend fun autoLogin(): Boolean = withContext(Dispatchers.IO) {
        if (!loginMutex.tryLock()) return@withContext false   // 이미 로그인 진행 중
        try {
            if (auth.isLoggedIn) {
                // 로그인은 성공했는데 publish 코루틴이 취소된 분기(회전 등) — UI 상태만 동기화.
                if (!_isLoggedIn.value) {
                    _isLoggedIn.value = true
                    runCatching { _loggedInUserId.value = store.getCredentials().userId }
                }
                _autoLoginFailed.value = false
                return@withContext true
            }
            val cred = try {
                store.getCredentials()
            } catch (e: Exception) {
                _autoLoginFailed.value = true
                autoLoginRetryable = true
                return@withContext true
            }
            val id = cred.userId ?: return@withContext true   // 자격증명 없음 — 실패 아님
            val pw = cred.password ?: return@withContext true
            try {
                auth.login(id, pw)
                _isLoggedIn.value = true
                _loggedInUserId.value = id
                _autoLoginFailed.value = false
                // 조회 실패(null)면 잔액을 갱신하지도, 부족 알림을 쏘지도 않는다 — 아래 refreshBalance와 동일 규칙.
                auth.getBalance()?.let { b ->
                    _balance.value = b
                    BalanceAlert.checkAndNotify(appContext, b, _balanceAlertEnabled.value, _balanceAlertThreshold.value)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _autoLoginFailed.value = true
                autoLoginRetryable = (e as? DhlotteryException)?.message != "INVALID_CREDENTIALS"
            }
            true
        } finally {
            loginMutex.unlock()
        }
    }

    // === 계정 ===

    /**
     * 수동 로그인(설정 화면). 실패 시 throw(INVALID_CREDENTIALS 등) — 호출자가 매핑. 잔액알림은 안 함(원본과 동일).
     * @return true = 다른 계정이라 이전 계정의 자동 충전 비밀번호·기록을 지웠고 안내(SN7)가 필요하다.
     */
    suspend fun login(id: String, pw: String): Boolean {
        loginMutex.withLock { auth.login(id, pw) }  // 락 해제 후 PurchaseLock — 중첩 금지(락 순서 규칙)
        // 로컬 계정 전환 커밋은 구매 임계구역과 직렬화(PurchaseLock) — 워커 구매·충전과 경합 방지.
        // 회차 가드·충전 데이터는 계정의 기록 — 다른 계정 로그인 시 무효화(같은 계정 재로그인은 보존).
        val chargeWiped = PurchaseLock.mutex.withLock {
            store.saveCredentials(id, pw)
            val owner = store.getLastPurchaseOwner()
            if (owner != null && owner != id) {
                store.setLastPurchasedRound(0)
                _lastPurchasedRound.value = 0
            }
            val charge = store.readCharge()
            if (charge.owner != null && charge.owner != id) {
                store.updateCharge { it.wipeAccount() }
                charge
            } else {
                null
            }
        }
        if (chargeWiped != null) clearChargeWebData()
        _charge.value = store.readCharge().view()
        _isLoggedIn.value = true
        _loggedInUserId.value = id
        _autoLoginFailed.value = false
        auth.getBalance()?.let { _balance.value = it }
        return chargeWiped?.noticeOnWipe == true
    }

    /** @return true = 자동 충전이 켜져 있었거나 기록이 있어 지웠고 안내(SN6)가 필요하다. */
    suspend fun logout(): Boolean = withContext(Dispatchers.IO) {
        // 진행 중 autoLogin과 직렬화 — 로그아웃 직후 백그라운드 재로그인으로 상태가 되살아나는 것 방지.
        loginMutex.withLock { auth.logout() }
        // 충전 비밀번호는 즉시 지운다(진행 중 충전은 다음 탭 전에 멈춘다). 나머지는 충전·구매가 끝난 뒤 지운다.
        val charge = store.readCharge()
        if (charge.pin != null) store.updateCharge { it.disable() }
        PurchaseLock.mutex.withLock {
            store.deleteCredentials()
            store.updateCharge { it.wipeAccount() }
        }
        if (charge.everUsed) clearChargeWebData()
        _charge.value = store.readCharge().view()
        // 자격증명 없는 자동구매는 매주 조용히 무동작(+다른 계정 재로그인 시 이전 설정으로 재개 위험)
        // → 로그아웃과 함께 해제·알람 취소. 비로그인 상태에선 스위치가 잠겨 사용자가 끌 수도 없다.
        if (_autoEnabled.value) setAutoEnabled(false)
        _isLoggedIn.value = false
        _balance.value = null
        _loggedInUserId.value = null
        _autoLoginFailed.value = false  // 자격증명 없음 = 실패 상태 아님(amber 해제)
        charge.noticeOnWipe
    }

    /**
     * 잔액 재조회 + 잔액부족 체크(원본 home/_refreshBalance).
     * 조회 실패(null)는 마지막 성공값을 유지하고 알림도 보내지 않는다 — 서버가 느린 것을
     * "예치금 0원"으로 통보하면 그날 중복방지 잠금이 걸려 진짜 부족 알림까지 막힌다.
     */
    suspend fun refreshBalance() {
        val b = auth.getBalance() ?: return
        _balance.value = b
        BalanceAlert.checkAndNotify(appContext, b, _balanceAlertEnabled.value, _balanceAlertThreshold.value)
    }

    /** 워커가 백그라운드에서 회차를 갱신했을 수 있어 즉시 구매 CTA 탭 때 재읽기. */
    suspend fun refreshLastPurchasedRound() = withContext(Dispatchers.IO) {
        _lastPurchasedRound.value = store.getLastPurchasedRound()
    }

    // === 즉시 구매 (번호 탭 CTA — 스펙 docs/DESIGN-instant-purchase.md) ===

    /** 구매 요청 후 결과를 확인 못 한 실패(네트워크·타임아웃) — 재시도 유도 금지 신호. */
    class PurchaseResultUnknownException(cause: Throwable) : Exception(cause)

    /** 확정 다이얼로그가 표시한 회차와 실제 회차가 달라 구매 없이 중단한 경우. */
    class RoundChangedException : Exception()

    /** Mutex 획득 시점에 판매시간이 종료되어 구매 없이 중단한 경우(락 대기 중 경계 통과). */
    class SaleClosedException : Exception()

    /**
     * 즉시 구매. [expectedRound]는 확정 다이얼로그가 표시한 회차 — Mutex 안에서 현재 회차와
     * 대조해 다르면 [RoundChangedException](구매 요청 없음, 표시≠결제 방지). [extra]=false
     * (첫 구매: 저장 슬롯)는 회차 가드 재판정 후 이미 구매된 회차면 null(= "방금 구매됨"),
     * [extra]=true(추가: 자동 N게임)는 가드로 막지 않는다(서버 주간한도가 방어선). 세션 만료
     * 대비 매번 재로그인(워커 패턴). 성공 응답 관측 즉시 성공 확정 — 회차+계정 기록 실패가
     * 성공 결과를 가리면 재시도를 오유도하므로 runCatching. 잔액 갱신은 락 밖(실패 무시).
     */
    suspend fun instantPurchase(
        extra: Boolean,
        expectedRound: Int,
        autoGames: Int,
        manualNumbers: List<List<Int>>,
    ): PurchaseResult? {
        val result = PurchaseLock.mutex.withLock {
            // 락 대기 중 판매 마감·회차 경계를 넘었을 수 있어 게이트 전부를 락 안에서 재평가.
            val now = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))
            val saleOpen = SettingsViewModel.isValidPurchaseTime(now.dayOfWeek.value, now.hour)
            val round = PurchaseService.getCurrentRound()
            val recorded = store.getLastPurchasedRound()
            _lastPurchasedRound.value = recorded
            when (purchaseGate(extra, recorded, round, expectedRound, saleOpen)) {
                PurchaseGate.SALE_CLOSED -> throw SaleClosedException()
                PurchaseGate.ROUND_CHANGED -> throw RoundChangedException()
                PurchaseGate.ALREADY_PURCHASED -> return@withLock null  // 워커 선점 — 이미 구매됨
                PurchaseGate.PROCEED -> Unit
            }

            val cred = store.getCredentials()
            val id = requireNotNull(cred.userId) { "로그인이 필요합니다." }
            val pw = requireNotNull(cred.password) { "로그인이 필요합니다." }
            loginMutex.withLock { auth.login(id, pw) }  // PurchaseLock ⊃ loginMutex — 허용 방향
            _isLoggedIn.value = true

            val r = try {
                PurchaseService(auth, session).purchase(autoGames = autoGames, manualNumbers = manualNumbers)
            } catch (e: DhlotteryException) {
                throw e                                             // 서버 확정 거절 — 메시지 그대로
            } catch (e: Exception) {
                throw PurchaseResultUnknownException(e)             // 요청 후 결과 불명
            }
            // 성공 확정 — 로컬 기록 실패가 성공 결과를 가리면 안 됨(재시도 오유도 방지).
            runCatching {
                store.setLastPurchasedRound(r.round)
                store.setLastPurchaseOwner(id)
            }
            _lastPurchasedRound.value = r.round
            r
        } ?: return null
        runCatching { refreshBalance() }                            // 락 밖 — 실패해도 성공 표시 유지
        return result
    }

    // === 자동구매 설정 (write-through: 플로우 + SecureStore + 알람) ===

    suspend fun setAutoEnabled(v: Boolean) = withContext(Dispatchers.IO) {
        _autoEnabled.value = v
        store.setAutoEnabled(v)
        if (v) {
            scheduler.scheduleAutoPurchase()
            scheduler.scheduleCheckResult()
        } else {
            scheduler.cancelAll()
        }
    }

    suspend fun setAutoGames(n: Int) = withContext(Dispatchers.IO) {
        _autoGames.value = n
        store.setAutoGames(n)
    }

    suspend fun setAutoPurchaseDay(day: Int) = withContext(Dispatchers.IO) {
        _autoPurchaseDay.value = day
        store.setAutoPurchaseDay(day)            // 스토어 먼저 — 스케줄러가 스토어를 다시 읽는다
        if (_autoEnabled.value) scheduler.scheduleAutoPurchase()
    }

    suspend fun setAutoPurchaseTime(hour: Int, minute: Int) = withContext(Dispatchers.IO) {
        _autoPurchaseHour.value = hour
        _autoPurchaseMinute.value = minute
        store.setAutoPurchaseHour(hour)
        store.setAutoPurchaseMinute(minute)
        if (_autoEnabled.value) scheduler.scheduleAutoPurchase()
    }

    suspend fun setLanguage(lang: String) = withContext(Dispatchers.IO) {
        _language.value = lang
        store.setLanguage(lang)
    }

    suspend fun setShowPrizeAfterTax(show: Boolean) = withContext(Dispatchers.IO) {
        prizeTaxMutex.withLock {
            if (runCatching { store.setShowPrizeAfterTax(show) }.getOrDefault(false)) {
                _showPrizeAfterTax.value = show
            }
        }
    }

    suspend fun setBalanceAlertEnabled(v: Boolean) = withContext(Dispatchers.IO) {
        _balanceAlertEnabled.value = v
        store.setBalanceAlertEnabled(v)
    }

    suspend fun setBalanceAlertThreshold(v: Int) = withContext(Dispatchers.IO) {
        _balanceAlertThreshold.value = v
        store.setBalanceAlertThreshold(v)
    }

    // === 수동 번호 (manual_numbers: 5슬롯 JSON, 백그라운드 구매 잡과 공유 포맷) ===

    /**
     * SecureStore의 manual_numbers → 5슬롯 리스트(null=미설정 / emptyList=자동 / [nums]=수동).
     * 저장소 읽기·파싱 실패는 **null 반환** — 빈 5슬롯과 구분해 UI가 "초기화된 것처럼" 위장하지
     * 않게 한다(crosscheck: 조용한 빈 값이 번호 초기화 오인·덮어쓰기 유실의 원인).
     */
    suspend fun loadManualGames(): List<List<Int>?>? = withContext(Dispatchers.IO) {
        runCatching { parseManualGames(store.getManualNumbers()) }.getOrNull()
    }

    /** 5슬롯 → JSON 저장 + 게임 수(=설정된 슬롯 수) 반영 — 두 키 단일 commit(불일치 방지). */
    suspend fun saveManualGames(games: List<List<Int>?>) = withContext(Dispatchers.IO) {
        val count = games.count { it != null }
        _autoGames.value = count
        val arr = JSONArray()
        for (g in games) {
            when {
                g == null -> arr.put(JSONObject.NULL)
                g.isEmpty() -> arr.put(JSONArray())
                else -> arr.put(JSONArray(g))
            }
        }
        store.setGamesConfig(count, arr.toString())
    }

    /** 누적 요약 원장 동기화(+프리필). 연결 실패는 IOException. */
    suspend fun syncLedger(userId: String, onProgress: (Ledger) -> Unit): Ledger = withContext(Dispatchers.IO) {
        val service = LedgerService(session)
        LedgerSync(ledgerStore, { OffsetDateTime.now(LEDGER_ZONE) }, resolve = { resolveWinCounts(it, service) })
            .run(userId, service, onProgress)
    }

    // === 데이터 초기화 (원본 설정 화면 `_showResetDialog`) ===
    suspend fun resetAll() = withContext(Dispatchers.IO) {
        val chargeUsed = store.readCharge().everUsed
        // 충전 도중 표식이 지워지지 않게 구매·충전 임계구역 밖에서만 지운다.
        PurchaseLock.mutex.withLock {
            prizeTaxMutex.withLock {
                store.clearAll()
                _showPrizeAfterTax.value = false
            }
        }
        if (chargeUsed) clearChargeWebData()
        _charge.value = ChargeView.EMPTY
        LedgerLock.mutex.withLock { ledgerStore.clearAll() }
        loginMutex.withLock { auth.logout() }
        scheduler.cancelAll()  // 삭제된 설정을 참조하는 알람 제거 (원본 대비 의도된 보강)
        _isLoggedIn.value = false
        _balance.value = null
        _autoEnabled.value = false
        _autoGames.value = 0
        _autoPurchaseDay.value = 7
        _autoPurchaseHour.value = 9
        _autoPurchaseMinute.value = 0
        _balanceAlertEnabled.value = false
        _balanceAlertThreshold.value = 5000
        _loggedInUserId.value = null
        _supportDot.value = false  // clearAll이 기기 키·"확인 필요"도 지운다
    }

    // === 예치금 자동 충전 (SPEC 2026-11-30, 실험) ===

    /** 화면 진입·포그라운드 복귀 때 워커가 바꾼 충전 상태를 다시 읽는다. */
    suspend fun refreshCharge() = withContext(Dispatchers.IO) {
        runCatching { _charge.value = store.readCharge().view() }
    }

    /**
     * 앞선 충전이 결과를 쓰기 전에 프로세스가 끝났으면 미확인·정지로 바꾸고 알린다. 충전은 PurchaseLock 안에서만
     * 돌므로, 락을 바로 얻으면 진행 중인 충전이 없다는 뜻이다(워커도 락 안에서 같은 복구를 한다).
     */
    private fun recoverStaleCharge() {
        if (!PurchaseLock.mutex.tryLock()) return
        try {
            if (store.readCharge().attempt?.state != AttemptState.IN_PROGRESS) return
            val recovered = store.updateCharge { it.recoverStaleAttempt() }
            val record = recovered.records.firstOrNull { it.id == recovered.attempt?.recordId } ?: return
            ChargeNotifier.show(appContext, store.getLanguage(), ChargeNotice.Unconfirmed(record.round, record))
        } catch (_: Exception) {
            // 저장소 일시 오류 — 다음 실행(워커·앱 시작)이 다시 복구한다.
        } finally {
            PurchaseLock.mutex.unlock()
        }
    }

    sealed interface ChargeLink {
        data class Linked(val maintenance: Boolean) : ChargeLink
        data object NotLinked : ChargeLink
        data object Failed : ChargeLink
    }

    /** 켜기 시트 단계 0: 케이뱅크 간편충전 연결 확인(읽기만, 돈 안 움직임). */
    suspend fun checkChargeLink(): ChargeLink = withContext(Dispatchers.IO) {
        try {
            val info = ChargeSite(session).easyChargeInfo()
            when {
                !info.linked -> ChargeLink.NotLinked
                else -> ChargeLink.Linked(maintenance = info.maintenance || !info.usable)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ChargeLink.Failed
        }
    }

    /** 켜기 흐름의 마지막 단계: 비밀번호·금액·동의 일시·고지 판을 한꺼번에 저장한다(AC1, DESIGN 결정 3). */
    suspend fun enableCharge(pin: String, amount: Int) = withContext(Dispatchers.IO) {
        val owner = requireNotNull(_loggedInUserId.value ?: store.getCredentials().userId) { "로그인이 필요합니다." }
        updateCharge { it.enable(pin, amount, CHARGE_NOTICE_VERSION, nowIso(), owner) }
    }

    /** 끄기: 확인 없이 바로 비밀번호를 지운다. 기록은 남는다(F6·F11). */
    suspend fun disableCharge() = withContext(Dispatchers.IO) { updateCharge { it.disable() } }

    suspend fun changeChargePin(pin: String) = withContext(Dispatchers.IO) { updateCharge { it.changePin(pin) } }

    suspend fun setChargeAmount(amount: Int) = withContext(Dispatchers.IO) { updateCharge { it.changeAmount(amount) } }

    /** 정지에서 다시 켜기. [reconsent]는 고지 판이 바뀐 뒤 바뀐 고지를 본 경우. */
    suspend fun resumeCharge(newPin: String?, reconsent: Boolean) = withContext(Dispatchers.IO) {
        updateCharge { d -> d.resume(newPin).let { if (reconsent) it.reconsent(CHARGE_NOTICE_VERSION, nowIso()) else it } }
    }

    suspend fun reconsentCharge() = withContext(Dispatchers.IO) {
        updateCharge { it.reconsent(CHARGE_NOTICE_VERSION, nowIso()) }
    }

    /** @return false = 정지 중이거나 충전 진행 중이라 지우지 않았다. */
    suspend fun clearChargeHistory(): Boolean = withContext(Dispatchers.IO) {
        var cleared = false
        updateCharge { d -> d.clearHistory()?.also { cleared = true } ?: d }
        cleared
    }

    private fun updateCharge(change: (ChargeData) -> ChargeData) {
        _charge.value = store.updateCharge(change).view()
    }

    private fun nowIso(): String = OffsetDateTime.now(ZoneId.of("Asia/Seoul")).toString()

    /** 화면별 ViewModel 팩토리(컴포지션 루트가 컨테이너 주입). */
    val viewModelFactory: ViewModelProvider.Factory = viewModelFactory {
        initializer { HomeViewModel(this@AppContainer) }
        initializer { NumberViewModel(this@AppContainer) }
        initializer { HistoryViewModel(this@AppContainer) }
        initializer { SettingsViewModel(this@AppContainer) }
    }
}

/**
 * Application 서브클래스 — 프로세스 1개당 [AppContainer] 1개(applicationContext 기반).
 * 매니페스트 `android:name=".AutoLottoApplication"`로 등록.
 */
class AutoLottoApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Compose/Activity에서 앱 스코프 컨테이너 접근. */
val Context.appContainer: AppContainer
    get() = (applicationContext as AutoLottoApplication).container

/** 5슬롯(null=미설정 / 빈=자동 / 6수=수동) → (자동 게임 수, 수동 번호 목록). 첫 구매 변환. */
fun splitSlots(slots: List<List<Int>?>): Pair<Int, List<List<Int>>> =
    slots.count { it?.isEmpty() == true } to slots.filterNotNull().filter { it.isNotEmpty() }

/** manual_numbers JSON → 5슬롯(순수). malformed JSON은 throw — 호출부가 읽기 실패로 처리. */
fun parseManualGames(json: String): List<List<Int>?> {
    val out = MutableList<List<Int>?>(5) { null }
    val arr = JSONArray(json)
    for (i in 0 until minOf(arr.length(), 5)) {
        if (arr.isNull(i)) continue
        val g = arr.optJSONArray(i) ?: continue
        out[i] = if (g.length() == 0) emptyList() else (0 until g.length()).map { g.getInt(it) }
    }
    return out
}

/** 즉시구매 CTA 탭의 슬롯 판정(순수) — null=저장소 읽기 실패는 설정 유도와 반드시 구분. */
enum class TapSlotsOutcome { STORE_ERROR, NEEDS_SETUP, PROCEED }

fun tapSlotsOutcome(slots: List<List<Int>?>?): TapSlotsOutcome = when {
    slots == null -> TapSlotsOutcome.STORE_ERROR
    splitSlots(slots).let { (auto, manual) -> auto + manual.size } == 0 -> TapSlotsOutcome.NEEDS_SETUP
    else -> TapSlotsOutcome.PROCEED
}

/** Mutex 내 구매 게이트(순수) — 판매 종료·회차 변경은 모드 공통 중단, 회차 가드는 첫 구매에만. */
enum class PurchaseGate { PROCEED, ALREADY_PURCHASED, ROUND_CHANGED, SALE_CLOSED }

fun purchaseGate(extra: Boolean, recordedRound: Int, currentRound: Int, expectedRound: Int, saleOpen: Boolean): PurchaseGate = when {
    !saleOpen -> PurchaseGate.SALE_CLOSED
    currentRound != expectedRound -> PurchaseGate.ROUND_CHANGED
    !extra && recordedRound >= currentRound -> PurchaseGate.ALREADY_PURCHASED
    else -> PurchaseGate.PROCEED
}
