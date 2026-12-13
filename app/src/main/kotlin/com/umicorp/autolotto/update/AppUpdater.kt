package com.umicorp.autolotto.update

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** GitHub 릴리스에서 감지한 새 버전 정보. */
data class UpdateInfo(val versionName: String, val downloadUrl: String, val notes: String)

/**
 * 사이드로드 배포용 인앱 업데이터 (Play 자동업데이트 부재 대체).
 *
 * GitHub Releases API의 latest를 읽어 현재 versionName과 semver 비교 → 새 버전이면 APK 에셋 주소를 알린다.
 * 다운로드·설치는 브라우저가 맡는다.
 *
 * ⚠️ 릴리스 규칙: 아래 [RELEASES_API] 저장소에 태그 `v<versionName>`(예: v1.2.0)로 릴리스를 만들고
 *    빌드한 `*.apk`를 에셋으로 첨부해야 감지된다. 저장소를 바꾸려면 이 상수만 수정.
 */
object AppUpdater {

    // 릴리스 저장소: 공개 + Pages(배포 페이지)가 있는 umi-corp/autolotto. 업데이터는 비인증이라
    // 공개 저장소여야 함(비공개 autolotto-android는 releases/latest가 404). 소스는 비공개 유지, APK만 공개 배포.
    private const val RELEASES_API =
        "https://api.github.com/repos/umi-corp/autolotto/releases/latest"

    private val client = OkHttpClient()  // GitHub CDN 302 리다이렉트 자동 추종(기본값)

    /** latest 릴리스 조회 → 새 버전이면 [UpdateInfo], 아니면(또는 실패 시) null. 네트워크는 IO. */
    suspend fun check(currentVersionName: String): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string() ?: return@use null)
                val tag = json.optString("tag_name")
                if (tag.isBlank() || !isNewer(currentVersionName, tag)) return@use null
                val assetsJson = json.optJSONArray("assets") ?: return@use null
                val apks = (0 until assetsJson.length())
                    .map { assetsJson.getJSONObject(it) }
                    .map { it.optString("name") to it.optString("browser_download_url") }
                    .filter { it.first.endsWith(".apk", ignoreCase = true) && it.second.isNotBlank() }
                val url = chooseApkUrl(apks, Build.SUPPORTED_ABIS.toList()) ?: return@use null
                UpdateInfo(tag.removePrefix("v"), url, json.optString("body").trim())
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 여러 APK 에셋 중 기기 ABI에 맞는 것 우선 선택(split-per-abi 대응). 매칭 없으면 universal, 그다음 첫 apk.
     * ([apks] = (name, downloadUrl) 목록, [abis] = Build.SUPPORTED_ABIS.) (테스트 대상)
     */
    internal fun chooseApkUrl(apks: List<Pair<String, String>>, abis: List<String>): String? {
        if (apks.isEmpty()) return null
        // ABI는 우선순위 순(SUPPORTED_ABIS: 주 ABI가 먼저) — 에셋 목록 순서가 아니라 가장 선호되는 ABI부터 매칭.
        for (abi in abis) {
            apks.firstOrNull { (name, _) -> name.contains(abi, ignoreCase = true) }?.let { return it.second }
        }
        apks.firstOrNull { (name, _) -> name.contains("universal", ignoreCase = true) }?.let { return it.second }
        return apks.first().second
    }

    /** semver 비교: latest가 current보다 크면 true. `v` 접두사·`-` 접미 허용, 누락 자리는 0. (테스트 대상) */
    internal fun isNewer(current: String, latest: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split(".", "-").mapNotNull { it.toIntOrNull() }
        val c = parts(current)
        val l = parts(latest)
        if (l.isEmpty()) return false
        for (i in 0 until maxOf(c.size, l.size)) {
            val cv = c.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (lv != cv) return lv > cv
        }
        return false
    }
}
