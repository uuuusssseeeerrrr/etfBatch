package com.ietf.etfbatch.etf.service.impl

import com.ietf.etfbatch.etf.dto.InvescoData
import com.ietf.etfbatch.etf.service.interfaces.ProcessData
import com.ietf.etfbatch.table.EtfStockListRecord
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.*
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import java.math.BigDecimal

@Single
@Named("invesco")
class ProcessInvescoData(val httpClient: HttpClient) : ProcessData {
    companion object {
        val levereageEtfList : Array<String> = arrayOf("QLD")

        // 티커가 있어도 주식이 아니므로 제외할 유형 (현금: USD, 지수선물: NQH7 등)
        private val excludedSecurityTypes = setOf("Currency", "Index Future")
    }

    override suspend fun processData(data: Map<String, List<String>>): List<EtfStockListRecord> {
        return coroutineScope {
            data.mapNotNull { (key, value) ->
                if (!key.isEmpty() && !value.isEmpty() && value[0].length >= 11 && key !in levereageEtfList) {
                    async(Dispatchers.IO) {
                        getData(key, value[0])
                    }
                } else {
                    null
                }
            }.awaitAll().flatten()
        }
    }

    private suspend fun getData(etfStockCode: String, isin: String): List<EtfStockListRecord> {
        val response = httpClient.get(
            "https://dng-api.invesco.com/cache/v1/accounts/en_US/shareclasses/" +
                    isin.substring(2..10) +
                    "/holdings/fund?idType=cusip&productType=ETF"
        )

        if (!response.status.isSuccess()) {
            throw IllegalStateException("Invesco 비중정보 조회 실패 [${response.status}] $etfStockCode")
        }

        val invescoDataList = response.body<InvescoData>().dataList

        return invescoDataList.mapNotNull { data ->
            if (!data.ticker.isNullOrEmpty() &&
                data.percentageOfTotalNetAssets != null &&
                data.securityTypeName !in excludedSecurityTypes
            ) {
                EtfStockListRecord(
                    "NAS",
                    etfStockCode,
                    data.ticker,
                    data.percentageOfTotalNetAssets.toBigDecimal().divide(
                        BigDecimal(100)
                    )
                )
            } else {
                null
            }
        }
    }
}