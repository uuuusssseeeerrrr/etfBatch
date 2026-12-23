package com.ietf.etfbatch.token.service

import com.ietf.etfbatch.config.KisConfig
import com.ietf.etfbatch.config.VaultConfig
import com.ietf.etfbatch.table.Token
import com.ietf.etfbatch.token.dto.KisTokenResponse
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.koin.core.annotation.Single
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Single
class KisTokenService(val httpClient: HttpClient) {
    private val tokenMutex = Mutex()

    /**
     * 오늘 발급된 KIS 접근 토큰을 반환하고, 없으면 새로 발급합니다.
     * 동시에 요청되어도 한 번만 발급되도록 조회와 발급을 함께 잠급니다.
     *
     * @throws IllegalStateException 토큰 발급에 실패한 경우
     */
    suspend fun getKisAccessToken(): String = tokenMutex.withLock {
        val today = LocalDateTime.now(ZoneId.of("Asia/Seoul")).format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val savedToken = transaction {
            Token.selectAll()
                .where { Token.regDate eq today }
                .map { it[Token.token] }
                .lastOrNull { it.isNotBlank() }
        }

        if (savedToken != null) {
            return@withLock savedToken
        }

        val kisTokenResponse = tokenApiCall()
        val accessToken = kisTokenResponse.accessToken

        if (accessToken.isNullOrBlank()) {
            throw IllegalStateException(
                "KIS 토큰 발급 실패 [${kisTokenResponse.errorCode}] ${kisTokenResponse.errorDescription}"
            )
        }

        transaction {
            Token.insert {
                it[regDate] = today
                it[token] = accessToken
            }
        }

        accessToken
    }

    private suspend fun tokenApiCall(): KisTokenResponse {
        val appKey = VaultConfig.getVaultSecret("kis_key")
        val appSecret = VaultConfig.getVaultSecret("kis_secret")
        val paramMap = mapOf("grant_type" to "client_credentials", "appkey" to appKey, "appsecret" to appSecret)

        val response: HttpResponse = httpClient.post("${KisConfig.BASE_URL}/oauth2/tokenP") {
            contentType(ContentType.Application.Json)
            setBody(paramMap)
        }

        return response.body<KisTokenResponse>()
    }
}
