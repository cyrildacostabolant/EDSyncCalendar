package com.example

import com.example.data.remote.EcoleDirecteApiClient
import com.example.data.remote.InMemoryCookieJar
import com.example.data.remote.LoginOutcome
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

class EcoleDirecteApiClientTest {

    @Test
    fun doubleAuthFlowLoadsQuestionWithTwoFaHeaderAndRefreshesGtk() = runTest {
        var gtkCounter = 0
        val cookieJar = InMemoryCookieJar()

        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            val bodyStr = request.body?.let { body ->
                val buffer = Buffer()
                body.writeTo(buffer)
                URLDecoder.decode(buffer.readUtf8(), "UTF-8")
            }.orEmpty()

            val jsonType = "application/json; charset=utf-8".toMediaType()

            when {
                url.contains("login.awp?gtk=1") -> {
                    gtkCounter++
                    val gtkVal = "gtk_token_$gtkCounter"
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_2)
                        .code(200)
                        .message("OK")
                        .addHeader("Set-Cookie", "GTK=$gtkVal; path=/; domain=ecoledirecte.com")
                        .body("".toResponseBody(jsonType))
                        .build()
                }
                url.contains("login.awp?v=") -> {
                    val xGtk = request.header("X-Gtk").orEmpty()
                    assertEquals("gtk_token_$gtkCounter", xGtk)

                    if (bodyStr.contains("\"cn\":\"cn_val\"")) {
                        val successJson = """
                            {
                              "code": 200,
                              "token": "final_session_token",
                              "data": {
                                "accounts": [
                                  {
                                    "id": 100,
                                    "typeCompte": "1",
                                    "prenom": "Jean",
                                    "nom": "Dupont",
                                    "profile": {
                                      "eleves": [
                                        {
                                          "id": 999,
                                          "prenom": "Lucas",
                                          "nom": "Dupont",
                                          "classe": { "libelle": "3ème B" }
                                        }
                                      ]
                                    }
                                  }
                                ]
                              }
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_2)
                            .code(200)
                            .message("OK")
                            .body(successJson.toResponseBody(jsonType))
                            .build()
                    } else {
                        val twoFaJson = """{"code": 250, "token": "", "data": {"totp": false}}"""
                        Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_2)
                            .code(200)
                            .message("OK")
                            .addHeader("Set-Cookie", "GTK=; expires=Thu, 20 Mar 2025 00:00:00 GMT; path=/; domain=ecoledirecte.com")
                            .addHeader("2FA-Token", "two_fa_header_token")
                            .addHeader("X-Token", "temp_x_token")
                            .body(twoFaJson.toResponseBody(jsonType))
                            .build()
                    }
                }
                url.contains("connexion/doubleauth.awp?verbe=get") -> {
                    assertEquals("two_fa_header_token", request.header("2FA-Token"))
                    assertEquals("temp_x_token", request.header("X-Token"))
                    assertEquals("https://www.ecoledirecte.com", request.header("Origin"))
                    val qB64 = Base64.getEncoder().encodeToString("Quel est le mois de naissance ?".toByteArray())
                    val a1 = Base64.getEncoder().encodeToString("Janvier".toByteArray())
                    val a2 = Base64.getEncoder().encodeToString("Mars".toByteArray())
                    val qcmJson = """
                        {
                          "code": 200,
                          "data": {
                            "question": "$qB64",
                            "propositions": ["$a1", "$a2"]
                          }
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_2)
                        .code(200)
                        .message("OK")
                        .body(qcmJson.toResponseBody(jsonType))
                        .build()
                }
                url.contains("connexion/doubleauth.awp?verbe=post") -> {
                    assertEquals("two_fa_header_token", request.header("2FA-Token"))
                    val postJson = """{"code": 200, "data": {"cn": "cn_val", "cv": "cv_val"}}"""
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_2)
                        .code(200)
                        .message("OK")
                        .body(postJson.toResponseBody(jsonType))
                        .build()
                }
                else -> error("Unexpected URL: $url")
            }
        }

        val okHttp = OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .addInterceptor(interceptor)
            .build()

        val apiClient = EcoleDirecteApiClient(
            cookieJar = cookieJar,
            client = okHttp,
            base64Decoder = { b64 ->
                String(Base64.getDecoder().decode(b64.trim()), StandardCharsets.UTF_8)
            }
        )

        val step1 = apiClient.login("parent.test", "secret")
        assertTrue(step1 is LoginOutcome.NeedsDoubleAuth)
        val challenge = (step1 as LoginOutcome.NeedsDoubleAuth).challenge
        assertEquals("Quel est le mois de naissance ?", challenge.question)
        assertEquals(2, challenge.options.size)
        assertEquals("Mars", challenge.options[1].label)

        val step2 = apiClient.submitDoubleAuthAnswer(
            identifiant = "parent.test",
            motdepasse = "secret",
            challenge = challenge,
            selectedOption = challenge.options[1]
        )
        assertTrue(step2 is LoginOutcome.Success)
        val success = step2 as LoginOutcome.Success
        assertEquals("final_session_token", success.token)
        assertEquals("Lucas", success.eleves.first().prenom)
        assertEquals("cn_val", success.faCn)
        assertEquals("cv_val", success.faCv)
        assertEquals(2, gtkCounter)
    }
}
