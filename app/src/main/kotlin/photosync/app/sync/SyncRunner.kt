package photosync.app.sync

import android.util.Log
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Clock
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import photosync.app.settings.SettingsStore
import photosync.core.CloudTarget
import photosync.core.MediaItem
import photosync.core.MediaSource
import photosync.core.PiArchiveTarget
import photosync.core.PiClient
import photosync.core.StopReason
import photosync.core.SyncEngine
import photosync.core.SyncReport
import photosync.core.SyncStore

/**
 * Один проход синхронизации: берёт настройки, запускает блокирующий [SyncEngine] на [io]
 * и сохраняет итог. Отмена корутины обрывает текущий запрос и чтение файла,
 * итог прерванного прохода тоже сохраняется.
 */
class SyncRunner(
    private val settingsStore: SettingsStore,
    private val statusStore: SyncStatusStore,
    private val store: () -> SyncStore,
    private val source: MediaSource,
    private val httpClient: OkHttpClient,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val cloudFactory: ((OkHttpClient, () -> Boolean) -> CloudTarget)? = null,
    private val log: (String, String) -> Unit = { _, _ -> },
) {

    suspend fun run(): SyncStatus {
        var report: SyncReport? = null
        val status = try {
            pass { report = it }
        } catch (e: CancellationException) {
            report?.let {
                val status = cancelledStatus(it)
                save(status)
                logSummary(status)
            }
            throw e
        } catch (e: SecurityException) {
            finished(RunResult.NO_MEDIA_ACCESS)
        } catch (e: IOException) {
            finished(RunResult.MEDIA_UNAVAILABLE)
        } catch (e: Exception) {
            // Только имя класса: в сообщении может оказаться адрес Pi.
            Log.e(TAG, "Проход не удался: ${e.javaClass.name}")
            finished(RunResult.FAILED)
        }
        save(status)
        logSummary(status)
        return status
    }

    /** Итог прохода одной строкой журнала отладки. */
    private fun logSummary(status: SyncStatus) {
        log(
            "Runner",
            "итог result=${status.result}, sentToPi=${status.sentToPi}, " +
                "sentToDrive=${status.sentToDrive}, alreadyThere=${status.alreadyThere}, " +
                "failed=${status.failed}, waiting=${status.waiting}, " +
                "ping=${status.ping}, stop=${status.stop}",
        )
    }

    /** Сам проход. [onReport] получает отчёт раньше, чем проверится отмена. */
    private suspend fun pass(onReport: (SyncReport) -> Unit): SyncStatus {
        val appSettings = settingsStore.settings.first()
        val settings = appSettings.toSyncSettings()
        val piConfig = settingsStore.piConfig()
        val driveState = when {
            !appSettings.driveEnabled -> "выключен"
            appSettings.driveNeedsSignIn -> "нужен вход"
            else -> "включён"
        }
        log(
            "Runner",
            "цель=${appSettings.target}, Drive через ${appSettings.driveAfterDays} дн., " +
                "папок=${appSettings.folders.size}, Pi настроен=${appSettings.isPiConfigured}, " +
                "Drive=$driveState, зарядка=${appSettings.requireCharging}",
        )

        val stopped = AtomicBoolean()
        val calls = Dispatcher()
        val client = httpClient.newBuilder()
            .dispatcher(calls)
            .addInterceptor { chain ->
                if (stopped.get()) throw IOException("Проход остановлен")
                chain.proceed(chain.request())
            }
            .build()
        val cloud = if (appSettings.driveEnabled && !appSettings.driveNeedsSignIn && cloudFactory != null) {
            cloudFactory.invoke(client, stopped::get)
        } else {
            null
        }
        if (settings == null || (piConfig == null && cloud == null)) {
            log("Runner", "не настроен")
            return finished(RunResult.NOT_CONFIGURED)
        }

        return coroutineScope {
            // Движок блокирующий и об отмене корутины не знает: следит отдельная корутина.
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    stopped.set(true)
                    calls.cancelAll()
                }
            }
            try {
                withContext(io) {
                    val engine = SyncEngine(
                        source = StoppableSource(source, stopped),
                        store = store(),
                        pi = piConfig?.let { PiArchiveTarget(PiClient(it, client)) },
                        cloud = cloud,
                        clock = clock,
                        isStopped = stopped::get,
                        log = { m -> log("Engine", m) },
                    )
                    engine.run(settings).also(onReport).toStatus(clock.millis())
                }
            } finally {
                watcher.cancel()
            }
        }
    }

    private fun finished(result: RunResult) = SyncStatus(clock.millis(), result)

    /** Отмена могла прийти, когда всё уже отправлено: тогда проход остаётся успешным. */
    private fun cancelledStatus(report: SyncReport): SyncStatus {
        val status = report.toStatus(clock.millis())
        return if (report.waiting == 0) status else status.copy(stop = StopReason.CANCELLED)
    }

    /** Итог записывается, даже если корутину уже отменили. */
    private suspend fun save(status: SyncStatus) {
        withContext(NonCancellable) { statusStore.save(status) }
    }

    /** Обрывает чтение файла после остановки: хеш большого видео считается долго. */
    private class StoppableSource(
        private val delegate: MediaSource,
        private val stopped: AtomicBoolean,
    ) : MediaSource by delegate {

        override fun open(item: MediaItem): InputStream = object : FilterInputStream(delegate.open(item)) {
            override fun read(): Int {
                checkStopped()
                return super.read()
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                checkStopped()
                return super.read(b, off, len)
            }
        }

        private fun checkStopped() {
            if (stopped.get()) throw IOException("Проход остановлен")
        }
    }

    private companion object {
        const val TAG = "SyncRunner"
    }
}
