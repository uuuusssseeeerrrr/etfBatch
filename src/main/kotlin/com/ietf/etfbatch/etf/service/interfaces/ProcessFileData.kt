package com.ietf.etfbatch.etf.service.interfaces

import com.ietf.etfbatch.table.EtfStockListRecord

/**
 * 운용사에서 내려받은 파일(csv, 엑셀)을 가공합니다.
 */
interface ProcessFileData {
    /**
     * @param data ETF 종목코드별 행 목록. 각 행은 셀 값의 목록입니다.
     */
    suspend fun processData(data: Map<String, List<List<String>>>): List<EtfStockListRecord>
}
