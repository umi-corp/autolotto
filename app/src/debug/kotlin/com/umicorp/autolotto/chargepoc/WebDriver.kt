package com.umicorp.autolotto.chargepoc

import android.graphics.Bitmap
import android.util.Log
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONArray

/** WebView 를 코루틴으로 다루는 얇은 껍데기: 페이지 로드 대기, JS 평가, 알림창 기록. */
class WebDriver(private val web: WebView) {

    private var pageDone: CompletableDeferred<String>? = null

    /** 사이트가 띄운 alert/confirm 문구(최근 것이 끝). confirm 은 [acceptConfirm] 일 때만 수락한다. */
    val dialogs = mutableListOf<String>()
    var acceptConfirm = false

    val client = object : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            Log.i(ChargePocActivity.TAG, "page start ${url.substringBefore('?')}")
        }

        override fun onPageFinished(view: WebView, url: String) {
            Log.i(ChargePocActivity.TAG, "page done ${url.substringBefore('?')}")
            pageDone?.complete(url)
        }
    }

    val chromeClient = object : WebChromeClient() {
        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
            record("alert", message)
            result.confirm()
            return true
        }

        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
            record("confirm(accept=$acceptConfirm)", message)
            if (acceptConfirm) result.confirm() else result.cancel()
            return true
        }
    }

    private fun record(kind: String, message: String) {
        dialogs += message
        Log.i(ChargePocActivity.TAG, "$kind: ${message.replace('\n', ' ')}")
    }

    fun currentUrl(): String = web.url.orEmpty()

    suspend fun load(url: String, timeoutMs: Long = 20_000) {
        val done = CompletableDeferred<String>().also { pageDone = it }
        web.loadUrl(url)
        withTimeout(timeoutMs) { done.await() }
        delay(500)
    }

    /** JS 를 평가해 결과(JSON 문자열)를 돌려준다. 자격증명이 든 스크립트는 logResult=false. */
    suspend fun eval(script: String, logResult: Boolean = true): String {
        val out = CompletableDeferred<String>()
        web.evaluateJavascript(script) { out.complete(it ?: "null") }
        val result = withTimeout(10_000) { out.await() }
        if (logResult) Log.i(ChargePocActivity.TAG, "eval -> ${result.take(300)}")
        return result
    }

    /** cond(JS boolean 식)가 참이 될 때까지 폴링. */
    suspend fun waitFor(cond: String, timeoutMs: Long = 10_000, stepMs: Long = 150): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (eval("(function(){try{return !!($cond)}catch(e){return false}})()", logResult = false) == "true") return true
            delay(stepMs)
        }
        return false
    }

    companion object {
        /** evaluateJavascript 가 돌려준 JSON 문자열 값을 Kotlin 문자열로 푼다. */
        fun unquote(json: String): String =
            if (json == "null") "" else JSONArray("[$json]").getString(0)
    }
}
