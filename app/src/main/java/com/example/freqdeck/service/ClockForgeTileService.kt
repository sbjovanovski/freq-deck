package com.example.freqdeck.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.freqdeck.R
import com.example.freqdeck.data.FreqDeckController
import com.example.freqdeck.ui.picker.ProfilePickerActivity

/**
 * Quick Settings Tile providing instant visibility into the active FreqDeck profile
 * and 1-tap access to the translucent [ProfilePickerActivity].
 */
class ClockForgeTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTileState()
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        unlockAndRun {
            launchProfilePicker()
        }
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val controller = FreqDeckController.getInstance(applicationContext)
        controller.profileRepository.loadProfiles()
        val activeProfile = controller.activeProfile.value

        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_freqdeck)
        tile.label = activeProfile?.name ?: getString(R.string.qs_tile_label)

        tile.subtitle = when {
            activeProfile == null -> getString(R.string.qs_tile_subtitle)
            activeProfile.isStock -> "Stock"
            else -> "FreqDeck"
        }

        tile.state = when {
            activeProfile == null -> Tile.STATE_INACTIVE
            activeProfile.isStock -> Tile.STATE_INACTIVE
            else -> Tile.STATE_ACTIVE
        }

        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchProfilePicker() {
        val intent = ProfilePickerActivity.createLaunchIntent(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_PICKER,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        private const val REQUEST_CODE_PICKER = 2001

        fun requestTileUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, ClockForgeTileService::class.java)
                )
            }
        }
    }
}
