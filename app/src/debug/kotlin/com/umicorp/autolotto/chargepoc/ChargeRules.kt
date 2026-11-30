package com.umicorp.autolotto.chargepoc

import java.time.LocalTime

/** POC 가 충전을 허용하는 유일한 금액. */
const val POC_AMOUNT = 5000

/** 숫자 키 칸 수(0~9). 키패드의 나머지 두 칸은 전체삭제·지우기다. */
const val DIGIT_SLOTS = 10

sealed interface DigitMapResult {
    /** slotOf['3'] = 숫자 3이 그려진 칸 번호. */
    data class Ok(val slotOf: Map<Char, Int>) : DigitMapResult
    data class Rejected(val reason: String) : DigitMapResult
}

/** 칸별 OCR 판독값으로 숫자→칸 표를 만든다. 0~9 가 정확히 한 번씩, 칸마다 숫자 하나일 때만 Ok. */
fun buildDigitMap(readings: List<String>): DigitMapResult {
    if (readings.size != DIGIT_SLOTS) return DigitMapResult.Rejected("칸 수 ${readings.size} != $DIGIT_SLOTS")
    val bad = readings.withIndex().filter { (_, r) -> r.length != 1 || r[0] !in '0'..'9' }
    if (bad.isNotEmpty()) return DigitMapResult.Rejected("숫자 하나가 아닌 칸: " + bad.joinToString { "#${it.index}='${it.value}'" })
    val slotOf = readings.withIndex().associate { (i, r) -> r[0] to i }
    if (slotOf.size != DIGIT_SLOTS) {
        val dup = readings.groupBy { it }.filterValues { it.size > 1 }.keys
        return DigitMapResult.Rejected("중복 숫자 $dup")
    }
    return DigitMapResult.Ok(slotOf)
}

/** 동행복권 충전 가능 시간(00:10~23:55, KST) 안인가. */
fun isChargeWindow(now: LocalTime): Boolean =
    !now.isBefore(LocalTime.of(0, 10)) && now.isBefore(LocalTime.of(23, 55))
