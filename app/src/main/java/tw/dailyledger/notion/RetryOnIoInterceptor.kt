package tw.dailyledger.notion

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * 網路層失敗（逾時、連線中斷、DNS）時自動重試 Notion 請求，依序等 1、2、4、8、16 秒，最多 5 次。
 * 只重試重複送出也不會多做事的請求：讀取、更新頁面屬性、查詢資料來源；建立資料庫等請求不重試。
 */
class RetryOnIoInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val safe = isSafeToRetry(request)
        var attempt = 0
        while (true) {
            try {
                return chain.proceed(request)
            } catch (e: IOException) {
                if (!safe || attempt >= MAX_RETRIES || chain.call().isCanceled()) throw e
                try {
                    Thread.sleep(minOf(1000L shl attempt, 16_000L))
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
                attempt++
            }
        }
    }

    private fun isSafeToRetry(r: Request): Boolean = when (r.method) {
        "GET", "PATCH" -> true
        "POST" -> r.url.encodedPath.endsWith("/query")
        else -> false
    }

    private companion object {
        const val MAX_RETRIES = 5
    }
}
