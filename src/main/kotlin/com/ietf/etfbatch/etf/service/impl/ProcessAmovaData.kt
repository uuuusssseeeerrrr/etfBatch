package com.ietf.etfbatch.etf.service.impl

import com.ietf.etfbatch.etf.service.interfaces.ProcessFileData
import com.ietf.etfbatch.table.EtfStockListRecord
import kotlinx.coroutines.*
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single

@Single
@Named("amova")
class ProcessAmovaData : ProcessFileData {
    override suspend fun processData(data: Map<String, List<List<String>>>): List<EtfStockListRecord> {
        return coroutineScope {
            val deferedResult = data.map { (key, value) ->
                val type = setOf("REIT/ETF", "Stock")

                async(Dispatchers.Default) {
                    value.mapNotNull { splitData ->
                        val percent = splitData.getOrNull(9)?.replace("%", "")?.toBigDecimalOrNull()

                        if (splitData[0] in type && percent != null) {
                            EtfStockListRecord(
                                "TSE",
                                key,
                                splitData[1],
                                percent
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