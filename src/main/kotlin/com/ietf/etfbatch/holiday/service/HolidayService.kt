package com.ietf.etfbatch.holiday.service

import com.ietf.etfbatch.config.VaultConfig
import com.ietf.etfbatch.holiday.dto.FincalHolidayDto
import com.ietf.etfbatch.table.Holiday
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.koin.core.annotation.Single
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Clock

@Single
class HolidayService(private val httpClient: HttpClient) {

    companion object {
        // 미국 거래일이 바뀌는 시각 (한국시간, 주간거래 시작)
        private const val US_TRADING_DATE_START_HOUR = 9
        private val logger = LoggerFactory.getLogger(HolidayService::class.java)
        private const val BASE_URL = "https://fincalapi.com/v1/holidays/range"
        private const val API_KEY_SECRET_NAME = "fincal_api"
        private const val MONTHS_AHEAD = 6L
        private const val STATUS_EARLY_CLOSE = "early_close"
        const val DEFAULT_COUNTRY = "JP"

        // country → fincalapi calendar 코드
        private val CALENDAR_BY_COUNTRY = mapOf(
            "JP" to "JPX",
            "US" to "NYSE"
        )
    }

    /**
     * fincalapi를 호출하여 오늘부터 6개월 이내의 휴장일(전일 휴장/조기 폐장) 목록을 조회합니다.
     *
     * @param country 국가 코드 (JP → JPX, US → NYSE)
     */
    suspend fun getHolidays(
        country: String = DEFAULT_COUNTRY
    ): List<FincalHolidayDto> {
        val calendar = CALENDAR_BY_COUNTRY[country.uppercase()]
            ?: throw IllegalArgumentException("지원하지 않는 country입니다: $country (JP, US만 가능)")

        val apiKey = VaultConfig.getVaultSecret(API_KEY_SECRET_NAME)

        return try {
            logger.info("fincalapi 휴일 조회 요청 시작 - country: {}, calendar: {}", country, calendar)
            val response = httpClient.get(BASE_URL) {
                bearerAuth(apiKey)
                parameter("calendar", calendar)
                parameter("months_ahead", MONTHS_AHEAD)
            }

            if (!response.status.isSuccess()) {
                val errorMsg = "fincalapi 응답 실패 (status: ${response.status}, body: ${response.bodyAsText()})"
                logger.error(errorMsg)
                throw IllegalStateException(errorMsg)
            }

            val holidays = response.body<List<FincalHolidayDto>>()
            logger.info("fincalapi 휴일 조회 완료 - country: {}, calendar: {}, 총 {}건", country, calendar, holidays.size)
            holidays
        } catch (e: Exception) {
            logger.error("fincalapi 휴일 조회 중 오류 발생 - country: {}, calendar: {}", country, calendar, e)
            throw e
        }
    }

    /**
     * 휴일을 조회하여 DB에 저장합니다.
     * 조회 기간(오늘 ~ 6개월 뒤)에 이미 있는 해당 country 데이터는 삭제 후 다시 넣습니다.
     */
    suspend fun syncHolidays(
        country: String = DEFAULT_COUNTRY
    ) {
        val countryCode = country.uppercase()
        val holidays = getHolidays(countryCode)

        if (holidays.isEmpty()) {
            logger.warn("저장할 휴일 데이터가 없어 기존 데이터를 유지합니다 - country: {}", countryCode)
            return
        }

        val today = LocalDate.now(ZoneId.of("Asia/Seoul"))
        val fromDate = today.toString()
        val toDate = today.plusMonths(MONTHS_AHEAD).toString()

        withContext(Dispatchers.IO) {
            val now = Clock.System.now().toLocalDateTime(TimeZoneContext.System.get("Asia/Seoul"))
            transaction {
                Holiday.deleteWhere {
                    (Holiday.country eq countryCode) and
                            (Holiday.holidayDate greaterEq fromDate) and
                            (Holiday.holidayDate lessEq toDate)
                }
                Holiday.batchInsert(holidays) { holiday ->
                    this[Holiday.country] = countryCode
                    this[Holiday.holidayDate] = holiday.date
                    this[Holiday.year] = holiday.date.substring(0, 4).toInt()
                    this[Holiday.holidayName] = holiday.name
                    this[Holiday.closeTime] =
                        if (holiday.status == STATUS_EARLY_CLOSE) holiday.closeTime?.let { LocalTime.parse(it) } else null
                    this[Holiday.regDate] = now
                    this[Holiday.modDate] = now
                }
            }
        }

        logger.info(
            "휴일 데이터 DB 저장 완료 - country: {}, 기간: {} ~ {}, 총 {}건",
            countryCode, fromDate, toDate, holidays.size
        )
    }

    /**
     * market 파라미터에 해당하는 country 코드로 오늘이 전일 휴장일인지 확인합니다.
     * 조기 폐장일(close_time 있음)은 장이 열리므로 휴일로 보지 않습니다.
     * TSE → JP, 그 외(NYS/NAS/AMS 등) → US
     *
     * @param market 시장 코드 (e.g. "TSE", "NYS", "NAS", "AMS")
     * @return 현재 거래일이 해당 country의 전일 휴장일이면 true, 아니면 false
     */
    fun isTodayHoliday(market: String): Boolean {
        return isHoliday(market, LocalDateTime.now(ZoneId.of("Asia/Seoul")))
    }

    /**
     * @param now 한국 시간 기준 현재 시각
     */
    internal fun isHoliday(market: String, now: LocalDateTime): Boolean {
        val country = if (market == "TSE") "JP" else "US"
        // 미국장은 한국시간 자정을 넘겨 이어지므로, 주간거래가 시작되는 09시 전까지는 전날을 거래일로 봄
        val tradingDate = if (country == "US" && now.hour < US_TRADING_DATE_START_HOUR) {
            now.toLocalDate().minusDays(1)
        } else {
            now.toLocalDate()
        }.toString() // "yyyy-MM-dd"

        val count = transaction {
            Holiday.select(Holiday.holidayDate)
                .where {
                    (Holiday.country eq country) and
                            (Holiday.holidayDate eq tradingDate) and
                            Holiday.closeTime.isNull()
                }
                .count()
        }

        return count > 0
    }
}
