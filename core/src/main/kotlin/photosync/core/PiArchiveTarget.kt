package photosync.core

import java.io.InputStream

/** Архив на Pi поверх HTTP-клиента: имя, лучшее время и размер берутся из файла. */
class PiArchiveTarget(private val client: PiClient) : ArchiveTarget {

    override fun ping(): PingResult = client.ping()

    override fun exists(sha256: String): Boolean = client.exists(sha256)

    override fun upload(sha256: String, item: MediaItem, open: () -> InputStream) {
        client.upload(sha256, item.name, item.bestTimeMillis, item.size, open)
    }
}
