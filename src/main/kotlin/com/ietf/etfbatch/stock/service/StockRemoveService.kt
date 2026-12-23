package com.ietf.etfbatch.stock.service

import com.ietf.etfbatch.stock.dto.StockObject
import com.ietf.etfbatch.table.*
import kotlinx.datetime.*
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.koin.core.annotation.Single
import kotlin.time.Clock

@Single
class StockRemoveService() {
    /**
     * 일주일 이상 지난 히스토리 삭제
     */
    fun removeOldHistory() {
        val targetDate = Clock.System.now().minus(7, DateTimeUnit.DAY, TimeZoneContext.System.get("Asia/Seoul"))
            .toLocalDateTime(TimeZoneContext.System.get("Asia/Seoul"))

        // Token.regDate 형식(yyyyMMdd)에 맞춤
        val targetDateFormat = targetDate.year.toString() +
                targetDate.month.number.toString().padStart(2, '0') +
                targetDate.day.toString().padStart(2, '0')

        transaction {
            EtfPriceHistory.deleteWhere {
                EtfPriceHistory.regDate.lessEq(targetDate)
            }

            StockPriceHistory.deleteWhere {
                StockPriceHistory.regDate.lessEq(targetDate)
            }

            PriceApiCallHistories.deleteWhere {
                PriceApiCallHistories.regDate.lessEq(targetDate)
            }

            Token.deleteWhere {
                Token.regDate.lessEq(targetDateFormat)
            }
        }
    }

    /**
     * 사용하지 않는 종목 정보 삭제
     */
    fun removeUnusedStockInfo() {
        StockList.deleteWhere {
            StockList.stockCode notInSubQuery EtfStockList.select(EtfStockList.stockCode)
        }
    }

    /**
     * KIS에 없는 것으로 확인된 종목 정보 삭제
     */
    fun removeUnCorrectedStockInfo(notFoundList: List<StockObject>) {
        notFoundList.forEach { stock ->
            StockList.deleteWhere {
                (StockList.market eq stock.market) and
                        (StockList.stockCode eq stock.stockCode) and
                        StockList.stdPdno.isNull()
            }
        }
    }
}
