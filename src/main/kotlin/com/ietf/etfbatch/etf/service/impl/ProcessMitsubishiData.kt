package com.ietf.etfbatch.etf.service.impl

import com.ietf.etfbatch.etf.service.interfaces.ProcessFileData
import com.ietf.etfbatch.table.EtfStockListRecord
import kotlinx.coroutines.*
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import java.math.BigDecimal

@Single
@Named("mitsubishi")
class ProcessMitsubishiData : ProcessFileData {
    override suspend fun processData(data: Map<String, List<List<String>>>): List<EtfStockListRecord> {
        return coroutineScope {
            val deferedResult = data.map { (key, value) ->
                async(Dispatchers.Default) {
                    buildList {
                        for (splitData in value) {
                            if (splitData.all { it.isBlank() }) {
                                break
                            }

                            // 종목코드 뒤에 공백이 채워진 파일이 있어 제거
                            val stockCode = splitData.getOrNull(1)?.trim().orEmpty()

                            if (splitData.size > 6
                                && stockCode.isNotEmpty()
                                && !stockCode.startsWith("T")
                            ) {
                                val value = splitData[6].replace("%", "").trim().toBigDecimalOrNull()

                                if (value != null && value.signum() > 0) {
                                    add(
                                        EtfStockListRecord(
                                            "TSE",
                                            key,
                                            stockCode,
                                            value
                                                .divide(BigDecimal(100))
                                                .multiply(BigDecimal(10000))
                                                .divide(BigDecimal(10000))
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            deferedResult.awaitAll().flatten()
        }
    }
}