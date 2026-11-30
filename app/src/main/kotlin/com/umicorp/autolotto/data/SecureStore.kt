package com.umicorp.autolotto.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.umicorp.autolotto.charge.Attempt
import com.umicorp.autolotto.charge.AttemptState
import com.umicorp.autolotto.charge.ChargeCodec
import com.umicorp.autolotto.charge.ChargeData
import com.umicorp.autolotto.charge.DEFAULT_CHARGE_AMOUNT
import com.umicorp.autolotto.support.newSupportKey
import java.time.LocalDate

/**
 * 보안저장 키 문자열 — Flutter `SecureStorageService`와 1:1.
 * 오타 방지용 단일 출처. 백그라운드(AlarmManager 리시버)가 raw 문자열로 읽는 키도 전부 여기서 나온다.
 */
object SecureKeys {
    const val USER_ID = "dhlottery_user_id"
    const val PASSWORD = "dhlottery_password"
    const val AUTO_ENABLED = "auto_purchase_enabled"
    const val AUTO_GAMES = "auto_games"
    const val MANUAL_NUMBERS = "manual_numbers"
    const val AUTO_PURCHASE_DAY = "auto_purchase_day"
    const val AUTO_PURCHASE_HOUR = "auto_purchase_hour"
    const val AUTO_PURCHASE_MINUTE = "auto_purchase_minute"
    const val LANGUAGE = "app_language"
    const val SHOW_PRIZE_AFTER_TAX = "show_prize_after_tax"
    const val BALANCE_ALERT_ENABLED = "balance_alert_enabled"
    const val BALANCE_ALERT_THRESHOLD = "balance_alert_threshold"
    const val BALANCE_ALERT_LAST_DATE = "balance_alert_last_date"

    /** 네이티브 전용(Flutter에 없던 키) — 자동구매 중복 결제 방지용 마지막 구매 회차. ALL(이관 목록) 미포함. */
    const val LAST_PURCHASED_ROUND = "last_purchased_round"

    /** 네이티브 전용 — 회차 가드의 계정 스코프(구매한 계정 ID). ALL(이관 목록) 미포함. */
    const val LAST_PURCHASE_OWNER = "last_purchase_owner"

    /** 네이티브 전용 — 문의 게시판 기기 키(로그 금지)와 상태 "확인 필요". ALL(이관 목록) 미포함. */
    const val SUPPORT_KEY = "support_key"
    const val SUPPORT_CHECK_NEEDED = "support_check_needed"

    /** 네이티브 전용 — 예치금 자동 충전. 비밀번호(로그 금지)·설정·기록·시도 몫. ALL(이관 목록) 미포함. */
    const val CHARGE_PIN = "charge_pin"
    const val CHARGE_ENABLED = "charge_enabled"
    const val CHARGE_AMOUNT = "charge_amount"
    const val CHARGE_CONSENT_VERSION = "charge_consent_version"
    const val CHARGE_CONSENT_AT = "charge_consent_at"
    const val CHARGE_PAUSED = "charge_paused"
    const val CHARGE_OWNER = "charge_owner"
    const val CHARGE_RECORDS = "charge_records"
    const val CHARGE_ATTEMPT_ROUND = "charge_attempt_round"
    const val CHARGE_ATTEMPT_DATE = "charge_attempt_date"
    const val CHARGE_ATTEMPT_STATE = "charge_attempt_state"
    const val CHARGE_ATTEMPT_RECORD = "charge_attempt_record"
    const val CHARGE_ATTEMPT_CONFIRM = "charge_attempt_confirm"
    const val CHARGE_ATTEMPT_OWNER = "charge_attempt_owner"

    /** 마이그레이션·일괄 처리용 전체 키 목록. */
    val ALL = listOf(
        USER_ID, PASSWORD, AUTO_ENABLED, AUTO_GAMES, MANUAL_NUMBERS,
        AUTO_PURCHASE_DAY, AUTO_PURCHASE_HOUR, AUTO_PURCHASE_MINUTE, LANGUAGE,
        BALANCE_ALERT_ENABLED, BALANCE_ALERT_THRESHOLD, BALANCE_ALERT_LAST_DATE,
    )
}

/**
 * 보안저장소 (자격증명·자동구매설정·수동번호·알림설정 영속화) — Flutter `SecureStorageService` 포트.
 *
 * 영속 진실의 출처. EncryptedSharedPreferences(Android Keystore 암호화)를 쓴다:
 * MasterKey=AES256_GCM, 키=AES256_SIV, 값=AES256_GCM.
 *
 * Flutter와 1:1 충실도 규칙:
 * - 모든 값을 **문자열**로 저장(불리언="true"/"false", 정수=10진 문자열). 원본 flutter_secure_storage가
 *   문자열만 저장했고, 백그라운드가 raw 키로 읽어 같은 방식으로 파싱하던 패턴을 그대로 유지하기 위함.
 * - 기본값/파싱 규칙도 원본 getter와 동일(미설정 시 day=7, hour=9, minute=0, threshold=5000,
 *   manual_numbers="[]", language="system" 등).
 *
 * 백그라운드 리시버도 같은 `Context`로 인스턴스를 만들어 직접 읽는다(원본의 백그라운드 isolate 직접읽기 패턴 유지).
 */
class SecureStore internal constructor(context: Context, preferences: SharedPreferences?) {
    constructor(context: Context) : this(context, null)

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences = preferences ?: retryOnce { createPrefs(PREFS_FILE) }

    init {
        migrateFromFlutterIfNeeded()
    }

    /**
     * Keystore 일시 오류 방어 — 1회 재시도(100ms) 후 재실패는 그대로 던진다(조용한 기본값 위장 금지).
     * 근거: 제보 증상이 다음 실행에서 자가복구됨 = transient. 영속 keyset 손상 복구(파일 리셋 =
     * 자격증명 파괴)는 범위 밖. 읽기·생성은 멱등이라 광범위 재시도가 무해하다.
     */
    private fun <T> retryOnce(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        Thread.sleep(100)
        block()
    }

    // MasterKey 생성도 Keystore 접근이라 재시도 경계 안에 둔다 (crosscheck R2).
    @Suppress("DEPRECATION") // security-crypto는 deprecated지만 표준·동작 (DESIGN §6). 제거 시 Tink/Keystore.
    private fun createPrefs(fileName: String): SharedPreferences = EncryptedSharedPreferences.create(
        appContext,
        fileName,
        MasterKey.Builder(appContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    /** 모든 getter의 단일 읽기 경로 — 복호화 일시 실패 1회 재시도, throw 계약 유지. */
    private fun read(key: String): String? = retryOnce { prefs.getString(key, null) }

    /**
     * 구 Flutter 앱(flutter_secure_storage, encrypted 모드)에서 1회 이관.
     *
     * flutter_secure_storage의 encrypted 모드 = 동일한 Jetpack EncryptedSharedPreferences + 기본 MasterKey +
     * AES256_SIV/AES256_GCM 스킴이고, 파일명만 "FlutterSecureStorage"로 다르다. 그래서 같은 MasterKey/스킴으로
     * 그 파일을 열면 기존 암호값을 그대로 읽을 수 있다. 같은 applicationId로 업데이트하는 기존 사용자의
     * 자격증명·자동구매설정·수동번호가 유실(→ 자동구매 조용히 중단)되지 않게 한다.
     *
     * 안전장치: 플래그로 1회만 / 구 파일 없으면 skip(신규설치) / 읽기 실패(스킴 불일치·손상)는 try-catch로 무시
     * (크래시 없이 신규 상태로 진행). EncryptedSharedPreferences는 Keystore 의존 → 계측 테스트 영역(JVM 불가).
     * 이관 시도 후에는 구 저장소 파일을 삭제한다(로그아웃 후 자격증명 잔존 방지) — 이미 이관된 기기도 잔존 파일이 있으면 정리.
     */
    private fun migrateFromFlutterIfNeeded() {
        // 프로세스 락: AppContainer와 백그라운드 Worker가 SecureStore를 동시 생성해도 1회만.
        synchronized(MIGRATION_LOCK) {
            if (prefs.contains(MIGRATION_FLAG)) {
                // 이미 이관 완료 — 잔존하는 구 파일만 정리(로그아웃·초기화가 지우지 못하는 자격증명 사본 제거).
                // exists() 게이트 없이 항상 호출: 중단된 쓰기가 남긴 .bak까지 프레임워크가 지워준다(없으면 no-op).
                deleteLegacyStore()
                return
            }
            runCatching {
                val legacyFile = java.io.File(appContext.dataDir, "shared_prefs/$FLUTTER_PREFS_FILE.xml")
                if (legacyFile.exists()) {
                    val legacy = createPrefs(FLUTTER_PREFS_FILE)
                    val editor = prefs.edit()
                    for (key in SecureKeys.ALL) {
                        if (prefs.contains(key)) continue // 네이티브에 이미 있는 값은 절대 덮어쓰지 않음(사용자 변경 보존)
                        // flutter_secure_storage는 모든 키에 고정 접두사를 붙여 저장 → 접두사 포함해 읽고, 네이티브엔 논리키로 저장.
                        runCatching { legacy.getString(FLUTTER_KEY_PREFIX + key, null) }
                            .getOrNull()?.let { editor.putString(key, it) }
                    }
                    editor.commit()
                }
            }
            // 성공/실패/구파일없음 모두 플래그 set → 1회성 보장(재시도 루프·재덮어쓰기 방지).
            prefs.edit().putBoolean(MIGRATION_FLAG, true).commit()
            // 이관 시도 후 구 저장소 삭제 — 플래그가 재읽기를 막으므로 남겨둘 가치가 없고,
            // 남겨두면 로그아웃·전체초기화(clearAll)가 지우지 못하는 자격증명 사본이 된다.
            deleteLegacyStore()
        }
    }

    /** 구 Flutter 보안저장소 삭제(파일+메모리 캐시). 실패는 무시 — 파일이 남으면 다음 앱 시작에서 재시도. */
    private fun deleteLegacyStore() {
        runCatching { appContext.deleteSharedPreferences(FLUTTER_PREFS_FILE) }
    }

    // === 계정 ===

    fun saveCredentials(userId: String, password: String) {
        // money-path: commit()으로 즉시 디스크 영속화 (원본 await write 의미 유지, 로그인 직후 강제종료에도 자격증명 보존).
        prefs.edit()
            .putString(SecureKeys.USER_ID, userId)
            .putString(SecureKeys.PASSWORD, password)
            .commit()
    }

    fun getCredentials(): Credentials = Credentials(
        userId = read(SecureKeys.USER_ID),
        password = read(SecureKeys.PASSWORD),
    )

    fun hasCredentials(): Boolean {
        val c = getCredentials()
        return c.userId != null && c.password != null
    }

    fun deleteCredentials() {
        prefs.edit()
            .remove(SecureKeys.USER_ID)
            .remove(SecureKeys.PASSWORD)
            .commit()
    }

    // === 자동 구매 설정 ===

    fun setAutoEnabled(enabled: Boolean) = putString(SecureKeys.AUTO_ENABLED, enabled.toString())

    fun getAutoEnabled(): Boolean = read(SecureKeys.AUTO_ENABLED) == "true"

    fun setAutoGames(games: Int) = putString(SecureKeys.AUTO_GAMES, games.toString())

    /** int.tryParse(val ?? '') ?? 0 와 동일. */
    fun getAutoGames(): Int = read(SecureKeys.AUTO_GAMES)?.toIntOrNull() ?: 0

    /** 수동 번호 저장 (JSON 5슬롯 문자열). */
    fun setManualNumbers(json: String) = putString(SecureKeys.MANUAL_NUMBERS, json)

    /** 게임 수 + 수동번호를 단일 commit으로 원자 저장 — 두 키 불일치 방지 (crosscheck R2). */
    fun setGamesConfig(games: Int, json: String) {
        prefs.edit()
            .putString(SecureKeys.AUTO_GAMES, games.toString())
            .putString(SecureKeys.MANUAL_NUMBERS, json)
            .commit()
    }

    /** 미설정 시 "[]" (원본 기본값). */
    fun getManualNumbers(): String = read(SecureKeys.MANUAL_NUMBERS) ?: "[]"

    // === 구매 시간 설정 ===

    /** 구매 요일 (1=월 ~ 7=일). */
    fun setAutoPurchaseDay(day: Int) = putString(SecureKeys.AUTO_PURCHASE_DAY, day.toString())

    fun getAutoPurchaseDay(): Int = read(SecureKeys.AUTO_PURCHASE_DAY)?.toIntOrNull() ?: 7

    fun setAutoPurchaseHour(hour: Int) = putString(SecureKeys.AUTO_PURCHASE_HOUR, hour.toString())

    fun getAutoPurchaseHour(): Int = read(SecureKeys.AUTO_PURCHASE_HOUR)?.toIntOrNull() ?: 9

    fun setAutoPurchaseMinute(minute: Int) = putString(SecureKeys.AUTO_PURCHASE_MINUTE, minute.toString())

    fun getAutoPurchaseMinute(): Int = read(SecureKeys.AUTO_PURCHASE_MINUTE)?.toIntOrNull() ?: 0

    // === 언어 설정 ===

    fun setLanguage(lang: String) = putString(SecureKeys.LANGUAGE, lang)

    fun getLanguage(): String = read(SecureKeys.LANGUAGE) ?: "system"

    fun setShowPrizeAfterTax(show: Boolean): Boolean {
        val key = SecureKeys.SHOW_PRIZE_AFTER_TAX
        val previous = getShowPrizeAfterTax()
        val saved = runCatching { prefs.edit().putString(key, show.toString()).commit() }.getOrDefault(false)
        if (!saved) putString(key, previous.toString())
        return saved
    }

    fun getShowPrizeAfterTax(): Boolean = read(SecureKeys.SHOW_PRIZE_AFTER_TAX) == "true"

    // === 잔액 부족 알림 ===

    fun setBalanceAlertEnabled(enabled: Boolean) = putString(SecureKeys.BALANCE_ALERT_ENABLED, enabled.toString())

    fun getBalanceAlertEnabled(): Boolean = read(SecureKeys.BALANCE_ALERT_ENABLED) == "true"

    fun setBalanceAlertThreshold(threshold: Int) = putString(SecureKeys.BALANCE_ALERT_THRESHOLD, threshold.toString())

    fun getBalanceAlertThreshold(): Int =
        read(SecureKeys.BALANCE_ALERT_THRESHOLD)?.toIntOrNull() ?: 5000

    fun setBalanceAlertLastDate(date: String) = putString(SecureKeys.BALANCE_ALERT_LAST_DATE, date)

    fun getBalanceAlertLastDate(): String? = read(SecureKeys.BALANCE_ALERT_LAST_DATE)

    // === 자동구매 멱등 가드 ===

    /** 구매 성공 직후 기록(commit) — Worker 재실행 시 같은 회차 중복 결제 방지. */
    fun setLastPurchasedRound(round: Int) = putString(SecureKeys.LAST_PURCHASED_ROUND, round.toString())

    fun getLastPurchasedRound(): Int = read(SecureKeys.LAST_PURCHASED_ROUND)?.toIntOrNull() ?: 0

    /** 구매 성공 시 회차와 함께 기록 — 다른 계정 로그인 시 가드 리셋 판정에 사용. */
    fun setLastPurchaseOwner(userId: String) = putString(SecureKeys.LAST_PURCHASE_OWNER, userId)

    fun getLastPurchaseOwner(): String? = read(SecureKeys.LAST_PURCHASE_OWNER)

    // === 문의 게시판 ===

    fun getSupportKey(): String? = read(SecureKeys.SUPPORT_KEY)

    fun getSupportCheckNeeded(): Boolean = read(SecureKeys.SUPPORT_CHECK_NEEDED) == "true"

    fun setSupportCheckNeeded(v: Boolean) = putString(SecureKeys.SUPPORT_CHECK_NEEDED, v.toString())

    /** "문의"를 누를 때: 키가 없으면 만들고 "확인 필요"를 켠다. 연속 탭에도 키는 하나. */
    @Synchronized
    fun startSupportInquiry(): String {
        val key = getSupportKey() ?: newSupportKey()
        prefs.edit()
            .putString(SecureKeys.SUPPORT_KEY, key)
            .putString(SecureKeys.SUPPORT_CHECK_NEEDED, "true")
            .commit()
        return key
    }

    // === 예치금 자동 충전 ===

    /** 충전 상태 전체(비밀번호 포함 — 로그 금지). */
    fun readCharge(): ChargeData = synchronized(CHARGE_LOCK) { readChargeUnlocked() }

    /**
     * 충전 상태 읽기-수정-쓰기의 단일 경로. 워커와 화면이 서로 다른 인스턴스를 쓰므로 동반 객체 락으로 직렬화하고,
     * 바뀐 키 전부를 한 번의 commit으로 쓴다. commit 실패는 던진다(돈 경로에서 조용한 실패 금지).
     */
    fun updateCharge(change: (ChargeData) -> ChargeData): ChargeData = synchronized(CHARGE_LOCK) {
        val next = change(readChargeUnlocked())
        val e = prefs.edit()
        fun put(key: String, value: String?) { if (value == null) e.remove(key) else e.putString(key, value) }
        put(SecureKeys.CHARGE_PIN, next.pin)
        put(SecureKeys.CHARGE_ENABLED, next.enabled.toString())
        put(SecureKeys.CHARGE_AMOUNT, next.amount.toString())
        put(SecureKeys.CHARGE_CONSENT_VERSION, next.consentVersion.toString())
        put(SecureKeys.CHARGE_CONSENT_AT, next.consentAt)
        put(SecureKeys.CHARGE_PAUSED, next.paused.toString())
        put(SecureKeys.CHARGE_OWNER, next.owner)
        put(SecureKeys.CHARGE_RECORDS, ChargeCodec.encode(next.records))
        put(SecureKeys.CHARGE_ATTEMPT_ROUND, next.attempt?.round?.toString())
        put(SecureKeys.CHARGE_ATTEMPT_DATE, next.attempt?.date?.toString())
        put(SecureKeys.CHARGE_ATTEMPT_STATE, next.attempt?.state?.name)
        put(SecureKeys.CHARGE_ATTEMPT_RECORD, next.attempt?.recordId?.toString())
        put(SecureKeys.CHARGE_ATTEMPT_CONFIRM, next.attempt?.confirmTapped?.toString())
        put(SecureKeys.CHARGE_ATTEMPT_OWNER, next.attempt?.owner)
        check(e.commit()) { "charge_commit_failed" }
        next
    }

    /** 충전 도중 매 탭 전 확인: 켜져 있고 비밀번호가 있고 같은 계정인가(비밀번호는 복호화하지 않는다). */
    fun chargeStillOn(owner: String): Boolean = synchronized(CHARGE_LOCK) {
        read(SecureKeys.CHARGE_ENABLED) == "true" && read(SecureKeys.CHARGE_OWNER) == owner && prefs.contains(SecureKeys.CHARGE_PIN)
    }

    private fun readChargeUnlocked() = ChargeData(
        pin = read(SecureKeys.CHARGE_PIN),
        enabled = read(SecureKeys.CHARGE_ENABLED) == "true",
        amount = read(SecureKeys.CHARGE_AMOUNT)?.toIntOrNull() ?: DEFAULT_CHARGE_AMOUNT,
        consentVersion = read(SecureKeys.CHARGE_CONSENT_VERSION)?.toIntOrNull() ?: 0,
        consentAt = read(SecureKeys.CHARGE_CONSENT_AT),
        paused = read(SecureKeys.CHARGE_PAUSED) == "true",
        owner = read(SecureKeys.CHARGE_OWNER),
        records = ChargeCodec.decode(read(SecureKeys.CHARGE_RECORDS)),
        attempt = readAttempt(),
    )

    private fun readAttempt(): Attempt? {
        val round = read(SecureKeys.CHARGE_ATTEMPT_ROUND)?.toIntOrNull() ?: return null
        val date = read(SecureKeys.CHARGE_ATTEMPT_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val state = read(SecureKeys.CHARGE_ATTEMPT_STATE)?.let { runCatching { AttemptState.valueOf(it) }.getOrNull() } ?: return null
        val recordId = read(SecureKeys.CHARGE_ATTEMPT_RECORD)?.toLongOrNull() ?: return null
        return Attempt(
            round, date, state, recordId,
            owner = read(SecureKeys.CHARGE_ATTEMPT_OWNER),
            confirmTapped = read(SecureKeys.CHARGE_ATTEMPT_CONFIRM) == "true",
        )
    }

    // === 전체 초기화 ===

    fun clearAll() = synchronized(CHARGE_LOCK) {
        // 마이그레이션 플래그는 유지 — 초기화 후 구 Flutter 데이터가 되살아나지 않도록.
        prefs.edit().clear().putBoolean(MIGRATION_FLAG, true).commit()
    }

    private fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).commit()
    }

    /** Flutter의 record `({String? userId, String? password})` 대응. */
    data class Credentials(val userId: String?, val password: String?)

    private companion object {
        const val PREFS_FILE = "autolotto_secure_prefs"
        const val FLUTTER_PREFS_FILE = "FlutterSecureStorage" // 구 flutter_secure_storage(encrypted) 파일명
        const val MIGRATION_FLAG = "_migrated_from_flutter"    // 1회 이관 완료 표식(설정 키 아님)

        // flutter_secure_storage가 모든 키 앞에 붙이는 고정 접두사(ELEMENT_PREFERENCES_KEY_PREFIX + "_").
        // base64("This is the prefix for a secure storage\n"). 구 데이터는 이 접두사 + 논리키로 저장돼 있다.
        const val FLUTTER_KEY_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIHNlY3VyZSBzdG9yYWdlCg_"

        // 마이그레이션 1회성 보장용 프로세스 락(동시 생성 대비).
        val MIGRATION_LOCK = Any()

        // 충전 상태 읽기-수정-쓰기 직렬화(인스턴스가 여럿이라 동반 객체 락).
        val CHARGE_LOCK = Any()
    }
}
