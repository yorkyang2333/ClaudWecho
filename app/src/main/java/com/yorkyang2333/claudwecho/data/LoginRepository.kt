package com.yorkyang2333.claudwecho.data

import com.yorkyang2333.claudwecho.data.api.NeteaseApi
import com.yorkyang2333.claudwecho.data.api.parseQrCookies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar

class LoginRepository(private val api: NeteaseApi, private val cookieJar: CookieJar) {
    suspend fun getQrCodeData(): Pair<String, String>? = withContext(Dispatchers.IO) {
        try {
            val keyRes = api.getQrKey()
            if (keyRes.code == 200) {
                val key = keyRes.data.unikey
                val qrRes = api.createQr(key)
                if (qrRes.code == 200) {
                    return@withContext Pair(key, qrRes.data.qrimg)
                }
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    suspend fun checkQrStatus(key: String): Int? = withContext(Dispatchers.IO) {
        try {
            val response = api.checkQr(key)
            val body = response.body() ?: return@withContext null
            if (body.code == 803 && !body.cookie.isNullOrBlank()) {
                val url = response.raw().request.url
                val headerCookieNames = Cookie.parseAll(url, response.headers()).map { it.name }.toSet()
                val bodyCookies = parseQrCookies(url, body.cookie).filterNot { it.name in headerCookieNames }
                if (bodyCookies.isNotEmpty()) cookieJar.saveFromResponse(url, bodyCookies)
            }
            body.code
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    suspend fun hasAuthenticatedSession(): Boolean? = withContext(Dispatchers.IO) {
        try {
            api.getLoginStatus().data.profile != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
    
    suspend fun loginWithPhone(phone: String, password: String): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        try {
            val res = api.loginCellphonePassword(phone, password)
            Pair(res.code == 200, res.message)
        } catch (e: retrofit2.HttpException) {
            var errorMsg: String? = null
            try {
                val errorBody = e.response()?.errorBody()?.string()
                if (errorBody != null) {
                    val json = org.json.JSONObject(errorBody)
                    errorMsg = json.optString("message", null) ?: json.optString("msg", null)
                }
            } catch (ignored: Exception) {}
            Pair(false, errorMsg)
        } catch (e: Exception) {
            Pair(false, null)
        }
    }

    suspend fun sendCaptcha(phone: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val res = api.sendCaptcha(phone)
            res.code == 200
        } catch (e: Exception) {
            false
        }
    }

    suspend fun loginWithCaptcha(phone: String, captcha: String): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        try {
            val res = api.loginCellphoneCaptcha(phone, captcha)
            Pair(res.code == 200, res.message)
        } catch (e: retrofit2.HttpException) {
            var errorMsg: String? = null
            try {
                val errorBody = e.response()?.errorBody()?.string()
                if (errorBody != null) {
                    val json = org.json.JSONObject(errorBody)
                    errorMsg = json.optString("message", null) ?: json.optString("msg", null)
                }
            } catch (ignored: Exception) {}
            Pair(false, errorMsg)
        } catch (e: Exception) {
            Pair(false, null)
        }
    }

    suspend fun logout(): Boolean = withContext(Dispatchers.IO) {
        try {
            api.logout()
            true
        } catch (e: Exception) {
            false
        }
    }
}
