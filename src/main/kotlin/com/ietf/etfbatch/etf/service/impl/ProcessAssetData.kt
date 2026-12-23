package com.ietf.etfbatch.etf.service.impl

import com.ietf.etfbatch.etf.service.interfaces.ProcessFileData
import com.ietf.etfbatch.table.EtfStockListRecord
import kotlinx.coroutines.*
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import java.math.BigDecimal

@Single
@Named("asset")
class ProcessAssetData : ProcessFileData {
    companion object {
        private const val PERCENT_HEADER = "% Net Assets"
    }

    override suspend fun processData(data: Map<String, List<List<String>>>): List<EtfStockListRecord> {
        return coroutineScope {
            val deferedResult = data.map { (key, value) ->
                val breakType = setOf("REIT")

                async(Dispatchers.Default) {
                    // 열 구성이 바뀔 수 있어 헤더에서 순자산비 열 위치를 찾음
                    val percentIndex = value.firstNotNullOfOrNull { row ->
                        row.indexOfFirst { it.trim() == PERCENT_HEADER }.takeIf { it >= 0 }
                    } ?: throw IllegalStateException("Asset 비중 열($PERCENT_HEADER)을 찾을 수 없습니다: $key")

                    value.mapNotNull { splitData ->
                        val percent = splitData.getOrNull(percentIndex)?.replace("%", "")?.toBigDecimalOrNull()

                        if (splitData[0] in breakType && percent != null) {
                            EtfStockListRecord(
                                "TSE",
                                key,
                                splitData[1],
                                percent
                                    .divide(BigDecimal(100))
                                    .multiply(BigDecimal(10000))
                                    .divide(BigDecimal(10000)),
                            )
                        } else {
                            null
                        }
                    }
                }
            }

            deferedResult.awaitAll().flatten()
        }
    }
}