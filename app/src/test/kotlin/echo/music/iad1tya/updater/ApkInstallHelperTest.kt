package echo.music.iad1tya.updater

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import org.robolectric.RuntimeEnvironment
import echo.music.iad1tya.echomusic.updater.ApkInstallAttemptResult
import echo.music.iad1tya.echomusic.updater.ApkInstallPermissionState
import echo.music.iad1tya.echomusic.updater.buildReleasePageUrl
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
  shadows = [ApkInstallHelperTest.ControlledApplicationPackageManagerShadow::class],
)
class ApkInstallHelperTest {

  private lateinit var app: Application
  private lateinit var validApkFile: File
  private lateinit var unmappedApkFile: File
  private lateinit var missingApkFile: File

  @Before
  fun setUp() {
    ControlledApplicationPackageManagerShadow.reset()
    app = RuntimeEnvironment.getApplication()
    validApkFile = File(app.cacheDir, "EchoMusic-test.apk").apply { writeText("apk-bytes") }
    unmappedApkFile = File(app.filesDir, "EchoMusic-unmapped.apk").apply { writeText("apk-bytes") }
    missingApkFile = File(app.cacheDir, "EchoMusic-missing.apk").apply { delete() }
  }

  @After
  fun tearDown() {
    ControlledApplicationPackageManagerShadow.reset()
    validApkFile.delete()
    unmappedApkFile.delete()
    missingApkFile.delete()
  }

  @Test
  fun missingRequestInstallPermissionReturnsUnsupportedWithoutCallingCanRequestPackageInstalls() {
    setRequestedPermissions(emptyArray())
    ControlledApplicationPackageManagerShadow.canRequestPackageInstallsOverride = {
      throw AssertionError("canRequestPackageInstalls() must not be invoked without permission")
    }
    val context = RecordingContext(app)

    for (sdkInt in listOf(26, 28, 33, 35, 36)) {
      assertFalse(hasRequestInstallPackagesPermission(context))
      assertEquals(
        ApkInstallPermissionState.UNSUPPORTED,
        getApkInstallPermissionState(context, sdkInt),
      )
      assertFalse(isInAppApkInstallSupported(context, sdkInt))
      assertEquals(
        ApkInstallAttemptResult.IN_APP_INSTALL_UNSUPPORTED,
        installApkWithResult(context, validApkFile, sdkInt),
      )
    }

    assertFalse(installApk(context, validApkFile))
    assertEquals(0, ControlledApplicationPackageManagerShadow.canRequestPackageInstallsCallCount)
    assertTrue(context.startedIntents.isEmpty())
  }

  @Test
  fun canRequestPackageInstallsSecurityExceptionReturnsUnsupportedWithoutCrashing() {
    setRequestedPermissions(arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES))
    ControlledApplicationPackageManagerShadow.canRequestPackageInstallsOverride = {
      throw SecurityException("Need to declare android.permission.REQUEST_INSTALL_PACKAGES")
    }
    val context = RecordingContext(app)

    assertTrue(hasRequestInstallPackagesPermission(context))
    assertEquals(
      ApkInstallPermissionState.UNSUPPORTED,
      getApkInstallPermissionState(context, sdkInt = 36),
    )
    assertFalse(isInAppApkInstallSupported(context, sdkInt = 36))
    assertEquals(
      ApkInstallAttemptResult.IN_APP_INSTALL_UNSUPPORTED,
      installApkWithResult(context, validApkFile, sdkInt = 36),
    )
    assertFalse(installApk(context, validApkFile))
    assertTrue(ControlledApplicationPackageManagerShadow.canRequestPackageInstallsCallCount > 0)
    assertTrue(context.startedIntents.isEmpty())
  }

  @Test
  fun declaredPermissionDeniedByUserRedirectsToUnknownSourcesSettingsOnApi26Plus() {
    setRequestedPermissions(arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES))
    ControlledApplicationPackageManagerShadow.canRequestPackageInstallsOverride = { false }
    val context = RecordingContext(app)

    assertEquals(
      ApkInstallPermissionState.GRANTED,
      getApkInstallPermissionState(context, sdkInt = 25),
    )
    assertEquals(0, ControlledApplicationPackageManagerShadow.canRequestPackageInstallsCallCount)

    for (sdkInt in listOf(26, 28, 33, 35, 36)) {
      context.startedIntents.clear()
      assertEquals(
        ApkInstallPermissionState.NEEDS_USER_PERMISSION,
        getApkInstallPermissionState(context, sdkInt),
      )
      assertTrue(isInAppApkInstallSupported(context, sdkInt))
      assertEquals(
        ApkInstallAttemptResult.PERMISSION_REQUIRED_SETTINGS_OPENED,
        installApkWithResult(context, validApkFile, sdkInt),
      )
      assertEquals(1, context.startedIntents.size)
      val launched = context.startedIntents.single()
      assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, launched.action)
      assertEquals(Uri.parse("package:${context.packageName}"), launched.data)
      assertTrue(launched.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    assertFalse(installApk(context, validApkFile))
  }

  @Test
  fun settingsLaunchFailureReturnsUnavailableWithoutThrowing() {
    setRequestedPermissions(arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES))
    ControlledApplicationPackageManagerShadow.canRequestPackageInstallsOverride = { false }

    val activityNotFoundContext = RecordingContext(app, ActivityNotFoundException("No settings"))
    assertEquals(
      ApkInstallAttemptResult.PERMISSION_SETTINGS_UNAVAILABLE,
      installApkWithResult(activityNotFoundContext, validApkFile, sdkInt = 36),
    )
    assertFalse(installApk(activityNotFoundContext, validApkFile))

    val securityErrorContext = RecordingContext(app, SecurityException("Settings blocked"))
    assertEquals(
      ApkInstallAttemptResult.PERMISSION_SETTINGS_UNAVAILABLE,
      installApkWithResult(securityErrorContext, validApkFile, sdkInt = 36),
    )
    assertFalse(installApk(securityErrorContext, validApkFile))
  }

  @Test
  fun grantedPermissionHandlesMissingFileValidFileAndInstallerFailures() {
    setRequestedPermissions(arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES))
    ControlledApplicationPackageManagerShadow.canRequestPackageInstallsOverride = { true }
    val context = RecordingContext(app)

    assertEquals(
      ApkInstallAttemptResult.FILE_MISSING,
      installApkWithResult(context, missingApkFile, sdkInt = 36),
    )
    assertEquals(
      ApkInstallAttemptResult.FILE_MISSING,
      installApkWithResult(context, app.cacheDir, sdkInt = 36),
    )
    assertFalse(installApk(context, missingApkFile))
    assertTrue(context.startedIntents.isEmpty())

    assertEquals(
      ApkInstallAttemptResult.LAUNCHED_INSTALLER,
      installApkWithResult(context, validApkFile, sdkInt = 36),
    )
    assertEquals(1, context.startedIntents.size)
    val installIntent = context.startedIntents.single()
    assertEquals(Intent.ACTION_VIEW, installIntent.action)
    assertEquals("application/vnd.android.package-archive", installIntent.type)
    assertNotNull(installIntent.data)
    assertEquals("content", installIntent.data?.scheme)
    assertEquals("${context.packageName}.FileProvider", installIntent.data?.authority)
    assertTrue(installIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    assertTrue(installIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    assertTrue(installApk(context, validApkFile))

    assertEquals(
      ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED,
      installApkWithResult(context, unmappedApkFile, sdkInt = 36),
    )
    assertFalse(installApk(context, unmappedApkFile))

    val failingActivityContext = RecordingContext(app, ActivityNotFoundException("No installer"))
    assertEquals(
      ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED,
      installApkWithResult(failingActivityContext, validApkFile, sdkInt = 36),
    )
    assertFalse(installApk(failingActivityContext, validApkFile))

    val securityFailingContext = RecordingContext(app, SecurityException("Installer denied"))
    assertEquals(
      ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED,
      installApkWithResult(securityFailingContext, validApkFile, sdkInt = 36),
    )
    assertFalse(installApk(securityFailingContext, validApkFile))
  }

  @Test
  fun missingPackageNameReturnsFalseWithoutThrowing() {
    val missingPackageContext =
      RecordingContext(app, packageNameOverride = "echo.music.nonexistent.pkg")

    assertFalse(hasRequestInstallPackagesPermission(missingPackageContext))
    assertEquals(
      ApkInstallPermissionState.UNSUPPORTED,
      getApkInstallPermissionState(missingPackageContext, sdkInt = 36),
    )
    assertEquals(0, ControlledApplicationPackageManagerShadow.canRequestPackageInstallsCallCount)
  }

  @Test
  fun buildReleasePageUrlHandlesNullBlankAndVersionTags() {
    assertEquals(
      "https://github.com/EchoMusicApp/Echo-Music/releases/latest",
      buildReleasePageUrl(null),
    )
    assertEquals(
      "https://github.com/EchoMusicApp/Echo-Music/releases/latest",
      buildReleasePageUrl(""),
    )
    assertEquals(
      "https://github.com/EchoMusicApp/Echo-Music/releases/latest",
      buildReleasePageUrl("   "),
    )
    assertEquals(
      "https://github.com/EchoMusicApp/Echo-Music/releases/tag/v1.4.13",
      buildReleasePageUrl(" v1.4.13 "),
    )
    assertEquals(
      "https://github.com/EchoMusicApp/Echo-Music/releases/tag/${Uri.encode("v1.4.13+hotfix 1")}",
      buildReleasePageUrl("v1.4.13+hotfix 1"),
    )
  }

  private fun setRequestedPermissions(permissions: Array<String>) {
    val packageInfo =
      Shadows.shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
    packageInfo.requestedPermissions = permissions
  }

  private class RecordingContext(
    base: Context,
    private val startActivityError: Throwable? = null,
    private val packageNameOverride: String? = null,
  ) : ContextWrapper(base) {
    val startedIntents = mutableListOf<Intent>()

    override fun getApplicationContext(): Context = this

    override fun getPackageName(): String = packageNameOverride ?: super.getPackageName()

    override fun startActivity(intent: Intent) {
      startActivityError?.let { throw it }
      startedIntents.add(intent)
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
      startActivityError?.let { throw it }
      startedIntents.add(intent)
    }
  }

  @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
  class ControlledApplicationPackageManagerShadow : ShadowApplicationPackageManager() {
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
