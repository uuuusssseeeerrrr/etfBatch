package com.ietf.etfbatch.stock.service

import com.ietf.etfbatch.config.KisConfig
import com.ietf.etfbatch.config.VaultConfig
import com.ietf.etfbatch.stock.dto.KisPriceDetailOutput
import com.ietf.etfbatch.stock.dto.KisPriceDetailResponse
import com.ietf.etfbatch.stock.dto.StockObject
import com.ietf.etfbatch.stock.enum.PrdtTypeCd
import com.ietf.etfbatch.table.*
import com.ietf.etfbatch.token.service.KisTokenService
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.koin.core.annotation.Single
import org.slf4j.LoggerFactory
import java.io.IOException
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

@Single
class KisStockPriceService(
    val httpClient: HttpClient,
    private val kisTokenService: KisTokenService
) {
    companion object {
        const val PRICE_DETAIL_TR_ID = "HHDFS76200200"
        const val MIN_INTERVAL = 60L
        private const val MAX_CONSECUTIVE_IO_ERRORS = 3
        private const val MAX_FAILURE_LOG = 10
        private val logger = LoggerFactory.getLogger(KisStockPriceService::class.java)
    }

    /**
     * TSE(도쿄) 정규장 시간(한국시간 9~16시) 여부를 반환합니다.
     */
    fun isTseTradingHours(): Boolean {
        val now = Clock.System.now().toLocalDateTime(TimeZoneContext.System.get("Asia/Seoul"))
        return now.hour in 9..16
    }

    /**
     * ETF 가격정보 가져오기
     */
    suspend fun getEtfPrice(market: String) {
        val now = Clock.System.now().toLocalDateTime(TimeZoneContext.System.get("Asia/Seoul"))

        withCallHistory(market, "E", now) {
            saveEtfPrice(market, now)
        }
    }

    private suspend fun saveEtfPrice(market: String, now: LocalDateTime) {
        val targetEtfList = transaction {
            EtfList.select(EtfList.market, EtfList.stockCode)
                .where { EtfList.market eq market }
                .map { row ->
                    StockObject(row[EtfList.market], row[EtfList.stockCode])
                }.toList()
        }

        if (targetEtfList.isNotEmpty()) {
            val priceResult = getPriceInfo(targetEtfList)

            transaction {
                EtfPriceHistory.batchInsert(priceResult.outputs, shouldReturnGeneratedValues = false) { result ->
                    this[EtfPriceHistory.market] = market
                    this[EtfPriceHistory.stockCode] = result.stockCode ?: ""
                    this[EtfPriceHistory.open] = result.open
                    this[EtfPriceHistory.high] = result.high
                    this[EtfPriceHistory.low] = result.low
                    this[EtfPriceHistory.price] = result.last
                    this[EtfPriceHistory.lastDayPrice] = result.base
                    this[EtfPriceHistory.h52p] = result.h52p
                    this[EtfPriceHistory.l52p] = result.l52p
                    this[EtfPriceHistory.tXprc] = result.tXprc
                    this[EtfPriceHistory.tXdif] = result.tXdif
                    this[EtfPriceHistory.tXrat] = result.tXrat
                    this[EtfPriceHistory.tRate] = result.tRate
                    this[EtfPriceHistory.regDate] = now
                }
            }

            // 성공한 종목은 저장한 뒤 실패를 알림
            priceResult.errorMessage?.let { throw IllegalStateException(it) }
        }
    }

    /**
     * 종목별 가격정보 가져오기
     */
    suspend fun getStockPrice(market: String) {
        val now = Clock.System.now().toLocalDateTime(TimeZoneContext.System.get("Asia/Seoul"))

        withCallHistory(market, "S", now) {
            saveStockPrice(market, now)
        }
    }

    private suspend fun saveStockPrice(market: String, now: LocalDateTime) {
        val targetStockList = transaction {
            StockList.select(StockList.market, StockList.stockCode)
                .where { StockList.market eq market }
                .map { row -> StockObject(row[StockList.market], row[StockList.stockCode]) }
                .toList()
        }

        if (targetStockList.isNotEmpty()) {
            val priceResult = getPriceInfo(targetStockList)

            transaction {
                StockPriceHistory.batchInsert(priceResult.outputs, shouldReturnGeneratedValues = false) { result ->
                    this[StockPriceHistory.market] = market
                    this[StockPriceHistory.stockCode] = result.stockCode ?: ""
                    this[StockPriceHistory.open] = result.open
                    this[StockPriceHistory.high] = result.high
                    this[StockPriceHistory.low] = result.low
                    this[StockPriceHistory.price] = result.last
                    this[StockPriceHistory.lastDayPrice] = result.base
                    this[StockPriceHistory.h52p] = result.h52p
                    this[StockPriceHistory.l52p] = result.l52p
                    this[StockPriceHistory.tXprc] = result.tXprc
                    this[StockPriceHistory.tXdif] = result.tXdif
                    this[StockPriceHistory.tXrat] = result.tXrat
                    this[StockPriceHistory.tRate] = result.tRate
                    this[StockPriceHistory.tomv] = result.tomv
                    this[StockPriceHistory.perx] = result.perx
                    this[StockPriceHistory.pbrx] = result.pbrx
                    this[StockPriceHistory.epsx] = result.epsx
                    this[StockPriceHistory.bpsx] = result.bpsx
                    this[StockPriceHistory.eIcod] = result.eIcod
                    this[StockPriceHistory.regDate] = now
                }
            }

            // 성공한 종목은 저장한 뒤 실패를 알림
            priceResult.errorMessage?.let { throw IllegalStateException(it) }
        }
    }

    /**
     * @property outputs 조회에 성공한 종목 가격
     * @property errorMessage 전부 실패했거나 통신 장애로 중단한 경우의 오류 내용, 그 외에는 null
     */
    private class PriceResult(
        val outputs: List<KisPriceDetailOutput>,
        val errorMessage: String?
    )

    private suspend fun getPriceInfo(targetList: List<StockObject>): PriceResult {
        val apiResultList = mutableListOf<KisPriceDetailOutput>()
        val failures = mutableListOf<String>()
        var consecutiveIoErrors = 0
        val token = kisTokenService.getKisAccessToken()
        val appKey = VaultConfig.getVaultSecret("kis_key")
        val appSecret = VaultConfig.getVaultSecret("kis_secret")
        val type = setOf("NYS", "NAS", "AMS")
        val startBoundary = LocalTime.of(8, 59)
        val endBoundary = LocalTime.of(17, 59)
        val currentTime = LocalTime.now(ZoneId.of("Asia/Seoul"))

        for (stock in targetList) {
            val startTime = System.currentTimeMillis()
            var market = stock.market

            if (market in type &&
                (currentTime.isAfter(startBoundary) && currentTime.isBefore(endBoundary))
            ) {
                market = PrdtTypeCd.findDayMarketCodeByMarketCode(market)
            }

            try {
                val kisPriceApiResult = requestPrice(token, appKey, appSecret, market, stock.stockCode)
                consecutiveIoErrors = 0

                if (kisPriceApiResult.rtCd == "0" &&
                    kisPriceApiResult.output != null
                ) {
                    kisPriceApiResult.output.market = stock.market
                    kisPriceApiResult.output.stockCode = stock.stockCode
                    apiResultList.add(kisPriceApiResult.output)
                } else {
                    failures.add("${stock.stockCode} [${kisPriceApiResult.msgCd}] ${kisPriceApiResult.msg1}")
                }
            } catch (e: Exception) {
                // 배치가 취소된 경우에만 중단하고, 종목 하나의 오류는 다음 종목으로 진행
                currentCoroutineContext().ensureActive()
                failures.add("${stock.stockCode} $e")

                // KIS 장애 시 종목마다 타임아웃을 기다리지 않도록 중단
                consecutiveIoErrors = if (e is IOException) consecutiveIoErrors + 1 else 0
                if (consecutiveIoErrors >= MAX_CONSECUTIVE_IO_ERRORS) {
                    break
                }
            }

            val elapsedTimeMs = System.currentTimeMillis() - startTime
            val delayTimeMs = MIN_INTERVAL - elapsedTimeMs
            if (delayTimeMs > 0) {
                // 목표 간격보다 빨리 끝났다면, 남은 시간만큼 대기
                delay(delayTimeMs.milliseconds)
                logger.debug("stockApiCall -> ${delayTimeMs}ms 지연 후 다음 호출.")
            }
        }

        if (failures.isNotEmpty()) {
            logger.warn(
                "가격 조회 실패 - 대상: {}건, 성공: {}건, 실패: {}건, 실패 내역(최대 {}건): {}",
                targetList.size, apiResultList.size, failures.size, MAX_FAILURE_LOG, failures.take(MAX_FAILURE_LOG)
            )
        }

        val errorMessage = when {
            consecutiveIoErrors >= MAX_CONSECUTIVE_IO_ERRORS ->
                "KIS 통신 오류가 ${consecutiveIoErrors}회 연속 발생해 가격 조회를 중단했습니다. " +
                        "(대상: ${targetList.size}건, 성공: ${apiResultList.size}건, 마지막 오류: ${failures.last()})"

            apiResultList.isEmpty() ->
                "모든 종목의 가격 조회에 실패했습니다. (대상: ${targetList.size}건, 첫 오류: ${failures.first()})"

            else -> null
        }

        return PriceResult(apiResultList, errorMessage)
    }

    private suspend fun requestPrice(
        token: String,
        appKey: String,
        appSecret: String,
        market: String,
        stockCode: String
    ): KisPriceDetailResponse {
        return httpClient.get("${KisConfig.BASE_URL}/uapi/overseas-price/v1/quotations/price-detail") {
            url {
                parameters.append("EXCD", market)
                parameters.append("SYMB", stockCode)
            }

            header("authorization", "Bearer $token")
            header("appkey", appKey)
            header("appsecret", appSecret)
            header("tr_id", PRICE_DETAIL_TR_ID)
        }.body<KisPriceDetailResponse>()
    }

    /**
     * 가격 조회를 실행하고 성공(Y)/실패(N) 여부를 호출 이력에 남깁니다.
     * 일부 종목만 실패한 경우는 성공으로 기록하고 실패 내역은 로그로 남깁니다.
     */
    private suspend fun withCallHistory(
        market: String,
        esYn: String,
        now: LocalDateTime,
        block: suspend () -> Unit
    ) {
        try {
            block()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            try {
                insertCallHistory(market, esYn, "N", now)
            } catch (historyError: Exception) {
                e.addSuppressed(historyError)
            }
            throw e
        }

        insertCallHistory(market, esYn, "Y", now)
    }

    private fun insertCallHistory(market: String, esYn: String, successYn: String, now: LocalDateTime) {
        transaction {
            PriceApiCallHistories.insert {
                it[PriceApiCallHistories.market] = market
                it[PriceApiCallHistories.successYn] = successYn
                it[PriceApiCallHistories.esYn] = esYn
                it[PriceApiCallHistories.regDate] = now
            }
        }
    }
}
