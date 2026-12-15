package dev.vertiplay.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.vertiplay.R

/** Плитка «Маппер»: вкл/выкл сервис. Долгое нажатие открывает настройки (QS_TILE_PREFERENCES). */
class MapperTileService : TileService() {
    override fun onStartListening() = update()

    override fun onClick() {
        if (VertiPlayService.running) {
            VertiPlayService.stop(this)
        } else {
            VertiPlayService.start(this, VertiPlayService.ACTION_START)
        }
        // небольшая задержка не нужна: состояние обновится при следующем onStartListening
        qsTile?.let { it.state = if (VertiPlayService.running) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE; it.updateTile() }
    }

    private fun update() {
        val t = qsTile ?: return
        t.state = if (VertiPlayService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = getString(R.string.tile_mapper)
        t.updateTile()
    }
}

/** Плитка «Сброс экрана»: аварийный сброс wm size / wm density. */
class ResetTileService : TileService() {
    override fun onStartListening() {
        qsTile?.let {
            it.state = Tile.STATE_INACTIVE
            it.label = getString(R.string.tile_reset)
            it.updateTile()
        }
    }

    override fun onClick() {
        Actions.emergencyReset(this)
    }
}
