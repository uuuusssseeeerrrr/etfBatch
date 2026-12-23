package com.ietf.etfbatch.etf.util

/**
 * CSV 한 줄을 셀 목록으로 나눕니다. 따옴표로 감싼 값 안의 쉼표는 구분자로 보지 않습니다.
 */
fun parseCsvLine(line: String): List<String> {
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var inQuotes = false
    var i = 0

    while (i < line.length) {
        val c = line[i]
        when {
            // 따옴표 안의 "" 는 따옴표 문자 하나를 의미
            c == '"' && inQuotes && line.getOrNull(i + 1) == '"' -> {
                cell.append('"')
                i++
            }

            c == '"' -> inQuotes = !inQuotes

            c == ',' && !inQuotes -> {
                cells.add(cell.toString())
                cell.clear()
            }

            else -> cell.append(c)
        }
        i++
    }
    cells.add(cell.toString())

    return cells
}

/**
 * 실패한 작업이 있으면 첫 번째 예외에 나머지를 suppressed로 묶어 던집니다.
 */
fun throwIfFailed(failures: List<Throwable>) {
    if (failures.isEmpty()) return

    val first = failures.first()
    failures.drop(1).forEach { first.addSuppressed(it) }
    throw first
}
