package photosync.app.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/** Насколько приложению разрешён доступ к медиафайлам. */
enum class MediaAccess { FULL, PARTIAL, NONE }

/** Полный доступ — выданы READ_MEDIA_IMAGES, READ_MEDIA_VIDEO и ACCESS_MEDIA_LOCATION. */
fun mediaAccess(context: Context): MediaAccess {
    fun granted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    val images = granted(Manifest.permission.READ_MEDIA_IMAGES)
    val video = granted(Manifest.permission.READ_MEDIA_VIDEO)
    val location = granted(Manifest.permission.ACCESS_MEDIA_LOCATION)
    val visualUserSelected = granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    return when {
        images && video && location -> MediaAccess.FULL
        visualUserSelected || images || video -> MediaAccess.PARTIAL
        else -> MediaAccess.NONE
    }
}
