package com.umicorp.autolotto.dhlottery

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.umicorp.autolotto.AppContainer
import com.umicorp.autolotto.data.SecureKeys
import com.umicorp.autolotto.data.SecureStore
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SessionExpiryReproTest {
    private val server = MockWebServer()
    private val expired = AtomicBoolean(false)
    private val acceptsLogin = AtomicBoolean(true)
    private val hasSavedCredentials = AtomicBoolean(true)
    private val loginPosts = AtomicInteger(0)
    private val balance = AtomicInteger(50000)
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val generator = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val key = generator.generateKeyPair().public as RSAPublicKey
        val rsa = """{"data":{"rsaModulus":"${key.modulus.toString(16)}","publicExponent":"${key.publicExponent.toString(16)}"}}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.path?.substringBefore('?')) {
                    ApiConstants.RSA_MODULUS -> MockResponse().setBody(rsa)
                    ApiConstants.LOGIN -> {
                        loginPosts.incrementAndGet()
                        if (acceptsLogin.get()) {
                            expired.set(false)
                            MockResponse().addHeader("Set-Cookie", "JSESSIONID=fresh; Path=/")
                        } else MockResponse().setResponseCode(401)
                    }
                    ApiConstants.BALANCE -> if (expired.get()) MockResponse().setResponseCode(401)
                        else MockResponse().setBody("""{"data":{"userMndp":{"crntEntrsAmt":${balance.get()}}}}""")
                    ApiConstants.PURCHASE_HISTORY -> MockResponse().setBody(
                        if (expired.get()) "<html>login</html>" else """{"data":{"list":[]}}""",
                    )
                    else -> MockResponse()
                }
        }
        server.start()
        val baseUrl = server.url("/").toString().trimEnd('/')
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(requireNotNull(System.getProperty("java.io.tmpdir")))
            override fun deleteSharedPreferences(name: String): Boolean = true
        }
        val preferences = SharedPreferences::class.java
        val credentials = mapOf(SecureKeys.USER_ID to "u", SecureKeys.PASSWORD to "p")
        val prefs = preferences.cast(Proxy.newProxyInstance(
            preferences.classLoader, arrayOf(preferences),
        ) { _, method, args ->
            when (method.name) {
                "contains" -> true
                "getString" -> credentials[args[0]].takeIf { hasSavedCredentials.get() } ?: args[1]
                else -> error(method.name)
            }
        })
        container = AppContainer(context, SecureStore(context, prefs), DhlotterySession(baseUrl, baseUrl))
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `server-side session expiry is recovered by the next ON_START autoLogin`() = runBlocking {
        assertTrue(container.autoLogin())
        assertEquals(1, loginPosts.get())
        assertEquals(50000, container.balance.value)

        expired.set(true)
        assertTrue(container.autoLogin())

        assertEquals(2, loginPosts.get())
        assertTrue(container.isLoggedIn.value)
        assertEquals(50000, container.balance.value)
        assertTrue(container.historyService.fetchRecentPurchases().isEmpty())
    }

    @Test
    fun `autoLogin refreshes balance without signing in again when the session is valid`() = runBlocking {
        assertTrue(container.autoLogin())
        assertEquals(50000, container.balance.value)

        balance.set(40000)
        assertTrue(container.autoLogin())

        assertEquals(1, loginPosts.get())
        assertEquals(40000, container.balance.value)
    }

    @Test
    fun `autoLogin clears the logged-in UI state when an expired session cannot sign in again`() = runBlocking {
        assertTrue(container.autoLogin())
        assertTrue(container.isLoggedIn.value)

        expired.set(true)
        acceptsLogin.set(false)
        assertTrue(container.autoLogin())

        assertFalse(container.isLoggedIn.value)
        assertTrue(container.autoLoginFailed.value)
    }

    @Test
    fun `autoLogin clears a confirmed expired session when credentials are unavailable`() = runBlocking {
        assertTrue(container.autoLogin())
        assertTrue(container.isLoggedIn.value)

        expired.set(true)
        hasSavedCredentials.set(false)
        assertTrue(container.autoLogin())

        assertEquals(1, loginPosts.get())
        assertFalse(container.isLoggedIn.value)
        assertFalse(container.autoLoginFailed.value)
    }
}
