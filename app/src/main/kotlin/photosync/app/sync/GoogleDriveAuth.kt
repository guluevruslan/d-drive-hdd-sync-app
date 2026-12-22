package photosync.app.sync

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import photosync.core.CloudStoppedException
import photosync.core.DriveAuth

const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"

/** Запрос токена только для файлов, созданных приложением (scope drive.file). */
fun driveAuthorizationRequest(): AuthorizationRequest = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
    .build()

private const val AUTH_TIMEOUT_SECONDS = 30L

/**
 * Токен Google Drive через AuthorizationClient. Вызывается из фонового потока прохода.
 * Если Google требует вход или согласие, сообщает об этом [onSignInRequired] и
 * останавливает проход по Drive. Токен не логируется и не попадает в исключения.
 */
class GoogleDriveAuth(
    context: Context,
    private val onSignInRequired: () -> Unit,
) : DriveAuth {

    private val appContext: Context = context.applicationContext ?: context

    override fun token(): String {
        val client = Identity.getAuthorizationClient(appContext)
        val result: AuthorizationResult = try {
            Tasks.await(client.authorize(driveAuthorizationRequest()), AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw CloudStoppedException("Drive: авторизация недоступна")
        } catch (e: TimeoutException) {
            throw CloudStoppedException("Drive: авторизация недоступна")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Drive: ожидание авторизации прервано")
        }
        val token = if (result.hasResolution()) null else result.accessToken
        if (token.isNullOrEmpty()) {
            onSignInRequired()
            throw CloudStoppedException("Drive: нужен вход в Google")
        }
        return token
    }

    override fun invalidate(token: String) {
        try {
            val client = Identity.getAuthorizationClient(appContext)
            Tasks.await(
                client.clearToken(ClearTokenRequest.builder().setToken(token).build()),
                AUTH_TIMEOUT_SECONDS,
                TimeUnit.SECONDS,
            )
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
        }
    }
}
