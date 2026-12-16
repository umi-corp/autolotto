package com.umicorp.autolotto.chargepoc

/** poc.env(KEY=VALUE) 에서 읽은 자격증명. toString 은 값을 숨긴다. */
class PocCredentials(val userId: String, val password: String, val pin: String?) {
    override fun toString() = "PocCredentials(***)"

    companion object {
        fun parse(text: String): PocCredentials {
            val map = text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
                .associate { line ->
                    val key = line.substringBefore('=').removePrefix("export ").trim()
                    key to line.substringAfter('=').trim().removeSurrounding("\"").removeSurrounding("'")
                }
            return PocCredentials(
                userId = map["DH_USER_ID"].orEmpty(),
                password = map["DH_PASSWORD"].orEmpty(),
                pin = map["CHARGE_PIN"]?.takeIf { it.isNotEmpty() },
            )
        }
    }
}
