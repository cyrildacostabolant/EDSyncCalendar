package com.example.data.remote

import android.util.Base64
import com.example.data.local.EleveProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class InMemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, MutableMap<String, Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val hostMap = store.getOrPut(url.host) { ConcurrentHashMap() }
        val now = System.currentTimeMillis()
        for (cookie in cookies) {
            val key = "${cookie.name}|${cookie.domain}|${cookie.path}"
            if (cookie.expiresAt <= now || cookie.value.isEmpty()) {
                hostMap.remove(key)
            } else {
                hostMap[key] = cookie
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        val result = mutableListOf<Cookie>()
        for ((_, hostMap) in store) {
            val iterator = hostMap.entries.iterator()
            while (iterator.hasNext()) {
                val cookie = iterator.next().value
                if (cookie.expiresAt <= now) {
                    iterator.remove()
                } else if (cookie.matches(url)) {
                    result.add(cookie)
                }
            }
        }
        return result
    }

    fun getCookieValue(name: String): String {
        val now = System.currentTimeMillis()
        for ((_, hostMap) in store) {
            for (cookie in hostMap.values) {
                if (cookie.name.equals(name, ignoreCase = true) && cookie.expiresAt > now) {
                    return cookie.value
                }
            }
        }
        return ""
    }

    fun clear() {
        store.clear()
    }
}

class EcoleDirecteApiClient(
    private val cookieJar: InMemoryCookieJar = InMemoryCookieJar(),
    client: OkHttpClient? = null,
    private val base64Decoder: (String) -> String = ::decodeAndroidBase64
) {
    private val client: OkHttpClient by lazy {
        client ?: defaultOkHttpClient(cookieJar)
    }
    private val json = Json { ignoreUnknownKeys = true }

    private sealed class DoubleAuthFetchResult {
        data class Success(val challenge: DoubleAuthChallenge) : DoubleAuthFetchResult()
        data class Error(val message: String, val code: Int = -1) : DoubleAuthFetchResult()
    }

    suspend fun login(
        identifiant: String,
        motdepasse: String,
        faCn: String = "",
        faCv: String = ""
    ): LoginOutcome = withContext(Dispatchers.IO) {
        try {
            cookieJar.clear()
            val gtkToken = fetchGtkToken()
            if (gtkToken.isBlank()) {
                return@withContext LoginOutcome.Failure(
                    message = "Impossible d'initialiser la session sécurisée EcoleDirecte (GTK manquant)."
                )
            }
            performLoginPost(
                identifiant = identifiant,
                motdepasse = motdepasse,
                gtkToken = gtkToken,
                faCn = faCn,
                faCv = faCv
            )
        } catch (e: Exception) {
            LoginOutcome.Failure(
                message = e.localizedMessage ?: "Erreur réseau lors de la connexion à EcoleDirecte."
            )
        }
    }

    suspend fun submitDoubleAuthAnswer(
        identifiant: String,
        motdepasse: String,
        challenge: DoubleAuthChallenge,
        selectedOption: DoubleAuthOption
    ): LoginOutcome = withContext(Dispatchers.IO) {
        try {
            val payload = buildJsonObject {
                put("choix", selectedOption.rawBase64)
            }.toString()

            val body = FormBody.Builder()
                .add("data", payload)
                .build()

            val requestBuilder = Request.Builder()
                .url("${BASE_URL}connexion/doubleauth.awp?verbe=post&v=$API_VERSION")
                .post(body)
                .header("User-Agent", USER_AGENT)
                .header("Origin", ORIGIN)
                .header("Referer", REFERER)

            if (challenge.tempToken.isNotBlank()) {
                requestBuilder.header("X-Token", challenge.tempToken)
            }
            if (challenge.twoFaToken.isNotBlank()) {
                requestBuilder.header("2FA-Token", challenge.twoFaToken)
            }

            val responseBody = client.newCall(requestBuilder.build()).execute().use { resp ->
                resp.body?.string().orEmpty()
            }
            if (responseBody.isBlank()) {
                return@withContext LoginOutcome.Failure("Réponse vide lors de la validation QCM.")
            }

            val root = json.parseToJsonElement(responseBody).jsonObject
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            if (code != 200) {
                val msg = root["message"]?.jsonPrimitive?.contentOrNull
                    ?: "Réponse incorrecte à la question de sécurité (code $code)."
                return@withContext LoginOutcome.Failure(msg, code)
            }

            val dataObj = root["data"] as? JsonObject
            val cn = dataObj?.get("cn")?.jsonPrimitive?.contentOrNull.orEmpty()
            val cv = dataObj?.get("cv")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (cn.isBlank() || cv.isBlank()) {
                return@withContext LoginOutcome.Failure("Jeton de validation (cn/cv) manquant.")
            }

            // Fetch a fresh GTK token before final login because the first login.awp expired the previous GTK
            val freshGtk = fetchGtkToken()
            if (freshGtk.isBlank()) {
                return@withContext LoginOutcome.Failure(
                    "Impossible de renouveler le jeton GTK après validation QCM."
                )
            }

            performLoginPost(
                identifiant = identifiant,
                motdepasse = motdepasse,
                gtkToken = freshGtk,
                faCn = cn,
                faCv = cv
            )
        } catch (e: Exception) {
            LoginOutcome.Failure(
                message = e.localizedMessage ?: "Erreur lors de la double authentification."
            )
        }
    }

    suspend fun fetchTimetable(
        eleveId: Int,
        token: String,
        dateDebut: String,
        dateFin: String
    ): TimetableFetchOutcome = withContext(Dispatchers.IO) {
        try {
            val payload = buildJsonObject {
                put("dateDebut", dateDebut)
                put("dateFin", dateFin)
                put("avecTrous", false)
            }.toString()

            val body = FormBody.Builder()
                .add("data", payload)
                .build()

            val request = Request.Builder()
                .url("${BASE_URL}E/$eleveId/emploidutemps.awp?verbe=get&v=$API_VERSION")
                .post(body)
                .header("User-Agent", USER_AGENT)
                .header("Origin", ORIGIN)
                .header("Referer", REFERER)
                .header("X-Token", token)
                .build()

            val responseBody = client.newCall(request).execute().use { resp ->
                resp.body?.string().orEmpty()
            }
            if (responseBody.isBlank()) {
                return@withContext TimetableFetchOutcome.Failure("Réponse vide du serveur EcoleDirecte.")
            }

            val root = json.parseToJsonElement(responseBody).jsonObject
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            if (code == 520 || code == 525 || code == 505) {
                return@withContext TimetableFetchOutcome.TokenExpired
            }
            if (code != 200) {
                val msg = root["message"]?.jsonPrimitive?.contentOrNull
                    ?: "Erreur EcoleDirecte (code $code)."
                return@withContext TimetableFetchOutcome.Failure(msg, code)
            }

            val dataArray = root["data"] as? JsonArray ?: JsonArray(emptyList())
            val lessons = dataArray.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val start = obj.str("start_date")
                val end = obj.str("end_date")
                if (start.length < 10 || end.length < 10) return@mapNotNull null

                val matiere = obj.str("matiere").ifBlank { obj.str("text") }
                RemoteLesson(
                    id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                    subject = matiere.ifBlank { "Cours" },
                    codeMatiere = obj.str("codeMatiere"),
                    typeCours = obj.str("typeCours").ifBlank { "COURS" },
                    startDateTime = start,
                    endDateTime = end,
                    colorHex = obj.str("color"),
                    teacher = obj.str("prof"),
                    room = obj.str("salle"),
                    groupe = obj.str("groupe"),
                    isCancelled = obj.bool("isAnnule"),
                    isModified = obj.bool("isModifie")
                )
            }
            TimetableFetchOutcome.Success(lessons)
        } catch (e: Exception) {
            TimetableFetchOutcome.Failure(
                message = e.localizedMessage ?: "Erreur réseau lors de la lecture de l'emploi du temps."
            )
        }
    }

    private fun performLoginPost(
        identifiant: String,
        motdepasse: String,
        gtkToken: String,
        faCn: String,
        faCv: String
    ): LoginOutcome {
        val faArray = buildJsonArray {
            if (faCn.isNotBlank() && faCv.isNotBlank()) {
                add(
                    buildJsonObject {
                        put("cn", faCn)
                        put("cv", faCv)
                    }
                )
            }
        }
        val payload = buildJsonObject {
            put("identifiant", identifiant)
            put("motdepasse", motdepasse)
            put("isReLogin", false)
            put("uuid", "")
            put("fa", faArray)
        }.toString()

        val body = FormBody.Builder()
            .add("data", payload)
            .build()

        val request = Request.Builder()
            .url("${BASE_URL}login.awp?v=$API_VERSION")
            .post(body)
            .header("User-Agent", USER_AGENT)
            .header("Origin", ORIGIN)
            .header("Referer", REFERER)
            .header("X-Gtk", gtkToken)
            .build()

        var headerXToken = ""
        var headerTwoFaToken = ""
        val responseBody = client.newCall(request).execute().use { resp ->
            headerXToken = resp.header("X-Token").orEmpty().trim()
            headerTwoFaToken = (resp.header("2FA-Token") ?: resp.header("2fa-token")).orEmpty().trim()
            resp.body?.string().orEmpty()
        }
        if (responseBody.isBlank()) {
            return LoginOutcome.Failure("Réponse vide d'EcoleDirecte.")
        }

        val root = json.parseToJsonElement(responseBody).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        val bodyToken = root["token"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val effectiveToken = bodyToken.ifBlank { headerXToken }
        val effectiveTwoFaToken = headerTwoFaToken.ifBlank { effectiveToken }

        if (code == 250) {
            val dataObj = root["data"] as? JsonObject
            val isTotp = dataObj?.get("totp")?.jsonPrimitive?.booleanOrNull == true
            if (isTotp) {
                return LoginOutcome.Failure(
                    "Ce compte utilise une double authentification TOTP (code à usage unique), non prise en charge pour la surveillance automatique.",
                    code
                )
            }
            return when (val challengeResult = fetchDoubleAuthQuestion(
                tempToken = effectiveToken,
                twoFaToken = effectiveTwoFaToken
            )) {
                is DoubleAuthFetchResult.Success -> LoginOutcome.NeedsDoubleAuth(challengeResult.challenge)
                is DoubleAuthFetchResult.Error -> LoginOutcome.Failure(
                    challengeResult.message,
                    challengeResult.code
                )
            }
        }

        if (code != 200 || effectiveToken.isBlank()) {
            val msg = root["message"]?.jsonPrimitive?.contentOrNull
                ?: "Identifiant ou mot de passe incorrect (code $code)."
            return LoginOutcome.Failure(msg, code)
        }

        val dataObj = root["data"] as? JsonObject
        val accounts = dataObj?.get("accounts") as? JsonArray ?: JsonArray(emptyList())
        val parsed = parseAccounts(accounts)
        if (parsed.eleves.isEmpty()) {
            val foundTypes = parsed.accountTypesSeen.joinToString(", ").ifBlank { "aucun" }
            return LoginOutcome.Failure(
                "Connexion réussie, mais aucun élève n'a été trouvé sur ce compte (types : $foundTypes)."
            )
        }

        return LoginOutcome.Success(
            token = effectiveToken,
            accountHolderName = parsed.holderName,
            accountType = parsed.accountType,
            eleves = parsed.eleves,
            faCn = faCn,
            faCv = faCv
        )
    }

    private fun fetchDoubleAuthQuestion(
        tempToken: String,
        twoFaToken: String
    ): DoubleAuthFetchResult {
        val body = FormBody.Builder()
            .add("data", "{}")
            .build()

        val requestBuilder = Request.Builder()
            .url("${BASE_URL}connexion/doubleauth.awp?verbe=get&v=$API_VERSION")
            .post(body)
            .header("User-Agent", USER_AGENT)
            .header("Origin", ORIGIN)
            .header("Referer", REFERER)

        if (tempToken.isNotBlank()) {
            requestBuilder.header("X-Token", tempToken)
        }
        if (twoFaToken.isNotBlank()) {
            requestBuilder.header("2FA-Token", twoFaToken)
        }

        var httpCode = -1
        var respHeaderToken = ""
        var respHeaderTwoFa = ""
        val responseBody = client.newCall(requestBuilder.build()).execute().use { resp ->
            httpCode = resp.code
            respHeaderToken = resp.header("X-Token").orEmpty().trim()
            respHeaderTwoFa = (resp.header("2FA-Token") ?: resp.header("2fa-token")).orEmpty().trim()
            resp.body?.string().orEmpty()
        }

        if (responseBody.isBlank()) {
            return DoubleAuthFetchResult.Error(
                "Impossible de charger la question de sécurité (HTTP $httpCode, réponse vide).",
                httpCode
            )
        }

        val root = runCatching { json.parseToJsonElement(responseBody).jsonObject }.getOrNull()
            ?: return DoubleAuthFetchResult.Error(
                "Réponse invalide lors du chargement de la question de sécurité (HTTP $httpCode).",
                httpCode
            )

        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 200) {
            val apiMsg = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val msg = if (apiMsg.isNotBlank()) {
                "Double authentification : $apiMsg (code $code)"
            } else {
                "Impossible de charger la question de sécurité (code $code)."
            }
            return DoubleAuthFetchResult.Error(msg, code)
        }

        val dataObj = root["data"] as? JsonObject
            ?: return DoubleAuthFetchResult.Error("Données du QCM absentes de la réponse EcoleDirecte.")
        val questionRaw = dataObj.str("question")
        val propsArray = dataObj["propositions"] as? JsonArray
            ?: return DoubleAuthFetchResult.Error("Propositions du QCM absentes de la réponse EcoleDirecte.")

        val options = propsArray.mapNotNull { elem ->
            val b64 = (elem as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            DoubleAuthOption(
                rawBase64 = b64,
                label = decodeBase64(b64)
            )
        }
        if (questionRaw.isBlank() || options.isEmpty()) {
            return DoubleAuthFetchResult.Error("La question de sécurité reçue est vide.")
        }

        val nextTempToken = root["token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifBlank { respHeaderToken }
            .ifBlank { tempToken }
        val nextTwoFaToken = respHeaderTwoFa.ifBlank { twoFaToken }

        return DoubleAuthFetchResult.Success(
            DoubleAuthChallenge(
                tempToken = nextTempToken,
                twoFaToken = nextTwoFaToken,
                question = decodeBase64(questionRaw),
                options = options
            )
        )
    }

    private fun fetchGtkToken(): String {
        val request = Request.Builder()
            .url("${BASE_URL}login.awp?gtk=1&v=$API_VERSION")
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Origin", ORIGIN)
            .header("Referer", REFERER)
            .build()

        client.newCall(request).execute().use { resp ->
            val fromJar = cookieJar.getCookieValue("GTK")
            if (fromJar.isNotBlank()) return fromJar

            for (header in resp.headers("Set-Cookie")) {
                val firstPart = header.substringBefore(";").trim()
                val eqIdx = firstPart.indexOf('=')
                if (eqIdx > 0) {
                    val name = firstPart.substring(0, eqIdx).trim()
                    val value = firstPart.substring(eqIdx + 1).trim()
                    if (name.equals("GTK", ignoreCase = true) && value.isNotBlank()) {
                        return value
                    }
                }
            }
        }
        return ""
    }

    private data class ParsedAccounts(
        val holderName: String,
        val accountType: String,
        val eleves: List<EleveProfile>,
        val accountTypesSeen: List<String>
    )

    private fun parseAccounts(accounts: JsonArray): ParsedAccounts {
        val eleves = mutableListOf<EleveProfile>()
        val typesSeen = mutableListOf<String>()
        var holderName = ""
        var accountType = ""

        for (elem in accounts) {
            val acc = elem as? JsonObject ?: continue
            val type = acc.str("typeCompte")
            if (type.isNotBlank()) typesSeen.add(type)

            val accPrenom = acc.str("prenom")
            val accNom = acc.str("nom")
            if (holderName.isBlank()) {
                holderName = listOf(accPrenom, accNom).filter { it.isNotBlank() }.joinToString(" ")
                accountType = type
            }

            val profile = acc["profile"] as? JsonObject
            val elevesArrays = listOfNotNull(
                profile?.get("eleves") as? JsonArray,
                acc["eleves"] as? JsonArray
            )

            var foundChildInAccount = false
            for (arr in elevesArrays) {
                for (childElem in arr) {
                    val child = childElem as? JsonObject ?: continue
                    val id = child["id"]?.jsonPrimitive?.intOrNull
                        ?: child["idEleve"]?.jsonPrimitive?.intOrNull
                        ?: continue
                    val classeElem = child["classe"]
                    val classeLibelle = when (classeElem) {
                        is JsonObject -> classeElem.str("libelle").ifBlank { classeElem.str("code") }
                        is JsonPrimitive -> classeElem.contentOrNull.orEmpty()
                        else -> ""
                    }
                    eleves.add(
                        EleveProfile(
                            id = id,
                            prenom = child.str("prenom"),
                            nom = child.str("nom"),
                            classeLibelle = classeLibelle
                        )
                    )
                    foundChildInAccount = true
                }
            }

            if (!foundChildInAccount && type.equals("E", ignoreCase = true)) {
                val id = acc["id"]?.jsonPrimitive?.intOrNull
                    ?: acc["idEleve"]?.jsonPrimitive?.intOrNull
                    ?: continue
                val classeElem = profile?.get("classe") ?: acc["classe"]
                val classeLibelle = when (classeElem) {
                    is JsonObject -> classeElem.str("libelle").ifBlank { classeElem.str("code") }
                    is JsonPrimitive -> classeElem.contentOrNull.orEmpty()
                    else -> ""
                }
                eleves.add(
                    EleveProfile(
                        id = id,
                        prenom = accPrenom,
                        nom = accNom,
                        classeLibelle = classeLibelle
                    )
                )
            }
        }

        return ParsedAccounts(
            holderName = holderName,
            accountType = accountType,
            eleves = eleves.distinctBy { it.id },
            accountTypesSeen = typesSeen.distinct()
        )
    }

    private fun decodeBase64(value: String): String {
        if (value.isBlank()) return ""
        return runCatching { base64Decoder(value) }.getOrDefault(value)
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.bool(key: String): Boolean {
        val prim = this[key] as? JsonPrimitive ?: return false
        return prim.booleanOrNull ?: (prim.contentOrNull == "true" || prim.intOrNull == 1)
    }

    private val JsonPrimitive.contentOrNull: String?
        get() = if (isString) content else content.takeIf { it != "null" }

    companion object {
        private const val BASE_URL = "https://api.ecoledirecte.com/v3/"
        private const val API_VERSION = "4.100.4"
        private const val ORIGIN = "https://www.ecoledirecte.com"
        private const val REFERER = "https://www.ecoledirecte.com/"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private fun decodeAndroidBase64(value: String): String {
            val decodedBytes = Base64.decode(value, Base64.DEFAULT)
            return String(decodedBytes, StandardCharsets.UTF_8)
        }

        fun defaultOkHttpClient(cookieJar: CookieJar = InMemoryCookieJar()): OkHttpClient {
            return OkHttpClient.Builder()
                .cookieJar(cookieJar)
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
