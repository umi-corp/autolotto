package com.umicorp.autolotto.charge

import org.json.JSONArray
import org.json.JSONObject

/** 충전 기록 ↔ JSON. 읽기는 항목별로 엄격하다: 한 항목이 깨지면 그 항목만 버리고, 배열이 깨지면 빈 기록이다. */
object ChargeCodec {

    fun encode(records: List<ChargeRecord>): String = JSONArray(records.map { r ->
        JSONObject()
            .put("id", r.id)
            .put("at", r.at)
            .put("round", r.round)
            .put("amount", r.amount)
            .put("result", r.result.name)
            .putOpt("reason", r.reason?.name)
            .putOpt("before", r.before)
            .putOpt("after", r.after)
            .putOpt("msg", r.siteMessage)
            .putOpt("code", r.siteCode)
    }).toString()

    fun decode(json: String?): List<ChargeRecord> {
        if (json.isNullOrEmpty()) return emptyList()
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i -> runCatching { record(array.getJSONObject(i)) }.getOrNull() }
    }

    private fun record(o: JSONObject) = ChargeRecord(
        id = o.getLong("id"),
        at = o.getLong("at"),
        round = o.getInt("round"),
        amount = o.getInt("amount"),
        result = ChargeResult.valueOf(o.getString("result")),
        reason = if (o.has("reason")) ChargeReason.valueOf(o.getString("reason")) else null,
        before = if (o.has("before")) o.getInt("before") else null,
        after = if (o.has("after")) o.getInt("after") else null,
        siteMessage = if (o.has("msg")) o.getString("msg") else null,
        siteCode = if (o.has("code")) o.getString("code") else null,
    )
}
