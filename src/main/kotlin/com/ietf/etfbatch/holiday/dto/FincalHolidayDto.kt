package com.ietf.etfbatch.holiday.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * fincalapi /v1/holidays/range 응답 항목
 * (is_settlement_day는 사용하지 않아 매핑하지 않음)
 */
@Serializable
data class FincalHolidayDto(
    val date: String,
    val status: String,
    @SerialName("close_time")
    val closeTime: String? = null,
    val name: String
)
