package com.umicorp.autolotto.charge

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.umicorp.autolotto.data.SecureStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.LocalDate

class ChargeStoreTest {

    private val disk = HashMap<String, Any?>().apply { put("_migrated_from_flutter", true) }

    private fun open() = SecureStore(
        object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun deleteSharedPreferences(name: String): Boolean = true
        },
        mapPreferences(disk),
    )

    @Test
    fun `every charge field survives a reopen`() {
        val day = LocalDate.of(2026, 12, 6)
        open().updateCharge {
            it.enable("135790", 20_000, 1, "2026-12-01T10:00+09:00", "umi")
                .beginAttempt(id = 9, at = 99L, round = 1251, date = day, before = 3_000)
                .markDelayConfirm()!!
                .finishAttempt(ChargeResult.FAILED, ChargeReason.R18, after = 3_000, siteMessage = "잔액 부족 \"케이뱅크\"", siteCode = "result=FAIL")
        }

        val read = open().readCharge()

        assertEquals("135790", read.pin)
        assertEquals(20_000, read.amount)
        assertEquals("umi", read.owner)
        assertTrue(read.paused)
        assertEquals(Attempt(1251, day, AttemptState.STOPPED, 9, owner = "umi", confirmTapped = true), read.attempt)
        val record = read.records.single()
        assertEquals(ChargeRecord(9, 99L, 1251, 20_000, ChargeResult.FAILED, ChargeReason.R18, 3_000, 3_000, "잔액 부족 \"케이뱅크\"", "result=FAIL"), record)
    }

    @Test
    fun `a broken record is dropped and the rest are kept`() {
        open().updateCharge { it.recordNotCharged(1, 1L, 1250, 0, ChargeReason.R05).recordNotCharged(2, 2L, 1251, 0, ChargeReason.R05) }
        val json = disk["charge_records"] as String
        disk["charge_records"] = json.replaceFirst("\"NOT_CHARGED\"", "\"WHATEVER\"")

        assertEquals(listOf(1L), open().readCharge().records.map { it.id })

        disk["charge_records"] = "{not json"
        assertTrue(open().readCharge().records.isEmpty())
    }

    @Test
    fun `turning off removes the stored pin`() {
        open().updateCharge { it.enable("135790", 5_000, 1, "x", "umi") }
        open().updateCharge { it.disable() }

        assertNull(open().readCharge().pin)
        assertTrue("charge_pin" !in disk)
    }

    @Test
    fun `reset wipes every charge key`() {
        open().updateCharge { it.enable("135790", 5_000, 1, "x", "umi").recordNotCharged(1, 1L, 1250, 0, ChargeReason.R05) }

        open().clearAll()

        assertEquals(ChargeData.EMPTY, open().readCharge())
    }

    private fun mapPreferences(map: HashMap<String, Any?>): SharedPreferences = proxy { _, method, args ->
        when (method) {
            "contains" -> map.containsKey(args[0])
            "getString" -> map[args[0]] as String? ?: args[1]
            "edit" -> {
                val puts = HashMap<String, Any?>()
                val removes = HashSet<String>()
                var clear = false
                proxy<SharedPreferences.Editor> { editor, op, values ->
                    when (op) {
                        "putString", "putBoolean" -> editor.also { puts[values[0] as String] = values[1]; removes.remove(values[0]) }
                        "remove" -> editor.also { removes += values[0] as String; puts.remove(values[0]) }
                        "clear" -> editor.also { clear = true }
                        "commit" -> {
                            if (clear) map.clear()
                            removes.forEach(map::remove)
                            map.putAll(puts)
                            true
                        }
                        else -> error(op)
                    }
                }
            }
            else -> error(method)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> proxy(crossinline handler: (Any, String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, m, a ->
            handler(self, m.name, a ?: emptyArray())
        } as T
}
