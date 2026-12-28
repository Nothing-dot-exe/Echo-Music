package echo.music.iad1tya.updater

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.robolectric.RuntimeEnvironment
import echo.music.iad1tya.BuildConfig
import echo.music.iad1tya.MainActivity
import echo.music.iad1tya.echomusic.updater.ApkInstallAttemptResult
import echo.music.iad1tya.echomusic.updater.ApkInstallPermissionState
import echo.music.iad1tya.echomusic.updater.downloadmanager.DownloadNotificationManager
import echo.music.iad1tya.echomusic.updater.getApkInstallPermissionState
import echo.music.iad1tya.echomusic.updater.hasRequestInstallPackagesPermission
import echo.music.iad1tya.echomusic.updater.installApk
import echo.music.iad1tya.echomusic.updater.installApkWithResult
import echo.music.iad1tya.echomusic.updater.isInAppApkInstallSupported
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager

@RunWith(RobolectricTestRunner::class)
@Config(
  application = Application::class,
  sdk = [26, 28, 33, 35],
  shadows = [UpdaterInstallFallbackTest.FallbackPackageManagerShadow::class],
)
class UpdaterInstallFallbackTest {

  private lateinit var app: Application
  private lateinit var validApkFile: File
  private lateinit var unmappedApkFile: File
  private lateinit var missingApkFile: File

  @Before
  fun setUp() {
    FallbackPackageManagerShadow.reset()
    app = RuntimeEnvironment.getApplication()
    validApkFile = File(app.cacheDir, "EchoMusic-update.apk").apply { writeText("apk-bytes") }
    unmappedApkFile = File(app.filesDir, "EchoMusic-unmapped.apk").apply { writeText("apk-bytes") }
    missingApkFile = File(app.cacheDir, "EchoMusic-missing.apk").apply { delete() }
  }

  @After
  fun tearDown() {
    FallbackPackageManagerShadow.reset()
    validApkFile.delete()
    unmappedApkFile.delete()
    missingApkFile.delete()
  }

  @Test
  fun mergedManifestReflectsBuildVariantInstallCapabilityWithoutCrashing() {
    if (!BuildConfig.CAST_AVAILABLE) {
      assertFalse(hasRequestInstallPackagesPermission(app))
      assertEquals(ApkInstallPermissionState.UNSUPPORTED, getApkInstallPermissionState(app))
      assertFalse(isInAppApkInstallSupported(app))
      assertEquals(
        ApkInstallAttemptResult.IN_APP_INSTALL_UNSUPPORTED,
        installApkWithResult(app, validApkFile),
      )
      assertFalse(installApk(app, validApkFile))
      assertEquals(0, FallbackPackageManagerShadow.canRequestPackageInstallsCallCount)
    } else {
      assertTrue(hasRequestInstallPackagesPermission(app))
    }
  }

  @Test
  fun downloadCompletePendingIntentFallsBackToMainActivityWhenUnsupportedOrInvalidFile() {
    setRequestedPermissions(emptyArray())
    for (sdkInt in listOf(26, 28, 33, 35, 36)) {
      val pendingIntent =
        DownloadNotificationManager.createDownloadCompletePendingIntent(
          context = app,
          version = "1.4.13",
          filePath = validApkFile.absolutePath,
          sdkInt = sdkInt,
        )
      assertMainActivityFallbackIntent(pendingIntent)
    }
    assertEquals(0, FallbackPackageManagerShadow.canRequestPackageInstallsCallCount)

    setRequestedPermissions(arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES))
    FallbackPackageManagerShadow.canRequestPackageInstallsOverride = {
      throw SecurityException("Need to declare android.permission.REQUEST_INSTALL_PACKAGES")
    }
    assertMainActivityFallbackIntent(
      DownloadNotificationManager.createDownloadCompletePendingIntent(
        context = app,
        version = "1.4.13",
        filePath = validApkFile.absolutePath,
        sdkInt = 36,
      ),
    )

    FallbackPackageManagerShadow.canRequestPackageInstallsOverride = { true }
    assertMainActivityFallbackIntent(
      DownloadNotificationManager.createDownloadCompletePendingIntent(
        context = app,
        version = "1.4.13",
        filePath = missingApkFile.absolutePath,
        sdkInt = 36,
      ),
    )
    assertMainActivityFallbackIntent(
      DownloadNotificationManager.createDownloadCompletePendingIntent(
        context = app,
        version = "1.4.13",
        filePath = unmappedApkFile.absolutePath,
        sdkInt = 36,
      ),
    )
  }

  @Test
  fun downloadCompletePendingIntentUsesPackageInstallerWhenSupportedAndFileMapped() {
    setRequestedPermissions(arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES))
    FallbackPackageManagerShadow.canRequestPackageInstallsOverride = { true }

    val pendingIntent =
      DownloadNotificationManager.createDownloadCompletePendingIntent(
        context = app,
        version = "1.4.13",
        filePath = validApkFile.absolutePath,
        sdkInt = 36,
      )

    val savedIntent = Shadows.shadowOf(pendingIntent).savedIntent
    assertEquals(Intent.ACTION_VIEW, savedIntent.action)
    assertEquals("application/vnd.android.package-archive", savedIntent.type)
    assertEquals("content", savedIntent.data?.scheme)
    assertEquals("${app.packageName}.FileProvider", savedIntent.data?.authority)
    assertTrue(savedIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
  }

  @Test
  fun downloadNotificationManagerMethodsBeforeInitializeAreSafeNoOps() {
    resetNotificationManagerSingleton()

    DownloadNotificationManager.showDownloadComplete("1.4.13", validApkFile.absolutePath)
    DownloadNotificationManager.showDownloadFailed("1.4.13", "Network error")
    DownloadNotificationManager.cancelNotification()
  }

  @Test
  fun showDownloadCompletePostsNotificationWithAppropriateContentIntent() {
    DownloadNotificationManager.initialize(app)
    val notificationManager =
      app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    setRequestedPermissions(emptyArray())
    DownloadNotificationManager.showDownloadComplete("1.4.13", validApkFile.absolutePath)
    val fallbackNotification =
      Shadows.shadowOf(notificationManager)
        .getNotification(DownloadNotificationManager.NOTIFICATION_ID)
    assertNotNull(fallbackNotification)
    assertMainActivityFallbackIntent(fallbackNotification.contentIntent)

    setRequestedPermissions(arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES))
    FallbackPackageManagerShadow.canRequestPackageInstallsOverride = { true }
    DownloadNotificationManager.showDownloadComplete("1.4.13", validApkFile.absolutePath)
    val installerNotification =
      Shadows.shadowOf(notificationManager)
        .getNotification(DownloadNotificationManager.NOTIFICATION_ID)
    assertNotNull(installerNotification)
    val savedIntent = Shadows.shadowOf(installerNotification.contentIntent).savedIntent
    assertEquals(Intent.ACTION_VIEW, savedIntent.action)
    assertEquals("application/vnd.android.package-archive", savedIntent.type)
  }

  private fun assertMainActivityFallbackIntent(pendingIntent: PendingIntent) {
    val shadowPendingIntent = Shadows.shadowOf(pendingIntent)
    assertTrue(shadowPendingIntent.isActivityIntent)
    val savedIntent = shadowPendingIntent.savedIntent
    assertEquals(MainActivity.ACTION_OPEN_UPDATE, savedIntent.action)
    assertEquals(MainActivity::class.java.name, savedIntent.component?.className)
  }

  private fun setRequestedPermissions(permissions: Array<String>) {
    val packageInfo =
      Shadows.shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
    packageInfo.requestedPermissions = permissions
  }

  private fun resetNotificationManagerSingleton() {
    listOf("appContext", "notificationManager").forEach { fieldName ->
      val field =
        DownloadNotificationManager::class.java.getDeclaredField(fieldName).apply {
          isAccessible = true
        }
      field.set(DownloadNotificationManager, null)
    }
  }

  @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
  class FallbackPackageManagerShadow : ShadowApplicationPackageManager() {
    @Implementation(minSdk = Build.VERSION_CODES.O)
    override fun canRequestPackageInstalls(): Boolean {
      canRequestPackageInstallsCallCount++
      return canRequestPackageInstallsOverride?.invoke() ?: super.canRequestPackageInstalls()
    }

    companion object {
      var canRequestPackageInstallsCallCount: Int = 0
      var canRequestPackageInstallsOverride: (() -> Boolean)? = null

      fun reset() {
        canRequestPackageInstallsCallCount = 0
        canRequestPackageInstallsOverride = null
      }
    }
  }
}
