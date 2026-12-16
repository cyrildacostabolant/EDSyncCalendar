package com.example.data.remote

import com.example.data.local.EleveProfile

data class DoubleAuthOption(
    val rawBase64: String,
    val label: String
)

data class DoubleAuthChallenge(
    val tempToken: String,
    val twoFaToken: String,
    val question: String,
    val options: List<DoubleAuthOption>
)

sealed class LoginOutcome {
    data class Success(
        val token: String,
        val accountHolderName: String,
        val accountType: String,
        val eleves: List<EleveProfile>,
        val faCn: String = "",
        val faCv: String = ""
    ) : LoginOutcome()

    data class NeedsDoubleAuth(
        val challenge: DoubleAuthChallenge
    ) : LoginOutcome()

    data class Failure(
        val message: String,
        val code: Int = -1
    ) : LoginOutcome()
}

data class RemoteLesson(
    val id: Long,
    val subject: String,
    val codeMatiere: String,
    val typeCours: String,
    val startDateTime: String,
    val endDateTime: String,
    val colorHex: String,
    val teacher: String,
    val room: String,
    val groupe: String,
    val isCancelled: Boolean,
    val isModified: Boolean
)

sealed class TimetableFetchOutcome {
    data class Success(val lessons: List<RemoteLesson>) : TimetableFetchOutcome()
    data object TokenExpired : TimetableFetchOutcome()
    data class Failure(val message: String, val code: Int = -1) : TimetableFetchOutcome()
}
