package com.umicorp.autolotto.charge

import android.webkit.CookieManager
import android.webkit.WebStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 충전용 WebView가 남긴 동행복권 세션 쿠키·웹 저장소를 지운다(충전이 끝날 때, 로그아웃·계정 변경·초기화 때).
 * 작업이 취소된 뒤 `finally` 에서 불려도 지우도록 취소를 무시한다.
 */
suspend fun clearChargeWebData() = withContext(NonCancellable + Dispatchers.Main) {
    runCatching {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
}
