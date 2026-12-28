package echo.music.iad1tya.echomusic.component

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.work.WorkInfo
import androidx.work.WorkManager
import echo.music.iad1tya.R
import echo.music.iad1tya.echomusic.updater.ApkInstallAttemptResult
import echo.music.iad1tya.echomusic.updater.ChangelogSection
import echo.music.iad1tya.echomusic.updater.UPDATE_DOWNLOAD_WORK_NAME
import echo.music.iad1tya.echomusic.updater.buildReleasePageUrl
import echo.music.iad1tya.echomusic.updater.installApkWithResult
import echo.music.iad1tya.echomusic.updater.isInAppApkInstallSupported
import echo.music.iad1tya.echomusic.updater.isWorkForVersion
import echo.music.iad1tya.echomusic.updater.startUpdateDownload
import echo.music.iad1tya.ui.utils.parseMarkdownToSections
import echo.music.iad1tya.ui.utils.parseSimpleMarkdown
import echo.music.iad1tya.ui.utils.safeOpenUri
import java.io.File
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

/**
 * Displays a dialog informing the user that a newer version of the application is available, with
 * built-in one-tap APK download, progress tracking, and installation.
 *
 * @param version The latest version tag or display string.
 * @param changelog Pre-parsed structured changelog sections, if available.
 * @param description Raw release description or fallback Markdown text.
 * @param apkUrl Direct APK download URL from GitHub Releases, if available.
 * @param size Human-readable APK size in MB, if available.
 * @param onDismiss Invoked when the user dismisses the dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateAvailableDialog(
  version: String,
  changelog: List<ChangelogSection>,
  description: String?,
  apkUrl: String? = null,
  size: String = "",
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val canInstallInApp = remember(context) { isInAppApkInstallSupported(context) }
  var isDownloading by remember { mutableStateOf(false) }
  var downloadProgress by remember { mutableFloatStateOf(0f) }
  var downloadedFile by remember { mutableStateOf<File?>(null) }
  var downloadFailed by remember { mutableStateOf(false) }
  var pendingAutoInstall by remember { mutableStateOf(false) }

  fun handleInstallResult(result: ApkInstallAttemptResult) {
    when (result) {
      ApkInstallAttemptResult.IN_APP_INSTALL_UNSUPPORTED -> {
        runCatching {
          Toast.makeText(context, R.string.in_app_install_unavailable_foss, Toast.LENGTH_LONG)
            .show()
        }
        context.safeOpenUri(buildReleasePageUrl(version))
        onDismiss()
      }
      ApkInstallAttemptResult.PERMISSION_SETTINGS_UNAVAILABLE -> {
        runCatching {
          Toast.makeText(context, R.string.open_app_settings_error, Toast.LENGTH_LONG).show()
        }
      }
      ApkInstallAttemptResult.INSTALLER_LAUNCH_FAILED -> {
        runCatching {
          Toast.makeText(context, R.string.install_failed_fallback, Toast.LENGTH_LONG).show()
        }
      }
      ApkInstallAttemptResult.FILE_MISSING -> {
        downloadedFile = null
        downloadProgress = 0f
      }
      ApkInstallAttemptResult.PERMISSION_REQUIRED_SETTINGS_OPENED,
      ApkInstallAttemptResult.LAUNCHED_INSTALLER -> Unit
    }
  }

  DisposableEffect(lifecycleOwner, version, canInstallInApp) {
    if (!canInstallInApp) {
      isDownloading = false
      downloadedFile = null
      downloadFailed = false
      pendingAutoInstall = false
      downloadProgress = 0f
      return@DisposableEffect onDispose {}
    }

    val liveData =
      WorkManager.getInstance(context).getWorkInfosForUniqueWorkLiveData(UPDATE_DOWNLOAD_WORK_NAME)
    val observer =
      Observer<List<WorkInfo>> { workInfos ->
        val workInfo = workInfos?.firstOrNull() ?: return@Observer
        when (workInfo.state) {
          WorkInfo.State.ENQUEUED,
          WorkInfo.State.RUNNING -> {
            if (isWorkForVersion(workInfo, version)) {
              isDownloading = true
              downloadFailed = false
              downloadProgress = workInfo.progress.getFloat("progress", 0f)
            }
          }
          WorkInfo.State.SUCCEEDED -> {
            isDownloading = false
            val filePath = workInfo.outputData.getString("file_path")
            val file = filePath?.let(::File)?.takeIf { it.exists() }
            if (isWorkForVersion(workInfo, version) && file != null) {
              downloadedFile = file
              downloadFailed = false
              if (pendingAutoInstall) {
                pendingAutoInstall = false
                handleInstallResult(installApkWithResult(context, file))
              }
            }
          }
          WorkInfo.State.FAILED -> {
            if (isWorkForVersion(workInfo, version)) {
              isDownloading = false
              pendingAutoInstall = false
              downloadFailed = true
            }
          }
          WorkInfo.State.CANCELLED -> {
            isDownloading = false
            pendingAutoInstall = false
            downloadProgress = 0f
          }
          else -> {}
        }
      }
    liveData.observe(lifecycleOwner, observer)
    onDispose { liveData.removeObserver(observer) }
  }

  val isDownloadComplete = canInstallInApp && downloadedFile?.exists() == true

  val cardShape =
    AbsoluteSmoothCornerShape(
      cornerRadiusTL = 30.dp,
      cornerRadiusTR = 30.dp,
      cornerRadiusBL = 30.dp,
      cornerRadiusBR = 30.dp,
      smoothnessAsPercentTL = 60,
      smoothnessAsPercentTR = 60,
      smoothnessAsPercentBL = 60,
      smoothnessAsPercentBR = 60,
    )
  val blockShape = AbsoluteSmoothCornerShape(22.dp, 60)
  val actionShape = AbsoluteSmoothCornerShape(18.dp, 60)

  BasicAlertDialog(onDismissRequest = onDismiss) {
    Surface(
      modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
      shape = cardShape,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 8.dp,
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Surface(
          shape = blockShape,
          color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Surface(
                shape = AbsoluteSmoothCornerShape(12.dp, 60),
                color = MaterialTheme.colorScheme.primaryContainer,
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    painter = painterResource(R.drawable.update),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    text = stringResource(R.string.update_available_title),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                  )
                }
              }
            }

            Text(
              text = "Version $version is available",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
            )
            if (size.isNotBlank()) {
              Text(
                text = stringResource(R.string.update_size_v, size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        if (changelog.isNotEmpty() || !description.isNullOrEmpty()) {
          Surface(
            modifier = Modifier.weight(1f, fill = false),
            shape = blockShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
          ) {
            Column(
              modifier =
                Modifier.fillMaxWidth().padding(14.dp).verticalScroll(rememberScrollState()),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = stringResource(R.string.changelog),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
              )

              val (effectiveDescription, effectiveSections) =
                remember(changelog, description) {
                  if (changelog.isNotEmpty()) {
                    Pair(description?.takeIf { it.isNotBlank() }, changelog)
                  } else if (!description.isNullOrBlank()) {
                    parseMarkdownToSections(description)
                  } else {
                    Pair(null, emptyList())
                  }
                }

              if (!effectiveDescription.isNullOrBlank()) {
                Text(
                  text =
                    parseSimpleMarkdown(effectiveDescription, MaterialTheme.colorScheme.primary),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(bottom = 4.dp),
                )
              }

              if (effectiveSections.isNotEmpty()) {
                effectiveSections.forEach { section ->
                  if (section.title.isNotBlank()) {
                    Text(
                      text = section.title,
                      style = MaterialTheme.typography.titleSmall,
                      fontWeight = FontWeight.Bold,
                      color = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.padding(top = 6.dp),
                    )
                  }
                  section.items.forEach { item ->
                    Row(
                      modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                      Text(
                        text = "•",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                      )
                      Text(
                        text = parseSimpleMarkdown(item.trim(), MaterialTheme.colorScheme.primary),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                      )
                    }
                  }
                }
              }
            }
          }
        }

        if (!canInstallInApp) {
          Text(
            text = stringResource(R.string.in_app_install_unavailable_foss),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else if (isDownloading) {
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text =
                if (downloadProgress > 0f) {
                  stringResource(R.string.downloading_percent, (downloadProgress * 100).toInt())
                } else {
                  stringResource(R.string.downloading_update)
                },
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
            if (downloadProgress > 0f) {
              LinearProgressIndicator(
                progress = { downloadProgress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
              )
            } else {
              LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
              )
            }
          }
        } else if (downloadFailed) {
          Text(
            text = stringResource(R.string.download_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(
            onClick = onDismiss,
            shape = actionShape,
          ) {
            Text(text = if (isDownloading) stringResource(R.string.later) else "Next time")
          }
          Spacer(modifier = Modifier.width(8.dp))
          Button(
            enabled = !canInstallInApp || !isDownloading,
            onClick = {
              if (!canInstallInApp) {
                context.safeOpenUri(buildReleasePageUrl(version))
                onDismiss()
              } else {
                val readyFile = downloadedFile
                if (readyFile != null && readyFile.exists()) {
                  handleInstallResult(installApkWithResult(context, readyFile))
                } else {
                  downloadedFile = null
                  downloadFailed = false
                  downloadProgress = 0f
                  isDownloading = true
                  pendingAutoInstall = true
                  startUpdateDownload(
                    context = context,
                    version = version,
                    apkUrl = apkUrl,
                    fileSize = size,
                  )
                }
              }
            },
            shape = actionShape,
          ) {
            Text(
              text =
                when {
                  !canInstallInApp -> stringResource(R.string.open_release_page)
                  isDownloading -> "${(downloadProgress * 100).toInt()}%"
                  isDownloadComplete -> stringResource(R.string.install)
                  else -> stringResource(R.string.update_available)
                },
            )
          }
        }
      }
    }
  }
}
