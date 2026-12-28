package echo.music.iad1tya.echomusic.updater

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

private const val RELEASES_BASE_URL = "https://github.com/EchoMusicApp/Echo-Music/releases"
private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

enum class ApkInstallPermissionState {
  GRANTED,
  NEEDS_USER_PERMISSION,
  UNSUPPORTED,
}

enum class ApkInstallAttemptResult {
  FILE_MISSING,
  PERMISSION_REQUIRED_SETTINGS_OPENED,
  PERMISSION_SETTINGS_UNAVAILABLE,
  IN_APP_INSTALL_UNSUPPORTED,
  INSTALLER_LAUNCH_FAILED,
  LAUNCHED_INSTALLER,
}

fun hasRequestInstallPackagesPermission(context: Context): Boolean {
  return try {
    val packageManager = context.packageManager
    val packageInfo =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getPackageInfo(
          context.packageName,
          PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
        )
      } else {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
      }
    val permissions = packageInfo?.requestedPermissions
    permissions?.contains(Manifest.permission.REQUEST_INSTALL_PACKAGES) == true
  } catch (_: PackageManager.NameNotFoundException) {
    false
  } catch (_: SecurityException) {
    false
  } catch (_: RuntimeException) {
    false
  }
}

@SuppressLint("NewApi")
fun getApkInstallPermissionState(
  context: Context,
  sdkInt: Int = Build.VERSION.SDK_INT,
): ApkInstallPermissionState {
  if (!hasRequestInstallPackagesPermission(context)) {
    return ApkInstallPermissionState.UNSUPPORTED
  }
  if (sdkInt < Build.VERSION_CODES.O) {
    return ApkInstallPermissionState.GRANTED
  }
  return try {
    if (context.packageManager.canRequestPackageInstalls()) {
      ApkInstallPermissionState.GRANTED
    } else {
      ApkInstallPermissionState.NEEDS_USER_PERMISSION
    }
  } catch (_: SecurityException) {
    ApkInstallPermissionState.UNSUPPORTED
  } catch (_: Exception) {
    ApkInstallPermissionState.UNSUPPORTED
  }
}

fun isInAppApkInstallSupported(
  context: Context,
  sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = getApkInstallPermissionState(context, sdkInt) != ApkInstallPermissionState.UNSUPPORTED

fun buildReleasePageUrl(version: String?): String {
  val trimmedVersion = version?.trim()
  return if (trimmedVersion.isNullOrEmpty()) {
    "$RELEASES_BASE_URL/latest"
  } else {
    "$RELEASES_BASE_URL/tag/${Uri.encode(trimmedVersion)}"
  }
}

@SuppressLint("InlinedApi")
fun installApkWithResult(
  context: Context,
  file: File,
  sdkInt: Int = Build.VERSION.SDK_INT,
): ApkInstallAttemptResult {
  if (!file.exists() || !file.isFile) {
    return ApkInstallAttemptResult.FILE_MISSING
  }

  return when (getApkInstallPermissionState(context, sdkInt)) {
    ApkInstallPermissionState.UNSUPPORTED -> ApkInstallAttemptResult.IN_APP_INSTALL_UNSUPPORTED
    ApkInstallPermissionState.NEEDS_USER_PERMISSION -> {
      val settingsIntent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
          data = Uri.parse("package:${context.packageName}")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      try {
        context.startActivity(settingsIntent)
        ApkInstallAttemptResult.PERMISSION_REQUIRED_SETTINGS_OPENED
      } catch (_: ActivityNotFoundException) {
        ApkInstallAttemptResult.PERMISSION_SETTINGS_UNAVAILABLE
      } catch (_: SecurityException) {
        ApkInstallAttemptResult.PERMISSION_SETTINGS_UNAVAILABLE
      } catch (_: Exception) {
        ApkInstallAttemptResult.PERMISSION_SETTINGS_UNAVAILABLE
      }
    }
    ApkInstallPermissionState.GRANTED -> {
      try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
        val installIntent =
          Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        ContextCompat.startActivity(context, installIntent, null)
        ApkInstallAttemptResult.LAUNCHED_INSTALLER
      } catch (_: IllegalArgumentException) {
        ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED
      } catch (_: ActivityNotFoundException) {
        ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED
      } catch (_: SecurityException) {
        ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED
      } catch (_: Exception) {
        ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED
      }
    }
  }
}
