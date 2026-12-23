package com.ietf.etfbatch.etf.service.impl

import com.ietf.etfbatch.etf.service.interfaces.ProcessFileData
import com.ietf.etfbatch.table.EtfStockListRecord
import kotlinx.coroutines.*
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single

@Single
@Named("nomura")
class ProcessNomuraData : ProcessFileData {
    override suspend fun processData(data: Map<String, List<List<String>>>): List<EtfStockListRecord> {
        return coroutineScope {
            val deferedResult = data.map { (key, value) ->
                async(Dispatchers.Default) {
                    value.mapNotNull { splitData ->
                        val percent = splitData.getOrNull(7)?.toBigDecimalOrNull()

                        if (splitData.size > 7 && splitData[1].firstOrNull()?.isDigit() == true && percent != null) {
                            EtfStockListRecord(
                                "TSE",
                                key,
                                if (splitData[1].length == 5) splitData[1].replace("R", "") else splitData[1],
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