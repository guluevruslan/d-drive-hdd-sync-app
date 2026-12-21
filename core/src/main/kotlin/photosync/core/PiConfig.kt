package photosync.core

import okhttp3.HttpUrl

/** Настройки подключения к домашнему Pi: адрес, токен и запомненный archive-id. */
class PiConfig(
    val baseUrl: HttpUrl,
    val token: String,
    val archiveId: String,
) {
    /** Токен намеренно не попадает в строковое представление. */
    override fun toString(): String =
        "PiConfig(baseUrl=$baseUrl, archiveId=$archiveId)"
}
